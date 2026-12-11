// ServidorGeoTransit.java  -  servidores de consulta, gestão e suporte do GeoTransit (M2, DC9) sobre a base MySQL (DC13).
//
// Um só processo faz três coisas:
//   1. serve a interface (pasta frontend/) em http://localhost:8080
//   2. responde aos pedidos da interface:
//        /api/consulta/...  servidor de consulta: UC01 (rotas, paragem, destino), UC02 (veículos), UC03 (perto de mim)
//                           {0a.1.1.c} filtro e consulta de rotas, {0a.1.2.c} pesquisa por destino, {0a.1.4.c} temas do MAP,
//                           {0a.2.1.c} veículos (posição e ficha), {0a.3.1.c} localização, {0a.3.2.c} paragem de entrada
//        /api/gestao/...    servidor de gestão: UC04 (ligar fontes) e UC05 (fornecimentos)
//                           {0a.4.1.c} gestão de fontes, {0a.4.2.c} teste de ligação, {0a.5.1.c} painel de fornecimentos e último erro
//        /api/suporte/...   suporte: UC06 (ajuda e pedidos de suporte)
//                           {0a.6.1.c} ajuda, {0a.6.2.c} pedidos de suporte
//   3. lê a base que a ingestão (pasta backend/) preenche. Só escreve em fornecimento (UC04) e pedido_suporte (UC06).
//
// Ao arrancar carrega para memória as versões ATIVAS (rotas, paragens, viagens, horários e temas): a ingestão só muda
// a base de 6 em 6 horas, por isso o servidor verifica de 5 em 5 minutos se há versões novas e volta a carregar sozinho.
//
// Correr (na pasta do repositório):
//   java -cp backend/ingestao/mysql-connector-j-26.10.0.jar backend/servidor/ServidorGeoTransit.java
//   (ou backend\servidor\iniciar-servidor.bat no Windows; ou a tarefa "GeoTransit: servidor" no VS Code)
// Configuração por variáveis de ambiente (os mesmos nomes e valores por omissão da ingestão):
//   DB_URL (jdbc:mysql://localhost:3306/geotransit), DB_USER (root), DB_PASS (geotransit), PORTA (8080)
//   GESTAO_ABERTA=sim  deixa mudar fornecimentos a partir de outros computadores (por omissão só a partir deste PC,
//                      porque ainda não há autenticação do gestor)
// Testar sem browser:  ... ServidorGeoTransit.java testar   (escreve backend/servidor/teste-servidor.txt e termina)
//
// Só usa o JDK (Java 17 ou mais recente) e o driver JDBC do MySQL. Nada é inventado: o que a base não tem
// (traçado das linhas, licenças, Viana do Castelo, posições observadas) aparece como "sem dados".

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

public class ServidorGeoTransit {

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
    record Regiao(String id, String nome, String concelho, double lat, double lng, String autoridade) {}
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

    // O GTFS gravado não tem a cor das linhas: cores fixas, atribuídas por ordem dentro de cada autoridade.
    static final String[] CORES = { "#0b6bcb", "#c62828", "#1b8a5a", "#7b3fa0", "#d0650a", "#00838f", "#ad1457", "#3949ab",
                                    "#5d7a1f", "#8d5524", "#0f6b3f", "#b8336a" };

    // ------------------------------------------------------------------ catálogo em memória
    static class Rota implements Serializable { long id, versao; boolean comTracado; String ext, curto, nome, aut, cor; Set<String> regioes = new LinkedHashSet<>(); List<String> paragens = new ArrayList<>(); List<double[]> geo = new ArrayList<>(); }
    static class Paragem implements Serializable { String id, nome; double lat, lng; List<Long> db = new ArrayList<>(); Set<Long> rotas = new LinkedHashSet<>(); Set<String> regioes = new LinkedHashSet<>(); }
    static class Viagem implements Serializable { long id, rota, versao; String ext, servico, destino, tracado; int sentido; long[] paragens; int[] chegada, partida; }
    static class Ponto implements Serializable { String nome, tema, regiao; double lat, lng; }
    static class Versao implements Serializable { long id; String aut, importada, validade; }

    static class Catalogo implements Serializable {
        String assinatura, carregadoEm; int comTracado;
        Map<String, List<double[]>> tracados = new HashMap<>(); Map<Long, List<List<double[]>>> tracadosVersao = new HashMap<>();   // para desenhar o sentido de uma viagem concreta
        Map<Long, Versao> versoes = new HashMap<>();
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
            for (String[] l : q(db, "SELECT p.id, p.id_externo, p.nome, ST_Latitude(p.posicao), ST_Longitude(p.posicao) FROM paragem p" + ativas.formatted("p"))) {
                double lat = Double.parseDouble(l[3]), lng = Double.parseDouble(l[4]);
                String chave = l[1] + "|" + Math.round(lat * 1e5) + "|" + Math.round(lng * 1e5);
                Paragem p = c.paragens.get(chave);
                if (p == null) { p = new Paragem(); p.id = chave; p.nome = l[2]; p.lat = lat; p.lng = lng; c.paragens.put(chave, p); }
                p.db.add(Long.parseLong(l[0])); c.paragemDb.put(Long.parseLong(l[0]), chave);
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
                if (tr != null && tr.size() >= 2) { r.geo = remendar(tr, porVersao.getOrDefault(v.versao, List.of())); r.comTracado = true; }   // com tracado, a linha segue as estradas
                else if (r.geo.size() >= 2) r.geo = colar(r.geo, porVersao.getOrDefault(v.versao, List.of()));   // sem tracado: segue o de outras linhas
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

    // ================================================================== SERVIDOR DE CONSULTA (UC01, UC02, UC03)

    // Dados para o arranque da interface (vão dentro do index.html): regiões, autoridades e última importação.
    static Map<String, Object> inicio() {
        Catalogo c = cat; List<Object> regs = new ArrayList<>(), auts = new ArrayList<>();
        Map<String, String> fornEstado = new HashMap<>();
        try (Connection db = ligar()) {
            for (String[] l : q(db, "SELECT a.codigo, f.estado FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id WHERE f.tipo_fonte = 'mapa'")) fornEstado.put(l[0], l[1]);
        } catch (SQLException e) { System.out.println("aviso: " + e.getMessage()); }
        for (Regiao g : REGIOES) {
            List<Long> rs = c.rotasRegiao.getOrDefault(g.id, List.of());
            Versao v = c.versoes.values().stream().filter(x -> x.aut.equals(g.autoridade)).findFirst().orElse(null);
            Map<String, Object> imp = v == null ? null : obj("last", v.importada, "state", estadoTexto(fornEstado.getOrDefault(g.autoridade, "a_atualizar")), "validade", v.validade);
            regs.add(obj("id", g.id, "name", g.nome, "concelho", g.concelho, "hasData", !rs.isEmpty(), "nRoutes", rs.size(), "cityCenter", new double[] { g.lat, g.lng }, "importacao", imp));
        }
        Set<String> vistos = new LinkedHashSet<>();
        for (Versao v : c.versoes.values()) vistos.add(v.aut);
        for (String a : vistos) {
            String reg = null; for (Regiao g : REGIOES) if (g.autoridade.equals(a)) reg = g.id;
            auts.add(obj("id", a, "name", nomeAutoridade(a), "region", reg, "published", true, "license", "n\u00e3o indicada no MAP"));
        }
        List<Object> rotas = new ArrayList<>();   // todas as rotas, sem traçado (o traçado vem com a região)
        for (Rota r : c.rotas.values()) rotas.add(obj("id", "r" + r.id, "short", r.curto, "name", r.nome, "color", r.cor, "authority", r.aut,
            "region", r.regioes.isEmpty() ? null : r.regioes.iterator().next(), "regions", r.regioes));
        return obj("real", true, "regioes", regs, "autoridades", auts, "rotas", rotas, "carregadoEm", c.carregadoEm);
    }

    static Map<String, Object> rotaJson(Catalogo c, Rota r, String regiao) {
        return obj("id", "r" + r.id, "short", r.curto, "name", r.nome, "color", r.cor, "authority", r.aut, "region", regiao, "regions", r.regioes,
            "timetable", true, "stops", r.paragens, "geo", r.geo);
    }
    // as paragens e o traçado de uma viagem concreta (um sentido): a interface desenha a linha nesse sentido, para a entrada e a saída ficarem em cima dela
    static Map<String, Object> caminhoViagem(Catalogo c, Viagem v) {
        List<String> ids = new ArrayList<>(); List<double[]> pts = new ArrayList<>();
        for (long pdb : v.paragens) { Paragem p = c.paragens.get(c.paragemDb.get(pdb)); if (p == null) continue; ids.add(p.id); pts.add(new double[] { p.lat, p.lng }); }
        List<double[]> tr = v.tracado == null ? null : c.tracados.get(v.versao + "|" + v.tracado);
        List<List<double[]>> outros = c.tracadosVersao.getOrDefault(v.versao, List.of());
        List<double[]> geo = tr != null && tr.size() >= 2 ? remendar(tr, outros) : pts.size() >= 2 ? colar(pts, outros) : pts;
        return obj("stops", ids, "geo", geo);
    }
    static Map<String, Object> paragemJson(Paragem p) {
        List<String> rs = new ArrayList<>(); for (long r : p.rotas) rs.add("r" + r);
        return obj("id", p.id, "name", p.nome, "geo", new double[] { p.lat, p.lng }, "routes", rs, "regions", p.regioes);
    }
    static Map<String, Object> pontoJson(Ponto p) { return obj("name", p.nome, "geo", new double[] { p.lat, p.lng }); }

    // próxima partida de uma rota (no início de cada viagem) ou numa paragem
    static Integer proximaRota(Catalogo c, long rota, LocalDateTime t) {
        Integer best = null; LocalDate d = t.toLocalDate(); int s = seg(t);
        for (Viagem v : c.viagens.values()) if (v.rota == rota && v.partida[0] >= s && c.ativo(v, d) && (best == null || v.partida[0] < best)) best = v.partida[0];
        return best;
    }

    // ---- linhas sem tra\u00e7ado: em vez de ligar as paragens a direito (por cima dos pr\u00e9dios), segue o tra\u00e7ado de outras linhas da mesma rede
        static double colarDm(double[] a, double[] b) { double la = Math.toRadians((a[0] + b[0]) / 2), x = (b[1] - a[1]) * 111320 * Math.cos(la), y = (b[0] - a[0]) * 110540; return Math.hypot(x, y); }
    // proje\u00e7\u00e3o de p no segmento a-b: {dist\u00e2ncia em m, t em [0,1]}
    static double[] colarProj(double[] p, double[] a, double[] b) {
        double c = Math.cos(Math.toRadians(p[0])), ax = (a[1] - p[1]) * 111320 * c, ay = (a[0] - p[0]) * 110540, bx = (b[1] - p[1]) * 111320 * c, by = (b[0] - p[0]) * 110540;
        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy, t = l2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l2));
        return new double[] { Math.hypot(ax + t * dx, ay + t * dy), t };
    }
    static double[] colarPonto(double[] a, double[] b, double t) { return new double[] { a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t }; }
    // troco entre A e B por um tracado (de outra linha) que passe a menos de 30 m de A e depois de B; null se nao houver
    static List<double[]> troco(double[] A, double[] B, List<List<double[]>> tracados, List<double[]> exceto, double fator) {
        double reta = colarDm(A, B), melhor = Double.MAX_VALUE, f = 30.0 / 110540, fx = f / Math.cos(Math.toRadians(A[0]));
        double la0 = Math.min(A[0], B[0]) - f, la1 = Math.max(A[0], B[0]) + f, lo0 = Math.min(A[1], B[1]) - fx, lo1 = Math.max(A[1], B[1]) + fx;
        List<double[]> res = null;
        for (List<double[]> P : tracados) {
            if (P == exceto || P.size() < 2) continue;
            boolean pa = false, pb = false;   // pre-filtro: tem algum ponto perto de A e de B (caixa larga)
            for (double[] q : P) { if (Math.abs(q[0] - A[0]) < 0.004 && Math.abs(q[1] - A[1]) < 0.005) pa = true; if (Math.abs(q[0] - B[0]) < 0.004 && Math.abs(q[1] - B[1]) < 0.005) pb = true; if (pa && pb) break; }
            if (!pa || !pb) continue;
            int ka = -1, kb = -1; double da = 30, db = 30, ta = 0, tb = 0;
            for (int k = 0; k + 1 < P.size(); k++) { double[] q = colarProj(A, P.get(k), P.get(k + 1)); if (q[0] < da) { da = q[0]; ka = k; ta = q[1]; } }
            if (ka < 0) continue;
            for (int k = ka; k + 1 < P.size(); k++) { double[] q = colarProj(B, P.get(k), P.get(k + 1)); if (q[0] < db && (k > ka || q[1] >= ta)) { db = q[0]; kb = k; tb = q[1]; } }
            if (kb < 0) continue;
            List<double[]> s = new ArrayList<>(); s.add(colarPonto(P.get(ka), P.get(ka + 1), ta));
            for (int k = ka + 1; k <= kb; k++) s.add(P.get(k));
            s.add(colarPonto(P.get(kb), P.get(kb + 1), tb));
            double L = 0; for (int k = 1; k < s.size(); k++) L += colarDm(s.get(k - 1), s.get(k));
            if (L < melhor && L <= fator * reta + 150) { melhor = L; res = s; }
        }
        return res;
    }
    static List<double[]> colar(List<double[]> paragens, List<List<double[]>> tracados) {
        List<double[]> ps = new ArrayList<>(paragens);
        // tira paragens com coordenadas claramente erradas (um salto de km para fora e de volta)
        for (int i = 1; i + 1 < ps.size(); i++) {
            double a = colarDm(ps.get(i - 1), ps.get(i)), b = colarDm(ps.get(i), ps.get(i + 1)), c = colarDm(ps.get(i - 1), ps.get(i + 1));
            if (a + b > 3 * c + 1500) { ps.remove(i); i--; }
        }
        List<double[]> out = new ArrayList<>();
        if (ps.isEmpty()) return out;
        out.add(ps.get(0));
        for (int i = 1; i < ps.size(); i++) { List<double[]> t = troco(ps.get(i - 1), ps.get(i), tracados, null, 2.5); if (t != null) out.addAll(t); out.add(ps.get(i)); }
        return out;
    }
    // tracado com saltos a direito (pontos em falta no GTFS): cada salto de mais de 400 m segue outro tracado da mesma rede, se houver
    static List<double[]> remendar(List<double[]> tr, List<List<double[]>> tracados) {
        List<double[]> out = new ArrayList<>(); out.add(tr.get(0));
        for (int i = 1; i < tr.size(); i++) {
            double[] A = tr.get(i - 1), B = tr.get(i);
            if (colarDm(A, B) > 400) { List<double[]> t = troco(A, B, tracados, tr, 1.6); if (t != null) out.addAll(t); }
            out.add(B);
        }
        return out;
    }

    // dias em que uma rota sem serviço hoje circula: fimdesemana, sabados, domingos, uteis, nenhum (nos próximos 7 dias) ou null (dias variados)
    static String soCircula(EnumSet<DayOfWeek> ds) {
        if (ds == null || ds.isEmpty()) return "nenhum";
        boolean sab = ds.contains(DayOfWeek.SATURDAY), dom = ds.contains(DayOfWeek.SUNDAY), uteis = ds.stream().anyMatch(w -> w != DayOfWeek.SATURDAY && w != DayOfWeek.SUNDAY);
        if (!uteis) return sab && dom ? "fimdesemana" : sab ? "sabados" : "domingos";
        return !sab && !dom ? "uteis" : null;
    }

