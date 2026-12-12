// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote(s) (M2):  transversal
// Papel (pattern): Suporte partilhado: catalogo em memoria (versoes ativas lidas da BD) e utilitarios
// Objeto(s) 4SRS:  nenhum proprio (dados lidos de {0a.1.1.d}, {0a.1.4.d}, {0a.2.1.d})
// UC folha (M2):   1.1 a 6.2 (suporte comum)
// Requisitos:      DES-03, DES-04
// Decisoes:        DC10, DC13
// ----------------------------------------------------------------------------------------------------------------------
// ServidorBase.java - configuracao, catalogo em memoria, SQL/tempo/distancia e JSON (partilhado por todos os servidores)
// (parte do antigo ServidorGeoTransit.java, dividido por pacote do M2; ver docs/rastreabilidade-codigo.md)
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

class ServidorBase {

    // ------------------------------------------------------------------ configuração
    static String env(String k, String d) { String v = System.getenv(k); return v == null || v.isBlank() ? d : v; }
    static final String DB_URL = env("DB_URL", "jdbc:mysql://localhost:3306/geotransit");
    static final String DB_USER = env("DB_USER", "root");
    static final String DB_PASS = env("DB_PASS", "geotransit");
    static final int PORTA = Integer.parseInt(env("PORTA", "8080"));
    static final boolean GESTAO_ABERTA = env("GESTAO_ABERTA", "nao").equalsIgnoreCase("sim");
    static final ZoneId FUSO = ZoneId.of("Europe/Lisbon");
    static final String MAP_API = "https://minhoaccesspoint.eu/api/3/action/package_search";
    static Path pastaApp, pastaServidor;

    static Connection ligar() throws SQLException { return DriverManager.getConnection(DB_URL, DB_USER, DB_PASS); }

    // As cinco regiões do Pentágono Urbano e o concelho a que correspondem na tabela regiao (que a ingestão preenche).
    // O centro só serve para pôr a região no mapa quando ainda não há paragens (ex.: Viana do Castelo).
    static final class Regiao {   // (era um record; campos de pacote para as outras classes do servidor)
        final String id, nome, concelho, autoridade; final double lat, lng;
        Regiao(String id, String nome, String concelho, double lat, double lng, String autoridade) { this.id = id; this.nome = nome; this.concelho = concelho; this.lat = lat; this.lng = lng; this.autoridade = autoridade; }
    }
    static final List<Regiao> REGIOES = List.of(
        new Regiao("braga", "Braga", "Braga", 41.5505, -8.4200, "cm-braga"),
        new Regiao("barcelos", "Barcelos", "Barcelos", 41.5317, -8.6190, "cm-barcelos"),
        new Regiao("famalicao", "Famalic\u00e3o", "Vila Nova de Famalic\u00e3o", 41.4080, -8.5198, "cm-vila-nova-de-famalicao"),
        new Regiao("guimaraes", "Guimar\u00e3es", "Guimar\u00e3es", 41.4425, -8.2918, "cm-guimaraes"),
        new Regiao("viana", "Viana do Castelo", "Viana do Castelo", 41.6932, -8.8329, "cm-viana-do-castelo"));
    static Regiao regiaoDoConcelho(String concelho) { for (Regiao r : REGIOES) if (r.concelho.equals(concelho)) return r; return null; }
    static Regiao regiao(String id) { for (Regiao r : REGIOES) if (r.id.equals(id)) return r; return null; }

    // A tabela autoridade só guarda o código do MAP (nome = código). Nomes para mostrar:
    static final Map<String, String> NOME_AUTORIDADE = Map.of(
        "cim-ave", "CIM do Ave", "cim-cavado", "CIM do C\u00e1vado", "cm-barcelos", "Munic\u00edpio de Barcelos",
        "cm-braga", "Munic\u00edpio de Braga", "cm-guimaraes", "Munic\u00edpio de Guimar\u00e3es",
        "cm-vila-nova-de-famalicao", "Munic\u00edpio de Vila Nova de Famalic\u00e3o", "cm-viana-do-castelo", "Munic\u00edpio de Viana do Castelo");
    static String nomeAutoridade(String codigo) { return NOME_AUTORIDADE.getOrDefault(codigo, codigo); }

