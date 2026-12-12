import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;

// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no de ingestao)
// Papel (pattern): Filter (validar, converter para pontos e marcar o tipo "planeado"): temas do MAP (carregadores, estacionamento)
// Objeto(s) 4SRS:  {0a.4.6.c} validacao e normalizacao (parte dos temas); destino {0a.1.4.d} (dados de temas do MAP)
// UC folha (M2):   4.6 (alimenta o 1.4)
// Requisitos:      FIA-02, FUN-02, FUN-05, FUN-09
// Decisoes:        DC1, DC2, DC4, DC9
// Entrada (pipe):  map.temas
// Saida (pipe):    map.temas.validado, map.rejeitados, map.estado
// Nota:            separado do MapValidar sem mudar o comportamento
// ----------------------------------------------------------------------------------------------------------------------
public class ValidarTemas {
    // ---- Temas do MAP (carregadores, estacionamento): validar e normalizar para um formato comum de pontos ----
    static class Ponto {
        String nome = "", tipo = "", observadoEm = "", regiao = null;
        double lat, lon;
        Map<String, Object> atr = new LinkedHashMap<>();
    }
    static class ResTema {
        List<Ponto> pontos = new ArrayList<>();
        int lidas = 0, repetidos = 0;
        String ignorado = "", aviso = "";
        Map<String, Integer> rejeitados = new LinkedHashMap<>();
        Map<String, List<String>> exemplos = new LinkedHashMap<>();
        void rej(String motivo, String chave) {
            rejeitados.merge(motivo, 1, Integer::sum);
            List<String> ex = exemplos.computeIfAbsent(motivo, x -> new ArrayList<>());
            if (ex.size() < 5) ex.add(chave);
        }
    }
    // 4.6 · FIA-02: coordenadas tem de ser numeros e cair em Portugal continental
    static final Set<String> ATR_OK = new HashSet<>(Arrays.asList("cod_lugar", "tipo", "freguesia", "rua", "tipo_1", "reserva",
        "escalaotx", "referencia", "rua do par", "nº parqui", "nâº parqui", "area"));

