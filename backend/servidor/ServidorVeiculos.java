// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote(s) (M2):  Veiculos em movimento (no: servidor de consulta)
// Papel (pattern): Layers: camada de logica (controlos)
// Objeto(s) 4SRS:  {0a.2.1.c} servico de veiculos (le {0a.2.1.d}); a ficha do veiculo ({0a.2.2.*}) foi fundida aqui
// UC folha (M2):   UC02 (2.1; 2.2 fundido)
// Requisitos:      FUN-08, FUN-09, INT-06, DES-01, FIA-03
// Decisoes:        DC5, DC7
// ----------------------------------------------------------------------------------------------------------------------
// ServidorVeiculos.java - veiculos em movimento (UC02)
// (parte do antigo ServidorConsulta.java, dividido por pacote do M2; ver docs/rastreabilidade-codigo.md)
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

class ServidorVeiculos extends ServidorBase {


    // O autocarro que acaba a viagem no terminal faz logo a seguinte (o feed so da a viagem que ele esta a acabar, no sentido contrario). Se esta paragem so e servida
    // pela viagem seguinte da mesma linha, que parte do terminal onde a atual acaba, o veiculo conta para ela: {viagem seguinte, indice da paragem, tempo (s), metros}; null se nao for o caso.
    static Object[] viagemSeguinte(Catalogo c, Viagem v, Map<Long, Integer> idx, double[] geo, int s, LocalDate d, Set<Long> usadas) {
        Paragem fin = c.paragens.get(c.paragemDb.get(v.paragens[v.paragens.length - 1])); if (fin == null) return null;
        Viagem melhor = null; Paragem ft = null;
        for (Viagem t : c.viagens.values()) {
            if (t.rota != v.rota || t == v || usadas.contains(t.id) || !idx.containsKey(t.id) || !c.ativo(t, d)) continue;
            if (t.partida[0] < s - ATRASO_MAX_S || t.partida[0] > s + 1200 || idx.get(t.id) == t.paragens.length - 1) continue;   // ate ATRASO_MAX_S depois da hora: um autocarro atrasado ainda vai fazer esta viagem
            Paragem f0 = c.paragens.get(c.paragemDb.get(t.paragens[0])); if (f0 == null || metros(fin.lat, fin.lng, f0.lat, f0.lng) > 500) continue;   // o fim de uma viagem e o inicio da seguinte podem ser paragens diferentes (ate ~500 m)
            if (melhor == null || t.partida[0] < melhor.partida[0]) { melhor = t; ft = f0; }
        }
        if (melhor == null) return null;
        double dist = metros(geo[0], geo[1], ft.lat, ft.lng);      // so se vai chegar ao terminal a tempo de fazer a viagem seguinte (no maximo ATRASO_MAX_S depois da hora)
        if (dist > 4000 || s + dist * 1.3 / 5 > melhor.partida[0] + ATRASO_MAX_S) return null;
        int i2 = idx.get(melhor.id), sai = Math.max(melhor.partida[0], s + (int) (dist * 1.3 / 5));
        double m = dist * 1.3; for (int q2 = 0; q2 < i2; q2++) m += distTroco(c, melhor, q2);
        usadas.add(melhor.id);
        return new Object[] { melhor, i2, sai + (melhor.chegada[i2] - melhor.partida[0]) - s, m };
    }
    static double distTroco(Catalogo c, Viagem v, int j) {   // metros entre a paragem j e a j+1 da viagem, pelo percurso (tracado); sem tracado, a direito
        double[][] ch = cadeia(c, v);
        if (ch != null) return Math.max(0, ch[1][j + 1] - ch[1][j]);
        Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[j])), b = c.paragens.get(c.paragemDb.get(v.paragens[j + 1]));
        return a == null || b == null ? 0 : metros(a.lat, a.lng, b.lat, b.lng);
    }
    // ---- percurso da viagem em metros: distancia acumulada ao longo do tracado e posicao de cada paragem nele (seguem a estrada, nao a reta entre paragens) ----
    static Catalogo cacheCadeiaCat; static final Map<Long, double[][]> cacheCadeia = new HashMap<>();   // viagem -> {acumulado em cada ponto do tracado, acumulado em cada paragem}; null = sem tracado utilizavel
    // o tracado (shape) da propria viagem, tal como veio do MAP; null se a viagem nao o tem (nao se juntam pedacos de outras viagens)
    static List<double[]> tracadoProprio(Catalogo c, Viagem v) {
        List<double[]> tr = v.tracado == null ? null : c.tracados.get(v.versao + "|" + v.tracado);
        return tr != null && tr.size() >= 2 ? tr : null;
    }
    static synchronized double[][] cadeia(Catalogo c, Viagem v) {
        if (cacheCadeiaCat != c) { cacheCadeia.clear(); cacheCadeiaCat = c; }
        if (cacheCadeia.containsKey(v.id)) return cacheCadeia.get(v.id);
        double[][] r = calcCadeia(c, v);
        cacheCadeia.put(v.id, r);
        return r;
    }
    static double[][] calcCadeia(Catalogo c, Viagem v) {
        List<double[]> g = tracadoProprio(c, v); int n = v.paragens.length;
        if (g == null || g.size() < 2 || n < 2) return null;     // sem tracado proprio da viagem: nao se usam geometrias de outras viagens
        double[] cum = new double[g.size()];
        for (int k = 1; k < g.size(); k++) cum[k] = cum[k - 1] + ServidorConsulta.colarDm(g.get(k - 1), g.get(k));
        double[] pos = new double[n]; int kmin = 0; double ant = 0; Paragem pa = null;
        for (int j = 0; j < n; j++) {
            Paragem p = c.paragens.get(c.paragemDb.get(v.paragens[j])); if (p == null) return null;
            double lim = j == 0 ? 2000 : metros(pa.lat, pa.lng, p.lat, p.lng) * 3 + 600;   // quanto o percurso pode andar entre duas paragens seguidas (nao salta para outra passagem da mesma estrada)
            double bd = Double.MAX_VALUE, bc = ant; int bk = kmin;
            for (int k = kmin; k < g.size() - 1; k++) {
                if (cum[k] - ant > lim) break;
                double[] pr = projSeg(g.get(k), g.get(k + 1), p.lat, p.lng);
                if (pr[0] < bd) { bd = pr[0]; bc = cum[k] + pr[1] * (cum[k + 1] - cum[k]); bk = k; }
            }
            if (bd > 150) return null;                                 // a paragem nao esta no tracado: usa o calculo antigo
            pos[j] = Math.max(bc, ant); ant = pos[j]; kmin = bk; pa = p;
        }
        return new double[][] { cum, pos };
    }
    // distancia (m) de um ponto ao segmento a-b e fracao do segmento onde cai
    static double[] projSeg(double[] a, double[] b, double lat, double lng) {
        double kx = 111320 * Math.cos(Math.toRadians(a[0])), ky = 110540;
        double ax = a[1] * kx, ay = a[0] * ky, dx = b[1] * kx - ax, dy = b[0] * ky - ay, l2 = dx * dx + dy * dy;
        double t = l2 > 0 ? Math.max(0, Math.min(1, ((lng * kx - ax) * dx + (lat * ky - ay) * dy) / l2)) : 0;
        return new double[] { Math.hypot(lng * kx - (ax + t * dx), lat * ky - (ay + t * dy)), t };
    }
    // onde o veiculo vai na viagem, seguindo o tracado: {indice da paragem de onde saiu, fracao ate a seguinte, distancia ao tracado (m)}.
    // Quando a estrada passa duas vezes perto do veiculo (ida e volta, circuitos), escolhe a passagem que o horario preve para a hora `horaS` (agora menos o atraso).
    static double[] projetaNaViagem(Catalogo c, Viagem v, double lat, double lng, int horaS) {
        double[][] ch = cadeia(c, v); List<double[]> g = ch == null ? null : tracadoProprio(c, v);
        if (ch == null || g == null) return projetaEmRetas(c, v, lat, lng);   // sem tracado: o calculo antigo (retas entre paragens)
        double[] cum = ch[0], pos = ch[1]; int n = v.paragens.length, m = g.size() - 1;
        double[] d = new double[m], tf = new double[m]; double dmin = Double.MAX_VALUE;
        for (int k = 0; k < m; k++) { double[] p = projSeg(g.get(k), g.get(k + 1), lat, lng); d[k] = p[0]; tf[k] = p[1]; if (p[0] < dmin) dmin = p[0]; }
        double esp = -1;                                                     // posicao esperada pelo horario (m ao longo do percurso)
        if (horaS >= v.partida[0] && horaS <= v.chegada[n - 1]) {
            int i = 0; while (i < n - 2 && v.chegada[i + 1] <= horaS) i++;
            int dur = v.chegada[i + 1] - v.partida[i]; double f = dur > 0 ? Math.max(0, Math.min(1, (horaS - v.partida[i]) / (double) dur)) : 0;
            esp = pos[i] + f * (pos[i + 1] - pos[i]);
        }
        int bk = -1; double bs = Double.MAX_VALUE, bcad = 0;
        for (int k = 0; k < m; k++) {
            if (d[k] > dmin + 80) continue;
            double cad = cum[k] + tf[k] * (cum[k + 1] - cum[k]);
            double sc = esp < 0 ? d[k] : Math.abs(cad - esp) + d[k] * 0.1;
            if (sc < bs) { bs = sc; bk = k; bcad = cad; }
        }
        if (bk < 0) return null;
        int jj = 0; while (jj < n - 2 && pos[jj + 1] <= bcad) jj++;
        double den = pos[jj + 1] - pos[jj], fr = den > 0 ? Math.max(0, Math.min(1, (bcad - pos[jj]) / den)) : 0;
        return new double[] { jj, fr, d[bk] };
    }
    // onde o veiculo esta na viagem: {troco j (da paragem j a j+1), fracao t desse troco, distancia do veiculo a linha em m}; null se nao der
    static double[] projetaEmRetas(Catalogo c, Viagem v, double lat, double lng) {   // calculo antigo, so quando a viagem nao tem tracado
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
        return cacheGeoViagem.computeIfAbsent(v.id, k -> (List<double[]>) ServidorConsulta.caminhoViagem(c, v).get("geo"));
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
    static final int ATRASO_MAX_S = 1800;          // 30 min: um autocarro que acaba a viagem com ate este atraso ainda e ligado a viagem seguinte (antes: sair ate 2 min depois, chegar ao terminal ate 10 min depois)
    static final int REAL_NO_PLANEADO_M = 300;     // um real a menos disto da posicao do horario de uma viagem sem real ligado e o autocarro dessa viagem
    static final int LISTA_MAX_S = 1800;            // a lista da paragem so mostra autocarros que chegam dentro de 30 min
    static final int SEM_DADOS_MAX_S = 60;          // fora de um terminal, o autocarro que deixou de aparecer no feed sai ao fim de 60 s
    static final int TERMINAL_M = 150;              // "perto de um terminal" = a menos de 150 m do primeiro ou do ultimo ponto da viagem; ai aguenta ate 10 min (GPS calado a espera da partida)
    // proxima paragem de um veiculo observado: o feed da MobiBus da o id EXTERNO da paragem. Procura-se primeiro nas paragens da propria viagem do veiculo (a linha tem
    // variantes e sentidos, e a rota so guarda as paragens de uma viagem representativa) e depois nas da linha (o mesmo id externo pode existir noutras autoridades)
    static String proxParagem(Catalogo c, Viagem v, Rota r, String ext) {
        if (ext == null) return "\u2014";
        if (v != null) for (long pdb : v.paragens) { Paragem p = c.paragens.get(c.paragemDb.get(pdb)); if (p != null && p.ext.contains(ext)) return p.nome; }
        if (r != null) for (String id : r.paragens) { Paragem p = c.paragens.get(id); if (p != null && p.ext.contains(ext)) return p.nome; }
        return "\u2014";
    }
    static boolean fantasma(Catalogo c, Viagem v, double[] geo, String idadeS) {
        if (idadeS == null || Long.parseLong(idadeS) <= SEM_DADOS_MAX_S) return false;
        if (v != null) for (int k : new int[] { 0, v.paragens.length - 1 }) { Paragem t = c.paragens.get(c.paragemDb.get(v.paragens[k])); if (t != null && metros(geo[0], geo[1], t.lat, t.lng) <= TERMINAL_M) return false; }
        return true;
    }
    static final int FIM_VIAGEM_MAX_S = 1800;   // 30 min: um autocarro que nao serve a paragem so conta (para a viagem seguinte) se a viagem atual acabar dentro deste tempo
    static double[] pontoNoTroco(Catalogo c, Viagem v, Paragem a, Paragem b, double f) {
        double[] reta = { a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f };
        List<double[]> g = geoDaViagem(c, v); if (g == null || g.size() < 2 || a == b) return reta;
        int ia = 0; double da = Double.MAX_VALUE;
        for (int k = 0; k < g.size(); k++) { double d = ServidorConsulta.colarDm(g.get(k), new double[] { a.lat, a.lng }); if (d < da) { da = d; ia = k; } }
        int ib = -1; double db = Double.MAX_VALUE;
        for (int k = ia + 1; k < g.size(); k++) { double d = ServidorConsulta.colarDm(g.get(k), new double[] { b.lat, b.lng }); if (d < db) { db = d; ib = k; } }
        if (ib <= ia || da > 150 || db > 150) return reta;
        double total = 0; for (int k = ia; k < ib; k++) total += ServidorConsulta.colarDm(g.get(k), g.get(k + 1));
        double alvo = total * Math.max(0, Math.min(1, f)), feito = 0;
        for (int k = ia; k < ib; k++) {
            double seg = ServidorConsulta.colarDm(g.get(k), g.get(k + 1));
            if (feito + seg >= alvo) { double t = seg > 0 ? (alvo - feito) / seg : 0; return ServidorConsulta.colarPonto(g.get(k), g.get(k + 1), t); }
            feito += seg;
        }
        return g.get(ib);
    }
    // UC03: ate onde ja foi cada viagem que tem autocarro em tempo real: indice da ultima paragem por onde passou (-1 = ainda no terminal, a espera de sair).
    // A melhor opcao do Destino nao conta com uma viagem cujo autocarro ja passou na paragem de entrada (ex.: veio adiantado); usa a seguinte da linha.
    // So entram os autocarros que se conseguem pôr no tracado da sua viagem (a menos de 150 m); os outros nao mudam nada.
    static Map<Long, int[]> jaPassou(Catalogo c, LocalDateTime t) {   // viagem -> {ultima paragem por onde passou (Integer.MIN_VALUE = nao se sabe), atraso (s)}
        Map<Long, int[]> out = new HashMap<>(); int s = seg(t);
        try (Connection db = ligar()) {
            List<String[]> feed = q(db, "SELECT a.codigo, vp.rota_id_externo, vp.viagem_id_externo, ST_Latitude(vp.posicao), ST_Longitude(vp.posicao), vp.tipo, vp.atraso_s, "
                    + "DATE_FORMAT(vp.atualizada_em, '%Y-%m-%dT%H:%i:%s'), TIMESTAMPDIFF(SECOND, vp.atualizada_em, NOW()) FROM veiculo_posicao vp JOIN fornecimento f ON f.id = vp.fornecimento_id "
                    + "JOIN autoridade a ON a.id = f.autoridade_id WHERE f.estado = 'a_atualizar' AND vp.atualizada_em >= NOW() - INTERVAL 10 MINUTE AND vp.viagem_id_externo IS NOT NULL");
            if (feed.isEmpty()) return out;
            Map<String, Long> rotaDe = new HashMap<>(); for (Rota x : c.rotas.values()) rotaDe.putIfAbsent(x.aut + "|" + x.ext, x.id);
            Set<String> pedidas = new HashSet<>(); for (String[] l : feed) { Long r = rotaDe.get(l[0] + "|" + l[1]); if (r != null) pedidas.add(r + "|" + l[2]); }
            Map<String, Viagem> viagemDe = new HashMap<>(); for (Viagem y : c.viagens.values()) { String k = y.rota + "|" + y.ext; if (pedidas.contains(k)) viagemDe.putIfAbsent(k, y); }
            for (String[] l : feed) {
                Long r = rotaDe.get(l[0] + "|" + l[1]); if (r == null) continue;
                Viagem v = viagemDe.get(r + "|" + l[2]); if (v == null || v.paragens.length < 2) continue;
                double[] geo = { Double.parseDouble(l[3]), Double.parseDouble(l[4]) };
                if (fantasma(c, v, geo, l[8])) continue;
                int atraso = l[6] == null ? 0 : Integer.parseInt(l[6]);
                int[] o = out.computeIfAbsent(v.id, k -> new int[] { Integer.MIN_VALUE, 0 }); o[1] = atraso;   // o atraso do feed conta mesmo sem se saber onde vai
                if ("simulado".equals(l[5]) && l[6] != null) { double[] g2 = posNoHorario(c, v, horaPosicao(l[7], s) - atraso); if (g2 != null) geo = g2; }
                double[] pr = projetaNaViagem(c, v, geo[0], geo[1], s - atraso);
                if (pr == null || pr[2] > 150) continue;
                int jj = (int) pr[0];
                Paragem p0 = c.paragens.get(c.paragemDb.get(v.paragens[0]));
                if (jj == 0 && p0 != null && metros(geo[0], geo[1], p0.lat, p0.lng) <= 150) jj = -1;   // no terminal, a espera de sair
                o[0] = Math.max(o[0], jj);
            }
        } catch (Exception e) { System.out.println("jaPassou: " + e.getMessage()); }
        return out;
    }
    // UC02: por linha desta paragem, os 3 autocarros mais proximos a chegar (observado, simulado ou, sem dados dinamicos, planeado pelo horario).
    // Com a viagem e a proxima paragem conhecidas, o tempo conta-se a partir da posicao do veiculo (e do horario dai em diante); com a viagem mas sem a proxima paragem, vem do horario (mais o atraso); sem a viagem, so se conta a distancia (a ~5 m/s) e nao se mostra tempo.
    static List<Object> proximosVeiculos(Catalogo c, Paragem pg, LocalDateTime t) { return proximosVeiculos(c, pg, t, LISTA_MAX_S); }
    // maxS: ate quantos segundos a chegar entram na lista (30 min por omissao; o «Ver o autocarro» do Destino pede ate 60 min)
    static List<Object> proximosVeiculos(Catalogo c, Paragem pg, LocalDateTime t, int maxS) {
        LocalDate d = t.toLocalDate(); int s = seg(t);
        Map<Long, Integer> idx = new HashMap<>();                                  // viagem -> posicao desta paragem nessa viagem
        for (long pdb : pg.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) idx.putIfAbsent(pa[0], (int) pa[1]);
        List<Object[]> cand = new ArrayList<>();                                   // {rota, tempo estimado (s), tipo, objeto}
        Set<Long> comDinamicos = new HashSet<>(); Set<String> comObservado = new HashSet<>(); Set<Long> seguintes = new HashSet<>();
        List<Object[]> reais = new ArrayList<>();   // {rota, id, geo, tipo, atraso_s, atualizada_em, veiculo}
        // observados e simulados: so de fornecimentos a atualizar e com posicao de ha menos de 10 min (FUN-09, UC02 A1)
        try (Connection db = ligar()) {
            List<String[]> feed = q(db, "SELECT a.codigo, vp.veiculo_id, vp.rota_id_externo, vp.viagem_id_externo, vp.proxima_paragem_id_externo, ST_Latitude(vp.posicao), ST_Longitude(vp.posicao), "
                    + "vp.tipo, vp.atraso_s, DATE_FORMAT(vp.atualizada_em, '%Y-%m-%dT%H:%i:%s'), TIMESTAMPDIFF(SECOND, vp.atualizada_em, NOW()) FROM veiculo_posicao vp JOIN fornecimento f ON f.id = vp.fornecimento_id JOIN autoridade a ON a.id = f.autoridade_id "
                    + "WHERE f.estado = 'a_atualizar' AND vp.atualizada_em >= NOW() - INTERVAL 10 MINUTE");
            // viagens que o feed ja da a algum autocarro: nao se ligam a outro como "viagem seguinte" (com a janela de atraso maior, evita trocas)
            for (String[] l : feed) for (Rota x : c.rotas.values()) if (x.aut.equals(l[0]) && x.ext.equals(l[2])) { for (Viagem y : c.viagens.values()) if (y.rota == x.id && y.ext.equals(l[3])) { seguintes.add(y.id); break; } break; }
            for (String[] l : feed) {
                Rota r = null; for (Rota x : c.rotas.values()) if (x.aut.equals(l[0]) && x.ext.equals(l[2])) { r = x; break; }
                if (r == null || !pg.rotas.contains(r.id)) continue;
                double[] geo = { Double.parseDouble(l[5]), Double.parseDouble(l[6]) }; double m = metros(geo[0], geo[1], pg.lat, pg.lng);
                Viagem v = null; for (Viagem x : c.viagens.values()) if (x.rota == r.id && x.ext.equals(l[3])) { v = x; break; }
                if (fantasma(c, v, geo, l[10])) continue;                  // deixou de aparecer no feed e nao esta num terminal
                reais.add(new Object[] { r.id, "o" + l[0] + ":" + l[1], geo, l[7], l[8], l[9], l[1] });   // todos os reais da linha (para os planeados, abaixo)
                if (v != null && "simulado".equals(l[7]) && l[8] != null) {                                 // gateway simulado: posicao do horario (menos o atraso) sobre o tracado
                    double[] g2 = posNoHorario(c, v, horaPosicao(l[9], s) - Integer.parseInt(l[8])); if (g2 != null) { geo = g2; m = metros(geo[0], geo[1], pg.lat, pg.lng); }
                }
                Integer eta = null; String sentido = "\u2014";
                if (v != null) {
                    comObservado.add(v.ext); sentido = c.destino(v);
                    Integer i = idx.get(v.id); Integer eTerm = null;
                    if (i == null) {   // a viagem nao serve esta paragem: talvez o veiculo esteja a acabar no terminal e va fazer a viagem seguinte, que a serve
                        int atr0 = l[8] == null ? 0 : Integer.parseInt(l[8]);
                        if (v.chegada[v.paragens.length - 1] - s + atr0 > FIM_VIAGEM_MAX_S) continue;   // so conta se a viagem acaba dentro de FIM_VIAGEM_MAX_S; senao o autocarro vai noutro sentido e nao vem para esta paragem
                        Object[] nx = viagemSeguinte(c, v, idx, geo, s, d, seguintes); if (nx == null) continue;
                        v = (Viagem) nx[0]; i = (Integer) nx[1]; eTerm = (Integer) nx[2]; m = (Double) nx[3]; sentido = c.destino(v);   // a viagem seguinte so fica "com real" se o candidato entrar (abaixo)
                    }
                    if (i == v.paragens.length - 1) {   // a viagem acaba nesta paragem: se aqui comeca a viagem seguinte da linha, o autocarro vai partir daqui
                        Object[] nx = viagemSeguinte(c, v, idx, geo, s, d, seguintes); if (nx == null) continue;
                        v = (Viagem) nx[0]; i = (Integer) nx[1]; eTerm = (Integer) nx[2]; m = (Double) nx[3]; sentido = c.destino(v);   // a viagem seguinte so fica "com real" se o candidato entrar (abaixo)
                        if (i == v.paragens.length - 1) continue;
                    }
                    int k = -1; if (l[4] != null) for (int j = 0; j < v.paragens.length; j++) if (l[4].equals(String.valueOf(v.paragens[j]))) { k = j; break; }
                    if (eTerm == null && k >= 0 && i < k) continue;                                      // ja passou por esta paragem (na viagem seguinte, a proxima paragem do feed e da viagem anterior: nao conta)
                    int atraso = l[8] == null ? 0 : Integer.parseInt(l[8]);
                    int e = eTerm != null ? eTerm : v.chegada[i] - s + atraso;
                    // posicao real do veiculo ao longo da viagem: o tempo e a distancia contam-se pelo percurso ate esta paragem; se ja a passou ou chegou a beira dela, sai da lista
                    double[] pr = eTerm != null ? null : projetaNaViagem(c, v, geo[0], geo[1], s - atraso);
                    if (pr != null && pr[2] <= 150) {
                        int jj = (int) pr[0]; double tt = pr[1];
                        Paragem p0 = c.paragens.get(c.paragemDb.get(v.paragens[0]));
                        double m0 = i == 0 ? m : p0 == null ? Double.MAX_VALUE : metros(geo[0], geo[1], p0.lat, p0.lng);
                        boolean aEsperar = jj == 0 && m0 <= 150;                   // no terminal, a espera de sair: ainda nao passou pela paragem de partida (qualquer que seja a paragem pedida)
                        if (jj >= i && !aEsperar) continue;                        // ja passou por esta paragem
                        double resta = aEsperar ? (i == 0 ? m : m0) : (1 - tt) * distTroco(c, v, jj);
                        for (int q2 = aEsperar ? 0 : jj + 1; q2 < i; q2++) resta += distTroco(c, v, q2);
                        if (resta < 30 && !aEsperar) continue;                     // chegou a beira da paragem
                        int dur = v.chegada[jj + 1] - v.partida[jj];
                        e = aEsperar ? Math.max(0, v.partida[0] - s + atraso) + (v.chegada[i] - v.partida[0]) : (int) Math.round((1 - tt) * dur + (v.chegada[i] - v.chegada[jj + 1]));
                        m = resta;                                                 // distancia pelo percurso, a mesma que da o tempo
                    }
                    if (k < 0 && e < -60) continue;                                                      // sem proxima paragem: se pelo horario ja devia ter passado, ignora
                    eta = Math.max(0, e);
                }
                int chave = eta != null ? eta : (int) (m / 5);
                String prox = proxParagem(c, v, r, l[4]);
                if (v != null && "simulado".equals(l[7]) && l[8] != null) { String pn = proximaNoHorario(c, v, horaPosicao(l[9], s) - Integer.parseInt(l[8])); if (pn != null) prox = pn; }
                comDinamicos.add(r.id); if (v != null) comObservado.add(v.ext);   // so agora: se o candidato fosse descartado, o planeado desta viagem tinha de continuar a aparecer
                cand.add(new Object[] { r.id, chave, l[7], obj("route", "r" + r.id, "id", "o" + l[0] + ":" + l[1], "type", l[7], "etaMin", eta == null ? null : (int) Math.ceil(eta / 60.0),
                    "meters", Math.round(m / 10) * 10, "headsign", sentido, "geo", geo,
                    "delay", l[8] == null ? null : Math.round(Integer.parseInt(l[8]) / 60.0), "nextStop", prox, "updated", l[9], "vehicle", l[1]) });
            }
        } catch (SQLException e) { System.out.println("proximosVeiculos: " + e.getMessage()); }
        // planeados (posicao calculada do horario, atualizada de 15 em 15 s como o feed real), so nas linhas que nao tem nenhum veiculo com dados dinamicos
        final int sq = s - s % 15;   // a posicao simulada muda ao ritmo do feed real (15 s), nao a cada segundo
        // numa linha com veiculos reais, uma viagem sem nenhum veiculo real ligado (o operador nao o envia) tambem aparece, pelo horario, se chegar
        // ANTES do primeiro real (ex.: a partida das 15:04 sem autocarro no feed, com o real seguinte so para a das 15:24); depois do primeiro real, nao
        Map<Long, Integer> primeiroReal = new HashMap<>();
        Set<String> usadosReais = new HashSet<>(), listados = new HashSet<>();   // reais ja ligados a esta paragem (nao se usam duas vezes)
        for (Object[] x : cand) listados.add(String.valueOf(mapa(x[3]).get("id")));
        for (Object[] x : cand) if (!"planeado".equals(x[2])) primeiroReal.merge((Long) x[0], (Integer) x[1], Math::min);
        for (Viagem v : c.viagens.values()) {
            if (!VEICULOS_PLANEADOS || !pg.rotas.contains(v.rota) || comObservado.contains(v.ext)) continue;
            Integer i = idx.get(v.id); if (i == null) continue;
            int n = v.paragens.length; if (i == n - 1) continue;
            if (sq > v.chegada[n - 1] || !c.ativo(v, d)) continue;
            // viagem que ainda nao arrancou: conta se arranca dentro de LISTA_MAX_S (o autocarro fica no inicio da viagem, a espera);
            // assim, quando nao ha nenhum autocarro a caminho, aparece o da proxima partida (pelo horario), e nao "nenhum"
            boolean noInicio = sq < v.partida[0];
            if (noInicio && v.partida[0] - sq > maxS) continue;
            int j = 0; if (!noInicio) while (j < n - 1 && v.chegada[j + 1] <= sq) j++;
            int eta; if (i > j) eta = v.chegada[i] - sq; else if (i == j && sq <= v.partida[j]) eta = v.partida[j] - sq; else continue;      // ainda vai chegar (ou partir) desta paragem
            Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[j])), b = c.paragens.get(c.paragemDb.get(v.paragens[Math.min(j + 1, n - 1)]));
            double f = 0; int dur = v.chegada[Math.min(j + 1, n - 1)] - v.partida[j];
            if (sq > v.partida[j] && dur > 0) f = Math.min(1, (sq - v.partida[j]) / (double) dur);
            double[] geo = pontoNoTroco(c, v, a, b, f);   // sobre o tracado da viagem (pelas estradas), nao a direito
            Integer real = primeiroReal.get(v.rota); if (real != null && eta >= real) continue;   // ha um real que chega antes: o planeado nao acrescenta nada
            // Um autocarro real da mesma linha a menos de REAL_NO_PLANEADO_M de onde o horario poe esta viagem e o autocarro dela: o feed do operador
            // ainda o da na viagem anterior (outro sentido). Mostra-se o real (tempo real), com o sentido e o tempo ate aqui desta viagem.
            Object[] perto = null; double dp = REAL_NO_PLANEADO_M;
            for (Object[] x : reais) { if ((long) x[0] != v.rota || usadosReais.contains((String) x[1]) || listados.contains((String) x[1])) continue; double[] gx = (double[]) x[2]; double dd = metros(gx[0], gx[1], geo[0], geo[1]); if (dd < dp) { dp = dd; perto = x; } }
            if (perto != null) {
                usadosReais.add((String) perto[1]); double[] gx = (double[]) perto[2];
                cand.add(new Object[] { v.rota, eta, (String) perto[3], obj("route", "r" + v.rota, "id", perto[1], "type", perto[3], "etaMin", (int) Math.ceil(eta / 60.0),
                    "meters", Math.round(metros(gx[0], gx[1], pg.lat, pg.lng) / 10) * 10, "headsign", c.destino(v), "geo", gx,
                    "delay", perto[4] == null ? null : Math.round(Integer.parseInt((String) perto[4]) / 60.0), "nextStop", j + 1 < n ? b.nome : a.nome, "updated", perto[5], "vehicle", perto[6]) });
                continue;
            }
            cand.add(new Object[] { v.rota, eta, "planeado", obj("route", "r" + v.rota, "id", "v" + v.id, "type", "planeado", "etaMin", (int) Math.ceil(eta / 60.0),
                "meters", Math.round(metros(geo[0], geo[1], pg.lat, pg.lng) / 10) * 10, "headsign", c.destino(v), "geo", geo,
                "delay", null, "nextStop", j + 1 < n ? b.nome : a.nome, "updated", null, "vehicle", null) });
        }
        // por linha ficam os 3 reais que chegam primeiro; sem nenhum real, so o planeado que chega primeiro
        cand.sort(Comparator.comparingInt((Object[] x) -> (int) Math.ceil(((int) x[1]) / 60.0)).thenComparingDouble(x -> ((Number) mapa(x[3]).get("meters")).doubleValue()));   // pelo minuto que o painel mostra e, no mesmo minuto, pela distancia pelo percurso
        Map<Long, Integer> porLinha = new HashMap<>(); List<Object> out = new ArrayList<>();
        for (Object[] x : cand) { if ((int) x[1] > maxS) continue; long r = (long) x[0]; int n = porLinha.merge(r, 1, Integer::sum); if (n <= (comDinamicos.contains(r) ? 3 : 1)) out.add(x[3]); }
        return out;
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
                    + "vp.tipo, vp.atraso_s, DATE_FORMAT(vp.atualizada_em, '%Y-%m-%dT%H:%i:%s'), TIMESTAMPDIFF(SECOND, vp.atualizada_em, NOW()) FROM veiculo_posicao vp JOIN fornecimento f ON f.id = vp.fornecimento_id "
                    + "JOIN autoridade a ON a.id = f.autoridade_id WHERE f.estado = 'a_atualizar' AND vp.atualizada_em >= NOW() - INTERVAL 10 MINUTE")) {
                Rota r = null; for (Rota x : c.rotas.values()) if (x.aut.equals(l[0]) && x.ext.equals(l[2])) { r = x; break; }
                if (r == null || !rotas.contains(r.id)) continue;
                Viagem v0 = null; for (Viagem x : c.viagens.values()) if (x.rota == r.id && x.ext.equals(l[3])) { v0 = x; break; }
                if (fantasma(c, v0, new double[] { Double.parseDouble(l[5]), Double.parseDouble(l[6]) }, l[10])) continue;
                String sentido = "\u2014"; Viagem vv = null; for (Viagem v : c.viagens.values()) if (v.rota == r.id && v.ext.equals(l[3])) { sentido = c.destino(v); comObservado.add(v.ext); vv = v; break; }
                double[] posV = { Double.parseDouble(l[5]), Double.parseDouble(l[6]) };
                if (vv != null && "simulado".equals(l[7]) && l[8] != null) { double[] g2 = posNoHorario(c, vv, horaPosicao(l[9], s) - Integer.parseInt(l[8])); if (g2 != null) posV = g2; }   // gateway simulado: sobre o tracado
                String prox = proxParagem(c, vv, r, l[4]);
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

}
