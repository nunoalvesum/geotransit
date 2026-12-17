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
// Papel (pattern): Filter (validar, converter para o formato comum e marcar o tipo "planeado"): horarios GTFS
// Objeto(s) 4SRS:  {0a.4.6.c} validacao e normalizacao (parte dos horarios); destino {0a.1.1.d} (rotas, paragens, horarios)
// UC folha (M2):   4.6 (alimenta o 1.1)
// Requisitos:      FIA-02, FUN-02, FUN-03, FUN-09, FUN-11, DES-04
// Decisoes:        DC1, DC2, DC4, DC6, DC9
// Entrada (pipe):  map.gtfs
// Saida (pipe):    map.gtfs.validado, map.rejeitados, map.estado
// Nota:            separado do MapValidar sem mudar o comportamento
// ----------------------------------------------------------------------------------------------------------------------
public class ValidarGtfs {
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
        Double d = MapValidar.num(s);
        return d != null && d == Math.floor(d) && Math.abs(d) < 1e12 ? String.valueOf(d.longValue()) : null;
    }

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
                String[] f = st.linhas.get(i); String id = MapValidar.g(f, a);
                if (id.isEmpty()) { c.rej("stops.txt", i, "sem stop_id", "(vazio)"); continue; }
                Double lat = MapValidar.num(MapValidar.g(f, la)), lon = MapValidar.num(MapValidar.g(f, lo));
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
                String[] f = rt.linhas.get(i); String id = MapValidar.g(f, a);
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
                String[] f = ca.linhas.get(i); String id = MapValidar.g(f, a);
                if (id.isEmpty()) { c.rej("calendar.txt", i, "sem service_id", "(vazio)"); continue; }
                LocalDate d1 = data8(MapValidar.g(f, s)), d2 = data8(MapValidar.g(f, e));
                if (d1 == null || d2 == null) { c.rej("calendar.txt", i, "datas invalidas", id); continue; }
                if (d1.isAfter(d2)) { c.rej("calendar.txt", i, "inicio depois do fim", id); continue; }
                boolean diasOk = true;
                for (String dia : new String[] { "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday" }) {
                    int k = ca.cab.indexOf(dia);
                    String v = inteiro(MapValidar.g(f, k));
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
                String[] f = cd.linhas.get(i); String id = MapValidar.g(f, a);
                if (id.isEmpty()) { c.rej("calendar_dates.txt", i, "sem service_id", "(vazio)"); continue; }
                LocalDate dt = data8(MapValidar.g(f, d));
                if (dt == null) { c.rej("calendar_dates.txt", i, "data invalida", id); continue; }
                String tp = inteiro(MapValidar.g(f, x));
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
                String[] f = sh.linhas.get(i); String id = MapValidar.g(f, a);
                if (id.isEmpty()) { c.rej("shapes.txt", i, "sem shape_id", "(vazio)"); continue; }
                Double lat = MapValidar.num(MapValidar.g(f, la)), lon = MapValidar.num(MapValidar.g(f, lo));
                if (lat == null || lon == null) { c.rej("shapes.txt", i, "coordenadas em falta ou invalidas", id); continue; }
                if (lat < 36 || lat > 43 || lon < -10 || lon > -6) { c.rej("shapes.txt", i, "coordenadas fora de Portugal", id); continue; }
                String q = inteiro(MapValidar.g(f, sq));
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
                String[] f = tr.linhas.get(i); String id = MapValidar.g(f, a);
                if (id.isEmpty()) { c.rej("trips.txt", i, "sem trip_id", "(vazio)"); continue; }
                if (!routeIds.contains(MapValidar.g(f, r))) { c.rej("trips.txt", i, "rota inexistente ou rejeitada", id); continue; }
                if (!servicos.contains(MapValidar.g(f, s))) { c.rej("trips.txt", i, "servico inexistente", id); continue; }
                String dir = MapValidar.g(f, dr);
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
                String[] f = sx.linhas.get(i); String id = MapValidar.g(f, a);
                if (!tripIds.contains(id)) { c.rej("stop_times.txt", i, "viagem inexistente ou rejeitada", id); continue; }
                if (!stopIds.contains(MapValidar.g(f, sp))) { c.rej("stop_times.txt", i, "paragem inexistente ou rejeitada", id + "/" + MapValidar.g(f, sp)); continue; }
                String h1 = MapValidar.g(f, ar), h2 = MapValidar.g(f, de);
                if ((!h1.isEmpty() && !HORA.matcher(h1).matches()) || (!h2.isEmpty() && !HORA.matcher(h2).matches())) { c.rej("stop_times.txt", i, "hora invalida", id + " " + h1 + " " + h2); continue; }
                String q = inteiro(MapValidar.g(f, sq));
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
                String[] f = fa.linhas.get(i); String id = MapValidar.g(f, a);
                if (id.isEmpty()) { c.rej("fare_attributes.txt", i, "sem fare_id", "(vazio)"); continue; }
                Double v = MapValidar.num(MapValidar.g(f, pr));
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
                String[] f = fr.linhas.get(i); String id = MapValidar.g(f, a);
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
        if (fi != null && !fi.linhas.isEmpty()) fim = data8(MapValidar.g(fi.linhas.get(0), fi.cab.indexOf("feed_end_date")));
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

    static class RegGtfs {
        Map<String, String> paragem = new LinkedHashMap<>();            // stop_id -> regiao (null = fora)
        Map<String, TreeSet<String>> rota = new LinkedHashMap<>();      // route_id -> regioes que serve
        int pDentro, pFora, rDentro, rFora;
    }
    // Regra 5.4: uma rota serve a regiao se tiver pelo menos uma paragem dentro dos seus limites.
    static RegGtfs regioesGtfs(byte[] zip, List<ValidarRegioes.ResRegiao> regs, boolean cim) throws IOException {
        RegGtfs g = new RegGtfs();
        Map<String, Tabela> t = ler(zip);
        Tabela s = t.get("stops.txt"), tr = t.get("trips.txt"), st = t.get("stop_times.txt"), ro = t.get("routes.txt");
        if (regs == null || s == null || tr == null || st == null || ro == null) return g;
        int si = s.cab.indexOf("stop_id"), la = s.cab.indexOf("stop_lat"), lo = s.cab.indexOf("stop_lon");
        for (String[] f : s.linhas) {
            Double lat = MapValidar.num(MapValidar.g(f, la)), lon = MapValidar.num(MapValidar.g(f, lo));
            String reg = lat == null || lon == null ? null : ValidarRegioes.regiaoDe(regs, lat, lon);
            g.paragem.put(MapValidar.g(f, si), reg);
            if (reg != null) g.pDentro++; else g.pFora++;
        }
        int ti = tr.cab.indexOf("trip_id"), tr_r = tr.cab.indexOf("route_id");
        Map<String, String> viagemRota = new HashMap<>();
        for (String[] f : tr.linhas) viagemRota.put(MapValidar.g(f, ti), MapValidar.g(f, tr_r));
        int sti = st.cab.indexOf("trip_id"), sts = st.cab.indexOf("stop_id");
        // Rotas de municipio: uma rota pertence a uma regiao so se a MAIORIA das suas paragens (as distintas, mesmo as que ficam fora de qualquer regiao) estiver nela.
        Map<String, Set<String>> paragensDaRota = new HashMap<>();
        Map<String, Map<String, Set<String>>> porRegiao = new HashMap<>();
        for (String[] f : st.linhas) {
            String paragem = MapValidar.g(f, sts), rota = viagemRota.get(MapValidar.g(f, sti));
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
        for (String[] f : ro.linhas) { if (g.rota.containsKey(MapValidar.g(f, ri))) g.rDentro++; else g.rFora++; }
        return g;
    }

    /** Passo do pipeline: map.gtfs -> map.gtfs.validado. As regioes vem do ValidarRegioes (dar regiao a paragens e rotas). */
    /** Das mensagens de map.gtfs ficam so as ultimas de cada rede e, por autoridade, as da versao mais recente. */
    static List<JsonNode> escolher(ObjectMapper om, List<Canal.Msg> msgs) throws Exception {
            Map<String, JsonNode> ultimosGtfs = new LinkedHashMap<>();   // fica so a ultima mensagem de cada rede
            for (Canal.Msg rec : msgs) {
                JsonNode m0 = om.readTree(rec.valor);
                ultimosGtfs.put(m0.path("autoridade").asText() + "|" + m0.path("recurso").asText(), m0);
            }
            // Por autoridade fica so a versao mais recente (ex.: Ave 2026 em vez de Ave 2025); redes da mesma data ficam todas (Cavado L1 e L2)
            Map<String, String> maisRecente = new HashMap<>();
            for (JsonNode m : ultimosGtfs.values()) maisRecente.merge(m.path("autoridade").asText(), m.path("data").asText(), (x, y) -> x.compareTo(y) >= 0 ? x : y);
            ultimosGtfs.values().removeIf(m -> m.path("data").asText().compareTo(maisRecente.get(m.path("autoridade").asText())) < 0);
            return new ArrayList<>(ultimosGtfs.values());
    }
    // ---- filter com replicas (rota "gtfs-validar" em Ingestao.java, ponto 6.3 do guiao M3)
    // Cada replica valida as mensagens das particoes que o Kafka lhe deu. A chave das mensagens de map.gtfs e a autoridade, por isso as
    // mensagens de uma autoridade vao sempre para a mesma particao e para a mesma replica.
    /** Regioes do ciclo: vem do passo validar das regioes (rota "validar"); as replicas esperam por elas antes de validar um GTFS. */
    static volatile List<ValidarRegioes.ResRegiao> regioes;
    static volatile java.util.concurrent.CountDownLatch regioesProntas = new java.util.concurrent.CountDownLatch(1);
    static void novoCiclo() { regioesProntas = new java.util.concurrent.CountDownLatch(1); }
    static void publicarRegioes(List<ValidarRegioes.ResRegiao> r) { regioes = r; regioesProntas.countDown(); }
    static List<ValidarRegioes.ResRegiao> esperarRegioes() throws InterruptedException {
        if (!regioesProntas.await(30, java.util.concurrent.TimeUnit.MINUTES)) System.out.println("[gtfs-validar] sem regioes ao fim de 30 min: valida com as ultimas que houver");
        return regioes;
    }
    /**
     * Por autoridade so se valida a versao mais recente (a mesma regra de escolher(): Ave 2026 em vez de Ave 2025; redes da mesma data ficam todas).
     * Estado por chave: como cada autoridade vai sempre para a mesma particao, so uma replica mexe em cada entrada.
     */
    static final Map<String, String> versaoPorAutoridade = new java.util.concurrent.ConcurrentHashMap<>();
    static boolean versaoMaisRecente(JsonNode m) {
        String aut = m.path("autoridade").asText(), data = m.path("data").asText();
        String max = versaoPorAutoridade.merge(aut, data, (x, y) -> x.compareTo(y) >= 0 ? x : y);
        return data.compareTo(max) >= 0;
    }

    /** Valida uma rede (uma mensagem de map.gtfs): emite map.gtfs.validado, map.rejeitados e map.estado. */
    static void validarUm(ObjectMapper om, JsonNode m, List<ValidarRegioes.ResRegiao> regs) throws Exception {
        {
            {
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
                        Canal.emitir("map.rejeitados", aut, om.writeValueAsString(rj));
                    }
                    // 4.6 · FUN-09 / CON-04: cada dado fica marcado com o tipo; horarios do MAP sao sempre "planeado".
                    // 4.6 · DC2 / DC10: publica o resultado valido para os objetos de dados que o mapa le (por agora, topico Kafka).
                    ObjectNode ok = om.createObjectNode();
                    ok.put("autoridade", aut).put("tipo", "horarios").put("dado", "planeado")
                      .put("recurso", m.path("recurso").asText()).put("data", m.path("data").asText()).put("licenca", m.path("licenca").asText(""))
                      .put("validadeAte", r.validadeAte);
                    ok.putObject("contagens").put("paragensDentro", rg.pDentro).put("paragensFora", rg.pFora).put("rotasDentro", rg.rDentro).put("rotasFora", rg.rFora);
                    ObjectNode pReg = ok.putObject("paragemRegiao");          // so as paragens dentro das regioes
                    for (var e : rg.paragem.entrySet()) if (e.getValue() != null) pReg.put(e.getKey(), e.getValue());
                    ObjectNode rReg = ok.putObject("rotaRegioes");
                    for (var e : rg.rota.entrySet()) { ArrayNode ar = rReg.putArray(e.getKey()); for (String x : e.getValue()) ar.add(x); }
                    ok.put("zipBase64", Base64.getEncoder().encodeToString(r.zip));
                    Canal.emitir("map.gtfs.validado", aut, om.writeValueAsString(ok));
                    MapValidar.estadoFornecimento(om, aut, "horarios", m.path("recurso").asText(), m.path("data").asText(), r.validadeAte, r.rejeitados, r.exemplos);
            }
        }
    }
}
