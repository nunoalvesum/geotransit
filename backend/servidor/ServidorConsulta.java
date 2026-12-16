// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote(s) (M2):  Consulta do mapa (no: servidor de consulta)
// Papel (pattern): Layers: camada de logica (controlos); le so da BD (e da pesquisa de locais externa)
// Objeto(s) 4SRS:  {0a.1.1.c} filtro e consulta de rotas, {0a.1.2.c} pesquisa por destino, {0a.1.4.c} temas do MAP (le {0a.1.1.d}, {0a.1.4.d})
// UC folha (M2):   UC01 (1.1, 1.2, 1.3, 1.4)
// Requisitos:      DES-03, FUN-03, FUN-04, FUN-05, INT-12
// Decisoes:        DC10, DC13
// ----------------------------------------------------------------------------------------------------------------------
// ServidorConsulta.java - consulta do mapa: rotas, destino e temas (UC01); veiculos (UC02) e paragem de entrada (UC03) estao em ServidorVeiculos e ServidorParagem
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

class ServidorConsulta extends ServidorBase {


    // ================================================================== SERVIDOR DE CONSULTA (UC01, UC02, UC03)

    // Dados para o arranque da interface (vão dentro do index.html): regiões, autoridades e última importação.
    static Map<String, Object> inicio() {
        Catalogo c = cat; List<Object> regs = new ArrayList<>(), auts = new ArrayList<>();
        Map<String, String> fornEstado = new HashMap<>();
        try (Connection db = ligar()) {
            for (String[] l : q(db, "SELECT a.codigo, f.estado FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id WHERE f.tipo_fonte = 'mapa'")) fornEstado.put(l[0], l[1]);
        } catch (SQLException e) { System.out.println("aviso: " + e.getMessage()); }
        for (Regiao g : REGIOES) {
            List<Long> rs = c.rotasRegiao.getOrDefault(g.id, List.of());
            Versao v = c.versoes.values().stream().filter(x -> x.aut.equals(g.autoridade)).findFirst().orElse(null);
            Map<String, Object> imp = v == null ? null : obj("last", v.importada, "state", ServidorGestao.estadoTexto(fornEstado.getOrDefault(g.autoridade, "a_atualizar")), "validade", v.validade);
            regs.add(obj("id", g.id, "name", g.nome, "concelho", g.concelho, "hasData", !rs.isEmpty(), "nRoutes", rs.size(), "cityCenter", new double[] { g.lat, g.lng }, "importacao", imp));
        }
        Set<String> vistos = new LinkedHashSet<>();
        for (Versao v : c.versoes.values()) vistos.add(v.aut);
        for (String a : vistos) {
            String reg = null; for (Regiao g : REGIOES) if (g.autoridade.equals(a)) reg = g.id;
            Set<String> lics = new TreeSet<>();
            for (Map.Entry<String, String> e : c.licencas.entrySet()) if (e.getKey().startsWith(a + "|")) lics.add(textoLicenca(e.getValue()));
            auts.add(obj("id", a, "name", nomeAutoridade(a), "region", reg, "published", true, "license", lics.isEmpty() ? textoLicenca(null) : String.join(", ", lics)));
        }
        List<Object> rotas = new ArrayList<>();   // todas as rotas, sem traçado (o traçado vem com a região)
        for (Rota r : c.rotas.values()) rotas.add(obj("id", "r" + r.id, "short", r.curto, "name", r.nome, "color", r.cor, "authority", r.aut,
            "region", r.regioes.isEmpty() ? null : r.regioes.iterator().next(), "regions", r.regioes));
        return obj("real", true, "regioes", regs, "autoridades", auts, "rotas", rotas, "carregadoEm", c.carregadoEm);
    }

