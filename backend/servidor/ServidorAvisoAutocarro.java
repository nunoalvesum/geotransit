// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote(s) (M2):  Veiculos em movimento (no: servidor de consulta) + servico lateral de avisos (ServidorPush)
// Papel (pattern): Servico lateral: avisos Web Push sobre um autocarro que o utilizador escolheu seguir
// Objeto(s) 4SRS:  le o servico de veiculos {0a.2.1.c} (ServidorVeiculos.proximosVeiculos); nenhum objeto proprio no 4SRS
// UC folha (M2):   liga-se ao UC02 (2.1: autocarros mais proximos de uma paragem, com o atraso)
// Requisitos:      FUN-08, FUN-09, INT-06 (posicao, tipo de dado e atraso do veiculo)
// Decisoes:        nenhuma
// Nota:            acrescento do prototipo, como o ServidorPush
// ----------------------------------------------------------------------------------------------------------------------
// ServidorAvisoAutocarro.java - «Avisar-me deste autocarro»: avisos push do autocarro que vem para uma paragem
//
// Na lista «Autocarros mais proximos» de uma paragem, o utilizador escolhe um autocarro e toca em «Avisar-me». A partir dai, de 15 em 15 s,
// o servidor procura esse autocarro nos proximos da paragem (o mesmo calculo que a lista mostra) e envia um aviso quando:
//   - fica atrasado (2 min ou mais; volta a avisar se o atraso crescer 2 min ou mais),
//   - fica adiantado (1 min ou mais),
//   - recupera o atraso (volta a horas),
//   - esta a chegar (2 min ou menos),
//   - chegou a paragem (deixa de vir na lista depois de ter estado a chegar). Ai o seguimento acaba.
// O atraso so existe com dados observados ou simulados; num autocarro planeado (so horario) avisa apenas «a chegar» e «chegou».
// Os seguimentos ficam em memoria (duram no maximo 2 h); a inscricao do aparelho vem em cada pedido, por isso nao depende da lista de aparelhos.
import com.sun.net.httpserver.HttpExchange;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class ServidorAvisoAutocarro extends ServidorBase {
    static final int ATRASADO_MIN = 2, ADIANTADO_MIN = -1, A_CHEGAR_MIN = 2, MAX_SEGUIMENTOS = 2000;
    static final long DURACAO_MAX_MS = 2 * 3600_000L, SEM_DADOS_MS = 3 * 60_000L;

    static final class Seguimento {
        String endpoint, p256dh, auth, paragem, veiculo, linha, sentido, nomeParagem;
        Long atrasoAvisado; boolean avisouAChegar, perto; long criado = System.currentTimeMillis(), visto = System.currentTimeMillis();
        String chave() { return ServidorPush.hashEndpoint(endpoint) + "|" + paragem + "|" + veiculo; }
        String tag() { return ServidorPush.topico("bus-" + Integer.toHexString((paragem + "|" + veiculo).hashCode())); }
    }
    static final Map<String, Seguimento> SEGUIMENTOS = new ConcurrentHashMap<>();

    static void iniciar() {
        Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "avisos-autocarro"); t.setDaemon(true); return t; })
            .scheduleWithFixedDelay(() -> { try { verificar(); } catch (Throwable e) { System.out.println("avisos do autocarro: " + e.getMessage()); } }, 15, 15, TimeUnit.SECONDS);
    }

    // o autocarro na lista dos proximos da paragem (o mesmo calculo que a interface mostra); null se ja nao vem
    static Map<String, Object> procurar(Catalogo c, Paragem pg, String veiculo, LocalDateTime t) {
        for (Object o : ServidorVeiculos.proximosVeiculos(c, pg, t)) { Map<String, Object> b = mapa(o); if (veiculo.equals(b.get("id"))) return b; }
        return null;
    }
    static String quando(Object etaMin) {
        if (!(etaMin instanceof Number)) return "";
        int e = ((Number) etaMin).intValue();
        return e <= 0 ? "Chega já." : e == 1 ? "Chega daqui a 1 min." : "Chega daqui a " + e + " min.";
    }
    static Long atrasoDe(Map<String, Object> b) { Object d = b.get("delay"); return d instanceof Number ? ((Number) d).longValue() : null; }

    // POST /api/push/seguir {subscription, paragem, veiculo}
    static Map<String, Object> seguir(Map<String, Object> b, HttpExchange ex) {
        if (!ServidorPush.Push.ligado()) throw new ServidorPush.Recusado(503, "Os avisos estão desligados neste servidor.");
        Map<String, Object> s = ServidorPush.subscricaoValida(b);
        Catalogo c = cat; Paragem pg = c.paragens.get(str(b, "paragem")); String veiculo = str(b, "veiculo");
        if (pg == null) throw new ServidorPush.Recusado(404, "Paragem desconhecida.");
        Map<String, Object> bus = procurar(c, pg, veiculo, LocalDateTime.now(FUSO));
        if (bus == null) throw new ServidorPush.Recusado(404, "Este autocarro já não vem para esta paragem.");
        if (SEGUIMENTOS.size() >= MAX_SEGUIMENTOS) throw new ServidorPush.Recusado(429, "Demasiados autocarros seguidos neste momento. Tente daqui a pouco.");
        Seguimento g = new Seguimento();
        g.endpoint = (String) s.get("endpoint"); g.p256dh = (String) s.get("p256dh"); g.auth = (String) s.get("auth");
        g.paragem = pg.id; g.veiculo = veiculo; g.nomeParagem = pg.nome; g.sentido = Objects.toString(bus.get("headsign"), "");
        Rota r = c.rotas.get(Long.parseLong(Objects.toString(bus.get("route"), "r0").substring(1))); g.linha = r == null ? "" : r.curto;
        g.atrasoAvisado = atrasoDe(bus);
        Object eta = bus.get("etaMin"); g.perto = eta instanceof Number && ((Number) eta).intValue() <= A_CHEGAR_MIN + 1;
        SEGUIMENTOS.put(g.chave(), g);
        // primeiro aviso logo: confirma que os avisos chegam a este aparelho e diz como vem o autocarro agora
        Long d = g.atrasoAvisado;
        String estado = d == null ? "" : d >= ATRASADO_MIN ? "Vai " + d + " min atrasado. " : d <= ADIANTADO_MIN ? "Vai " + (-d) + " min adiantado. " : "Vai a horas. ";
        int codigo = enviar(g, "A seguir o autocarro " + g.linha, estado + quando(eta) + " Avisamos se atrasar ou adiantar, quando estiver a chegar e quando chegar a " + g.nomeParagem + ".");
        if (codigo == 404 || codigo == 410) { SEGUIMENTOS.remove(g.chave()); throw new ServidorPush.Recusado(410, "A inscrição deste aparelho expirou. Ative os avisos outra vez."); }
        return obj("ok", true, "codigo", codigo, "linha", g.linha, "paragem", g.nomeParagem, "delay", d, "etaMin", eta);
    }

    // DELETE /api/push/seguir {endpoint, paragem, veiculo}
    static Map<String, Object> deixar(Map<String, Object> b) {
        String e = str(b, "endpoint"); if (e.isEmpty()) throw new ServidorPush.Recusado(400, "Falta o endereço de push.");
        return obj("ok", SEGUIMENTOS.remove(ServidorPush.hashEndpoint(e) + "|" + str(b, "paragem") + "|" + str(b, "veiculo")) != null);
    }

    // POST /api/push/seguindo {endpoint}: os autocarros que este aparelho segue (para a interface mostrar o botão certo)
    static Map<String, Object> seguindo(Map<String, Object> b) {
        String h = ServidorPush.hashEndpoint(str(b, "endpoint")); List<Object> out = new ArrayList<>();
        for (Seguimento g : SEGUIMENTOS.values()) if (g.chave().startsWith(h + "|")) out.add(obj("paragem", g.paragem, "veiculo", g.veiculo, "linha", g.linha));
        return obj("seguindo", out);
    }

    static int enviar(Seguimento g, String titulo, String corpo) {
        String url = "/?p=mapa&paragem=" + java.net.URLEncoder.encode(g.paragem, java.nio.charset.StandardCharsets.UTF_8);
        return ServidorPush.enviarCodigo(new String[] { "0", g.endpoint, g.p256dh, g.auth }, ServidorPush.aviso(titulo, corpo, url, g.tag()), 600, "high", g.tag());
    }

    // de 15 em 15 s: cada paragem seguida e calculada uma vez
    static void verificar() {
        Catalogo c = cat; if (c == null || SEGUIMENTOS.isEmpty() || !ServidorPush.Push.ligado()) return;
        LocalDateTime t = LocalDateTime.now(FUSO); long agora = System.currentTimeMillis();
        Map<String, List<Object>> porParagem = new HashMap<>();
        for (Seguimento g : new ArrayList<>(SEGUIMENTOS.values())) {
            if (agora - g.criado > DURACAO_MAX_MS) { SEGUIMENTOS.remove(g.chave()); continue; }
            Paragem pg = c.paragens.get(g.paragem); if (pg == null) { SEGUIMENTOS.remove(g.chave()); continue; }
            List<Object> prox = porParagem.computeIfAbsent(g.paragem, k -> ServidorVeiculos.proximosVeiculos(c, pg, t));
            Map<String, Object> bus = null;
            for (Object o : prox) { Map<String, Object> m = mapa(o); if (g.veiculo.equals(m.get("id"))) { bus = m; break; } }
            for (String[] a : regras(g, bus, agora)) {
                int codigo = enviar(g, a[0], a[1]);
                if (codigo == 404 || codigo == 410) { SEGUIMENTOS.remove(g.chave()); break; }
            }
        }
    }

    // regras puras (testadas em testar-push): devolve os avisos a enviar e atualiza o estado do seguimento
    static List<String[]> regras(Seguimento g, Map<String, Object> bus, long agora) {
        List<String[]> out = new ArrayList<>();
        String quem = "O autocarro " + g.linha + (g.sentido.isEmpty() ? "" : " (→ " + g.sentido + ")");
        if (bus == null) {
            if (g.perto) { out.add(new String[] { "Autocarro " + g.linha + " chegou", quem + " chegou a " + g.nomeParagem + "." }); SEGUIMENTOS.remove(g.chave()); }
            else if (agora - g.visto > SEM_DADOS_MS) { out.add(new String[] { "Sem notícias do autocarro " + g.linha, quem + " deixou de aparecer a caminho de " + g.nomeParagem + ". Veja as próximas partidas na app." }); SEGUIMENTOS.remove(g.chave()); }
            return out;
        }
        g.visto = agora;
        Object etaO = bus.get("etaMin"); int eta = etaO instanceof Number ? ((Number) etaO).intValue() : Integer.MAX_VALUE;
        Long d = atrasoDe(bus), ant = g.atrasoAvisado;
        if (d != null) {
            if (d >= ATRASADO_MIN && (ant == null || ant < ATRASADO_MIN || d - ant >= 2)) {
                out.add(new String[] { "Autocarro " + g.linha + " atrasado", quem + " vai " + d + " min atrasado. " + quando(etaO) }); g.atrasoAvisado = d;
            } else if (d <= ADIANTADO_MIN && (ant == null || ant > ADIANTADO_MIN || ant - d >= 2)) {
                out.add(new String[] { "Autocarro " + g.linha + " adiantado", quem + " vai " + (-d) + " min adiantado. " + quando(etaO) }); g.atrasoAvisado = d;
            } else if (d < ATRASADO_MIN && d > ADIANTADO_MIN && ant != null && (ant >= ATRASADO_MIN || ant <= ADIANTADO_MIN)) {
                out.add(new String[] { "Autocarro " + g.linha + " a horas", quem + (d == 0 ? " já vai a horas. " : " já só vai " + d + " min atrasado. ") + quando(etaO) }); g.atrasoAvisado = d;
            }
        }
        if (eta <= A_CHEGAR_MIN && !g.avisouAChegar) {
            g.avisouAChegar = true;
            out.add(new String[] { "Autocarro " + g.linha + " a chegar", quem + (eta <= 0 ? " está a chegar a " : " chega a ") + g.nomeParagem + (eta <= 0 ? "." : " daqui a " + eta + " min.") });
        }
        if (eta <= A_CHEGAR_MIN + 1) g.perto = true;
        return out;
    }
}
