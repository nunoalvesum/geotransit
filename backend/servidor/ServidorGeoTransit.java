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

// ---- RASTREABILIDADE (M2) -----------------------------------------------------------------------------------------
// Pacote(s) (M2):  transversal (nos: servidor de consulta e servidor de gestao, no mesmo processo)
// Papel (pattern): Encaminhamento: cada rota /api/... chama o controlo do objeto 4SRS respetivo
// Objeto(s) 4SRS:  nenhum proprio (ver os quadros das secoes acima)
// UC folha (M2):   1.1 a 6.2 (encaminhamento dos pedidos)
// Requisitos:      DES-03
// Decisoes:        DC10
// Nota:            no M2 sao dois servidores; aqui e um processo so (GESTAO_ABERTA limita as mudancas de fornecimentos a este PC)
// ----------------------------------------------------------------------------------------------------------------------
public class ServidorGeoTransit extends ServidorBase {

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
            if (caminho.equals("/api/push/subscricoes") || caminho.equals("/api/push/teste") || caminho.startsWith("/api/push/segui") || caminho.equals("/api/push/demo")) ServidorPush.verificarPedidoPush(ex);
            String aparelho = Objects.toString(ex.getRequestHeaders().getFirst("X-Aparelho"), "");
            Object r = switch (caminho) {
                case "/api/estado" -> obj("ok", true, "carregadoEm", cat.carregadoEm, "rotas", cat.rotas.size(), "paragens", cat.paragens.size(), "viagens", cat.viagens.size(),
                                          "simulador", ServidorSimulador.LIGADO ? ServidorSimulador.ultimo : "desligado", "tempoReal", ServidorTempoReal.ultimo, "autocarrosSeguidos", ServidorAvisoAutocarro.SEGUIMENTOS.size());
                case "/api/consulta/inicio" -> ServidorConsulta.inicio();
                case "/api/consulta/regiao" -> ServidorConsulta.regiao(p);
                case "/api/consulta/paragem" -> ServidorConsulta.paragem(p);
                case "/api/consulta/destino" -> ServidorConsulta.destino(p);
                case "/api/consulta/perto" -> ServidorParagem.perto(p);
                case "/api/consulta/lugar" -> ServidorParagem.lugarPedido(p);
                case "/api/consulta/caminho" -> ServidorParagem.caminho(p);
                case "/api/consulta/morada" -> ServidorParagem.morada(p);
                case "/api/consulta/veiculos" -> ServidorVeiculos.veiculos(p);
                case "/api/consulta/lugares" -> ServidorConsulta.lugares();
                case "/api/gestao/fornecimentos" -> ServidorGestao.fornecimentos();
                case "/api/gestao/testar" -> ServidorGestao.testar(str(b, "kind"), str(b, "authority"), str(b, "url"));
                case "/api/gestao/ativar" -> { var m = ServidorGestao.ativar(b); if (m.get("id") != null) ServidorPush.avisarMudanca((String) m.get("id"), "a_atualizar", aparelho); yield m; }
                case "/api/gestao/desligar" -> { var m = ServidorGestao.mudarEstado(str(b, "id"), "desligado"); ServidorPush.avisarMudanca(str(b, "id"), "desligado", aparelho); yield m; }
                case "/api/gestao/ligar" -> { var m = ServidorGestao.mudarEstado(str(b, "id"), "a_atualizar"); ServidorPush.avisarMudanca(str(b, "id"), "a_atualizar", aparelho); yield m; }
                case "/api/gestao/novoTeste" -> ServidorGestao.novoTeste(str(b, "id"));
                case "/api/suporte/pedido" -> ServidorSuporte.abrirPedido(b);
                case "/api/suporte/ajuda" -> ServidorSuporte.ajuda(p.getOrDefault("idioma", "pt"));
                case "/api/push" -> ServidorPush.pushInfo();
                case "/api/push/subscricoes" -> metodo.equals("DELETE") ? ServidorPush.apagarSubscricao(b) : metodo.equals("POST") ? ServidorPush.guardarSubscricao(b, ex) : null;
                case "/api/push/teste" -> metodo.equals("POST") ? ServidorPush.pushTeste(b) : null;
                case "/api/push/evento" -> metodo.equals("POST") ? ServidorPush.pushEvento(b, ex) : null;
                case "/api/push/verificar" -> ServidorPush.verificarValidade();
                case "/api/push/seguir" -> metodo.equals("DELETE") ? ServidorAvisoAutocarro.deixar(b) : metodo.equals("POST") ? ServidorAvisoAutocarro.seguir(b, ex) : null;
                case "/api/push/paragens-do-autocarro" -> ServidorAvisoAutocarro.paragensDoAutocarro(p);
                case "/api/push/demo" -> metodo.equals("POST") ? ServidorAvisoAutocarro.demo(b) : null;
                case "/api/push/seguindo" -> metodo.equals("POST") ? ServidorAvisoAutocarro.seguindo(b) : null;
                default -> null;
            };
            if (r == null) responderJson(ex, 404, obj("erro", "Pedido desconhecido: " + caminho));
            else responderJson(ex, 200, r);
        } catch (ServidorPush.Recusado e) {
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
            String reais = "<script>window.GT_INICIO = " + json(ServidorConsulta.inicio()) + ";</script>\n<script src=\"ligacao-ao-servidor/servidores-reais.js?v=" + ex.hashCode() % 1000 + "\"></script>";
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
    // ---- RASTREABILIDADE (M2) -----------------------------------------------------------------------------------------
    // Pacote(s) (M2):  transversal
    // Papel (pattern): Arranque: carrega as versoes ativas para memoria e recarrega de 5 em 5 minutos
    // Objeto(s) 4SRS:  nenhum proprio
    // Caso(s) de uso:  UC01, UC02, UC03 (dados que consultam)
    // Requisitos:      DES-03
    // Decisoes:        DC10, DC13
    // ----------------------------------------------------------------------------------------------------------------------
    public static void main(String[] args) throws Exception {
        Path raiz = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 3 && !Files.isDirectory(raiz.resolve("frontend")) && raiz.getParent() != null; i++) raiz = raiz.getParent();   // corre-se na raiz do repositorio, ou em backend/ ou backend/servidor/
        pastaApp = raiz.resolve("frontend").toAbsolutePath().normalize(); pastaServidor = raiz.resolve("backend").resolve("servidor");
        if (!Files.isDirectory(pastaApp)) { System.out.println("N\u00e3o encontrei a pasta frontend/. Corra o servidor na pasta do reposit\u00f3rio."); System.exit(1); }

        if (args.length > 0 && args[0].equals("testar")) { testarTudo(); return; }
        if (args.length > 0 && args[0].equals("testar-push")) { ServidorPush.testarPush(); return; }
        // no build da imagem (Dockerfile): calcula o catálogo uma vez e grava-o, para o arranque no Render não ter de o fazer
        if (args.length > 1 && args[0].equals("gerar-catalogo")) {
            Catalogo c = carregar();
            try (ObjectOutputStream o = new ObjectOutputStream(new BufferedOutputStream(Files.newOutputStream(Paths.get(args[1]))))) { o.writeObject(c); }
            System.out.println("Catálogo gravado em " + args[1] + " (" + Files.size(Paths.get(args[1])) / 1024 + " KB).");
            return;
        }
        ServidorPush.Push.iniciar(env("VAPID_SEED", ""));
        ServidorPush.garantirTabelasPush();
        System.out.println(ServidorPush.Push.ligado() ? "Avisos push: ligados." : "Avisos push: desligados (falta VAPID_SEED).");
        ServidorTempoReal.iniciar();          // autocarros reais da TUB (feeds GTFS-Realtime), online onde a ingestao nao corre; TEMPO_REAL=nao desliga
        ServidorSimulador.iniciar();          // so com SIMULADOR=sim (no servidor online, onde a ingestao nao corre)
        ServidorAvisoAutocarro.iniciar();     // «Avisar-me deste autocarro»
        manterAcordado();                     // no Render: não adormece e faz o aviso das 9h (antes era o cron-job.org)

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

    // ---- no Render (plano gratuito) o serviço adormece ao fim de 15 min sem pedidos de fora, e com ele o gateway simulado e os avisos.
    // De 10 em 10 min o servidor pede /api/estado a si próprio pelo endereço público (RENDER_EXTERNAL_URL, que o Render define sozinho),
    // o que conta como uma visita. Na mesma volta, entre as 9h e as 10h, verifica os horários a acabar (só avisa uma vez por dia).
    // Fora do Render (sem RENDER_EXTERNAL_URL nem MANTER_ACORDADO_URL) não faz nada.
    static void manterAcordado() {
        String url = env("MANTER_ACORDADO_URL", env("RENDER_EXTERNAL_URL", ""));
        if (url.isEmpty()) return;
        String estado = url.replaceAll("/+$", "") + "/api/estado";
        System.out.println("Manter acordado: " + estado + " de 10 em 10 min.");
        Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "manter-acordado"); t.setDaemon(true); return t; }).scheduleWithFixedDelay(() -> {
            try { ServidorGestao.HTTP.send(HttpRequest.newBuilder(URI.create(estado)).timeout(java.time.Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.discarding()); }
            catch (Exception e) { System.out.println("manter acordado: " + e.getMessage()); }
            try { if (cat != null && LocalTime.now(FUSO).getHour() == 9) System.out.println("validade: " + json(ServidorPush.verificarValidade())); }
            catch (Exception e) { System.out.println("validade: " + e.getMessage()); }
        }, 1, 10, java.util.concurrent.TimeUnit.MINUTES);
    }

    // Teste sem browser: chama cada função com dados reais e escreve o resultado (resumido) num ficheiro.
    static void testarTudo() throws Exception {
        StringBuilder sb = new StringBuilder("Teste do servidor GeoTransit - " + LocalDateTime.now(FUSO) + "\n");
        long t0 = System.currentTimeMillis(); cat = carregar();
        sb.append(String.format("cat\u00e1logo: %d rotas (%d com tra\u00e7ado), %d paragens, %d viagens, em %.1f s%n", cat.rotas.size(), cat.comTracado, cat.paragens.size(), cat.viagens.size(), (System.currentTimeMillis() - t0) / 1000.0));
        java.util.function.BiConsumer<String, Object> log = (t, o) -> { String s = json(o); sb.append("\n== ").append(t).append(" (").append(s.length()).append(" bytes)\n").append(s.length() > 1500 ? s.substring(0, 1500) + " \u2026" : s).append('\n'); };
        log.accept("inicio", ServidorConsulta.inicio());
        for (Regiao g : REGIOES) {
            Map<String, Object> r = ServidorConsulta.regiao(Map.of("id", g.id));
            sb.append(String.format("%nregi\u00e3o %s: %d rotas, %d paragens, %d carregadores, %d estacionamento, sem servi\u00e7o hoje: %s, validade %s%n", g.id,
                lista(r.get("routes")).size(), lista(r.get("stops")).size(), lista(r.get("chargers")).size(), lista(r.get("parking")).size(), r.get("semServicoHoje"), r.get("validade")));
            List<Object> rs = lista(r.get("routes"));
            for (Object o : rs.subList(0, Math.min(5, rs.size()))) { Map<String, Object> m = mapa(o); sb.append("   ").append(m.get("short")).append(" \u00b7 ").append(m.get("name")).append(" \u00b7 pr\u00f3xima ").append(m.get("next")).append(" \u00b7 ").append(((List<?>) m.get("geo")).size()).append(" pontos\n"); }
        }
        Map<String, Object> rg = ServidorConsulta.regiao(Map.of("id", "guimaraes"));
        String pid = (String) mapa(lista(rg.get("stops")).get(0)).get("id");
        log.accept("paragem " + pid + " (\u00fateis)", ServidorConsulta.paragem(Map.of("id", pid, "dia", "uteis")));
        log.accept("paragem " + pid + " (domingos)", ServidorConsulta.paragem(Map.of("id", pid, "dia", "domingos")));
        log.accept("destino 'Hospital' em Braga", ServidorConsulta.destino(Map.of("q", "Hospital", "regiao", "braga")));
        log.accept("destino 'Parque de Cam\u00f5es'", ServidorConsulta.destino(Map.of("q", "Parque de Cam\u00f5es")));
        log.accept("destino inexistente", ServidorConsulta.destino(Map.of("q", "zzzz")));
        log.accept("perto: centro de Guimar\u00e3es -> 'Hospital'", ServidorParagem.perto(Map.of("lat", "41.4425", "lng", "-8.2918", "q", "Hospital", "regiao", "guimaraes")));
        List<String> ids = new ArrayList<>(); for (Object o : lista(rg.get("routes"))) ids.add((String) mapa(o).get("id"));
        List<Object> vs = ServidorVeiculos.veiculos(Map.of("rotas", String.join(",", ids), "hora", "10:00"));
        sb.append("\nve\u00edculos em Guimar\u00e3es \u00e0s 10:00: ").append(vs.size()).append('\n'); if (!vs.isEmpty()) sb.append(json(vs.get(0))).append('\n');
        log.accept("lugares (primeiros)", ServidorConsulta.lugares().subList(0, 10));
        log.accept("fornecimentos", ServidorGestao.fornecimentos());
        sb.append("\nteste MAP (cm-braga): ").append(json(ServidorGestao.testar("MAP", "cm-braga", ""))).append('\n');
        Files.writeString(pastaServidor.resolve("teste-servidor.txt"), sb.toString(), StandardCharsets.UTF_8);
        System.out.println(sb);
    }

}
