// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no: no de ingestao)
// Papel (pattern): Data sink writer: horarios GTFS (versao nova so passa a ativa no fim, numa transacao)
// Objeto(s) 4SRS:  {0a.1.1.d} dados de rotas e paragens (absorveu o {0a.4.4.d}); passo F4 do {0a.4.6.c} (M2 9.2, pipe P6a): grava os dados validados
// UC folha (M2):   4.6 (passo F4; a ativacao da versao e o P10 do 4.4); dados do 1.1
// Requisitos:      FUN-03, FUN-11, FIA-06
// Decisoes:        DC6, DC13
// Entrada (pipe):  map.gtfs.validado
// Saida (pipe):    MySQL (conjunto_versao, rota, paragem, viagem, horario_paragem, calendario, tracado, tarifas)
// Nota:            tarifas nao constam do M2 (parte de MapGravar, dividido por tipo de dado; ver docs/rastreabilidade-codigo.md)
// ----------------------------------------------------------------------------------------------------------------------

// GravarGtfs.java - map.gtfs.validado -> BD

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

public class GravarGtfs extends GravarSql {

    // ------------------------------------------------------------------ horarios  ({0a.1.1.d}, que absorveu o {0a.4.4.d}; FUN-03, FUN-11, DC6)
    static class Fx {
        final Map<String, Integer> idx; final String[] v;
        Fx(Map<String, Integer> idx, String[] v) { this.idx = idx; this.v = v; }
        String g(String col) { Integer i = idx.get(col); return i == null || i >= v.length ? "" : v[i].trim(); }
    }
    static List<String> campos(String linha) {
        List<String> r = new ArrayList<>();
        StringBuilder c = new StringBuilder();
        boolean asp = false;
        for (int i = 0; i < linha.length(); i++) {
            char ch = linha.charAt(i);
            if (asp) {
                if (ch == '"') { if (i + 1 < linha.length() && linha.charAt(i + 1) == '"') { c.append('"'); i++; } else asp = false; }
                else c.append(ch);
            } else if (ch == '"') asp = true;
            else if (ch == ',') { r.add(c.toString()); c.setLength(0); }
            else c.append(ch);
        }
        r.add(c.toString());
        return r;
    }
    /** Le um ficheiro do zip linha a linha (sem o carregar todo para memoria). Devolve false se o ficheiro nao existe. */
    static boolean percorre(byte[] zip, String nome, Consumer<Fx> cb) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (!(e.getName().equals(nome) || e.getName().endsWith("/" + nome))) continue;
                BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1 << 16);
                String cab = br.readLine();
                if (cab == null) return true;
                if (cab.startsWith("\uFEFF")) cab = cab.substring(1);
                Map<String, Integer> idx = new HashMap<>();
                List<String> cs = campos(cab.trim());
                for (int i = 0; i < cs.size(); i++) idx.put(cs.get(i).trim(), i);
                String l;
                while ((l = br.readLine()) != null) if (!l.isBlank()) cb.accept(new Fx(idx, campos(l).toArray(new String[0])));
                return true;
            }
        }
        return false;
    }
    static Double num(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return null; } }

    static void horarios(Connection c, JsonNode m) throws Exception {
        long t0 = System.currentTimeMillis();
        String aut = m.path("autoridade").asText(), rec = m.path("recurso").asText(), dataMsg = m.path("data").asText();
        String dm = dia(dataMsg);
        byte[] zip = Base64.getDecoder().decode(m.path("zipBase64").asText());
        temTarifa(c);                 // antes da transacao: criar tabelas no MySQL fecha a transacao que estiver aberta
        c.setAutoCommit(false);
        try {
            long aid = autoridade(c, aut);
            List<String[]> ativa = q(c, 3, "SELECT id, origem, validade_ate FROM conjunto_versao WHERE autoridade_id = ? AND tipo = 'horarios' AND ativa = 1", aid);
            long vid = 0; boolean junta = false; Long antiga = null; String validadeAnt = null;
            if (!ativa.isEmpty()) {
                String[] o = (ativa.get(0)[1] == null ? "" : ativa.get(0)[1]).split("\\|", -1);
                String diaAtiva = o[0];
                List<String> recs = new ArrayList<>(Arrays.asList(o).subList(1, o.length));
                int cmp = dm.compareTo(diaAtiva);
                if (cmp < 0) { log("horarios " + aut + " | " + rec + ": ignorado (ja ha uma versao mais recente: " + diaAtiva + ")"); c.rollback(); return; }
                boolean refeita = false;
                if (cmp == 0 && recs.contains(rec)) {
                    // a versao existe: confirma que esta completa (alguem pode ter apagado linhas); se faltar alguma coisa, refaz-se
                    long vv = Long.parseLong(ativa.get(0)[0]);
                    if (recs.size() > 1 && VERIFICADOS.add("h|" + aut + "|" + rec + "|" + zip.length)) {
                        // versao com varias redes juntas (ex.: Cavado L1 + L2): confirma que as viagens desta rede la estao; se faltarem, refaz-se a versao
                        // toda (as outras redes voltam a juntar-se a seguir, pelas suas mensagens)
                        Set<String> dbT = new HashSet<>();
                        for (String[] l : q(c, 1, "SELECT id_externo FROM viagem WHERE versao_id = ?", vv)) dbT.add(l[0]);
                        long[] falta = { 0 };
                        final String pre0 = "n" + sha1(rec).substring(0, 6) + ":";          // o prefixo que esta rede levaria se os ids colidissem
                        final boolean prefixada = dbT.stream().anyMatch(k -> k.startsWith(pre0));      // esta rede entrou com prefixo (ids repetidos)
                        percorre(zip, "trips.txt", f -> { String id = f.g("trip_id");
                            if (!id.isEmpty() && !dbT.contains(prefixada ? pre0 + id : id)) falta[0]++; });
                        if (temTracado(c)) {   // tracados desta rede que ainda nao estao gravados (ex.: versao gravada antes de haver tracados)
                            Set<String> dbS = new HashSet<>();
                            for (String[] l : q(c, 1, "SELECT tracado_id FROM tracado WHERE versao_id = ?", vv)) dbS.add(l[0]);
                            percorre(zip, "shapes.txt", f -> { String id = f.g("shape_id");
                                if (!id.isEmpty() && !dbS.contains(prefixada ? pre0 + id : id)) { falta[0]++; dbS.add(prefixada ? pre0 + id : id); } });
                        }
                        if (falta[0] > 0) {
                            log("horarios " + aut + " | " + rec + ": versao com varias redes incompleta (faltam " + falta[0] + " viagens): refaco");
                            x(c, "DELETE FROM conjunto_versao WHERE id = ?", vv);
                            refeita = true; vid = 0; junta = false; antiga = null; validadeAnt = null;
                        }
                    } else if (recs.size() == 1 && VERIFICADOS.add("h|" + aut + "|" + rec + "|" + zip.length)) {
                        long[] z = { 0, 0, 0, 0 };                      // viagens, horarios, paragens, rotas
                        Set<String> shp = new HashSet<>();
                        if (temTracado(c)) percorre(zip, "shapes.txt", f -> { if (!f.g("shape_id").isEmpty()) shp.add(f.g("shape_id")); });
                        long dbS = temTracado(c) ? n1(c, "SELECT COUNT(*) FROM tracado WHERE versao_id = ?", vv) : 0;
                        Set<String> exc = new HashSet<>();
                        percorre(zip, "trips.txt", f -> { if (!f.g("trip_id").isEmpty()) z[0]++; });
                        percorre(zip, "stop_times.txt", f -> { if (!f.g("trip_id").isEmpty()) z[1]++; });
                        percorre(zip, "stops.txt", f -> { if (!f.g("stop_id").isEmpty() && num(f.g("stop_lat")) != null && num(f.g("stop_lon")) != null) z[2]++; });
                        percorre(zip, "routes.txt", f -> { if (!f.g("route_id").isEmpty()) z[3]++; });
                        percorre(zip, "calendar_dates.txt", f -> { String d = data(f.g("date")); String tp = f.g("exception_type");
                            if (!f.g("service_id").isEmpty() && d != null && (tp.equals("1") || tp.equals("2"))) exc.add(f.g("service_id") + "|" + d); });
                        long dbV = n1(c, "SELECT COUNT(*) FROM viagem WHERE versao_id = ?", vv);
                        long dbH = n1(c, "SELECT COUNT(*) FROM horario_paragem h JOIN viagem w ON w.id = h.viagem_id WHERE w.versao_id = ?", vv);
                        long dbP = n1(c, "SELECT COUNT(*) FROM paragem WHERE versao_id = ?", vv);
                        long dbR = n1(c, "SELECT COUNT(*) FROM rota WHERE versao_id = ?", vv);
                        long dbE = n1(c, "SELECT COUNT(*) FROM servico_excecao WHERE versao_id = ?", vv);
                        if (dbV < z[0] || dbH < z[1] || dbP < z[2] || dbR < z[3] || dbE < exc.size() || dbS < shp.size()) {
                            log("horarios " + aut + " | " + rec + ": versao incompleta (viagens " + dbV + "/" + z[0] + ", horarios " + dbH + "/" + z[1] + ", paragens " + dbP + "/" + z[2]
                                + ", rotas " + dbR + "/" + z[3] + ", excecoes " + dbE + "/" + exc.size() + ", tracados " + dbS + "/" + shp.size() + "): refaco");
                            x(c, "DELETE FROM conjunto_versao WHERE id = ?", vv);
                            refeita = true; vid = 0; junta = false; antiga = null; validadeAnt = null;
                        }
                    }
                    if (!refeita) {
                        // mensagens antigas (de antes de a validacao dar regioes) gravaram os horarios sem regioes: completa-se agora, se a mensagem as trouxer
                        String extra = completaRegioes(c, vv, m, rec) + completaTarifas(c, vv, zip, rec) + (licenca(c, vv, m) ? " (licenca " + m.path("licenca").asText() + ")" : "");
                        log("horarios " + aut + " | " + rec + ": ja estava gravado" + extra);
                        c.commit(); return;
                    }
                }
                if (!refeita) {
                    if (cmp == 0) { junta = true; vid = Long.parseLong(ativa.get(0)[0]); validadeAnt = ativa.get(0)[2]; }
                    else { antiga = Long.parseLong(ativa.get(0)[0]); vid = 0; }
                    if (junta) x(c, "UPDATE conjunto_versao SET origem = ? WHERE id = ?", cut(ativa.get(0)[1] + "|" + rec, 500), vid);
                }
            } else vid = 0;
            if (!junta) {
                x(c, "INSERT INTO conjunto_versao(autoridade_id, tipo, ativa, origem) VALUES (?, 'horarios', 0, ?)", aid, cut(dm + "|" + rec, 500));
                vid = Long.parseLong(q(c, 1, "SELECT MAX(id) FROM conjunto_versao WHERE autoridade_id = ? AND tipo = 'horarios'", aid).get(0)[0]);
            }
            final long V = vid;
            licenca(c, V, m);       // CON-01

            // ---- ids das redes ja gravadas na mesma versao (so ao juntar redes, ex.: Cavado L1 + L2)
            Set<String> rotasEx = new HashSet<>(), servEx = new HashSet<>(), viagEx = new HashSet<>();
            Map<String, double[]> paragensEx = new HashMap<>();
            if (junta) {
                for (String[] l : q(c, 1, "SELECT id_externo FROM rota WHERE versao_id = ?", vid)) rotasEx.add(l[0]);
                for (String[] l : q(c, 1, "SELECT servico_id FROM servico_calendario WHERE versao_id = ?", vid)) servEx.add(l[0]);
                for (String[] l : q(c, 1, "SELECT id_externo FROM viagem WHERE versao_id = ?", vid)) viagEx.add(l[0]);
                for (String[] l : q(c, 3, "SELECT id_externo, ST_Latitude(posicao), ST_Longitude(posicao) FROM paragem WHERE versao_id = ?", vid))
                    paragensEx.put(l[0], new double[] { Double.parseDouble(l[1]), Double.parseDouble(l[2]) });
            }
            // se alguma rota, viagem ou servico desta rede tiver o mesmo id de outra, prefixa-se tudo o que e dela
            boolean[] colide = { false };
            if (junta) {
                percorre(zip, "routes.txt", f -> { if (rotasEx.contains(f.g("route_id"))) colide[0] = true; });
                percorre(zip, "trips.txt", f -> { if (viagEx.contains(f.g("trip_id"))) colide[0] = true; });
                percorre(zip, "calendar.txt", f -> { if (servEx.contains(f.g("service_id"))) colide[0] = true; });
                if (temTracado(c)) {
                    Set<String> trEx = new HashSet<>();
                    for (String[] l : q(c, 1, "SELECT tracado_id FROM tracado WHERE versao_id = ?", vid)) trEx.add(l[0]);
                    percorre(zip, "shapes.txt", f -> { if (trEx.contains(f.g("shape_id"))) colide[0] = true; });
                }
            }
            final String pre = colide[0] ? "n" + sha1(rec).substring(0, 6) + ":" : "";
            if (colide[0]) log("  aviso: ids repetidos entre redes da mesma autoridade; os desta rede levam o prefixo " + pre);

            // ---- paragens
            Map<String, String> paragemFinal = new HashMap<>();       // stop_id do GTFS -> id_externo gravado
            int nPar = 0;
            final boolean tz = temTarifa(c);      // zona tarifaria da paragem (db/06_tarifas.sql)
            try (Lote l = new Lote(c, tz ? "INSERT INTO paragem(versao_id, id_externo, nome, zona, posicao) VALUES (?, ?, ?, ?, " + GEO + ")"
                                         : "INSERT INTO paragem(versao_id, id_externo, nome, posicao) VALUES (?, ?, ?, " + GEO + ")")) {
                List<Fx> todas = new ArrayList<>();
                percorre(zip, "stops.txt", todas::add);
                for (Fx f : todas) {
                    String id = f.g("stop_id"); Double lat = num(f.g("stop_lat")), lon = num(f.g("stop_lon"));
                    if (id.isEmpty() || lat == null || lon == null) continue;
                    String fin = id;
                    double[] ex = paragensEx.get(id);
                    if (ex != null) {
                        if (Math.abs(ex[0] - lat) < 1e-6 && Math.abs(ex[1] - lon) < 1e-6) { paragemFinal.put(id, id); continue; }   // a mesma paragem
                        fin = pre.isEmpty() ? "n" + sha1(rec).substring(0, 6) + ":" + id : pre + id;                               // outra paragem com o mesmo id
                    }
                    paragemFinal.put(id, fin);
                    String nome = f.g("stop_name");
                    String zona = f.g("zone_id");
                    if (tz) l.add(vid, cut(fin, 64), cut(nome.isEmpty() ? id : nome, 200), zona.isEmpty() ? null : cut(zona, 32), "POINT(" + lon + " " + lat + ")");
                    else l.add(vid, cut(fin, 64), cut(nome.isEmpty() ? id : nome, 200), "POINT(" + lon + " " + lat + ")");
                    nPar++;
                }
            }
            // ---- rotas
            int nRot = 0;
            try (Lote l = new Lote(c, "INSERT INTO rota(versao_id, id_externo, nome_curto, nome_longo) VALUES (?, ?, ?, ?)")) {
                final int[] k = { 0 };
                percorre(zip, "routes.txt", f -> {
                    try { l.add(V, cut(pre + f.g("route_id"), 64), cut(f.g("route_short_name"), 40), cut(f.g("route_long_name"), 200)); k[0]++; }
                    catch (SQLException e) { throw new RuntimeException(e); }
                });
                nRot = k[0];
            }
            // ---- calendario e excecoes
            Set<String> servicos = new HashSet<>();
            Map<String, LocalDate[]> intervaloExc = new HashMap<>();
            try (Lote l = new Lote(c, "INSERT IGNORE INTO servico_calendario(versao_id, servico_id, segunda, terca, quarta, quinta, sexta, sabado, domingo, data_inicio, data_fim) VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
                percorre(zip, "calendar.txt", f -> {
                    String ini = data(f.g("start_date")), fim = data(f.g("end_date"));
                    if (f.g("service_id").isEmpty() || ini == null || fim == null) return;
                    try {
                        l.add(V, cut(pre + f.g("service_id"), 64), b(f.g("monday")), b(f.g("tuesday")), b(f.g("wednesday")), b(f.g("thursday")),
                              b(f.g("friday")), b(f.g("saturday")), b(f.g("sunday")), ini, fim);
                        servicos.add(f.g("service_id"));
                    } catch (SQLException e) { throw new RuntimeException(e); }
                });
            }
            try (Lote l = new Lote(c, "INSERT IGNORE INTO servico_excecao(versao_id, servico_id, data, tipo) VALUES (?,?,?,?)")) {
                percorre(zip, "calendar_dates.txt", f -> {
                    String d = data(f.g("date")); String tp = f.g("exception_type");
                    if (f.g("service_id").isEmpty() || d == null || !(tp.equals("1") || tp.equals("2"))) return;
                    try {
                        l.add(V, cut(pre + f.g("service_id"), 64), d, Integer.parseInt(tp));
                        LocalDate ld = LocalDate.parse(d);
                        LocalDate[] iv = intervaloExc.computeIfAbsent(f.g("service_id"), z -> new LocalDate[] { ld, ld });
                        if (ld.isBefore(iv[0])) iv[0] = ld;
                        if (ld.isAfter(iv[1])) iv[1] = ld;
                    } catch (SQLException e) { throw new RuntimeException(e); }
                });
            }
            // servicos que so aparecem em calendar_dates (ou so nas viagens) ganham uma linha de calendario sem dias fixos
            Set<String> usados = new HashSet<>(intervaloExc.keySet());
            percorre(zip, "trips.txt", f -> usados.add(f.g("service_id")));
            usados.remove("");
            try (Lote l = new Lote(c, "INSERT IGNORE INTO servico_calendario(versao_id, servico_id, segunda, terca, quarta, quinta, sexta, sabado, domingo, data_inicio, data_fim) VALUES (?,?,0,0,0,0,0,0,0,?,?)")) {
                for (String s : usados) {
                    if (servicos.contains(s)) continue;
                    LocalDate[] iv = intervaloExc.get(s);
                    String ini = iv != null ? iv[0].toString() : dm.isEmpty() ? LocalDate.now().toString() : dm;
                    String fim = iv != null ? iv[1].toString() : ini;
                    l.add(vid, cut(pre + s, 64), ini, fim);
                }
            }
            // ---- tracados (desenho das linhas): pontos de cada shape_id pela ordem -> LINESTRING
            final boolean tt = temTracado(c);
            Set<String> tracados = new HashSet<>();
            if (tt) {
                Map<String, List<double[]>> pts = new LinkedHashMap<>();
                percorre(zip, "shapes.txt", f -> { Double la = num(f.g("shape_pt_lat")), lo = num(f.g("shape_pt_lon")), sq = num(f.g("shape_pt_sequence"));
                    if (!f.g("shape_id").isEmpty() && la != null && lo != null && sq != null) pts.computeIfAbsent(f.g("shape_id"), z -> new ArrayList<>()).add(new double[] { sq, la, lo }); });
                try (Lote l = new Lote(c, "INSERT IGNORE INTO tracado(versao_id, tracado_id, percurso) VALUES (?, ?, " + GEO + ")")) {
                    for (Map.Entry<String, List<double[]>> e : pts.entrySet()) {
                        List<double[]> p = e.getValue(); if (p.size() < 2) continue;
                        p.sort(Comparator.comparingDouble(x -> x[0]));
                        StringBuilder w = new StringBuilder("LINESTRING(");
                        for (int i = 0; i < p.size(); i++) { if (i > 0) w.append(','); w.append(p.get(i)[2]).append(' ').append(p.get(i)[1]); }
                        l.add(vid, cut(pre + e.getKey(), 64), w.append(')').toString());
                        tracados.add(e.getKey());
                    }
                }
            }
            // ---- viagens
            Map<String, Long> rotaId = mapa(c, "SELECT id, id_externo FROM rota WHERE versao_id = ?", vid);
            int nVia = 0, viagSemRota = 0;
            try (Lote l = new Lote(c, tt ? "INSERT INTO viagem(versao_id, id_externo, rota_id, servico_id, sentido, destino, tracado_id) VALUES (?,?,?,?,?,?,?)"
                                         : "INSERT INTO viagem(versao_id, id_externo, rota_id, servico_id, sentido, destino) VALUES (?,?,?,?,?,?)")) {
                List<Fx> todas = new ArrayList<>();
                percorre(zip, "trips.txt", todas::add);
                for (Fx f : todas) {
                    Long rid = rotaId.get(pre + f.g("route_id"));
                    if (rid == null || f.g("trip_id").isEmpty() || f.g("service_id").isEmpty()) { viagSemRota++; continue; }
                    String dir = f.g("direction_id");
                    Object sentido = dir.equals("0") || dir.equals("1") ? (Object) Integer.valueOf(dir) : null;
                    String destino = f.g("trip_headsign").isEmpty() ? null : cut(f.g("trip_headsign"), 200);
                    if (tt) l.add(vid, cut(pre + f.g("trip_id"), 64), rid, cut(pre + f.g("service_id"), 64), sentido, destino,
                                  tracados.contains(f.g("shape_id")) ? cut(pre + f.g("shape_id"), 64) : null);
                    else l.add(vid, cut(pre + f.g("trip_id"), 64), rid, cut(pre + f.g("service_id"), 64), sentido, destino);
                    nVia++;
                }
            }
            // ---- horarios (o ficheiro maior: lido linha a linha)
            Map<String, Long> viagemId = mapa(c, "SELECT id, id_externo FROM viagem WHERE versao_id = ?", vid);
            Map<String, Long> paragemId = mapa(c, "SELECT id, id_externo FROM paragem WHERE versao_id = ?", vid);
            long[] hs = { 0, 0 };                                       // gravados, saltados
            try (Lote l = new Lote(c, "INSERT IGNORE INTO horario_paragem(viagem_id, sequencia, paragem_id, hora_chegada, hora_partida) VALUES (?,?,?,?,?)")) {
                percorre(zip, "stop_times.txt", f -> {
                    Long vi = viagemId.get(pre + f.g("trip_id"));
                    String sf = paragemFinal.get(f.g("stop_id"));
                    Long pa = sf == null ? null : paragemId.get(sf);
                    String ch = f.g("arrival_time"), pt = f.g("departure_time"), sq = f.g("stop_sequence");
                    if (ch.isEmpty()) ch = pt;
                    if (pt.isEmpty()) pt = ch;
                    if (vi == null || pa == null || ch.isEmpty() || !sq.matches("\\d+")) { hs[1]++; return; }
                    try { l.add(vi, Integer.parseInt(sq), pa, ch, pt); hs[0]++; } catch (SQLException e) { throw new RuntimeException(e); }
                });
            }
            // ---- regioes de cada paragem e de cada rota (regra 5.4)
            Map<String, Long> regId = mapa(c, "SELECT id, nome FROM regiao");
            long nPR = 0, nRR = 0, semRegiao = 0;
            try (Lote l = new Lote(c, "INSERT IGNORE INTO paragem_regiao(paragem_id, regiao_id) VALUES (?, ?)")) {
                var it = m.path("paragemRegiao").fields();
                while (it.hasNext()) {
                    var e = it.next();
                    if (e.getValue().isNull() || e.getValue().asText().isBlank()) continue;      // paragem fora de qualquer regiao
                    String sf = paragemFinal.get(e.getKey());
                    Long pa = sf == null ? null : paragemId.get(sf), re = regId.get(e.getValue().asText());
                    if (pa == null) continue;
                    if (re == null) { semRegiao++; continue; }
                    l.add(pa, re); nPR++;
                }
            }
            try (Lote l = new Lote(c, "INSERT IGNORE INTO rota_regiao(rota_id, regiao_id) VALUES (?, ?)")) {
                var it = m.path("rotaRegioes").fields();
                while (it.hasNext()) {
                    var e = it.next();
                    Long ro = rotaId.get(pre + e.getKey());
                    if (ro == null) continue;
                    for (JsonNode rn : e.getValue()) {
                        Long re = regId.get(rn.asText());
                        if (re == null) { semRegiao++; continue; }
                        l.add(ro, re); nRR++;
                    }
                }
            }
            // ---- tarifas (preco do bilhete), se o GTFS as tiver
            String nTar = tarifas(c, vid, zip, pre);
            // ---- validade (FUN-11): fica a mais proxima das redes juntas; o painel e que compara com os 15 dias (regra 5.3)
            String val = data(m.path("validadeAte").asText());
            if (val != null && validadeAnt != null && validadeAnt.compareTo(val) < 0) val = validadeAnt;
            x(c, "UPDATE conjunto_versao SET validade_ate = ? WHERE id = ?", val, vid);
            // ---- a versao nova passa a ativa so agora (DC6)
            if (!junta) {
                if (antiga != null) x(c, "UPDATE conjunto_versao SET ativa = 0 WHERE id = ?", antiga);
                x(c, "UPDATE conjunto_versao SET ativa = 1 WHERE id = ?", vid);
            }
            c.commit();
            log("horarios " + aut + " | " + rec + (junta ? " (juntei a versao " + vid + ")" : " (versao " + vid + ")") + ": " + nPar + " paragens, " + nRot + " rotas, "
                + (tt ? tracados.size() + " tracados, " : "")
                + nVia + " viagens, " + hs[0] + " horarios" + (hs[1] > 0 ? " (" + hs[1] + " saltados)" : "")
                + ", regioes: " + nPR + " paragens e " + nRR + " rotas" + (semRegiao > 0 ? " (" + semRegiao + " com regiao desconhecida)" : "")
                + (viagSemRota > 0 ? ", " + viagSemRota + " viagens sem rota" : "") + nTar + "  [" + (System.currentTimeMillis() - t0) / 1000 + " s]");
        } catch (Exception e) { c.rollback(); throw e; }
    }
    /** Versao ja gravada sem regioes: junta as regioes de paragens e rotas que a mensagem traz (so se a versao ainda nao tem nenhuma). */
    static String completaRegioes(Connection c, long vid, JsonNode m, String rec) throws Exception {
        if (!m.path("paragemRegiao").fields().hasNext()) return "";
        Map<String, Long> regId = mapa(c, "SELECT id, nome FROM regiao");
        Map<String, Long> paragemId = mapa(c, "SELECT id, id_externo FROM paragem WHERE versao_id = ?", vid);
        Map<String, Long> rotaId = mapa(c, "SELECT id, id_externo FROM rota WHERE versao_id = ?", vid);
        // versao com varias redes (ex.: Cavado L1+L2): os ids desta rede podem ter prefixo
        final String pre0 = "n" + sha1(rec).substring(0, 6) + ":";
        final boolean rotasPrefixadas = rotaId.keySet().stream().anyMatch(k -> k.startsWith(pre0));
        Set<String> ja = new HashSet<>();
        for (String[] l : q(c, 2, "SELECT pr.paragem_id, pr.regiao_id FROM paragem_regiao pr JOIN paragem p ON p.id = pr.paragem_id WHERE p.versao_id = ?", vid)) ja.add("p" + l[0] + "|" + l[1]);
        for (String[] l : q(c, 2, "SELECT rr.rota_id, rr.regiao_id FROM rota_regiao rr JOIN rota r ON r.id = rr.rota_id WHERE r.versao_id = ?", vid)) ja.add("r" + l[0] + "|" + l[1]);
        List<long[]> pp = new ArrayList<>(), rr = new ArrayList<>();
        var it = m.path("paragemRegiao").fields();
        while (it.hasNext()) {
            var e = it.next();
            if (e.getValue().isNull() || e.getValue().asText().isBlank()) continue;
            Long pa = paragemId.get(pre0 + e.getKey());
            if (pa == null) pa = paragemId.get(e.getKey());
            Long re = regId.get(e.getValue().asText());
            if (pa != null && re != null && ja.add("p" + pa + "|" + re)) pp.add(new long[] { pa, re });
        }
        it = m.path("rotaRegioes").fields();
        while (it.hasNext()) {
            var e = it.next();
            Long ro = rotaId.get((rotasPrefixadas ? pre0 : "") + e.getKey());
            if (ro == null) continue;
            for (JsonNode rn : e.getValue()) { Long re = regId.get(rn.asText()); if (re != null && ja.add("r" + ro + "|" + re)) rr.add(new long[] { ro, re }); }
        }
        if (pp.isEmpty() && rr.isEmpty()) return "";
        try (Lote l = new Lote(c, "INSERT IGNORE INTO paragem_regiao(paragem_id, regiao_id) VALUES (?, ?)")) { for (long[] v : pp) l.add(v[0], v[1]); }
        try (Lote l = new Lote(c, "INSERT IGNORE INTO rota_regiao(rota_id, regiao_id) VALUES (?, ?)")) { for (long[] v : rr) l.add(v[0], v[1]); }
        return " (juntei as regioes que faltavam: " + pp.size() + " paragens e " + rr.size() + " rotas)";
    }
    // a base tem o tracado das linhas (db/04_tracados.sql)? Se nao tiver, grava-se tudo o resto como antes.
    static Boolean temTracado = null;
    static boolean temTracado(Connection c) throws SQLException {
        if (temTracado == null) temTracado = n1(c, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'tracado'") > 0
            && n1(c, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'viagem' AND column_name = 'tracado_id'") > 0;
        return temTracado;
    }
    static int b(String s) { return s.equals("1") ? 1 : 0; }

    // a base tem as tarifas (db/06_tarifas.sql)? Se faltarem, criam-se aqui (as mesmas instrucoes do ficheiro).
    static Boolean temTarifa = null;
    static boolean temTarifa(Connection c) throws SQLException {
        if (temTarifa != null) return temTarifa;
        try {
            x(c, "CREATE TABLE IF NOT EXISTS tarifa (versao_id BIGINT UNSIGNED NOT NULL, tarifa_id VARCHAR(64) NOT NULL, preco DECIMAL(7,2) NOT NULL, "
                + "moeda CHAR(3) NOT NULL DEFAULT 'EUR', PRIMARY KEY (versao_id, tarifa_id), "
                + "CONSTRAINT fk_tarifa_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE) ENGINE=InnoDB");
            x(c, "CREATE TABLE IF NOT EXISTS tarifa_regra (versao_id BIGINT UNSIGNED NOT NULL, tarifa_id VARCHAR(64) NOT NULL, rota VARCHAR(64) NOT NULL DEFAULT '', "
                + "origem VARCHAR(32) NOT NULL DEFAULT '', destino VARCHAR(32) NOT NULL DEFAULT '', contem VARCHAR(32) NOT NULL DEFAULT '', "
                + "PRIMARY KEY (versao_id, tarifa_id, rota, origem, destino, contem), "
                + "CONSTRAINT fk_tarifa_regra_versao FOREIGN KEY (versao_id) REFERENCES conjunto_versao (id) ON DELETE CASCADE) ENGINE=InnoDB");
            if (n1(c, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'paragem' AND column_name = 'zona'") == 0)
                x(c, "ALTER TABLE paragem ADD COLUMN zona VARCHAR(32) NULL AFTER nome");
            temTarifa = true;
        } catch (SQLException e) { log("  aviso: sem tabelas de tarifas (" + e.getMessage() + "); grava-se o resto"); temTarifa = false; }
        return temTarifa;
    }
    /** Tarifas do GTFS (fare_attributes.txt e fare_rules.txt) da versao. Devolve o resumo para o registo. */
    static String tarifas(Connection c, long vid, byte[] zip, String pre) throws Exception {
        if (!temTarifa(c)) return "";
        long[] n = { 0, 0 };
        try (Lote l = new Lote(c, "INSERT IGNORE INTO tarifa(versao_id, tarifa_id, preco, moeda) VALUES (?, ?, ?, ?)")) {
            percorre(zip, "fare_attributes.txt", f -> {
                Double v = num(f.g("price"));
                if (f.g("fare_id").isEmpty() || v == null) return;
                try { l.add(vid, cut(f.g("fare_id"), 64), v, f.g("currency_type").isEmpty() ? "EUR" : cut(f.g("currency_type"), 3)); n[0]++; }
                catch (SQLException e) { throw new RuntimeException(e); }
            });
        }
        try (Lote l = new Lote(c, "INSERT IGNORE INTO tarifa_regra(versao_id, tarifa_id, rota, origem, destino, contem) VALUES (?, ?, ?, ?, ?, ?)")) {
            percorre(zip, "fare_rules.txt", f -> {
                if (f.g("fare_id").isEmpty()) return;
                String r = f.g("route_id");
                try { l.add(vid, cut(f.g("fare_id"), 64), r.isEmpty() ? "" : cut(pre + r, 64), cut(f.g("origin_id"), 32), cut(f.g("destination_id"), 32), cut(f.g("contains_id"), 32)); n[1]++; }
                catch (SQLException e) { throw new RuntimeException(e); }
            });
        }
        return n[0] == 0 ? "" : ", tarifas: " + n[0] + " (" + n[1] + " regras)";
    }
    /** Versao ja gravada antes de haver tarifas: junta as zonas das paragens e as tarifas que a mensagem traz. */
    static String completaTarifas(Connection c, long vid, byte[] zip, String rec) throws Exception {
        if (!temTarifa(c) || !VERIFICADOS.add("t|" + vid + "|" + rec + "|" + zip.length)) return "";
        final String pre0 = "n" + sha1(rec).substring(0, 6) + ":";
        Map<String, Long> semZona = mapa(c, "SELECT id, id_externo FROM paragem WHERE versao_id = ? AND zona IS NULL", vid);
        long[] z = { 0 };
        if (!semZona.isEmpty()) try (Lote l = new Lote(c, "UPDATE paragem SET zona = ? WHERE id = ?")) {
            percorre(zip, "stops.txt", f -> {
                String zo = f.g("zone_id"); if (zo.isEmpty()) return;
                Long id = semZona.get(pre0 + f.g("stop_id")); if (id == null) id = semZona.get(f.g("stop_id"));
                if (id == null) return;
                try { l.add(cut(zo, 32), id); z[0]++; } catch (SQLException e) { throw new RuntimeException(e); }
            });
        }
        long antes = n1(c, "SELECT COUNT(*) FROM tarifa_regra WHERE versao_id = ?", vid);
        String t = tarifas(c, vid, zip, "");
        long depois = n1(c, "SELECT COUNT(*) FROM tarifa_regra WHERE versao_id = ?", vid);
        if (z[0] == 0 && depois == antes && t.isEmpty()) return "";
        return " (juntei as tarifas: " + z[0] + " zonas de paragens" + (depois > antes ? ", " + (depois - antes) + " regras novas" : "") + ")";
    }

}