    // UC01 passos 2-3: rotas da região, com a próxima partida; paragens e temas da região
    static Map<String, Object> regiao(Map<String, String> p) {
        Catalogo c = cat; Regiao g = regiao(p.getOrDefault("id", ""));
        if (g == null) return obj("erro", "regi\u00e3o desconhecida");
        LocalDateTime t = agora(p);
        Map<Long, Integer> prox = new HashMap<>();
        LocalDate d = t.toLocalDate(); int s = seg(t);
        Set<Long> daRegiao = new HashSet<>(c.rotasRegiao.getOrDefault(g.id, List.of()));
        boolean algumAtivo = false; Set<Long> ativasHoje = new HashSet<>();
        for (Viagem v : c.viagens.values()) {
            if (!daRegiao.contains(v.rota) || !c.ativo(v, d)) continue;
            algumAtivo = true; ativasHoje.add(v.rota);
            if (v.partida[0] >= s) prox.merge(v.rota, v.partida[0], Math::min);
        }
        // rotas sem serviço hoje: em que dias circulam nos próximos 7 (para dizer "só ao fim de semana" em vez de parecer um erro)
        Map<Long, EnumSet<DayOfWeek>> diasSem = new HashMap<>();
        for (Viagem x : c.viagens.values()) {
            if (!daRegiao.contains(x.rota) || ativasHoje.contains(x.rota)) continue;
            for (int i = 1; i <= 7; i++) { LocalDate e = d.plusDays(i); if (c.ativo(x, e)) diasSem.computeIfAbsent(x.rota, k -> EnumSet.noneOf(DayOfWeek.class)).add(e.getDayOfWeek()); }
        }
        Versao v = c.versoes.values().stream().filter(x -> x.aut.equals(g.autoridade)).findFirst().orElse(null);
        if ("proximas".equals(p.get("so"))) {   // só a próxima partida de cada rota (para atualizar a lista)
            List<Object> l = new ArrayList<>();
            for (long id : c.rotasRegiao.getOrDefault(g.id, List.of())) { Integer n = prox.get(id); l.add(obj("id", "r" + id, "next", n == null ? null : hhmm(n), "semServicoHoje", !ativasHoje.contains(id), "soCircula", ativasHoje.contains(id) ? null : soCircula(diasSem.get(id)))); }
            return obj("region", g.id, "routes", l, "semServicoHoje", !l.isEmpty() && !algumAtivo, "validade", v == null ? null : v.validade);
        }
        List<Object> rotas = new ArrayList<>();
        for (long id : c.rotasRegiao.getOrDefault(g.id, List.of())) {
            Rota r = c.rotas.get(id); Map<String, Object> m = rotaJson(c, r, g.id);
            Integer n = prox.get(id); m.put("next", n == null ? null : hhmm(n)); m.put("semServicoHoje", !ativasHoje.contains(id)); m.put("soCircula", ativasHoje.contains(id) ? null : soCircula(diasSem.get(id))); rotas.add(m);
        }
        List<Object> paragens = new ArrayList<>();
        Set<String> ps = new LinkedHashSet<>(c.paragensRegiao.getOrDefault(g.id, List.of()));
        for (String pid : ps) paragens.add(paragemJson(c.paragens.get(pid)));
        List<Object> carregadores = new ArrayList<>(), estacionamento = new ArrayList<>();
        for (Ponto pt : c.pontosRegiao.getOrDefault(g.id, List.of())) (pt.tema.equals("carregadores") ? carregadores : estacionamento).add(pontoJson(pt));
        return obj("region", g.id, "noData", rotas.isEmpty(), "routes", rotas, "stops", paragens, "chargers", carregadores, "parking", estacionamento,
            "semServicoHoje", !rotas.isEmpty() && !algumAtivo, "validade", v == null ? null : v.validade);
    }

