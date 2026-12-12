import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;

// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no de ingestao)
// Papel (pattern): Filter (validar os limites das regioes, regra 5.4, e dar regiao a paragens, rotas e pontos)
// Objeto(s) 4SRS:  {0a.4.6.c} validacao e normalizacao (parte das regioes); destino {0a.1.1.d} (regioes)
// UC folha (M2):   4.6 (alimenta o 1.1)
// Requisitos:      FIA-02, FUN-02, FUN-03 (regra 5.4)
// Decisoes:        DC1, DC2, DC4, DC9
// Entrada (pipe):  map.regioes
// Saida (pipe):    map.regioes.validado, map.rejeitados
// Nota:            separado do MapValidar sem mudar o comportamento
// ----------------------------------------------------------------------------------------------------------------------
public class ValidarRegioes {
    // ---- Regioes (regra 5.4): validar e normalizar os limites dos concelhos ----
    // 4.6 · FIA-02: cada regiao tem de ter nome e pelo menos um poligono valido (aneis fechados, com 4+ pontos, sem
    // cruzamentos, dentro de Portugal). 4.6 · normalizacao: converte de metros (EPSG:3763) para graus WGS84 e escreve em WKT.
    static String nomeBonito(String s) {
        StringBuilder sb = new StringBuilder();
        for (String w : s.trim().toLowerCase().split("\\s+")) {
            if (sb.length() > 0) sb.append(' ');
            boolean peq = w.equals("de") || w.equals("do") || w.equals("da") || w.equals("dos") || w.equals("das") || w.equals("e");
            sb.append(peq || w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return sb.toString();
    }
    static class ResRegiao { String nome, codigo, cim, wkt; int poligonos, pontos; double[] caixa = { 99, 99, -99, -99 }; List<List<List<double[]>>> pols = new ArrayList<>(); }
    static class ResRegioes {
        List<ResRegiao> validas = new ArrayList<>();
        Map<String, Integer> rejeitados = new LinkedHashMap<>();
        Map<String, List<String>> exemplos = new LinkedHashMap<>();
        void rej(String motivo, String chave) {
            rejeitados.merge(motivo, 1, Integer::sum);
            List<String> ex = exemplos.computeIfAbsent(motivo, x -> new ArrayList<>());
            if (ex.size() < 5) ex.add(chave);
        }
    }
    static double areaAssinada(List<double[]> r) {
        double s = 0;
        for (int i = 0; i + 1 < r.size(); i++) s += r.get(i)[0] * r.get(i + 1)[1] - r.get(i + 1)[0] * r.get(i)[1];
        return s / 2;
    }
    static double orient(double[] a, double[] b, double[] c) { return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]); }
    static boolean autoIntersecta(List<double[]> r) {
        int n = r.size() - 1;                                    // numero de segmentos
        for (int i = 0; i < n; i++) {
            double[] a = r.get(i), b = r.get(i + 1);
            for (int j = i + 2; j < n; j++) {
                if (i == 0 && j == n - 1) continue;                // primeiro e ultimo segmento partilham o ponto de fecho
                double[] c = r.get(j), d = r.get(j + 1);
                if (Math.max(a[0], b[0]) < Math.min(c[0], d[0]) || Math.max(c[0], d[0]) < Math.min(a[0], b[0])
                    || Math.max(a[1], b[1]) < Math.min(c[1], d[1]) || Math.max(c[1], d[1]) < Math.min(a[1], b[1])) continue;
                if (orient(a, b, c) * orient(a, b, d) < 0 && orient(c, d, a) * orient(c, d, b) < 0) return true;
            }
        }
        return false;
    }
    static ResRegioes validarRegioes(com.fasterxml.jackson.databind.JsonNode msg) {
        ResRegioes res = new ResRegioes();
        String crs = msg.path("crs").asText();
        var conv = crs.equals("EPSG:3763") ? MapValidar.conversor(MapValidar.PT_TM06) : crs.equals("EPSG:4326") ? MapValidar.conversor(null) : null;
        for (com.fasterxml.jackson.databind.JsonNode rg : msg.path("regioes")) {
            String nomeOrig = rg.path("nome").asText().trim();
            if (nomeOrig.isEmpty()) { res.rej("regiao sem nome", "codigo " + rg.path("codigo").asText()); continue; }
            String nome = nomeBonito(nomeOrig);
            if (conv == null) { res.rej("sistema de coordenadas nao suportado: " + crs, nome); continue; }
            ResRegiao r = new ResRegiao();
            r.nome = nome; r.codigo = rg.path("codigo").asText(); r.cim = nomeBonito(rg.path("cim").asText());
            StringBuilder wkt = new StringBuilder("MULTIPOLYGON(");
            int pi = 0;
            for (com.fasterxml.jackson.databind.JsonNode pol : rg.path("poligonos")) {
                pi++;
                List<List<double[]>> aneis = new ArrayList<>();
                boolean ok = true;
                int ai = 0;
                for (com.fasterxml.jackson.databind.JsonNode ring : pol) {
                    ai++;
                    String onde = nome + " poligono " + pi + (ai == 1 ? " (exterior)" : " (buraco " + (ai - 1) + ")");
                    List<double[]> pts = new ArrayList<>(), orig = new ArrayList<>();
                    for (com.fasterxml.jackson.databind.JsonNode c : ring) { orig.add(new double[] { c.get(0).asDouble(), c.get(1).asDouble() }); pts.add(conv.apply(orig.get(orig.size() - 1))); }
                    String motivo = null;
                    if (pts.size() < 4) motivo = "anel com menos de 4 pontos";
                    else if (orig.get(0)[0] != orig.get(orig.size() - 1)[0] || orig.get(0)[1] != orig.get(orig.size() - 1)[1]) motivo = "anel nao fechado";
                    else if (pts.stream().anyMatch(q -> !MapValidar.emPortugal(q[1], q[0]))) motivo = "coordenadas fora de Portugal";
                    else if (Math.abs(areaAssinada(pts)) < 1e-12) motivo = "area nula";
                    else if (autoIntersecta(pts)) motivo = "poligono invalido (cruza-se a si proprio)";
                    if (motivo != null) { res.rej(motivo, onde); if (ai == 1) { ok = false; break; } else continue; }   // buraco invalido: descarta-se so o buraco
                    boolean ccw = areaAssinada(pts) > 0;
                    if (ccw != (ai == 1)) Collections.reverse(pts);    // exterior anti-horario, buracos horarios
                    aneis.add(pts);
                }
                if (!ok || aneis.isEmpty()) continue;
                if (r.poligonos > 0) wkt.append(',');
                wkt.append('(');
                for (int k = 0; k < aneis.size(); k++) {
                    if (k > 0) wkt.append(',');
                    wkt.append('(');
                    for (int q = 0; q < aneis.get(k).size(); q++) {
                        double[] p = aneis.get(k).get(q);
                        if (q > 0) wkt.append(',');
                        wkt.append(String.format(Locale.ROOT, "%.6f %.6f", p[0], p[1]));
                        r.pontos++;
                        r.caixa[0] = Math.min(r.caixa[0], p[1]); r.caixa[1] = Math.min(r.caixa[1], p[0]);
                        r.caixa[2] = Math.max(r.caixa[2], p[1]); r.caixa[3] = Math.max(r.caixa[3], p[0]);
                    }
                    wkt.append(')');
                }
                wkt.append(')');
                r.pols.add(aneis);
                r.poligonos++;
            }
            if (r.poligonos == 0) { res.rej("regiao sem nenhum poligono valido", nome); continue; }
            r.wkt = wkt.append(')').toString();
            res.validas.add(r);
        }
        return res;
    }
    // ---- Regiao de cada paragem, rota e ponto (4.6 normalizacao; regra 5.4; objeto {0a.1.1.d} guarda "as regioes que cada rota e paragem servem") ----
    static boolean noAnel(List<double[]> r, double lon, double lat) {
        boolean dentro = false;
        for (int i = 0, j = r.size() - 1; i < r.size(); j = i++) {
            double[] a = r.get(i), b = r.get(j);
            if ((a[1] > lat) != (b[1] > lat) && lon < (b[0] - a[0]) * (lat - a[1]) / (b[1] - a[1]) + a[0]) dentro = !dentro;
        }
        return dentro;
    }
    // Devolve o nome da regiao onde o ponto cai (ou null se cair fora das regioes)
    static String regiaoDe(List<ResRegiao> regs, double lat, double lon) {
        if (regs == null) return null;
        for (ResRegiao g : regs) {
            if (lat < g.caixa[0] || lat > g.caixa[2] || lon < g.caixa[1] || lon > g.caixa[3]) continue;
            for (List<List<double[]>> pol : g.pols) {
                if (!noAnel(pol.get(0), lon, lat)) continue;
                boolean buraco = false;
                for (int k = 1; k < pol.size(); k++) if (noAnel(pol.get(k), lon, lat)) { buraco = true; break; }
                if (!buraco) return g.nome;
            }
        }
        return null;
    }


