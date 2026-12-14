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
// Tambem se pode seguir «o proximo autocarro da linha X nesta paragem» (Onde quer ir? e a lista da paragem): enquanto nenhum vem a caminho, espera;
// quando aparece o primeiro dessa linha nos proximos da paragem, avisa que vem a caminho e passa a seguir esse autocarro.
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
        String endpoint, p256dh, auth, paragem, veiculo, rota, linha, sentido = "", nomeParagem, chave;
        Long atrasoAvisado; boolean avisouAChegar, perto, avisouAnterior; String ultimaProx; long criado = System.currentTimeMillis(), visto = System.currentTimeMillis();   // ultimaProx: a proxima paragem do autocarro na ultima verificacao
        String chave() { if (chave == null) chave = chaveDe(endpoint, paragem, veiculo, rota); return chave; }
        String tag() { return ServidorPush.topico("bus-" + Integer.toHexString(chave().hashCode())); }
    }
    static final Map<String, Seguimento> SEGUIMENTOS = new ConcurrentHashMap<>();
    static String chaveDe(String endpoint, String paragem, String veiculo, String rota) {
        return ServidorPush.hashEndpoint(endpoint) + "|" + paragem + "|" + (veiculo != null && !veiculo.isEmpty() ? veiculo : "linha:" + rota);
    }
    static Map<String, Object> primeiroDaLinha(List<Object> prox, String rota) {
        for (Object o : prox) { Map<String, Object> m = mapa(o); if (rota.equals(m.get("route"))) return m; }   // a lista vem ordenada pela chegada
        return null;
    }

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

    // POST /api/push/seguir {subscription, paragem, veiculo} ou {subscription, paragem, rota}
    static Map<String, Object> seguir(Map<String, Object> b, HttpExchange ex) {
        if (!ServidorPush.Push.ligado()) throw new ServidorPush.Recusado(503, "Os avisos estão desligados neste servidor.");
        Map<String, Object> s = ServidorPush.subscricaoValida(b);
        Catalogo c = cat; Paragem pg = c.paragens.get(str(b, "paragem")); String veiculo = str(b, "veiculo"), rota = str(b, "rota");
        if (pg == null) throw new ServidorPush.Recusado(404, "Paragem desconhecida.");
        if (veiculo.isEmpty() && rota.isEmpty()) throw new ServidorPush.Recusado(400, "Falta o autocarro ou a linha.");
        List<Object> prox = ServidorVeiculos.proximosVeiculos(c, pg, LocalDateTime.now(FUSO));
        Map<String, Object> bus = null;
        if (!veiculo.isEmpty()) { for (Object o : prox) { Map<String, Object> m = mapa(o); if (veiculo.equals(m.get("id"))) bus = m; } if (bus == null) throw new ServidorPush.Recusado(404, "Este autocarro já não vem para esta paragem."); }
        else { bus = primeiroDaLinha(prox, rota); if (bus != null) veiculo = (String) bus.get("id"); }
        if (bus != null && rota.isEmpty()) rota = Objects.toString(bus.get("route"), "");
        if (SEGUIMENTOS.size() >= MAX_SEGUIMENTOS) throw new ServidorPush.Recusado(429, "Demasiados autocarros seguidos neste momento. Tente daqui a pouco.");
        Seguimento g = new Seguimento();
        g.endpoint = (String) s.get("endpoint"); g.p256dh = (String) s.get("p256dh"); g.auth = (String) s.get("auth");
        g.paragem = pg.id; g.nomeParagem = pg.nome; g.rota = rota;
        g.chave = chaveDe(g.endpoint, pg.id, str(b, "veiculo"), rota);          // a chave e a do pedido (autocarro ou linha), para o «Deixar de seguir»
        Rota r = rota.startsWith("r") ? c.rotas.get(Long.parseLong(rota.substring(1))) : null; g.linha = r == null ? "" : r.curto;
        String texto;
        if (bus != null) {
            g.veiculo = veiculo; g.sentido = Objects.toString(bus.get("headsign"), ""); g.atrasoAvisado = atrasoDe(bus);
            Object eta = bus.get("etaMin"); g.perto = eta instanceof Number && ((Number) eta).intValue() <= A_CHEGAR_MIN + 1;
            Long d = g.atrasoAvisado;
            String estado = d == null ? "" : d >= ATRASADO_MIN ? "Vai " + d + " min atrasado. " : d <= ADIANTADO_MIN ? "Vai " + (-d) + " min adiantado. " : "Vai a horas. ";
            texto = estado + quando(eta) + " Avisamos se atrasar ou adiantar, quando estiver a chegar e quando chegar a " + g.nomeParagem + ".";
        } else texto = "Ainda não vem nenhum a caminho de " + g.nomeParagem + ". Avisamos quando o próximo vier e depois se atrasar, quando estiver a chegar e quando chegar.";
        SEGUIMENTOS.put(g.chave(), g);
        int codigo = enviar(g, "A seguir o autocarro " + g.linha, texto);   // primeiro aviso logo: confirma que chegam a este aparelho
        if (codigo == 404 || codigo == 410) { SEGUIMENTOS.remove(g.chave()); throw new ServidorPush.Recusado(410, "A inscrição deste aparelho expirou. Ative os avisos outra vez."); }
        return obj("ok", true, "codigo", codigo, "linha", g.linha, "paragem", g.nomeParagem, "aCaminho", bus != null, "delay", bus == null ? null : bus.get("delay"), "etaMin", bus == null ? null : bus.get("etaMin"));
    }

    // GET /api/push/paragens-do-autocarro?id=X: as paragens por onde este autocarro ainda vai passar nos proximos 30 min
    // (as que o «Avisar-me deste autocarro» aceita); a ficha do autocarro no mapa escolhe uma delas
    static Map<String, Object> paragensDoAutocarro(Map<String, String> p) {
        Catalogo c = cat; String id = p.getOrDefault("id", ""); Viagem v = null; int atraso = 0;
        if (id.startsWith("v")) { try { v = c.viagens.get(Long.parseLong(id.substring(1))); } catch (NumberFormatException e) {} }
        else if (id.startsWith("o") && id.indexOf(':') > 1) {
            String aut = id.substring(1, id.indexOf(':')), veh = id.substring(id.indexOf(':') + 1);
            try (java.sql.Connection db = ligar()) {
                for (String[] l : q(db, "SELECT vp.rota_id_externo, vp.viagem_id_externo, vp.atraso_s FROM veiculo_posicao vp JOIN fornecimento f ON f.id = vp.fornecimento_id JOIN autoridade a ON a.id = f.autoridade_id WHERE a.codigo = ? AND vp.veiculo_id = ? LIMIT 1", aut, veh)) {
                    Rota r = null; for (Rota x : c.rotas.values()) if (x.aut.equals(aut) && x.ext.equals(l[0])) { r = x; break; }
                    if (r != null) for (Viagem x : c.viagens.values()) if (x.rota == r.id && x.ext.equals(l[1])) { v = x; break; }
                    atraso = l[2] == null ? 0 : Integer.parseInt(l[2]);
                }
            } catch (Exception e) { System.out.println("paragens do autocarro: " + e.getMessage()); }
        }
        List<Object> out = new ArrayList<>();
        if (v != null) {
            int s = LocalTime.now(FUSO).toSecondOfDay(); Set<String> vistas = new HashSet<>();
            for (int i = 0; i < v.paragens.length - 1; i++) {   // sem o terminal: a lista de proximos autocarros nao o conta (o autocarro acaba la)
                int eta = v.chegada[i] + atraso - s; if (eta < 60 || eta > ServidorVeiculos.LISTA_MAX_S) continue;
                Paragem pg = c.paragens.get(c.paragemDb.get(v.paragens[i])); if (pg == null || !vistas.add(pg.id)) continue;
                out.add(obj("id", pg.id, "name", pg.nome, "etaMin", (int) Math.ceil(eta / 60.0)));
            }
        }
        return obj("stops", out);
    }

    // POST /api/push/demo {subscription}: logo a seguir a ativar os avisos, um aviso de EXEMPLO de autocarro 10 s depois
    // (mostra como sao os avisos sem ter de esperar por um autocarro; sai do servidor, por isso chega mesmo com a app fechada).
    // Usa um autocarro simulado que esteja agora a caminho de uma paragem, com o atraso e o tempo verdadeiros; sem nenhum, um texto fixo.
    static final java.util.concurrent.ScheduledExecutorService DEMO = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "aviso-exemplo"); t.setDaemon(true); return t; });
    static Map<String, Object> demo(Map<String, Object> b) {
        if (!ServidorPush.Push.ligado()) throw new ServidorPush.Recusado(503, "Os avisos estão desligados neste servidor.");
        Map<String, Object> s = ServidorPush.subscricaoValida(b);
        DEMO.schedule(() -> {
            String[] a = exemplo();
            ServidorPush.enviarCodigo(new String[] { "0", (String) s.get("endpoint"), (String) s.get("p256dh"), (String) s.get("auth") },
                ServidorPush.aviso(a[0], a[1], "/", "exemplo"), 600, "high", "exemplo");
        }, 10, TimeUnit.SECONDS);
        return obj("ok", true, "emSegundos", 10);
    }
    static String[] exemplo() {
        try (java.sql.Connection db = ligar()) {
            Catalogo c = cat;
            for (String[] l : q(db, "SELECT a.codigo, vp.rota_id_externo, vp.viagem_id_externo, vp.atraso_s FROM veiculo_posicao vp JOIN fornecimento f ON f.id = vp.fornecimento_id JOIN autoridade a ON a.id = f.autoridade_id "
                    + "WHERE f.estado = 'a_atualizar' AND vp.tipo = 'simulado' AND vp.atualizada_em >= NOW() - INTERVAL 2 MINUTE ORDER BY RAND() LIMIT 5")) {
                Rota r = null; for (Rota x : c.rotas.values()) if (x.aut.equals(l[0]) && x.ext.equals(l[1])) { r = x; break; }
                Viagem v = null; if (r != null) for (Viagem x : c.viagens.values()) if (x.rota == r.id && x.ext.equals(l[2])) { v = x; break; }
                if (v == null) continue;
                int s = LocalTime.now(FUSO).toSecondOfDay(), atraso = l[3] == null ? 0 : Integer.parseInt(l[3]);
                for (int i = 0; i < v.paragens.length; i++) {                      // a proxima paragem a que chega daqui a 2 min ou mais
                    int eta = v.chegada[i] + atraso - s; if (eta < 120) continue;
                    Paragem p = c.paragens.get(c.paragemDb.get(v.paragens[i])); if (p == null) continue;
                    int min = (int) Math.ceil(eta / 60.0), d = Math.round(atraso / 60f);
                    String estado = d >= ATRASADO_MIN ? " Vai " + d + " min atrasado." : d <= ADIANTADO_MIN ? " Vai " + (-d) + " min adiantado." : " Vai a horas.";
                    return new String[] { "Autocarro " + r.curto + " a caminho", "Exemplo: o autocarro " + r.curto + " (→ " + c.destino(v) + ") chega a " + p.nome + " daqui a " + min + " min." + estado + " Para receber os do seu autocarro, toque em «Avisar-me deste autocarro»." };
                }
            }
        } catch (Exception e) { System.out.println("aviso de exemplo: " + e.getMessage()); }
        return new String[] { "Autocarro a chegar", "Exemplo: o seu autocarro chega à paragem daqui a 2 min. Para receber os do seu autocarro, toque em «Avisar-me deste autocarro»." };
    }

    // DELETE /api/push/seguir {endpoint, paragem, veiculo}
    static Map<String, Object> deixar(Map<String, Object> b) {
        String e = str(b, "endpoint"); if (e.isEmpty()) throw new ServidorPush.Recusado(400, "Falta o endereço de push.");
        return obj("ok", SEGUIMENTOS.remove(chaveDe(e, str(b, "paragem"), str(b, "veiculo"), str(b, "rota"))) != null);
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
            if (g.veiculo == null) {                                               // a espera do proximo autocarro da linha
                bus = primeiroDaLinha(prox, g.rota);
                if (bus == null) continue;
                g.veiculo = (String) bus.get("id"); g.sentido = Objects.toString(bus.get("headsign"), ""); g.atrasoAvisado = atrasoDe(bus); g.visto = agora;
                Long d = g.atrasoAvisado; Object eta = bus.get("etaMin");
                String estado = d == null ? "" : d >= ATRASADO_MIN ? " Vai " + d + " min atrasado." : d <= ADIANTADO_MIN ? " Vai " + (-d) + " min adiantado." : "";
                int codigo = enviar(g, "Autocarro " + g.linha + " a caminho", "O autocarro " + g.linha + (g.sentido.isEmpty() ? "" : " (→ " + g.sentido + ")") + " vem a caminho de " + g.nomeParagem + "." + estado + " " + quando(eta));
                if (codigo == 404 || codigo == 410) { SEGUIMENTOS.remove(g.chave()); continue; }
            }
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
        // passou a paragem anterior a sua: a proxima paragem do autocarro deixou de ser outra e passou a ser a sua («prepare-se»)
        Object proxO = bus.get("nextStop"); String prox = proxO == null ? null : String.valueOf(proxO);
        boolean anterior = false;
        if (prox != null && !g.avisouAnterior && g.ultimaProx != null && !g.ultimaProx.equals(g.nomeParagem) && prox.equals(g.nomeParagem)) {
            g.avisouAnterior = anterior = true;
            out.add(new String[] { "Autocarro " + g.linha + " na paragem anterior", quem + " passou em " + g.ultimaProx + ". A próxima paragem é a sua, " + g.nomeParagem
                + (eta <= 0 ? "" : eta == Integer.MAX_VALUE ? "" : ", daqui a " + eta + " min") + ". Prepare-se." });
            if (eta <= A_CHEGAR_MIN) g.avisouAChegar = true;                 // o mesmo aviso ja diz que esta a chegar
        }
        if (prox != null) g.ultimaProx = prox;
        if (!anterior && eta <= A_CHEGAR_MIN && !g.avisouAChegar) {
            g.avisouAChegar = true;
            out.add(new String[] { "Autocarro " + g.linha + " a chegar", quem + (eta <= 0 ? " está a chegar a " : " chega a ") + g.nomeParagem + (eta <= 0 ? "." : " daqui a " + eta + " min.") });
        }
        if (eta <= A_CHEGAR_MIN + 1) g.perto = true;
        return out;
    }
}
