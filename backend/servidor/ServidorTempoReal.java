// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no: servidor online, quando a ingestao do PC nao esta a correr)
// Papel (pattern): Data source + Filter (rececao do tempo real da TUB, pull de 15 s, validado e gravado)
// Objeto(s) 4SRS:  o mesmo papel de MapTempoReal + ValidarTempoReal + GravarTempoReal da ingestao: {0a.4.4.c} importar o tempo real, {0a.4.6.c} validar, {0a.2.1.d} posicoes
// UC folha (M2):   4.4 (importar o tempo real), 4.5 (supervisionar a ligacao), 4.6 (validar), 2.1 (veiculos observados no mapa)
// Requisitos:      FUN-09, FIA-02, FIA-03, INT-06, DES-01, DES-02
// Decisoes:        DC2, DC5
// Entrada:         feeds GTFS-Realtime da TUB (MobiBus): vehicle_positions e trip_updates
// Saida:           veiculo_posicao (tipo "observado", fornecimento do MAP da autoridade), como faria o GravarTempoReal
// Nota:            online nao ha Kafka nem ingestao a correr; isto faz o mesmo caminho (ler -> validar -> gravar) com as MESMAS regras
// ----------------------------------------------------------------------------------------------------------------------
// ServidorTempoReal.java - autocarros reais (observados) no servidor online.
//
// No PC o tempo real entra pela ingestao (MapTempoReal -> Kafka -> ValidarTempoReal -> GravarTempoReal -> veiculo_posicao).
// No servidor online (Render) a ingestao nao corre, por isso so havia autocarros simulados. Aqui, de 15 em 15 s (o ritmo a que a TUB
// atualiza o feed), le os dois feeds, valida com as regras do ValidarTempoReal (posicao em Portugal, com menos de 10 min, atraso ate 6 h,
// feed com menos de 60 s) e grava em veiculo_posicao como "observado". O atraso calcula-se como no GravarTempoReal: o feed da MobiBus
// so traz a hora prevista na proxima paragem, por isso atraso = hora prevista - hora do horario dessa viagem nessa paragem.
//
// Feeds: TEMPO_REAL_FEEDS = "autoridade|url das posicoes|url dos atrasos" (varios separados por ';'); por omissao os da TUB (Braga).
//        TEMPO_REAL=nao desliga. Enquanto o feed real de uma autoridade estiver a chegar, o gateway simulado nao a simula
//        (ServidorSimulador.simula): no mapa ficam os autocarros reais e nao uma copia simulada por cima; se o feed parar, a simulacao volta.
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class ServidorTempoReal extends ServidorBase {
    static final boolean LIGADO = !env("TEMPO_REAL", "sim").equalsIgnoreCase("nao");
    static final String FEEDS = env("TEMPO_REAL_FEEDS",
        "cm-braga|https://mobibus-gateway.fleetaware.pt/gtfs-rt/feed/vehicle_positions.pb|https://mobibus-gateway.fleetaware.pt/gtfs-rt/feed/trip_updates.pb");
    static final long MAX_IDADE_FEED_S = 60, MAX_IDADE_POSICAO_S = 600, MAX_ATRASO_S = 6 * 3600;   // as mesmas do ValidarTempoReal (FIA-02, FIA-03)
    static final String GEO = "ST_GeomFromText(?, 4326, 'axis-order=long-lat')";
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
    static final Map<String, Long> fresco = new ConcurrentHashMap<>();      // autoridade -> quando chegou o ultimo feed de posicoes valido (epoch s)
    static final Map<String, String> estadoDe = new ConcurrentHashMap<>();  // autoridade -> estado da ligacao (para so registar mudancas)
    static volatile String ultimo = LIGADO ? "ainda nao correu" : "desligado";
    // limite de pedidos do gateway (HTTP 429): em vez de insistir de 15 em 15 s, a autoridade fica em pausa (30 s, 60 s, 2 min... ate 5 min, ou o Retry-After se for maior)
    static final Map<String, Long> pausaAte = new ConcurrentHashMap<>();     // autoridade -> ate quando nao se pede (epoch ms)
    static final Map<String, Integer> falhas429 = new ConcurrentHashMap<>(); // autoridade -> 429 seguidos
    static volatile long retryAfterS = 0;                                     // Retry-After do ultimo 429 (so o fio "tempo-real" lhe mexe)

    /** O feed real desta autoridade chegou ha menos de 2 min (o simulador deixa-a em paz). */
    static boolean ativo(String aut) { Long t = fresco.get(aut); return t != null && Instant.now().getEpochSecond() - t < 120; }

    static void iniciar() {
        if (!LIGADO) return;
        System.out.println("Tempo real: ligado (de 15 em 15 s): " + FEEDS);
        Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "tempo-real"); t.setDaemon(true); return t; })
            .scheduleWithFixedDelay(() -> {
                StringBuilder sb = new StringBuilder();
                for (String f : FEEDS.split(";")) {
                    String[] p = f.trim().split("\\|"); if (p.length < 2) continue;
                    Long ate = pausaAte.get(p[0]);
                    if (ate != null && System.currentTimeMillis() < ate) {
                        sb.append(sb.length() == 0 ? "" : "; ").append(p[0]).append(": em pausa (limite de pedidos do gateway), volta a tentar daqui a ").append((ate - System.currentTimeMillis()) / 1000).append(" s");
                        continue;
                    }
                    try { sb.append(sb.length() == 0 ? "" : "; ").append(executar(p[0], p[1], p.length > 2 ? p[2] : null)); falhas429.remove(p[0]); pausaAte.remove(p[0]); }
                    catch (Throwable e) {
                        sb.append(sb.length() == 0 ? "" : "; ").append(p[0]).append(": erro ").append(e.getMessage());
                        if (e.getMessage() != null && e.getMessage().startsWith("HTTP 429")) {
                            int n = falhas429.merge(p[0], 1, Integer::sum);
                            long espera = Math.max(retryAfterS, Math.min(300L, 30L << Math.min(n - 1, 4)));
                            pausaAte.put(p[0], System.currentTimeMillis() + espera * 1000);
                            System.out.println("tempo real " + p[0] + ": o gateway limitou os pedidos (HTTP 429); em pausa " + espera + " s");
                        } else System.out.println("tempo real " + p[0] + ": " + e);
                    }
                }
                ultimo = LocalTime.now(FUSO).withNano(0) + ": " + sb;
            }, 8, 15, TimeUnit.SECONDS);
    }

    static byte[] obter(String url) throws Exception {
        HttpResponse<byte[]> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("User-Agent", "GeoTransit").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        if (r.statusCode() == 429) {
            retryAfterS = 0;
            try { retryAfterS = Math.min(600L, Long.parseLong(r.headers().firstValue("Retry-After").orElse("0").trim())); } catch (NumberFormatException ignorado) { /* Retry-After em data: usa-se so o intervalo por omissao */ }
        }
        if (r.statusCode() != 200) throw new IllegalStateException("HTTP " + r.statusCode());
        return r.body();
    }

    // ---- leitor minimo de Protocol Buffers (o mesmo do ValidarTempoReal: so os campos que interessam, sem bibliotecas extra) ----
    static class Pb {
        final byte[] b; int p; final int fim; int campo, tipo, ini, len; long valor;
        Pb(byte[] b, int p, int fim) { this.b = b; this.p = p; this.fim = fim; }
        long varint() { long r = 0; int s = 0; while (true) { if (p >= fim || s > 63) throw new IllegalStateException("protobuf truncado"); int x = b[p++] & 0xff; r |= (long) (x & 0x7f) << s; if ((x & 0x80) == 0) return r; s += 7; } }
        boolean proximo() {
            if (p >= fim) return false;
            long k = varint(); campo = (int) (k >>> 3); tipo = (int) (k & 7);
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
    static class Posicao { String veiculo, rota, viagem, paragem; double lat, lon; long ts; }
    static class Atraso { String viagem, paragem; Long atrasoS, hora; }

    /** FeedMessage -> hora do feed (campo header.timestamp) e as entidades (vehicle = 4, trip_update = 3). */
    static long ler(byte[] dados, boolean veiculos, List<Posicao> pos, List<Atraso> atr) {
        long tsFeed = 0; Pb f = new Pb(dados, 0, dados.length);
        while (f.proximo()) {
            if (f.campo == 1 && f.tipo == 2) { Pb h = f.sub(); while (h.proximo()) if (h.campo == 3 && h.tipo == 0) tsFeed = h.valor; }
            else if (f.campo == 2 && f.tipo == 2) {
                String id = ""; Pb x = f.sub(); while (x.proximo()) if (x.campo == 1 && x.tipo == 2) id = x.texto();
                Pb e = f.sub();
                while (e.proximo()) {
                    if (e.tipo != 2) continue;
                    if (veiculos && e.campo == 4) pos.add(veiculo(e.sub(), id));
                    else if (!veiculos && e.campo == 3) atr.add(atraso(e.sub()));
                }
            }
        }
        return tsFeed;
    }
    static Posicao veiculo(Pb v, String idEntidade) {
        Posicao o = new Posicao(); o.lat = Double.NaN; o.lon = Double.NaN;
        while (v.proximo()) {
            if (v.campo == 1 && v.tipo == 2) { Pb t = v.sub(); while (t.proximo()) { if (t.campo == 1 && t.tipo == 2) o.viagem = t.texto(); else if (t.campo == 5 && t.tipo == 2) o.rota = t.texto(); } }
            else if (v.campo == 2 && v.tipo == 2) { Pb t = v.sub(); while (t.proximo()) { if (t.campo == 1 && t.tipo == 5) o.lat = t.f32(); else if (t.campo == 2 && t.tipo == 5) o.lon = t.f32(); } }
            else if (v.campo == 5 && v.tipo == 0) o.ts = v.valor;
            else if (v.campo == 7 && v.tipo == 2) o.paragem = v.texto();
            else if (v.campo == 8 && v.tipo == 2) { Pb t = v.sub(); while (t.proximo()) { if (t.campo == 1 && t.tipo == 2) o.veiculo = t.texto(); else if (t.campo == 2 && t.tipo == 2 && o.veiculo == null) o.veiculo = t.texto(); } }
        }
        if (o.veiculo == null || o.veiculo.isBlank()) o.veiculo = idEntidade;
        return o;
    }
    static Atraso atraso(Pb u) {
        Atraso o = new Atraso(); Long atrasoViagem = null;
        while (u.proximo()) {
            if (u.campo == 1 && u.tipo == 2) { Pb t = u.sub(); while (t.proximo()) if (t.campo == 1 && t.tipo == 2) o.viagem = t.texto(); }
            else if (u.campo == 2 && u.tipo == 2) {                       // a primeira previsao com atraso ou hora: a da proxima paragem
                Pb t = u.sub(); String stop = null; Long d = null, h = null;
                while (t.proximo()) {
                    if (t.campo == 4 && t.tipo == 2) stop = t.texto();
                    else if ((t.campo == 2 || t.campo == 3) && t.tipo == 2) { Pb e = t.sub(); while (e.proximo()) { if (e.campo == 1 && e.tipo == 0 && d == null) d = (long) (int) e.valor; else if (e.campo == 2 && e.tipo == 0 && h == null) h = e.valor; } }
                }
                if (o.atrasoS == null && o.hora == null && (d != null || h != null)) { o.atrasoS = d; o.hora = h; o.paragem = stop; }
            }
            else if (u.campo == 5 && u.tipo == 0) atrasoViagem = (long) (int) u.valor;
        }
        if (o.atrasoS == null && o.hora == null) o.atrasoS = atrasoViagem;
        return o;
    }

    // ---- viagens da autoridade por id externo (do catalogo em memoria; refeito quando o catalogo muda) ----
    static Catalogo catIdx; static Map<String, Viagem> viagemIdx = new HashMap<>();
    static synchronized Viagem viagem(Catalogo c, String aut, String ext) {
        if (catIdx != c) {
            Map<String, Viagem> m = new HashMap<>();
            for (Viagem v : c.viagens.values()) { Rota r = c.rotas.get(v.rota); if (r != null && v.ext != null) m.put(r.aut + "|" + v.ext, v); }
            viagemIdx = m; catIdx = c;
        }
        return viagemIdx.get(aut + "|" + ext);
    }
    /** INT-06, como o GravarTempoReal.atrasoPelaHora: hora prevista na paragem (hora de Lisboa) - hora do horario dessa viagem nessa paragem. */
    static Integer atrasoPelaHora(Catalogo c, String aut, Atraso a) {
        if (a.hora == null || a.paragem == null || a.viagem == null) return null;
        Viagem v = viagem(c, aut, a.viagem); if (v == null) return null;
        for (int i = 0; i < v.paragens.length; i++) {
            Paragem p = c.paragens.get(c.paragemDb.get(v.paragens[i]));
            if (p == null || !p.ext.contains(a.paragem)) continue;
            int prev = ZonedDateTime.ofInstant(Instant.ofEpochSecond(a.hora), FUSO).toLocalTime().toSecondOfDay();
            int d = prev - v.chegada[i];
            if (d > 43200) d -= 86400; else if (d < -43200) d += 86400;          // viagens que passam da meia-noite
            return Math.abs(d) > MAX_ATRASO_S ? null : d;
        }
        return null;
    }

    // o fornecimento do MAP da autoridade (o mesmo que o GravarTempoReal usa para os observados)
    static long fornecimento(Connection db, String aut) throws SQLException {
        List<String[]> a = q(db, "SELECT id FROM autoridade WHERE codigo = ?", aut);
        if (a.isEmpty()) return -1;
        String sel = "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'mapa' ORDER BY id LIMIT 1";
        List<String[]> l = q(db, sel, a.get(0)[0]);
        if (l.isEmpty()) { x(db, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, estado) VALUES (?, 'mapa', 0, 'a_atualizar')", a.get(0)[0]); l = q(db, sel, a.get(0)[0]); }
        return Long.parseLong(l.get(0)[0]);
    }
    // supervisao (FIA-03): o estado do fornecimento so muda quando a ligacao muda (o desligado pelo gestor fica desligado)
    static void estado(Connection db, String aut, long fid, String estado) throws SQLException {
        if (estado.equals(estadoDe.get(aut))) return;
        estadoDe.put(aut, estado);
        x(db, "UPDATE fornecimento SET estado = IF(estado = 'desligado', 'desligado', ?) WHERE id = ?", estado, fid);
        System.out.println("tempo real " + aut + ": " + estado);
    }

    /** Uma passagem por um feed: le, valida e grava. Devolve o resumo para /api/estado. */
    static String executar(String aut, String urlPos, String urlAtr) throws Exception {
        Catalogo c = cat; if (c == null) return aut + ": catalogo por carregar";
        long agora = Instant.now().getEpochSecond();
        List<Posicao> pos = new ArrayList<>(); List<Atraso> atr = new ArrayList<>();
        byte[] dPos;
        try { dPos = obter(urlPos); }
        catch (Exception e) { try (Connection db = ligar()) { long fid = fornecimento(db, aut); if (fid > 0) estado(db, aut, fid, "sem_ligacao"); } throw e; }
        long tsFeed = ler(dPos, true, pos, atr);
        if (urlAtr != null && !urlAtr.isBlank()) { try { ler(obter(urlAtr), false, pos, atr); } catch (Exception e) { System.out.println("tempo real " + aut + " (atrasos): " + e.getMessage()); } }
        long idade = tsFeed > 0 ? agora - tsFeed : -1;
        // atrasos por viagem (segundos; negativo = adiantado)
        Map<String, Integer> atrasoDe = new HashMap<>();
        for (Atraso a : atr) {
            if (a.viagem == null) continue;
            Integer d = a.atrasoS != null ? (Math.abs(a.atrasoS) > MAX_ATRASO_S ? null : Integer.valueOf(a.atrasoS.intValue())) : atrasoPelaHora(c, aut, a);
            if (d != null) atrasoDe.put(a.viagem, d);
        }
        // validacao das posicoes (as regras do ValidarTempoReal)
        List<Posicao> ok = new ArrayList<>(); int rej = 0;
        for (Posicao p : pos) {
            if (Double.isNaN(p.lat) || Double.isNaN(p.lon) || p.lat < 36 || p.lat > 43 || p.lon < -10 || p.lon > -6) { rej++; continue; }
            if (p.ts > 0 && agora - p.ts > MAX_IDADE_POSICAO_S) { rej++; continue; }
            if (p.veiculo == null || p.veiculo.isBlank()) { rej++; continue; }
            ok.add(p);
        }
        try (Connection db = ligar()) {
            db.setAutoCommit(false);
            long fid = fornecimento(db, aut); if (fid < 0) return aut + ": autoridade desconhecida";
            if (idade > MAX_IDADE_FEED_S) {                                  // feed parado: nao chega ao mapa (FIA-03)
                estado(db, aut, fid, "desatualizado"); db.commit();
                return aut + ": feed desatualizado (" + idade + " s)";
            }
            estado(db, aut, fid, "a_atualizar");
            Timestamp recebido = Timestamp.valueOf(LocalDateTime.ofInstant(Instant.ofEpochSecond(agora), ZoneOffset.UTC));   // em UTC, como o GravarSql.ts
            x(db, "UPDATE fornecimento SET ultima_atualizacao_valida = ? WHERE id = ?", recebido, fid);
            for (int k = 0; k < ok.size(); k += 200) {
                List<Posicao> bloco = ok.subList(k, Math.min(ok.size(), k + 200));
                StringBuilder sql = new StringBuilder("INSERT INTO veiculo_posicao(fornecimento_id, veiculo_id, rota_id_externo, viagem_id_externo, proxima_paragem_id_externo, posicao, tipo, atraso_s, atualizada_em) VALUES ");
                for (int j = 0; j < bloco.size(); j++) sql.append(j == 0 ? "" : ",").append("(?, ?, ?, ?, ?, ").append(GEO).append(", 'observado', ?, ?)");
                sql.append(" ON DUPLICATE KEY UPDATE rota_id_externo = VALUES(rota_id_externo), viagem_id_externo = VALUES(viagem_id_externo), proxima_paragem_id_externo = VALUES(proxima_paragem_id_externo), "
                    + "posicao = VALUES(posicao), tipo = 'observado', atraso_s = VALUES(atraso_s), atualizada_em = VALUES(atualizada_em)");
                try (PreparedStatement ps = db.prepareStatement(sql.toString())) {
                    int i = 1;
                    for (Posicao p : bloco) {
                        Integer d = p.viagem == null ? null : atrasoDe.get(p.viagem);
                        ps.setLong(i++, fid); ps.setString(i++, cut(p.veiculo)); ps.setString(i++, cut(p.rota)); ps.setString(i++, cut(p.viagem)); ps.setString(i++, cut(p.paragem));
                        ps.setString(i++, "POINT(" + (Math.round(p.lon * 1e6) / 1e6) + " " + (Math.round(p.lat * 1e6) / 1e6) + ")");
                        if (d == null) ps.setNull(i++, Types.INTEGER); else ps.setInt(i++, d);
                        ps.setTimestamp(i++, p.ts > 0 ? Timestamp.valueOf(LocalDateTime.ofInstant(Instant.ofEpochSecond(p.ts), ZoneOffset.UTC)) : recebido);
                    }
                    ps.executeUpdate();
                }
            }
            // o que ja nao aparece no feed fica ate 10 min com a ultima posicao (num terminal o GPS cala-se ate a proxima partida), como no GravarTempoReal
            x(db, "DELETE FROM veiculo_posicao WHERE fornecimento_id = ? AND tipo = 'observado' AND atualizada_em < ?", fid,
                Timestamp.valueOf(LocalDateTime.ofInstant(Instant.ofEpochSecond(agora - MAX_IDADE_POSICAO_S), ZoneOffset.UTC)));
            db.commit();
        }
        if (!ok.isEmpty()) fresco.put(aut, agora);
        return aut + ": " + ok.size() + " autocarros reais, " + atrasoDe.size() + " atrasos" + (rej > 0 ? ", " + rej + " rejeitados" : "") + " (feed de ha " + idade + " s)";
    }
    static String cut(String s) { return s == null ? null : s.length() > 64 ? s.substring(0, 64) : s; }
}
