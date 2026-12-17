import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.zip.*;

// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (nos: no de ingestao / importador do MAP / canais de mensagens)
// Papel (pattern): Data source + Filter (importacao do MAP, pull periodico de 6 h)
// Objeto(s) 4SRS:  {0a.4.4.i} interface com a API do MAP; {0a.4.4.c} importacao do MAP
// UC folha (M2):   4.4
// Requisitos:      FUN-01, FUN-02, SUP-02, FIA-01, FIA-06, FUN-11, INT-14
// Decisoes:        DC1, DC2, DC6, DC8, DC9
// Entrada (pipe):  API do MAP (CKAN), sistema externo; so leitura
// Saida (pipe):    map.gtfs, map.temas, map.regioes, map.estado
// ----------------------------------------------------------------------------------------------------------------------
// Objeto 4.4 do 4SRS: "importar dados do MAP" ({0a.4.4.c}); a ligacao a API do MAP e a parte {0a.4.4.i}.
// Vai buscar ao MAP, pela API e periodicamente (FUN-01), os conjuntos mais recentes de cada autoridade:
//   horarios GTFS (rotas, paragens, horarios) e temas (carregadores, estacionamento).
// Entrega o que mudou ao passo de validacao (4.6) por mensagens assincronas, nos topicos Kafka map.gtfs e map.temas (DC1, DC2).
// So le do MAP, nunca altera nada (FIA-01). HTTPS (DC8, INT-14).
// So envia o que mudou desde a ultima vez (compara a data do MAP e, se mudou, o conteudo).
// Se o MAP ou uma fonte falhar, nao apaga nada: mantem a ultima versao enviada e escreve "sem_ligacao" no topico map.estado
// (FIA-06, DC6, FUN-11). Quando correr bem, escreve "a_atualizar". A BD vai ler este topico para o estado do fornecimento (4.1.d).
// Tambem importa os limites das regioes (concelhos das CIM Cavado e Ave) da CAOP da Direcao-Geral do Territorio, no maximo
// de 30 em 30 dias, para o topico map.regioes (regra 5.4: filtro por regiao). A validacao e feita no passo 4.6, como nos outros dados.
// O Kafka e escrito pelo Apache Camel (Canal.java). Normalmente corre-se pela rota do Camel (Ingestao.java, via correr.ps1).
// Correr so este passo (depois de compilar, ver correr.ps1):  java -cp "classes;lib\*" MapImportar uma-vez
// A memoria do que ja foi enviado fica no ficheiro importacao_estado.properties, ao lado do programa.
public class MapImportar {
    // {0a.4.4.i} interface com a API do MAP (DC3): o endereco da API e configuravel (-Dmap.api=...), por isso trocar de MAP nao muda o codigo
    static final String API = System.getProperty("map.api", "https://minhoaccesspoint.eu/api/3/action/package_search?rows=100");
    static final Path ESTADO = Path.of("importacao_estado.properties");

    static class Rec {
        String aut, tipo, nome, formato, data, url;
        String licenca = "";     // CON-01: o "license_id" do conjunto no catalogo do MAP (ex.: cc-by); vazio nas fontes diretas
        Rec(String aut, String tipo, String nome, String formato, String data, String url) {
            this.aut = aut; this.tipo = tipo; this.nome = nome; this.formato = formato; this.data = data; this.url = url;
        }
        // CORTE muda quando muda o que se guarda dos horarios (agora: tracado das linhas e tarifas); a chave nova obriga a importar outra vez
        // A licenca entra na chave: quando passa a haver licenca (ou ela muda), o recurso volta a ser enviado uma vez e a gravacao poe a licenca na versao que ja la esta.
        String chave() { return aut + "|" + tipo + "|" + nome + "|" + formato + (tipo.equals("horarios") ? "|" + CORTE : "") + (licenca.isEmpty() ? "" : "|L=" + licenca); }
    }

