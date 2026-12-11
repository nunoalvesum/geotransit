// MapGravar.java  -  Kafka -> MySQL  (ultimo passo da ingestao)
//
// Le o que a validacao ({0a.4.6.c}) deixou nos canais *.validado e grava na base de dados.
// No 4SRS estes dados (parte "d") pertencem aos objetos de consulta; a ingestao so os alimenta (escreve neles). O unico "d" da ingestao e {0a.4.1.d}:
//   map.regioes.validado -> regiao                                   ({0a.1.1.d}, regra 5.4)
//   map.gtfs.validado    -> conjunto_versao, rota, paragem, viagem, horario_paragem, servico_calendario,
//                           servico_excecao, paragem_regiao, rota_regiao, tracado (se a base ja tiver db/04_tracados.sql)
//                           {0a.1.1.d} "dados de rotas e paragens" (rotas, paragens, horarios e regioes; FUN-03, FUN-11, regra 5.4)
//                           ({0a.4.4.d} "dados da ultima versao importada" foi fundido em {0a.1.1.d} no 4SRS)
//   map.temas.validado   -> conjunto_versao, ponto_tema               ({0a.1.4.d} "dados de temas do MAP", FUN-05)
//   map.estado           -> fornecimento (estado, ultimo_erro, validade_horarios_ate)
//                           {0a.4.1.d} "dados de fontes e fornecimentos" (estado, ultimo erro; UC05, FUN-11; alimenta {0a.5.1} e {0a.5.2})
//   map.tempo-real.validado -> veiculo_posicao                           ({0a.2.1.d} "dados de posicoes dos veiculos", FUN-09, INT-06)
//
// Versoes (DC6 / FUN-11): cada importacao nova cria uma versao nova e so no fim passa a ativa, tudo numa transacao.
// Se algo falhar, a versao anterior continua ativa e nada fica a meio. As versoes antigas ficam guardadas (historico).
//
// Uso (PowerShell, na pasta ingestao):
//   java -cp "C:\kafka\libs\*" MapGravar.java uma-vez      -> grava o que ha nos canais e termina
//   java -cp "C:\kafka\libs\*" MapGravar.java              -> fica a correr (tempo real continua a entrar)
//   java -cp "C:\kafka\libs\*" MapGravar.java uma-vez do-inicio   -> volta a ler tudo desde o inicio dos canais
// Precisa do driver do MySQL (mysql-connector-j-*.jar) em C:\kafka\libs.
// Ligacao: DB_URL (jdbc:mysql://localhost:3306/geotransit), DB_USER (root), DB_PASS (geotransit).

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

public class MapGravar {

    static final DateTimeFormatter D8 = DateTimeFormatter.BASIC_ISO_DATE;
    static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    static final String GEO = "ST_GeomFromText(?, 4326, 'axis-order=long-lat')";
    static final int LOTE = 2000;
    static final Set<String> VERIFICADOS = new HashSet<>();     // cada versao so e confirmada uma vez por execucao

    static void log(String m) { System.out.println("[" + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "] " + m); }

