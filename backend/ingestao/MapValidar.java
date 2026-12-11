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
// Pacote (M2):     Ingestao de dados (nos: no de ingestao / importador do MAP / canais de mensagens)
// Papel (pattern): Orquestrador do passo de validacao (chama os filters ValidarRegioes, ValidarGtfs e ValidarTemas) + funcoes comuns
// Objeto(s) 4SRS:  {0a.4.6.c} validacao e normalizacao; destinos {0a.1.1.d}, {0a.1.4.d}, {0a.4.1.d} (estado)
// UC folha (M2):   4.6 (alimenta o 1.1, 1.4 e 5.1)
// Requisitos:      FIA-02, FUN-02, FUN-09, FUN-11, DES-04
// Decisoes:        DC1, DC2, DC4, DC9
// Entrada (pipe):  map.gtfs, map.temas, map.regioes
// Saida (pipe):    map.gtfs.validado, map.temas.validado, map.regioes.validado, map.rejeitados, map.estado
// Nota:            o tempo real esta em ValidarTempoReal.java
// ----------------------------------------------------------------------------------------------------------------------
// Objeto 4.6 do 4SRS: "validar e normalizar dados" ({0a.4.6.c}).
// Le map.gtfs (entregue pela importacao 4.4), valida, e escreve em map.gtfs.validado (valido)
// e map.rejeitados (invalido + motivo). Nao guarda estado proprio e pode ter replicas (DC2, DES-04).
// Tambem valida os temas do MAP (map.temas -> map.temas.validado): carregadores e estacionamento, convertidos para pontos
// com nome, tipo, latitude, longitude e atributos (objeto 1.4 do 4SRS: dados de temas do MAP).
// Marca o tipo de dado ("planeado") nos horarios e nos temas, como pede a DC2 / FUN-09.
// Valida tambem os limites das regioes (map.regioes -> map.regioes.validado), regra 5.4, e com eles da a regiao a cada paragem, rota e ponto.
// Regista em map.estado o estado, a validade (data em que acaba) e o ultimo erro de cada fornecimento ({0a.4.1.d}).
// Falta nos temas: historico de versoes (FUN-02). Licenca (CON-01): decidido deixar de fora por agora.
// Correr: java -cp "C:\kafka\libs\*" MapValidar.java
public class MapValidar {
    // Funcoes comuns aos filters de validacao (ValidarGtfs, ValidarTemas, ValidarRegioes, ValidarTempoReal).
    static boolean emPortugal(double lat, double lon) { return lat >= 36 && lat <= 43 && lon >= -10 && lon <= -6; }

    // 4.6 · {0a.4.1.d}: a validacao regista no fornecimento a data da ultima atualizacao valida, a validade dos horarios, o estado
    // "a atualizar" e o motivo dos dados recusados (FIA-03, FUN-11, DC4). Vai pelo topico map.estado.
    static void estadoFornecimento(ObjectMapper om, String aut, String tipo, String recurso, String data,
                                   String validadeAte, Map<String, Integer> erros) throws Exception {
        estadoFornecimento(om, aut, tipo, recurso, data, validadeAte, erros, null);
    }
    // "ficheiro|motivo" + total + exemplos ("linha N: valor") -> "ficheiro, linha N: motivo [valor] (total)"
    static String textoErro(String chave, int total, Map<String, List<String>> exemplos) {
        String[] fm = chave.split("\\|", 2);
        String linha = "", valor = "";
        List<String> exs = exemplos == null ? null : exemplos.get(chave);
        if (exs != null && !exs.isEmpty()) {
            String x = exs.get(0);
            if (x.startsWith("linha ") && x.contains(": ")) { linha = ", " + x.substring(0, x.indexOf(": ")); x = x.substring(x.indexOf(": ") + 2); }
            if (!x.isBlank()) valor = " [" + x + "]";
        }
        return fm[0] + linha + ": " + (fm.length > 1 ? fm[1] : fm[0]) + valor + " (" + total + ")";
    }
    // ultimo erro no formato "ficheiro, linha N: motivo [valor] (total)"; o servidor separa-o em campos para o painel (UC05 passo 3, USA-04)
    static void estadoFornecimento(ObjectMapper om, String aut, String tipo, String recurso, String data,
                                   String validadeAte, Map<String, Integer> erros, Map<String, List<String>> exemplos) throws Exception {
        ObjectNode o = om.createObjectNode();
        o.put("fonte", "MAP").put("autoridade", aut).put("tipo", tipo).put("recurso", recurso).put("estado", "a_atualizar")
         .put("ultimaAtualizacaoValida", data).put("quando", Instant.now().toString());
        if (validadeAte != null && !validadeAte.isEmpty()) o.put("validadeAte", validadeAte);     // o painel (5.1) e que compara com os 15 dias (regra 5.3)
        ArrayNode ex = o.putArray("erros");
        String ultimo = null;
        for (var e : erros.entrySet()) {
            String[] fm = e.getKey().split("\\|", 2);
            ex.addObject().put("ficheiro", fm[0]).put("motivo", fm.length > 1 ? fm[1] : fm[0]).put("total", e.getValue());
            if (ultimo == null) ultimo = textoErro(e.getKey(), e.getValue(), exemplos);
        }
        if (ultimo != null) o.put("motivo", ultimo);                    // ultimo erro, para o painel (UC05 passo 3)
        Canal.enviar("map.estado", aut, om.writeValueAsString(o));
    }