    /** CON-01: a licenca como se mostra (o "license_id" do CKAN do MAP -> texto). Sem licenca (ou "notspecified" no MAP) diz so "Sem licenca"; um codigo desconhecido mostra-se como veio. */
    static String textoLicenca(String id) {
        if (id == null || id.isEmpty()) return "Sem licen\u00e7a";
        return switch (id) {
            case "cc-by" -> "CC BY";
            case "cc-nc" -> "CC NC";
            case "notspecified" -> "Sem licen\u00e7a";
            default -> id;
        };
    }

    // O GTFS gravado não tem a cor das linhas: cores fixas, atribuídas por ordem dentro de cada autoridade.
    static final String[] CORES = { "#0b6bcb", "#c62828", "#1b8a5a", "#7b3fa0", "#d0650a", "#00838f", "#ad1457", "#3949ab",
                                    "#5d7a1f", "#8d5524", "#0f6b3f", "#b8336a" };

    // ------------------------------------------------------------------ catálogo em memória
    static class Rota implements Serializable { long id, versao; boolean comTracado; String ext, curto, nome, aut, cor; Set<String> regioes = new LinkedHashSet<>(); List<String> paragens = new ArrayList<>(); List<double[]> geo = new ArrayList<>(); }
    static class Paragem implements Serializable { String id, nome; double lat, lng; List<Long> db = new ArrayList<>(); Set<String> ext = new LinkedHashSet<>(); Set<Long> rotas = new LinkedHashSet<>(); Set<String> regioes = new LinkedHashSet<>(); }
    static class Viagem implements Serializable { long id, rota, versao; String ext, servico, destino, tracado; int sentido; long[] paragens; int[] chegada, partida; }
    static class Ponto implements Serializable { String nome, tema, regiao; double lat, lng; }
    static class Versao implements Serializable { long id; String aut, importada, validade; }

    static class Catalogo implements Serializable {
        String assinatura, carregadoEm; int comTracado;
        Map<String, List<double[]>> tracados = new HashMap<>(); Map<Long, List<List<double[]>>> tracadosVersao = new HashMap<>();   // para desenhar o sentido de uma viagem concreta
        Map<Long, Versao> versoes = new HashMap<>();
        Map<String, String> licencas = new HashMap<>();           // CON-01: "autoridade|tema" (paragens, carregadores, estacionamento) -> licenca da versao ativa (o license_id do MAP)
        Map<Long, Rota> rotas = new LinkedHashMap<>();
        Map<String, Paragem> paragens = new LinkedHashMap<>();
        Map<Long, String> paragemDb = new HashMap<>();            // id na base -> id da paragem na interface (juntas)
        Map<Long, Viagem> viagens = new HashMap<>();
        Map<Long, List<long[]>> passagens = new HashMap<>();       // id da paragem na base -> [viagem, posição]
        Map<String, List<Long>> rotasRegiao = new HashMap<>();
        Map<String, List<String>> paragensRegiao = new HashMap<>();
        Map<String, List<Ponto>> pontosRegiao = new HashMap<>();
        Map<String, Set<String>> calendario = new HashMap<>();     // "versao|servico" -> dias (seg..dom) + intervalo
        Map<String, Object[]> calendarioDatas = new HashMap<>();
        Map<String, Map<LocalDate, Integer>> excecoes = new HashMap<>();
        Map<String, String> autoridadeRegiao = new HashMap<>();
        // tarifas do GTFS (db/06_tarifas.sql): zona de cada paragem (id na base), preco de cada tarifa e as regras
        Map<Long, String> zona = new HashMap<>();
        Map<Long, Map<String, Double>> tarifaPreco = new HashMap<>();             // versao -> tarifa -> preco
        Map<Long, Map<String, Double>> tarifaOD = new HashMap<>();                // versao -> "rota|origem|destino" -> preco mais baixo
        Map<Long, Map<String, Set<String>>> tarifaContem = new HashMap<>();       // versao -> tarifa -> zonas por onde pode passar

