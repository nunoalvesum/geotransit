import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;

// ValidarTempoReal - filter do pipeline de ingestao (Pipes and Filters, DC2): validar e normalizar as posicoes e os atrasos em tempo real.
// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (nos: no de ingestao / importador do MAP / canais de mensagens)
// Papel (pattern): Filter (validar, converter para o formato comum e marcar o tipo de dado): tempo real
// Objeto(s) 4SRS:  {0a.4.6.c} validacao e normalizacao (parte do tempo real); destinos {0a.2.1.d} (posicoes) e {0a.4.1.d} (estado)
// UC folha (M2):   4.6 (recebe do 4.5; alimenta o 2.1 e o 5.1)
// Requisitos:      FIA-02, FIA-03, FUN-09, FUN-11, DES-01
// Decisoes:        DC2, DC4, DC5
// Entrada (pipe):  map.tempo-real
// Saida (pipe):    map.tempo-real.validado, map.rejeitados, map.estado
// Nota:            separado do MapValidar sem mudar o comportamento; as rotas "tempo-real-validar" (chama validar) e "tempo-real-supervisao" (chama supervisionar) do Camel (Ingestao.java)
// ----------------------------------------------------------------------------------------------------------------------
public class ValidarTempoReal {
    // ====================================================================================================================
    // Tempo real (4.6 · FIA-02, FIA-03, DES-01): le map.tempo-real (feeds GTFS-Realtime tal como chegaram, entregues pela 4.4/4.5), valida e escreve em
    // map.tempo-real.validado (valido) e map.rejeitados (invalido + motivo). Marca o tipo de dado "observado" (DC2 / FUN-09).
    // Supervisao do feed (FIA-03): mais de 60 s sem dados novos = "desatualizado" (map.estado); a gravacao deixa entao o mapa sem posicoes observadas.
    // O feed GTFS-Realtime e Protocol Buffers; para nao precisar de bibliotecas extra le-se aqui so os campos que interessam.
    // ====================================================================================================================
    static final long MAX_IDADE_FEED_S = Long.parseLong(System.getenv().getOrDefault("MAX_IDADE_FEED_S", "60"));   // configuracao fora do codigo; 60 s por omissao (na demonstracao pode baixar-se, ex.: 30)         // supervisao (FIA-03; supervisao do {0a.4.5.c}: validar() avalia o feed que chega, supervisionar() os gateways que deixaram de chegar; o feed do MAP inacessivel e tratado em MapTempoReal): 60 s sem dados novos = desatualizado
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
        Map<String, List<String>> ex = new LinkedHashMap<>();      // ate 5 exemplos por motivo (o veiculo e o valor recusado), para map.rejeitados e para o painel
        void rej(String m) { rej.merge(m, 1, Integer::sum); }
        void rej(String m, String exemplo) { rej(m); List<String> l = ex.computeIfAbsent(m, k -> new ArrayList<>()); if (l.size() < 5) l.add(exemplo); }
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
        if (lat == null || lon == null) { r.rej("sem posicao", "veiculo " + id); return; }
        if (!MapValidar.emPortugal(lat, lon)) { r.rej("fora de Portugal", "veiculo " + id + " lat " + lat.floatValue() + " lon " + lon.floatValue()); return; }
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


    static final Map<String, String> estadoRT = new java.util.concurrent.ConcurrentHashMap<>();
    static final Map<String, Long> tsAnteriorRT = new java.util.concurrent.ConcurrentHashMap<>();
    static final Map<String, Long> chegouRT = new HashMap<>();         // por feed (autoridade|tipo): quando chegou a ultima mensagem (segundos desde 1970)
    static final Map<String, Long> fidRT = new HashMap<>();            // por feed: id do fornecimento do gateway (se vier de um gateway configurado)
    static final Map<String, String[]> feedRT = new HashMap<>();       // por feed: {autoridade, tipo, fonte}
    static void logRT(String m) { System.out.println("[" + java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "] " + m); }

    // supervisao (ideia do {0a.4.5.c}, aplicada ao feed do MAP): so regista quando o estado de um feed muda (ok -> desatualizado -> ok ...)
    static void estadoRT(ObjectMapper om, String aut, String tipo, String fonte, String estado, String motivo) {
        String chave = aut + "|" + tipo;
        if (estado.equals(estadoRT.get(chave))) return;
        estadoRT.put(chave, estado);
        try {
            // "ok" = o feed chega e esta atualizado: o fornecimento volta a "a_atualizar" (senao ficava para sempre em "desatualizado" ou "sem_ligacao" e o mapa deixava de mostrar posicoes observadas, UC02 A1)
            ObjectNode o = om.createObjectNode();
            o.put("fonte", fonte).put("autoridade", aut).put("tipo", "tempo-real:" + tipo).put("estado", estado.equals("ok") ? "a_atualizar" : estado).put("motivo", motivo).put("quando", Instant.now().toString());
            if (fidRT.get(chave) != null) o.put("fornecimentoId", fidRT.get(chave));       // gateway configurado: o estado tambem vai para a sua linha
            emitir("map.estado", aut, om.writeValueAsString(o));
        } catch (Exception e) { logRT("(nao consegui registar o estado em map.estado)"); }
    }

