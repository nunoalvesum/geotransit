// ---- RASTREABILIDADE (M2) -----------------------------------------------------------------------------------------
// Pacote(s) (M2):  nenhum (acrescento do prototipo)
// Papel (pattern): Servico lateral: avisos Web Push sobre o estado dos fornecimentos
// Objeto(s) 4SRS:  nenhum no 4SRS
// UC folha (M2):   nenhum (liga-se ao UC05 pelos avisos de estado)
// Requisitos:      nenhum do M2
// Decisoes:        nenhuma
// Nota:            a decidir: acrescentar ao M2 ou assumir como acrescento do prototipo (05_notificacoes.sql, /api/push/*)
// ----------------------------------------------------------------------------------------------------------------------
// ServidorPush.java - notificacoes push (extra, nao consta do M2)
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

class ServidorPush extends ServidorBase {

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
            // sem cabeçalho Topic: a Apple recusa-o (400 BadWebPushTopic); o aviso antigo é substituído pela «tag» da notificação
            HttpResponse<String> r = ServidorGestao.HTTP.send(rb.build(), HttpResponse.BodyHandlers.ofString());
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
        // atras da Vercel (o site reencaminha /api para aqui) o Host e o do Render; o do site vem em X-Forwarded-Host
        String origem = ex.getRequestHeaders().getFirst("Origin"), fwd = ex.getRequestHeaders().getFirst("X-Forwarded-Host"), host = ex.getRequestHeaders().getFirst("Host");
        if (fwd != null && !fwd.isBlank()) host = fwd.split(",")[0].trim();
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
            return obj("ok", c >= 200 && c < 300, "codigo", c, "motivo", Push.ULTIMO_MOTIVO.get(), "morta", c == 403 || c == 404 || c == 410 || (c == 400 && Set.of("VapidPkHashMismatch", "BadDeviceToken", "BadJwtToken").contains(Push.ULTIMO_MOTIVO.get())));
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
        // «Avisar-me deste autocarro»: regras dos avisos
        ServidorAvisoAutocarro.Seguimento g = new ServidorAvisoAutocarro.Seguimento();
        g.endpoint = "https://x"; g.paragem = "p1"; g.veiculo = "o1"; g.linha = "2"; g.sentido = "Centro"; g.nomeParagem = "Hospital"; g.atrasoAvisado = 0L;
        java.util.function.Function<List<String[]>, String> tit = l -> l.isEmpty() ? "" : String.join(" + ", l.stream().map(a -> a[0]).toList());
        long t0 = 1_000_000L;
        ver.accept("autocarro: a horas e longe nao avisa", tit.apply(ServidorAvisoAutocarro.regras(g, obj("delay", 0L, "etaMin", 9), t0)).isEmpty());
        ver.accept("autocarro: 2 min de atraso avisa", tit.apply(ServidorAvisoAutocarro.regras(g, obj("delay", 2L, "etaMin", 8), t0)).equals("Autocarro 2 atrasado"));
        ver.accept("autocarro: atraso igual nao repete", tit.apply(ServidorAvisoAutocarro.regras(g, obj("delay", 3L, "etaMin", 7), t0)).isEmpty());
        ver.accept("autocarro: atraso cresce 2 min avisa outra vez", tit.apply(ServidorAvisoAutocarro.regras(g, obj("delay", 4L, "etaMin", 6), t0)).equals("Autocarro 2 atrasado"));
        ver.accept("autocarro: recupera o atraso", tit.apply(ServidorAvisoAutocarro.regras(g, obj("delay", 0L, "etaMin", 5), t0)).equals("Autocarro 2 a horas"));
        ver.accept("autocarro: adiantado", tit.apply(ServidorAvisoAutocarro.regras(g, obj("delay", -1L, "etaMin", 4), t0)).equals("Autocarro 2 adiantado"));
        ver.accept("autocarro: a chegar (2 min)", tit.apply(ServidorAvisoAutocarro.regras(g, obj("delay", -1L, "etaMin", 2), t0)).equals("Autocarro 2 a chegar"));
        ver.accept("autocarro: a chegar so uma vez", tit.apply(ServidorAvisoAutocarro.regras(g, obj("delay", -1L, "etaMin", 1), t0)).isEmpty());
        ver.accept("autocarro: sai da lista depois de a chegar = chegou", tit.apply(ServidorAvisoAutocarro.regras(g, null, t0)).equals("Autocarro 2 chegou"));
        ServidorAvisoAutocarro.Seguimento h = new ServidorAvisoAutocarro.Seguimento();
        h.endpoint = "https://y"; h.paragem = "p1"; h.veiculo = "v9"; h.linha = "5"; h.sentido = ""; h.nomeParagem = "Sé"; h.visto = t0;
        ver.accept("autocarro planeado: sem atraso so avisa a chegar", tit.apply(ServidorAvisoAutocarro.regras(h, obj("delay", null, "etaMin", 1), t0)).equals("Autocarro 5 a chegar"));
        h.perto = false; h.avisouAChegar = false;
        ver.accept("autocarro: some longe da paragem por pouco tempo nao avisa", tit.apply(ServidorAvisoAutocarro.regras(h, null, t0 + 60_000)).isEmpty());
        ver.accept("autocarro: some mais de 3 min = sem noticias", tit.apply(ServidorAvisoAutocarro.regras(h, null, t0 + 200_000)).equals("Sem notícias do autocarro 5"));
        ServidorAvisoAutocarro.Seguimento sgA = new ServidorAvisoAutocarro.Seguimento();
        sgA.endpoint = "https://z"; sgA.paragem = "p7"; sgA.veiculo = "o7"; sgA.linha = "7"; sgA.sentido = ""; sgA.nomeParagem = "Sé"; sgA.atrasoAvisado = 0L; sgA.visto = t0;
        ver.accept("autocarro: a caminho de outra paragem nao avisa", tit.apply(ServidorAvisoAutocarro.regras(sgA, obj("delay", 0L, "etaMin", 6, "nextStop", "Arcada"), t0)).isEmpty());
        ver.accept("autocarro: passa a paragem anterior avisa", tit.apply(ServidorAvisoAutocarro.regras(sgA, obj("delay", 0L, "etaMin", 3, "nextStop", "Sé"), t0)).equals("Autocarro 7 na paragem anterior"));
        ver.accept("autocarro: paragem anterior so uma vez", tit.apply(ServidorAvisoAutocarro.regras(sgA, obj("delay", 0L, "etaMin", 3, "nextStop", "Sé"), t0)).isEmpty());
        ver.accept("autocarro: depois da anterior, a chegar continua a avisar", tit.apply(ServidorAvisoAutocarro.regras(sgA, obj("delay", 0L, "etaMin", 2, "nextStop", "Sé"), t0)).equals("Autocarro 7 a chegar"));
        ServidorAvisoAutocarro.Seguimento sgB = new ServidorAvisoAutocarro.Seguimento();
        sgB.endpoint = "https://w"; sgB.paragem = "p8"; sgB.veiculo = "o8"; sgB.linha = "8"; sgB.sentido = ""; sgB.nomeParagem = "Sé"; sgB.atrasoAvisado = 0L; sgB.visto = t0;
        ver.accept("autocarro: ja vem para a sua paragem quando comeca a seguir nao avisa a anterior", tit.apply(ServidorAvisoAutocarro.regras(sgB, obj("delay", 0L, "etaMin", 4, "nextStop", "Sé"), t0)).isEmpty());
        ver.accept("simulador: atraso igual ao do GatewaySimulado (deterministico, passos de 15 s)", ServidorSimulador.atrasoS("V123", 1_800_000_000L) == ServidorSimulador.atrasoS("V123", 1_800_000_000L) && ServidorSimulador.atrasoS("V123", 1_800_000_000L) % 15 == 0);
        System.out.println(falhas.isEmpty() ? "TUDO CERTO." : falhas.size() + " FALHA(S).");
        System.exit(falhas.isEmpty() ? 0 : 1);
    }


}