    static String t(JsonNode n, String c) { JsonNode v = n.path(c); return v.isMissingNode() || v.isNull() ? "" : v.asText(""); }
    static String dia(String s) { return s.length() >= 10 ? s.substring(0, 10) : s; }
    static String sha(byte[] b) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) sb.append(String.format("%02x", x));
        return sb.toString();
    }
    static void log(String s) { System.out.println("[" + LocalTime.now().withNano(0) + "] " + s); }

    // 4.4 · FUN-01: so importamos o que o servico de horarios usa (rotas, paragens, horarios, calendarios) e o desenho das
    // linhas (shapes.txt, para o mapa seguir as estradas, simplificado a ~3 m) e as tarifas (fare_attributes/fare_rules e a
    // zona de cada paragem, para o preco do bilhete); o resto fica de fora para o Kafka e a BD nao carregarem dados inuteis.
    // Ficheiros e colunas que guardamos (lidas pelo NOME da coluna, a ordem muda por regiao)
    static final Map<String, List<String>> FICA = new LinkedHashMap<>();
    static {
        FICA.put("stops.txt", List.of("stop_id", "stop_name", "stop_lat", "stop_lon", "zone_id"));
        FICA.put("routes.txt", List.of("route_id", "route_short_name", "route_long_name"));
        FICA.put("trips.txt", List.of("route_id", "service_id", "trip_id", "direction_id", "trip_headsign", "shape_id"));
        FICA.put("stop_times.txt", List.of("trip_id", "arrival_time", "departure_time", "stop_id", "stop_sequence"));
        FICA.put("calendar.txt", List.of("service_id", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "start_date", "end_date"));
        FICA.put("calendar_dates.txt", List.of("service_id", "date", "exception_type"));
        FICA.put("feed_info.txt", List.of("feed_end_date"));
        FICA.put("shapes.txt", List.of("shape_id", "shape_pt_lat", "shape_pt_lon", "shape_pt_sequence"));
        FICA.put("fare_attributes.txt", List.of("fare_id", "price", "currency_type"));
        FICA.put("fare_rules.txt", List.of("fare_id", "route_id", "origin_id", "destination_id", "contains_id"));
    }
    static final double TOL_TRACADO_M = 3.0;   // tolerancia da simplificacao do tracado (metros)
    static final String CORTE = "tarifas";

    // shapes.txt: junta os pontos de cada tracado pela ordem, tira os que desviam menos de 3 m (Douglas-Peucker) e numera de novo.
    // As linhas que nao se conseguem ler (sem numero) passam como estao: e a validacao (4.6) que as rejeita e diz porque.
    static void tracados(BufferedReader br, List<Integer> idx, Writer w) throws IOException {
        Map<String, List<double[]>> pts = new LinkedHashMap<>();
        List<String> estranhas = new ArrayList<>();
        String l;
        while ((l = br.readLine()) != null) {
            if (l.isBlank()) continue;
            List<String> f = campos(l);
            String[] v = new String[idx.size()];
            for (int k = 0; k < idx.size(); k++) { int i = idx.get(k); v[k] = i < f.size() ? f.get(i).trim() : ""; }
            try {
                double la = Double.parseDouble(v[1]), lo = Double.parseDouble(v[2]), sq = Double.parseDouble(v[3]);
                if (v[0].isEmpty()) throw new NumberFormatException();
                pts.computeIfAbsent(v[0], x -> new ArrayList<>()).add(new double[] { sq, la, lo });
            } catch (Exception e) { StringBuilder sb = new StringBuilder(); for (int k = 0; k < v.length; k++) { if (k > 0) sb.append(','); sb.append(escreve(v[k])); } estranhas.add(sb.toString()); }
        }
        for (Map.Entry<String, List<double[]>> e : pts.entrySet()) {
            List<double[]> p = e.getValue(); p.sort(Comparator.comparingDouble(x -> x[0]));
            double la0 = p.get(0)[1], kx = 111320 * Math.cos(Math.toRadians(la0)), ky = 110540;   // graus -> metros (aproximacao local)
            List<double[]> m = new ArrayList<>();
            for (double[] q : p) m.add(new double[] { q[2] * kx, q[1] * ky, q[1], q[2] });
            int n = 0;
            for (double[] q : simplifica(m, TOL_TRACADO_M)) w.write(escreve(e.getKey()) + "," + q[2] + "," + q[3] + "," + (++n) + "\n");
        }
        for (String x : estranhas) w.write(x + "\n");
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

    // Devolve um ZIP novo so com os ficheiros e colunas de FICA
    static byte[] cortar(byte[] zip) throws IOException {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip));
             ZipOutputStream out = new ZipOutputStream(saida)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                String nome = e.getName().replace('\\', '/');
                nome = nome.substring(nome.lastIndexOf('/') + 1);
                List<String> quer = FICA.get(nome);
                if (quer == null) continue;
                BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                String cab = br.readLine();
                if (cab == null) continue;
                if (cab.startsWith("\uFEFF")) cab = cab.substring(1);
                List<String> cols = new ArrayList<>();
                for (String x : campos(cab.trim())) cols.add(x.trim());   // ex.: a TUB escreve "shape_id, shape_pt_lat" (com espacos)
                List<String> usa = new ArrayList<>();
                List<Integer> idx = new ArrayList<>();
                for (String q : quer) { int i = cols.indexOf(q); if (i >= 0) { usa.add(q); idx.add(i); } }
                out.putNextEntry(new ZipEntry(nome));
                Writer w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8), 1 << 16);
                w.write(String.join(",", usa) + "\n");
                if (nome.equals("shapes.txt")) {
                    if (usa.size() == 4) tracados(br, idx, w);   // sem as 4 colunas nao ha tracado que se possa usar
                    w.flush(); out.closeEntry(); continue;
                }
                String l;
                while ((l = br.readLine()) != null) {
                    if (l.isBlank()) continue;
                    List<String> f = campos(l);
                    StringBuilder sb = new StringBuilder();
                    for (int k = 0; k < idx.size(); k++) {
                        if (k > 0) sb.append(',');
                        int i = idx.get(k);
                        sb.append(escreve(i < f.size() ? f.get(i).trim() : ""));
                    }
                    w.write(sb.append('\n').toString());
                }
                w.flush();
                out.closeEntry();
            }
        }
        return saida.toByteArray();
    }


    static Rec comLicenca(Rec r, String lic) { r.licenca = lic == null ? "" : lic; return r; }

    // Escolhe, por autoridade (e por tema), os ficheiros com a data mais recente
    static List<Rec> escolher(JsonNode raiz) {
        Map<String, List<Rec>> grupos = new TreeMap<>();
        for (JsonNode ds : raiz.path("result").path("results")) {
            String aut = t(ds.path("organization"), "name"), titulo = t(ds, "title").toLowerCase(), lic = t(ds, "license_id");
            String tema = titulo.contains("carregamento") ? "carregadores" : titulo.contains("estacionamento") ? "estacionamento" : null;
            for (JsonNode r : ds.path("resources")) {
                String nome = t(r, "name"), fmt = t(r, "format");
                String quando = !t(r, "last_modified").isEmpty() ? t(r, "last_modified") : t(r, "created");
                // Alguns recursos do MAP vem sem formato (ex.: Ave 2026): nesses vale o fim do endereco (.zip)
                boolean zip = fmt.toUpperCase().contains("ZIP") || t(r, "url").toLowerCase().endsWith(".zip");
                if (fmt.isEmpty() && zip) fmt = "ZIP";
                boolean gtfs = (nome + " " + t(ds, "title")).toUpperCase().contains("GTFS") && zip;
                if (gtfs) grupos.computeIfAbsent(aut + "|horarios", k -> new ArrayList<>()).add(comLicenca(new Rec(aut, "horarios", nome, fmt, dia(quando), t(r, "url")), lic));
                else if (tema != null && !nome.contains("aggregated"))
                    grupos.computeIfAbsent(aut + "|" + tema, k -> new ArrayList<>()).add(comLicenca(new Rec(aut, tema, nome, fmt, dia(quando), t(r, "url")), lic));
            }
        }
        List<Rec> res = new ArrayList<>();
        for (List<Rec> l : grupos.values()) {
            String max = l.stream().map(x -> x.data).max(String::compareTo).get();
            for (Rec r : l) if (r.data.equals(max)) res.add(r);
        }
        return res;
    }


    // ---- Regioes: limites dos concelhos (CAOP, Direcao-Geral do Territorio) ----
    // 4.4 · regra 5.4: sao precisos para saber que paragens, rotas e pontos caem em cada regiao.
    // Fonte: ficheiro GeoJSON da CAOP, sistema de coordenadas EPSG:3763 (metros). A conversao para graus e a validacao ficam no 4.6.
    static final String URL_CAOP = "https://raw.githubusercontent.com/nmota/caop_GeoJSON/master/ContinenteConcelhos.geojson";
    static final Set<String> CIMS = Set.of("C\u00c1VADO", "AVE");        // NUTS III das duas CIM que o MAP cobre

    static double distSeg(double[] p, double[] a, double[] b) {
        double dx = b[0] - a[0], dy = b[1] - a[1], l2 = dx * dx + dy * dy;
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / l2));
        return Math.hypot(p[0] - (a[0] + t * dx), p[1] - (a[1] + t * dy));
    }
    // Douglas-Peucker: tira vertices que desviam menos de "tol" metros
    static List<double[]> simplifica(List<double[]> p, double tol) {
        int n = p.size();
        if (n <= 4) return p;
        boolean[] keep = new boolean[n];
        keep[0] = keep[n - 1] = true;
        Deque<int[]> st = new ArrayDeque<>();
        st.push(new int[] { 0, n - 1 });
        while (!st.isEmpty()) {
            int[] s = st.pop();
            double max = -1; int idx = -1;
            for (int i = s[0] + 1; i < s[1]; i++) { double d = distSeg(p.get(i), p.get(s[0]), p.get(s[1])); if (d > max) { max = d; idx = i; } }
            if (idx >= 0 && max > tol) { keep[idx] = true; st.push(new int[] { s[0], idx }); st.push(new int[] { idx, s[1] }); }
        }
        List<double[]> r = new ArrayList<>();
        for (int i = 0; i < n; i++) if (keep[i]) r.add(p.get(i));
        return r;
    }
    static com.fasterxml.jackson.databind.node.ArrayNode anel(JsonNode ring, ObjectMapper om, double tol) {
        List<double[]> pts = new ArrayList<>();
        for (JsonNode c : ring) pts.add(new double[] { c.get(0).asDouble(), c.get(1).asDouble() });
        var arr = om.createArrayNode();
        for (double[] q : simplifica(pts, tol)) arr.addArray().add(Math.round(q[0] * 10) / 10.0).add(Math.round(q[1] * 10) / 10.0);
        return arr;
    }
    // Escolhe os concelhos das CIM e simplifica os limites (~5 m). Cada regiao: nome, codigo, cim, poligonos -> aneis -> pontos [x,y]
    static com.fasterxml.jackson.databind.node.ArrayNode extrairRegioes(JsonNode raiz, ObjectMapper om, double tol) {
        var regs = om.createArrayNode();
        for (JsonNode f : raiz.path("features")) {
            JsonNode pr = f.path("properties");
            if (!CIMS.contains(t(pr, "NUTIII_DSG"))) continue;
            ObjectNode o = regs.addObject();
            o.put("nome", t(pr, "Concelho")).put("codigo", t(pr, "DICO")).put("cim", t(pr, "NUTIII_DSG"));
            var pols = o.putArray("poligonos");
            JsonNode g = f.path("geometry"), cs = g.path("coordinates");
            if (t(g, "type").equals("Polygon")) { var pol = pols.addArray(); for (JsonNode ring : cs) pol.add(anel(ring, om, tol)); }
            else if (t(g, "type").equals("MultiPolygon")) for (JsonNode pg : cs) { var pol = pols.addArray(); for (JsonNode ring : pg) pol.add(anel(ring, om, tol)); }
        }
        return regs;
    }
    // ---- As regioes (DGT), em pecas para a rota "importar-regioes" (Ingestao.java): decidir -> pedido HTTP -> montar a mensagem -> canal map.regioes
    /** O estado de uma passagem do importador. */
    static class Ciclo {
        final ObjectMapper om = new ObjectMapper(); final Properties memoria = new Properties();
        List<Rec> recs = new ArrayList<>(); int novos, iguais, erros;
        String corpoRegioes;
    }
    // FIA-06: se o catalogo do MAP falhou nesta passagem, fica aqui o motivo e o instante. A validacao (passo 2, mesmo programa) le-o
    // para nao marcar os fornecimentos do MAP como "a_atualizar" nem avancar a hora da ultima atualizacao com dados antigos (ver MapValidar).
    static volatile String semLigacao = null, semLigacaoEm = null;
    static Ciclo iniciar() throws IOException {
        semLigacao = null; semLigacaoEm = null;
        Ciclo c = new Ciclo();
        if (Files.exists(ESTADO)) try (InputStream i = Files.newInputStream(ESTADO)) { c.memoria.load(i); }
        return c;
    }
    static void guardar(Ciclo c) {
        try (OutputStream o = Files.newOutputStream(ESTADO)) { c.memoria.store(o, "importacao: data|url|sha256"); } catch (Exception e) { log("(nao consegui gravar " + ESTADO + ")"); }
    }
    /** As regioes so se leem de 30 em 30 dias. Devolve false se nao e preciso. */
    static boolean regioesPrecisa(Ciclo c) {
        String ant = c.memoria.getProperty("regioes|DGT", "");
        try { if (!ant.isEmpty() && LocalDate.parse(ant.substring(0, 10)).plusDays(30).isAfter(LocalDate.now())) return false; } catch (Exception e) { }
        log("REGIOES   a ler limites da DGT (ficheiro local caop_cavado_ave.geojson, ou descarrega 36 MB se nao existir)...");
        return true;
    }
    /** Se existir o ficheiro local (so os concelhos do Cavado e do Ave, da mesma CAOP), usa-o: evita descarregar 36 MB. */
    static byte[] regioesLocal() throws IOException { Path local = Path.of("caop_cavado_ave.geojson"); return Files.exists(local) ? Files.readAllBytes(local) : null; }
    /** O ficheiro da CAOP -> mensagem para map.regioes; null se nao mudou desde a ultima vez. */
    static String regioesMensagem(Ciclo c, byte[] b) throws Exception {
        String ant = c.memoria.getProperty("regioes|DGT", ""), h = sha(b), hoje = LocalDate.now().toString();
        if (ant.endsWith("|" + h)) { c.memoria.setProperty("regioes|DGT", hoje + "|" + h); log("REGIOES sem alteracoes"); return null; }
        ObjectNode msg = c.om.createObjectNode();
        msg.put("tipo", "regioes").put("fonte", "DGT - CAOP (via github.com/nmota/caop_GeoJSON)").put("crs", "EPSG:3763").put("data", hoje);
        msg.set("regioes", extrairRegioes(c.om.readTree(b), c.om, 5.0));
        c.memoria.setProperty("regioes|DGT", hoje + "|" + h);
        log("REGIOES   " + msg.path("regioes").size() + " concelhos -> map.regioes");
        return c.om.writeValueAsString(msg);
    }
    static void regioesFalhou(Throwable e) { log("ERRO REGIOES -> " + e.getClass().getSimpleName() + ". Mantem-se a ultima versao."); }
    static void estado(ObjectMapper om, String aut, String estado, String motivo) {
        try {
            ObjectNode o = om.createObjectNode();
            o.put("fonte", "MAP").put("autoridade", aut).put("estado", estado).put("motivo", motivo).put("quando", Instant.now().toString());
            Canal.enviar("map.estado", aut, om.writeValueAsString(o));
        } catch (Exception e) { log("  (nao consegui escrever em map.estado: " + e + ")"); }
    }

    // Fontes diretas (NAO vem do MAP): {autoridade, tipo, nome, formato, endereco}. Passam pela mesma validacao e gravacao que as do MAP;
    // o nome do recurso diz "direto" e e ele que fica na origem da versao. A data e a de atualizacao do ficheiro (Last-Modified).
    // Se ha um ficheiro do MAP mais recente para a mesma autoridade, esse e que fica (a validacao e a gravacao ficam sempre com o mais recente).
    // Por configuracao: -Dmap.diretas="autoridade|tipo|nome|formato|https://...;outra|..." (so enderecos https). Sem configuracao, fica so a da TUB, como antes.
    static final String[][] DIRETAS = diretas(System.getProperty("map.diretas"));
    static String[][] diretas(String cfg) {
        if (cfg == null || cfg.isBlank()) return new String[][] {
            { "cm-braga", "horarios", "GTFS TUB (direto, tub.pt)", "ZIP", "https://tub.pt/developer/gtfs/feed/tub.zip" } };
        return Arrays.stream(cfg.split(";")).map(x -> x.trim().split("\\|", -1))
            .filter(q -> q.length == 5 && q[4].startsWith("https://")).toArray(String[][]::new);
    }
    /** As fontes diretas deste ciclo: as de cima (TUB ou -Dmap.diretas) e as GTFS ligadas pelo assistente (fornecimento, tipo_fonte 'gtfs', nao desligadas),
     *  lidas da BD pelo Camel (camel-sql, DC13) como os gateways em MapTempoReal. Se a BD nao responde, ficam so as de cima. */
    /** O SELECT que a rota "importar-diretas" corre (to sql:, camel-sql) para saber as fontes GTFS diretas ligadas pelo assistente. */
    static final String SQL_GTFS_DIRETAS = "SELECT a.codigo AS codigo, f.endereco AS endereco FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id "
        + "WHERE f.tipo_fonte = 'gtfs' AND f.estado <> 'desligado' AND f.endereco LIKE 'https://%' ORDER BY f.id";
    /** As linhas do SELECT acima (null se a BD nao respondeu) + as de configuracao -> a lista que a rota percorre. */
    static List<String[]> fontesDiretas(List<java.util.Map<String, Object>> linhas) {
        List<String[]> out = new ArrayList<>(Arrays.asList(DIRETAS));
        if (linhas != null) for (java.util.Map<String, Object> l : linhas) {
            String aut = String.valueOf(l.get("codigo")), url = String.valueOf(l.get("endereco"));
            boolean jaTem = false;
            for (String[] d : out) if (d[4].equals(url)) jaTem = true;
            if (!jaTem) out.add(new String[] { aut, "horarios", "GTFS direto (" + anfitriao(url) + ")", "ZIP", url });
        }
        return out;
    }
    static String anfitriao(String url) { try { String h = java.net.URI.create(url).getHost(); return h == null ? url : h; } catch (Exception e) { return url; } }
    /** Uma fonte direta: a resposta ao HEAD (codigo e Last-Modified) -> o recurso a importar (null se nao responde). */
    static Rec direta(String[] d, int codigo, String lm) {
        if (codigo == 405 || codigo == 501) { codigo = 200; lm = null; }   // o servidor nao aceita HEAD: segue-se sem a data (usa-se o dia de hoje) e o GET faz o resto
        if (codigo != 200) { log("FONTE DIRETA " + d[2] + ": resposta " + codigo + " (ignorada)"); return null; }
        String dia = lm == null || lm.isEmpty() ? java.time.LocalDate.now().toString()
            : java.time.ZonedDateTime.parse(lm, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).withZoneSameInstant(java.time.ZoneOffset.UTC).toLocalDate().toString();
        return new Rec(d[0], d[1], d[2], d[3], dia, d[4]);
    }

    // ---- Uma passagem do importador, em pecas para as rotas "importar", "importar-diretas" e "importar-recurso" (Ingestao.java)
    /** A resposta do catalogo do MAP. Devolve false (e regista o estado) se o MAP falhou: nao se apaga nada, continua a ultima versao valida (FIA-06 / DC6 / FUN-11). */
    static boolean catalogo(Ciclo c, Integer codigo, byte[] corpo, Throwable erro) {
        String motivo = erro != null ? erro.toString() : codigo == null || codigo < 200 || codigo >= 300 ? "HTTP " + codigo : null;
        if (motivo != null) {
            log("MAP SEM LIGACAO: " + (erro != null ? erro.getClass().getSimpleName() : motivo) + ". Mantem-se a ultima versao importada.");
            semLigacao = "MAP sem ligacao: " + motivo; semLigacaoEm = Instant.now().toString();
            estado(c.om, "*", "sem_ligacao", semLigacao);
            return false;
        }
        try { c.recs = new ArrayList<>(escolher(c.om.readTree(new String(corpo, java.nio.charset.StandardCharsets.UTF_8)))); return true; }
        catch (Exception e) {
            log("Resposta do MAP ilegivel: " + e);
            semLigacao = "MAP sem ligacao: resposta ilegivel"; semLigacaoEm = Instant.now().toString();
            estado(c.om, "*", "sem_ligacao", semLigacao); return false;
        }
    }
    static String idRec(Rec r) { return String.format("%-28s %-15s %s | %s", r.aut, r.tipo, r.data, r.nome); }
    /** Antes de descarregar: o MAP nao mudou? Entao nem se descarrega. */
    static boolean precisaDescarregar(Ciclo c, Rec r) {
        String[] p = c.memoria.getProperty(r.chave(), "").split("\\|", 3);
        if (p.length == 3 && p[0].equals(r.data) && p[1].equals(r.url)) { c.iguais++; return false; }
        return true;
    }
    /** O que veio do download -> {topico, chave, json}; null se a data mudou mas o conteudo nao. Lanca erro se o download falhou. */
    static String[] mensagem(Ciclo c, Rec r, Integer codigo, byte[] b) throws Exception {
        if (codigo == null || codigo < 200 || codigo >= 300) throw new java.io.IOException("HTTP " + codigo + " em " + r.url);
        String[] p = c.memoria.getProperty(r.chave(), "").split("\\|", 3);
        String h = sha(b);
        if (p.length == 3 && p[2].equals(h)) { c.memoria.setProperty(r.chave(), r.data + "|" + r.url + "|" + h); c.iguais++; return null; }      // mudou a data mas nao o conteudo
        ObjectNode msg = c.om.createObjectNode();
        String topico, chaveMsg = r.aut;
        if (r.tipo.equals("horarios")) {
            msg.put("autoridade", r.aut).put("tipo", "horarios").put("recurso", r.nome).put("data", r.data).put("licenca", r.licenca)
               .put("zipBase64", Base64.getEncoder().encodeToString(cortar(b)));
            topico = "map.gtfs";
        } else {
            msg.put("autoridade", r.aut).put("tema", r.tipo).put("recurso", r.nome).put("formato", r.formato)
               .put("data", r.data).put("licenca", r.licenca).put("base64", Base64.getEncoder().encodeToString(b));
            topico = "map.temas"; chaveMsg = r.aut + "|" + r.tipo;
        }
        c.memoria.setProperty(r.chave(), r.data + "|" + r.url + "|" + h);
        log((p.length == 3 ? "ALTERADO " : "NOVO     ") + idRec(r) + String.format(" | %.2f MB -> %s", b.length / 1048576.0, topico));
        c.novos++;
        return new String[] { topico, chaveMsg, c.om.writeValueAsString(msg) };
    }
    /** Depois de enviado: o estado do fornecimento. */
    static void enviado(Ciclo c, Rec r) { estado(c.om, r.aut, "a_atualizar", "importado " + r.nome); }
    static void falhou(Ciclo c, Rec r, Throwable e) {
        c.erros++;
        log("ERRO     " + idRec(r) + " -> " + e.getClass().getSimpleName() + ". Mantem-se a ultima versao.");
        estado(c.om, r.aut, "sem_ligacao", r.nome + ": " + e);
    }
    static void fim(Ciclo c) {
        guardar(c);
        log("Ciclo: " + c.recs.size() + " ficheiros | novos/alterados " + c.novos + " | sem alteracoes " + c.iguais + " | erros " + c.erros);
    }
}