    // ====================================================================================================================
    // Rotas do Camel (Ingestao.java):
    //   "tempo-real-validar":     from("kafka:map.tempo-real") -> validar(mensagem)  (cada leitura e validada assim que chega, DES-01)
    //   "tempo-real-supervisao":  de 15 em 15 s -> supervisionar()  (FIA-03: gateway calado ha mais de 60 s = desatualizado)
    // ====================================================================================================================
    /** Valida uma mensagem de map.tempo-real e devolve as saidas (estado, rejeitados, validado) por ordem; a rota encaminha-as (split + choice). */
    static List<Canal.Saida> classificar(String valor) throws Exception { return Canal.recolher(() -> validar(valor)); }
    static void emitir(String canal, String chave, String valor) throws Exception { Canal.emitir(canal, chave, valor); }

    static final long FRESCO_S = 120;       // uma leitura de tempo real com mais de 2 min ja nao interessa (o que conta e a ultima de cada feed)
    static boolean canalRT = false;

    /** Valida UMA mensagem de map.tempo-real (um feed GTFS-Realtime tal como chegou) e escreve o resultado em map.tempo-real.validado, map.rejeitados e map.estado. */
    static synchronized void validar(String valor) throws Exception {
        ObjectMapper om = new ObjectMapper();
        if (!canalRT) { Canal.abrir(); canalRT = true; }                    // fica aberto enquanto a rota corre
        JsonNode j;
        try { j = om.readTree(valor); } catch (Exception e) { j = null; }
        if (j == null || !j.hasNonNull("base64")) {                         // mensagem que nao e um feed por validar: vai para map.rejeitados (nada se perde em silencio)
            ObjectNode rj = om.createObjectNode();
            rj.put("motivo", "mensagem sem feed (falta base64 ou nao e JSON)").put("mensagem", valor == null ? "" : valor.length() > 2000 ? valor.substring(0, 2000) + "..." : valor);
            Canal.rejeitar("tempo-real-validar", "invalida", rj);
            return;
        }
        long chegada = Instant.now().getEpochSecond();
        try {                                                               // mensagem atrasada: descarta-se de proposito (ja ha uma mais recente do mesmo feed), mas fica no log
            long atraso = chegada - Instant.parse(j.path("recebidoEm").asText()).getEpochSecond();
            if (atraso > FRESCO_S) { logRT(j.path("autoridade").asText() + " " + j.path("tipo").asText() + ": descartada, recebida ha " + atraso + " s (maximo " + FRESCO_S + " s)"); return; }
        } catch (Exception e) { /* sem hora de receção: valida */ }
        String chave0 = j.path("autoridade").asText() + "|" + j.path("tipo").asText();
        chegouRT.put(chave0, chegada);                                      // regista que o feed chegou agora
        if (j.hasNonNull("fornecimentoId")) fidRT.put(chave0, j.get("fornecimentoId").asLong()); else fidRT.remove(chave0);
        feedRT.put(chave0, new String[] { j.path("autoridade").asText(), j.path("tipo").asText(), j.path("fonte").asText("MAP") });
        String aut = j.path("autoridade").asText(), tipo = j.path("tipo").asText(), fonte = j.path("fonte").asText("MAP"), recurso = j.path("recurso").asText();
        String chave = aut + "|" + tipo;
        long agora = Instant.now().getEpochSecond();
        ResRT r;
        try { r = ler(Base64.getDecoder().decode(j.path("base64").asText()), tipo, om, agora); }
        catch (Exception e) {                                              // ficheiro que nao e GTFS-Realtime: nao chega ao mapa
            estadoRT(om, aut, tipo, fonte, "sem_ligacao", "feed ilegivel: " + e.getMessage());
            logRT("ERRO " + aut + " " + tipo + " -> feed ilegivel: " + e.getMessage());
            ObjectNode rj = om.createObjectNode();
            rj.put("autoridade", aut).put("recurso", recurso).put("ficheiro", "tempo-real:" + tipo).put("motivo", "feed ilegivel: " + e.getMessage()).put("total", 1);
            rj.putArray("exemplos");
            Canal.rejeitar("tempo-real-validar", aut, rj);
            return;
        }
        long idade = r.tsFeed > 0 ? agora - r.tsFeed : -1;
        String rej = r.rejeitados() == 0 ? "" : " (" + r.rej + ")";
        String linha = aut + " " + tipo + ": " + r.lidos + " lidos, " + r.itens.size() + " validos, " + r.rejeitados() + " rejeitados" + rej
            + (idade >= 0 ? " | feed de ha " + idade + " s" : " | feed sem hora");
        if (idade > MAX_IDADE_FEED_S) { estadoRT(om, aut, tipo, fonte, "desatualizado", "o feed tem " + idade + " s (maximo " + MAX_IDADE_FEED_S + " s)"); logRT(linha + "  AVISO: desatualizado"); }
        else estadoRT(om, aut, tipo, fonte, "ok", "");
        if (r.tsFeed > 0 && Long.valueOf(r.tsFeed).equals(tsAnteriorRT.get(chave))) { logRT(aut + " " + tipo + ": sem novidades"); return; }
        tsAnteriorRT.put(chave, r.tsFeed);
        if (r.rejeitados() > 0) {                                           // DC4 / FUN-02 / USA-04: dado invalido segue para map.rejeitados, com o motivo
            for (var e : r.rej.entrySet()) {
                ObjectNode rj = om.createObjectNode();
                rj.put("autoridade", aut).put("recurso", recurso).put("ficheiro", "tempo-real:" + tipo).put("motivo", e.getKey()).put("total", e.getValue())
                  .put("quando", Instant.now().toString());   // FIA-02 / TM8: quem recusou e quando (Canal.rejeitar junta o componente e o instante)
                ArrayNode exs = rj.putArray("exemplos");
                for (String x : r.ex.getOrDefault(e.getKey(), List.of())) exs.add(x);
                Canal.rejeitar("ValidarTempoReal (rota tempo-real-validar)", aut, rj);
            }
            // FUN-11 / USA-04: o dado recusado tambem fica como "ultimo erro" do fornecimento (painel), sem mudar o estado do feed
            try {
                var pr = r.rej.entrySet().iterator().next();
                List<String> exs = r.ex.getOrDefault(pr.getKey(), List.of());
                ObjectNode es = om.createObjectNode();
                es.put("fonte", fonte).put("autoridade", aut).put("tipo", "tempo-real:" + tipo).put("estado", "ok".equals(estadoRT.getOrDefault(chave, "ok")) ? "a_atualizar" : estadoRT.get(chave))
                  .put("motivo", tipo + ": " + pr.getKey() + (exs.isEmpty() ? "" : " [" + exs.get(0) + "]") + " (" + pr.getValue() + ")").put("erroDado", true).put("quando", Instant.now().toString());
                if (fidRT.get(chave) != null) es.put("fornecimentoId", fidRT.get(chave));
                emitir("map.estado", aut, om.writeValueAsString(es));
            } catch (Exception e) { logRT("(nao consegui registar o erro em map.estado)"); }
        }
        ObjectNode ok = om.createObjectNode();                              // 4.6 · FUN-09 / CON-04: cada leitura fica marcada com o tipo de dado ("observado", ou "simulado" se vier do gateway simulado)
        ok.put("autoridade", aut).put("tipo", tipo).put("dado", fonte.equals("gateway-simulado") ? "simulado" : "observado").put("fonte", fonte).put("recurso", recurso).put("recebidoEm", j.path("recebidoEm").asText(Instant.now().toString()))
          .put("horaFeed", r.tsFeed).put("lidos", r.lidos).put("validos", r.itens.size()).put("rejeitados", r.rejeitados());
        if (j.hasNonNull("fornecimentoId")) ok.put("fornecimentoId", j.get("fornecimentoId").asLong());
        ObjectNode mr = ok.putObject("motivosRejeicao");
        r.rej.forEach(mr::put);
        ok.set(tipo.equals("veiculos") ? "veiculos" : "atrasos", r.itens);
        emitir("map.tempo-real.validado", chave, om.writeValueAsString(ok));
        if (idade <= MAX_IDADE_FEED_S) logRT(linha);
    }