    // UC01 passo 4: horários de uma paragem num tipo de dia
    static Map<String, Object> paragem(Map<String, String> p) {
        Catalogo c = cat; Paragem pg = c.paragens.get(p.getOrDefault("id", ""));
        if (pg == null) return obj("erro", "paragem desconhecida");
        String tipo = p.getOrDefault("dia", "uteis");
        LocalDateTime t = agora(p); LocalDate hoje = t.toLocalDate();
        LocalDate d = dataDoTipo(tipo, hoje); boolean ehHoje = d.equals(hoje); int s = seg(t);
        Map<String, List<Integer>> horas = new LinkedHashMap<>(); Map<String, long[]> chaveRota = new HashMap<>(); Map<String, String> origem = new HashMap<>();
        boolean algumAtivo = false;
        for (long pdb : pg.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) {
            Viagem v = c.viagens.get(pa[0]); int i = (int) pa[1];
            if (i == v.paragens.length - 1) continue;           // última paragem da viagem: não há partida
            if (!c.ativo(v, d)) continue;
            algumAtivo = true;
            String k = v.rota + "|" + c.destino(v);
            horas.computeIfAbsent(k, x -> new ArrayList<>()); chaveRota.put(k, new long[] { v.rota });
            if (!origem.containsKey(k)) { Paragem po = c.paragens.get(c.paragemDb.get(v.paragens[0])); if (po != null) origem.put(k, po.nome); }   // de onde vem a viagem (para o sentido "origem -> destino")
            if (!ehHoje || v.partida[i] >= s) horas.get(k).add(v.partida[i]);
        }
        // rotas que passam na paragem mas não circulam nesse dia: aparecem sem horas
        for (long r : pg.rotas) if (horas.keySet().stream().noneMatch(k -> k.startsWith(r + "|"))) { String k = r + "|"; horas.put(k, new ArrayList<>()); chaveRota.put(k, new long[] { r }); }
        List<Object> rows = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> e : horas.entrySet()) {
            Rota r = c.rotas.get(chaveRota.get(e.getKey())[0]); List<Integer> l = e.getValue(); Collections.sort(l);
            List<String> ts = new ArrayList<>(); for (int x = 0; x < Math.min(4, l.size()); x++) ts.add(hhmm(l.get(x)));
            String sentido = e.getKey().substring(e.getKey().indexOf('|') + 1);
            List<String> outros = new ArrayList<>();   // sem servi\u00e7o neste tipo de dia: em que tipos circula nesta paragem
            if (sentido.isEmpty()) for (String tt : List.of("uteis", "sabados", "domingos")) {
                if (tt.equals(tipo)) continue; LocalDate dd = dataDoTipo(tt, hoje); boolean sim = false;
                for (long pdb : pg.db) { for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) { Viagem v = c.viagens.get(pa[0]); if (v.rota == r.id && pa[1] < v.paragens.length - 1 && c.ativo(v, dd)) { sim = true; break; } } if (sim) break; }
                if (sim) outros.add(tt);
            }
            rows.add(obj("route", "r" + r.id, "headsign", sentido.isEmpty() ? "N\u00e3o circula neste dia" : sentido, "times", ts, "origem", origem.get(e.getKey()), "outrosDias", outros));
        }
        rows.sort(Comparator.comparing(o -> c.rotas.get(Long.parseLong(((String) ((Map<?, ?>) o).get("route")).substring(1))).curto));
        Set<String> validades = new TreeSet<>(); for (long pdb : pg.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) { Versao v = c.versoes.get(c.viagens.get(pa[0]).versao); if (v.validade != null) validades.add(v.validade); }
        return obj("stop", pg.id, "day", tipo, "date", d.toString(), "rows", rows, "semServico", !algumAtivo, "validade", String.join(", ", validades),
            "buses", ehHoje ? proximosVeiculos(c, pg, t) : List.of());
    }

    // O autocarro que acaba a viagem no terminal faz logo a seguinte (o feed so da a viagem que ele esta a acabar, no sentido contrario). Se esta paragem so e servida
    // pela viagem seguinte da mesma linha, que parte do terminal onde a atual acaba, o veiculo conta para ela: {viagem seguinte, indice da paragem, tempo (s), metros}; null se nao for o caso.
    static Object[] viagemSeguinte(Catalogo c, Viagem v, Map<Long, Integer> idx, double[] geo, int s, LocalDate d, Set<Long> usadas) {
        Paragem fin = c.paragens.get(c.paragemDb.get(v.paragens[v.paragens.length - 1])); if (fin == null) return null;
        Viagem melhor = null; Paragem ft = null;
        for (Viagem t : c.viagens.values()) {
            if (t.rota != v.rota || t == v || usadas.contains(t.id) || !idx.containsKey(t.id) || !c.ativo(t, d)) continue;
            if (t.partida[0] < s - 120 || t.partida[0] > s + 1200 || idx.get(t.id) == t.paragens.length - 1) continue;
            Paragem f0 = c.paragens.get(c.paragemDb.get(t.paragens[0])); if (f0 == null || metros(fin.lat, fin.lng, f0.lat, f0.lng) > 500) continue;   // o fim de uma viagem e o inicio da seguinte podem ser paragens diferentes (ate ~500 m)
            if (melhor == null || t.partida[0] < melhor.partida[0]) { melhor = t; ft = f0; }
        }
        if (melhor == null) return null;
        double dist = metros(geo[0], geo[1], ft.lat, ft.lng);      // so se vai chegar ao terminal a tempo de fazer a viagem seguinte (no maximo 10 min depois da hora)
        if (dist > 4000 || s + dist * 1.3 / 5 > melhor.partida[0] + 600) return null;
        int i2 = idx.get(melhor.id), sai = Math.max(melhor.partida[0], s + (int) (dist * 1.3 / 5));
        double m = dist * 1.3; for (int q2 = 0; q2 < i2; q2++) m += distTroco(c, melhor, q2);
        usadas.add(melhor.id);
        return new Object[] { melhor, i2, sai + (melhor.chegada[i2] - melhor.partida[0]) - s, m };
    }
    static double distTroco(Catalogo c, Viagem v, int j) {   // metros entre a paragem j e a j+1 da viagem
        Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[j])), b = c.paragens.get(c.paragemDb.get(v.paragens[j + 1]));
        return a == null || b == null ? 0 : metros(a.lat, a.lng, b.lat, b.lng);
    }
    // onde o veiculo esta na viagem: {troco j (da paragem j a j+1), fracao t desse troco, distancia do veiculo a linha em m}; null se nao der
    static double[] projetaNaViagem(Catalogo c, Viagem v, double lat, double lng) {
        double kx = 83000, ky = 110540, melhor = Double.MAX_VALUE, bj = -1, bt = 0;
        for (int j = 0; j < v.paragens.length - 1; j++) {
            Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[j])), b = c.paragens.get(c.paragemDb.get(v.paragens[j + 1])); if (a == null || b == null) continue;
            double ax = a.lng * kx, ay = a.lat * ky, dx = b.lng * kx - ax, dy = b.lat * ky - ay, l2 = dx * dx + dy * dy;
            double t = l2 > 0 ? Math.max(0, Math.min(1, ((lng * kx - ax) * dx + (lat * ky - ay) * dy) / l2)) : 0;
            double d = Math.hypot(lng * kx - (ax + t * dx), lat * ky - (ay + t * dy));
            if (d < melhor) { melhor = d; bj = j; bt = t; }
        }
        return bj < 0 ? null : new double[] { bj, bt, melhor };
    }
    // tracado (pelas estradas) de cada viagem, guardado enquanto o catalogo for o mesmo
    static Catalogo cacheGeoCat; static final Map<Long, List<double[]>> cacheGeoViagem = new HashMap<>();
    @SuppressWarnings("unchecked")
    static synchronized List<double[]> geoDaViagem(Catalogo c, Viagem v) {
        if (cacheGeoCat != c) { cacheGeoViagem.clear(); cacheGeoCat = c; }
        return cacheGeoViagem.computeIfAbsent(v.id, k -> (List<double[]>) caminhoViagem(c, v).get("geo"));
    }
    // ponto a fracao f do troco entre as paragens a e b, seguindo o tracado da viagem; sem tracado, a direito
    // posicao (pelo tracado) que o horario da viagem da as `tt` segundos do dia; null se a viagem nao circula a essa hora.
    // O gateway simulado envia a viagem e o atraso: aqui a posicao e posta nas estradas (tt = hora de agora menos o atraso).
    static double[] posNoHorario(Catalogo c, Viagem v, int tt) {
        int n = v.paragens.length; if (n < 2 || tt < v.partida[0] || tt > v.chegada[n - 1]) return null;
        int i = 0; while (i < n - 1 && v.chegada[i + 1] <= tt) i++;
        Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[i])), b = c.paragens.get(c.paragemDb.get(v.paragens[Math.min(i + 1, n - 1)]));
        if (a == null || b == null) return null;
        double f = 0; int dur = v.chegada[Math.min(i + 1, n - 1)] - v.partida[i];
        if (tt > v.partida[i] && dur > 0) f = Math.min(1, (tt - v.partida[i]) / (double) dur);
        return pontoNoTroco(c, v, a, b, f);
    }
    // proxima paragem (nome) que o horario da viagem da as `tt` segundos do dia: o gateway simulado envia o id externo da paragem, que aqui nao e o id da BD
    // hora do dia (s) a que a posicao do gateway foi calculada (a da gravacao); se destoar muito da hora de agora, usa a de agora
    static int horaPosicao(String atualizada, int agora) {
        try { int h = java.time.LocalTime.parse(atualizada.substring(11)).toSecondOfDay(); return Math.abs(h - agora) <= 180 ? h : agora; }
        catch (Exception e) { return agora; }
    }
    static String proximaNoHorario(Catalogo c, Viagem v, int tt) {
        int n = v.paragens.length; if (n < 2 || tt < v.partida[0] || tt > v.chegada[n - 1]) return null;
        int i = 0; while (i < n - 1 && v.chegada[i + 1] <= tt) i++;
        Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[tt <= v.partida[i] ? i : Math.min(i + 1, n - 1)]));
        return a == null ? null : a.nome;
    }
    // "planeado" = as horas do horario (nas paragens). Veiculos a mexer so ha observados (feed real) e simulados (gateway simulado); os calculados so do horario ficam desligados.
    static final boolean VEICULOS_PLANEADOS = true;
    static double[] pontoNoTroco(Catalogo c, Viagem v, Paragem a, Paragem b, double f) {
        double[] reta = { a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f };
        List<double[]> g = geoDaViagem(c, v); if (g == null || g.size() < 2 || a == b) return reta;
        int ia = 0; double da = Double.MAX_VALUE;
        for (int k = 0; k < g.size(); k++) { double d = colarDm(g.get(k), new double[] { a.lat, a.lng }); if (d < da) { da = d; ia = k; } }
        int ib = -1; double db = Double.MAX_VALUE;
        for (int k = ia + 1; k < g.size(); k++) { double d = colarDm(g.get(k), new double[] { b.lat, b.lng }); if (d < db) { db = d; ib = k; } }
        if (ib <= ia || da > 150 || db > 150) return reta;
        double total = 0; for (int k = ia; k < ib; k++) total += colarDm(g.get(k), g.get(k + 1));
        double alvo = total * Math.max(0, Math.min(1, f)), feito = 0;
        for (int k = ia; k < ib; k++) {
            double seg = colarDm(g.get(k), g.get(k + 1));
            if (feito + seg >= alvo) { double t = seg > 0 ? (alvo - feito) / seg : 0; return colarPonto(g.get(k), g.get(k + 1), t); }
            feito += seg;
        }
        return g.get(ib);
    }
    // UC02: por linha desta paragem, os 3 autocarros mais proximos a chegar (observado, simulado ou, sem dados dinamicos, planeado pelo horario).
    // Com a viagem e a proxima paragem conhecidas, o tempo conta-se a partir da posicao do veiculo (e do horario dai em diante); com a viagem mas sem a proxima paragem, vem do horario (mais o atraso); sem a viagem, so se conta a distancia (a ~5 m/s) e nao se mostra tempo.
    static List<Object> proximosVeiculos(Catalogo c, Paragem pg, LocalDateTime t) {
        LocalDate d = t.toLocalDate(); int s = seg(t);
        Map<Long, Integer> idx = new HashMap<>();                                  // viagem -> posicao desta paragem nessa viagem
        for (long pdb : pg.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) idx.putIfAbsent(pa[0], (int) pa[1]);
        List<Object[]> cand = new ArrayList<>();                                   // {rota, tempo estimado (s), tipo, objeto}
        Set<Long> comDinamicos = new HashSet<>(); Set<String> comObservado = new HashSet<>(); Set<Long> seguintes = new HashSet<>();
        // observados e simulados: so de fornecimentos a atualizar e com posicao de ha menos de 10 min (FUN-09, UC02 A1)
        try (Connection db = ligar()) {
            for (String[] l : q(db, "SELECT a.codigo, vp.veiculo_id, vp.rota_id_externo, vp.viagem_id_externo, vp.proxima_paragem_id_externo, ST_Latitude(vp.posicao), ST_Longitude(vp.posicao), "
                    + "vp.tipo, vp.atraso_s, DATE_FORMAT(vp.atualizada_em, '%Y-%m-%dT%H:%i:%s') FROM veiculo_posicao vp JOIN fornecimento f ON f.id = vp.fornecimento_id JOIN autoridade a ON a.id = f.autoridade_id "
                    + "WHERE f.estado = 'a_atualizar' AND vp.atualizada_em >= NOW() - INTERVAL 10 MINUTE")) {
                Rota r = null; for (Rota x : c.rotas.values()) if (x.aut.equals(l[0]) && x.ext.equals(l[2])) { r = x; break; }
                if (r == null || !pg.rotas.contains(r.id)) continue;
                double[] geo = { Double.parseDouble(l[5]), Double.parseDouble(l[6]) }; double m = metros(geo[0], geo[1], pg.lat, pg.lng);
                Viagem v = null; for (Viagem x : c.viagens.values()) if (x.rota == r.id && x.ext.equals(l[3])) { v = x; break; }
                if (v != null && "simulado".equals(l[7]) && l[8] != null) {                                 // gateway simulado: posicao do horario (menos o atraso) sobre o tracado
                    double[] g2 = posNoHorario(c, v, horaPosicao(l[9], s) - Integer.parseInt(l[8])); if (g2 != null) { geo = g2; m = metros(geo[0], geo[1], pg.lat, pg.lng); }
                }
                Integer eta = null; String sentido = "\u2014";
                if (v != null) {
                    comObservado.add(v.ext); sentido = c.destino(v);
                    Integer i = idx.get(v.id); Integer eTerm = null;
                    if (i == null) {   // a viagem nao serve esta paragem: talvez o veiculo esteja a acabar no terminal e va fazer a viagem seguinte, que a serve
                        Object[] nx = viagemSeguinte(c, v, idx, geo, s, d, seguintes); if (nx == null) continue;
                        v = (Viagem) nx[0]; i = (Integer) nx[1]; eTerm = (Integer) nx[2]; m = (Double) nx[3]; comObservado.add(v.ext); sentido = c.destino(v);
                    }
                    if (i == v.paragens.length - 1) continue;                                           // acaba nesta paragem
                    int k = -1; if (l[4] != null) for (int j = 0; j < v.paragens.length; j++) if (l[4].equals(String.valueOf(v.paragens[j]))) { k = j; break; }
                    if (k >= 0 && i < k) continue;                                                       // ja passou por esta paragem
                    int atraso = l[8] == null ? 0 : Integer.parseInt(l[8]);
                    int e = eTerm != null ? eTerm : v.chegada[i] - s + atraso;
                    // posicao real do veiculo ao longo da viagem: o tempo e a distancia contam-se pelo percurso ate esta paragem; se ja a passou ou chegou a beira dela, sai da lista
                    double[] pr = eTerm != null ? null : projetaNaViagem(c, v, geo[0], geo[1]);
                    if (pr != null && pr[2] <= 150) {
                        int jj = (int) pr[0]; double tt = pr[1];
                        boolean aEsperar = i == 0 && jj == 0 && m <= 150;           // no terminal, a espera de sair: ainda nao passou pela paragem de partida
                        if (jj >= i && !aEsperar) continue;                        // ja passou por esta paragem
                        double resta = aEsperar ? m : (1 - tt) * distTroco(c, v, jj);
                        for (int q2 = jj + 1; q2 < i; q2++) resta += distTroco(c, v, q2);
                        if (resta < 30 && !aEsperar) continue;                     // chegou a beira da paragem
                        int dur = v.chegada[jj + 1] - v.partida[jj];
                        e = aEsperar ? Math.max(0, v.partida[0] - s + atraso) : (int) Math.round((1 - tt) * dur + (v.chegada[i] - v.chegada[jj + 1]));
                        m = resta;                                                 // distancia pelo percurso, a mesma que da o tempo
                    }
                    if (k < 0 && e < -60) continue;                                                      // sem proxima paragem: se pelo horario ja devia ter passado, ignora
                    eta = Math.max(0, e);
                }
                int chave = eta != null ? eta : (int) (m / 5);
                String prox = "\u2014"; if (l[4] != null) for (Paragem q2 : c.paragens.values()) if (q2.db.stream().anyMatch(x -> l[4].equals(String.valueOf(x)))) { prox = q2.nome; break; }
                if (v != null && "simulado".equals(l[7]) && l[8] != null) { String pn = proximaNoHorario(c, v, horaPosicao(l[9], s) - Integer.parseInt(l[8])); if (pn != null) prox = pn; }
                comDinamicos.add(r.id);
                cand.add(new Object[] { r.id, chave, l[7], obj("route", "r" + r.id, "id", "o" + l[0] + ":" + l[1], "type", l[7], "etaMin", eta == null ? null : (int) Math.ceil(eta / 60.0),
                    "meters", Math.round(m / 10) * 10, "headsign", sentido, "geo", geo,
                    "delay", l[8] == null ? null : Math.round(Integer.parseInt(l[8]) / 60.0), "nextStop", prox, "updated", l[9], "vehicle", l[1]) });
            }
        } catch (SQLException e) { System.out.println("proximosVeiculos: " + e.getMessage()); }
        // planeados (posicao calculada do horario, atualizada de 15 em 15 s como o feed real), so nas linhas que nao tem nenhum veiculo com dados dinamicos
        final int sq = s - s % 15;   // a posicao simulada muda ao ritmo do feed real (15 s), nao a cada segundo
        for (Viagem v : c.viagens.values()) {
            if (!VEICULOS_PLANEADOS || !pg.rotas.contains(v.rota) || comObservado.contains(v.ext) || comDinamicos.contains(v.rota)) continue;
            Integer i = idx.get(v.id); if (i == null) continue;
            int n = v.paragens.length; if (i == n - 1) continue;
            if (sq < v.partida[0] || sq > v.chegada[n - 1] || !c.ativo(v, d)) continue;
            int j = 0; while (j < n - 1 && v.chegada[j + 1] <= sq) j++;
            int eta; if (i > j) eta = v.chegada[i] - sq; else if (i == j && sq <= v.partida[j]) eta = 0; else continue;      // ainda vai chegar a esta paragem
            Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[j])), b = c.paragens.get(c.paragemDb.get(v.paragens[Math.min(j + 1, n - 1)]));
            double f = 0; int dur = v.chegada[Math.min(j + 1, n - 1)] - v.partida[j];
            if (sq > v.partida[j] && dur > 0) f = Math.min(1, (sq - v.partida[j]) / (double) dur);
            double[] geo = pontoNoTroco(c, v, a, b, f);   // sobre o tracado da viagem (pelas estradas), nao a direito
            cand.add(new Object[] { v.rota, eta, "planeado", obj("route", "r" + v.rota, "id", "v" + v.id, "type", "planeado", "etaMin", (int) Math.ceil(eta / 60.0),
                "meters", Math.round(metros(geo[0], geo[1], pg.lat, pg.lng) / 10) * 10, "headsign", c.destino(v), "geo", geo,
                "delay", null, "nextStop", j + 1 < n ? b.nome : a.nome, "updated", null, "vehicle", null) });
        }
        // por linha ficam os 3 reais que chegam primeiro; sem nenhum real, so o planeado que chega primeiro
        cand.sort(Comparator.comparingInt((Object[] x) -> (int) x[1]));
        Map<Long, Integer> porLinha = new HashMap<>(); List<Object> out = new ArrayList<>();
        for (Object[] x : cand) { long r = (long) x[0]; int n = porLinha.merge(r, 1, Integer::sum); if (n <= (comDinamicos.contains(r) ? 3 : 1)) out.add(x[3]); }
        return out;
    }

    // procura um destino pelo nome: paragens das cinco regiões e parques de estacionamento com nome
    // UC03/UC01: o que o utilizador escreveu -> um lugar. Por ordem: uma das cinco cidades (centro); paragem com esse nome;
    // parque/carregador com esse nome; paragem cujo nome contem o texto; e, se nada disso, a pesquisa do OpenStreetMap (Nominatim)
    // limitada ao Cavado/Ave (hospitais, escolas, ruas, freguesias...). "raio" = ate onde uma paragem serve esse lugar.
    static Map<String, Object> lugar(Catalogo c, String q, String reg) {
        q = q == null ? "" : q.trim();
        if (q.contains(" \u00b7 ")) { String[] s = q.split(" \u00b7 "); q = s[0].trim(); for (Regiao g : REGIOES) if (g.nome.equalsIgnoreCase(s[1].trim())) reg = g.id; }
        if (q.isEmpty()) return null;
        String n = normal(q); boolean comReg = reg != null && !reg.isEmpty();
        Paragem exato = null, exatoFora = null, parte = null;
        for (Paragem p : c.paragens.values()) {
            if (p.regioes.isEmpty()) continue;
            String pn = normal(p.nome); boolean naReg = !comReg || p.regioes.contains(reg);
            if (pn.equals(n)) { if (naReg) { exato = p; break; } if (exatoFora == null) exatoFora = p; }
            if (naReg && parte == null && pn.contains(n)) parte = p;
        }
        for (Regiao g : REGIOES)   // "Guimaraes", "Famalicao", "Vila Nova de Famalicao"... -> centro da cidade (antes de uma paragem com o mesmo nome)
            if (n.equals(normal(g.nome)) || n.equals(normal(g.concelho)) || n.equals(normal("centro de " + g.nome)))
                return obj("name", g.nome, "geo", new double[] { g.lat, g.lng }, "kind", "cidade", "region", g.id, "raio", 1200);
        if (exato == null) exato = exatoFora;
        if (exato != null) return paragemLugar(exato);
        for (List<Ponto> l : c.pontosRegiao.values()) for (Ponto pt : l)
            if ((!comReg || pt.regiao.equals(reg)) && normal(pt.nome).equals(n))
                return obj("name", pt.nome, "geo", new double[] { pt.lat, pt.lng }, "kind", "poi", "region", pt.regiao);
        if (parte != null) return paragemLugar(parte);
        for (List<Ponto> l : c.pontosRegiao.values()) for (Ponto pt : l)
            if ((!comReg || pt.regiao.equals(reg)) && normal(pt.nome).contains(n))
                return obj("name", pt.nome, "geo", new double[] { pt.lat, pt.lng }, "kind", "poi", "region", pt.regiao);
        return osm(c, q, comReg ? regiao(reg) : null);
    }
    static Map<String, Object> paragemLugar(Paragem p) { return obj("name", p.nome, "geo", new double[] { p.lat, p.lng }, "kind", "paragem", "id", p.id, "region", p.regioes.iterator().next()); }

    // pesquisa no OpenStreetMap (Nominatim), so dentro do Cavado/Ave; guarda as respostas (a politica do Nominatim pede poucos pedidos)
    static final Map<String, Optional<Map<String, Object>>> OSM_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    static long osmUltimo = 0;
    static Map<String, Object> osm(Catalogo c, String q, Regiao perto) {
        String chave = normal(q) + "|" + (perto == null ? "" : perto.id);
        Optional<Map<String, Object>> ja = OSM_CACHE.get(chave); if (ja != null) return ja.orElse(null);
        Map<String, Object> res = null;
        try {
            String texto = perto != null && !normal(q).contains(normal(perto.nome)) ? q + ", " + perto.concelho : q;   // "Hospital" escrito em Braga -> "Hospital, Braga"
            // se o texto diz a cidade ("castelo guimaraes"), procura so a volta dessa cidade; se nao, em todo o Cavado/Ave
            String caixa = "-8.95,41.85,-8.05,41.30";
            for (Regiao g : REGIOES) if (normal(q).contains(normal(g.nome))) caixa = (g.lng - 0.09) + "," + (g.lat + 0.07) + "," + (g.lng + 0.09) + "," + (g.lat - 0.07);
            String u = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&countrycodes=pt&accept-language=pt&bounded=1&viewbox=" + caixa + "&q="
                + java.net.URLEncoder.encode(texto, StandardCharsets.UTF_8);
            synchronized (OSM_CACHE) {   // o Nominatim pede no maximo 1 pedido por segundo
                long espera = osmUltimo + 1100 - System.currentTimeMillis(); if (espera > 0) Thread.sleep(espera);
                osmUltimo = System.currentTimeMillis();
            }
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(6))
                .header("User-Agent", "GeoTransit/1.0 (projeto academico, Universidade do Minho)").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) { System.out.println("pesquisa OSM: codigo " + r.statusCode()); return null; }   // erro ou limite de pedidos: nao se guarda como "nao existe"
            List<Object> l = lista(lerJson("{\"r\":" + r.body() + "}").get("r"));
            if (l.isEmpty() && !texto.equals(q)) { Map<String, Object> sem = osm(c, q, null); if (sem != null) OSM_CACHE.put(chave, Optional.of(sem)); return sem; }   // tenta sem a cidade
            if (!l.isEmpty()) {
                Map<String, Object> m = mapa(l.get(0));   // das 5 respostas, a mais importante (ex.: "castelo guimaraes" -> o Castelo de Guimaraes e nao um lugar chamado Castelo)
                for (Object o : l) { try { if (Double.parseDouble(str(mapa(o), "importance")) > Double.parseDouble(str(m, "importance"))) m = mapa(o); } catch (NumberFormatException ex) { } }
                double la = Double.parseDouble(str(m, "lat")), lo = Double.parseDouble(str(m, "lon"));
                String[] partes = str(m, "display_name").split(",\\s*"); String nome = partes[0]; for (int i = 1; i < partes.length; i++) if (!partes[i].matches("[0-9 -]+")) { nome += ", " + partes[i]; break; }   // salta numeros de porta (ex.: "Theatro Circo, 697")
                String tipo = str(m, "addresstype"); double raio = PERTO_DESTINO_M;
                if (List.of("city", "town", "municipality").contains(tipo)) raio = 1200; else if (List.of("village", "suburb", "quarter", "neighbourhood", "hamlet", "parish").contains(tipo)) raio = 700;
                // regiao do lugar = a da paragem mais perto
                Paragem pm = null; double dm = Double.MAX_VALUE;
                for (Paragem pg : c.paragens.values()) { if (pg.regioes.isEmpty()) continue; double d = metros(la, lo, pg.lat, pg.lng); if (d < dm) { dm = d; pm = pg; } }
                if (pm != null) res = obj("name", nome, "geo", new double[] { la, lo }, "kind", "osm", "region", pm.regioes.iterator().next(), "raio", raio);
            }
        } catch (Exception e) { System.out.println("pesquisa OSM: " + e.getMessage()); return null; }   // sem internet: fica so a pesquisa local (nao se guarda)
        OSM_CACHE.put(chave, Optional.ofNullable(res));
        return res;
    }
    static double raio(Map<String, Object> lugar) { Object r = lugar.get("raio"); return r instanceof Number ? ((Number) r).doubleValue() : PERTO_DESTINO_M; }
    static String normal(String s) { return java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").trim(); }
    static double[] geo(Map<String, Object> lugar) { return (double[]) lugar.get("geo"); }

    // próximas partidas numa paragem (todas as rotas), a partir de agora
    static Map<Long, Integer> proximasNaParagem(Catalogo c, Paragem p, LocalDateTime t) {
        Map<Long, Integer> m = new HashMap<>(); LocalDate d = t.toLocalDate(); int s = seg(t);
        for (long pdb : p.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) {
            Viagem v = c.viagens.get(pa[0]); int i = (int) pa[1];
            if (i < v.paragens.length - 1 && v.partida[i] >= s && c.ativo(v, d)) m.merge(v.rota, v.partida[i], Math::min);
        }
        return m;
    }

    static final double PERTO_DESTINO_M = 400;   // até onde uma paragem "serve" o destino (regra de negócio 5.4 e FUN-04: 400 m)

    // UC01 A1 / A2: rotas diretas que passam no destino; se nenhuma, as paragens mais próximas com rotas
    static Map<String, Object> destino(Map<String, String> p) {
        Catalogo c = cat; Map<String, Object> lugar = lugar(c, p.get("q"), p.get("regiao"));
        if (lugar == null) return obj("notFound", true);
        double[] g = geo(lugar); String reg = (String) lugar.get("region"); LocalDateTime t = agora(p);
        // partida noutra cidade (a escolhida nos botoes do Destino): so as rotas com viagens que passam primeiro nessa cidade e depois no destino,
        // e a proxima partida e a dessa cidade (ex.: de Braga para Famalicao, so Braga -> Famalicao e nao Guimaraes -> Famalicao)
        String origem = p.getOrDefault("regiao", ""); boolean outraCidade = !origem.isEmpty() && regiao(origem) != null && !origem.equals(reg);
        // se nao houver nenhuma linha ate ao raio do lugar, alarga-se aos poucos ate encontrar pelo menos uma (o Cavado/Ave cabe em ~60 km)
        // e diz-se a que distancia fica a paragem onde se sai
        List<Object> rotas = new ArrayList<>(); double r0 = raio(lugar);
        for (double raioM : new double[] { r0, Math.max(r0, 1000), Math.max(r0, 1600), Math.max(r0, 2500), 4000, 6000, 9000, 13000, 20000, 30000, 60000 }) {
            if (raioM < r0) continue;
            Map<Long, Paragem> maisPerto = new LinkedHashMap<>(); Map<Long, Double> dist = new HashMap<>();
            for (Paragem pg : c.paragens.values()) {
                double m = metros(g[0], g[1], pg.lat, pg.lng); if (m > raioM) continue;
                for (long r : pg.rotas) if (!dist.containsKey(r) || m < dist.get(r)) { dist.put(r, m); maisPerto.put(r, pg); }
            }
            Map<Long, Integer> partida = new HashMap<>(); Map<Long, String> deOnde = new HashMap<>(); Set<Long> servem = new HashSet<>();
            if (outraCidade) {
                LocalDate d = t.toLocalDate(); int s = seg(t);
                Set<Long> perto = new HashSet<>(); for (Paragem pg : c.paragens.values()) if (metros(g[0], g[1], pg.lat, pg.lng) <= raioM) perto.addAll(pg.db);
                for (long pdb : perto) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) {
                    Viagem v = c.viagens.get(pa[0]); int j = (int) pa[1];
                    for (int k = 0; k < j; k++) {
                        Paragem pk = c.paragens.get(c.paragemDb.get(v.paragens[k]));
                        if (pk == null || !pk.regioes.contains(origem)) continue;
                        servem.add(v.rota); deOnde.putIfAbsent(v.rota, pk.nome);   // onde se apanha (mesmo que hoje ja nao haja partidas)
                        if (c.ativo(v, d) && v.partida[k] >= s && (!partida.containsKey(v.rota) || v.partida[k] < partida.get(v.rota))) { partida.put(v.rota, v.partida[k]); deOnde.put(v.rota, pk.nome); }
                        break;   // a primeira paragem da viagem nessa cidade
                    }
                }
            }
            for (Map.Entry<Long, Paragem> e : maisPerto.entrySet()) {
                if (outraCidade && !servem.contains(e.getKey())) continue;
                Rota r = c.rotas.get(e.getKey()); Integer n = outraCidade ? partida.get(e.getKey()) : proximasNaParagem(c, e.getValue(), t).get(e.getKey());
                Map<String, Object> m = rotaJson(c, r, r.regioes.contains(reg) ? reg : r.regioes.isEmpty() ? reg : r.regioes.iterator().next());
                m.put("stopName", e.getValue().nome); m.put("next", n == null ? null : hhmm(n)); if (outraCidade) m.put("fromStop", deOnde.get(e.getKey()));
                if (raioM > r0) m.put("meters", Math.round(dist.get(e.getKey()) / 10) * 10);   // paragem mais longe do que o normal
                rotas.add(m);
            }
            if (!rotas.isEmpty()) break;
        }
        List<Object> carregadores = new ArrayList<>(), estacionamento = new ArrayList<>();
        for (Ponto pt : c.pontosRegiao.getOrDefault(reg, List.of())) {
            double m = metros(g[0], g[1], pt.lat, pt.lng);
            if (pt.tema.equals("carregadores") && m < 600) carregadores.add(pontoJson(pt));
            if (pt.tema.equals("estacionamento") && m < 400) estacionamento.add(pontoJson(pt));
        }
        Map<String, Object> res = obj("place", lugar, "region", reg, "routes", rotas, "chargers", carregadores, "parking", estacionamento, "from", outraCidade ? origem : null);
        if (rotas.isEmpty()) {
            List<Paragem> ps = new ArrayList<>();
            for (Paragem pg : c.paragens.values()) if (!pg.rotas.isEmpty() && pg.regioes.contains(reg)) ps.add(pg);
            ps.sort(Comparator.comparingDouble(pg -> metros(g[0], g[1], pg.lat, pg.lng)));
            List<Object> near = new ArrayList<>();
            for (Paragem pg : ps.subList(0, Math.min(3, ps.size()))) {
                List<String> rs = new ArrayList<>(); for (long r : pg.rotas) rs.add("r" + r);
                near.add(obj("stop", paragemJson(pg), "meters", Math.round(metros(g[0], g[1], pg.lat, pg.lng) / 10) * 10, "routes", rs));
            }
            res.put("nearest", near);
        }
        return res;
    }

    // percurso a pé pelas ruas (OpenStreetMap, perfil a pé); null se o serviço não responder (então usa-se a estimativa em linha reta x 1,3)
    // caminho a pe pelas ruas: primeiro o OSRM (perfil a pe do OpenStreetMap); se nao responder, o Valhalla (tambem do OpenStreetMap, perfil peao).
    // Se o OSRM falhar, durante 2 min vai-se logo ao Valhalla (para a pesquisa nao ficar a espera). Nada fica guardado (CON-06).
    static volatile long osrmFalhou = 0;
    static Map<String, Object> andarReal(double la1, double ln1, double la2, double ln2) {
        if (System.currentTimeMillis() - osrmFalhou > 120_000) {
            Map<String, Object> r = andarOsrm(la1, ln1, la2, ln2);
            if (r != null) return r;
            osrmFalhou = System.currentTimeMillis();
        }
        return andarValhalla(la1, ln1, la2, ln2);
    }
    // distancias a pe da origem a varias paragens num so pedido (OSRM "table"): uma ida em vez de uma por paragem. null = o servico falhou (usa-se andarReal um a um)
    static double[] andarTabela(double la, double ln, List<Paragem> ps) {
        if (System.currentTimeMillis() - osrmFalhou <= 120_000) return null;
        try {
            StringBuilder u = new StringBuilder(String.format(Locale.ROOT, "https://routing.openstreetmap.de/routed-foot/table/v1/foot/%.6f,%.6f", ln, la));
            StringBuilder dst = new StringBuilder();
            for (int i = 0; i < ps.size(); i++) { u.append(String.format(Locale.ROOT, ";%.6f,%.6f", ps.get(i).lng, ps.get(i).lat)); dst.append(i == 0 ? "" : ";").append(i + 1); }
            u.append("?sources=0&destinations=").append(dst).append("&annotations=distance");
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(u.toString())).timeout(Duration.ofSeconds(5))
                .header("User-Agent", "GeoTransit/1.0 (projeto academico, Universidade do Minho)").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) { System.out.println("distancias a pe (tabela): o servico respondeu " + r.statusCode()); return null; }
            List<Object> linhas = lista(lerJson(r.body()).get("distances")); if (linhas.isEmpty()) return null;
            List<Object> l0 = lista(linhas.get(0)); if (l0.size() != ps.size()) return null;
            double[] out = new double[ps.size()];
            for (int i = 0; i < out.length; i++) { if (l0.get(i) == null) return null; out[i] = Double.parseDouble(String.valueOf(l0.get(i))); }
            return out;
        } catch (Exception e) { System.out.println("distancias a pe (tabela): " + e.getClass().getSimpleName()); return null; }
    }
    static Map<String, Object> andarValhalla(double la1, double ln1, double la2, double ln2) {
        try {
            String q = String.format(Locale.ROOT, "{\"locations\":[{\"lat\":%.6f,\"lon\":%.6f},{\"lat\":%.6f,\"lon\":%.6f}],\"costing\":\"pedestrian\",\"directions_options\":{\"units\":\"kilometers\"}}", la1, ln1, la2, ln2);
            String u = "https://valhalla1.openstreetmap.de/route?json=" + java.net.URLEncoder.encode(q, StandardCharsets.UTF_8);
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(5))
                .header("User-Agent", "GeoTransit/1.0 (projeto academico, Universidade do Minho)").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) { System.out.println("caminho a pe (Valhalla): codigo " + r.statusCode()); return null; }
            Map<String, Object> trip = mapa(lerJson(r.body()).get("trip"));
            Map<String, Object> sum = mapa(trip.get("summary"));
            List<double[]> pts = new ArrayList<>();
            for (Object lg : lista(trip.get("legs"))) pts.addAll(polyline6(str(mapa(lg), "shape")));
            return obj("m", Double.parseDouble(str(sum, "length")) * 1000, "s", Double.parseDouble(str(sum, "time")), "geo", pts);
        } catch (Exception e) { System.out.println("caminho a pe (Valhalla): " + e.getClass().getSimpleName()); return null; }
    }
    static List<double[]> polyline6(String enc) {   // formato de linha codificada do Valhalla (precisao 6)
        List<double[]> pts = new ArrayList<>(); int i = 0; long la = 0, lo = 0;
        while (i < enc.length()) {
            long[] v = new long[2];
            for (int k = 0; k < 2; k++) { long res = 0; int sh = 0, b; do { b = enc.charAt(i++) - 63; res |= (long) (b & 0x1f) << sh; sh += 5; } while (b >= 0x20); v[k] = (res & 1) != 0 ? ~(res >> 1) : (res >> 1); }
            la += v[0]; lo += v[1]; pts.add(new double[] { la / 1e6, lo / 1e6 });
        }
        return pts;
    }
    static Map<String, Object> andarOsrm(double la1, double ln1, double la2, double ln2) {
        try {
            String u = String.format(Locale.ROOT, "https://routing.openstreetmap.de/routed-foot/route/v1/foot/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson", ln1, la1, ln2, la2);
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(5))
                .header("User-Agent", "GeoTransit/1.0 (projeto academico, Universidade do Minho)").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) { System.out.println("caminho a pe: o servico respondeu " + r.statusCode()); return null; }
            List<Object> rs = lista(lerJson(r.body()).get("routes")); if (rs.isEmpty()) return null;
            Map<String, Object> r0 = mapa(rs.get(0)); List<double[]> pts = new ArrayList<>();
            for (Object cobj : lista(mapa(r0.get("geometry")).get("coordinates"))) { List<Object> cc = lista(cobj); if (cc.size() >= 2) pts.add(new double[] { Double.parseDouble(String.valueOf(cc.get(1))), Double.parseDouble(String.valueOf(cc.get(0))) }); }
            return obj("m", Double.parseDouble(str(r0, "distance")), "s", Double.parseDouble(str(r0, "duration")), "geo", pts);
        } catch (Exception e) { System.out.println("caminho a pe: " + e.getClass().getSimpleName()); return null; }
    }
    // a melhor opcao sem o caminho a pe (o servico falhou nos pedidos em paralelo): pede outra vez, um de cada vez e com mais tempo
    static void caminhoQueFalta(Map<String, Object> o, double[] og, double[] dest) {
        double[] e = geoDe(o.get("stop")), s = geoDe(o.get("destStop"));
        if (o.get("walkIn") == null) { Map<String, Object> a = andarRealDeNovo(og[0], og[1], e[0], e[1]);
            if (a != null) { o.put("walkIn", a.get("geo")); o.put("walkInSecs", Math.round((Double) a.get("s"))); o.put("meters", Math.round((Double) a.get("m") / 10) * 10); } }
        if (o.get("walkOut") == null) { Map<String, Object> b = andarRealDeNovo(s[0], s[1], dest[0], dest[1]);
            if (b != null) { o.put("walkOut", b.get("geo")); o.put("walkOutSecs", Math.round((Double) b.get("s"))); o.put("destMeters", Math.round((Double) b.get("m") / 10) * 10); } }
    }
    static Map<String, Object> andarRealDeNovo(double la1, double ln1, double la2, double ln2) {
        return andarReal(la1, ln1, la2, ln2);
    }
    static double[] geoDe(Object paragemJson) { return (double[]) mapa(paragemJson).get("geo"); }
    // mede a pé (pelas ruas) as melhores candidatas, em paralelo, e descarta as que não compensam face a ir a pé até ao destino
    // ordena as candidatas pela estimativa a pe (linha reta x 1,3) e descarta as que nao compensam face a ir a pe ate ao destino.
    // O caminho pelas ruas pede-se depois, so para a melhor opcao, um pedido de cada vez (muitos pedidos juntos o servico recusa).
    static List<Map<String, Object>> refinarAPe(List<Map<String, Object>> ops, double[] og, double[] dest, double diretoEst) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> o : ops) {
            double am = ((Number) o.get("meters")).doubleValue(), bm = ((Number) o.get("destMeters")).doubleValue();
            if (am + bm >= diretoEst) continue;
            o.put("walkInSecs", Math.round(am / 1.3)); o.put("walkOutSecs", Math.round(bm / 1.3));
            o.put("_c", am / 1.3 + ((Number) o.get("espera")).doubleValue() + bm / 1.3); out.add(o);
        }
        out.sort(Comparator.comparingDouble(o -> (Double) o.get("_c"))); for (Map<String, Object> o : out) o.remove("_c");
        return out;
    }
    static final double RODEIO_A_PE = 1.3;   // a pé não se vai em linha reta: a distância real pelas ruas é, em média, ~30 % maior do que a reta
    // UC03: a partir da posição, a paragem onde entrar numa rota direta para o destino (entrada antes do destino, no sentido da viagem)
    static Map<String, Object> perto(Map<String, String> p) {
        Catalogo c = cat; Map<String, Object> lugar = lugar(c, p.get("q"), p.get("regiao"));
        if (lugar == null) return obj("notFound", true);
        double lat = Double.parseDouble(p.get("lat")), lng = Double.parseDouble(p.get("lng"));
        double[] g = geo(lugar); LocalDateTime t = agora(p); LocalDate d = t.toLocalDate(); int s = seg(t);
        double r0 = raio(lugar);
        // como no destino: se nao houver rota direta, alarga-se primeiro a zona do destino e depois a distancia a pe ate a paragem de entrada
        double[][] tentativas = { { r0, 1200 }, { Math.max(r0, 1000), 1200 }, { Math.max(r0, 1600), 1200 }, { Math.max(r0, 2500), 1500 }, { Math.max(r0, 4000), 2000 }, { Math.max(r0, 6000), 2500 } };
        for (double[] tt : tentativas) {
            Set<Long> destinos = new HashSet<>();
            for (Paragem pg : c.paragens.values()) if (metros(g[0], g[1], pg.lat, pg.lng) <= tt[0]) destinos.addAll(pg.db);
            List<Paragem> entradas = new ArrayList<>();
            for (Paragem pg : c.paragens.values()) if (metros(lat, lng, pg.lat, pg.lng) <= tt[1]) entradas.add(pg);
            entradas.sort(Comparator.comparingDouble(pg -> metros(lat, lng, pg.lat, pg.lng)));
            if (entradas.size() > 200) entradas = entradas.subList(0, 200);   // no centro das cidades ha muitas paragens perto: 40 deixava de fora a central de camionagem
            double melhor = Double.MAX_VALUE; Map<String, Object> res = null; Viagem vMelhor = null;
            double direto = metros(lat, lng, g[0], g[1]) * RODEIO_A_PE;   // a pé da origem ao destino, com o mesmo rodeio
            Map<Long, Double> custoRota = new HashMap<>(); Map<Long, Map<String, Object>> opcaoRota = new HashMap<>(); Map<Long, Viagem> viagemRota = new HashMap<>();   // a melhor opção direta de cada rota
            // paragem de entrada: a mais perto A PE (pelas ruas) com autocarro que de para apanhar; so entram as que ficam a menos de 25 m a pe dessa
            final boolean comOrigem = p.get("hoje") != null;
            Map<String, TreeSet<Integer>> partidas = new HashMap<>();   // por linha e paragem de entrada: as partidas de hoje que se apanham (para mostrar as proximas, nao so a primeira)
            Map<Paragem, Double> pe = new HashMap<>();
            if (comOrigem) {
                List<Paragem> viaveis = new ArrayList<>();
                for (Paragem e : entradas) {
                    double a0 = metros(lat, lng, e.lat, e.lng) * RODEIO_A_PE; boolean ok = false;
                    busca:
                    for (long pdb : e.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) {
                        Viagem v = c.viagens.get(pa[0]); int i = (int) pa[1]; int j = -1;
                        for (int k = i + 1; k < v.paragens.length; k++) if (destinos.contains(v.paragens[k])) { j = k; break; }
                        if (j < 0 || !(c.ativo(v, d) && v.partida[i] >= s + a0 / 1.3)) continue;
                        Paragem pd0 = c.paragens.get(c.paragemDb.get(v.paragens[j]));
                        if (a0 + (pd0 == null ? 0 : metros(g[0], g[1], pd0.lat, pd0.lng) * RODEIO_A_PE) >= direto) continue;
                        ok = true; break busca;
                    }
                    if (ok) { viaveis.add(e); if (viaveis.size() >= 3) break; }   // as mais perto em linha reta que servem
                }
                Map<Paragem, Double> reais = new HashMap<>(); double minReal = Double.MAX_VALUE;
                double[] tab = viaveis.isEmpty() ? null : andarTabela(lat, lng, viaveis);   // todas as distancias num so pedido
                for (int vi = 0; vi < viaveis.size(); vi++) {   // se a tabela falhar, um pedido de cada vez; se o servico de rotas falhar, fica a estimativa
                    Paragem e = viaveis.get(vi); double m;
                    if (tab != null) m = tab[vi];
                    else { Map<String, Object> r = andarReal(lat, lng, e.lat, e.lng); m = r != null ? (Double) r.get("m") : metros(lat, lng, e.lat, e.lng) * RODEIO_A_PE; }
                    reais.put(e, m); minReal = Math.min(minReal, m);
                }
                for (Paragem e : viaveis) if (reais.get(e) <= minReal + 25) pe.put(e, reais.get(e));
            }
            for (Paragem e : entradas) {
                if (comOrigem && !pe.isEmpty() && !pe.containsKey(e)) continue;   // so a paragem mais perto a pe (e as quase iguais)
                double andar = pe.containsKey(e) ? pe.get(e) : metros(lat, lng, e.lat, e.lng) * RODEIO_A_PE;   // a pé não se vai em linha reta
                for (long pdb : e.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) {
                    Viagem v = c.viagens.get(pa[0]); int i = (int) pa[1]; int j = -1;
                    for (int k = i + 1; k < v.paragens.length; k++) if (destinos.contains(v.paragens[k])) { j = k; break; }
                    if (j < 0) continue;
                    boolean hoje = c.ativo(v, d) && v.partida[i] >= s + andar / 1.3;   // so conta o autocarro se der tempo de chegar a paragem a pe
                    if (!hoje && p.get("hoje") != null) continue;   // a melhor opção do Destino só tem viagens que ainda partem hoje
                    double espera = hoje ? (v.partida[i] - s - andar / 1.3) : 4 * 3600;   // sem partida hoje: fica atras das que tem
                    Paragem pd = c.paragens.get(c.paragemDb.get(v.paragens[j]));
                    double depois = pd == null ? 0 : metros(g[0], g[1], pd.lat, pd.lng) * RODEIO_A_PE;
                    if (p.get("hoje") != null && andar + depois >= direto) continue;   // se a pé até ao destino é menos do que andar até à paragem e da saída ao destino, o autocarro não compensa
                    if (hoje) partidas.computeIfAbsent(v.rota + "|" + e.id, k -> new TreeSet<>()).add(v.partida[i]);
                    double custo = andar / 1.3 + espera + depois / 1.3;      // segundos: a pe a ~1,3 m/s (ate a paragem e da paragem ao destino)
                    Double ant = custoRota.get(v.rota);
                    if (ant == null || custo < ant) {
                        custoRota.put(v.rota, custo); viagemRota.put(v.rota, v);
                        opcaoRota.put(v.rota, obj("route", "r" + v.rota, "headsign", c.destino(v), "stop", paragemJson(e), "destStop", paragemJson(pd),
                            "meters", Math.round(andar / 10) * 10, "next", hoje ? hhmm(v.partida[i]) : null, "arrive", hoje ? hhmm(v.chegada[j]) : null,
                            "destMeters", Math.round(depois / 10) * 10, "espera", espera, "_rid", v.rota,
                            "busSecs", v.chegada[j] - v.partida[i], "fare", bilhete(c, v, i, j)));
                    }
                    if (custo < melhor) {
                        melhor = custo; vMelhor = v;
                        res = obj("place", lugar, "route", "r" + v.rota, "headsign", c.destino(v), "stop", paragemJson(e), "destStop", paragemJson(pd),
                            "meters", Math.round(andar / 10) * 10, "next", hoje ? hhmm(v.partida[i]) : null, "arrive", hoje ? hhmm(v.chegada[j]) : null,
                            "destMeters", Math.round(depois / 10) * 10, "busSecs", v.chegada[j] - v.partida[i], "fare", bilhete(c, v, i, j));
                    }
                }
            }
            if (res != null && p.get("hoje") != null) {
                // Destino com origem: as melhores candidatas são medidas a pé pelas ruas (serviço de rotas do OpenStreetMap); se não responder, fica a estimativa
                List<Map<String, Object>> ops = new ArrayList<>(opcaoRota.values()); ops.sort(Comparator.comparingDouble(o -> custoRota.get(((Number) o.get("_rid")).longValue())));
                ops = refinarAPe(ops, new double[] { lat, lng }, g, direto);
                if (ops.isEmpty()) continue;   // com os percursos reais nenhuma compensa: alarga a procura
                Map<String, Object> mb = ops.get(0); long rm = ((Number) mb.get("_rid")).longValue();
                caminhoQueFalta(mb, new double[] { lat, lng }, g);   // o servico de rotas recusa muitos pedidos seguidos: a melhor opcao volta a pedir o que faltou
                Map<String, Object> out = obj("place", lugar); out.putAll(mb); out.remove("_rid"); out.remove("espera"); out.put("nexts", proximasPartidas(partidas, rm, mb.get("stop")));
                out.put("path", caminhoViagem(c, viagemRota.get(rm)));
                List<Object> outras = new ArrayList<>();
                for (Map<String, Object> o : ops.subList(1, ops.size())) {
                    long rid = ((Number) o.get("_rid")).longValue(); o.remove("_rid"); o.remove("espera");
                    if (o.get("next") == null || outras.size() >= 15) continue;
                    o.put("path", caminhoViagem(c, viagemRota.get(rid))); o.put("nexts", proximasPartidas(partidas, rid, o.get("stop")));
                    Rota r = c.rotas.get(rid); o.put("info", rotaJson(c, r, r.regioes.isEmpty() ? "" : r.regioes.iterator().next())); outras.add(o);
                }
                out.put("outras", outras); return out;
            }
            if (res != null) {
                res.put("path", caminhoViagem(c, vMelhor));   // com o sentido usado, para a interface o desenhar
                // as outras rotas que ligam a origem ao destino no sentido certo, das melhores para as piores (só as que ainda têm partida hoje)
                final Map<Long, Double> cr = custoRota; long rm = vMelhor.rota; List<Object> outras = new ArrayList<>();
                for (Long rid : cr.keySet().stream().sorted(Comparator.comparingDouble(cr::get)).toList()) {
                    if (rid == rm || opcaoRota.get(rid).get("next") == null || outras.size() >= 15) continue;
                    Map<String, Object> o = opcaoRota.get(rid); o.put("path", caminhoViagem(c, viagemRota.get(rid)));
                    Rota r = c.rotas.get(rid); o.put("info", rotaJson(c, r, r.regioes.isEmpty() ? "" : r.regioes.iterator().next())); outras.add(o);
                }
                res.put("outras", outras); return res;
            }
        }
        Map<String, Object> dst = destino(p);
        return obj("place", lugar, "none", true, "routes", dst.getOrDefault("routes", List.of()));
    }

    // Preco do bilhete inteiro (de bordo) da viagem v, entrando na paragem i e saindo na j. Null se nao houver informacao (nada se inventa).
    //  - GTFS com tarifas (Braga, CIM do Cavado, Barcelos, CIM do Ave): pela zona de entrada e de saida, ou pelas zonas por onde passa;
    //  - Guimaraes (o GTFS nao as tem): tabela tarifaria 2026 da Guimabus, por km (guimabus.pt/tarifarios);
    //  - Famalicao (o GTFS nao as tem): tarifario 2026 aprovado pela Camara, por numero de zonas (as zonas vem do GTFS).
    static final double[][] GUIMABUS_KM = { { 2, 1.25 }, { 4, 1.70 }, { 6, 2.25 }, { 8, 2.50 }, { 10, 2.65 }, { 12, 2.75 }, { 14, 2.90 },
        { 16, 3.05 }, { 18, 3.30 }, { 20, 3.50 }, { 22, 3.80 }, { 24, 4.00 }, { 28, 4.25 } };
    static Map<String, Object> bilhete(Catalogo c, Viagem v, int i, int j) {
        Versao ve = c.versoes.get(v.versao); String aut = ve == null ? "" : ve.aut;
        String zi = c.zona.get(v.paragens[i]), zj = c.zona.get(v.paragens[j]);
        Map<String, Double> od = c.tarifaOD.get(v.versao);
        if (od != null && zi != null && zj != null) {
            Rota r = c.rotas.get(v.rota);
            Double pr = r == null ? null : od.get(r.ext + "|" + zi + "|" + zj);
            if (pr == null) pr = od.get("|" + zi + "|" + zj);
            if (pr != null) return obj("price", pr, "source", "GTFS " + nomeAutoridade(aut));
        }
        Set<String> zonas = new LinkedHashSet<>();
        for (int k = i; k <= j; k++) { String z = c.zona.get(v.paragens[k]); if (z != null) zonas.add(z); }
        Map<String, Set<String>> ct = c.tarifaContem.get(v.versao);
        if (ct != null && !zonas.isEmpty()) {
            Double exata = null, cobre = null;
            for (Map.Entry<String, Set<String>> e : ct.entrySet()) {
                Double pr = c.tarifaPreco.get(v.versao).get(e.getKey()); if (pr == null || !e.getValue().containsAll(zonas)) continue;
                if (e.getValue().equals(zonas)) exata = exata == null ? pr : Math.min(exata, pr);
                else cobre = cobre == null ? pr : Math.min(cobre, pr);
            }
            Double pr = exata != null ? exata : cobre;
            if (pr != null) return obj("price", pr, "source", "GTFS " + nomeAutoridade(aut));
        }
        if (aut.equals("cm-guimaraes")) {
            double m = 0;
            for (int k = i; k < j; k++) {
                Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[k])), b = c.paragens.get(c.paragemDb.get(v.paragens[k + 1]));
                if (a == null || b == null) return null;
                m += metros(a.lat, a.lng, b.lat, b.lng);
            }
            double km = Math.ceil(m / 1000);
            for (double[] f : GUIMABUS_KM) if (km <= f[0]) return obj("price", f[1], "source", "Tabela tarif\u00e1ria Guimabus 2026 (por km)");
            return null;
        }
        if (aut.equals("cm-vila-nova-de-famalicao") && !zonas.isEmpty() && zi != null && zj != null)
            return obj("price", zonas.size() <= 2 ? 1.55 : 2.05, "source", "Tarif\u00e1rio 2026 da C\u00e2mara de Famalic\u00e3o");
        return null;
    }

    // a origem escrita no Destino: o mesmo que a pesquisa de lugares
    static Map<String, Object> lugarPedido(Map<String, String> p) {
        Map<String, Object> l = lugar(cat, p.get("q"), p.get("regiao"));
        return l == null ? obj("notFound", true) : obj("place", l);
    }
    // morada de um ponto clicado no mapa (OpenStreetMap, Nominatim reverse); sem internet, a paragem mais perto
    static Map<String, Object> morada(Map<String, String> p) {
        Catalogo c = cat; double lat = Double.parseDouble(p.get("lat")), lng = Double.parseDouble(p.get("lng"));
        Paragem pm = null; double dm = Double.MAX_VALUE;
        for (Paragem pg : c.paragens.values()) { if (pg.regioes.isEmpty()) continue; double m = metros(lat, lng, pg.lat, pg.lng); if (m < dm) { dm = m; pm = pg; } }
        String reg = pm == null ? null : pm.regioes.iterator().next();
        String nome = null;   // CON-06: a localização não fica guardada, por isso não há cache de moradas
        if (nome == null) {
            try {
                synchronized (OSM_CACHE) { long espera = osmUltimo + 1100 - System.currentTimeMillis(); if (espera > 0) Thread.sleep(espera); osmUltimo = System.currentTimeMillis(); }
                String u = String.format(Locale.ROOT, "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&accept-language=pt&lat=%.6f&lon=%.6f", lat, lng);
                HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(6))
                    .header("User-Agent", "GeoTransit/1.0 (projeto academico, Universidade do Minho)").GET().build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() == 200) {
                    Map<String, Object> m = lerJson(r.body()), a = mapa(m.get("address"));
                    String rua = str(a, "road"), num = str(a, "house_number"), loc = !str(a, "city").isEmpty() ? str(a, "city") : !str(a, "town").isEmpty() ? str(a, "town") : !str(a, "village").isEmpty() ? str(a, "village") : str(a, "suburb");
                    if (!rua.isEmpty()) nome = rua + (num.isEmpty() ? "" : " " + num) + (loc.isEmpty() ? "" : ", " + loc);
                    else if (!str(m, "name").isEmpty()) nome = str(m, "name");
                }
            } catch (Exception e) { System.out.println("morada OSM: " + e.getMessage()); }
        }
        if (nome == null) nome = pm != null && dm < 400 ? "Perto de " + pm.nome : "Ponto escolhido no mapa";
        return obj("place", obj("name", nome, "geo", new double[] { lat, lng }, "kind", "ponto", "region", reg));
    }

    // UC02: veículos das rotas pedidas. "planeado" = posição calculada do horário, sem atrasos; "simulado" = do gateway de teste (horário + atrasos simulados); "observado" = posição recebida (veiculo_posicao)
    static List<Object> veiculos(Map<String, String> p) {
        Catalogo c = cat; Set<Long> rotas = new HashSet<>();
        for (String r : p.getOrDefault("rotas", "").split(",")) if (r.startsWith("r")) rotas.add(Long.parseLong(r.substring(1)));
        LocalDateTime t = agora(p); LocalDate d = t.toLocalDate(); int s = seg(t);
        List<Object> out = new ArrayList<>(); Set<String> comObservado = new HashSet<>(); Set<Long> rotasComReais = new HashSet<>(); Map<Long, Object[]> planeado = new LinkedHashMap<>();
        // observados: só de fornecimentos a atualizar e com posição de há menos de 10 min (FUN-09, UC02 A1)
        try (Connection db = ligar()) {
            for (String[] l : q(db, "SELECT a.codigo, vp.veiculo_id, vp.rota_id_externo, vp.viagem_id_externo, vp.proxima_paragem_id_externo, ST_Latitude(vp.posicao), ST_Longitude(vp.posicao), "
                    + "vp.tipo, vp.atraso_s, DATE_FORMAT(vp.atualizada_em, '%Y-%m-%dT%H:%i:%s') FROM veiculo_posicao vp JOIN fornecimento f ON f.id = vp.fornecimento_id "
                    + "JOIN autoridade a ON a.id = f.autoridade_id WHERE f.estado = 'a_atualizar' AND vp.atualizada_em >= NOW() - INTERVAL 10 MINUTE")) {
                Rota r = null; for (Rota x : c.rotas.values()) if (x.aut.equals(l[0]) && x.ext.equals(l[2])) { r = x; break; }
                if (r == null || !rotas.contains(r.id)) continue;
                String sentido = "\u2014"; Viagem vv = null; for (Viagem v : c.viagens.values()) if (v.rota == r.id && v.ext.equals(l[3])) { sentido = c.destino(v); comObservado.add(v.ext); vv = v; break; }
                double[] posV = { Double.parseDouble(l[5]), Double.parseDouble(l[6]) };
                if (vv != null && "simulado".equals(l[7]) && l[8] != null) { double[] g2 = posNoHorario(c, vv, horaPosicao(l[9], s) - Integer.parseInt(l[8])); if (g2 != null) posV = g2; }   // gateway simulado: sobre o tracado
                String prox = "\u2014"; if (l[4] != null) for (Paragem pg : c.paragens.values()) if (pg.db.stream().anyMatch(x -> l[4].equals(String.valueOf(x)))) { prox = pg.nome; break; }
                if (vv != null && "simulado".equals(l[7]) && l[8] != null) { String pn = proximaNoHorario(c, vv, horaPosicao(l[9], s) - Integer.parseInt(l[8])); if (pn != null) prox = pn; }
                rotasComReais.add(r.id);
                out.add(obj("id", "o" + l[0] + ":" + l[1], "route", "r" + r.id, "headsign", sentido, "type", l[7], "delay", l[8] == null ? null : Math.round(Integer.parseInt(l[8]) / 60.0),
                    "geo", posV, "nextStop", prox, "updated", l[9], "vehicle", l[1]));
            }
        } catch (SQLException e) { System.out.println("veiculos: " + e.getMessage()); }
        final int sq = s - s % 15;   // a posicao simulada muda ao ritmo do feed real (15 s)
        for (Viagem v : c.viagens.values()) {
            if (!VEICULOS_PLANEADOS || !rotas.contains(v.rota) || comObservado.contains(v.ext) || rotasComReais.contains(v.rota)) continue;      // linha com veiculos reais: nao se mostram os planeados dela
            int n = v.paragens.length;
            if (sq < v.partida[0] || sq > v.chegada[n - 1] || !c.ativo(v, d)) continue;
            int i = 0; while (i < n - 1 && v.chegada[i + 1] <= sq) i++;
            Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[i])), b = c.paragens.get(c.paragemDb.get(v.paragens[Math.min(i + 1, n - 1)]));
            double f = 0; int dur = v.chegada[Math.min(i + 1, n - 1)] - v.partida[i];
            if (sq > v.partida[i] && dur > 0) f = Math.min(1, (sq - v.partida[i]) / (double) dur);
            double[] pos = pontoNoTroco(c, v, a, b, f);   // sobre o tracado da viagem (pelas estradas), nao a direito
            Object[] ant = planeado.get(v.rota);                         // por linha so um planeado: a viagem que arrancou mais recentemente
            if (ant == null || v.partida[0] > (int) ant[0]) planeado.put(v.rota, new Object[] { v.partida[0], obj("id", "v" + v.id, "route", "r" + v.rota, "headsign", c.destino(v), "type", "planeado", "delay", null, "geo", pos,
                "nextStop", i + 1 < n ? b.nome : a.nome, "updated", null) });
        }
        for (Object[] x : planeado.values()) out.add(x[1]);
        return out;
    }

    // nomes para a lista de sugestões (paragens das regiões com dados e parques com nome)
    static List<Object> lugares() {
        Catalogo c = cat; Set<String> nomes = new TreeSet<>(java.text.Collator.getInstance(new Locale("pt", "PT")));
        for (Paragem p : c.paragens.values()) for (String r : p.regioes) nomes.add(p.nome + " \u00b7 " + regiao(r).nome);
        for (List<Ponto> l : c.pontosRegiao.values()) for (Ponto pt : l) if (pt.nome.toLowerCase().startsWith("parque")) nomes.add(pt.nome + " \u00b7 " + regiao(pt.regiao).nome);
        return new ArrayList<>(nomes);
    }

    // ================================================================== SERVIDOR DE GESTÃO (UC04, UC05)
    static String estadoTexto(String e) {
        return switch (e) { case "a_atualizar" -> "a atualizar"; case "sem_ligacao" -> "sem liga\u00e7\u00e3o"; default -> e; };
    }
    static List<Object> fornecimentos() throws SQLException {
        List<Object> out = new ArrayList<>();
        try (Connection db = ligar()) {
            for (String[] l : q(db, "SELECT f.id, a.codigo, f.tipo_fonte, f.simulado, f.endereco, f.estado, DATE_FORMAT(f.ultima_atualizacao_valida,'%d-%m-%Y %H:%i'), "
                    + "DATE_FORMAT(f.validade_horarios_ate,'%d-%m-%Y'), DATEDIFF(f.validade_horarios_ate, CURDATE()), f.ultimo_erro, DATE_FORMAT(f.ultimo_erro_em,'%d-%m-%Y %H:%i'), "
                    + "DATE_FORMAT(f.ultima_atualizacao_valida,'%Y-%m-%dT%H:%i:%s') FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id ORDER BY f.id")) {
                boolean mapa = l[2].equals("mapa"), sim = "1".equals(l[3]);
                Integer dias = l[8] == null ? null : Integer.parseInt(l[8]);
                String nota = dias == null ? null : dias < 0 ? "expirou" : dias <= 15 ? "acaba em \u2264 15 dias" : null;
                out.add(obj("id", "f" + l[0], "kind", mapa ? "MAP" : sim ? "Gateway simulado" : "Gateway", "name", mapa ? "MAP \u00b7 rotas, paragens, hor\u00e1rios e temas" : "Gateway",
                    "authority", l[1], "authorityName", nomeAutoridade(l[1]), "simulated", sim, "url", l[4], "state", estadoTexto(l[5]),
                    "last", l[6] == null ? "\u2014" : l[6], "lastIso", l[11], "validity", l[7] == null ? "\u2014" : l[7], "validityWarn", nota != null, "validityNote", nota,
                    "lastError", l[9] == null ? null : ultimoErro(l[10], l[9])));
            }
        }
        return out;
    }
    // UC05 passo 3 / USA-04: a ingestão grava "ficheiro, linha N: motivo [valor] (total)"; o painel mostra cada parte no seu campo
    static final java.util.regex.Pattern ERRO = java.util.regex.Pattern.compile("^([\\w.-]+\\.(?:txt|csv|json|geojson|zip))(?:, linha (\\d+))?: (.+?)(?: \\[(.*)\\])?(?: \\((\\d+)\\))?$");
    static Map<String, Object> ultimoErro(String quando, String texto) {
        java.util.regex.Matcher m = ERRO.matcher(texto.trim());
        if (!m.matches()) return obj("when", quando, "reason", texto);
        return obj("when", quando, "file", m.group(1), "line", m.group(2), "value", m.group(4), "reason", m.group(3),
            "count", m.group(5) == null ? null : Integer.parseInt(m.group(5)));
    }
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();

    // UC04 passos 2-3 (e UC05 passo 4): testa a fonte e devolve uma amostra do que lá está
    static Map<String, Object> testar(String tipo, String autoridade, String url) {
        try {
            if (tipo.equalsIgnoreCase("MAP")) {
                if (autoridade.isEmpty()) return obj("ok", false, "field", "authority", "reason", "Falta indicar a autoridade.");
                String u = MAP_API + "?rows=100&fq=organization:" + java.net.URLEncoder.encode(autoridade, StandardCharsets.UTF_8);
                HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(20)).GET().build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() != 200) return obj("ok", false, "reason", "O MAP respondeu com o c\u00f3digo " + r.statusCode() + ".");
                List<Object> res = lista(mapa(lerJson(r.body()).get("result")).get("results"));
                if (res.isEmpty()) return obj("ok", false, "field", "authority", "reason", "O MAP respondeu, mas n\u00e3o tem conjuntos de dados publicados por esta autoridade.");
                List<Object> titulos = new ArrayList<>(); for (Object o : res) titulos.add(str(mapa(o), "title"));
                return obj("ok", true, "reason", "O MAP respondeu ao teste.", "sample", obj("datasets", titulos));
            }
            if (!url.toLowerCase().startsWith("https://")) return obj("ok", false, "field", "url", "reason", "O endere\u00e7o tem de come\u00e7ar por https:// (as liga\u00e7\u00f5es usam HTTPS com TLS 1.2 ou superior).");
            HttpResponse<byte[]> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() >= 400) return obj("ok", false, "field", "url", "reason", "A fonte respondeu com o c\u00f3digo " + r.statusCode() + ".");
            String ct = r.headers().firstValue("content-type").orElse("sem tipo indicado");
            return obj("ok", true, "reason", "A fonte respondeu ao teste.", "sample", obj("datasets", List.of("Resposta HTTP " + r.statusCode() + " \u00b7 " + Math.max(1, r.body().length / 1024) + " KB \u00b7 " + ct)));
        } catch (IllegalArgumentException e) {
            return obj("ok", false, "field", "url", "reason", "O endere\u00e7o n\u00e3o \u00e9 v\u00e1lido.");
        } catch (Exception e) {
            return obj("ok", false, "field", "url", "reason", "A fonte n\u00e3o respondeu ao pedido de liga\u00e7\u00e3o (" + e.getClass().getSimpleName() + ").");
        }
    }
    static Map<String, Object> ativar(Map<String, Object> b) throws SQLException {
        String kind = str(b, "kind"), aut = str(b, "authorityId"), url = str(b, "url"); boolean sim = Boolean.TRUE.equals(b.get("simulated"));
        try (Connection db = ligar()) {
            List<String[]> a = q(db, "SELECT id FROM autoridade WHERE codigo = ?", aut);
            if (a.isEmpty()) return obj("erro", "Autoridade desconhecida: " + aut);
            long aid = Long.parseLong(a.get(0)[0]); boolean mapa = kind.equalsIgnoreCase("MAP");
            if (mapa) {
                List<String[]> f = q(db, "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'mapa' ORDER BY id LIMIT 1", aid);
                if (!f.isEmpty()) { x(db, "UPDATE fornecimento SET estado = 'a_atualizar' WHERE id = ?", Long.parseLong(f.get(0)[0])); return obj("id", "f" + f.get(0)[0], "kind", "MAP", "existia", true); }
                x(db, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, estado) VALUES (?, 'mapa', 0, 'a_atualizar')", aid);
            } else x(db, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, endereco, formato, estado) VALUES (?, 'gateway', ?, ?, 'GTFS-Realtime', 'a_atualizar')", aid, sim ? 1 : 0, url);
            String id = q(db, "SELECT LAST_INSERT_ID()").get(0)[0];
            return obj("id", "f" + id, "kind", mapa ? "MAP" : sim ? "Gateway simulado" : "Gateway",
                "aviso", mapa ? null : "A credencial n\u00e3o foi guardada: falta definir a chave de cifra no servidor.");
        }
    }
    static Map<String, Object> mudarEstado(String id, String estado) throws SQLException {
        try (Connection db = ligar()) { x(db, "UPDATE fornecimento SET estado = ? WHERE id = ?", estado, Long.parseLong(id.substring(1))); }
        return obj("id", id, "state", estadoTexto(estado));
    }
    static Map<String, Object> novoTeste(String id) throws SQLException {
        try (Connection db = ligar()) {
            List<String[]> l = q(db, "SELECT a.codigo, f.tipo_fonte, f.endereco FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id WHERE f.id = ?", Long.parseLong(id.substring(1)));
            if (l.isEmpty()) return obj("ok", false, "reason", "Fornecimento desconhecido.");
            return testar(l.get(0)[1].equals("mapa") ? "MAP" : "Gateway", l.get(0)[0], l.get(0)[2] == null ? "" : l.get(0)[2]);
        }
    }

    // ================================================================== SUPORTE (UC06)
    static Map<String, Object> abrirPedido(Map<String, Object> b) throws SQLException {
        String texto = str(b, "texto");
        if (texto.isEmpty()) return obj("erro", "Falta descrever o pedido.", "field", "texto");
        String modelo = str(b, "modelo").toLowerCase().startsWith("reportar") ? "reportar_problema" : "pedir_ajuda_topico";
        String email = str(b, "email"); if (email.length() > 254) email = email.substring(0, 254);
        try (Connection db = ligar()) {
            x(db, "INSERT INTO pedido_suporte(numero, modelo, campos, contacto_email) VALUES (UUID_SHORT(), ?, ?, ?)", modelo,
                json(obj("texto", texto, "nome", str(b, "nome"), "topico", str(b, "topic"))), email.isEmpty() ? null : email);
            long id = Long.parseLong(q(db, "SELECT LAST_INSERT_ID()").get(0)[0]);
            String numero = String.format("GT-%d-%05d", LocalDate.now(FUSO).getYear(), id);
            x(db, "UPDATE pedido_suporte SET numero = ? WHERE id = ?", numero, id);
            return obj("numero", numero);
        }
    }
    static List<Object> ajuda(String idioma) throws SQLException {
        List<Object> out = new ArrayList<>();
        try (Connection db = ligar()) {
            for (String[] l : q(db, "SELECT tipo, tema, titulo, texto FROM ajuda_conteudo WHERE idioma = ? ORDER BY tipo, tema, ordem", idioma.equals("en") ? "en" : "pt"))
                out.add(obj("tipo", l[0], "tema", l[1], "titulo", l[2], "texto", l[3]));
        }
        return out;
    }

    // ================================================================== NOTIFICAÇÕES PUSH (Web Push: RFC 8291 aes128gcm + VAPID RFC 8292, só com o JDK)
    // Protótipo sem login: cada aparelho é um assinante anónimo; as preferências (tipos de aviso) vão com a assinatura.
    // As chaves VAPID derivam de VAPID_SEED (no Render é gerada uma vez): ficam iguais entre deploys. Sem seed, o push fica desligado.
    static final String PUSH_TOKEN = env("PUSH_TOKEN", "");
    static final String VAPID_SUBJECT = env("VAPID_SUBJECT", "https://github.com/geotransit-g3/geotransit");
    static final List<String> TIPOS_AVISO = List.of("estado", "erros", "validade");
    static final java.util.concurrent.ExecutorService FILA_PUSH = Executors.newFixedThreadPool(4);

    static final class Recusado extends RuntimeException { final int codigo; Recusado(int c, String m) { super(m); codigo = c; } }

    static final class Push {
        static final java.security.spec.ECParameterSpec P256;
        static final java.math.BigInteger P, A, N;
        static final java.security.spec.ECPoint G, INF = java.security.spec.ECPoint.POINT_INFINITY;
        static {
            try {
                java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("EC");
                kpg.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
                P256 = ((java.security.interfaces.ECPublicKey) kpg.generateKeyPair().getPublic()).getParams();
            } catch (Exception e) { throw new IllegalStateException(e); }
            P = ((java.security.spec.ECFieldFp) P256.getCurve().getField()).getP(); A = P256.getCurve().getA(); N = P256.getOrder(); G = P256.getGenerator();
        }
        static java.security.interfaces.ECPrivateKey privada; static String publicaB64;
        static boolean ligado() { return privada != null; }

        static void iniciar(String seed) {
            if (seed == null || seed.isBlank()) { privada = null; publicaB64 = null; return; }
            try {
                java.math.BigInteger d = new java.math.BigInteger(1, sha256(("geotransit-vapid|" + seed).getBytes(StandardCharsets.UTF_8))).mod(N.subtract(java.math.BigInteger.ONE)).add(java.math.BigInteger.ONE);
                java.security.KeyFactory kf = java.security.KeyFactory.getInstance("EC");
                privada = (java.security.interfaces.ECPrivateKey) kf.generatePrivate(new java.security.spec.ECPrivateKeySpec(d, P256));
                publicaB64 = b64(ponto(mul(G, d)));
            } catch (Exception e) { System.out.println("push desligado: " + e.getMessage()); privada = null; }
        }

        // aritmética da curva P-256 em coordenadas afins (só para derivar a chave pública da seed)
        static java.security.spec.ECPoint soma(java.security.spec.ECPoint p, java.security.spec.ECPoint q) {
            if (p.equals(INF)) return q; if (q.equals(INF)) return p;
            java.math.BigInteger l;
            if (p.getAffineX().equals(q.getAffineX())) {
                if (p.getAffineY().add(q.getAffineY()).mod(P).signum() == 0) return INF;
                l = p.getAffineX().pow(2).multiply(java.math.BigInteger.valueOf(3)).add(A).multiply(p.getAffineY().shiftLeft(1).modInverse(P)).mod(P);
            } else l = q.getAffineY().subtract(p.getAffineY()).multiply(q.getAffineX().subtract(p.getAffineX()).modInverse(P)).mod(P);
            java.math.BigInteger x = l.pow(2).subtract(p.getAffineX()).subtract(q.getAffineX()).mod(P);
            return new java.security.spec.ECPoint(x, l.multiply(p.getAffineX().subtract(x)).subtract(p.getAffineY()).mod(P));
        }
        static java.security.spec.ECPoint mul(java.security.spec.ECPoint p, java.math.BigInteger k) {
            java.security.spec.ECPoint r = INF;
            for (int i = k.bitLength() - 1; i >= 0; i--) { r = soma(r, r); if (k.testBit(i)) r = soma(r, p); }
            return r;
        }
        static byte[] fixo32(java.math.BigInteger v) { byte[] b = v.toByteArray(), o = new byte[32]; System.arraycopy(b, Math.max(0, b.length - 32), o, Math.max(0, 32 - b.length), Math.min(32, b.length)); return o; }
        static byte[] ponto(java.security.spec.ECPoint q) { byte[] o = new byte[65]; o[0] = 4; System.arraycopy(fixo32(q.getAffineX()), 0, o, 1, 32); System.arraycopy(fixo32(q.getAffineY()), 0, o, 33, 32); return o; }
        static java.security.interfaces.ECPublicKey chavePublica(byte[] b) throws Exception {
            if (b.length != 65 || b[0] != 4) throw new IllegalArgumentException("chave p256dh inválida");
            java.security.spec.ECPoint q = new java.security.spec.ECPoint(new java.math.BigInteger(1, Arrays.copyOfRange(b, 1, 33)), new java.math.BigInteger(1, Arrays.copyOfRange(b, 33, 65)));
            return (java.security.interfaces.ECPublicKey) java.security.KeyFactory.getInstance("EC").generatePublic(new java.security.spec.ECPublicKeySpec(q, P256));
        }

        static byte[] sha256(byte[] b) { try { return java.security.MessageDigest.getInstance("SHA-256").digest(b); } catch (Exception e) { throw new IllegalStateException(e); } }
        static byte[] hmac(byte[] chave, byte[]... partes) throws Exception {
            javax.crypto.Mac m = javax.crypto.Mac.getInstance("HmacSHA256"); m.init(new javax.crypto.spec.SecretKeySpec(chave, "HmacSHA256"));
            for (byte[] p : partes) m.update(p); return m.doFinal();
        }
        static byte[] txt(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }
        static String b64(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
        static byte[] de64(String s) { return Base64.getUrlDecoder().decode(s.replace('+', '-').replace('/', '_').replace("=", "")); }

        // chaves de conteúdo (RFC 8291 sec. 3.4 e RFC 8188): iguais na cifra e na decifra
        static byte[][] chaves(byte[] ecdh, byte[] auth, byte[] uaPub, byte[] asPub, byte[] salt) throws Exception {
            byte[] ikm = hmac(hmac(auth, ecdh), txt("WebPush: info\0"), uaPub, asPub, new byte[] { 1 });
            byte[] prk = hmac(salt, ikm);
            return new byte[][] { Arrays.copyOf(hmac(prk, txt("Content-Encoding: aes128gcm\0"), new byte[] { 1 }), 16), Arrays.copyOf(hmac(prk, txt("Content-Encoding: nonce\0"), new byte[] { 1 }), 12) };
        }
        static byte[] cifrar(byte[] texto, byte[] uaPub, byte[] auth) throws Exception {
            java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("EC"); kpg.initialize(P256);
            java.security.KeyPair as = kpg.generateKeyPair();
            byte[] asPub = ponto(((java.security.interfaces.ECPublicKey) as.getPublic()).getW());
            javax.crypto.KeyAgreement ka = javax.crypto.KeyAgreement.getInstance("ECDH"); ka.init(as.getPrivate()); ka.doPhase(chavePublica(uaPub), true);
            byte[] salt = new byte[16]; new java.security.SecureRandom().nextBytes(salt);
            byte[][] k = chaves(ka.generateSecret(), auth, uaPub, asPub, salt);
            javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(k[0], "AES"), new javax.crypto.spec.GCMParameterSpec(128, k[1]));
            byte[] claro = Arrays.copyOf(texto, texto.length + 1); claro[texto.length] = 2;   // delimitador do último registo
            byte[] ct = c.doFinal(claro);
            java.nio.ByteBuffer out = java.nio.ByteBuffer.allocate(16 + 4 + 1 + 65 + ct.length);
            out.put(salt).putInt(4096).put((byte) 65).put(asPub).put(ct);
            return out.array();
        }
        // só para o teste: decifra como o browser faria, com a chave privada do aparelho
        static byte[] decifrar(byte[] corpo, java.security.PrivateKey uaPriv, byte[] uaPub, byte[] auth) throws Exception {
            byte[] salt = Arrays.copyOf(corpo, 16); int idlen = corpo[20] & 0xff; byte[] asPub = Arrays.copyOfRange(corpo, 21, 21 + idlen);
            javax.crypto.KeyAgreement ka = javax.crypto.KeyAgreement.getInstance("ECDH"); ka.init(uaPriv); ka.doPhase(chavePublica(asPub), true);
            byte[][] k = chaves(ka.generateSecret(), auth, uaPub, asPub, salt);
            javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
            c.init(javax.crypto.Cipher.DECRYPT_MODE, new javax.crypto.spec.SecretKeySpec(k[0], "AES"), new javax.crypto.spec.GCMParameterSpec(128, k[1]));
            byte[] claro = c.doFinal(corpo, 21 + idlen, corpo.length - 21 - idlen);
            int fim = claro.length - 1; while (fim >= 0 && claro[fim] == 0) fim--;
            return Arrays.copyOf(claro, fim);   // tira o delimitador 2
        }

        static String jwt(String aud, long agoraS) throws Exception {
            String cab = b64(txt("{\"typ\":\"JWT\",\"alg\":\"ES256\"}"));
            String corpo = b64(json(obj("aud", aud, "exp", agoraS + 12 * 3600, "sub", VAPID_SUBJECT)).getBytes(StandardCharsets.UTF_8));
            java.security.Signature s = java.security.Signature.getInstance("SHA256withECDSAinP1363Format"); s.initSign(privada);
            s.update(txt(cab + "." + corpo));
            return cab + "." + corpo + "." + b64(s.sign());
        }

        // envia a um aparelho; devolve o código HTTP do serviço de push (201 = entregue, 404/410 = assinatura morta)
        static final ThreadLocal<String> ULTIMO_MOTIVO = ThreadLocal.withInitial(() -> "");   // «reason» que a Apple escreve na resposta
        static int enviar(String endpoint, String p256dh, String auth, String payload, int ttl, String urgencia, String topico) throws Exception {
            URI u = URI.create(endpoint);
            String aud = u.getScheme() + "://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
            HttpRequest.Builder rb = HttpRequest.newBuilder(u).timeout(Duration.ofSeconds(10))
                .header("TTL", String.valueOf(ttl)).header("Urgency", urgencia).header("Content-Encoding", "aes128gcm").header("Content-Type", "application/octet-stream")
                .header("Authorization", "vapid t=" + jwt(aud, System.currentTimeMillis() / 1000) + ", k=" + publicaB64)
                .POST(HttpRequest.BodyPublishers.ofByteArray(cifrar(payload.getBytes(StandardCharsets.UTF_8), de64(p256dh), de64(auth))));
            if (topico != null && !topico.isEmpty()) rb.header("Topic", topico);
            HttpResponse<String> r = HTTP.send(rb.build(), HttpResponse.BodyHandlers.ofString());
            String m = r.body() == null ? "" : r.body().replaceAll("(?s).*\"reason\"\\s*:\\s*\"([^\"]{1,60})\".*", "$1");
            ULTIMO_MOTIVO.set(m.length() <= 60 ? m : "");
            return r.statusCode();
        }
    }

    // ---- regras puras (testadas em testarPush)
    static String urlSegura(String u) { return u != null && u.startsWith("/") && !u.startsWith("//") && !u.contains("\\") ? u : "/"; }
    static String topico(String s) { String t = (s == null ? "" : s).replaceAll("[^A-Za-z0-9_-]", "-"); return t.length() > 32 ? t.substring(0, 32) : t; }
    static Map<String, Object> prefsValidas(Object o) {
        Map<String, Object> in = mapa(o), out = new LinkedHashMap<>();
        for (String t : TIPOS_AVISO) out.put(t, !Boolean.FALSE.equals(in.get(t)));   // ligados por defeito
        return out;
    }
    static boolean querAviso(String prefsJson, String tipo) { return !Boolean.FALSE.equals(prefsValidas(lerJson(prefsJson == null ? "{}" : prefsJson)).get(tipo)); }
    static Map<String, Object> aviso(String titulo, String corpo, String url, String tag) { return obj("title", titulo, "body", corpo, "url", urlSegura(url), "tag", tag); }
    static String hashEndpoint(String e) { StringBuilder sb = new StringBuilder(); for (byte b : Push.sha256(e.getBytes(StandardCharsets.UTF_8))) sb.append(String.format("%02x", b)); return sb.toString(); }
    static final java.util.regex.Pattern B64URL = java.util.regex.Pattern.compile("^[A-Za-z0-9_-]+={0,2}$");
    static Map<String, Object> subscricaoValida(Map<String, Object> b) {
        Map<String, Object> s = mapa(b.get("subscription")), k = mapa(s.get("keys"));
        String e = str(s, "endpoint"), p = str(k, "p256dh"), a = str(k, "auth");
        if (!e.startsWith("https://") || e.length() > 2048) throw new Recusado(400, "Endereço de push inválido.");
        if (!B64URL.matcher(p).matches() || !B64URL.matcher(a).matches() || p.length() > 200 || a.length() > 64) throw new Recusado(400, "Chaves de push inválidas.");
        return obj("endpoint", e, "p256dh", p, "auth", a);
    }

    static void garantirTabelasPush() {
        try (Connection db = ligar()) {
            x(db, "CREATE TABLE IF NOT EXISTS push_subscricao (id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT, endpoint_hash CHAR(64) NOT NULL, endpoint TEXT NOT NULL, "
                + "p256dh VARCHAR(200) NOT NULL, auth VARCHAR(64) NOT NULL, user_agent VARCHAR(300) NULL, prefs JSON NULL, criada_em DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                + "atualizada_em DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), ultimo_sucesso_em DATETIME(3) NULL, "
                + "PRIMARY KEY (id), UNIQUE KEY uk_push_endpoint (endpoint_hash)) ENGINE=InnoDB");
            x(db, "CREATE TABLE IF NOT EXISTS push_enviado (chave VARCHAR(120) NOT NULL, enviado_em DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), PRIMARY KEY (chave)) ENGINE=InnoDB");
        } catch (SQLException e) { System.out.println("aviso (tabelas de push): " + e.getMessage()); }
    }

    // limite simples por IP para as rotas de push abertas a todos
    static final Map<String, long[]> PEDIDOS_IP = new java.util.concurrent.ConcurrentHashMap<>();
    static String ipDe(HttpExchange ex) { String f = ex.getRequestHeaders().getFirst("X-Forwarded-For"); return f != null ? f.split(",")[0].trim() : ex.getRemoteAddress().getAddress().getHostAddress(); }
    static void verificarPedidoPush(HttpExchange ex) {
        String origem = ex.getRequestHeaders().getFirst("Origin"), host = ex.getRequestHeaders().getFirst("Host");
        if (origem != null && host != null) {
            String de; try { de = URI.create(origem).getAuthority(); } catch (Exception e) { de = null; }
            if (de == null || !de.equalsIgnoreCase(host)) throw new Recusado(403, "Origem não permitida.");
        }
        long agora = System.currentTimeMillis() / 60000;
        long[] c = PEDIDOS_IP.compute(ipDe(ex), (k, v) -> v == null || v[0] != agora ? new long[] { agora, 1 } : new long[] { agora, v[1] + 1 });
        if (c[1] > 30) throw new Recusado(429, "Demasiados pedidos. Tente daqui a um minuto.");
    }

    static Map<String, Object> pushInfo() { return obj("publicKey", Push.ligado() ? Push.publicaB64 : null, "ligado", Push.ligado(), "tipos", TIPOS_AVISO); }

    static Map<String, Object> guardarSubscricao(Map<String, Object> b, HttpExchange ex) throws SQLException {
        Map<String, Object> s = subscricaoValida(b);
        String ua = Objects.toString(ex.getRequestHeaders().getFirst("User-Agent"), ""); if (ua.length() > 300) ua = ua.substring(0, 300);
        String prefs = json(prefsValidas(b.get("prefs")));
        try (Connection db = ligar()) {
            x(db, "INSERT INTO push_subscricao(endpoint_hash, endpoint, p256dh, auth, user_agent, prefs) VALUES (?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE p256dh = VALUES(p256dh), auth = VALUES(auth), user_agent = VALUES(user_agent), prefs = VALUES(prefs)",
                hashEndpoint((String) s.get("endpoint")), s.get("endpoint"), s.get("p256dh"), s.get("auth"), ua, prefs);
        }
        return obj("ok", true, "prefs", lerJson(prefs));
    }
    static Map<String, Object> apagarSubscricao(Map<String, Object> b) throws SQLException {
        String e = str(b, "endpoint"); if (e.isEmpty()) throw new Recusado(400, "Falta o endereço de push.");
        try (Connection db = ligar()) { return obj("ok", x(db, "DELETE FROM push_subscricao WHERE endpoint_hash = ?", hashEndpoint(e)) > 0); }
    }

    // um envio a uma assinatura; trata o resultado (sucesso, morta, erro) e nunca lança
    static boolean enviarA(String[] s, Map<String, Object> payload, int ttl, String urgencia, String topico) {
        int c = enviarCodigo(s, payload, ttl, urgencia, topico); return c >= 200 && c < 300;
    }
    // devolve o código do serviço de push (-1 se nem chegou a responder); 404/410 apaga a inscrição morta
    static int enviarCodigo(String[] s, Map<String, Object> payload, int ttl, String urgencia, String topico) {
        try {
            int c = Push.enviar(s[1], s[2], s[3], json(payload), ttl, urgencia, topico);
            try (Connection db = ligar()) {
                if (c == 404 || c == 410) x(db, "DELETE FROM push_subscricao WHERE id = ?", Long.parseLong(s[0]));
                if (c >= 200 && c < 300) { x(db, "UPDATE push_subscricao SET ultimo_sucesso_em = NOW(3) WHERE id = ?", Long.parseLong(s[0])); return c; }
            }
            System.out.println("push: o serviço respondeu " + c + " " + Push.ULTIMO_MOTIVO.get() + " (" + URI.create(s[1]).getHost() + ")");
            return c;
        } catch (Exception e) { System.out.println("push: " + e.getMessage()); return -1; }
    }
    // envia a todos os aparelhos que querem este tipo de aviso, menos o que fez a ação; em segundo plano, nunca lança
    static void enviarPush(Map<String, Object> payload, String tipo, String excluirEndpoint, int ttl, String urgencia, String topico) {
        if (!Push.ligado()) return;
        String excluir = excluirEndpoint == null || excluirEndpoint.isEmpty() ? "" : hashEndpoint(excluirEndpoint);
        FILA_PUSH.submit(() -> {
            try (Connection db = ligar()) {
                for (String[] s : q(db, "SELECT id, endpoint, p256dh, auth, prefs, endpoint_hash FROM push_subscricao")) {
                    if (s[5].equals(excluir) || !querAviso(s[4], tipo)) continue;
                    FILA_PUSH.submit(() -> enviarA(s, payload, ttl, urgencia, topico));
                }
            } catch (Exception e) { System.out.println("push: " + e.getMessage()); }
        });
    }
    static Map<String, Object> pushTeste(Map<String, Object> b) throws SQLException {
        if (!Push.ligado()) throw new Recusado(503, "Os avisos estão desligados neste servidor.");
        String e = str(b, "endpoint");
        try (Connection db = ligar()) {
            List<String[]> l = q(db, "SELECT id, endpoint, p256dh, auth FROM push_subscricao WHERE endpoint_hash = ?", hashEndpoint(e));
            if (l.isEmpty()) throw new Recusado(404, "Este aparelho não está inscrito. Ative os avisos outra vez.");
            int c = enviarCodigo(l.get(0), aviso("GeoTransit", "Os avisos estão a funcionar neste aparelho.", "/?p=fornecimentos", "teste"), 600, "high", "teste");
            // 400/403: a inscrição foi feita com outra chave (VapidPkHashMismatch) ou o aparelho já não a aceita: a app faz uma nova
            return obj("ok", c >= 200 && c < 300, "codigo", c, "motivo", Push.ULTIMO_MOTIVO.get(), "morta", c == 400 || c == 403 || c == 404 || c == 410);
        }
    }

    // textos dos avisos do UC05
    static Map<String, Object> avisoEstado(String codigoAut, String estado, String url) {
        String aut = nomeAutoridade(codigoAut);
        return switch (estado) {
            case "sem_ligacao" -> aviso("Fornecimento sem ligação", aut + ": os dados deixaram de chegar. Toque para ver o último erro.", url, "estado-" + codigoAut);
            case "desatualizado" -> aviso("Fornecimento desatualizado", aut + ": há mais de 60 s sem dados válidos.", url, "estado-" + codigoAut);
            case "desligado" -> aviso("Fornecimento desligado", aut + ": a rede passa a mostrar horários planeados.", url, "estado-" + codigoAut);
            default -> aviso("Fornecimento a atualizar", aut + ": os dados voltaram a chegar.", url, "estado-" + codigoAut);
        };
    }
    static String cortar(String s, int n) { return s.length() <= n ? s : s.substring(0, n - 1) + "…"; }

    // depois de ligar/desligar online (UC04/UC05): avisa os outros aparelhos
    static void avisarMudanca(String idFornecimento, String estado, String aparelho) {
        try (Connection db = ligar()) {
            List<String[]> l = q(db, "SELECT a.codigo FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id WHERE f.id = ?", Long.parseLong(idFornecimento.substring(1)));
            if (l.isEmpty()) return;
            enviarPush(avisoEstado(l.get(0)[0], estado, "/?p=fornecimentos&f=" + idFornecimento), "estado", aparelho, 3600, "high", topico("estado-" + l.get(0)[0]));
        } catch (Exception e) { System.out.println("push: " + e.getMessage()); }
    }

    // a ingestão (no PC) avisa que um fornecimento mudou de estado ou teve um erro novo
    static Map<String, Object> pushEvento(Map<String, Object> b, HttpExchange ex) {
        String token = Objects.toString(ex.getRequestHeaders().getFirst("Authorization"), "");
        if (PUSH_TOKEN.isEmpty() || !java.security.MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), ("Bearer " + PUSH_TOKEN).getBytes(StandardCharsets.UTF_8)))
            throw new Recusado(403, "Token em falta ou errado.");
        String tipo = str(b, "tipo"), aut = str(b, "autoridade"), url = "/?p=fornecimentos&a=" + java.net.URLEncoder.encode(aut, StandardCharsets.UTF_8);
        if (tipo.equals("estado")) enviarPush(avisoEstado(aut, str(b, "estado"), url), "estado", null, 6 * 3600, "high", topico("estado-" + aut));
        else if (tipo.equals("erros")) enviarPush(aviso("Erro novo na importação", nomeAutoridade(aut) + ": " + cortar(str(b, "motivo"), 120), url, "erro-" + aut), "erros", null, 12 * 3600, "normal", topico("erro-" + aut));
        else throw new Recusado(400, "Tipo de aviso desconhecido: " + tipo);
        return obj("ok", true);
    }

    // de manhã (cron): horários a acabar. Um só aviso por dia, nos dias 15, 7, 3, 1 e 0 antes do fim (e se já expiraram).
    static final Set<Integer> DIAS_AVISO = Set.of(15, 7, 3, 1, 0);
    static Map<String, Object> verificarValidade() throws SQLException {
        Map<Integer, List<String>> porDias = new TreeMap<>(); Map<Integer, String> fimDe = new HashMap<>();
        try (Connection db = ligar()) {
            for (String[] l : q(db, "SELECT a.codigo, DATEDIFF(f.validade_horarios_ate, CURDATE()), DATE_FORMAT(f.validade_horarios_ate, '%d-%m-%Y') FROM fornecimento f "
                    + "JOIN autoridade a ON a.id = f.autoridade_id WHERE f.estado <> 'desligado' AND f.validade_horarios_ate IS NOT NULL AND DATEDIFF(f.validade_horarios_ate, CURDATE()) <= 15")) {
                int d = Integer.parseInt(l[1]);
                if (d >= 0 && !DIAS_AVISO.contains(d)) continue;
                int k = Math.max(d, -1);
                porDias.computeIfAbsent(k, z -> new ArrayList<>()).add(nomeAutoridade(l[0])); fimDe.putIfAbsent(k, l[2]);
            }
            if (porDias.isEmpty()) return obj("enviado", false, "motivo", "nada a avisar hoje");
            if (x(db, "INSERT IGNORE INTO push_enviado(chave) VALUES (?)", "validade|" + LocalDate.now(FUSO)) == 0) return obj("enviado", false, "motivo", "já avisado hoje");
        }
        int d = porDias.keySet().iterator().next(); List<String> auts = porDias.get(d);
        String quem = auts.size() == 1 ? auts.get(0) : auts.size() + " redes";
        String corpo = d < 0 ? "Os horários de " + quem + " já expiraram. Só o MAP os pode atualizar."
                     : d == 0 ? "Os horários de " + quem + " acabam hoje."
                     : "Os horários de " + quem + " acabam a " + fimDe.get(d) + " (daqui a " + d + (d == 1 ? " dia)." : " dias).");
        enviarPush(aviso("Horários a acabar", corpo, "/?p=fornecimentos", "validade"), "validade", null, 24 * 3600, "normal", "validade");
        return obj("enviado", true, "texto", corpo);
    }

    // Teste das regras de push sem browser:  ... ServidorGeoTransit.java testar-push
    static void testarPush() throws Exception {
        List<String> falhas = new ArrayList<>();
        java.util.function.BiConsumer<String, Boolean> ver = (n, ok) -> { System.out.println((ok ? "  ok    " : "  FALHA ") + n); if (!ok) falhas.add(n); };
        ver.accept("url segura: caminho do site", urlSegura("/?p=fornecimentos&f=f3").equals("/?p=fornecimentos&f=f3"));
        ver.accept("url segura: outro site vai para o inicio", urlSegura("https://mau.pt/x").equals("/") && urlSegura("//mau.pt").equals("/") && urlSegura(null).equals("/"));
        ver.accept("topic: so [A-Za-z0-9_-] e max. 32", topico("estado cm-braga!!").equals("estado-cm-braga--") && topico("x".repeat(40)).length() == 32);
        ver.accept("prefs: ligadas por defeito", prefsValidas(null).equals(obj("estado", true, "erros", true, "validade", true)));
        ver.accept("prefs: respeita o desligado", !querAviso("{\"erros\":false}", "erros") && querAviso("{\"erros\":false}", "estado") && querAviso(null, "validade"));
        boolean recusou = false; try { subscricaoValida(obj("subscription", obj("endpoint", "http://x", "keys", obj("p256dh", "a", "auth", "b")))); } catch (Recusado r) { recusou = r.codigo == 400; }
        ver.accept("subscricao: recusa endpoint sem https", recusou);
        recusou = false; try { subscricaoValida(obj("subscription", obj("endpoint", "https://x", "keys", obj("p256dh", "a b", "auth", "c")))); } catch (Recusado r) { recusou = r.codigo == 400; }
        ver.accept("subscricao: recusa chaves que nao sao base64url", recusou);
        ver.accept("aviso: url de fora fica no inicio", aviso("t", "c", "https://mau.pt", "x").get("url").equals("/"));
        // cifra: o que o servidor envia decifra-se com a chave do aparelho (como no browser)
        java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("EC"); kpg.initialize(Push.P256);
        java.security.KeyPair ua = kpg.generateKeyPair(); byte[] uaPub = Push.ponto(((java.security.interfaces.ECPublicKey) ua.getPublic()).getW());
        byte[] auth = new byte[16]; new java.security.SecureRandom().nextBytes(auth);
        String texto = json(aviso("Fornecimento sem ligação", "CIM do Ave: os dados deixaram de chegar.", "/", "t"));
        byte[] cifrado = Push.cifrar(texto.getBytes(StandardCharsets.UTF_8), uaPub, auth);
        ver.accept("cifra aes128gcm: decifra igual", new String(Push.decifrar(cifrado, ua.getPrivate(), uaPub, auth), StandardCharsets.UTF_8).equals(texto));
        ver.accept("cifra aes128gcm: cabecalho rs=4096 e idlen=65", java.nio.ByteBuffer.wrap(cifrado, 16, 4).getInt() == 4096 && cifrado[20] == 65);
        // VAPID: chave derivada da seed é estável e a assinatura verifica com a chave pública anunciada
        Push.iniciar("seed-de-teste"); String k1 = Push.publicaB64; Push.iniciar("seed-de-teste");
        ver.accept("VAPID: a mesma seed da a mesma chave", k1 != null && k1.equals(Push.publicaB64) && Push.de64(k1).length == 65);
        String t = Push.jwt("https://fcm.googleapis.com", 1_800_000_000L); String[] p = t.split("\\.");
        java.security.Signature s = java.security.Signature.getInstance("SHA256withECDSAinP1363Format"); s.initVerify(Push.chavePublica(Push.de64(k1)));
        s.update(Push.txt(p[0] + "." + p[1]));
        ver.accept("VAPID: JWT ES256 verifica com a chave publica", s.verify(Push.de64(p[2])));
        Push.iniciar("");
        ver.accept("VAPID: sem seed o push fica desligado", !Push.ligado() && pushInfo().get("publicKey") == null);
        System.out.println(falhas.isEmpty() ? "TUDO CERTO." : falhas.size() + " FALHA(S).");
        System.exit(falhas.isEmpty() ? 0 : 1);
    }

    // ================================================================== HTTP
    static Map<String, String> parametros(URI u) {
        Map<String, String> m = new HashMap<>(); String q = u.getRawQuery(); if (q == null) return m;
        for (String par : q.split("&")) { int i = par.indexOf('='); if (i > 0) m.put(URLDecoder.decode(par.substring(0, i), StandardCharsets.UTF_8), URLDecoder.decode(par.substring(i + 1), StandardCharsets.UTF_8)); }
        return m;
    }
    static void responder(HttpExchange ex, int codigo, String tipo, byte[] corpo) throws IOException {
        ex.getResponseHeaders().set("Content-Type", tipo);
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        String ae = ex.getRequestHeaders().getFirst("Accept-Encoding");
        if (ae != null && ae.contains("gzip") && corpo.length > 1024) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(bo)) { gz.write(corpo); }
            corpo = bo.toByteArray(); ex.getResponseHeaders().set("Content-Encoding", "gzip");
        }
        try {
            ex.sendResponseHeaders(codigo, corpo.length == 0 ? -1 : corpo.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(corpo); }
        } catch (IOException e) { /* o browser desistiu do pedido a meio (ex.: mudou de página): nao ha a quem responder */ }
    }
    static void responderJson(HttpExchange ex, int codigo, Object o) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        responder(ex, codigo, "application/json; charset=utf-8", json(o).getBytes(StandardCharsets.UTF_8));
    }
    static boolean daMaquina(HttpExchange ex) { return ex.getRemoteAddress().getAddress().isLoopbackAddress(); }

    static void api(HttpExchange ex) throws IOException {
        String caminho = ex.getRequestURI().getPath(), metodo = ex.getRequestMethod();
        Map<String, String> p = parametros(ex.getRequestURI());
        try {
            if (metodo.equals("OPTIONS")) { ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, DELETE"); ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, X-Aparelho, Authorization"); responder(ex, 204, "text/plain", new byte[0]); return; }
            if (cat == null) { responderJson(ex, 503, obj("erro", "O servidor ainda est\u00e1 a carregar os dados da base. Tente daqui a uns segundos.")); return; }
            Map<String, Object> b = metodo.equals("POST") || metodo.equals("DELETE") ? lerJson(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)) : Map.of();
            if (caminho.startsWith("/api/gestao/") && metodo.equals("POST") && !GESTAO_ABERTA && !daMaquina(ex)) {
                responderJson(ex, 403, obj("erro", "A gest\u00e3o de fontes s\u00f3 est\u00e1 aberta a partir do computador do servidor (falta a autentica\u00e7\u00e3o do gestor).")); return;
            }
            if (caminho.equals("/api/push/subscricoes") || caminho.equals("/api/push/teste")) verificarPedidoPush(ex);
            String aparelho = Objects.toString(ex.getRequestHeaders().getFirst("X-Aparelho"), "");
            Object r = switch (caminho) {
                case "/api/estado" -> obj("ok", true, "carregadoEm", cat.carregadoEm, "rotas", cat.rotas.size(), "paragens", cat.paragens.size(), "viagens", cat.viagens.size());
                case "/api/consulta/inicio" -> inicio();
                case "/api/consulta/regiao" -> regiao(p);
                case "/api/consulta/paragem" -> paragem(p);
                case "/api/consulta/destino" -> destino(p);
                case "/api/consulta/perto" -> perto(p);
                case "/api/consulta/lugar" -> lugarPedido(p);
                case "/api/consulta/morada" -> morada(p);
                case "/api/consulta/veiculos" -> veiculos(p);
                case "/api/consulta/lugares" -> lugares();
                case "/api/gestao/fornecimentos" -> fornecimentos();
                case "/api/gestao/testar" -> testar(str(b, "kind"), str(b, "authority"), str(b, "url"));
                case "/api/gestao/ativar" -> { var m = ativar(b); if (m.get("id") != null) avisarMudanca((String) m.get("id"), "a_atualizar", aparelho); yield m; }
                case "/api/gestao/desligar" -> { var m = mudarEstado(str(b, "id"), "desligado"); avisarMudanca(str(b, "id"), "desligado", aparelho); yield m; }
                case "/api/gestao/ligar" -> { var m = mudarEstado(str(b, "id"), "a_atualizar"); avisarMudanca(str(b, "id"), "a_atualizar", aparelho); yield m; }
                case "/api/gestao/novoTeste" -> novoTeste(str(b, "id"));
                case "/api/suporte/pedido" -> abrirPedido(b);
                case "/api/suporte/ajuda" -> ajuda(p.getOrDefault("idioma", "pt"));
                case "/api/push" -> pushInfo();
                case "/api/push/subscricoes" -> metodo.equals("DELETE") ? apagarSubscricao(b) : metodo.equals("POST") ? guardarSubscricao(b, ex) : null;
                case "/api/push/teste" -> metodo.equals("POST") ? pushTeste(b) : null;
                case "/api/push/evento" -> metodo.equals("POST") ? pushEvento(b, ex) : null;
                case "/api/push/verificar" -> verificarValidade();
                default -> null;
            };
            if (r == null) responderJson(ex, 404, obj("erro", "Pedido desconhecido: " + caminho));
            else responderJson(ex, 200, r);
        } catch (Recusado e) {
            responderJson(ex, e.codigo, obj("erro", e.getMessage()));
        } catch (Exception e) {
            e.printStackTrace();
            responderJson(ex, 500, obj("erro", "Erro no servidor: " + e.getMessage()));
        }
    }

    static final Map<String, String> TIPOS = Map.ofEntries(Map.entry("html", "text/html; charset=utf-8"), Map.entry("js", "text/javascript; charset=utf-8"), Map.entry("css", "text/css; charset=utf-8"),
        Map.entry("png", "image/png"), Map.entry("svg", "image/svg+xml"), Map.entry("woff2", "font/woff2"), Map.entry("json", "application/json"), Map.entry("md", "text/plain; charset=utf-8"),
        Map.entry("map", "application/json"), Map.entry("webmanifest", "application/manifest+json"), Map.entry("ico", "image/x-icon"));

    // a interface: ficheiros da pasta frontend/. No index.html troca os dados fictícios pelos dados reais.
    static void ficheiros(HttpExchange ex) throws IOException {
        String caminho = URLDecoder.decode(ex.getRequestURI().getPath(), StandardCharsets.UTF_8);
        if (caminho.endsWith("/")) caminho += "index.html";
        Path f = pastaApp.resolve(caminho.substring(1)).normalize();
        if (!f.startsWith(pastaApp) || !Files.isRegularFile(f)) { responder(ex, 404, "text/plain; charset=utf-8", "N\u00e3o encontrado".getBytes(StandardCharsets.UTF_8)); return; }
        String nome = f.getFileName().toString(), ext = nome.substring(nome.lastIndexOf('.') + 1);
        if (nome.equals("index.html") && cat == null) f = pastaApp.resolve("a-carregar.html");   // sem dados reais ainda: nunca mostrar os fictícios
        byte[] corpo = Files.readAllBytes(f);
        if (nome.equals("index.html") && cat == null) ex.getResponseHeaders().set("Cache-Control", "no-store");
        if (nome.equals("index.html") && cat != null) {
            String html = new String(corpo, StandardCharsets.UTF_8);
            String reais = "<script>window.GT_INICIO = " + json(inicio()) + ";</script>\n<script src=\"ligacao-ao-servidor/servidores-reais.js?v=" + ex.hashCode() % 1000 + "\"></script>";
            html = html.replaceAll("<script src=\"demonstracao/dados-ficticios\\.js[^\"]*\"></script>\\s*", "")
                       .replaceAll("<script src=\"demonstracao/servidores-simulados\\.js[^\"]*\"></script>", java.util.regex.Matcher.quoteReplacement(reais));
            corpo = html.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Cache-Control", "no-store");
        }
        if (nome.equals("sw.js")) ex.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
        if (!ex.getResponseHeaders().containsKey("Cache-Control")) ex.getResponseHeaders().set("Cache-Control", "no-cache");   // o browser confirma se o ficheiro mudou
        responder(ex, 200, TIPOS.getOrDefault(ext, "application/octet-stream"), corpo);
    }

    // ================================================================== arranque
    public static void main(String[] args) throws Exception {
        Path raiz = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 3 && !Files.isDirectory(raiz.resolve("frontend")) && raiz.getParent() != null; i++) raiz = raiz.getParent();   // corre-se na raiz do repositorio, ou em backend/ ou backend/servidor/
        pastaApp = raiz.resolve("frontend").toAbsolutePath().normalize(); pastaServidor = raiz.resolve("backend").resolve("servidor");
        if (!Files.isDirectory(pastaApp)) { System.out.println("N\u00e3o encontrei a pasta frontend/. Corra o servidor na pasta do reposit\u00f3rio."); System.exit(1); }

        if (args.length > 0 && args[0].equals("testar")) { testarTudo(); return; }
        if (args.length > 0 && args[0].equals("testar-push")) { testarPush(); return; }
        // no build da imagem (Dockerfile): calcula o catálogo uma vez e grava-o, para o arranque no Render não ter de o fazer
        if (args.length > 1 && args[0].equals("gerar-catalogo")) {
            Catalogo c = carregar();
            try (ObjectOutputStream o = new ObjectOutputStream(new BufferedOutputStream(Files.newOutputStream(Paths.get(args[1]))))) { o.writeObject(c); }
            System.out.println("Catálogo gravado em " + args[1] + " (" + Files.size(Paths.get(args[1])) / 1024 + " KB).");
            return;
        }
        Push.iniciar(env("VAPID_SEED", ""));
        garantirTabelasPush();
        System.out.println(Push.ligado() ? "Avisos push: ligados." : "Avisos push: desligados (falta VAPID_SEED).");

        HttpServer srv = HttpServer.create(new InetSocketAddress(PORTA), 0);
        srv.createContext("/api/", ex -> { try { api(ex); } finally { ex.close(); } });
        srv.createContext("/", ex -> { try { ficheiros(ex); } finally { ex.close(); } });
        srv.setExecutor(Executors.newFixedThreadPool(8));
        srv.start();
        System.out.println("GeoTransit a correr em http://localhost:" + PORTA + "  (Ctrl+C para parar)");
        System.out.println("Base de dados: " + DB_URL + " (utilizador " + DB_USER + ")");
        // no Render o catálogo já vem calculado no ficheiro CATALOGO (gerado no build); localmente lê-se da base
        String ficheiroCatalogo = env("CATALOGO", "");
        if (!ficheiroCatalogo.isEmpty() && Files.isRegularFile(Paths.get(ficheiroCatalogo))) {
            long t0 = System.currentTimeMillis();
            try (ObjectInputStream i = new ObjectInputStream(new BufferedInputStream(Files.newInputStream(Paths.get(ficheiroCatalogo)), 1 << 16))) {
                Catalogo c = (Catalogo) i.readObject();
                c.carregadoEm = LocalDateTime.now(FUSO).format(DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm"));
                cat = c;
                System.out.printf("Catálogo lido de %s em %.1f s: %d rotas, %d paragens, %d viagens.%n", ficheiroCatalogo,
                    (System.currentTimeMillis() - t0) / 1000.0, c.rotas.size(), c.paragens.size(), c.viagens.size());
            } catch (Exception e) { System.out.println("aviso: não consegui ler " + ficheiroCatalogo + " (" + e + "); a carregar da base."); }
        }
        // se a base tiver versões mais novas do que o ficheiro, o verificador de 5 em 5 minutos (em baixo) volta a carregar
        if (cat == null) try { cat = carregar(); }
        catch (SQLException e) { System.out.println("ERRO a ler a base de dados: " + e.getMessage() + "\nO MySQL est\u00e1 ligado? A password \u00e9 a mesma da ingest\u00e3o (DB_PASS)?"); System.exit(1); }
        // de 5 em 5 minutos: se a ingestão ativou versões novas, volta a carregar
        Executors.newSingleThreadScheduledExecutor().scheduleWithFixedDelay(() -> {
            try (Connection db = ligar()) { if (!assinatura(db).equals(cat.assinatura)) { System.out.println("H\u00e1 vers\u00f5es novas na base: a recarregar\u2026"); cat = carregar(); } }
            catch (Exception e) { System.out.println("aviso (recarregar): " + e.getMessage()); }
        }, 5, 5, java.util.concurrent.TimeUnit.MINUTES);
    }

    // Teste sem browser: chama cada função com dados reais e escreve o resultado (resumido) num ficheiro.
    static void testarTudo() throws Exception {
        StringBuilder sb = new StringBuilder("Teste do servidor GeoTransit - " + LocalDateTime.now(FUSO) + "\n");
        long t0 = System.currentTimeMillis(); cat = carregar();
        sb.append(String.format("cat\u00e1logo: %d rotas (%d com tra\u00e7ado), %d paragens, %d viagens, em %.1f s%n", cat.rotas.size(), cat.comTracado, cat.paragens.size(), cat.viagens.size(), (System.currentTimeMillis() - t0) / 1000.0));
        java.util.function.BiConsumer<String, Object> log = (t, o) -> { String s = json(o); sb.append("\n== ").append(t).append(" (").append(s.length()).append(" bytes)\n").append(s.length() > 1500 ? s.substring(0, 1500) + " \u2026" : s).append('\n'); };
        log.accept("inicio", inicio());
        for (Regiao g : REGIOES) {
            Map<String, Object> r = regiao(Map.of("id", g.id));
            sb.append(String.format("%nregi\u00e3o %s: %d rotas, %d paragens, %d carregadores, %d estacionamento, sem servi\u00e7o hoje: %s, validade %s%n", g.id,
                lista(r.get("routes")).size(), lista(r.get("stops")).size(), lista(r.get("chargers")).size(), lista(r.get("parking")).size(), r.get("semServicoHoje"), r.get("validade")));
            List<Object> rs = lista(r.get("routes"));
            for (Object o : rs.subList(0, Math.min(5, rs.size()))) { Map<String, Object> m = mapa(o); sb.append("   ").append(m.get("short")).append(" \u00b7 ").append(m.get("name")).append(" \u00b7 pr\u00f3xima ").append(m.get("next")).append(" \u00b7 ").append(((List<?>) m.get("geo")).size()).append(" pontos\n"); }
        }
        Map<String, Object> rg = regiao(Map.of("id", "guimaraes"));
        String pid = (String) mapa(lista(rg.get("stops")).get(0)).get("id");
        log.accept("paragem " + pid + " (\u00fateis)", paragem(Map.of("id", pid, "dia", "uteis")));
        log.accept("paragem " + pid + " (domingos)", paragem(Map.of("id", pid, "dia", "domingos")));
        log.accept("destino 'Hospital' em Braga", destino(Map.of("q", "Hospital", "regiao", "braga")));
        log.accept("destino 'Parque de Cam\u00f5es'", destino(Map.of("q", "Parque de Cam\u00f5es")));
        log.accept("destino inexistente", destino(Map.of("q", "zzzz")));
        log.accept("perto: centro de Guimar\u00e3es -> 'Hospital'", perto(Map.of("lat", "41.4425", "lng", "-8.2918", "q", "Hospital", "regiao", "guimaraes")));
        List<String> ids = new ArrayList<>(); for (Object o : lista(rg.get("routes"))) ids.add((String) mapa(o).get("id"));
        List<Object> vs = veiculos(Map.of("rotas", String.join(",", ids), "hora", "10:00"));
        sb.append("\nve\u00edculos em Guimar\u00e3es \u00e0s 10:00: ").append(vs.size()).append('\n'); if (!vs.isEmpty()) sb.append(json(vs.get(0))).append('\n');
        log.accept("lugares (primeiros)", lugares().subList(0, 10));
        log.accept("fornecimentos", fornecimentos());
        sb.append("\nteste MAP (cm-braga): ").append(json(testar("MAP", "cm-braga", ""))).append('\n');
        Files.writeString(pastaServidor.resolve("teste-servidor.txt"), sb.toString(), StandardCharsets.UTF_8);
        System.out.println(sb);
    }
}