    /** Passo do pipeline: map.regioes -> map.regioes.validado. Devolve as regioes validas (null se nao ha mensagens). */
    /** Das mensagens lidas de map.regioes so interessa a ultima. */
    static JsonNode ultima(ObjectMapper om, List<Canal.Msg> msgs) throws Exception {
        JsonNode u = null;
        for (Canal.Msg rec : msgs) u = om.readTree(rec.valor);
        return u;
    }
    static List<ResRegiao> validar(ObjectMapper om, JsonNode ultimaReg) throws Exception {
        ResRegioes rr = null;
        System.out.println();
        System.out.println("==== REGIOES ====");
        if (ultimaReg == null) System.out.println("sem mensagens em map.regioes (corre o MapImportar)");
        else {
            rr = validarRegioes(ultimaReg);
            System.out.println("fonte: " + ultimaReg.path("fonte").asText() + " | " + ultimaReg.path("regioes").size() + " lidas, " + rr.validas.size() + " validas");
            for (ResRegiao x : rr.validas)
                System.out.printf("  %-24s %-8s poligonos %d  pontos %5d   caixa: lat %.3f a %.3f  lon %.3f a %.3f%n", x.nome, x.cim, x.poligonos, x.pontos, x.caixa[0], x.caixa[2], x.caixa[1], x.caixa[3]);
            for (var rj : rr.rejeitados.entrySet()) {
                System.out.printf("  REJEITADO %-45s %d   ex: %s%n", rj.getKey(), rj.getValue(), rr.exemplos.get(rj.getKey()));
                ObjectNode o = om.createObjectNode();
                o.put("autoridade", "DGT").put("recurso", "regioes").put("ficheiro", "regioes").put("motivo", rj.getKey()).put("total", rj.getValue());
                ArrayNode ex = o.putArray("exemplos");
                for (String x : rr.exemplos.get(rj.getKey())) ex.add(x);
                Canal.emitir("map.rejeitados", "DGT", om.writeValueAsString(o));
            }
            ObjectNode ok = om.createObjectNode();
            ok.put("tipo", "regioes").put("fonte", ultimaReg.path("fonte").asText()).put("data", ultimaReg.path("data").asText()).put("total", rr.validas.size());
            ArrayNode arr = ok.putArray("regioes");
            for (ResRegiao x : rr.validas) arr.addObject().put("nome", x.nome).put("codigo", x.codigo).put("cim", x.cim);
            Canal.emitir("map.regioes.validado", "DGT", om.writeValueAsString(ok));
        }
        return rr == null ? null : rr.validas;
    }
}