    static Map<String, Object> rotaJson(Catalogo c, Rota r, String regiao) {
        return obj("id", "r" + r.id, "short", r.curto, "name", r.nome, "color", r.cor, "authority", r.aut, "region", regiao, "regions", r.regioes,
            "timetable", true, "stops", r.paragens, "geo", r.geo);
    }
    // as paragens e o traçado de uma viagem concreta (um sentido): a interface desenha a linha nesse sentido, para a entrada e a saída ficarem em cima dela
    static Map<String, Object> caminhoViagem(Catalogo c, Viagem v) {
        List<String> ids = new ArrayList<>(); List<double[]> pts = new ArrayList<>();
        for (long pdb : v.paragens) { Paragem p = c.paragens.get(c.paragemDb.get(pdb)); if (p == null) continue; ids.add(p.id); pts.add(new double[] { p.lat, p.lng }); }
        List<double[]> tr = v.tracado == null ? null : c.tracados.get(v.versao + "|" + v.tracado);
        List<List<double[]>> outros = c.tracadosVersao.getOrDefault(v.versao, List.of());
        List<double[]> geo = tr != null && tr.size() >= 2 ? remendar(tr, outros) : pts.size() >= 2 ? colar(pts, outros) : pts;
        return obj("stops", ids, "geo", geo);
    }
    static Map<String, Object> paragemJson(Paragem p) {
        List<String> rs = new ArrayList<>(); for (long r : p.rotas) rs.add("r" + r);
        return obj("id", p.id, "name", p.nome, "geo", new double[] { p.lat, p.lng }, "routes", rs, "regions", p.regioes);
    }
    static Map<String, Object> pontoJson(Ponto p) { return obj("name", p.nome, "geo", new double[] { p.lat, p.lng }); }

    // próxima partida de uma rota (no início de cada viagem) ou numa paragem
    static Integer proximaRota(Catalogo c, long rota, LocalDateTime t) {
        Integer best = null; LocalDate d = t.toLocalDate(); int s = seg(t);
        for (Viagem v : c.viagens.values()) if (v.rota == rota && v.partida[0] >= s && c.ativo(v, d) && (best == null || v.partida[0] < best)) best = v.partida[0];
        return best;
    }

