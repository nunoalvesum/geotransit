// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (nos: no de ingestao / importador do MAP / canais de mensagens)
// Papel (pattern): Data source + Filter (receção do tempo real publicado no MAP, pull de 15 s)
// Objeto(s) 4SRS:  {0a.4.4.i} e {0a.4.4.c} (o feed vem do catalogo do MAP); a supervisao segue a ideia do {0a.4.5.c}, aplicada ao MAP
// UC folha (M2):   4.4 (o feed vem do catalogo do MAP), 4.5 (receber e supervisionar)
// Requisitos:      FIA-03, DES-01, DES-02
// Decisoes:        DC1, DC5, DC9
// Entrada (pipe):  feeds GTFS-Realtime do MAP (ex.: MobiBus), sistema externo
// Saida (pipe):    map.tempo-real, map.estado
// ----------------------------------------------------------------------------------------------------------------------
// MapTempoReal.java - Pacote "Ingestao de dados", objeto 4.4 do 4SRS ({0a.4.4.c} "importar dados do MAP", pela API {0a.4.4.i}): importa o tempo real do MAP.
// A supervisao (sem_ligacao / desatualizado) segue a ideia do {0a.4.5.c}, mas sobre o MAP e nao sobre gateways.
// Le os feeds GTFS-Realtime (posicoes dos veiculos e atrasos) e entrega-os ao Kafka tal como chegaram. A validacao (4.6 / FIA-02) e feita no ValidarTempoReal.
//
// Hoje o MAP so publica tempo real da TUB (Braga): vehicle_positions e trip_updates. O programa procura no catalogo do MAP
// todos os recursos com esses nomes, por isso outras redes passam a ser lidas sozinhas quando o MAP as publicar.
//
// Topicos:  map.tempo-real  (feed por validar, 1 mensagem por feed e por leitura; o ValidarTempoReal escreve o resultado em map.tempo-real.validado)
//           map.estado      (supervisao da ligacao: "sem_ligacao", so quando o estado muda)
//
// Correr:  java -cp "C:\kafka\libs\*" MapTempoReal.java            (le de 60 em 60 segundos; a TUB pede que nao seja mais depressa)
//          java -cp "C:\kafka\libs\*" MapTempoReal.java 90         (de 90 em 90 segundos)
//          java -cp "C:\kafka\libs\*" MapTempoReal.java uma-vez    (le uma vez e termina)
//
// O feed GTFS-Realtime e Protocol Buffers; para nao precisar de bibliotecas extra le-se aqui so os campos que interessam.
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class MapTempoReal {
    static final String API = System.getProperty("map.api", "https://minhoaccesspoint.eu/api/3/action/package_search?rows=100");
    static final long MAX_IDADE_FEED_S = 60;         // supervisao (FIA-03; ideia do {0a.4.5.c}, aplicada ao feed do MAP): 60 s sem dados novos = desatualizado
    static final long MAX_IDADE_POSICAO_S = 600;     // posicao com mais de 10 min nao e tempo real
    static final long MAX_ATRASO_S = 6 * 3600;       // atraso fora disto e erro de dados

    // ---- Catalogo do MAP: procura os recursos de tempo real ----
    static class Feed { String aut, tipo, nome, url, criado, fonte = "MAP"; Long fid; }      // fid: id do fornecimento (gateway ligado por configuracao)

    // Fontes de tempo real fora do catalogo do MAP: os gateways ligados por configuracao (UC04; tabela fornecimento, tipo_fonte 'gateway', simulado 0), lidos da BD
    // em cada passagem, por isso um gateway novo ou desligado vale logo, sem mexer no codigo. Para a mesma autoridade e o mesmo tipo, o gateway substitui o feed do MAP
    // (o do MAP para Braga esta parado ha semanas e e rejeitado na validacao, FIA-03); os dados passam exatamente pela mesma validacao antes de irem para a BD.
    // O endereco tem de ser https e GTFS-Realtime. O tipo (veiculos / atrasos) deduz-se do endereco ("trip" = atrasos, "vehicle"/"position" = veiculos);
    // se nao der para deduzir, le-se como os dois. Credencial: ainda nao e usada. Um fornecimento "desligado" nao e lido; os outros sim (para poderem recuperar).
    static List<Feed> ultimosBD = new ArrayList<>(); static String assinaturaBD = "";
    static List<Feed> feedsDaBD() {
        String url = System.getenv().getOrDefault("DB_URL", "jdbc:mysql://localhost:3306/geotransit");
        String user = System.getenv().getOrDefault("DB_USER", "root"), pass = System.getenv().getOrDefault("DB_PASS", "geotransit");
        List<Feed> out = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(url, user, pass); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT f.id, a.codigo, f.endereco FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id "
                 + "WHERE f.tipo_fonte = 'gateway' AND f.simulado = 0 AND f.estado <> 'desligado' AND f.endereco LIKE 'https://%' ORDER BY f.id")) {
            while (rs.next()) {
                String u = rs.getString(3), n = u.toLowerCase();
                String[] tipos = n.contains("trip") ? new String[] { "atrasos" } : n.contains("vehicle") || n.contains("position") ? new String[] { "veiculos" } : new String[] { "veiculos", "atrasos" };
                for (String tp : tipos) {
                    Feed f = new Feed(); f.aut = rs.getString(2); f.tipo = tp; f.nome = "gateway f" + rs.getLong(1); f.url = u; f.criado = "9999"; f.fonte = "externa"; f.fid = rs.getLong(1);
                    out.add(f);
                }
            }
        } catch (SQLException e) { log("nao consegui ler os gateways da BD (" + e.getMessage() + "): mantem os da leitura anterior"); return ultimosBD; }
        ultimosBD = out;
        return out;
    }
    static List<Feed> fundir(List<Feed> catalogo) {
        Map<String, Feed> m = new LinkedHashMap<>();
        for (Feed f : catalogo) m.put(f.aut + "|" + f.tipo, f);
        List<Feed> bd = feedsDaBD();
        for (Feed f : bd) m.put(f.aut + "|" + f.tipo, f);
        StringBuilder sb = new StringBuilder(); for (Feed f : bd) sb.append(f.aut).append('|').append(f.tipo).append('|').append(f.url).append(';');
        if (!sb.toString().equals(assinaturaBD)) { assinaturaBD = sb.toString(); for (Feed f : bd) log("Feed: " + f.aut + " " + f.tipo + " <- " + f.nome + " [gateway configurado]"); }
        return new ArrayList<>(m.values());
    }
    static List<Feed> descobrir(HttpClient http, ObjectMapper om) throws Exception {
        String json = http.send(HttpRequest.newBuilder(URI.create(API)).header("User-Agent", "GeoTransit").timeout(Duration.ofSeconds(60)).GET().build(),
            HttpResponse.BodyHandlers.ofString()).body();
        Map<String, Feed> melhor = new LinkedHashMap<>();
        for (JsonNode p : om.readTree(json).path("result").path("results")) {
            String aut = p.path("organization").path("name").asText("");
            for (JsonNode r : p.path("resources")) {
                String nome = r.path("name").asText(""), n = nome.toLowerCase();
                String tipo = n.contains("vehicle_positions") ? "veiculos" : n.contains("trip_updates") ? "atrasos" : null;
                String url = r.path("url").asText("");
                if (tipo == null || url.isBlank()) continue;
                String criado = r.path("created").asText("");
                Feed ant = melhor.get(aut + "|" + tipo);
                if (ant == null || criado.compareTo(ant.criado) > 0) {          // fica o recurso mais recente
                    Feed f = new Feed(); f.aut = aut; f.tipo = tipo; f.nome = nome; f.url = url; f.criado = criado;
                    melhor.put(aut + "|" + tipo, f);
                }
            }
        }
        return new ArrayList<>(melhor.values());
    }

    static void log(String m) { System.out.println("[" + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "] " + m); }
    static final Map<String, String> estadoAnterior = new HashMap<>();
    static final Map<String, Long> falhaDesde = new HashMap<>();
    static int cicloN = 0;

    // supervisao da ligacao (ideia do {0a.4.5.c}, aplicada ao feed do MAP): so avisa quando o estado muda (ok -> sem_ligacao -> ok ...). A idade dos dados ("desatualizado") e verificada na validacao (ValidarTempoReal).
    static void estado(ObjectMapper om, Feed f, String estado, String motivo) {
        String chave = f.aut + "|" + f.tipo;
        // Uma falha isolada (ex.: HTTP 429 de limite de pedidos) nao conta: so e sem_ligacao se falhar durante 60 s seguidos (FIA-03).
        if (estado.equals("ok")) falhaDesde.remove(chave);
        else {
            long desde = falhaDesde.computeIfAbsent(chave, k -> System.currentTimeMillis());
            if (System.currentTimeMillis() - desde < 60_000) return;
        }
        String ant = estadoAnterior.get(chave);
        if (estado.equals(ant)) return;
        estadoAnterior.put(chave, estado);
        if (estado.equals("ok")) { if (ant != null) ValidarTempoReal.estadoRT.remove(chave); return; }     // a ligacao voltou: o validador volta a dizer em que estado esta o feed
        try {
            ObjectNode o = om.createObjectNode();
            o.put("fonte", f.fonte).put("autoridade", f.aut).put("tipo", "tempo-real:" + f.tipo).put("estado", estado).put("motivo", motivo).put("quando", Instant.now().toString());
            if (f.fid != null) o.put("fornecimentoId", f.fid);        // o estado tambem vai para a linha do proprio gateway
            Canal.enviar("map.estado", f.aut, om.writeValueAsString(o));
        } catch (Exception e) { log("(nao consegui registar o estado em map.estado)"); }
    }

    // Receber: le cada feed e entrega-o, tal como chegou, ao Kafka (map.tempo-real). A validacao e o passo seguinte (ValidarTempoReal).
    static void ciclo(HttpClient http, ObjectMapper om, List<Feed> feeds) {
        cicloN++;
        for (Feed f : feeds) {
            // A MobiBus limita os pedidos (HTTP 429, uns 12 por minuto neste PC): veiculos de 15 em 15 s, atrasos de 30 em 30 s.
            if (f.tipo.equals("atrasos") && cicloN % 2 == 0) continue;
            // Sincroniza com a fonte: o feed so muda de 15 em 15 s (confirmado em teste). Sabendo a hora do ultimo feed (ValidarTempoReal), espera ate 3 s depois da proxima
            // publicacao e so entao pede, para o dado chegar logo e nao ate 15 s depois. Continua a ser 1 pedido por 15 s.
            Long ultimo = f.tipo.equals("veiculos") ? ValidarTempoReal.tsAnteriorRT.get(f.aut + "|" + f.tipo) : null;
            if (ultimo != null) {
                long espera = (ultimo + 18) * 1000 - System.currentTimeMillis();
                if (espera > 0 && espera <= 15000) { try { Thread.sleep(espera); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); } }
            }
            try {
                HttpResponse<byte[]> resp = http.send(HttpRequest.newBuilder(URI.create(f.url)).header("User-Agent", "GeoTransit").timeout(Duration.ofSeconds(60)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() != 200) throw new IllegalStateException("HTTP " + resp.statusCode());
                estado(om, f, "ok", "");
                ObjectNode m = om.createObjectNode();
                m.put("fonte", f.fonte).put("autoridade", f.aut).put("tipo", f.tipo).put("recurso", f.nome).put("recebidoEm", Instant.now().toString())
                 .put("base64", Base64.getEncoder().encodeToString(resp.body()));
                if (f.fid != null) m.put("fornecimentoId", f.fid);
                Canal.enviar("map.tempo-real", f.aut + "|" + f.tipo, om.writeValueAsString(m));
            } catch (Exception e) {
                estado(om, f, "sem_ligacao", e.getClass().getSimpleName() + ": " + e.getMessage());
                log("ERRO " + f.aut + " " + f.tipo + " -> " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
    }

    // Uma passagem pelos feeds de tempo real (usada pela rota "tempo-real" do Camel em Ingestao.java, de 15 em 15 s, que e o ritmo a que a TUB atualiza o feed
    // e o ritmo de envio dos gateways, DES-02). Procura os feeds no catalogo do MAP na primeira vez e depois de hora a hora.
    static HttpClient httpRT; static ObjectMapper omRT; static List<Feed> catalogoRT; static int passagensRT = 0; static boolean canalRT = false;
    static synchronized int executar(String[] a) throws Exception {
        if (httpRT == null) { httpRT = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build(); omRT = new ObjectMapper(); }
        if (catalogoRT == null || passagensRT++ % 240 == 0) {                              // catalogo do MAP: de hora a hora (240 passagens de 15 s)
            List<Feed> novos;
            try { novos = descobrir(httpRT, omRT); }
            catch (Exception e) { log("nao consegui ler o catalogo do MAP (" + e.getClass().getSimpleName() + "): " + e.getMessage()); novos = catalogoRT == null ? new ArrayList<>() : catalogoRT; }
            if (catalogoRT == null || novos.size() != catalogoRT.size()) for (Feed f : novos) log("Feed: " + f.aut + " " + f.tipo + " <- " + f.nome + " [" + f.fonte + "]");
            catalogoRT = novos;
        }
        List<Feed> feeds = fundir(catalogoRT);                                            // + gateways configurados (lidos da BD em cada passagem)
        if (feeds.isEmpty()) return 0;
        if (!canalRT) { Canal.abrir(); canalRT = true; }                                  // fica aberto enquanto a rota corre
        ciclo(httpRT, omRT, feeds);
        return 0;
    }

    public static void main(String[] a) throws Exception {
        boolean umaVez = a.length > 0 && a[0].equals("uma-vez");
        int segundos = a.length > 0 && !umaVez ? Math.max(30, Integer.parseInt(a[0])) : 60;
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build();
        ObjectMapper om = new ObjectMapper();
        List<Feed> feeds = fundir(descobrir(http, om));
        if (feeds.isEmpty()) { log("O MAP nao tem feeds de tempo real."); return; }
        for (Feed f : feeds) log("Feed: " + f.aut + " " + f.tipo + " <- " + f.nome);
        Canal.abrir();                       // o Kafka e escrito pelo Camel (Canal)
        try {
            while (true) {
                ciclo(http, om, feeds);
                if (umaVez) break;
                Thread.sleep(segundos * 1000L);
            }
        } finally { Canal.fechar(); }
    }
}