    // Leitura de campos e numeros (GTFS, temas e regioes).
    static String g(String[] f, int i) { return i >= 0 && i < f.length ? f[i].trim() : ""; }
    static Double num(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return null; } }

    // Conversao de coordenadas (ficheiros .prj/.shp dos temas e das regioes).
    static double prjNum(String prj, String nome, double def) {
        java.util.regex.Matcher m = Pattern.compile("(?i)PARAMETER\\[\"" + nome + "\",\\s*([-0-9.eE]+)\\]").matcher(prj);
        return m.find() ? Double.parseDouble(m.group(1)) : def;
    }
    // Devolve (x,y) -> (lon,lat) em graus; null se o sistema de coordenadas nao for suportado.
    static java.util.function.Function<double[], double[]> conversor(String prj) {
        if (prj == null || prj.isBlank()) return v -> v;
        String u = prj.toUpperCase();
        if (!u.contains("PROJCS")) return u.contains("GEOGCS") ? v -> v : null;
        if (!u.contains("TRANSVERSE_MERCATOR") || !(u.contains("METRE") || u.contains("METER"))) return null;
        java.util.regex.Matcher sm = Pattern.compile("(?i)SPHEROID\\[\"[^\"]*\",\\s*([0-9.]+),\\s*([0-9.]+)").matcher(prj);
        if (!sm.find()) return null;
        final double a = Double.parseDouble(sm.group(1)), f = 1 / Double.parseDouble(sm.group(2));
        final double fe = prjNum(prj, "False_Easting", 0), fn = prjNum(prj, "False_Northing", 0),
            lon0 = Math.toRadians(prjNum(prj, "Central_Meridian", 0)), k0 = prjNum(prj, "Scale_Factor", 1),
            lat0 = Math.toRadians(prjNum(prj, "Latitude_Of_Origin", 0));
        final double e2 = 2 * f - f * f, ep2 = e2 / (1 - e2);
        final double e4 = e2 * e2, e6 = e4 * e2;
        java.util.function.DoubleUnaryOperator arco = p -> a * ((1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256) * p
            - (3 * e2 / 8 + 3 * e4 / 32 + 45 * e6 / 1024) * Math.sin(2 * p) + (15 * e4 / 256 + 45 * e6 / 1024) * Math.sin(4 * p)
            - (35 * e6 / 3072) * Math.sin(6 * p));
        final double m0 = arco.applyAsDouble(lat0);
        final double e1 = (1 - Math.sqrt(1 - e2)) / (1 + Math.sqrt(1 - e2));
        return v -> {
            double mm = m0 + (v[1] - fn) / k0;
            double mu = mm / (a * (1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256));
            double p1 = mu + (3 * e1 / 2 - 27 * Math.pow(e1, 3) / 32) * Math.sin(2 * mu) + (21 * e1 * e1 / 16 - 55 * Math.pow(e1, 4) / 32) * Math.sin(4 * mu)
                + (151 * Math.pow(e1, 3) / 96) * Math.sin(6 * mu) + (1097 * Math.pow(e1, 4) / 512) * Math.sin(8 * mu);
            double s = Math.sin(p1), cs = Math.cos(p1), tn = Math.tan(p1);
            double c1 = ep2 * cs * cs, t1 = tn * tn, n1 = a / Math.sqrt(1 - e2 * s * s), r1 = a * (1 - e2) / Math.pow(1 - e2 * s * s, 1.5);
            double d = (v[0] - fe) / (n1 * k0);
            double lat = p1 - (n1 * tn / r1) * (d * d / 2 - (5 + 3 * t1 + 10 * c1 - 4 * c1 * c1 - 9 * ep2) * Math.pow(d, 4) / 24
                + (61 + 90 * t1 + 298 * c1 + 45 * t1 * t1 - 252 * ep2 - 3 * c1 * c1) * Math.pow(d, 6) / 720);
            double lon = lon0 + (d - (1 + 2 * t1 + c1) * Math.pow(d, 3) / 6
                + (5 - 2 * c1 + 28 * t1 - 3 * c1 * c1 + 8 * ep2 + 24 * t1 * t1) * Math.pow(d, 5) / 120) / cs;
            return new double[] { Math.toDegrees(lon), Math.toDegrees(lat) };
        };
    }
    // Sistema de coordenadas oficial de Portugal continental (ETRS89 / PT-TM06, EPSG:3763)
    static final String PT_TM06 = "PROJCS[\"ETRS_1989_Portugal_TM06\",GEOGCS[\"GCS_ETRS_1989\",DATUM[\"D_ETRS_1989\",SPHEROID[\"GRS_1980\",6378137.0,298.257222101]],"
        + "PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]],PROJECTION[\"Transverse_Mercator\"],PARAMETER[\"False_Easting\",0.0],"
        + "PARAMETER[\"False_Northing\",0.0],PARAMETER[\"Central_Meridian\",-8.13310833333333],PARAMETER[\"Scale_Factor\",1.0],"
        + "PARAMETER[\"Latitude_Of_Origin\",39.6682583333333],UNIT[\"Meter\",1.0]]";

    public static void main(String[] a) throws Exception { System.exit(executar(a)); }

    /** Corre o validador (usado por main e pela rota do Camel em Ingestao.java): regioes -> horarios -> temas. Devolve 0 se correu bem. */
    static int executar(String[] a) throws Exception {
        JsonFactory jf = JsonFactory.builder().streamReadConstraints(
            StreamReadConstraints.builder().maxStringLength(Integer.MAX_VALUE).build()).build();
        ObjectMapper om = new ObjectMapper(jf);
        Canal.abrir();                       // o Kafka e lido e escrito pelo Camel (Canal)
        try {
            List<ValidarRegioes.ResRegiao> regs = ValidarRegioes.executar(om);   // 4.6 / regra 5.4: usadas abaixo para dar regiao a paragens, rotas e pontos
            System.out.println();
            ValidarGtfs.executar(om, regs);
            ValidarTemas.executar(om, regs);
            System.out.println("Fim.");
        } finally { Canal.fechar(); }
        return 0;
    }
}
