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

// Objeto 4.6 do 4SRS: "validar e normalizar dados" ({0a.4.6.c}).
// Le map.gtfs (entregue pela importacao 4.4), valida, e escreve em map.gtfs.validado (valido)
// e map.rejeitados (invalido + motivo). Nao guarda estado proprio e pode ter replicas (DC2, DES-04).
// Tambem valida os temas do MAP (map.temas -> map.temas.validado): carregadores e estacionamento, convertidos para pontos
// com nome, tipo, latitude, longitude e atributos (objeto 1.4 do 4SRS: dados de temas do MAP).
// Marca o tipo de dado ("planeado") nos horarios e nos temas, como pede a DC2 / FUN-09.
// Valida tambem os limites das regioes (map.regioes -> map.regioes.validado), regra 5.4, e com eles da a regiao a cada paragem, rota e ponto.
// Regista em map.estado o estado, a validade (data em que acaba) e o ultimo erro de cada fornecimento ({0a.4.1.d}).
// Falta nos temas: historico de versoes (FUN-02). Licenca (CON-01): decidido deixar de fora por agora.
// Correr: java -cp "C:\kafka\libs\*" MapValidar.java
public class MapValidar {
    //LOGICA-INICIO
    // 4.6 · FIA-02: verifica formato e campos obrigatorios; um dado invalido nunca chega ao mapa nem as listas.
    // 4.6 · normalizacao: converte para um formato comum (1.0 -> 1, 8:00:00 -> 08:00:00, sem espacos).
    static final Pattern HORA = Pattern.compile("^\\d{1,3}:[0-5]\\d:[0-5]\\d$");
    static final DateTimeFormatter D8 = DateTimeFormatter.BASIC_ISO_DATE;

    static class Tabela { List<String> cab = new ArrayList<>(); List<String[]> linhas = new ArrayList<>(); }
    static class Resultado {
        byte[] zip; String validadeAte = ""; int semTracado = 0;   // viagens cujo shape_id nao existe (ficam sem tracado)
        Map<String, int[]> lidasMantidas = new LinkedHashMap<>();      // ficheiro -> {lidas, mantidas}
        Map<String, Integer> rejeitados = new LinkedHashMap<>();       // ficheiro|motivo -> total
        Map<String, List<String>> exemplos = new LinkedHashMap<>();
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
    static String escreve(String v) {
        return (v.contains(",") || v.contains("\"") || v.contains("\n")) ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }
    static LocalDate data8(String s) {
        try { return s != null && s.matches("\\d{8}") ? LocalDate.parse(s, D8) : null; } catch (Exception e) { return null; }
    }
    // "1.0" -> "1"; devolve null se nao for um inteiro
    static String inteiro(String s) {
        Double d = num(s);
        return d != null && d == Math.floor(d) && Math.abs(d) < 1e12 ? String.valueOf(d.longValue()) : null;
    }
    static Double num(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return null; } }