    // ------------------------------------------------------------------ utilitarios de SQL
    static List<String[]> q(Connection c, int cols, String sql, Object... a) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < a.length; i++) ps.setObject(i + 1, a[i]);
            List<String[]> r = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String[] l = new String[cols];
                    for (int i = 0; i < cols; i++) l[i] = rs.getString(i + 1);
                    r.add(l);
                }
            }
            return r;
        }
    }
    static void x(Connection c, String sql, Object... a) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < a.length; i++) ps.setObject(i + 1, a[i]);
            ps.executeUpdate();
        }
    }
    /** Insercao em lotes: guarda as linhas e envia de LOTE em LOTE. */
    static class Lote implements AutoCloseable {
        final PreparedStatement ps; int n = 0; long total = 0;
        Lote(Connection c, String sql) throws SQLException { ps = c.prepareStatement(sql); }
        void add(Object... a) throws SQLException {
            for (int i = 0; i < a.length; i++) ps.setObject(i + 1, a[i]);
            ps.addBatch();
            if (++n >= LOTE) fecha();
        }
        void fecha() throws SQLException { if (n > 0) { ps.executeBatch(); total += n; n = 0; } }
        public void close() throws SQLException { fecha(); ps.close(); }
    }

    static String cut(String s, int n) { return s == null ? null : s.length() <= n ? s : s.substring(0, n); }
    static String dia(String s) { return s != null && s.length() >= 10 ? s.substring(0, 10) : (s == null ? "" : s); }
    static String sha1(String s) throws Exception {
        StringBuilder b = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8))) b.append(String.format("%02x", x));
        return b.toString();
    }
    static String nomeBonito(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1).replace('-', ' ').replace('_', ' '); }
    /** "2026-12-08T10:00:00Z" ou segundos/milissegundos desde 1970 -> "2026-12-08 10:00:00.000" (UTC). */
    static String ts(JsonNode n) {
        try {
            if (n == null || n.isMissingNode() || n.isNull()) return LocalDateTime.now(ZoneOffset.UTC).format(DT);
            if (n.isNumber() || n.asText().matches("\\d+")) {
                long v = n.asLong();
                return LocalDateTime.ofInstant(v > 100_000_000_000L ? Instant.ofEpochMilli(v) : Instant.ofEpochSecond(v), ZoneOffset.UTC).format(DT);
            }
            return LocalDateTime.ofInstant(Instant.parse(n.asText()), ZoneOffset.UTC).format(DT);
        } catch (Exception e) { return LocalDateTime.now(ZoneOffset.UTC).format(DT); }
    }
    /** "20261231" ou "2026-12-31..." -> "2026-12-31"; senao null. */
    static String data(String s) {
        if (s == null) return null;
        s = s.trim();
        try {
            if (s.matches("\\d{8}")) return LocalDate.parse(s, D8).toString();
            if (s.length() >= 10 && s.substring(0, 10).matches("\\d{4}-\\d{2}-\\d{2}")) return LocalDate.parse(s.substring(0, 10)).toString();
        } catch (Exception e) { }
        return null;
    }

    // ------------------------------------------------------------------ preparacao
    static void preparar(Connection c) throws SQLException {
        // O esquema nao tem onde guardar de que importacao veio cada versao; juntamos uma coluna (so uma vez).
        if (q(c, 1, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'conjunto_versao' AND column_name = 'origem'")
                .get(0)[0].equals("0")) {
            x(c, "ALTER TABLE conjunto_versao ADD COLUMN origem VARCHAR(500) NULL COMMENT 'data|recurso(s) do MAP de onde veio esta versao'");
            log("BD: juntei a coluna conjunto_versao.origem");
        }
        if (q(c, 1, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'servico_excecao'").get(0)[0].equals("0"))
            throw new SQLException("falta a tabela servico_excecao: corre db/02_servico_excecao.sql no MySQL");
    }

    static long autoridade(Connection c, String codigo) throws SQLException {
        x(c, "INSERT INTO autoridade(codigo, nome) VALUES (?, ?) ON DUPLICATE KEY UPDATE nome = nome", cut(codigo, 40), cut(codigo, 120));
        return Long.parseLong(q(c, 1, "SELECT id FROM autoridade WHERE codigo = ?", cut(codigo, 40)).get(0)[0]);
    }
    static long fornecimento(Connection c, long autId) throws SQLException {
        List<String[]> r = q(c, 1, "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'mapa' ORDER BY id LIMIT 1", autId);
        if (!r.isEmpty()) return Long.parseLong(r.get(0)[0]);
        x(c, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, estado) VALUES (?, 'mapa', 0, 'a_atualizar')", autId);
        return Long.parseLong(q(c, 1, "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'mapa' ORDER BY id LIMIT 1", autId).get(0)[0]);
    }
    // DC7 / FUN-10: o gateway simulado tem o seu proprio fornecimento (simulado = 1), separado do real e do MAP
    static long fornecimentoSimulado(Connection c, long autId) throws SQLException {
        String sel = "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'gateway' AND simulado = 1 ORDER BY id LIMIT 1";
        List<String[]> r = q(c, 1, sel, autId);
        if (!r.isEmpty()) return Long.parseLong(r.get(0)[0]);
        x(c, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, endereco, formato, estado) VALUES (?, 'gateway', 1, 'gateway-simulado', 'GTFS-Realtime', 'a_atualizar')", autId);
        return Long.parseLong(q(c, 1, sel, autId).get(0)[0]);
    }
    static boolean doGatewaySimulado(JsonNode m) { return "gateway-simulado".equals(m.path("fonte").asText()); }
    static long tema(Connection c, String codigo) throws SQLException {
        x(c, "INSERT INTO tema(codigo, nome) VALUES (?, ?) ON DUPLICATE KEY UPDATE nome = nome", cut(codigo, 40), cut(nomeBonito(codigo), 120));
        return Long.parseLong(q(c, 1, "SELECT id FROM tema WHERE codigo = ?", cut(codigo, 40)).get(0)[0]);
    }
    static Map<String, Long> mapa(Connection c, String sql, Object... a) throws SQLException {
        Map<String, Long> m = new HashMap<>();
        for (String[] l : q(c, 2, sql, a)) m.put(l[1], Long.parseLong(l[0]));
        return m;
    }

    // ------------------------------------------------------------------ regioes  ({0a.1.1.d}, regra 5.4)
    static void regioes(Connection c, JsonNode m) throws Exception {
        c.setAutoCommit(false);
        try {
            int n = 0;
            for (JsonNode r : m.path("regioes")) {
                x(c, "INSERT IGNORE INTO regiao(nome) VALUES (?)", cut(r.path("nome").asText(), 120));
                n++;
            }
            c.commit();
            log("regioes: " + n + " gravadas");
        } catch (Exception e) { c.rollback(); throw e; }
    }

    // ------------------------------------------------------------------ horarios  ({0a.1.1.d} + {0a.4.4.d}; FUN-03, FUN-11, DC6)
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
                        String extra = completaRegioes(c, vv, m, rec) + completaTarifas(c, vv, zip, rec);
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
    static long n1(Connection c, String sql, Object... a) throws SQLException { return Long.parseLong(q(c, 1, sql, a).get(0)[0]); }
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

    // ------------------------------------------------------------------ temas  ({0a.1.4.d}; FUN-05)
    static void tema(Connection c, JsonNode m) throws Exception {
        String aut = m.path("autoridade").asText(), tm = m.path("tema").asText(), rec = m.path("recurso").asText(), dm = dia(m.path("data").asText());
        String origem = cut(dm + "|" + rec, 500);
        // zonas de tarifa sao poligonos, nao lugares (o validador ja as ignora; mensagens antigas ainda as trazem)
        if (rec.toLowerCase().contains("zonas_escalos")) { log("tema " + aut + " | " + tm + " | " + rec + ": ignorado (zonas de tarifa, nao sao lugares)"); return; }
        c.setAutoCommit(false);
        try {
            long aid = autoridade(c, aut), tid = tema(c, tm);
            List<String[]> at = q(c, 2, "SELECT id, origem FROM conjunto_versao WHERE autoridade_id = ? AND tipo = 'tema' AND tema_id = ? AND ativa = 1", aid, tid);
            if (!at.isEmpty() && at.get(0)[1] != null && at.get(0)[1].toLowerCase().contains("zonas_escalos")) {
                log("tema " + aut + " | " + tm + ": a versao " + at.get(0)[0] + " tem zonas de tarifa (lixo de uma validacao antiga): refaco");
                x(c, "DELETE FROM conjunto_versao WHERE id = ?", Long.parseLong(at.get(0)[0]));
                at = new ArrayList<>();
            }
            Long antiga = null; boolean junta = false; long vid = 0;
            if (!at.isEmpty()) {
                // um tema pode vir em varios ficheiros da mesma data (ex.: lugares_deficientes + lugares_privativos): juntam-se na mesma versao
                String[] o = (at.get(0)[1] == null ? "" : at.get(0)[1]).split("\\|", -1);
                List<String> recs = new ArrayList<>(Arrays.asList(o).subList(1, o.length));
                int cmp = dm.compareTo(o[0]);
                if (cmp < 0) { log("tema " + aut + " | " + tm + " | " + rec + ": ignorado (ja ha uma versao mais recente)"); c.rollback(); return; }
                if (cmp == 0 && recs.contains(rec)) {
                    // ja gravado: confirma que TODOS os pontos desta mensagem estao na versao (tambem quando ha varios ficheiros juntos); poe os que faltarem
                    long vv = Long.parseLong(at.get(0)[0]);
                    String[] ids = idsPontos(rec, m);
                    Set<String> existentes = new HashSet<>();
                    for (String[] l : q(c, 1, "SELECT id_externo FROM ponto_tema WHERE versao_id = ?", vv)) existentes.add(l[0]);
                    Set<String> faltam = new HashSet<>();
                    for (String id : ids) if (!existentes.contains(id)) faltam.add(id);
                    // versoes gravadas antes de os temas terem regiao: junta a regiao que a mensagem traz (so aos pontos que ainda nao a tem)
                    int nReg = completaRegiaoTemas(c, vv, m, ids);
                    String extra = nReg > 0 ? " (regiao juntada a " + nReg + " pontos)" : "";
                    if (faltam.isEmpty()) {
                        log("tema " + aut + " | " + tm + " | " + rec + ": ja estava gravado" + extra);
                        if (nReg > 0) c.commit(); else c.rollback();
                        return;
                    }
                    int n = inserePontos(c, vv, m, ids, faltam);
                    c.commit();
                    log("tema " + aut + " | " + tm + " | " + rec + ": faltavam pontos, completei a versao " + vv + " (" + n + " pontos)" + extra);
                    return;
                }
                {
                    if (cmp == 0) { junta = true; vid = Long.parseLong(at.get(0)[0]); x(c, "UPDATE conjunto_versao SET origem = ? WHERE id = ?", cut(at.get(0)[1] + "|" + rec, 500), vid); }
                    else antiga = Long.parseLong(at.get(0)[0]);
                }
            }
            if (!junta) {
                x(c, "INSERT INTO conjunto_versao(autoridade_id, tipo, tema_id, ativa, origem) VALUES (?, 'tema', ?, 0, ?)", aid, tid, origem);
                vid = Long.parseLong(q(c, 1, "SELECT MAX(id) FROM conjunto_versao WHERE autoridade_id = ? AND tipo = 'tema' AND tema_id = ?", aid, tid).get(0)[0]);
            }
            final long V = vid;
            int n = inserePontos(c, V, m, idsPontos(rec, m), null);
            if (!junta) {
                if (antiga != null) x(c, "UPDATE conjunto_versao SET ativa = 0 WHERE id = ?", antiga);
                x(c, "UPDATE conjunto_versao SET ativa = 1 WHERE id = ?", vid);
            }
            c.commit();
            log("tema " + aut + " | " + tm + " | " + rec + (junta ? " (juntei a versao " : " (versao ") + vid + "): " + n + " pontos");
        } catch (Exception e) { c.rollback(); throw e; }
    }

    /** Identificador de cada ponto da mensagem (o ponto nao traz id: deriva-se do ficheiro, nome e posicao; estavel entre importacoes). */
    static String[] idsPontos(String rec, JsonNode m) throws Exception {
        Set<String> vistos = new HashSet<>();
        String[] r = new String[m.path("pontos").size()];
        int i = 0;
        for (JsonNode p : m.path("pontos")) {
            double lat = p.path("lat").asDouble(), lon = p.path("lon").asDouble();
            String nome = p.path("nome").asText("");
            String id = sha1(rec + "|" + nome + "|" + lat + "|" + lon).substring(0, 32);
            for (int k = 2; !vistos.add(id); k++) id = sha1(rec + "|" + nome + "|" + lat + "|" + lon).substring(0, 28) + "-" + k;
            r[i++] = id;
        }
        return r;
    }
    /** Versao de tema ja gravada sem regiao nos pontos: poe a regiao que a mensagem traz (so em pontos que ainda nao a tem). Devolve quantos. */
    static int completaRegiaoTemas(Connection c, long vv, JsonNode m, String[] ids) throws Exception {
        Set<String> semReg = new HashSet<>();
        for (String[] l : q(c, 1, "SELECT id_externo FROM ponto_tema WHERE versao_id = ? AND (atributos IS NULL OR JSON_EXTRACT(atributos, '$.regiao') IS NULL)", vv)) semReg.add(l[0]);
        if (semReg.isEmpty()) return 0;
        int n = 0, i = 0;
        try (Lote l = new Lote(c, "UPDATE ponto_tema SET atributos = JSON_SET(IFNULL(atributos, JSON_OBJECT()), '$.regiao', ?) WHERE versao_id = ? AND id_externo = ?")) {
            for (JsonNode p : m.path("pontos")) {
                String id = ids[i++];
                if (!p.hasNonNull("regiao") || !semReg.contains(id)) continue;
                l.add(p.path("regiao").asText(), vv, id);
                n++;
            }
        }
        return n;
    }

    /** Grava os pontos da mensagem na versao (so os ids de 'so', se vier). */
    static int inserePontos(Connection c, long versao, JsonNode m, String[] ids, Set<String> so) throws Exception {
        int n = 0, i = 0;
        ObjectMapper om = new ObjectMapper();
        try (Lote l = new Lote(c, "INSERT INTO ponto_tema(versao_id, id_externo, nome, posicao, atributos) VALUES (?, ?, ?, " + GEO + ", ?)")) {
            for (JsonNode p : m.path("pontos")) {
                String id = ids[i++];
                if (so != null && !so.contains(id)) continue;
                double lat = p.path("lat").asDouble(), lon = p.path("lon").asDouble();
                String nome = p.path("nome").asText("");
                ObjectNode at2 = om.createObjectNode();
                if (!p.path("tipo").isMissingNode() && !p.path("tipo").isNull()) at2.put("tipo", p.path("tipo").asText());
                if (p.hasNonNull("regiao")) at2.put("regiao", p.path("regiao").asText());
                l.add(versao, id, nome.isEmpty() ? null : cut(nome, 200), "POINT(" + lon + " " + lat + ")", om.writeValueAsString(at2));
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ estado do fornecimento  ({0a.4.1.d}; UC05, FUN-11)
    static final Set<String> ESTADOS = Set.of("a_atualizar", "desatualizado", "sem_ligacao", "desligado");
    static void estado(Connection c, JsonNode m) throws Exception {
        String aut = m.path("autoridade").asText(), est = m.path("estado").asText(), tipo = m.path("tipo").asText("");
        if (aut.isEmpty() || !ESTADOS.contains(est)) return;
        String quando = ts(m.get("quando"));
        c.setAutoCommit(false);
        try {
            List<Long> ids = new ArrayList<>();
            if (aut.equals("*")) for (String[] l : q(c, 1, "SELECT id FROM fornecimento WHERE tipo_fonte = 'mapa'")) ids.add(Long.parseLong(l[0]));
            else if (doGatewaySimulado(m)) ids.add(fornecimentoSimulado(c, autoridade(c, aut)));      // o estado do gateway simulado nao mexe no fornecimento do MAP
            else ids.add(fornecimento(c, autoridade(c, aut)));
            boolean doValidador = !tipo.isEmpty() && !tipo.startsWith("tempo-real");
            String motivo = m.path("motivo").asText("");
            List<String[]> avisos = new ArrayList<>();   // {tipo, autoridade, estado, motivo}: enviados depois do commit
            for (long id : ids) {
                List<String[]> antes = q(c, 3, "SELECT f.estado, f.ultimo_erro, a.codigo FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id WHERE f.id = ?", id);
                if (!antes.isEmpty()) {
                    String[] a = antes.get(0);
                    if (!est.equals(a[0])) avisos.add(new String[] { "estado", a[2], est, motivo });
                    if (!motivo.isEmpty() && !motivo.equals(a[1]) && (doValidador || !est.equals("a_atualizar"))) avisos.add(new String[] { "erros", a[2], est, motivo });
                }
                x(c, "UPDATE fornecimento SET estado = ? WHERE id = ?", est, id);
                if (est.equals("a_atualizar") && doValidador) {
                    x(c, "UPDATE fornecimento SET ultima_atualizacao_valida = ? WHERE id = ?", quando, id);
                    String val = tipo.equals("horarios") ? data(m.path("validadeAte").asText()) : null;
                    if (val != null) x(c, "UPDATE fornecimento SET validade_horarios_ate = ? WHERE id = ?", val, id);
                }
                // ultimo erro: do validador (dado rejeitado) ou de qualquer estado que nao seja "a_atualizar" (UC05 passo 3)
                if (!motivo.isEmpty() && (doValidador || !est.equals("a_atualizar")))
                    x(c, "UPDATE fornecimento SET ultimo_erro = ?, ultimo_erro_em = ? WHERE id = ?", motivo, quando, id);
            }
            c.commit();
            for (String[] a : avisos) avisarServidor(a[0], a[1], a[2], a[3]);
            log("estado " + aut + (tipo.isEmpty() ? "" : " | " + tipo) + ": " + est + (motivo.isEmpty() ? "" : " (" + cut(motivo, 80) + ")"));
        } catch (Exception e) { c.rollback(); throw e; }
    }

    // Avisos push: se PUSH_URL e PUSH_TOKEN estiverem definidos (o endereço do servidor online e o token do Render),
    // cada mudança de estado ou erro novo de um fornecimento é enviada para PUSH_URL/api/push/evento. Sem eles, não faz nada.
    static final String PUSH_URL = System.getenv().getOrDefault("PUSH_URL", "").replaceAll("/+$", "");
    static final String PUSH_TOKEN = System.getenv().getOrDefault("PUSH_TOKEN", "");
    static void avisarServidor(String tipo, String autoridade, String estado, String motivo) {
        if (PUSH_URL.isEmpty() || PUSH_TOKEN.isEmpty()) return;
        try {
            ObjectNode corpo = new ObjectMapper().createObjectNode().put("tipo", tipo).put("autoridade", autoridade).put("estado", estado).put("motivo", motivo);
            java.net.http.HttpRequest r = java.net.http.HttpRequest.newBuilder(java.net.URI.create(PUSH_URL + "/api/push/evento"))
                .timeout(java.time.Duration.ofSeconds(90))   // o Render gratuito pode estar a acordar
                .header("Content-Type", "application/json").header("Authorization", "Bearer " + PUSH_TOKEN)
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(corpo.toString())).build();
            int cod = java.net.http.HttpClient.newHttpClient().send(r, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
            log("aviso push (" + tipo + " " + autoridade + "): " + (cod == 200 ? "enviado" : "o servidor respondeu " + cod));
        } catch (Exception e) { log("aviso push falhou: " + e.getMessage()); }
    }

    // ------------------------------------------------------------------ tempo real  ({0a.2.1.d}; FUN-09, INT-06)
    static void tempoReal(Connection c, JsonNode m) throws Exception {
        String aut = m.path("autoridade").asText(), tipo = m.path("tipo").asText();
        c.setAutoCommit(false);
        try {
            boolean sim = "simulado".equals(m.path("dado").asText());                       // vindo do gateway simulado: tipo "simulado", fornecimento proprio
            String tp = sim ? "simulado" : "observado";
            long fid = sim ? fornecimentoSimulado(c, autoridade(c, aut)) : fornecimento(c, autoridade(c, aut));
            if (sim) x(c, "UPDATE fornecimento SET ultima_atualizacao_valida = ? WHERE id = ?", ts(m.get("recebidoEm")), fid);
            if (tipo.equals("veiculos")) {
                int n = 0;
                x(c, "CREATE TEMPORARY TABLE IF NOT EXISTS tmp_veiculo (veiculo_id VARCHAR(64) NOT NULL PRIMARY KEY)");
                x(c, "DELETE FROM tmp_veiculo");
                try (Lote l = new Lote(c, "INSERT INTO veiculo_posicao(fornecimento_id, veiculo_id, rota_id_externo, viagem_id_externo, proxima_paragem_id_externo, posicao, tipo, atualizada_em) "
                        + "VALUES (?, ?, ?, ?, ?, " + GEO + ", '" + tp + "', ?) ON DUPLICATE KEY UPDATE rota_id_externo = VALUES(rota_id_externo), "
                        + "viagem_id_externo = VALUES(viagem_id_externo), proxima_paragem_id_externo = VALUES(proxima_paragem_id_externo), posicao = VALUES(posicao), "
                        + "tipo = '" + tp + "', atualizada_em = VALUES(atualizada_em)");
                     Lote t = new Lote(c, "INSERT IGNORE INTO tmp_veiculo(veiculo_id) VALUES (?)")) {
                    String recebido = ts(m.get("recebidoEm"));
                    for (JsonNode v : m.path("veiculos")) {
                        String id = cut(v.path("veiculo").asText(), 64);
                        if (id.isEmpty() || !v.has("lat") || !v.has("lon")) continue;
                        l.add(fid, id, v.hasNonNull("rota") ? cut(v.path("rota").asText(), 64) : null, v.hasNonNull("viagem") ? cut(v.path("viagem").asText(), 64) : null,
                              v.hasNonNull("paragem") ? cut(v.path("paragem").asText(), 64) : null,
                              "POINT(" + v.path("lon").asDouble() + " " + v.path("lat").asDouble() + ")", v.has("quando") ? ts(v.get("quando")) : recebido);
                        t.add(id);
                        n++;
                    }
                }
                // o feed e uma fotografia: o que ja nao aparece deixa de estar no mapa
                x(c, "DELETE FROM veiculo_posicao WHERE fornecimento_id = ? AND tipo = '" + tp + "' AND veiculo_id NOT IN (SELECT veiculo_id FROM tmp_veiculo)", fid);
                c.commit();
                log("tempo real " + aut + ": " + n + " veiculos");
            } else if (tipo.equals("atrasos")) {
                int n = 0;
                for (JsonNode a : m.path("atrasos")) {
                    if (!a.hasNonNull("viagem") || !a.hasNonNull("atrasoSeg")) continue;     // so com atraso observado (INT-06); horaPrevista nao e atraso
                    x(c, "UPDATE veiculo_posicao SET atraso_s = ? WHERE fornecimento_id = ? AND viagem_id_externo = ?", a.path("atrasoSeg").asInt(), fid, cut(a.path("viagem").asText(), 64));
                    n++;
                }
                c.commit();
                log("tempo real " + aut + ": " + n + " atrasos");
            } else c.rollback();
        } catch (Exception e) { c.rollback(); throw e; }
    }

    // ------------------------------------------------------------------ Kafka
    interface Trata { void faz(Connection c, JsonNode m) throws Exception; }
    static class Fonte {
        final String topico; final Trata t; final boolean soUltimaPorChave;
        Canal.Leitor k; boolean falhou = false;
        Fonte(String topico, Trata t, boolean soUltimaPorChave) { this.topico = topico; this.t = t; this.soUltimaPorChave = soUltimaPorChave; }

        /** Liga ao canal (via Camel). Com doInicio le tudo desde o principio; senao continua onde o grupo ficou. */
        void abre(boolean doInicio) { k = new Canal.Leitor(topico, "geotransit-gravar", doInicio, true); }

        /** Devolve true se leu alguma coisa. */
        boolean passo(Connection c, ObjectMapper om) {
            List<Canal.Msg> lista = new ArrayList<>();
            Canal.Msg m = k.ler(k.primeira ? 3000 : 500);
            while (m != null && lista.size() < 500) { lista.add(m); m = k.ler(150); }
            if (m != null) lista.add(m);
            if (lista.isEmpty()) return false;
            Set<Integer> manter = null;
            if (soUltimaPorChave) {                                    // tempo real: so interessa a ultima fotografia de cada feed
                Map<String, Integer> ultimo = new HashMap<>();
                for (int i = 0; i < lista.size(); i++) ultimo.put(lista.get(i).particao + "|" + lista.get(i).chave, i);
                manter = new HashSet<>(ultimo.values());
            }
            for (int i = 0; i < lista.size(); i++) {
                Canal.Msg r = lista.get(i);
                JsonNode msg = null;
                try {
                    msg = om.readTree(r.valor);
                    if (manter == null || manter.contains(i)) t.faz(c, msg);
                } catch (Exception e) {
                    // nada fica a meio (rollback) e a versao anterior continua ativa (DC6); regista-se o erro e segue-se para a mensagem seguinte
                    falhou = true;
                    log("ERRO em " + topico + " (offset " + r.offset + "): " + cut(String.valueOf(e), 300) + "  -> a versao anterior mantem-se");
                    try {
                        c.rollback();
                        String aut = msg == null ? "" : msg.path("autoridade").asText("");
                        if (!aut.isEmpty() && !aut.equals("*")) {
                            x(c, "UPDATE fornecimento SET ultimo_erro = ?, ultimo_erro_em = ? WHERE id = ?", "gravar na BD (" + topico + "): " + cut(String.valueOf(e), 300),
                              ts(null), fornecimento(c, autoridade(c, aut)));
                            c.commit();
                        }
                    } catch (Exception e2) { try { c.rollback(); } catch (Exception e3) { } }
                }
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ verificacao final da BD (so le)
    /** Confere a BD (versoes ativas) e escreve "BD CERTA" ou a lista do que esta mal. Devolve true se houver problemas. */
    static boolean verificaBD(Connection c) {
        List<String> prob = new ArrayList<>();
        try {
            System.out.println();
            log("==== VERIFICACAO DA BD (so le) ====");
            String hv = "FROM conjunto_versao v WHERE v.tipo = 'horarios' AND v.ativa = 1";
            for (String[] l : q(c, 8, "SELECT a.codigo, v.id, "
                + "(SELECT COUNT(*) FROM paragem p WHERE p.versao_id = v.id), "
                + "(SELECT COUNT(*) FROM rota r WHERE r.versao_id = v.id), "
                + "(SELECT COUNT(*) FROM viagem w WHERE w.versao_id = v.id), "
                + "(SELECT COUNT(*) FROM horario_paragem h JOIN viagem w ON w.id = h.viagem_id WHERE w.versao_id = v.id), "
                + "(SELECT COUNT(*) FROM paragem_regiao pr JOIN paragem p ON p.id = pr.paragem_id WHERE p.versao_id = v.id), "
                + "(SELECT COUNT(DISTINCT rr.rota_id) FROM rota_regiao rr JOIN rota r ON r.id = rr.rota_id WHERE r.versao_id = v.id) "
                + "FROM conjunto_versao v JOIN autoridade a ON a.id = v.autoridade_id WHERE v.tipo = 'horarios' AND v.ativa = 1 ORDER BY a.codigo")) {
                System.out.printf("  horarios %-26s versao %-4s paragens %6s rotas %4s viagens %5s horarios %7s | com regiao: %6s paragens, %4s rotas%n", l[0], l[1], l[2], l[3], l[4], l[5], l[6], l[7]);
                String nome = "horarios " + l[0];
                if (l[2].equals("0")) prob.add(nome + ": sem paragens");
                if (l[3].equals("0")) prob.add(nome + ": sem rotas");
                if (l[4].equals("0")) prob.add(nome + ": sem viagens");
                if (l[5].equals("0")) prob.add(nome + ": sem horarios");
                if (l[6].equals("0")) prob.add(nome + ": nenhuma paragem com regiao");
                if (l[7].equals("0")) prob.add(nome + ": nenhuma rota com regiao");
            }
            String[][] testes = {
                { "viagens sem horarios", "SELECT COUNT(*) FROM viagem w JOIN conjunto_versao v ON v.id = w.versao_id AND v.ativa = 1 WHERE NOT EXISTS (SELECT 1 FROM horario_paragem h WHERE h.viagem_id = w.id)" },
                { "rotas sem viagens", "SELECT COUNT(*) FROM rota r JOIN conjunto_versao v ON v.id = r.versao_id AND v.ativa = 1 WHERE NOT EXISTS (SELECT 1 FROM viagem w WHERE w.rota_id = r.id)" },
                { "horarios com partida antes da chegada", "SELECT COUNT(*) FROM horario_paragem h JOIN viagem w ON w.id = h.viagem_id JOIN conjunto_versao v ON v.id = w.versao_id AND v.ativa = 1 WHERE h.hora_partida < h.hora_chegada" },
                { "paragens sem nome", "SELECT COUNT(*) FROM paragem p JOIN conjunto_versao v ON v.id = p.versao_id AND v.ativa = 1 WHERE p.nome IS NULL OR TRIM(p.nome) = ''" },
                { "paragens fora de Portugal", "SELECT COUNT(*) FROM paragem p JOIN conjunto_versao v ON v.id = p.versao_id AND v.ativa = 1 WHERE ST_Latitude(p.posicao) NOT BETWEEN 36 AND 43 OR ST_Longitude(p.posicao) NOT BETWEEN -10 AND -6" },
                { "pontos de tema fora de Portugal", "SELECT COUNT(*) FROM ponto_tema p JOIN conjunto_versao v ON v.id = p.versao_id AND v.ativa = 1 WHERE ST_Latitude(p.posicao) NOT BETWEEN 36 AND 43 OR ST_Longitude(p.posicao) NOT BETWEEN -10 AND -6" },
            };
            for (String[] t : testes) {
                long n = n1(c, t[1]);
                System.out.printf("  %-45s %d%n", t[0], n);
                if (n > 0) prob.add(t[0] + ": " + n);
            }
            for (String[] l : q(c, 5, "SELECT a.codigo, t.codigo, v.id, COUNT(p.id), "
                + "SUM(JSON_EXTRACT(p.atributos, '$.regiao') IS NULL) "
                + "FROM conjunto_versao v JOIN autoridade a ON a.id = v.autoridade_id JOIN tema t ON t.id = v.tema_id "
                + "LEFT JOIN ponto_tema p ON p.versao_id = v.id WHERE v.tipo = 'tema' AND v.ativa = 1 GROUP BY a.codigo, t.codigo, v.id ORDER BY a.codigo, t.codigo")) {
                String semReg = l[4] == null ? "0" : l[4];
                System.out.printf("  tema     %-26s %-15s versao %-4s pontos %6s | sem regiao: %s%n", l[0], l[1], l[2], l[3], semReg);
                String nome = "tema " + l[0] + " | " + l[1];
                if (l[3].equals("0")) prob.add(nome + ": sem pontos");
                if (!semReg.equals("0")) prob.add(nome + ": " + semReg + " pontos sem regiao");
            }
            c.rollback();
        } catch (Exception e) {
            try { c.rollback(); } catch (Exception ignorado) { }
            prob.add("a verificacao falhou: " + e.getMessage());
        }
        if (prob.isEmpty()) log("BD CERTA.");
        else { log("BD COM PROBLEMAS:"); for (String p : prob) System.out.println("  - " + p); }
        return !prob.isEmpty();
    }

    public static void main(String[] a) throws Exception { System.exit(executar(a)); }

    static List<Fonte> fontesRT; static boolean canalRT = false;   // modo "so-tempo-real" (rota "tempo-real" do Camel)
    /** Corre o passo "gravar" (usado por main e pela rota do Camel em Ingestao.java). Devolve 0 se correu bem, 1 se houve erros. */
    static int executar(String[] a) throws Exception {
        boolean soTempoReal = Arrays.asList(a).contains("so-tempo-real");                 // rota "tempo-real" do Camel: so o tempo real e o estado dos fornecimentos
        boolean umaVez = Arrays.asList(a).contains("uma-vez") || soTempoReal, doInicio = Arrays.asList(a).contains("do-inicio");
        String url = System.getenv().getOrDefault("DB_URL", "jdbc:mysql://localhost:3306/geotransit");
        if (!url.contains("rewriteBatchedStatements")) url += (url.contains("?") ? "&" : "?") + "rewriteBatchedStatements=true&characterEncoding=UTF-8";
        String user = System.getenv().getOrDefault("DB_USER", "root"), pass = System.getenv().getOrDefault("DB_PASS", "geotransit");
        ObjectMapper om = new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxStringLength(Integer.MAX_VALUE).build()).build());

        // a ordem importa: as regioes primeiro (os horarios apontam para elas)
        List<Fonte> fontes;
        if (soTempoReal) {                   // os leitores ficam abertos entre passagens (continuam de onde ficaram)
            if (fontesRT == null) { fontesRT = List.of(new Fonte("map.estado", MapGravar::estado, false), new Fonte("map.tempo-real.validado", MapGravar::tempoReal, true)); for (Fonte f : fontesRT) f.abre(false); }
            fontes = fontesRT;
            if (!canalRT) { Canal.abrir(); canalRT = true; }
        } else fontes = List.of(
            new Fonte("map.regioes.validado", MapGravar::regioes, false),
            new Fonte("map.gtfs.validado", MapGravar::horarios, false),
            new Fonte("map.temas.validado", MapGravar::tema, false),
            new Fonte("map.estado", MapGravar::estado, false),
            new Fonte("map.tempo-real.validado", MapGravar::tempoReal, true));

        if (!soTempoReal) Canal.abrir();     // o Kafka e lido pelo Camel (Canal)
        try (Connection c = DriverManager.getConnection(url, user, pass)) {
            if (!soTempoReal) log("ligado a " + url.split("\\?")[0]);
            preparar(c);
            c.setAutoCommit(false); c.commit();
            if (!soTempoReal) for (Fonte f : fontes) f.abre(doInicio);
            int vazios = 0;
            while (true) {
                boolean algo = false;
                for (Fonte f : fontes) algo |= f.passo(c, om);
                if (algo) vazios = 0;
                else if (umaVez && ++vazios >= 2) break;
                else if (!umaVez) Thread.sleep(1500);
            }
            boolean erro = fontes.stream().anyMatch(f -> f.falhou);
            boolean bdMal = umaVez && !soTempoReal && verificaBD(c);
            if (!soTempoReal) log(erro ? "Terminou COM ERROS (ver acima)." : bdMal ? "Terminou: a BD tem problemas (ver acima)." : "Fim.");
            else for (Fonte f : fontes) f.falhou = false;
            return (erro || bdMal) ? 1 : 0;
        } finally { if (!soTempoReal) Canal.fechar(); }
    }
}