    // ---- linhas sem tra\u00e7ado: em vez de ligar as paragens a direito (por cima dos pr\u00e9dios), segue o tra\u00e7ado de outras linhas da mesma rede
        static double colarDm(double[] a, double[] b) { double la = Math.toRadians((a[0] + b[0]) / 2), x = (b[1] - a[1]) * 111320 * Math.cos(la), y = (b[0] - a[0]) * 110540; return Math.hypot(x, y); }
    // proje\u00e7\u00e3o de p no segmento a-b: {dist\u00e2ncia em m, t em [0,1]}
    static double[] colarProj(double[] p, double[] a, double[] b) {
        double c = Math.cos(Math.toRadians(p[0])), ax = (a[1] - p[1]) * 111320 * c, ay = (a[0] - p[0]) * 110540, bx = (b[1] - p[1]) * 111320 * c, by = (b[0] - p[0]) * 110540;
        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy, t = l2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l2));
        return new double[] { Math.hypot(ax + t * dx, ay + t * dy), t };
    }
    static double[] colarPonto(double[] a, double[] b, double t) { return new double[] { a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t }; }
    // troco entre A e B por um tracado (de outra linha) que passe a menos de 30 m de A e depois de B; null se nao houver
    static List<double[]> troco(double[] A, double[] B, List<List<double[]>> tracados, List<double[]> exceto, double fator) {
        double reta = colarDm(A, B), melhor = Double.MAX_VALUE, f = 30.0 / 110540, fx = f / Math.cos(Math.toRadians(A[0]));
        double la0 = Math.min(A[0], B[0]) - f, la1 = Math.max(A[0], B[0]) + f, lo0 = Math.min(A[1], B[1]) - fx, lo1 = Math.max(A[1], B[1]) + fx;
        List<double[]> res = null;
        for (List<double[]> P : tracados) {
            if (P == exceto || P.size() < 2) continue;
            boolean pa = false, pb = false;   // pre-filtro: tem algum ponto perto de A e de B (caixa larga)
            for (double[] q : P) { if (Math.abs(q[0] - A[0]) < 0.004 && Math.abs(q[1] - A[1]) < 0.005) pa = true; if (Math.abs(q[0] - B[0]) < 0.004 && Math.abs(q[1] - B[1]) < 0.005) pb = true; if (pa && pb) break; }
            if (!pa || !pb) continue;
            int ka = -1, kb = -1; double da = 30, db = 30, ta = 0, tb = 0;
            for (int k = 0; k + 1 < P.size(); k++) { double[] q = colarProj(A, P.get(k), P.get(k + 1)); if (q[0] < da) { da = q[0]; ka = k; ta = q[1]; } }
            if (ka < 0) continue;
            for (int k = ka; k + 1 < P.size(); k++) { double[] q = colarProj(B, P.get(k), P.get(k + 1)); if (q[0] < db && (k > ka || q[1] >= ta)) { db = q[0]; kb = k; tb = q[1]; } }
            if (kb < 0) continue;
            List<double[]> s = new ArrayList<>(); s.add(colarPonto(P.get(ka), P.get(ka + 1), ta));
            for (int k = ka + 1; k <= kb; k++) s.add(P.get(k));
            s.add(colarPonto(P.get(kb), P.get(kb + 1), tb));
            double L = 0; for (int k = 1; k < s.size(); k++) L += colarDm(s.get(k - 1), s.get(k));
            if (L < melhor && L <= fator * reta + 150) { melhor = L; res = s; }
        }
        return res;
    }
    static List<double[]> colar(List<double[]> paragens, List<List<double[]>> tracados) {
        List<double[]> ps = new ArrayList<>(paragens);
        // tira paragens com coordenadas claramente erradas (um salto de km para fora e de volta)
        for (int i = 1; i + 1 < ps.size(); i++) {
            double a = colarDm(ps.get(i - 1), ps.get(i)), b = colarDm(ps.get(i), ps.get(i + 1)), c = colarDm(ps.get(i - 1), ps.get(i + 1));
            if (a + b > 3 * c + 1500) { ps.remove(i); i--; }
        }
        List<double[]> out = new ArrayList<>();
        if (ps.isEmpty()) return out;
        out.add(ps.get(0));
        for (int i = 1; i < ps.size(); i++) { List<double[]> t = troco(ps.get(i - 1), ps.get(i), tracados, null, 2.5); if (t != null) out.addAll(t); out.add(ps.get(i)); }
        return out;
    }
    // tracado com saltos a direito (pontos em falta no GTFS): cada salto de mais de 400 m segue outro tracado da mesma rede, se houver
    static List<double[]> remendar(List<double[]> tr, List<List<double[]>> tracados) {
        List<double[]> out = new ArrayList<>(); out.add(tr.get(0));
        for (int i = 1; i < tr.size(); i++) {
            double[] A = tr.get(i - 1), B = tr.get(i);
            if (colarDm(A, B) > 400) { List<double[]> t = troco(A, B, tracados, tr, 1.6); if (t != null) out.addAll(t); }
            out.add(B);
        }
        return out;
    }

    // dias em que uma rota sem serviço hoje circula: fimdesemana, sabados, domingos, uteis, nenhum (nos próximos 7 dias) ou null (dias variados)
    static String soCircula(EnumSet<DayOfWeek> ds) {
        if (ds == null || ds.isEmpty()) return "nenhum";
        boolean sab = ds.contains(DayOfWeek.SATURDAY), dom = ds.contains(DayOfWeek.SUNDAY), uteis = ds.stream().anyMatch(w -> w != DayOfWeek.SATURDAY && w != DayOfWeek.SUNDAY);
        if (!uteis) return sab && dom ? "fimdesemana" : sab ? "sabados" : "domingos";
        return !sab && !dom ? "uteis" : null;
    }

    // UC01 passos 2-3: rotas da região, com a próxima partida; paragens e temas da região
    static Map<String, Object> regiao(Map<String, String> p) {
        Catalogo c = cat; Regiao g = regiao(p.getOrDefault("id", ""));
        if (g == null) return obj("erro", "regi\u00e3o desconhecida");
        LocalDateTime t = agora(p);
        Map<Long, Integer> prox = new HashMap<>();
        LocalDate d = t.toLocalDate(); int s = seg(t);
        Set<Long> daRegiao = new HashSet<>(c.rotasRegiao.getOrDefault(g.id, List.of()));
        boolean algumAtivo = false; Set<Long> ativasHoje = new HashSet<>();
        for (Viagem v : c.viagens.values()) {
            if (!daRegiao.contains(v.rota) || !c.ativo(v, d)) continue;
            algumAtivo = true; ativasHoje.add(v.rota);
            if (v.partida[0] >= s) prox.merge(v.rota, v.partida[0], Math::min);
        }
        // rotas sem serviço hoje: em que dias circulam nos próximos 7 (para dizer "só ao fim de semana" em vez de parecer um erro)
        Map<Long, EnumSet<DayOfWeek>> diasSem = new HashMap<>();
        for (Viagem x : c.viagens.values()) {
            if (!daRegiao.contains(x.rota) || ativasHoje.contains(x.rota)) continue;
            for (int i = 1; i <= 7; i++) { LocalDate e = d.plusDays(i); if (c.ativo(x, e)) diasSem.computeIfAbsent(x.rota, k -> EnumSet.noneOf(DayOfWeek.class)).add(e.getDayOfWeek()); }
        }
        Versao v = c.versoes.values().stream().filter(x -> x.aut.equals(g.autoridade)).findFirst().orElse(null);
        if ("proximas".equals(p.get("so"))) {   // só a próxima partida de cada rota (para atualizar a lista)
            List<Object> l = new ArrayList<>();
            for (long id : c.rotasRegiao.getOrDefault(g.id, List.of())) { Integer n = prox.get(id); l.add(obj("id", "r" + id, "next", n == null ? null : hhmm(n), "semServicoHoje", !ativasHoje.contains(id), "soCircula", ativasHoje.contains(id) ? null : soCircula(diasSem.get(id)))); }
            return obj("region", g.id, "routes", l, "semServicoHoje", !l.isEmpty() && !algumAtivo, "validade", v == null ? null : v.validade);
        }
        List<Object> rotas = new ArrayList<>();
        for (long id : c.rotasRegiao.getOrDefault(g.id, List.of())) {
            Rota r = c.rotas.get(id); Map<String, Object> m = rotaJson(c, r, g.id);
            Integer n = prox.get(id); m.put("next", n == null ? null : hhmm(n)); m.put("semServicoHoje", !ativasHoje.contains(id)); m.put("soCircula", ativasHoje.contains(id) ? null : soCircula(diasSem.get(id))); rotas.add(m);
        }
        List<Object> paragens = new ArrayList<>();
        Set<String> ps = new LinkedHashSet<>(c.paragensRegiao.getOrDefault(g.id, List.of()));
        for (String pid : ps) paragens.add(paragemJson(c.paragens.get(pid)));
        List<Object> carregadores = new ArrayList<>(), estacionamento = new ArrayList<>();
        for (Ponto pt : c.pontosRegiao.getOrDefault(g.id, List.of())) (pt.tema.equals("carregadores") ? carregadores : estacionamento).add(pontoJson(pt));
        // CON-01: a licenca e a autoridade de origem de cada tema (as paragens vêm dos horarios)
        Map<String, Object> temas = new LinkedHashMap<>();
        for (String k : new String[] { "paragens", "carregadores", "estacionamento" })
            if (c.licencas.containsKey(g.autoridade + "|" + k)) temas.put(k, obj("origem", nomeAutoridade(g.autoridade), "licenca", textoLicenca(c.licencas.get(g.autoridade + "|" + k))));
        return obj("region", g.id, "noData", rotas.isEmpty(), "routes", rotas, "stops", paragens, "chargers", carregadores, "parking", estacionamento, "temas", temas,
            "semServicoHoje", !rotas.isEmpty() && !algumAtivo, "validade", v == null ? null : v.validade);
    }

    // UC01 passo 4: horários de uma paragem num tipo de dia
    // ?max=minutos (1 a 60): ate quando a lista dos proximos autocarros vai; sem max, os 30 min de sempre (o «Ver o autocarro» do Destino pede 60)
    static int maxAteS(String m) { try { return Math.max(60, Math.min(3600, Integer.parseInt(m.trim()) * 60)); } catch (Exception e) { return ServidorVeiculos.LISTA_MAX_S; } }
    static Map<String, Object> paragem(Map<String, String> p) {
        Catalogo c = cat; Paragem pg = c.paragens.get(p.getOrDefault("id", ""));
        if (pg == null) return obj("erro", "paragem desconhecida");
        String tipo = p.getOrDefault("dia", "uteis");
        LocalDateTime t = agora(p); LocalDate hoje = t.toLocalDate();
        LocalDate d = dataDoTipo(tipo, hoje); boolean ehHoje = d.equals(hoje); int s = seg(t);
        Map<String, List<Integer>> horas = new LinkedHashMap<>(); Map<String, long[]> chaveRota = new HashMap<>(); Map<String, String> origem = new HashMap<>();
        boolean algumAtivo = false;
        for (long pdb : pg.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) {
            Viagem v = c.viagens.get(pa[0]); int i = (int) pa[1];
            if (i == v.paragens.length - 1) continue;           // última paragem da viagem: não há partida
            if (!c.ativo(v, d)) continue;
            algumAtivo = true;
            String k = v.rota + "|" + c.destino(v);
            horas.computeIfAbsent(k, x -> new ArrayList<>()); chaveRota.put(k, new long[] { v.rota });
            if (!origem.containsKey(k)) { Paragem po = c.paragens.get(c.paragemDb.get(v.paragens[0])); if (po != null) origem.put(k, po.nome); }   // de onde vem a viagem (para o sentido "origem -> destino")
            if (!ehHoje || v.partida[i] >= s) horas.get(k).add(v.partida[i]);
        }
        // rotas que passam na paragem mas não circulam nesse dia: aparecem sem horas
        for (long r : pg.rotas) if (horas.keySet().stream().noneMatch(k -> k.startsWith(r + "|"))) { String k = r + "|"; horas.put(k, new ArrayList<>()); chaveRota.put(k, new long[] { r }); }
        List<Object> rows = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> e : horas.entrySet()) {
            Rota r = c.rotas.get(chaveRota.get(e.getKey())[0]); List<Integer> l = e.getValue(); Collections.sort(l);
            List<String> ts = new ArrayList<>(); for (int x = 0; x < Math.min(4, l.size()); x++) ts.add(hhmm(l.get(x)));
            String sentido = e.getKey().substring(e.getKey().indexOf('|') + 1);
            List<String> outros = new ArrayList<>();   // sem servi\u00e7o neste tipo de dia: em que tipos circula nesta paragem
            if (sentido.isEmpty()) for (String tt : List.of("uteis", "sabados", "domingos")) {
                if (tt.equals(tipo)) continue; LocalDate dd = dataDoTipo(tt, hoje); boolean sim = false;
                for (long pdb : pg.db) { for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) { Viagem v = c.viagens.get(pa[0]); if (v.rota == r.id && pa[1] < v.paragens.length - 1 && c.ativo(v, dd)) { sim = true; break; } } if (sim) break; }
                if (sim) outros.add(tt);
            }
            rows.add(obj("route", "r" + r.id, "headsign", sentido.isEmpty() ? "N\u00e3o circula neste dia" : sentido, "times", ts, "origem", origem.get(e.getKey()), "outrosDias", outros));
        }
        rows.sort(Comparator.comparing(o -> c.rotas.get(Long.parseLong(((String) ((Map<?, ?>) o).get("route")).substring(1))).curto));
        Set<String> validades = new TreeSet<>(); for (long pdb : pg.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) { Versao v = c.versoes.get(c.viagens.get(pa[0]).versao); if (v.validade != null) validades.add(v.validade); }
        return obj("stop", pg.id, "day", tipo, "date", d.toString(), "rows", rows, "semServico", !algumAtivo, "validade", String.join(", ", validades),
            "buses", ehHoje ? ServidorVeiculos.proximosVeiculos(c, pg, t, maxAteS(p.get("max"))) : List.of());
    }

    // procura um destino pelo nome: paragens das cinco regiões e parques de estacionamento com nome
    // UC03/UC01: o que o utilizador escreveu -> um lugar. Por ordem: uma das cinco cidades (centro); paragem com esse nome;
    // parque/carregador com esse nome; paragem cujo nome contem o texto; e, se nada disso, a pesquisa do OpenStreetMap (Nominatim)
    // limitada ao Cavado/Ave (hospitais, escolas, ruas, freguesias...). "raio" = ate onde uma paragem serve esse lugar.
    static Map<String, Object> lugar(Catalogo c, String q, String reg) {
        q = q == null ? "" : q.trim();
        if (q.contains(" \u00b7 ")) { String[] s = q.split(" \u00b7 "); q = s[0].trim(); for (Regiao g : REGIOES) if (g.nome.equalsIgnoreCase(s[1].trim())) reg = g.id; }
        if (q.isEmpty()) return null;
        String n = normal(q); boolean comReg = reg != null && !reg.isEmpty();
        Paragem exato = null, exatoFora = null, parte = null;
        for (Paragem p : c.paragens.values()) {
            if (p.regioes.isEmpty()) continue;
            String pn = normal(p.nome); boolean naReg = !comReg || p.regioes.contains(reg);
            if (pn.equals(n)) { if (naReg) { exato = p; break; } if (exatoFora == null) exatoFora = p; }
            if (naReg && parte == null && pn.contains(n)) parte = p;
        }
        for (Regiao g : REGIOES)   // "Guimaraes", "Famalicao", "Vila Nova de Famalicao"... -> centro da cidade (antes de uma paragem com o mesmo nome)
            if (n.equals(normal(g.nome)) || n.equals(normal(g.concelho)) || n.equals(normal("centro de " + g.nome)))
                return obj("name", g.nome, "geo", new double[] { g.lat, g.lng }, "kind", "cidade", "region", g.id, "raio", 1200);
        if (exato == null) exato = exatoFora;
        if (exato != null) return paragemLugar(exato);
        for (List<Ponto> l : c.pontosRegiao.values()) for (Ponto pt : l)
            if ((!comReg || pt.regiao.equals(reg)) && normal(pt.nome).equals(n))
                return obj("name", pt.nome, "geo", new double[] { pt.lat, pt.lng }, "kind", "poi", "region", pt.regiao);
        if (parte != null) return paragemLugar(parte);
        for (List<Ponto> l : c.pontosRegiao.values()) for (Ponto pt : l)
            if ((!comReg || pt.regiao.equals(reg)) && normal(pt.nome).contains(n))
                return obj("name", pt.nome, "geo", new double[] { pt.lat, pt.lng }, "kind", "poi", "region", pt.regiao);
        return osm(c, q, comReg ? regiao(reg) : null);
    }
    static Map<String, Object> paragemLugar(Paragem p) { return obj("name", p.nome, "geo", new double[] { p.lat, p.lng }, "kind", "paragem", "id", p.id, "region", p.regioes.iterator().next()); }

    // pesquisa no OpenStreetMap (Nominatim), so dentro do Cavado/Ave; guarda as respostas (a politica do Nominatim pede poucos pedidos)
    static final Map<String, Optional<Map<String, Object>>> OSM_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    static long osmUltimo = 0;
    static Map<String, Object> osm(Catalogo c, String q, Regiao perto) {
        String chave = normal(q) + "|" + (perto == null ? "" : perto.id);
        Optional<Map<String, Object>> ja = OSM_CACHE.get(chave); if (ja != null) return ja.orElse(null);
        Map<String, Object> res = null;
        try {
            String texto = perto != null && !normal(q).contains(normal(perto.nome)) ? q + ", " + perto.concelho : q;   // "Hospital" escrito em Braga -> "Hospital, Braga"
            // se o texto diz a cidade ("castelo guimaraes"), procura so a volta dessa cidade; se nao, em todo o Cavado/Ave
            String caixa = "-8.95,41.85,-8.05,41.30";
            for (Regiao g : REGIOES) if (normal(q).contains(normal(g.nome))) caixa = (g.lng - 0.09) + "," + (g.lat + 0.07) + "," + (g.lng + 0.09) + "," + (g.lat - 0.07);
            String u = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&countrycodes=pt&accept-language=pt&bounded=1&viewbox=" + caixa + "&q="
                + java.net.URLEncoder.encode(texto, StandardCharsets.UTF_8);
            synchronized (OSM_CACHE) {   // o Nominatim pede no maximo 1 pedido por segundo
                long espera = osmUltimo + 1100 - System.currentTimeMillis(); if (espera > 0) Thread.sleep(espera);
                osmUltimo = System.currentTimeMillis();
            }
            HttpResponse<String> r = ServidorGestao.HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(6))
                .header("User-Agent", "GeoTransit/1.0 (projeto academico, Universidade do Minho)").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) { System.out.println("pesquisa OSM: codigo " + r.statusCode()); return null; }   // erro ou limite de pedidos: nao se guarda como "nao existe"
            List<Object> l = lista(lerJson("{\"r\":" + r.body() + "}").get("r"));
            if (l.isEmpty() && !texto.equals(q)) { Map<String, Object> sem = osm(c, q, null); if (sem != null) OSM_CACHE.put(chave, Optional.of(sem)); return sem; }   // tenta sem a cidade
            if (!l.isEmpty()) {
                Map<String, Object> m = mapa(l.get(0));   // das 5 respostas, a mais importante (ex.: "castelo guimaraes" -> o Castelo de Guimaraes e nao um lugar chamado Castelo)
                for (Object o : l) { try { if (Double.parseDouble(str(mapa(o), "importance")) > Double.parseDouble(str(m, "importance"))) m = mapa(o); } catch (NumberFormatException ex) { } }
                double la = Double.parseDouble(str(m, "lat")), lo = Double.parseDouble(str(m, "lon"));
                String[] partes = str(m, "display_name").split(",\\s*"); String nome = partes[0]; for (int i = 1; i < partes.length; i++) if (!partes[i].matches("[0-9 -]+")) { nome += ", " + partes[i]; break; }   // salta numeros de porta (ex.: "Theatro Circo, 697")
                String tipo = str(m, "addresstype"); double raio = PERTO_DESTINO_M;
                if (List.of("city", "town", "municipality").contains(tipo)) raio = 1200; else if (List.of("village", "suburb", "quarter", "neighbourhood", "hamlet", "parish").contains(tipo)) raio = 700;
                // regiao do lugar = a da paragem mais perto
                Paragem pm = null; double dm = Double.MAX_VALUE;
                for (Paragem pg : c.paragens.values()) { if (pg.regioes.isEmpty()) continue; double d = metros(la, lo, pg.lat, pg.lng); if (d < dm) { dm = d; pm = pg; } }
                if (pm != null) res = obj("name", nome, "geo", new double[] { la, lo }, "kind", "osm", "region", pm.regioes.iterator().next(), "raio", raio);
            }
        } catch (Exception e) { System.out.println("pesquisa OSM: " + e.getMessage()); return null; }   // sem internet: fica so a pesquisa local (nao se guarda)
        OSM_CACHE.put(chave, Optional.ofNullable(res));
        return res;
    }
    static double raio(Map<String, Object> lugar) { Object r = lugar.get("raio"); return r instanceof Number ? ((Number) r).doubleValue() : PERTO_DESTINO_M; }
    static String normal(String s) { return java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").trim(); }
    static double[] geo(Map<String, Object> lugar) { return (double[]) lugar.get("geo"); }
    // destino escolhido a clicar no mapa: o nome vem da morada, mas o ponto é o que foi clicado (dlat, dlng), não o centro da rua
    // Se o nome nao se encontra (ex.: "Perto de S Martinho (Viaduto)", que vem quando a morada do OpenStreetMap falha), usa-se o proprio ponto clicado,
    // com a regiao da paragem mais perto: o destino escolhido no mapa nunca da "Nao encontramos esse destino".
    static Map<String, Object> noPonto(Map<String, Object> l, Map<String, String> p) {
        if (p.get("dlat") == null || p.get("dlng") == null) return l;
        try {
            double la = Double.parseDouble(p.get("dlat")), lo = Double.parseDouble(p.get("dlng"));
            if (l != null) { Map<String, Object> m = new LinkedHashMap<>(l); m.put("geo", new double[] { la, lo }); return m; }
            Paragem pm = null; double dm = Double.MAX_VALUE;
            for (Paragem pg : cat.paragens.values()) { if (pg.regioes.isEmpty()) continue; double m = metros(la, lo, pg.lat, pg.lng); if (m < dm) { dm = m; pm = pg; } }
            if (pm == null) return null;
            String nome = p.get("q") == null || p.get("q").isBlank() ? "Ponto escolhido no mapa" : p.get("q").trim();
            return obj("name", nome, "geo", new double[] { la, lo }, "kind", "ponto", "region", pm.regioes.iterator().next());
        } catch (NumberFormatException e) { return l; }
    }

    // próximas partidas numa paragem (todas as rotas), a partir de agora
    static Map<Long, Integer> proximasNaParagem(Catalogo c, Paragem p, LocalDateTime t) {
        Map<Long, Integer> m = new HashMap<>(); LocalDate d = t.toLocalDate(); int s = seg(t);
        for (long pdb : p.db) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) {
            Viagem v = c.viagens.get(pa[0]); int i = (int) pa[1];
            if (i < v.paragens.length - 1 && v.partida[i] >= s && c.ativo(v, d)) m.merge(v.rota, v.partida[i], Math::min);
        }
        return m;
    }

    static final double PERTO_DESTINO_M = 400;   // até onde uma paragem "serve" o destino (regra de negócio 5.4 e FUN-04: 400 m)

    // UC01 A1 / A2: rotas diretas que passam no destino; se nenhuma, as paragens mais próximas com rotas
    static Map<String, Object> destino(Map<String, String> p) {
        Catalogo c = cat; Map<String, Object> lugar = noPonto(lugar(c, p.get("q"), p.get("regiao")), p);
        if (lugar == null) return obj("notFound", true);
        double[] g = geo(lugar); String reg = (String) lugar.get("region"); LocalDateTime t = agora(p);
        // partida noutra cidade (a escolhida nos botoes do Destino): so as rotas com viagens que passam primeiro nessa cidade e depois no destino,
        // e a proxima partida e a dessa cidade (ex.: de Braga para Famalicao, so Braga -> Famalicao e nao Guimaraes -> Famalicao)
        String origem = p.getOrDefault("regiao", ""); boolean outraCidade = !origem.isEmpty() && regiao(origem) != null && !origem.equals(reg);
        // se nao houver nenhuma linha ate ao raio do lugar, alarga-se aos poucos ate encontrar pelo menos uma (o Cavado/Ave cabe em ~60 km)
        // e diz-se a que distancia fica a paragem onde se sai
        List<Object> rotas = new ArrayList<>(); double r0 = raio(lugar);
        for (double raioM : new double[] { r0, Math.max(r0, 1000), Math.max(r0, 1600), Math.max(r0, 2500), 4000, 6000, 9000, 13000, 20000, 30000, 60000 }) {
            if (raioM < r0) continue;
            Map<Long, Paragem> maisPerto = new LinkedHashMap<>(); Map<Long, Double> dist = new HashMap<>();
            for (Paragem pg : c.paragens.values()) {
                double m = metros(g[0], g[1], pg.lat, pg.lng); if (m > raioM) continue;
                for (long r : pg.rotas) if (!dist.containsKey(r) || m < dist.get(r)) { dist.put(r, m); maisPerto.put(r, pg); }
            }
            Map<Long, Integer> partida = new HashMap<>(); Map<Long, String> deOnde = new HashMap<>(); Set<Long> servem = new HashSet<>();
            if (outraCidade) {
                LocalDate d = t.toLocalDate(); int s = seg(t);
                Set<Long> perto = new HashSet<>(); for (Paragem pg : c.paragens.values()) if (metros(g[0], g[1], pg.lat, pg.lng) <= raioM) perto.addAll(pg.db);
                for (long pdb : perto) for (long[] pa : c.passagens.getOrDefault(pdb, List.of())) {
                    Viagem v = c.viagens.get(pa[0]); int j = (int) pa[1];
                    for (int k = 0; k < j; k++) {
                        Paragem pk = c.paragens.get(c.paragemDb.get(v.paragens[k]));
                        if (pk == null || !pk.regioes.contains(origem)) continue;
                        servem.add(v.rota); deOnde.putIfAbsent(v.rota, pk.nome);   // onde se apanha (mesmo que hoje ja nao haja partidas)
                        if (c.ativo(v, d) && v.partida[k] >= s && (!partida.containsKey(v.rota) || v.partida[k] < partida.get(v.rota))) { partida.put(v.rota, v.partida[k]); deOnde.put(v.rota, pk.nome); }
                        break;   // a primeira paragem da viagem nessa cidade
                    }
                }
            }
            for (Map.Entry<Long, Paragem> e : maisPerto.entrySet()) {
                if (outraCidade && !servem.contains(e.getKey())) continue;
                Rota r = c.rotas.get(e.getKey()); Integer n = outraCidade ? partida.get(e.getKey()) : proximasNaParagem(c, e.getValue(), t).get(e.getKey());
                Map<String, Object> m = rotaJson(c, r, r.regioes.contains(reg) ? reg : r.regioes.isEmpty() ? reg : r.regioes.iterator().next());
                m.put("stopName", e.getValue().nome); m.put("next", n == null ? null : hhmm(n)); if (outraCidade) m.put("fromStop", deOnde.get(e.getKey()));
                if (raioM > r0) m.put("meters", Math.round(dist.get(e.getKey()) / 10) * 10);   // paragem mais longe do que o normal
                rotas.add(m);
            }
            if (!rotas.isEmpty()) break;
        }
        List<Object> carregadores = new ArrayList<>(), estacionamento = new ArrayList<>();
        for (Ponto pt : c.pontosRegiao.getOrDefault(reg, List.of())) {
            double m = metros(g[0], g[1], pt.lat, pt.lng);
            if (pt.tema.equals("carregadores") && m < 600) carregadores.add(pontoJson(pt));
            if (pt.tema.equals("estacionamento") && m < 400) estacionamento.add(pontoJson(pt));
        }
        Map<String, Object> res = obj("place", lugar, "region", reg, "routes", rotas, "chargers", carregadores, "parking", estacionamento, "from", outraCidade ? origem : null);
        if (rotas.isEmpty()) {
            List<Paragem> ps = new ArrayList<>();
            for (Paragem pg : c.paragens.values()) if (!pg.rotas.isEmpty() && pg.regioes.contains(reg)) ps.add(pg);
            ps.sort(Comparator.comparingDouble(pg -> metros(g[0], g[1], pg.lat, pg.lng)));
            List<Object> near = new ArrayList<>();
            for (Paragem pg : ps.subList(0, Math.min(3, ps.size()))) {
                List<String> rs = new ArrayList<>(); for (long r : pg.rotas) rs.add("r" + r);
                near.add(obj("stop", paragemJson(pg), "meters", Math.round(metros(g[0], g[1], pg.lat, pg.lng) / 10) * 10, "routes", rs));
            }
            res.put("nearest", near);
        }
        return res;
    }


    // nomes para a lista de sugestões (paragens das regiões com dados e parques com nome)
    static List<Object> lugares() {
        Catalogo c = cat; Set<String> nomes = new TreeSet<>(java.text.Collator.getInstance(new Locale("pt", "PT")));
        for (Paragem p : c.paragens.values()) for (String r : p.regioes) nomes.add(p.nome + " \u00b7 " + regiao(r).nome);
        for (List<Ponto> l : c.pontosRegiao.values()) for (Ponto pt : l) if (pt.nome.toLowerCase().startsWith("parque")) nomes.add(pt.nome + " \u00b7 " + regiao(pt.regiao).nome);
        return new ArrayList<>(nomes);
    }

}