    static Map<String, Tabela> ler(byte[] zip) throws IOException {
        Map<String, Tabela> m = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                String cab = br.readLine();
                if (cab == null) continue;
                if (cab.startsWith("\uFEFF")) cab = cab.substring(1);
                Tabela t = new Tabela();
                t.cab = campos(cab.trim());
                String l;
                while ((l = br.readLine()) != null) if (!l.isBlank()) t.linhas.add(campos(l).toArray(new String[0]));
                m.put(e.getName(), t);
            }
        }
        return m;
    }

    static class Ctx {
        Resultado r = new Resultado();
        void rej(String ficheiro, int linha, String motivo, String chave) {
            String k = ficheiro + "|" + motivo;
            r.rejeitados.merge(k, 1, Integer::sum);
            List<String> ex = r.exemplos.computeIfAbsent(k, x -> new ArrayList<>());
            if (ex.size() < 5) ex.add(linha < 0 ? chave : "linha " + (linha + 2) + ": " + chave);   // linha < 0: o erro é do conjunto, não de uma linha
        }
    }
    static String g(String[] f, int i) { return i >= 0 && i < f.length ? f[i].trim() : ""; }

    static Resultado validar(byte[] zip) throws IOException {
        Map<String, Tabela> t = ler(zip);
        Ctx c = new Ctx();
        Map<String, List<String[]>> mantidas = new LinkedHashMap<>();
        Set<String> stopIds = new HashSet<>(), routeIds = new HashSet<>(), servicos = new HashSet<>(), tripIds = new HashSet<>(), shapeIds = new HashSet<>();
        LocalDate maxCal = null, maxExc = null;

        // 4.6 · FIA-02: paragem sem id ou sem coordenadas validas (dentro de Portugal) e rejeitada.
        Tabela st = t.get("stops.txt");
        if (st != null) {
            int a = st.cab.indexOf("stop_id"), la = st.cab.indexOf("stop_lat"), lo = st.cab.indexOf("stop_lon");
            List<String[]> ok = new ArrayList<>();
            for (int i = 0; i < st.linhas.size(); i++) {
                String[] f = st.linhas.get(i); String id = g(f, a);
                if (id.isEmpty()) { c.rej("stops.txt", i, "sem stop_id", "(vazio)"); continue; }
                Double lat = num(g(f, la)), lon = num(g(f, lo));
                if (lat == null || lon == null) { c.rej("stops.txt", i, "coordenadas em falta ou invalidas", id); continue; }
                if (lat < 36 || lat > 43 || lon < -10 || lon > -6) { c.rej("stops.txt", i, "coordenadas fora de Portugal", id); continue; }
                if (!stopIds.add(id)) { c.rej("stops.txt", i, "stop_id repetido", id); continue; }
                ok.add(f);
            }
            mantidas.put("stops.txt", ok);
        }
        // 4.6 · FIA-02: rota sem identificador ou repetida e rejeitada.
        Tabela rt = t.get("routes.txt");
        if (rt != null) {
            int a = rt.cab.indexOf("route_id");
            List<String[]> ok = new ArrayList<>();
            for (int i = 0; i < rt.linhas.size(); i++) {
                String[] f = rt.linhas.get(i); String id = g(f, a);
                if (id.isEmpty()) { c.rej("routes.txt", i, "sem route_id", "(vazio)"); continue; }
                if (!routeIds.add(id)) { c.rej("routes.txt", i, "route_id repetido", id); continue; }
                ok.add(f);
            }
            mantidas.put("routes.txt", ok);
        }
        // 4.6 · FIA-02: calendario com datas invalidas ou dias da semana diferentes de 0/1 e rejeitado.
        Tabela ca = t.get("calendar.txt");
        if (ca != null) {
            int a = ca.cab.indexOf("service_id"), s = ca.cab.indexOf("start_date"), e = ca.cab.indexOf("end_date");
            List<String[]> ok = new ArrayList<>();
            for (int i = 0; i < ca.linhas.size(); i++) {
                String[] f = ca.linhas.get(i); String id = g(f, a);
                if (id.isEmpty()) { c.rej("calendar.txt", i, "sem service_id", "(vazio)"); continue; }
                LocalDate d1 = data8(g(f, s)), d2 = data8(g(f, e));
                if (d1 == null || d2 == null) { c.rej("calendar.txt", i, "datas invalidas", id); continue; }
                if (d1.isAfter(d2)) { c.rej("calendar.txt", i, "inicio depois do fim", id); continue; }
                boolean diasOk = true;
                for (String dia : new String[] { "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday" }) {
                    int k = ca.cab.indexOf(dia);
                    String v = inteiro(g(f, k));
                    if (v == null || !(v.equals("0") || v.equals("1"))) { diasOk = false; break; }
                    f[k] = v;
                }
                if (!diasOk) { c.rej("calendar.txt", i, "dia da semana invalido (deve ser 0 ou 1)", id); continue; }
                servicos.add(id);
                if (maxCal == null || d2.isAfter(maxCal)) maxCal = d2;
                ok.add(f);
            }
            mantidas.put("calendar.txt", ok);
        }
        // 4.6 · FIA-02: excecoes de calendario (feriados): data valida e exception_type 1 ou 2.
        Tabela cd = t.get("calendar_dates.txt");
        if (cd != null) {
            int a = cd.cab.indexOf("service_id"), d = cd.cab.indexOf("date"), x = cd.cab.indexOf("exception_type");
            List<String[]> ok = new ArrayList<>();
            for (int i = 0; i < cd.linhas.size(); i++) {
                String[] f = cd.linhas.get(i); String id = g(f, a);
                if (id.isEmpty()) { c.rej("calendar_dates.txt", i, "sem service_id", "(vazio)"); continue; }
                LocalDate dt = data8(g(f, d));
                if (dt == null) { c.rej("calendar_dates.txt", i, "data invalida", id); continue; }
                String tp = inteiro(g(f, x));
                if (tp == null || (!tp.equals("1") && !tp.equals("2"))) { c.rej("calendar_dates.txt", i, "exception_type invalido", id); continue; }
                f[x] = tp;
                servicos.add(id);
                if (maxExc == null || dt.isAfter(maxExc)) maxExc = dt;
                ok.add(f);
            }
            mantidas.put("calendar_dates.txt", ok);
        }
        // 4.6 · FIA-02: tracado das linhas (shapes.txt): cada ponto com shape_id, coordenadas em Portugal e sequencia inteira.
        // Um tracado com menos de 2 pontos validos nao desenha nada e e rejeitado todo.
        Tabela sh = t.get("shapes.txt");
        if (sh != null) {
            int a = sh.cab.indexOf("shape_id"), la = sh.cab.indexOf("shape_pt_lat"), lo = sh.cab.indexOf("shape_pt_lon"), sq = sh.cab.indexOf("shape_pt_sequence");
            Map<String, List<String[]>> porId = new LinkedHashMap<>();
            for (int i = 0; i < sh.linhas.size(); i++) {
                String[] f = sh.linhas.get(i); String id = g(f, a);
                if (id.isEmpty()) { c.rej("shapes.txt", i, "sem shape_id", "(vazio)"); continue; }
                Double lat = num(g(f, la)), lon = num(g(f, lo));
                if (lat == null || lon == null) { c.rej("shapes.txt", i, "coordenadas em falta ou invalidas", id); continue; }
                if (lat < 36 || lat > 43 || lon < -10 || lon > -6) { c.rej("shapes.txt", i, "coordenadas fora de Portugal", id); continue; }
                String q = inteiro(g(f, sq));
                if (q == null || q.startsWith("-")) { c.rej("shapes.txt", i, "shape_pt_sequence invalido", id); continue; }
                f[sq] = q;
                porId.computeIfAbsent(id, x -> new ArrayList<>()).add(f);
            }
            List<String[]> ok = new ArrayList<>();
            for (Map.Entry<String, List<String[]>> e : porId.entrySet()) {
                if (e.getValue().size() < 2) { c.rej("shapes.txt", -1, "tracado com menos de 2 pontos", e.getKey()); continue; }
                shapeIds.add(e.getKey()); ok.addAll(e.getValue());
            }
            mantidas.put("shapes.txt", ok);
        }
        // 4.6 · FIA-02: viagem tem de apontar para uma rota e um servico que existem (um dado so e valido se o que o liga tambem for).
        Tabela tr = t.get("trips.txt");
        if (tr != null) {
            int r = tr.cab.indexOf("route_id"), s = tr.cab.indexOf("service_id"), a = tr.cab.indexOf("trip_id"), dr = tr.cab.indexOf("direction_id"), sp = tr.cab.indexOf("shape_id");
            List<String[]> ok = new ArrayList<>();
            for (int i = 0; i < tr.linhas.size(); i++) {
                String[] f = tr.linhas.get(i); String id = g(f, a);
                if (id.isEmpty()) { c.rej("trips.txt", i, "sem trip_id", "(vazio)"); continue; }
                if (!routeIds.contains(g(f, r))) { c.rej("trips.txt", i, "rota inexistente ou rejeitada", id); continue; }
                if (!servicos.contains(g(f, s))) { c.rej("trips.txt", i, "servico inexistente", id); continue; }
                String dir = g(f, dr);
                String dn = inteiro(dir);
                if (dn != null) { dir = dn; f[dr] = dn; }   // normaliza 0.0 -> 0
                if (!dir.isEmpty() && !dir.equals("0") && !dir.equals("1")) { c.rej("trips.txt", i, "direction_id invalido", id + " valor=[" + dir + "]"); continue; }
                if (!tripIds.add(id)) { c.rej("trips.txt", i, "trip_id repetido", id); continue; }
                // o tracado e opcional: se aponta para um que nao existe (ou foi rejeitado), a viagem fica valida mas sem tracado
                if (sp >= 0 && sp < f.length && !f[sp].trim().isEmpty() && !shapeIds.contains(f[sp].trim())) { c.r.semTracado++; f[sp] = ""; }
                ok.add(f);
            }
            mantidas.put("trips.txt", ok);
        }
        // 4.6 · FIA-02: horario tem de apontar para uma viagem e uma paragem validas, com hora e sequencia validas.
        Tabela sx = t.get("stop_times.txt");
        if (sx != null) {
            int a = sx.cab.indexOf("trip_id"), ar = sx.cab.indexOf("arrival_time"), de = sx.cab.indexOf("departure_time"),
                sp = sx.cab.indexOf("stop_id"), sq = sx.cab.indexOf("stop_sequence");
            List<String[]> ok = new ArrayList<>();
            for (int i = 0; i < sx.linhas.size(); i++) {
                String[] f = sx.linhas.get(i); String id = g(f, a);
                if (!tripIds.contains(id)) { c.rej("stop_times.txt", i, "viagem inexistente ou rejeitada", id); continue; }
                if (!stopIds.contains(g(f, sp))) { c.rej("stop_times.txt", i, "paragem inexistente ou rejeitada", id + "/" + g(f, sp)); continue; }
                String h1 = g(f, ar), h2 = g(f, de);
                if ((!h1.isEmpty() && !HORA.matcher(h1).matches()) || (!h2.isEmpty() && !HORA.matcher(h2).matches())) { c.rej("stop_times.txt", i, "hora invalida", id + " " + h1 + " " + h2); continue; }
                String q = inteiro(g(f, sq));
                if (q == null || q.startsWith("-")) { c.rej("stop_times.txt", i, "stop_sequence invalido", id); continue; }
                f[sq] = q;
                if (h1.length() == 7) f[ar] = "0" + h1;     // 8:00:00 -> 08:00:00
                if (h2.length() == 7) f[de] = "0" + h2;
                ok.add(f);
            }
            mantidas.put("stop_times.txt", ok);
        }
        // 4.6 · FIA-02: tarifas (preco do bilhete). Tarifa sem fare_id, repetida ou com preco invalido e rejeitada;
        // regra de uma tarifa inexistente (ou rejeitada) e rejeitada. A zona de cada paragem (zone_id) segue tal como vem.
        Set<String> fareIds = new HashSet<>();
        Tabela fa = t.get("fare_attributes.txt");
        if (fa != null) {
            int a = fa.cab.indexOf("fare_id"), pr = fa.cab.indexOf("price");
            List<String[]> ok = new ArrayList<>();
            for (int i = 0; i < fa.linhas.size(); i++) {
                String[] f = fa.linhas.get(i); String id = g(f, a);
                if (id.isEmpty()) { c.rej("fare_attributes.txt", i, "sem fare_id", "(vazio)"); continue; }
                Double v = num(g(f, pr));
                if (v == null || v < 0 || v > 1000) { c.rej("fare_attributes.txt", i, "preco em falta ou invalido", id); continue; }
                if (!fareIds.add(id)) { c.rej("fare_attributes.txt", i, "fare_id repetido", id); continue; }
                ok.add(f);
            }
            mantidas.put("fare_attributes.txt", ok);
        }
        Tabela fr = t.get("fare_rules.txt");
        if (fr != null) {
            int a = fr.cab.indexOf("fare_id");
            List<String[]> ok = new ArrayList<>();
            for (int i = 0; i < fr.linhas.size(); i++) {
                String[] f = fr.linhas.get(i); String id = g(f, a);
                if (!fareIds.contains(id)) { c.rej("fare_rules.txt", i, "tarifa inexistente ou rejeitada", id.isEmpty() ? "(vazio)" : id); continue; }
                ok.add(f);
            }
            mantidas.put("fare_rules.txt", ok);
        }
        // 4.6 / 4.4 · FUN-11: validade restante dos horarios = fim declarado do feed (feed_info) ou, se faltar,
        // fim dos calendarios dos servicos. Horarios expirados NAO sao rejeitados: ficam guardados e o painel (5.1) assinala (regra 5.3).
        // validade dos horarios: fim declarado do feed, ou fim dos calendarios
        LocalDate fim = null;
        Tabela fi = t.get("feed_info.txt");
        if (fi != null && !fi.linhas.isEmpty()) fim = data8(g(fi.linhas.get(0), fi.cab.indexOf("feed_end_date")));
        if (fim == null) fim = maxCal != null ? maxCal : maxExc;
        c.r.validadeAte = fim == null ? "" : fim.toString();

        // ZIP so com o que passou
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(saida)) {
            for (var e : t.entrySet()) {
                List<String[]> ok = e.getKey().equals("feed_info.txt") ? e.getValue().linhas : mantidas.get(e.getKey());
                if (ok == null) continue;
                c.r.lidasMantidas.put(e.getKey(), new int[] { e.getValue().linhas.size(), ok.size() });
                out.putNextEntry(new ZipEntry(e.getKey()));
                Writer w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8), 1 << 16);
                w.write(String.join(",", e.getValue().cab) + "\n");
                for (String[] f : ok) {
                    StringBuilder sb = new StringBuilder();
                    for (int k = 0; k < f.length; k++) { if (k > 0) sb.append(','); sb.append(escreve(f[k].trim())); }
                    w.write(sb.append('\n').toString());
                }
                w.flush();
                out.closeEntry();
            }
        }
        c.r.zip = saida.toByteArray();
        return c.r;
    }
    //LOGICA-FIM

    //TEMAS-INICIO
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
    static boolean emPortugal(double lat, double lon) { return lat >= 36 && lat <= 43 && lon >= -10 && lon <= -6; }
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
            String chave = parque ? g(f, iId) : g(f, iNome);
            if (chave.isEmpty()) { r.rej("sem identificador", "linha " + (i + 1)); continue; }
            Double lat = num(g(f, iLat)), lon = num(g(f, iLon));
            if (lat == null || lon == null) { r.rej("coordenadas em falta ou invalidas", chave); continue; }
            if (!emPortugal(lat, lon)) { r.rej("coordenadas fora de Portugal", chave); continue; }
            Ponto p = new Ponto();
            p.lat = lat; p.lon = lon; p.observadoEm = g(f, iObs);
            String end = g(f, iEnd);
            String loc = campoEndereco(end, "addressLocality"); if (loc.isEmpty()) loc = campoEndereco(end, "addressRegion");
            if (parque) {
                p.tipo = "parque";
                p.nome = !g(f, iAlt).isEmpty() ? g(f, iAlt) : g(f, iNome);
                p.atr.put("idOrigem", chave);
                p.atr.put("morada", campoEndereco(end, "streetAddress"));
                p.atr.put("localidade", loc);
                for (String[] kv : new String[][] { { "lugaresTotal", "totalSpotNumber" }, { "lugaresLivres", "availableSpotNumber" },
                        { "lugaresOcupados", "occupiedSpotNumber" }, { "ocupacao", "occupancy" }, { "horario", "openingHours" },
                        { "tarifa", "tariff" }, { "categoria", "category" }, { "fechado", "closed" } })
                    p.atr.put(kv[0], numOuTexto(g(f, cab.indexOf(kv[1]))));
            } else {
                p.tipo = "carregador";
                p.nome = chave;
                int k = chave.lastIndexOf('*');
                p.atr.put("posto", k > 0 ? chave.substring(0, k) : chave);   // o ultimo numero e a tomada
                p.atr.put("estado", g(f, cab.indexOf("status")));
                p.atr.put("tomada", g(f, cab.indexOf("socketType")));
                p.atr.put("potenciaW", numOuTexto(g(f, cab.indexOf("electricPower"))));
                p.atr.put("tipoCorrente", g(f, cab.indexOf("powerType")));
                p.atr.put("operador", g(f, cab.indexOf("operator")));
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
        if (!emPortugal(lat, lon)) { r.rej("coordenadas fora de Portugal", rotulo + " #" + (i + 1)); return; }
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
    static double prjNum(String prj, String nome, double def) {
        java.util.regex.Matcher m = Pattern.compile("(?i)PARAMETER\\[\"" + nome + "\",\\s*([-0-9.eE]+)\\]").matcher(prj);
        return m.find() ? Double.parseDouble(m.group(1)) : def;
    }
    // Devolve (x,y) -> (lon,lat) em graus; null se o sistema de coordenadas nao for suportado.
    static java.util.function.Function<double[], double[]> conversor(String prj) {
        if (prj == null || prj.isBlank()) return v -> v;
        String u = prj.toUpperCase();
        if (!u.contains("PROJCS")) return u.contains("GEOGCS") ? v -> v : null;
        if (!u.contains("TRANSVERSE_MERCATOR") || !(u.contains("METRE") || u.contains("METER"))) return null;
        java.util.regex.Matcher sm = Pattern.compile("(?i)SPHEROID\\[\"[^\"]*\",\\s*([0-9.]+),\\s*([0-9.]+)").matcher(prj);
        if (!sm.find()) return null;
        final double a = Double.parseDouble(sm.group(1)), f = 1 / Double.parseDouble(sm.group(2));
        final double fe = prjNum(prj, "False_Easting", 0), fn = prjNum(prj, "False_Northing", 0),
            lon0 = Math.toRadians(prjNum(prj, "Central_Meridian", 0)), k0 = prjNum(prj, "Scale_Factor", 1),
            lat0 = Math.toRadians(prjNum(prj, "Latitude_Of_Origin", 0));
        final double e2 = 2 * f - f * f, ep2 = e2 / (1 - e2);
        final double e4 = e2 * e2, e6 = e4 * e2;
        java.util.function.DoubleUnaryOperator arco = p -> a * ((1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256) * p
            - (3 * e2 / 8 + 3 * e4 / 32 + 45 * e6 / 1024) * Math.sin(2 * p) + (15 * e4 / 256 + 45 * e6 / 1024) * Math.sin(4 * p)
            - (35 * e6 / 3072) * Math.sin(6 * p));
        final double m0 = arco.applyAsDouble(lat0);
        final double e1 = (1 - Math.sqrt(1 - e2)) / (1 + Math.sqrt(1 - e2));
        return v -> {
            double mm = m0 + (v[1] - fn) / k0;
            double mu = mm / (a * (1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256));
            double p1 = mu + (3 * e1 / 2 - 27 * Math.pow(e1, 3) / 32) * Math.sin(2 * mu) + (21 * e1 * e1 / 16 - 55 * Math.pow(e1, 4) / 32) * Math.sin(4 * mu)
                + (151 * Math.pow(e1, 3) / 96) * Math.sin(6 * mu) + (1097 * Math.pow(e1, 4) / 512) * Math.sin(8 * mu);
            double s = Math.sin(p1), cs = Math.cos(p1), tn = Math.tan(p1);
            double c1 = ep2 * cs * cs, t1 = tn * tn, n1 = a / Math.sqrt(1 - e2 * s * s), r1 = a * (1 - e2) / Math.pow(1 - e2 * s * s, 1.5);
            double d = (v[0] - fe) / (n1 * k0);
            double lat = p1 - (n1 * tn / r1) * (d * d / 2 - (5 + 3 * t1 + 10 * c1 - 4 * c1 * c1 - 9 * ep2) * Math.pow(d, 4) / 24
                + (61 + 90 * t1 + 298 * c1 + 45 * t1 * t1 - 252 * ep2 - 3 * c1 * c1) * Math.pow(d, 6) / 720);
            double lon = lon0 + (d - (1 + 2 * t1 + c1) * Math.pow(d, 3) / 6
                + (5 - 2 * c1 + 28 * t1 - 3 * c1 * c1 + 8 * ep2 + 24 * t1 * t1) * Math.pow(d, 5) / 120) / cs;
            return new double[] { Math.toDegrees(lon), Math.toDegrees(lat) };
        };
    }
    // Sistema de coordenadas oficial de Portugal continental (ETRS89 / PT-TM06, EPSG:3763)
    static final String PT_TM06 = "PROJCS[\"ETRS_1989_Portugal_TM06\",GEOGCS[\"GCS_ETRS_1989\",DATUM[\"D_ETRS_1989\",SPHEROID[\"GRS_1980\",6378137.0,298.257222101]],"
        + "PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]],PROJECTION[\"Transverse_Mercator\"],PARAMETER[\"False_Easting\",0.0],"
        + "PARAMETER[\"False_Northing\",0.0],PARAMETER[\"Central_Meridian\",-8.13310833333333],PARAMETER[\"Scale_Factor\",1.0],"
        + "PARAMETER[\"Latitude_Of_Origin\",39.6682583333333],UNIT[\"Meter\",1.0]]";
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
            var conv = conversor(prjTxt);
            boolean declaraGraus = prjTxt == null || !prjTxt.toUpperCase().contains("PROJCS");
            var convTm06 = conversor(PT_TM06);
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
    //TEMAS-FIM

    //REGIOES-INICIO
    // ---- Regioes (regra 5.4): validar e normalizar os limites dos concelhos ----
    // 4.6 · FIA-02: cada regiao tem de ter nome e pelo menos um poligono valido (aneis fechados, com 4+ pontos, sem
    // cruzamentos, dentro de Portugal). 4.6 · normalizacao: converte de metros (EPSG:3763) para graus WGS84 e escreve em WKT.
    static String nomeBonito(String s) {
        StringBuilder sb = new StringBuilder();
        for (String w : s.trim().toLowerCase().split("\\s+")) {
            if (sb.length() > 0) sb.append(' ');
            boolean peq = w.equals("de") || w.equals("do") || w.equals("da") || w.equals("dos") || w.equals("das") || w.equals("e");
            sb.append(peq || w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return sb.toString();
    }
    static class ResRegiao { String nome, codigo, cim, wkt; int poligonos, pontos; double[] caixa = { 99, 99, -99, -99 }; List<List<List<double[]>>> pols = new ArrayList<>(); }
    static class ResRegioes {
        List<ResRegiao> validas = new ArrayList<>();
        Map<String, Integer> rejeitados = new LinkedHashMap<>();
        Map<String, List<String>> exemplos = new LinkedHashMap<>();
        void rej(String motivo, String chave) {
            rejeitados.merge(motivo, 1, Integer::sum);
            List<String> ex = exemplos.computeIfAbsent(motivo, x -> new ArrayList<>());
            if (ex.size() < 5) ex.add(chave);
        }
    }
    static double areaAssinada(List<double[]> r) {
        double s = 0;
        for (int i = 0; i + 1 < r.size(); i++) s += r.get(i)[0] * r.get(i + 1)[1] - r.get(i + 1)[0] * r.get(i)[1];
        return s / 2;
    }
    static double orient(double[] a, double[] b, double[] c) { return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]); }
    static boolean autoIntersecta(List<double[]> r) {
        int n = r.size() - 1;                                    // numero de segmentos
        for (int i = 0; i < n; i++) {
            double[] a = r.get(i), b = r.get(i + 1);
            for (int j = i + 2; j < n; j++) {
                if (i == 0 && j == n - 1) continue;                // primeiro e ultimo segmento partilham o ponto de fecho
                double[] c = r.get(j), d = r.get(j + 1);
                if (Math.max(a[0], b[0]) < Math.min(c[0], d[0]) || Math.max(c[0], d[0]) < Math.min(a[0], b[0])
                    || Math.max(a[1], b[1]) < Math.min(c[1], d[1]) || Math.max(c[1], d[1]) < Math.min(a[1], b[1])) continue;
                if (orient(a, b, c) * orient(a, b, d) < 0 && orient(c, d, a) * orient(c, d, b) < 0) return true;
            }
        }
        return false;
    }
    static ResRegioes validarRegioes(com.fasterxml.jackson.databind.JsonNode msg) {
        ResRegioes res = new ResRegioes();
        String crs = msg.path("crs").asText();
        var conv = crs.equals("EPSG:3763") ? conversor(PT_TM06) : crs.equals("EPSG:4326") ? conversor(null) : null;
        for (com.fasterxml.jackson.databind.JsonNode rg : msg.path("regioes")) {
            String nomeOrig = rg.path("nome").asText().trim();
            if (nomeOrig.isEmpty()) { res.rej("regiao sem nome", "codigo " + rg.path("codigo").asText()); continue; }
            String nome = nomeBonito(nomeOrig);
            if (conv == null) { res.rej("sistema de coordenadas nao suportado: " + crs, nome); continue; }
            ResRegiao r = new ResRegiao();
            r.nome = nome; r.codigo = rg.path("codigo").asText(); r.cim = nomeBonito(rg.path("cim").asText());
            StringBuilder wkt = new StringBuilder("MULTIPOLYGON(");
            int pi = 0;
            for (com.fasterxml.jackson.databind.JsonNode pol : rg.path("poligonos")) {
                pi++;
                List<List<double[]>> aneis = new ArrayList<>();
                boolean ok = true;
                int ai = 0;
                for (com.fasterxml.jackson.databind.JsonNode ring : pol) {
                    ai++;
                    String onde = nome + " poligono " + pi + (ai == 1 ? " (exterior)" : " (buraco " + (ai - 1) + ")");
                    List<double[]> pts = new ArrayList<>(), orig = new ArrayList<>();
                    for (com.fasterxml.jackson.databind.JsonNode c : ring) { orig.add(new double[] { c.get(0).asDouble(), c.get(1).asDouble() }); pts.add(conv.apply(orig.get(orig.size() - 1))); }
                    String motivo = null;
                    if (pts.size() < 4) motivo = "anel com menos de 4 pontos";
                    else if (orig.get(0)[0] != orig.get(orig.size() - 1)[0] || orig.get(0)[1] != orig.get(orig.size() - 1)[1]) motivo = "anel nao fechado";
                    else if (pts.stream().anyMatch(q -> !emPortugal(q[1], q[0]))) motivo = "coordenadas fora de Portugal";
                    else if (Math.abs(areaAssinada(pts)) < 1e-12) motivo = "area nula";
                    else if (autoIntersecta(pts)) motivo = "poligono invalido (cruza-se a si proprio)";
                    if (motivo != null) { res.rej(motivo, onde); if (ai == 1) { ok = false; break; } else continue; }   // buraco invalido: descarta-se so o buraco
                    boolean ccw = areaAssinada(pts) > 0;
                    if (ccw != (ai == 1)) Collections.reverse(pts);    // exterior anti-horario, buracos horarios
                    aneis.add(pts);
                }
                if (!ok || aneis.isEmpty()) continue;
                if (r.poligonos > 0) wkt.append(',');
                wkt.append('(');
                for (int k = 0; k < aneis.size(); k++) {
                    if (k > 0) wkt.append(',');
                    wkt.append('(');
                    for (int q = 0; q < aneis.get(k).size(); q++) {
                        double[] p = aneis.get(k).get(q);
                        if (q > 0) wkt.append(',');
                        wkt.append(String.format(Locale.ROOT, "%.6f %.6f", p[0], p[1]));
                        r.pontos++;
                        r.caixa[0] = Math.min(r.caixa[0], p[1]); r.caixa[1] = Math.min(r.caixa[1], p[0]);
                        r.caixa[2] = Math.max(r.caixa[2], p[1]); r.caixa[3] = Math.max(r.caixa[3], p[0]);
                    }
                    wkt.append(')');
                }
                wkt.append(')');
                r.pols.add(aneis);
                r.poligonos++;
            }
            if (r.poligonos == 0) { res.rej("regiao sem nenhum poligono valido", nome); continue; }
            r.wkt = wkt.append(')').toString();
            res.validas.add(r);
        }
        return res;
    }
    // ---- Regiao de cada paragem, rota e ponto (4.6 normalizacao; regra 5.4; objeto {0a.1.1.d} guarda "as regioes que cada rota e paragem servem") ----
    static boolean noAnel(List<double[]> r, double lon, double lat) {
        boolean dentro = false;
        for (int i = 0, j = r.size() - 1; i < r.size(); j = i++) {
            double[] a = r.get(i), b = r.get(j);
            if ((a[1] > lat) != (b[1] > lat) && lon < (b[0] - a[0]) * (lat - a[1]) / (b[1] - a[1]) + a[0]) dentro = !dentro;
        }
        return dentro;
    }
    // Devolve o nome da regiao onde o ponto cai (ou null se cair fora das regioes)
    static String regiaoDe(List<ResRegiao> regs, double lat, double lon) {
        if (regs == null) return null;
        for (ResRegiao g : regs) {
            if (lat < g.caixa[0] || lat > g.caixa[2] || lon < g.caixa[1] || lon > g.caixa[3]) continue;
            for (List<List<double[]>> pol : g.pols) {
                if (!noAnel(pol.get(0), lon, lat)) continue;
                boolean buraco = false;
                for (int k = 1; k < pol.size(); k++) if (noAnel(pol.get(k), lon, lat)) { buraco = true; break; }
                if (!buraco) return g.nome;
            }
        }
        return null;
    }
    static class RegGtfs {
        Map<String, String> paragem = new LinkedHashMap<>();            // stop_id -> regiao (null = fora)
        Map<String, TreeSet<String>> rota = new LinkedHashMap<>();      // route_id -> regioes que serve
        int pDentro, pFora, rDentro, rFora;
    }
    // Regra 5.4: uma rota serve a regiao se tiver pelo menos uma paragem dentro dos seus limites.
    static RegGtfs regioesGtfs(byte[] zip, List<ResRegiao> regs, boolean cim) throws IOException {
        RegGtfs g = new RegGtfs();
        Map<String, Tabela> t = ler(zip);
        Tabela s = t.get("stops.txt"), tr = t.get("trips.txt"), st = t.get("stop_times.txt"), ro = t.get("routes.txt");
        if (regs == null || s == null || tr == null || st == null || ro == null) return g;
        int si = s.cab.indexOf("stop_id"), la = s.cab.indexOf("stop_lat"), lo = s.cab.indexOf("stop_lon");
        for (String[] f : s.linhas) {
            Double lat = num(g(f, la)), lon = num(g(f, lo));
            String reg = lat == null || lon == null ? null : regiaoDe(regs, lat, lon);
            g.paragem.put(g(f, si), reg);
            if (reg != null) g.pDentro++; else g.pFora++;
        }
        int ti = tr.cab.indexOf("trip_id"), tr_r = tr.cab.indexOf("route_id");
        Map<String, String> viagemRota = new HashMap<>();
        for (String[] f : tr.linhas) viagemRota.put(g(f, ti), g(f, tr_r));
        int sti = st.cab.indexOf("trip_id"), sts = st.cab.indexOf("stop_id");
        // Rotas de municipio: uma rota pertence a uma regiao so se a MAIORIA das suas paragens (as distintas, mesmo as que ficam fora de qualquer regiao) estiver nela.
        Map<String, Set<String>> paragensDaRota = new HashMap<>();
        Map<String, Map<String, Set<String>>> porRegiao = new HashMap<>();
        for (String[] f : st.linhas) {
            String paragem = g(f, sts), rota = viagemRota.get(g(f, sti));
            if (rota == null) continue;
            paragensDaRota.computeIfAbsent(rota, x -> new HashSet<>()).add(paragem);
            String reg = g.paragem.get(paragem);
            if (reg != null) porRegiao.computeIfAbsent(rota, x -> new HashMap<>()).computeIfAbsent(reg, x -> new HashSet<>()).add(paragem);
        }
        // (as CIM, Cavado e Ave, atravessam varios concelhos: ficam com qualquer paragem na regiao)
        for (var e : porRegiao.entrySet()) {
            int total = paragensDaRota.get(e.getKey()).size();
            for (var r : e.getValue().entrySet())
                if (cim || r.getValue().size() * 2 > total) g.rota.computeIfAbsent(e.getKey(), x -> new TreeSet<>()).add(r.getKey());
        }
        int ri = ro.cab.indexOf("route_id");
        for (String[] f : ro.linhas) { if (g.rota.containsKey(g(f, ri))) g.rDentro++; else g.rFora++; }
        return g;
    }

    // 4.6 · {0a.4.1.d}: a validacao regista no fornecimento a data da ultima atualizacao valida, a validade dos horarios, o estado
    // "a atualizar" e o motivo dos dados recusados (FIA-03, FUN-11, DC4). Vai pelo topico map.estado.
    static void estadoFornecimento(ObjectMapper om, String aut, String tipo, String recurso, String data,
                                   String validadeAte, Map<String, Integer> erros) throws Exception {
        estadoFornecimento(om, aut, tipo, recurso, data, validadeAte, erros, null);
    }
    // "ficheiro|motivo" + total + exemplos ("linha N: valor") -> "ficheiro, linha N: motivo [valor] (total)"
    static String textoErro(String chave, int total, Map<String, List<String>> exemplos) {
        String[] fm = chave.split("\\|", 2);
        String linha = "", valor = "";
        List<String> exs = exemplos == null ? null : exemplos.get(chave);
        if (exs != null && !exs.isEmpty()) {
            String x = exs.get(0);
            if (x.startsWith("linha ") && x.contains(": ")) { linha = ", " + x.substring(0, x.indexOf(": ")); x = x.substring(x.indexOf(": ") + 2); }
            if (!x.isBlank()) valor = " [" + x + "]";
        }
        return fm[0] + linha + ": " + (fm.length > 1 ? fm[1] : fm[0]) + valor + " (" + total + ")";
    }
    // ultimo erro no formato "ficheiro, linha N: motivo [valor] (total)"; o servidor separa-o em campos para o painel (UC05 passo 3, USA-04)
    static void estadoFornecimento(ObjectMapper om, String aut, String tipo, String recurso, String data,
                                   String validadeAte, Map<String, Integer> erros, Map<String, List<String>> exemplos) throws Exception {
        ObjectNode o = om.createObjectNode();
        o.put("fonte", "MAP").put("autoridade", aut).put("tipo", tipo).put("recurso", recurso).put("estado", "a_atualizar")
         .put("ultimaAtualizacaoValida", data).put("quando", Instant.now().toString());
        if (validadeAte != null && !validadeAte.isEmpty()) o.put("validadeAte", validadeAte);     // o painel (5.1) e que compara com os 15 dias (regra 5.3)
        ArrayNode ex = o.putArray("erros");
        String ultimo = null;
        for (var e : erros.entrySet()) {
            String[] fm = e.getKey().split("\\|", 2);
            ex.addObject().put("ficheiro", fm[0]).put("motivo", fm.length > 1 ? fm[1] : fm[0]).put("total", e.getValue());
            if (ultimo == null) ultimo = textoErro(e.getKey(), e.getValue(), exemplos);
        }
        if (ultimo != null) o.put("motivo", ultimo);                    // ultimo erro, para o painel (UC05 passo 3)
        Canal.enviar("map.estado", aut, om.writeValueAsString(o));
    }
    //REGIOES-FIM

    // ====================================================================================================================
    // Tempo real (4.6 · FIA-02, FIA-03, DES-01): le map.tempo-real (feeds GTFS-Realtime tal como chegaram, entregues pela 4.4/4.5), valida e escreve em
    // map.tempo-real.validado (valido) e map.rejeitados (invalido + motivo). Marca o tipo de dado "observado" (DC2 / FUN-09).
    // Supervisao do feed (FIA-03): mais de 60 s sem dados novos = "desatualizado" (map.estado); a gravacao deixa entao o mapa sem posicoes observadas.
    // O feed GTFS-Realtime e Protocol Buffers; para nao precisar de bibliotecas extra le-se aqui so os campos que interessam.
    // ====================================================================================================================
    static final long MAX_IDADE_FEED_S = 60;         // {0a.4.5.c} supervisao (FIA-03): 60 s sem dados novos = desatualizado
    static final long MAX_IDADE_POSICAO_S = 600;     // posicao com mais de 10 min nao e tempo real
    static final long MAX_ATRASO_S = 6 * 3600;       // atraso fora disto e erro de dados

    // ---- Leitor minimo de Protocol Buffers ----
    static class Pb {
        final byte[] b; int p; final int fim;
        int campo, tipo, ini, len; long valor;
        Pb(byte[] b, int p, int fim) { this.b = b; this.p = p; this.fim = fim; }
        long varint() {
            long r = 0; int s = 0;
            while (true) {
                if (p >= fim || s > 63) throw new IllegalStateException("protobuf truncado");
                int x = b[p++] & 0xff;
                r |= (long) (x & 0x7f) << s;
                if ((x & 0x80) == 0) return r;
                s += 7;
            }
        }
        boolean proximo() {
            if (p >= fim) return false;
            long k = varint();
            campo = (int) (k >>> 3); tipo = (int) (k & 7);
            switch (tipo) {
                case 0 -> valor = varint();
                case 1 -> { if (p + 8 > fim) throw new IllegalStateException("protobuf truncado"); valor = 0; for (int i = 7; i >= 0; i--) valor = (valor << 8) | (b[p + i] & 0xff); p += 8; }
                case 2 -> { len = (int) varint(); if (len < 0 || p + len > fim) throw new IllegalStateException("protobuf truncado"); ini = p; p += len; }
                case 5 -> { if (p + 4 > fim) throw new IllegalStateException("protobuf truncado"); valor = 0; for (int i = 3; i >= 0; i--) valor = (valor << 8) | (b[p + i] & 0xff); p += 4; }
                default -> throw new IllegalStateException("tipo protobuf " + tipo);
            }
            return true;
        }
        Pb sub() { return new Pb(b, ini, ini + len); }
        String texto() { return new String(b, ini, len, StandardCharsets.UTF_8); }
        float f32() { return Float.intBitsToFloat((int) valor); }
    }

    static class ResRT {
        long tsFeed; int lidos; ArrayNode itens; Map<String, Integer> rej = new LinkedHashMap<>();
        void rej(String m) { rej.merge(m, 1, Integer::sum); }
        int rejeitados() { return rej.values().stream().mapToInt(Integer::intValue).sum(); }
    }

    // {0a.4.4.c} + {0a.4.6.c}: posicoes dos veiculos. Cada veiculo precisa de posicao dentro de Portugal e de ser recente.
    static void veiculo(Pb v, String idEntidade, ObjectMapper om, ResRT r, long agora) {
        String id = null, viagem = null, rota = null, paragem = null; Double lat = null, lon = null; Float rumo = null, vel = null; long ts = 0; Long estadoParagem = null;
        while (v.proximo()) {
            if (v.campo == 1 && v.tipo == 2) { Pb t = v.sub(); while (t.proximo()) { if (t.campo == 1 && t.tipo == 2) viagem = t.texto(); else if (t.campo == 5 && t.tipo == 2) rota = t.texto(); } }
            else if (v.campo == 2 && v.tipo == 2) { Pb t = v.sub(); while (t.proximo()) { if (t.campo == 1 && t.tipo == 5) lat = (double) t.f32(); else if (t.campo == 2 && t.tipo == 5) lon = (double) t.f32(); else if (t.campo == 3 && t.tipo == 5) rumo = t.f32(); else if (t.campo == 5 && t.tipo == 5) vel = t.f32(); } }
            else if (v.campo == 5 && v.tipo == 0) ts = v.valor;
            else if (v.campo == 4 && v.tipo == 0) estadoParagem = v.valor;       // 0 a chegar, 1 parado na paragem, 2 a caminho da paragem
            else if (v.campo == 7 && v.tipo == 2) paragem = v.texto();           // 2.1.d: guarda a proxima paragem do veiculo
            else if (v.campo == 8 && v.tipo == 2) { Pb t = v.sub(); while (t.proximo()) { if (t.campo == 1 && t.tipo == 2) id = t.texto(); else if (t.campo == 2 && t.tipo == 2 && id == null) id = t.texto(); } }
        }
        r.lidos++;
        if (id == null) id = idEntidade;
        if (lat == null || lon == null) { r.rej("sem posicao"); return; }
        if (!emPortugal(lat, lon)) { r.rej("fora de Portugal"); return; }
        if (ts > 0 && agora - ts > MAX_IDADE_POSICAO_S) { r.rej("posicao com mais de 10 min"); return; }
        ObjectNode o = r.itens.addObject();
        o.put("veiculo", id);
        if (rota != null) o.put("rota", rota);
        if (viagem != null) o.put("viagem", viagem);
        if (paragem != null) {
            o.put("paragem", paragem);
            if (estadoParagem != null) o.put("estadoParagem", estadoParagem == 1 ? "parado" : estadoParagem == 0 ? "a_chegar" : "a_caminho");
        }
        o.put("lat", Math.round(lat * 1e6) / 1e6).put("lon", Math.round(lon * 1e6) / 1e6);
        if (rumo != null) o.put("rumo", Math.round(rumo));
        if (vel != null) o.put("velocidadeMs", Math.round(vel * 10) / 10.0);
        if (ts > 0) o.put("quando", ts);
    }

    // {0a.4.4.c} + {0a.4.6.c}: atrasos. Por viagem: atraso na proxima paragem prevista (segundos; negativo = adiantado).
    static void atraso(Pb u, String idEntidade, ObjectMapper om, ResRT r) {
        String viagem = null, rota = null, paragem = null; Long atraso = null, hora = null; int previsoes = 0; Long atrasoViagem = null; long ts = 0;
        while (u.proximo()) {
            if (u.campo == 1 && u.tipo == 2) { Pb t = u.sub(); while (t.proximo()) { if (t.campo == 1 && t.tipo == 2) viagem = t.texto(); else if (t.campo == 5 && t.tipo == 2) rota = t.texto(); } }
            else if (u.campo == 2 && u.tipo == 2) {
                previsoes++;
                Pb t = u.sub(); String stop = null; Long d = null, h = null;
                while (t.proximo()) {
                    if (t.campo == 4 && t.tipo == 2) stop = t.texto();
                    else if ((t.campo == 2 || t.campo == 3) && t.tipo == 2) {
                        Pb e = t.sub();
                        while (e.proximo()) {
                            if (e.campo == 1 && e.tipo == 0 && d == null) d = (long) (int) e.valor;       // atraso em segundos
                            else if (e.campo == 2 && e.tipo == 0 && h == null) h = e.valor;               // ou so a hora prevista
                        }
                    }
                }
                if (atraso == null && hora == null && (d != null || h != null)) { atraso = d; hora = h; paragem = stop; }
            }
            else if (u.campo == 4 && u.tipo == 0) ts = u.valor;
            else if (u.campo == 5 && u.tipo == 0) atrasoViagem = (long) (int) u.valor;
        }
        r.lidos++;
        if (atraso == null && hora == null) atraso = atrasoViagem;
        if (viagem == null) { r.rej("sem viagem"); return; }
        if (atraso == null && hora == null) { r.rej("sem atraso nem previsoes"); return; }
        if (atraso != null && Math.abs(atraso) > MAX_ATRASO_S) { r.rej("atraso invalido (mais de 6 h)"); return; }
        ObjectNode o = r.itens.addObject();
        o.put("viagem", viagem);
        if (rota != null) o.put("rota", rota);
        if (paragem != null) o.put("paragem", paragem);
        if (atraso != null) o.put("atrasoSeg", atraso);
        if (hora != null) o.put("horaPrevista", hora);      // so a hora prevista (o feed nao traz o atraso)
        o.put("previsoes", previsoes);
        if (ts > 0) o.put("quando", ts);
    }

    static ResRT ler(byte[] dados, String tipo, ObjectMapper om, long agora) {
        ResRT r = new ResRT();
        r.itens = om.createArrayNode();
        Pb f = new Pb(dados, 0, dados.length);
        while (f.proximo()) {
            if (f.campo == 1 && f.tipo == 2) { Pb h = f.sub(); while (h.proximo()) if (h.campo == 3 && h.tipo == 0) r.tsFeed = h.valor; }
            else if (f.campo == 2 && f.tipo == 2) {
                Pb e = f.sub(); String id = "";
                // primeiro o id da entidade, depois o conteudo (vehicle = campo 4, trip_update = campo 3)
                Pb x = f.sub();
                while (x.proximo()) if (x.campo == 1 && x.tipo == 2) id = x.texto();
                while (e.proximo()) {
                    if (e.tipo != 2) continue;
                    if (tipo.equals("veiculos") && e.campo == 4) veiculo(e.sub(), id, om, r, agora);
                    else if (tipo.equals("atrasos") && e.campo == 3) atraso(e.sub(), id, om, r);
                }
            }
        }
        return r;
    }


    static final Map<String, String> estadoRT = new HashMap<>();
    static final Map<String, Long> tsAnteriorRT = new HashMap<>();
    static Canal.Leitor leitorRT;
    static void logRT(String m) { System.out.println("[" + java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "] " + m); }

    // {0a.4.5.c} supervisao: so regista quando o estado de um feed muda (ok -> desatualizado -> ok ...)
    static void estadoRT(ObjectMapper om, String aut, String tipo, String fonte, String estado, String motivo) {
        String chave = aut + "|" + tipo;
        if (estado.equals(estadoRT.get(chave))) return;
        estadoRT.put(chave, estado);
        try {
            // "ok" = o feed chega e esta atualizado: o fornecimento volta a "a_atualizar" (senao ficava para sempre em "desatualizado" ou "sem_ligacao" e o mapa deixava de mostrar posicoes observadas, UC02 A1)
            ObjectNode o = om.createObjectNode();
            o.put("fonte", fonte).put("autoridade", aut).put("tipo", "tempo-real:" + tipo).put("estado", estado.equals("ok") ? "a_atualizar" : estado).put("motivo", motivo).put("quando", Instant.now().toString());
            Canal.enviar("map.estado", aut, om.writeValueAsString(o));
        } catch (Exception e) { logRT("(nao consegui registar o estado em map.estado)"); }
    }

    /** Uma passagem do validador de tempo real (rota "tempo-real" do Camel em Ingestao.java, de 15 em 15 s): valida o que chegou desde a passagem anterior. */
    static synchronized int executarTempoReal(String[] a) throws Exception {
        ObjectMapper om = new ObjectMapper();
        Canal.abrir();                                                       // fica aberto enquanto a rota corre
        if (leitorRT == null) leitorRT = new Canal.Leitor("map.tempo-real", "validador-tempo-real", false, true);
        List<Canal.Msg> lista = new ArrayList<>();
        Canal.Msg m = leitorRT.ler(leitorRT.primeira ? 3000 : 500);
        while (m != null && lista.size() < 500) { lista.add(m); m = leitorRT.ler(150); }
        if (m != null) lista.add(m);
        Map<String, JsonNode> ultima = new LinkedHashMap<>();               // por feed (autoridade|tipo) so conta a leitura mais recente
        for (Canal.Msg x : lista) {
            try { JsonNode j = om.readTree(x.valor); if (j.hasNonNull("base64")) ultima.put(j.path("autoridade").asText() + "|" + j.path("tipo").asText(), j); }
            catch (Exception e) { /* mensagem que nao e um feed por validar: ignora */ }
        }
        for (JsonNode j : ultima.values()) {
            String aut = j.path("autoridade").asText(), tipo = j.path("tipo").asText(), fonte = j.path("fonte").asText("MAP"), recurso = j.path("recurso").asText();
            String chave = aut + "|" + tipo;
            long agora = Instant.now().getEpochSecond();
            ResRT r;
            try { r = ler(Base64.getDecoder().decode(j.path("base64").asText()), tipo, om, agora); }
            catch (Exception e) {                                              // ficheiro que nao e GTFS-Realtime: nao chega ao mapa
                estadoRT(om, aut, tipo, fonte, "sem_ligacao", "feed ilegivel: " + e.getMessage());
                logRT("ERRO " + aut + " " + tipo + " -> feed ilegivel: " + e.getMessage());
                continue;
            }
            long idade = r.tsFeed > 0 ? agora - r.tsFeed : -1;
            String rej = r.rejeitados() == 0 ? "" : " (" + r.rej + ")";
            String linha = aut + " " + tipo + ": " + r.lidos + " lidos, " + r.itens.size() + " validos, " + r.rejeitados() + " rejeitados" + rej
                + (idade >= 0 ? " | feed de ha " + idade + " s" : " | feed sem hora");
            if (idade > MAX_IDADE_FEED_S) { estadoRT(om, aut, tipo, fonte, "desatualizado", "o feed tem " + idade + " s (maximo " + MAX_IDADE_FEED_S + " s)"); logRT(linha + "  AVISO: desatualizado"); }
            else estadoRT(om, aut, tipo, fonte, "ok", "");
            if (r.tsFeed > 0 && Long.valueOf(r.tsFeed).equals(tsAnteriorRT.get(chave))) { logRT(aut + " " + tipo + ": sem novidades"); continue; }
            tsAnteriorRT.put(chave, r.tsFeed);
            if (r.rejeitados() > 0) {                                           // DC4 / FUN-02 / USA-04: dado invalido segue para map.rejeitados, com o motivo
                for (var e : r.rej.entrySet()) {
                    ObjectNode rj = om.createObjectNode();
                    rj.put("autoridade", aut).put("recurso", recurso).put("ficheiro", "tempo-real:" + tipo).put("motivo", e.getKey()).put("total", e.getValue());
                    rj.putArray("exemplos");
                    Canal.enviar("map.rejeitados", aut, om.writeValueAsString(rj));
                }
            }
            ObjectNode ok = om.createObjectNode();                              // 4.6 · FUN-09 / CON-04: cada leitura fica marcada com o tipo de dado ("observado", ou "simulado" se vier do gateway simulado)
            ok.put("autoridade", aut).put("tipo", tipo).put("dado", fonte.equals("gateway-simulado") ? "simulado" : "observado").put("fonte", fonte).put("recurso", recurso).put("recebidoEm", j.path("recebidoEm").asText(Instant.now().toString()))
              .put("horaFeed", r.tsFeed).put("lidos", r.lidos).put("validos", r.itens.size()).put("rejeitados", r.rejeitados());
            ObjectNode mr = ok.putObject("motivosRejeicao");
            r.rej.forEach(mr::put);
            ok.set(tipo.equals("veiculos") ? "veiculos" : "atrasos", r.itens);
            Canal.enviar("map.tempo-real.validado", chave, om.writeValueAsString(ok));
            if (idade <= MAX_IDADE_FEED_S) logRT(linha);
        }
        return 0;
    }




    public static void main(String[] a) throws Exception { System.exit(executar(a)); }

    /** Corre o validador (usado por main e pela rota do Camel em Ingestao.java). Devolve 0 se correu bem. */
    static int executar(String[] a) throws Exception {
        JsonFactory jf = JsonFactory.builder().streamReadConstraints(
            StreamReadConstraints.builder().maxStringLength(Integer.MAX_VALUE).build()).build();
        ObjectMapper om = new ObjectMapper(jf);
        Canal.abrir();                       // o Kafka e lido e escrito pelo Camel (Canal)
        try {
            Canal.Leitor lg = new Canal.Leitor("map.gtfs", "validador-" + UUID.randomUUID(), false, false);
            Map<String, JsonNode> ultimosGtfs = new LinkedHashMap<>();   // fica so a ultima mensagem de cada rede
            for (Canal.Msg rec : lg.lerTudo()) {
                JsonNode m0 = om.readTree(rec.valor);
                ultimosGtfs.put(m0.path("autoridade").asText() + "|" + m0.path("recurso").asText(), m0);
            }
            // ---- Regioes (4.6 · FIA-02; regra 5.4): le map.regioes, valida e escreve em map.regioes.validado ----
            ResRegioes rr = null;
            JsonNode ultimaReg = null;                                  // so interessa a ultima mensagem
            for (Canal.Msg rec : new Canal.Leitor("map.regioes", "validador-regioes-" + UUID.randomUUID(), false, false).lerTudo()) ultimaReg = om.readTree(rec.valor);
            System.out.println();
            System.out.println("==== REGIOES ====");
            if (ultimaReg == null) System.out.println("sem mensagens em map.regioes (corre o MapImportar)");
            else {
                rr = validarRegioes(ultimaReg);
                System.out.println("fonte: " + ultimaReg.path("fonte").asText() + " | " + ultimaReg.path("regioes").size() + " lidas, " + rr.validas.size() + " validas");
                for (ResRegiao x : rr.validas)
                    System.out.printf("  %-24s %-8s poligonos %d  pontos %5d   caixa: lat %.3f a %.3f  lon %.3f a %.3f%n", x.nome, x.cim, x.poligonos, x.pontos, x.caixa[0], x.caixa[2], x.caixa[1], x.caixa[3]);
                for (var rj : rr.rejeitados.entrySet()) {
                    System.out.printf("  REJEITADO %-45s %d   ex: %s%n", rj.getKey(), rj.getValue(), rr.exemplos.get(rj.getKey()));
                    ObjectNode o = om.createObjectNode();
                    o.put("autoridade", "DGT").put("recurso", "regioes").put("ficheiro", "regioes").put("motivo", rj.getKey()).put("total", rj.getValue());
                    ArrayNode ex = o.putArray("exemplos");
                    for (String x : rr.exemplos.get(rj.getKey())) ex.add(x);
                    Canal.enviar("map.rejeitados", "DGT", om.writeValueAsString(o));
                }
                ObjectNode ok = om.createObjectNode();
                ok.put("tipo", "regioes").put("fonte", ultimaReg.path("fonte").asText()).put("data", ultimaReg.path("data").asText()).put("total", rr.validas.size());
                ArrayNode arr = ok.putArray("regioes");
                for (ResRegiao x : rr.validas) arr.addObject().put("nome", x.nome).put("codigo", x.codigo).put("cim", x.cim);
                Canal.enviar("map.regioes.validado", "DGT", om.writeValueAsString(ok));
            }
            List<ResRegiao> regs = rr == null ? null : rr.validas;     // 4.6 / regra 5.4: usadas abaixo para dar regiao a paragens, rotas e pontos
            System.out.println();
            // Por autoridade fica so a versao mais recente (ex.: Ave 2026 em vez de Ave 2025); redes da mesma data ficam todas (Cavado L1 e L2)
            Map<String, String> maisRecente = new HashMap<>();
            for (JsonNode m : ultimosGtfs.values()) maisRecente.merge(m.path("autoridade").asText(), m.path("data").asText(), (x, y) -> x.compareTo(y) >= 0 ? x : y);
            ultimosGtfs.values().removeIf(m -> m.path("data").asText().compareTo(maisRecente.get(m.path("autoridade").asText())) < 0);
            {
                for (JsonNode m : ultimosGtfs.values()) {
                    String aut = m.path("autoridade").asText();
                    Resultado r = validar(Base64.getDecoder().decode(m.path("zipBase64").asText()));
                    System.out.println("[" + aut + " | " + m.path("recurso").asText() + "]  validade ate: " + r.validadeAte);
                    // 4.6 · regra 5.4: regiao de cada paragem e rota
                    RegGtfs rg = regioesGtfs(r.zip, regs, aut.startsWith("cim-"));
                    System.out.printf("  regioes: paragens dentro %d, fora %d | rotas dentro %d, fora %d%n", rg.pDentro, rg.pFora, rg.rDentro, rg.rFora);
                    for (var e : r.lidasMantidas.entrySet())
                        System.out.printf("  %-20s lidas %7d   validas %7d%n", e.getKey(), e.getValue()[0], e.getValue()[1]);
                    if (r.semTracado > 0) System.out.printf("  aviso: %d viagens apontam para um tracado que nao existe (ficam sem tracado)%n", r.semTracado);
                    for (var e : r.rejeitados.entrySet()) {
                        String[] fm = e.getKey().split("\\|", 2);
                        System.out.printf("  REJEITADO %-18s %-40s %d%n", fm[0], fm[1], e.getValue());
                        ObjectNode rj = om.createObjectNode();
                        rj.put("autoridade", aut).put("recurso", m.path("recurso").asText()).put("ficheiro", fm[0])
                          .put("motivo", fm[1]).put("total", e.getValue());
                        ArrayNode ex = rj.putArray("exemplos");
                        for (String s : r.exemplos.get(e.getKey())) ex.add(s);
                        for (String s : r.exemplos.get(e.getKey())) System.out.println("      " + s);
                        // 4.6 · DC4 / FUN-02 / USA-04: dado invalido segue para o canal de rejeitados, com o motivo.
                        // (falta: registar tambem o motivo no fornecimento, 4.1.d - ultimo_erro, quando ligarmos a BD)
                        Canal.enviar("map.rejeitados", aut, om.writeValueAsString(rj));
                    }
                    // 4.6 · FUN-09 / CON-04: cada dado fica marcado com o tipo; horarios do MAP sao sempre "planeado".
                    // 4.6 · DC2 / DC10: publica o resultado valido para os objetos de dados que o mapa le (por agora, topico Kafka).
                    ObjectNode ok = om.createObjectNode();
                    ok.put("autoridade", aut).put("tipo", "horarios").put("dado", "planeado")
                      .put("recurso", m.path("recurso").asText()).put("data", m.path("data").asText())
                      .put("validadeAte", r.validadeAte);
                    ok.putObject("contagens").put("paragensDentro", rg.pDentro).put("paragensFora", rg.pFora).put("rotasDentro", rg.rDentro).put("rotasFora", rg.rFora);
                    ObjectNode pReg = ok.putObject("paragemRegiao");          // so as paragens dentro das regioes
                    for (var e : rg.paragem.entrySet()) if (e.getValue() != null) pReg.put(e.getKey(), e.getValue());
                    ObjectNode rReg = ok.putObject("rotaRegioes");
                    for (var e : rg.rota.entrySet()) { ArrayNode ar = rReg.putArray(e.getKey()); for (String x : e.getValue()) ar.add(x); }
                    ok.put("zipBase64", Base64.getEncoder().encodeToString(r.zip));
                    Canal.enviar("map.gtfs.validado", aut, om.writeValueAsString(ok));
                    estadoFornecimento(om, aut, "horarios", m.path("recurso").asText(), m.path("data").asText(), r.validadeAte, r.rejeitados, r.exemplos);
                }
            }
            // ---- Temas (4.6 · FIA-02, DC2, DC10; objeto de dados 1.4 "dados de temas do MAP") ----
            // ---- Temas (4.6 · FIA-02): le map.temas, valida/normaliza para pontos e escreve em map.temas.validado ----
            Map<String, JsonNode> ultimos = new LinkedHashMap<>();      // fica so a ultima mensagem de cada ficheiro
            for (Canal.Msg rec : new Canal.Leitor("map.temas", "validador-temas-" + UUID.randomUUID(), false, false).lerTudo()) {
                JsonNode m = om.readTree(rec.valor);
                ultimos.put(m.path("autoridade").asText() + "|" + m.path("tema").asText() + "|" + m.path("recurso").asText() + "|" + m.path("formato").asText(), m);
            }
            System.out.println();
            System.out.println("==== TEMAS ====");
            for (var e : ultimos.entrySet()) {
                JsonNode m = e.getValue();
                String aut = m.path("autoridade").asText(), tema = m.path("tema").asText(), fmt = m.path("formato").asText(), rec = m.path("recurso").asText();
                String cab = "[" + aut + " | " + tema + " | " + rec + " | " + fmt + "]";
                if (fmt.equalsIgnoreCase("ZIP") && ultimos.containsKey(aut + "|" + tema + "|" + rec + "|GeoJSON")) {
                    System.out.println(cab + "  ignorado: o mesmo conjunto ja veio em GeoJSON");   // evita pontos repetidos
                    continue;
                }
                ResTema r = validarTema(fmt, Base64.getDecoder().decode(m.path("base64").asText()), rec, om);
                if (!r.ignorado.isEmpty()) { System.out.println(cab + "  ignorado: " + r.ignorado); continue; }
                double la0 = 99, la1 = -99, lo0 = 99, lo1 = -99;
                for (Ponto p : r.pontos) { la0 = Math.min(la0, p.lat); la1 = Math.max(la1, p.lat); lo0 = Math.min(lo0, p.lon); lo1 = Math.max(lo1, p.lon); }
                System.out.printf("%s  lidas %d   validos %d   repetidos descartados %d%n", cab, r.lidas, r.pontos.size(), r.repetidos);
                if (!r.aviso.isEmpty()) System.out.println("    AVISO: " + r.aviso);
                if (!r.pontos.isEmpty()) System.out.printf("    caixa: lat %.4f a %.4f   lon %.4f a %.4f%n", la0, la1, lo0, lo1);
                // 4.6 · regra 5.4: regiao de cada ponto
                int dentro = 0;
                for (Ponto p : r.pontos) { p.regiao = regiaoDe(regs, p.lat, p.lon); if (p.regiao != null) dentro++; }
                System.out.printf("    regioes: pontos dentro %d, fora %d%n", dentro, r.pontos.size() - dentro);
                for (var rj : r.rejeitados.entrySet()) {
                    System.out.printf("  REJEITADO %-45s %d   ex: %s%n", rj.getKey(), rj.getValue(), r.exemplos.get(rj.getKey()));
                    ObjectNode o = om.createObjectNode();
                    o.put("autoridade", aut).put("recurso", rec).put("ficheiro", rec).put("motivo", rj.getKey()).put("total", rj.getValue());
                    ArrayNode ex = o.putArray("exemplos");
                    for (String x : r.exemplos.get(rj.getKey())) ex.add(x);
                    Canal.enviar("map.rejeitados", aut, om.writeValueAsString(o));
                }
                ObjectNode ok = om.createObjectNode();
                ok.put("autoridade", aut).put("tema", tema).put("recurso", rec).put("formato", fmt).put("dado", "planeado").put("data", m.path("data").asText())
                  .put("total", r.pontos.size());
                ArrayNode arr = ok.putArray("pontos");
                for (Ponto p : r.pontos) {
                    ObjectNode o = arr.addObject();
                    // FUN-05 / 1.4: so guardamos o necessario para pôr o ponto no mapa e filtrar por regiao
                    o.put("nome", p.nome).put("tipo", p.tipo).put("lat", p.lat).put("lon", p.lon);
                    if (p.regiao != null) o.put("regiao", p.regiao); else o.putNull("regiao");
                }
                Canal.enviar("map.temas.validado", aut + "|" + tema, om.writeValueAsString(ok));
                Map<String, Integer> errosT = new LinkedHashMap<>();
                for (var rj : r.rejeitados.entrySet()) errosT.put(rec + "|" + rj.getKey(), rj.getValue());
                estadoFornecimento(om, aut, tema, rec, m.path("data").asText(), null, errosT);
            }
            System.out.println("Fim.");
        } finally { Canal.fechar(); }
        return 0;
    }
}