    static Object numOuTexto(String s) {
        s = s == null ? "" : s.trim();
        try { double d = Double.parseDouble(s); return d == Math.floor(d) && Math.abs(d) < 1e12 ? (Object) (long) d : (Object) d; } catch (Exception e) { return s; }
    }
    // CSV completo (aspas, virgulas e mudancas de linha dentro de aspas)
    static List<String[]> csv(String t) {
        if (t.startsWith("﻿")) t = t.substring(1);
        List<String[]> linhas = new ArrayList<>();
        List<String> cur = new ArrayList<>();
        StringBuilder c = new StringBuilder();
        boolean asp = false;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (asp) {
                if (ch == '"') { if (i + 1 < t.length() && t.charAt(i + 1) == '"') { c.append('"'); i++; } else asp = false; }
                else c.append(ch);
            } else if (ch == '"') asp = true;
            else if (ch == ',') { cur.add(c.toString()); c.setLength(0); }
            else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < t.length() && t.charAt(i + 1) == '\n') i++;
                cur.add(c.toString()); c.setLength(0);
                if (!(cur.size() == 1 && cur.get(0).isEmpty())) linhas.add(cur.toArray(new String[0]));
                cur = new ArrayList<>();
            } else c.append(ch);
        }
        if (c.length() > 0 || !cur.isEmpty()) { cur.add(c.toString()); linhas.add(cur.toArray(new String[0])); }
        return linhas;
    }
    // "address" vem como texto de dicionario Python: {'postalCode': '4750-106', 'streetAddress': 'R...'}
    static String campoEndereco(String dict, String chave) {
        if (dict == null) return "";
        java.util.regex.Matcher m = Pattern.compile("'" + chave + "':\\s*(?:'((?:[^'\\\\]|\\\\.)*)'|\"((?:[^\"\\\\]|\\\\.)*)\")").matcher(dict);
        if (!m.find()) return "";
        String v = m.group(1) != null ? m.group(1) : m.group(2);
        return v.replace("\\'", "'").trim();
    }

    // 4.6 · FIA-02 / DC4: carregadores e parques em CSV. Sem identificador ou com coordenadas em falta/fora de Portugal -> rejeitado com motivo.
    // 4.6 · normalizacao (1.4, FUN-05): varias leituras da mesma tomada/parque -> fica so a mais recente.
    // Carregadores (uma linha por tomada) e parques de Guimaraes (varias leituras por parque: fica a mais recente)
    static void temaCsv(String txt, ResTema r) {
        List<String[]> ls = csv(txt);
        if (ls.isEmpty()) return;
        List<String> cab = new ArrayList<>(); for (String h : ls.get(0)) cab.add(h.trim());
        boolean parque = cab.contains("parkingSiteId") || cab.contains("totalSpotNumber");
        int iId = cab.indexOf("id_"), iNome = cab.indexOf("name"), iAlt = cab.indexOf("alternateName"),
            iLat = cab.indexOf("latitude"), iLon = cab.indexOf("longitude"), iObs = cab.indexOf("observationDateTime"),
            iEnd = cab.indexOf("address");
        Map<String, Ponto> m = new LinkedHashMap<>();
        for (int i = 1; i < ls.size(); i++) {
            String[] f = ls.get(i); r.lidas++;
            String chave = parque ? MapValidar.g(f, iId) : MapValidar.g(f, iNome);
            if (chave.isEmpty()) { r.rej("sem identificador", "linha " + (i + 1)); continue; }
            Double lat = MapValidar.num(MapValidar.g(f, iLat)), lon = MapValidar.num(MapValidar.g(f, iLon));
            if (lat == null || lon == null) { r.rej("coordenadas em falta ou invalidas", chave); continue; }
            if (!MapValidar.emPortugal(lat, lon)) { r.rej("coordenadas fora de Portugal", chave); continue; }
            Ponto p = new Ponto();
            p.lat = lat; p.lon = lon; p.observadoEm = MapValidar.g(f, iObs);
            String end = MapValidar.g(f, iEnd);
            String loc = campoEndereco(end, "addressLocality"); if (loc.isEmpty()) loc = campoEndereco(end, "addressRegion");
            if (parque) {
                p.tipo = "parque";
                p.nome = !MapValidar.g(f, iAlt).isEmpty() ? MapValidar.g(f, iAlt) : MapValidar.g(f, iNome);
                p.atr.put("idOrigem", chave);
                p.atr.put("morada", campoEndereco(end, "streetAddress"));
                p.atr.put("localidade", loc);
                for (String[] kv : new String[][] { { "lugaresTotal", "totalSpotNumber" }, { "lugaresLivres", "availableSpotNumber" },
                        { "lugaresOcupados", "occupiedSpotNumber" }, { "ocupacao", "occupancy" }, { "horario", "openingHours" },
                        { "tarifa", "tariff" }, { "categoria", "category" }, { "fechado", "closed" } })
                    p.atr.put(kv[0], numOuTexto(MapValidar.g(f, cab.indexOf(kv[1]))));
            } else {
                p.tipo = "carregador";
                p.nome = chave;
                int k = chave.lastIndexOf('*');
                p.atr.put("posto", k > 0 ? chave.substring(0, k) : chave);   // o ultimo numero e a tomada
                p.atr.put("estado", MapValidar.g(f, cab.indexOf("status")));
                p.atr.put("tomada", MapValidar.g(f, cab.indexOf("socketType")));
                p.atr.put("potenciaW", numOuTexto(MapValidar.g(f, cab.indexOf("electricPower"))));
                p.atr.put("tipoCorrente", MapValidar.g(f, cab.indexOf("powerType")));
                p.atr.put("operador", MapValidar.g(f, cab.indexOf("operator")));
                p.atr.put("morada", campoEndereco(end, "streetAddress"));
                p.atr.put("codigoPostal", campoEndereco(end, "postalCode"));
                p.atr.put("localidade", loc);
            }
            Ponto antigo = m.get(chave);
            if (antigo == null) m.put(chave, p);
            else { r.repetidos++; if (p.observadoEm.compareTo(antigo.observadoEm) >= 0) m.put(chave, p); }
        }
        r.pontos.addAll(m.values());
    }

    // ---- GeoJSON ----
    static void bbox(com.fasterxml.jackson.databind.JsonNode n, double[] b) {
        if (n.isArray() && n.size() >= 2 && n.get(0).isNumber()) {
            double x = n.get(0).asDouble(), y = n.get(1).asDouble();
            b[0] = Math.min(b[0], x); b[1] = Math.min(b[1], y); b[2] = Math.max(b[2], x); b[3] = Math.max(b[3], y);
        } else if (n.isArray()) for (com.fasterxml.jackson.databind.JsonNode c : n) bbox(c, b);
    }
    static String nomeDe(Map<String, String> a, String[] ordem) {
        for (String k : ordem) for (var e : a.entrySet()) if (e.getKey().equalsIgnoreCase(k) && !e.getValue().isBlank()) return e.getValue().trim();
        return "";
    }
    static void juntaPonto(ResTema r, String origem, int i, Map<String, String> atr, double lat, double lon, String conjunto, String rotulo) {
        if (!MapValidar.emPortugal(lat, lon)) { r.rej("coordenadas fora de Portugal", rotulo + " #" + (i + 1)); return; }
        Ponto p = new Ponto();
        p.lat = lat; p.lon = lon; p.tipo = "estacionamento";
        String nome = nomeDe(atr, new String[] { "Cod_Lugar", "RUA", "Rua do Par", "Rua", "Nº Parqui", "NÂº Parqui" });
        p.nome = nome.isEmpty() ? conjunto + " #" + (i + 1) : nome;
        p.atr.put("conjunto", conjunto);
        for (var e : atr.entrySet()) if (ATR_OK.contains(e.getKey().toLowerCase()) && !e.getValue().isBlank()) p.atr.put(e.getKey(), numOuTexto(e.getValue()));
        r.pontos.add(p);
    }
    // 4.6 · FIA-02 / DC4: GeoJSON do MAP. Sem geometria ou coordenadas fora de Portugal -> rejeitado com motivo.
    // 4.6 · normalizacao: poligonos passam a um ponto (centro), para o mapa e o filtro por regiao (FUN-05).
    static void temaGeoJson(com.fasterxml.jackson.databind.JsonNode j, String conjunto, ResTema r) {
        com.fasterxml.jackson.databind.JsonNode fs = j.path("features");
        for (int i = 0; i < fs.size(); i++) {
            r.lidas++;
            com.fasterxml.jackson.databind.JsonNode ft = fs.get(i);
            double[] b = { 1e18, 1e18, -1e18, -1e18 };
            bbox(ft.path("geometry").path("coordinates"), b);
            if (b[0] > b[2]) { r.rej("sem geometria", conjunto + " #" + (i + 1)); continue; }
            Map<String, String> atr = new LinkedHashMap<>();
            ft.path("properties").fields().forEachRemaining(e -> { if (!e.getValue().isNull()) atr.put(e.getKey(), e.getValue().asText()); });
            juntaPonto(r, "geojson", i, atr, (b[1] + b[3]) / 2, (b[0] + b[2]) / 2, conjunto, "ponto");
        }
    }

    // ---- Shapefile (.shp geometria + .dbf atributos + .prj sistema de coordenadas) ----
    static int le16(byte[] b, int o) { return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8; }
    static int le32(byte[] b, int o) { return le16(b, o) | le16(b, o + 2) << 16; }
    static List<Map<String, String>> dbfRegistos(byte[] b, java.nio.charset.Charset cs) {
        int n = le32(b, 4), hl = le16(b, 8), rl = le16(b, 10);
        List<String> nomes = new ArrayList<>(); List<Integer> tams = new ArrayList<>();
        for (int p = 32; p + 32 <= b.length && b[p] != 0x0D; p += 32) {
            int e = p; while (e < p + 11 && b[e] != 0) e++;
            nomes.add(new String(b, p, e - p, cs)); tams.add(b[p + 16] & 0xff);
        }
        List<Map<String, String>> res = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int o = hl + i * rl;
            if (o + rl > b.length) break;
            if (b[o] == 0x2A) { res.add(null); continue; }       // registo apagado
            Map<String, String> m = new LinkedHashMap<>();
            int c = o + 1;
            for (int k = 0; k < nomes.size(); k++) { m.put(nomes.get(k), new String(b, c, tams.get(k), cs).trim()); c += tams.get(k); }
            res.add(m);
        }
        return res;
    }
    static List<double[]> shpCentros(byte[] b) {
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(b);
        List<double[]> res = new ArrayList<>();
        int pos = 100;
        while (pos + 8 <= b.length) {
            bb.order(java.nio.ByteOrder.BIG_ENDIAN);
            int len = bb.getInt(pos + 4) * 2; pos += 8;
            if (len < 4 || pos + len > b.length) break;
            bb.order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int tipo = bb.getInt(pos);
            double[] c = null;
            if (tipo == 1 || tipo == 11 || tipo == 21) c = new double[] { bb.getDouble(pos + 4), bb.getDouble(pos + 12) };
            else if (tipo == 3 || tipo == 5 || tipo == 8 || tipo == 13 || tipo == 15 || tipo == 18 || tipo == 23 || tipo == 25 || tipo == 28)
                c = new double[] { (bb.getDouble(pos + 4) + bb.getDouble(pos + 20)) / 2, (bb.getDouble(pos + 12) + bb.getDouble(pos + 28)) / 2 };
            res.add(c);
            pos += len;
        }
        return res;
    }
    static java.nio.charset.Charset charsetDe(byte[] cpg) {
        String s = cpg == null ? "" : new String(cpg, StandardCharsets.US_ASCII).toUpperCase();
        if (s.contains("1252")) return java.nio.charset.Charset.forName("windows-1252");
        if (s.contains("8859")) return StandardCharsets.ISO_8859_1;
        return StandardCharsets.UTF_8;
    }
    // 4.6 · FIA-02 / DC4: shapefiles do MAP (geometria .shp + atributos .dbf + sistema de coordenadas .prj).
    // 4.6 · normalizacao: converte coordenadas em metros (PT-TM06) para graus WGS84 e poligonos para o centro (FUN-05).
    static void temaZip(byte[] zip, ResTema r) throws IOException {
        Map<String, byte[]> ents = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) if (!e.isDirectory()) ents.put(e.getName().toLowerCase(), in.readAllBytes());
        }
        for (String nome : new ArrayList<>(ents.keySet())) {
            if (!nome.endsWith(".shp")) continue;
            String base = nome.substring(0, nome.length() - 4);
            byte[] dbf = ents.get(base + ".dbf");
            String conj = base.substring(base.lastIndexOf('/') + 1);
            if (dbf == null) { r.rej("shapefile sem .dbf", conj); continue; }
            String prjTxt = ents.containsKey(base + ".prj") ? new String(ents.get(base + ".prj"), StandardCharsets.UTF_8) : null;
            var conv = MapValidar.conversor(prjTxt);
            boolean declaraGraus = prjTxt == null || !prjTxt.toUpperCase().contains("PROJCS");
            var convTm06 = MapValidar.conversor(MapValidar.PT_TM06);
            List<Map<String, String>> regs = dbfRegistos(dbf, charsetDe(ents.get(base + ".cpg")));
            List<double[]> cs = shpCentros(ents.get(nome));
            for (int i = 0; i < regs.size(); i++) {
                if (regs.get(i) == null) continue;
                r.lidas++;
                double[] c = i < cs.size() ? cs.get(i) : null;
                if (c == null) { r.rej("sem geometria", conj + " #" + (i + 1)); continue; }
                if (conv == null) { r.rej("sistema de coordenadas nao suportado (.prj)", conj); continue; }
                var cv = conv;
                // o .prj diz "graus" mas os numeros sao metros (acontece nos lugares gratuitos de Famalicao): assume PT-TM06
                if (declaraGraus && (Math.abs(c[0]) > 180 || Math.abs(c[1]) > 90)) {
                    cv = convTm06;
                    r.aviso = conj + ": o .prj declara graus mas as coordenadas estao em metros; convertidas como ETRS89/PT-TM06";
                }
                double[] ll = cv.apply(c);
                String rot = conj + " x=" + Math.round(c[0] * 1e4) / 1e4 + " y=" + Math.round(c[1] * 1e4) / 1e4
                    + " -> lat=" + Math.round(ll[1] * 1e5) / 1e5 + " lon=" + Math.round(ll[0] * 1e5) / 1e5
                    + (i == 0 ? " prj=" + (ents.containsKey(base + ".prj") ? new String(ents.get(base + ".prj"), StandardCharsets.UTF_8) : "(sem .prj)") : "");
                juntaPonto(r, "shp", i, regs.get(i), ll[1], ll[0], conj, rot);
            }
        }
    }
    // 4.6 · ponto de entrada da validacao de temas: escolhe o leitor pelo formato do ficheiro (CSV, GeoJSON, ZIP).
    // Resultado: pontos (nome, tipo, lat, lon) para map.temas.validado, e rejeitados com motivo para map.rejeitados (DC4, USA-04).
    // Falta: registar o motivo no fornecimento (4.1.d) e historico de versoes (FUN-02).
    static ResTema validarTema(String formato, byte[] b, String recurso, com.fasterxml.jackson.databind.ObjectMapper om) throws IOException {
        ResTema r = new ResTema();
        if (recurso.toLowerCase().contains("zonas_escalos")) { r.ignorado = "zonas de tarifa (poligonos), nao sao lugares de estacionamento"; return r; }
        String f = formato.toUpperCase();
        if (f.equals("CSV")) temaCsv(new String(b, StandardCharsets.UTF_8), r);
        else if (f.contains("GEOJSON") || f.equals("JSON")) temaGeoJson(om.readTree(b), recurso, r);
        else if (f.equals("ZIP")) temaZip(b, r);
        else r.rej("formato nao tratado: " + formato, recurso);
        return r;
    }

    /** Passo do pipeline: map.temas -> map.temas.validado. As regioes vem do ValidarRegioes (dar regiao a cada ponto). */
    /** Das mensagens de map.temas fica so a ultima de cada ficheiro. */
    static Map<String, JsonNode> escolher(ObjectMapper om, List<Canal.Msg> msgs) throws Exception {
            Map<String, JsonNode> ultimos = new LinkedHashMap<>();      // fica so a ultima mensagem de cada ficheiro
            for (Canal.Msg rec : msgs) {
                JsonNode m = om.readTree(rec.valor);
                ultimos.put(m.path("autoridade").asText() + "|" + m.path("tema").asText() + "|" + m.path("recurso").asText() + "|" + m.path("formato").asText(), m);
            }
            return ultimos;
    }
    /** Valida um ficheiro de um tema (4.6 · FIA-02): emite map.temas.validado, map.rejeitados e map.estado. */
    static void validarUm(ObjectMapper om, Map<String, JsonNode> ultimos, String chave, List<ValidarRegioes.ResRegiao> regs) throws Exception {
        {
            {
                JsonNode m = ultimos.get(chave);
                String aut = m.path("autoridade").asText(), tema = m.path("tema").asText(), fmt = m.path("formato").asText(), rec = m.path("recurso").asText();
                String cab = "[" + aut + " | " + tema + " | " + rec + " | " + fmt + "]";
                if (fmt.equalsIgnoreCase("ZIP") && ultimos.containsKey(aut + "|" + tema + "|" + rec + "|GeoJSON")) {
                    System.out.println(cab + "  ignorado: o mesmo conjunto ja veio em GeoJSON");   // evita pontos repetidos
                    return;
                }
                ResTema r = validarTema(fmt, Base64.getDecoder().decode(m.path("base64").asText()), rec, om);
                if (!r.ignorado.isEmpty()) { System.out.println(cab + "  ignorado: " + r.ignorado); return; }
                double la0 = 99, la1 = -99, lo0 = 99, lo1 = -99;
                for (Ponto p : r.pontos) { la0 = Math.min(la0, p.lat); la1 = Math.max(la1, p.lat); lo0 = Math.min(lo0, p.lon); lo1 = Math.max(lo1, p.lon); }
                System.out.printf("%s  lidas %d   validos %d   repetidos descartados %d%n", cab, r.lidas, r.pontos.size(), r.repetidos);
                if (!r.aviso.isEmpty()) System.out.println("    AVISO: " + r.aviso);
                if (!r.pontos.isEmpty()) System.out.printf("    caixa: lat %.4f a %.4f   lon %.4f a %.4f%n", la0, la1, lo0, lo1);
                // 4.6 · regra 5.4: regiao de cada ponto
                int dentro = 0;
                for (Ponto p : r.pontos) { p.regiao = ValidarRegioes.regiaoDe(regs, p.lat, p.lon); if (p.regiao != null) dentro++; }
                System.out.printf("    regioes: pontos dentro %d, fora %d%n", dentro, r.pontos.size() - dentro);
                for (var rj : r.rejeitados.entrySet()) {
                    System.out.printf("  REJEITADO %-45s %d   ex: %s%n", rj.getKey(), rj.getValue(), r.exemplos.get(rj.getKey()));
                    ObjectNode o = om.createObjectNode();
                    o.put("autoridade", aut).put("recurso", rec).put("ficheiro", rec).put("motivo", rj.getKey()).put("total", rj.getValue());
                    ArrayNode ex = o.putArray("exemplos");
                    for (String x : r.exemplos.get(rj.getKey())) ex.add(x);
                    Canal.emitir("map.rejeitados", aut, om.writeValueAsString(o));
                }
                ObjectNode ok = om.createObjectNode();
                ok.put("autoridade", aut).put("tema", tema).put("recurso", rec).put("formato", fmt).put("dado", "planeado").put("data", m.path("data").asText()).put("licenca", m.path("licenca").asText(""))
                  .put("total", r.pontos.size());
                ArrayNode arr = ok.putArray("pontos");
                for (Ponto p : r.pontos) {
                    ObjectNode o = arr.addObject();
                    // FUN-05 / 1.4: so guardamos o necessario para pôr o ponto no mapa e filtrar por regiao
                    o.put("nome", p.nome).put("tipo", p.tipo).put("lat", p.lat).put("lon", p.lon);
                    if (p.regiao != null) o.put("regiao", p.regiao); else o.putNull("regiao");
                }
                Canal.emitir("map.temas.validado", aut + "|" + tema, om.writeValueAsString(ok));
                Map<String, Integer> errosT = new LinkedHashMap<>();
                for (var rj : r.rejeitados.entrySet()) errosT.put(rec + "|" + rj.getKey(), rj.getValue());
                MapValidar.estadoFornecimento(om, aut, tema, rec, m.path("data").asText(), null, errosT);
            }
        }
    }
}
