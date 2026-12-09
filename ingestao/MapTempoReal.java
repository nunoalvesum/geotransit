// MapTempoReal.java - Pacote "Ingestao de dados", objeto 4.4 do 4SRS ({0a.4.4.c} "importar dados do MAP", pela API {0a.4.4.i}): importa o tempo real do MAP.
// A supervisao (sem_ligacao / desatualizado) segue a ideia do {0a.4.5.c}, mas sobre o MAP e nao sobre gateways.
// Le do MAP os feeds GTFS-Realtime (posicoes dos veiculos e atrasos), valida (4.6 / FIA-02) e envia para o Kafka.
//
// Hoje o MAP so publica tempo real da TUB (Braga): vehicle_positions e trip_updates. O programa procura no catalogo do MAP
// todos os recursos com esses nomes, por isso outras redes passam a ser lidas sozinhas quando o MAP as publicar.
//
// Marca o tipo de dado ("observado") em cada leitura, como pede a DC2 / FUN-09.
// Topicos:  map.tempo-real  (dados validados, 1 mensagem por feed e por leitura)
//           map.estado      (supervisao: "sem_ligacao" ou "desatualizado", so quando o estado muda)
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
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class MapTempoReal {
    static final String API = System.getProperty("map.api", "https://minhoaccesspoint.eu/api/3/action/package_search?rows=100");
    static final long MAX_IDADE_FEED_S = 180;        // {0a.4.5.c} supervisao: feed com mais de 3 min conta como desatualizado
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

    static boolean emPortugal(double lat, double lon) { return lat >= 36 && lat <= 43 && lon >= -10 && lon <= -6; }

    static class Resultado {
        long tsFeed; int lidos; ArrayNode itens; Map<String, Integer> rej = new LinkedHashMap<>();
        void rej(String m) { rej.merge(m, 1, Integer::sum); }
        int rejeitados() { return rej.values().stream().mapToInt(Integer::intValue).sum(); }
    }

    // {0a.4.4.c} + {0a.4.6.c}: posicoes dos veiculos. Cada veiculo precisa de posicao dentro de Portugal e de ser recente.
    static void veiculo(Pb v, String idEntidade, ObjectMapper om, Resultado r, long agora) {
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
    static void atraso(Pb u, String idEntidade, ObjectMapper om, Resultado r) {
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

    static Resultado ler(byte[] dados, String tipo, ObjectMapper om, long agora) {
        Resultado r = new Resultado();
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

    // ---- Catalogo do MAP: procura os recursos de tempo real ----
    static class Feed { String aut, tipo, nome, url, criado; }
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

    static final Map<String, String> estadoAnterior = new HashMap<>();
    static final Map<String, Long> tsAnterior = new HashMap<>();
    static void log(String m) { System.out.println("[" + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "] " + m); }

    // {0a.4.5.c} supervisao: so avisa quando o estado de um feed muda (ok -> sem_ligacao -> ok ...)
    static void estado(KafkaProducer<String, String> prod, ObjectMapper om, Feed f, String estado, String motivo) {
        String chave = f.aut + "|" + f.tipo;
        if (estado.equals(estadoAnterior.get(chave))) return;
        estadoAnterior.put(chave, estado);
        if (estado.equals("ok")) return;
        try {
            ObjectNode o = om.createObjectNode();
            o.put("fonte", "MAP").put("autoridade", f.aut).put("tipo", "tempo-real:" + f.tipo).put("estado", estado).put("motivo", motivo).put("quando", Instant.now().toString());
            prod.send(new ProducerRecord<>("map.estado", f.aut, om.writeValueAsString(o))).get();
        } catch (Exception e) { log("(nao consegui registar o estado em map.estado)"); }
    }

    static void ciclo(HttpClient http, ObjectMapper om, KafkaProducer<String, String> prod, List<Feed> feeds) {
        for (Feed f : feeds) {
            try {
                HttpResponse<byte[]> resp = http.send(HttpRequest.newBuilder(URI.create(f.url)).header("User-Agent", "GeoTransit").timeout(Duration.ofSeconds(60)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() != 200) throw new IllegalStateException("HTTP " + resp.statusCode());
                long agora = Instant.now().getEpochSecond();
                Resultado r = ler(resp.body(), f.tipo, om, agora);
                long idade = r.tsFeed > 0 ? agora - r.tsFeed : -1;
                String chave = f.aut + "|" + f.tipo;
                String rej = r.rejeitados() == 0 ? "" : " (" + r.rej + ")";
                String linha = f.aut + " " + f.tipo + ": " + r.lidos + " lidos, " + r.itens.size() + " validos, " + r.rejeitados() + " rejeitados" + rej
                    + (idade >= 0 ? " | feed de ha " + idade + " s" : " | feed sem hora");
                if (idade > MAX_IDADE_FEED_S) { estado(prod, om, f, "desatualizado", "o feed tem " + idade + " s (maximo " + MAX_IDADE_FEED_S + " s)"); log(linha + "  AVISO: desatualizado"); }
                else estado(prod, om, f, "ok", "");
                if (r.tsFeed > 0 && Long.valueOf(r.tsFeed).equals(tsAnterior.get(chave))) { log(f.aut + " " + f.tipo + ": sem novidades"); continue; }
                tsAnterior.put(chave, r.tsFeed);
                ObjectNode m = om.createObjectNode();
                m.put("autoridade", f.aut).put("tipo", f.tipo).put("dado", "observado").put("recurso", f.nome).put("recebidoEm", Instant.now().toString()).put("horaFeed", r.tsFeed)
                 .put("lidos", r.lidos).put("validos", r.itens.size()).put("rejeitados", r.rejeitados());
                ObjectNode mr = m.putObject("motivosRejeicao");
                r.rej.forEach(mr::put);
                m.set(f.tipo.equals("veiculos") ? "veiculos" : "atrasos", r.itens);
                prod.send(new ProducerRecord<>("map.tempo-real", f.aut + "|" + f.tipo, om.writeValueAsString(m))).get();
                if (idade <= MAX_IDADE_FEED_S) log(linha);
            } catch (Exception e) {
                estado(prod, om, f, "sem_ligacao", e.getClass().getSimpleName() + ": " + e.getMessage());
                log("ERRO " + f.aut + " " + f.tipo + " -> " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
    }

    public static void main(String[] a) throws Exception {
        boolean umaVez = a.length > 0 && a[0].equals("uma-vez");
        int segundos = a.length > 0 && !umaVez ? Math.max(30, Integer.parseInt(a[0])) : 60;
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build();
        ObjectMapper om = new ObjectMapper();
        Properties p = new Properties();
        p.put("bootstrap.servers", "localhost:9092");
        p.put("key.serializer", StringSerializer.class.getName());
        p.put("value.serializer", StringSerializer.class.getName());
        List<Feed> feeds = descobrir(http, om);
        if (feeds.isEmpty()) { log("O MAP nao tem feeds de tempo real."); return; }
        for (Feed f : feeds) log("Feed: " + f.aut + " " + f.tipo + " <- " + f.nome);
        try (KafkaProducer<String, String> prod = new KafkaProducer<>(p)) {
            while (true) {
                ciclo(http, om, prod, feeds);
                if (umaVez) break;
                Thread.sleep(segundos * 1000L);
            }
        }
    }
}