        boolean ativo(Viagem v, LocalDate d) {
            String k = v.versao + "|" + v.servico;
            Map<LocalDate, Integer> ex = excecoes.get(k);
            if (ex != null && ex.containsKey(d)) return ex.get(d) == 1;
            Object[] intervalo = calendarioDatas.get(k);
            if (intervalo == null) return false;
            if (d.isBefore((LocalDate) intervalo[0]) || d.isAfter((LocalDate) intervalo[1])) return false;
            return calendario.get(k).contains(d.getDayOfWeek().name());
        }
        String destino(Viagem v) {
            if (v.destino != null && !v.destino.isBlank()) return v.destino;
            Paragem p = paragens.get(paragemDb.get(v.paragens[v.paragens.length - 1]));
            return p == null ? "\u2014" : p.nome;
        }
    }
    static volatile Catalogo cat;

    static Catalogo carregar() throws SQLException {
        long t0 = System.currentTimeMillis();
        Catalogo c = new Catalogo();
        try (Connection db = ligar()) {
            c.assinatura = assinatura(db);
            for (String[] l : q(db, "SELECT v.id, a.codigo, DATE_FORMAT(v.importada_em,'%d-%m-%Y %H:%i'), DATE_FORMAT(v.validade_ate,'%d-%m-%Y') "
                    + "FROM conjunto_versao v JOIN autoridade a ON a.id = v.autoridade_id WHERE v.ativa = 1 AND v.tipo = 'horarios'")) {
                Versao v = new Versao(); v.id = Long.parseLong(l[0]); v.aut = l[1]; v.importada = l[2]; v.validade = l[3]; c.versoes.put(v.id, v);
            }
            for (String[] l : q(db, "SELECT a.codigo, v.tipo, IFNULL(t.codigo, ''), v.licenca FROM conjunto_versao v JOIN autoridade a ON a.id = v.autoridade_id LEFT JOIN tema t ON t.id = v.tema_id WHERE v.ativa = 1"))
                c.licencas.put(l[0] + "|" + (l[1].equals("horarios") ? "paragens" : l[2]), l[3] == null ? "" : l[3]);
            String ativas = " JOIN conjunto_versao v ON v.id = %s.versao_id AND v.ativa = 1 AND v.tipo = 'horarios' ";
            // rotas
            Map<String, Integer> corPorAut = new HashMap<>();
            for (String[] l : q(db, "SELECT r.id, r.versao_id, r.id_externo, r.nome_curto, r.nome_longo FROM rota r" + ativas.formatted("r")
                    + "ORDER BY r.versao_id, LENGTH(r.nome_curto), r.nome_curto")) {
                Rota r = new Rota(); r.id = Long.parseLong(l[0]); r.versao = Long.parseLong(l[1]); r.ext = l[2];
                r.curto = l[3] != null && !l[3].isBlank() ? l[3] : l[2]; r.nome = l[4] != null && !l[4].isBlank() ? l[4] : r.curto;
                r.aut = c.versoes.get(r.versao).aut;
                int i = corPorAut.merge(r.aut, 1, Integer::sum) - 1; r.cor = CORES[i % CORES.length];
                c.rotas.put(r.id, r);
            }
            for (String[] l : q(db, "SELECT rr.rota_id, g.nome FROM rota_regiao rr JOIN regiao g ON g.id = rr.regiao_id JOIN rota r ON r.id = rr.rota_id" + ativas.formatted("r"))) {
                Regiao g = regiaoDoConcelho(l[1]); Rota r = c.rotas.get(Long.parseLong(l[0]));
                if (g != null && r != null) { r.regioes.add(g.id); c.rotasRegiao.computeIfAbsent(g.id, k -> new ArrayList<>()).add(r.id); }
            }
            // paragens: a mesma paragem pode vir em duas versões (ex.: CIM do Cávado e Barcelos partilham as paragens).
            // Juntam-se quando têm o mesmo identificador e a mesma posição, para não aparecerem duas vezes no mapa.
            // o nome mostra-se sem a marca da zona tarifaria da TUB, ex.: "Baixo II (Limite 2/1)" -> "Baixo II"
            for (String[] l : q(db, "SELECT p.id, p.id_externo, p.nome, ST_Latitude(p.posicao), ST_Longitude(p.posicao) FROM paragem p" + ativas.formatted("p"))) {
                double lat = Double.parseDouble(l[3]), lng = Double.parseDouble(l[4]);
                String chave = l[1] + "|" + Math.round(lat * 1e5) + "|" + Math.round(lng * 1e5);
                Paragem p = c.paragens.get(chave);
                if (p == null) { p = new Paragem(); p.id = chave; p.nome = l[2] == null ? null : l[2].replaceAll("\\s*\\(Limite [^)]*\\)", "").trim(); p.lat = lat; p.lng = lng; c.paragens.put(chave, p); }
                p.db.add(Long.parseLong(l[0])); p.ext.add(l[1]); c.paragemDb.put(Long.parseLong(l[0]), chave);
            }
            // identificadores curtos para a interface
            Map<String, Paragem> porId = new LinkedHashMap<>(); int n = 0;
            for (Paragem p : c.paragens.values()) { p.id = "p" + (++n); porId.put(p.id, p); }
            Map<String, String> chaveParaId = new HashMap<>();
            for (Map.Entry<String, Paragem> e : c.paragens.entrySet()) chaveParaId.put(e.getKey(), e.getValue().id);
            c.paragemDb.replaceAll((k, v) -> chaveParaId.get(v));
            c.paragens = porId;
            for (String[] l : q(db, "SELECT pr.paragem_id, g.nome FROM paragem_regiao pr JOIN regiao g ON g.id = pr.regiao_id JOIN paragem p ON p.id = pr.paragem_id" + ativas.formatted("p"))) {
                Regiao g = regiaoDoConcelho(l[1]); String pid = c.paragemDb.get(Long.parseLong(l[0]));
                if (g != null && pid != null && c.paragens.get(pid).regioes.add(g.id)) c.paragensRegiao.computeIfAbsent(g.id, k -> new ArrayList<>()).add(pid);
            }
            // viagens e horários (todas as paragens de todas as viagens ativas; ~0,5 milhões de linhas)
            // tracado das linhas (shapes.txt), se a base ja o tiver (backend/db/04_tracados.sql e ingestao atualizada)
            boolean temTracado = !q(db, "SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'viagem' AND column_name = 'tracado_id'").isEmpty();
            Map<String, List<double[]>> tracados = new HashMap<>();
            if (temTracado) {
                for (String[] l : q(db, "SELECT t.versao_id, t.tracado_id, ST_AsText(t.percurso, 'axis-order=long-lat') FROM tracado t" + ativas.formatted("t"))) {
                    List<double[]> pts = new ArrayList<>();
                    String w = l[2].substring(l[2].indexOf('(') + 1, l[2].lastIndexOf(')'));
                    for (String par : w.split(",")) { String[] xy = par.trim().split("\\s+"); pts.add(new double[] { Double.parseDouble(xy[1]), Double.parseDouble(xy[0]) }); }
                    tracados.put(l[0] + "|" + l[1], simplificar(pts, 6));   // ~6 m chega para o mapa e o pedido fica mais leve
                }
            }
            for (String[] l : q(db, "SELECT x.id, x.rota_id, x.versao_id, x.id_externo, x.servico_id, x.sentido, x.destino, " + (temTracado ? "x.tracado_id" : "NULL") + " FROM viagem x" + ativas.formatted("x"))) {
                Viagem v = new Viagem(); v.id = Long.parseLong(l[0]); v.rota = Long.parseLong(l[1]); v.versao = Long.parseLong(l[2]);
                v.ext = l[3]; v.servico = l[4]; v.sentido = l[5] == null ? 0 : Integer.parseInt(l[5]); v.destino = l[6]; v.tracado = l[7];
                c.viagens.put(v.id, v);
            }
            try (Statement st = db.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                st.setFetchSize(Integer.MIN_VALUE);   // MySQL: lê linha a linha, sem guardar tudo
                try (ResultSet rs = st.executeQuery("SELECT h.viagem_id, h.paragem_id, TIME_TO_SEC(h.hora_chegada), TIME_TO_SEC(h.hora_partida) "
                        + "FROM horario_paragem h JOIN viagem x ON x.id = h.viagem_id" + ativas.formatted("x") + "ORDER BY h.viagem_id, h.sequencia")) {
                    long atual = -1; List<long[]> buf = new ArrayList<>();
                    while (rs.next()) {
                        long vid = rs.getLong(1);
                        if (vid != atual) { fecharViagem(c, atual, buf); atual = vid; buf.clear(); }
                        buf.add(new long[] { rs.getLong(2), rs.getLong(3), rs.getLong(4) });
                    }
                    fecharViagem(c, atual, buf);
                }
            }
            c.viagens.values().removeIf(v -> v.paragens == null || v.paragens.length < 2);
            // paragens por onde passa cada rota, e o traçado: a viagem com mais paragens no sentido 0 (a base não tem o traçado GTFS)
            Map<Long, Viagem> representativa = new HashMap<>();
            for (Viagem v : c.viagens.values()) {
                for (int i = 0; i < v.paragens.length; i++) {
                    c.passagens.computeIfAbsent(v.paragens[i], k -> new ArrayList<>()).add(new long[] { v.id, i });
                    Paragem p = c.paragens.get(c.paragemDb.get(v.paragens[i])); if (p != null) p.rotas.add(v.rota);
                }
                // prefere uma viagem com tra\u00e7ado (s\u00f3 se nenhuma tiver \u00e9 que a linha se desenha a direito de paragem em paragem)
                Viagem r = representativa.get(v.rota);
                boolean vt = v.tracado != null && tracados.containsKey(v.versao + "|" + v.tracado), rt = r != null && r.tracado != null && tracados.containsKey(r.versao + "|" + r.tracado);
                if (r == null || (vt && !rt) || (vt == rt && (v.sentido < r.sentido || (v.sentido == r.sentido && v.paragens.length > r.paragens.length)))) representativa.put(v.rota, v);
            }
            Map<Long, List<List<double[]>>> porVersao = new HashMap<>();   // tracados de cada versao (para as linhas que nao tem o seu)
            for (Map.Entry<String, List<double[]>> e : tracados.entrySet()) porVersao.computeIfAbsent(Long.parseLong(e.getKey().split("\\|")[0]), k -> new ArrayList<>()).add(e.getValue());
            c.tracados = tracados; c.tracadosVersao = porVersao;
            for (Rota r : c.rotas.values()) {
                Viagem v = representativa.get(r.id); if (v == null) continue;
                for (long pdb : v.paragens) { Paragem p = c.paragens.get(c.paragemDb.get(pdb)); if (p == null) continue; r.paragens.add(p.id); r.geo.add(new double[] { p.lat, p.lng }); }
                List<double[]> tr = v.tracado == null ? null : tracados.get(v.versao + "|" + v.tracado);
                if (tr != null && tr.size() >= 2) { r.geo = ServidorConsulta.remendar(tr, porVersao.getOrDefault(v.versao, List.of())); r.comTracado = true; }   // com tracado, a linha segue as estradas
                else if (r.geo.size() >= 2) r.geo = ServidorConsulta.colar(r.geo, porVersao.getOrDefault(v.versao, List.of()));   // sem tracado: segue o de outras linhas
            }
            c.comTracado = (int) c.rotas.values().stream().filter(r -> r.comTracado).count();
            // tarifas (so se a base ja as tiver: db/06_tarifas.sql)
            if (!q(db, "SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'tarifa_regra'").isEmpty()
                && !q(db, "SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'paragem' AND column_name = 'zona'").isEmpty()) {
                for (String[] l : q(db, "SELECT p.id, p.zona FROM paragem p" + ativas.formatted("p") + "WHERE p.zona IS NOT NULL AND p.zona <> ''"))
                    c.zona.put(Long.parseLong(l[0]), l[1]);
                for (String[] l : q(db, "SELECT t.versao_id, t.tarifa_id, t.preco FROM tarifa t" + ativas.formatted("t")))
                    c.tarifaPreco.computeIfAbsent(Long.parseLong(l[0]), k -> new HashMap<>()).put(l[1], Double.parseDouble(l[2]));
                for (String[] l : q(db, "SELECT t.versao_id, t.tarifa_id, t.rota, t.origem, t.destino, t.contem FROM tarifa_regra t" + ativas.formatted("t"))) {
                    long vv = Long.parseLong(l[0]); Double pr = c.tarifaPreco.getOrDefault(vv, Map.of()).get(l[1]);
                    if (pr == null) continue;
                    if (!l[3].isEmpty() && !l[4].isEmpty()) c.tarifaOD.computeIfAbsent(vv, k -> new HashMap<>()).merge(l[2] + "|" + l[3] + "|" + l[4], pr, Math::min);
                    else if (!l[5].isEmpty()) c.tarifaContem.computeIfAbsent(vv, k -> new HashMap<>()).computeIfAbsent(l[1], k -> new HashSet<>()).add(l[5]);
                }
            }
            // calendários e exceções
            String[] dias = { "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY" };
            for (String[] l : q(db, "SELECT s.versao_id, s.servico_id, s.segunda, s.terca, s.quarta, s.quinta, s.sexta, s.sabado, s.domingo, s.data_inicio, s.data_fim FROM servico_calendario s" + ativas.formatted("s"))) {
                String k = l[0] + "|" + l[1]; Set<String> ds = new HashSet<>();
                for (int i = 0; i < 7; i++) if ("1".equals(l[2 + i])) ds.add(dias[i]);
                c.calendario.put(k, ds); c.calendarioDatas.put(k, new Object[] { LocalDate.parse(l[9]), LocalDate.parse(l[10]) });
            }
            for (String[] l : q(db, "SELECT e.versao_id, e.servico_id, e.data, e.tipo FROM servico_excecao e" + ativas.formatted("e")))
                c.excecoes.computeIfAbsent(l[0] + "|" + l[1], k -> new HashMap<>()).put(LocalDate.parse(l[2]), Integer.parseInt(l[3]));
            // temas do MAP (carregadores, estacionamento) por região
            for (String[] l : q(db, "SELECT p.nome, ST_Latitude(p.posicao), ST_Longitude(p.posicao), t.codigo, JSON_UNQUOTE(JSON_EXTRACT(p.atributos, '$.regiao')) "
                    + "FROM ponto_tema p JOIN conjunto_versao v ON v.id = p.versao_id AND v.ativa = 1 AND v.tipo = 'tema' JOIN tema t ON t.id = v.tema_id")) {
                Regiao g = regiaoDoConcelho(l[4]); if (g == null) continue;
                Ponto p = new Ponto(); p.nome = l[0]; p.lat = Double.parseDouble(l[1]); p.lng = Double.parseDouble(l[2]); p.tema = l[3]; p.regiao = g.id;
                c.pontosRegiao.computeIfAbsent(g.id, k -> new ArrayList<>()).add(p);
            }
        }
        c.carregadoEm = LocalDateTime.now(FUSO).format(DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm"));
        System.out.printf("Cat\u00e1logo carregado em %.1f s: %d rotas (%d com tra\u00e7ado), %d paragens, %d viagens.%n",
            (System.currentTimeMillis() - t0) / 1000.0, c.rotas.size(), c.comTracado, c.paragens.size(), c.viagens.size());
        return c;
    }
    static void fecharViagem(Catalogo c, long id, List<long[]> buf) {
        Viagem v = c.viagens.get(id); if (v == null || buf.isEmpty()) return;
        int n = buf.size(); v.paragens = new long[n]; v.chegada = new int[n]; v.partida = new int[n];
        for (int i = 0; i < n; i++) { v.paragens[i] = buf.get(i)[0]; v.chegada[i] = (int) buf.get(i)[1]; v.partida[i] = (int) buf.get(i)[2]; }
    }
    // Douglas-Peucker em metros (aproximação local) sobre pontos [lat, lng]
    static List<double[]> simplificar(List<double[]> p, double tolM) {
        int n = p.size(); if (n <= 2) return p;
        double kx = 111320 * Math.cos(Math.toRadians(p.get(0)[0])), ky = 110540;
        boolean[] fica = new boolean[n]; fica[0] = fica[n - 1] = true;
        Deque<int[]> pilha = new ArrayDeque<>(); pilha.push(new int[] { 0, n - 1 });
        while (!pilha.isEmpty()) {
            int[] s = pilha.pop(); double max = -1; int im = -1;
            double ax = p.get(s[0])[1] * kx, ay = p.get(s[0])[0] * ky, bx = p.get(s[1])[1] * kx, by = p.get(s[1])[0] * ky, dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
            for (int i = s[0] + 1; i < s[1]; i++) {
                double px = p.get(i)[1] * kx, py = p.get(i)[0] * ky, t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2));
                double d = Math.hypot(px - (ax + t * dx), py - (ay + t * dy)); if (d > max) { max = d; im = i; }
            }
            if (im >= 0 && max > tolM) { fica[im] = true; pilha.push(new int[] { s[0], im }); pilha.push(new int[] { im, s[1] }); }
        }
        List<double[]> r = new ArrayList<>(); for (int i = 0; i < n; i++) if (fica[i]) r.add(p.get(i)); return r;
    }
    static String assinatura(Connection db) throws SQLException {
        return q(db, "SELECT IFNULL(GROUP_CONCAT(id ORDER BY id), '') FROM conjunto_versao WHERE ativa = 1").get(0)[0];
    }

    // ------------------------------------------------------------------ utilitários de SQL, tempo e distância
    static List<String[]> q(Connection db, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            try (ResultSet rs = ps.executeQuery()) {
                int n = rs.getMetaData().getColumnCount(); List<String[]> out = new ArrayList<>();
                while (rs.next()) { String[] l = new String[n]; for (int i = 0; i < n; i++) l[i] = rs.getString(i + 1); out.add(l); }
                return out;
            }
        }
    }
    static int x(Connection db, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = db.prepareStatement(sql)) { for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]); return ps.executeUpdate(); }
    }
    // "agora" em Lisboa; ?hora=HH:MM muda a hora para testar (como na demonstração)
    static LocalDateTime agora(Map<String, String> p) {
        LocalDateTime t = LocalDateTime.now(FUSO);
        String h = p.get("hora");
        if (h != null && h.matches("\\d{1,2}:\\d{2}")) { String[] s = h.split(":"); t = t.withHour(Integer.parseInt(s[0])).withMinute(Integer.parseInt(s[1])); }
        return t;
    }
    static int seg(LocalDateTime t) { return t.toLocalTime().toSecondOfDay(); }
    // as proximas (ate 4) partidas de hoje de uma linha na paragem de entrada escolhida, para o painel mostrar mais do que uma hora
    static List<String> proximasPartidas(Map<String, TreeSet<Integer>> partidas, long rota, Object paragem) {
        List<String> l = new ArrayList<>();
        TreeSet<Integer> t = partidas.get(rota + "|" + (paragem instanceof Map<?, ?> m ? m.get("id") : null));
        if (t != null) for (int h : t) { if (l.size() >= 4) break; l.add(hhmm(h)); }
        return l;
    }
    static String hhmm(int s) { s = Math.floorMod(s, 86400); return String.format("%02d:%02d", s / 3600, (s / 60) % 60); }
    static double metros(double la1, double lo1, double la2, double lo2) {
        double r = 6371000, f1 = Math.toRadians(la1), f2 = Math.toRadians(la2), df = f2 - f1, dl = Math.toRadians(lo2 - lo1);
        double a = Math.sin(df / 2) * Math.sin(df / 2) + Math.cos(f1) * Math.cos(f2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }
    // dia da semana pedido (uteis, sabados, domingos) -> a próxima data desse tipo a partir de hoje
    static LocalDate dataDoTipo(String tipo, LocalDate hoje) {
        for (int i = 0; i < 7; i++) { LocalDate d = hoje.plusDays(i); if (tipoDia(d).equals(tipo)) return d; }
        return hoje;
    }
    static String tipoDia(LocalDate d) { DayOfWeek w = d.getDayOfWeek(); return w == DayOfWeek.SUNDAY ? "domingos" : w == DayOfWeek.SATURDAY ? "sabados" : "uteis"; }

    // ------------------------------------------------------------------ JSON (escrita e leitura mínimas, sem bibliotecas)
    static String json(Object o) { StringBuilder sb = new StringBuilder(); escrever(sb, o); return sb.toString(); }
    @SuppressWarnings("unchecked")
    static void escrever(StringBuilder sb, Object o) {
        if (o == null) sb.append("null");
        else if (o instanceof String s) {
            sb.append('"');
            for (char ch : s.toCharArray()) switch (ch) {
                case '"' -> sb.append("\\\""); case '\\' -> sb.append("\\\\"); case '\n' -> sb.append("\\n"); case '\r' -> sb.append("\\r"); case '\t' -> sb.append("\\t");
                default -> { if (ch < 0x20 || ch == '<') sb.append(String.format("\\u%04x", (int) ch)); else sb.append(ch); }
            }
            sb.append('"');
        } else if (o instanceof Double d) sb.append(Math.round(d * 1e6) / 1e6);
        else if (o instanceof Number || o instanceof Boolean) sb.append(o);
        else if (o instanceof Map<?, ?> m) { sb.append('{'); boolean f = true; for (Map.Entry<?, ?> e : m.entrySet()) { if (!f) sb.append(','); f = false; escrever(sb, String.valueOf(e.getKey())); sb.append(':'); escrever(sb, e.getValue()); } sb.append('}'); }
        else if (o instanceof Collection<?> l) { sb.append('['); boolean f = true; for (Object e : l) { if (!f) sb.append(','); f = false; escrever(sb, e); } sb.append(']'); }
        else if (o instanceof double[] a) { sb.append('['); for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); escrever(sb, a[i]); } sb.append(']'); }
        else escrever(sb, String.valueOf(o));
    }
    static Map<String, Object> obj(Object... kv) { Map<String, Object> m = new LinkedHashMap<>(); for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]); return m; }

    static class Leitor {   // lê JSON (objetos, listas, texto, números, true/false/null)
        final String s; int i;
        Leitor(String s) { this.s = s; }
        Object valor() {
            espaco(); char c = s.charAt(i);
            if (c == '{') { i++; Map<String, Object> m = new LinkedHashMap<>(); espaco(); if (s.charAt(i) == '}') { i++; return m; }
                while (true) { espaco(); String k = texto(); espaco(); i++; m.put(k, valor()); espaco(); if (s.charAt(i++) == '}') return m; } }
            if (c == '[') { i++; List<Object> l = new ArrayList<>(); espaco(); if (s.charAt(i) == ']') { i++; return l; }
                while (true) { l.add(valor()); espaco(); if (s.charAt(i++) == ']') return l; } }
            if (c == '"') return texto();
            if (s.startsWith("true", i)) { i += 4; return true; }
            if (s.startsWith("false", i)) { i += 5; return false; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            int ini = i; while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            return Double.parseDouble(s.substring(ini, i));
        }
        String texto() {
            StringBuilder sb = new StringBuilder(); i++;
            while (true) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\') { char e = s.charAt(i++);
                    switch (e) { case 'n' -> sb.append('\n'); case 't' -> sb.append('\t'); case 'r' -> sb.append('\r'); case 'b' -> sb.append('\b'); case 'f' -> sb.append('\f');
                        case 'u' -> { sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; } default -> sb.append(e); } }
                else sb.append(c);
            }
        }
        void espaco() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
    }
    static Map<String, Object> lerJson(String s) {
        if (s == null || s.isBlank()) return new HashMap<>();
        Object o = new Leitor(s).valor();
        if (!(o instanceof Map)) return new HashMap<>();
        @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) o; return m;
    }
    static String str(Map<String, Object> m, String k) { Object o = m.get(k); return o == null ? "" : String.valueOf(o).trim(); }
    @SuppressWarnings("unchecked") static Map<String, Object> mapa(Object o) { return o instanceof Map ? (Map<String, Object>) o : new HashMap<>(); }
    @SuppressWarnings("unchecked") static List<Object> lista(Object o) { return o instanceof List ? (List<Object>) o : new ArrayList<>(); }


}
