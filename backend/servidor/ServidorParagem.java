// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote(s) (M2):  Paragem de entrada (no: servidor de consulta)
// Papel (pattern): Layers: camada de logica (controlos)
// Objeto(s) 4SRS:  {0a.3.1.c} servico de localizacao, {0a.3.2.c} servico da paragem de entrada (usa {0a.2.1.c}: posicao e atraso dos veiculos, por ServidorVeiculos.jaPassou)
// UC folha (M2):   UC03 (3.1, 3.2)
// Requisitos:      FUN-12, CON-06, DES-03
// Decisoes:        DC10
// Nota:            percurso a pe (OSRM/Valhalla) e bilhete nao constam do M2
// ----------------------------------------------------------------------------------------------------------------------
// ServidorParagem.java - paragem de entrada (UC03)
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

class ServidorParagem extends ServidorBase {


    // percurso a pé pelas ruas (OpenStreetMap, perfil a pé); null se o serviço não responder (então usa-se a estimativa em linha reta x 1,3)
    // caminho a pe pelas ruas: primeiro o OSRM (perfil a pe do OpenStreetMap); se nao responder, o Valhalla (tambem do OpenStreetMap, perfil peao).
    // Se o OSRM falhar, durante 2 min vai-se logo ao Valhalla (para a pesquisa nao ficar a espera). Nada fica guardado (CON-06).
    static volatile long osrmFalhou = 0;
    static Map<String, Object> andarReal(double la1, double ln1, double la2, double ln2) {
        double reta = metros(la1, ln1, la2, ln2);
        if (System.currentTimeMillis() - osrmFalhou > 120_000) {
            Map<String, Object> r = andarOsrm(la1, ln1, la2, ln2);
            if (r != null && !rodeio(r, reta)) return r;
            if (r == null) osrmFalhou = System.currentTimeMillis();
        }
        Map<String, Object> v = andarValhalla(la1, ln1, la2, ln2);
        return v != null && !rodeio(v, reta) ? v : null;   // null: usa-se a estimativa em linha reta x 1,3
    }
    // Caminho a pe absurdo: mais de 3 vezes a linha reta e mais 400 m (ex.: a paragem "Hospital" ate a entrada do Hospital de Braga dava 1,8 km
    // a contornar o recinto, que no OpenStreetMap nao tem passagem). Nesse caso nao se usa: fica a estimativa em linha reta.
    static boolean rodeio(Map<String, Object> r, double reta) {
        Object m = r.get("m"); if (!(m instanceof Number)) return false;
        double d = ((Number) m).doubleValue();
        return d > 3 * reta && d - reta > 400;
    }
    // distancias a pe da origem a varias paragens num so pedido (OSRM "table"): uma ida em vez de uma por paragem. null = o servico falhou (usa-se andarReal um a um)
    static double[] andarTabela(double la, double ln, List<Paragem> ps) {
        if (System.currentTimeMillis() - osrmFalhou <= 120_000) return null;
        try {
            StringBuilder u = new StringBuilder(String.format(Locale.ROOT, "https://routing.openstreetmap.de/routed-foot/table/v1/foot/%.6f,%.6f", ln, la));
            StringBuilder dst = new StringBuilder();
            for (int i = 0; i < ps.size(); i++) { u.append(String.format(Locale.ROOT, ";%.6f,%.6f", ps.get(i).lng, ps.get(i).lat)); dst.append(i == 0 ? "" : ";").append(i + 1); }
            u.append("?sources=0&destinations=").append(dst).append("&annotations=distance");
            HttpResponse<String> r = ServidorGestao.HTTP.send(HttpRequest.newBuilder(URI.create(u.toString())).timeout(Duration.ofSeconds(5))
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
            HttpResponse<String> r = ServidorGestao.HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(5))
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
            HttpResponse<String> r = ServidorGestao.HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(5))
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
            o.put("_c", am / 1.3 + ((Number) o.get("espera")).doubleValue() + ((Number) o.get("busSecs")).doubleValue() + bm / 1.3); out.add(o);   // hora de chegada ao destino
        }
        out.sort(Comparator.comparingDouble(o -> (Double) o.get("_c"))); for (Map<String, Object> o : out) o.remove("_c");
        return out;
    }
    // Ir a pe em vez do autocarro: se o tempo total de autocarro (a pe ate a paragem + espera + viagem + a pe ate ao destino) nao poupar
    // pelo menos A_PE_GANHO_MIN_S em relacao a ir so a pe, a melhor opcao passa a ser ir a pe. Devolve {secs, meters, geo} ou null.
    static final int A_PE_GANHO_MIN_S = 180;   // 3 min
    static final int A_PE_MAX_S = 1200;        // 20 min (~1,5 km): mais do que isto a pe nao e sugerido como melhor opcao
    static Map<String, Object> aPeCompensa(Map<String, Object> mb, double[] og, double[] dest, double diretoEst) {
        Number wi = (Number) mb.get("walkInSecs"), wo = (Number) mb.get("walkOutSecs"), bs = (Number) mb.get("busSecs"), es = (Number) mb.get("espera");
        if (wi == null || wo == null || bs == null || es == null) return null;
        double autocarro = wi.doubleValue() + es.doubleValue() + bs.doubleValue() + wo.doubleValue();
        double pe = diretoEst / 1.3, metros = diretoEst; Object geo = null;
        if (pe - autocarro >= A_PE_GANHO_MIN_S) return null;   // pela estimativa o autocarro poupa claramente: nao se pede o caminho a pe
        Map<String, Object> r = andarReal(og[0], og[1], dest[0], dest[1]);
        if (r != null) { pe = (Double) r.get("s"); metros = (Double) r.get("m"); geo = r.get("geo"); }
        if (pe - autocarro >= A_PE_GANHO_MIN_S) return null;
        if (pe > A_PE_MAX_S) return null;   // a pe ha mais de 20 min: nao se sugere ir a pe, mesmo que o autocarro demore o mesmo
        return obj("secs", Math.round(pe), "meters", Math.round(metros / 10) * 10, "geo", geo, "busTotalSecs", Math.round(autocarro));
    }
    // Paragem de saida: de todas as paragens da viagem depois da entrada (i) que ficam na zona do destino, a que leva mais cedo ao destino
    // (hora de chegada do autocarro + o que falta a pe). Antes era a primeira da zona: se a linha continuava e passava mais perto do destino,
    // mandava sair antes e andar mais. -1 se nenhuma serve.
    static int melhorSaida(Catalogo c, Viagem v, int i, Set<Long> destinos, double[] g) {
        int melhor = -1; double tMelhor = Double.MAX_VALUE;
        for (int k = i + 1; k < v.paragens.length; k++) {
            if (!destinos.contains(v.paragens[k])) continue;
            Paragem pd = c.paragens.get(c.paragemDb.get(v.paragens[k]));
            double t = v.chegada[k] + (pd == null ? 0 : metros(g[0], g[1], pd.lat, pd.lng) * RODEIO_A_PE / 1.3);
            if (t < tMelhor) { tMelhor = t; melhor = k; }
        }
        return melhor;
    }
    // Destino com origem: paragens de entrada consideradas. Antes era so a mais perto a pe (+25 m): uma linha melhor numa paragem um pouco mais
    // longe nunca era comparada (ex.: o 87 na Antonio Macedo). Agora entram as que servem o destino ate ENTRADA_FOLGA_M a pe mais longe do que a
    // mais perto (no maximo ENTRADAS_MAX); ganha a que poe no destino mais cedo (a pe + espera + autocarro + a pe), como diz o UC03.
    // tempo real na melhor opcao (UC03): atraso da viagem (s) e se o autocarro ja passou pela paragem i
    // Um atraso (ou adiantamento) de 30 min ou mais quase sempre e um autocarro com a viagem errada no feed do operador (ex.: a TUB a dar a viagem
    // de ha uma hora): nao se usa, nem o atraso nem o «ja passou» dessa viagem; a opcao fica com o horario. O mesmo limite de ATRASO_MAX_S do UC02.
    static boolean confiavel(int[] o) { return o != null && Math.abs(o[1]) < ServidorVeiculos.ATRASO_MAX_S; }
    static int atrasoReal(Map<Long, int[]> real, Viagem v) { int[] o = real.get(v.id); return confiavel(o) ? o[1] : 0; }
    static boolean jaPassou(Map<Long, int[]> real, Viagem v, int i) { int[] o = real.get(v.id); return confiavel(o) && o[0] >= i; }
    static final int ENTRADAS_MAX = 8;
    static final double ENTRADA_FOLGA_M = 300;
    static final double RODEIO_A_PE = 1.3;   // a pé não se vai em linha reta: a distância real pelas ruas é, em média, ~30 % maior do que a reta
    // UC03: a partir da posição, a paragem onde entrar numa rota direta para o destino (entrada antes do destino, no sentido da viagem)
    // caminho a pe, pelas ruas, entre dois pontos (UC03): para as outras opcoes da lista, que so trazem a estimativa em linha reta (o da melhor opcao vem no perto)
    static Map<String, Object> caminho(Map<String, String> p) {
        double la1 = Double.parseDouble(p.get("la1")), ln1 = Double.parseDouble(p.get("ln1")), la2 = Double.parseDouble(p.get("la2")), ln2 = Double.parseDouble(p.get("ln2"));
        Map<String, Object> r = andarReal(la1, ln1, la2, ln2);
        if (r == null) return obj("none", true);
        return obj("geo", r.get("geo"), "secs", Math.round((Double) r.get("s")), "meters", Math.round((Double) r.get("m") / 10) * 10);
    }
    static Map<String, Object> perto(Map<String, String> p) {
        Catalogo c = cat; Map<String, Object> lugar = ServidorConsulta.noPonto(ServidorConsulta.lugar(c, p.get("q"), p.get("regiao")), p);
        if (lugar == null) return obj("notFound", true);
        double lat = Double.parseDouble(p.get("lat")), lng = Double.parseDouble(p.get("lng"));
        double[] g = ServidorConsulta.geo(lugar); LocalDateTime t = agora(p); LocalDate d = t.toLocalDate(); int s = seg(t);
        double r0 = ServidorConsulta.raio(lugar);
        Map<Long, int[]> real = p.get("hora") == null ? ServidorVeiculos.jaPassou(c, t) : Map.of();   // tempo real (so com a hora de agora): por viagem, ate onde o autocarro ja foi e o atraso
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
                        j = melhorSaida(c, v, i, destinos, g);
                        if (j < 0 || !(c.ativo(v, d) && v.partida[i] + atrasoReal(real, v) >= s + a0 / 1.3) || jaPassou(real, v, i)) continue;   // hora com o atraso do tempo real; o autocarro desta viagem ainda nao passou por esta paragem
                        Paragem pd0 = c.paragens.get(c.paragemDb.get(v.paragens[j]));
                        if (a0 + (pd0 == null ? 0 : metros(g[0], g[1], pd0.lat, pd0.lng) * RODEIO_A_PE) >= direto) continue;
                        ok = true; break busca;
                    }
                    if (ok) { viaveis.add(e); if (viaveis.size() >= ENTRADAS_MAX) break; }   // as mais perto em linha reta que servem
                }
                Map<Paragem, Double> reais = new HashMap<>(); double minReal = Double.MAX_VALUE;
                double[] tab = viaveis.isEmpty() ? null : andarTabela(lat, lng, viaveis);   // todas as distancias num so pedido
                for (int vi = 0; vi < viaveis.size(); vi++) {   // se a tabela falhar, um pedido de cada vez; se o servico de rotas falhar, fica a estimativa
                    Paragem e = viaveis.get(vi); double m;
                    if (tab != null) m = tab[vi];
                    else { Map<String, Object> r = andarReal(lat, lng, e.lat, e.lng); m = r != null ? (Double) r.get("m") : metros(lat, lng, e.lat, e.lng) * RODEIO_A_PE; }
                    reais.put(e, m); minReal = Math.min(minReal, m);
                }
                for (Paragem e : viaveis) if (reais.get(e) <= minReal + ENTRADA_FOLGA_M) pe.put(e, reais.get(e));   // varias paragens perto: cada linha fica com a sua melhor (o andar a mais conta no custo)
            }
            for (Paragem e : entradas) {
                if (comOrigem && !pe.isEmpty() && !pe.containsKey(e)) continue;   // so a paragem mais perto a pe (e as quase iguais)
                double andar = pe.containsKey(e) ? pe.get(e) : metros(lat, lng, e.lat, e.lng) * RODEIO_A_PE;   // a pé não se vai em linha reta
                for (long pdb : e.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) {
                    Viagem v = c.viagens.get(pa[0]); int i = (int) pa[1]; int j = -1;
                    j = melhorSaida(c, v, i, destinos, g);
                    if (j < 0) continue;
                    int atr = atrasoReal(real, v), sai = v.partida[i] + atr;   // tempo real: a hora a que o autocarro passa mesmo (horario + atraso; adiantado = negativo)
                    boolean hoje = c.ativo(v, d) && sai >= s + andar / 1.3 && !jaPassou(real, v, i);   // so conta o autocarro se der tempo de chegar a paragem a pe e se ainda nao passou por ela (tempo real)
                    if (!hoje && p.get("hoje") != null) continue;   // a melhor opção do Destino só tem viagens que ainda partem hoje
                    double espera = hoje ? (sai - s - andar / 1.3) : 4 * 3600;   // sem partida hoje: fica atras das que tem
                    Paragem pd = c.paragens.get(c.paragemDb.get(v.paragens[j]));
                    double depois = pd == null ? 0 : metros(g[0], g[1], pd.lat, pd.lng) * RODEIO_A_PE;
                    if (p.get("hoje") != null && andar + depois >= direto) continue;   // se a pé até ao destino é menos do que andar até à paragem e da saída ao destino, o autocarro não compensa
                    if (hoje) partidas.computeIfAbsent(v.rota + "|" + e.id, k -> new TreeSet<>()).add(sai);
                    double custo = andar / 1.3 + espera + (v.chegada[j] - v.partida[i]) + depois / 1.3;      // segundos ate chegar ao destino: a pe (~1,3 m/s) + espera + autocarro + a pe
                    Double ant = custoRota.get(v.rota);
                    if (ant == null || custo < ant) {
                        custoRota.put(v.rota, custo); viagemRota.put(v.rota, v);
                        opcaoRota.put(v.rota, obj("route", "r" + v.rota, "headsign", c.destino(v), "stop", ServidorConsulta.paragemJson(e), "destStop", ServidorConsulta.paragemJson(pd),
                            "meters", Math.round(andar / 10) * 10, "next", hoje ? hhmm(sai) : null, "nextPlan", hoje ? hhmm(v.partida[i]) : null, "arrive", hoje ? hhmm(v.chegada[j] + atr) : null,
                            "destMeters", Math.round(depois / 10) * 10, "espera", espera, "_rid", v.rota,
                            "busSecs", v.chegada[j] - v.partida[i], "fare", bilhete(c, v, i, j)));
                    }
                    if (custo < melhor) {
                        melhor = custo; vMelhor = v;
                        res = obj("place", lugar, "route", "r" + v.rota, "headsign", c.destino(v), "stop", ServidorConsulta.paragemJson(e), "destStop", ServidorConsulta.paragemJson(pd),
                            "meters", Math.round(andar / 10) * 10, "next", hoje ? hhmm(sai) : null, "nextPlan", hoje ? hhmm(v.partida[i]) : null, "arrive", hoje ? hhmm(v.chegada[j] + atr) : null,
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
                Map<String, Object> aPe = aPeCompensa(mb, new double[] { lat, lng }, g, direto); if (aPe != null) out.put("aPe", aPe);   // o autocarro nao poupa 3 min: a melhor opcao e ir a pe
                out.put("path", ServidorConsulta.caminhoViagem(c, viagemRota.get(rm)));
                List<Object> outras = new ArrayList<>();
                for (Map<String, Object> o : ops.subList(1, ops.size())) {
                    long rid = ((Number) o.get("_rid")).longValue(); o.remove("_rid"); o.remove("espera");
                    if (o.get("next") == null || outras.size() >= 15) continue;
                    o.put("path", ServidorConsulta.caminhoViagem(c, viagemRota.get(rid))); o.put("nexts", proximasPartidas(partidas, rid, o.get("stop")));
                    Rota r = c.rotas.get(rid); o.put("info", ServidorConsulta.rotaJson(c, r, r.regioes.isEmpty() ? "" : r.regioes.iterator().next())); outras.add(o);
                }
                out.put("outras", outras); return out;
            }
            if (res != null) {
                res.put("path", ServidorConsulta.caminhoViagem(c, vMelhor));   // com o sentido usado, para a interface o desenhar
                // as outras rotas que ligam a origem ao destino no sentido certo, das melhores para as piores (só as que ainda têm partida hoje)
                final Map<Long, Double> cr = custoRota; long rm = vMelhor.rota; List<Object> outras = new ArrayList<>();
                for (Long rid : cr.keySet().stream().sorted(Comparator.comparingDouble(cr::get)).toList()) {
                    if (rid == rm || opcaoRota.get(rid).get("next") == null || outras.size() >= 15) continue;
                    Map<String, Object> o = opcaoRota.get(rid); o.put("path", ServidorConsulta.caminhoViagem(c, viagemRota.get(rid)));
                    Rota r = c.rotas.get(rid); o.put("info", ServidorConsulta.rotaJson(c, r, r.regioes.isEmpty() ? "" : r.regioes.iterator().next())); outras.add(o);
                }
                res.put("outras", outras); return res;
            }
        }
        Map<String, Object> dst = ServidorConsulta.destino(p);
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
        Map<String, Object> l = ServidorConsulta.lugar(cat, p.get("q"), p.get("regiao"));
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
                synchronized (ServidorConsulta.OSM_CACHE) { long espera = ServidorConsulta.osmUltimo + 1100 - System.currentTimeMillis(); if (espera > 0) Thread.sleep(espera); ServidorConsulta.osmUltimo = System.currentTimeMillis(); }
                String u = String.format(Locale.ROOT, "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&accept-language=pt&lat=%.6f&lon=%.6f", lat, lng);
                HttpResponse<String> r = ServidorGestao.HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(6))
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

}