    /** De 15 em 15 s: os gateways que ja deviam ter enviado e estao calados ha mais de 60 s passam a "desatualizado" (uma vez). */
    static synchronized void supervisionar() {
        ObjectMapper om = new ObjectMapper();
        long chegada = Instant.now().getEpochSecond();
        // gateways simulados que deviam estar a enviar (os que tem horario) mas ainda nao enviaram nada desde que a ingestao arrancou (ex.: parados de proposito):
        // contam a partir de agora, para tambem passarem a "desatualizado" ao fim de 60 s
        for (String autG : new ArrayList<>(GatewaySimulado.viagens.keySet()))
            for (String tpG : new String[] { "veiculos", "atrasos" }) {
                chegouRT.putIfAbsent(autG + "|" + tpG, chegada);
                feedRT.putIfAbsent(autG + "|" + tpG, new String[] { autG, tpG, GatewaySimulado.FONTE });
            }
        // FIA-03 / FUN-11: um gateway que ja enviou e deixou de enviar nao chega a validar() para ser avaliado; por isso, aqui, os feeds de gateway calados ha mais de 60 s
        // passam a "desatualizado". Quando voltarem a chegar, validar() devolve-os a "a atualizar". (O feed do MAP tem a supervisao propria em MapTempoReal: sem_ligacao.)
        for (var en : chegouRT.entrySet()) {
            String[] f = feedRT.get(en.getKey());
            if (f == null || !f[2].startsWith("gateway")) continue;
            long calado = chegada - en.getValue();
            if (calado > MAX_IDADE_FEED_S) { estadoRT(om, f[0], f[1], f[2], "desatualizado", "sem dados novos ha " + calado + " s (maximo " + MAX_IDADE_FEED_S + " s)"); }
        }
    }
}
