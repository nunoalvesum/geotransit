// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (nos: no de ingestao / importador do MAP / canais de mensagens)
// Papel (pattern): Data source simulada (faz de gateway de operador; ambiente de teste)
// Objeto(s) 4SRS:  simula o gateway externo que a interface {0a.4.5.i} receberia; entra no pipeline pelo mesmo canal que o tempo real do MAP
// UC folha (M2):   4.5 (gateway simulado do ambiente de teste); 2.1 (A1: dados simulados no mapa)
// Requisitos:      FUN-06, FUN-09, FUN-10, SUP-03, CON-04
// Decisoes:        DC7
// Entrada (pipe):  horario na BD (so SELECT)
// Saida (pipe):    map.tempo-real (fonte "gateway-simulado", tipo "simulado")
// Nota:            a receção de gateways reais ({0a.4.5.i}) ainda nao existe no codigo; ver docs/rastreabilidade-codigo.md
// ----------------------------------------------------------------------------------------------------------------------
// GatewaySimulado.java  -  gateway de teste do protótipo (DC7, FUN-06, FUN-10, UC04 A2)
//
// Faz de gateway de uma autoridade que nao tem tempo real: pega nas viagens que, pelo horario, estao a circular agora e acrescenta-lhes atrasos SIMULADOS.
// Envia o resultado como um feed GTFS-Realtime (vehicle_positions + trip_updates) para o Kafka (map.tempo-real), com fonte "gateway-simulado".
// Dai segue o mesmo caminho dos dados reais: ValidarTempoReal valida e marca o tipo "simulado" (nunca "observado") -> MapGravar grava em veiculo_posicao
// com o fornecimento simulado (separado do real, DC7).
//   planeado = a hora a que o autocarro devia chegar (o horario);  simulado = essa viagem com atrasos simulados.
//
// Autoridades: todas as que tem horario ativo na BD, menos as que ja tem tempo real verdadeiro (GATEWAY_SIMULADO_EXCETO, por omissao cm-braga: nao se mistura
// simulado com real, DC7). GATEWAY_SIMULADO_AUT (lista separada por virgulas) limita-o a essas. GATEWAY_SIMULADO_PARAR (lista) faz o gateway dessas autoridades
// deixar de enviar (demonstra a supervisao: 60 s depois o fornecimento fica "desatualizado" e o mapa volta aos veiculos planeados). Ritmo: 15 s (a rota "tempo-real" do Camel em Ingestao.java).
// Le o horario da BD (so SELECT). O atraso de cada viagem e deterministico (mesma viagem, mesma hora = mesmo atraso) e varia devagar.
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;

public class GatewaySimulado {
    static final String SO = System.getenv().getOrDefault("GATEWAY_SIMULADO_AUT", "");
    static final Set<String> EXCETO = new HashSet<>(Arrays.asList(System.getenv().getOrDefault("GATEWAY_SIMULADO_EXCETO", "cm-braga").split("\\s*,\\s*")));
    static final Set<String> PARAR = new HashSet<>(Arrays.asList(System.getenv().getOrDefault("GATEWAY_SIMULADO_PARAR", "").split("\\s*,\\s*")));   // autoridades cujo gateway "deixa de responder" (demonstracao de FUN-11: passam a desatualizado)
    // Demonstracao da falha A MEIO, sem reiniciar nada: o ficheiro parar-gateway.txt (pasta da ingestao) e lido a cada envio (15 s).
    // Uma autoridade por linha (ex.: cm-vila-nova-de-famalicao) -> esse gateway deixa de enviar; apagar a linha (ou o ficheiro) -> volta a enviar.
    static final java.nio.file.Path FICHEIRO_PARAR = java.nio.file.Paths.get("parar-gateway.txt");
    static Set<String> paradosAntes = new HashSet<>();
    static Set<String> parados() {
        Set<String> r = new HashSet<>(PARAR); r.remove("");
        try { if (java.nio.file.Files.exists(FICHEIRO_PARAR)) for (String l : java.nio.file.Files.readAllLines(FICHEIRO_PARAR)) { l = l.replace("\uFEFF", "").trim(); if (!l.isEmpty() && !l.startsWith("#")) r.add(l); } }
        catch (Exception e) { }
        if (!r.equals(paradosAntes)) { log("gateways parados: " + (r.isEmpty() ? "nenhum" : String.join(", ", r))); paradosAntes = r; }
        return r;
    }
    static final String FONTE = "gateway-simulado";
    static final String[] DIA = { "segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo" };

    static class Viag { String id, rota; String[] paragem; double[] lat, lon; int[] cheg, part; }
    static Map<String, List<Viag>> viagens = new LinkedHashMap<>();       // por autoridade
    static String cargaDe = "";            // data + hora da ultima carga (recarrega de hora a hora e quando o dia muda)
    static boolean canal = false, semDados = false; static long ultimoAtraso30 = -1;
    static final ObjectMapper om = new ObjectMapper();

    static void log(String m) { System.out.println("[" + LocalTime.now().toString().substring(0, 8) + "] gateway simulado: " + m); }

    // ---- horario de hoje (so SELECT) -------------------------------------------------------------------------------------------------------------
    static List<String> autoridades() throws Exception {
        List<String> l = new ArrayList<>();
        // as consultas sao feitas pelo Camel (camel-sql) sobre o bean #geotransitLeitura (DC13)
        for (String[] r : Canal.consultar("geotransitLeitura", 1, "SELECT DISTINCT a.codigo FROM conjunto_versao v JOIN autoridade a ON a.id = v.autoridade_id WHERE v.tipo = 'horarios' AND v.ativa = 1 ORDER BY a.codigo")) l.add(r[0]);
        if (!SO.isBlank()) { List<String> so = Arrays.asList(SO.split("\\s*,\\s*")); l.retainAll(so); }
        l.removeAll(EXCETO);
        return l;
    }

    static void carregar(LocalDate hoje) throws Exception {
        String dia = DIA[hoje.getDayOfWeek().getValue() - 1], d = hoje.toString();
        String base = "SELECT x.id_externo AS viagem, r.id_externo AS rota, p.id_externo AS paragem, ST_Latitude(p.posicao) AS lat, ST_Longitude(p.posicao) AS lon, "
            + "TIME_TO_SEC(h.hora_chegada) AS cheg, TIME_TO_SEC(h.hora_partida) AS part "
            + "FROM viagem x JOIN rota r ON r.id = x.rota_id JOIN horario_paragem h ON h.viagem_id = x.id JOIN paragem p ON p.id = h.paragem_id "
            + "JOIN conjunto_versao v ON v.id = x.versao_id JOIN autoridade a ON a.id = v.autoridade_id "
            + "WHERE a.codigo = ? AND v.tipo = 'horarios' AND v.ativa = 1 AND (";
        String comExcecoes = base + "(EXISTS (SELECT 1 FROM servico_calendario sc WHERE sc.versao_id = x.versao_id AND sc.servico_id = x.servico_id AND ? BETWEEN sc.data_inicio AND sc.data_fim AND sc." + dia + " = 1) "
            + "AND NOT EXISTS (SELECT 1 FROM servico_excecao e WHERE e.versao_id = x.versao_id AND e.servico_id = x.servico_id AND e.data = ? AND e.tipo = 2)) "
            + "OR EXISTS (SELECT 1 FROM servico_excecao e WHERE e.versao_id = x.versao_id AND e.servico_id = x.servico_id AND e.data = ? AND e.tipo = 1)) ORDER BY x.id, h.sequencia";
        String semExcecoes = base + "EXISTS (SELECT 1 FROM servico_calendario sc WHERE sc.versao_id = x.versao_id AND sc.servico_id = x.servico_id AND ? BETWEEN sc.data_inicio AND sc.data_fim AND sc." + dia + " = 1)) ORDER BY x.id, h.sequencia";
        Map<String, List<Viag>> todas = new LinkedHashMap<>();
        for (String AUT : autoridades()) {
            List<Viag> nova = new ArrayList<>();
            List<String[]> linhas;
            try { linhas = Canal.consultar("geotransitLeitura", 7, comExcecoes, AUT, d, d, d); }
            catch (Exception e) { linhas = Canal.consultar("geotransitLeitura", 7, semExcecoes, AUT, d); }   // BD sem db/02_servico_excecao.sql
            String atual = null; List<Object[]> buf = new ArrayList<>(); String rota = null;
            for (String[] r : linhas) {
                String t = r[0];
                if (!t.equals(atual)) { fechar(nova, atual, rota, buf); atual = t; buf.clear(); rota = r[1]; }
                buf.add(new Object[] { r[2], Double.parseDouble(r[3]), Double.parseDouble(r[4]), (int) Double.parseDouble(r[5]), (int) Double.parseDouble(r[6]) });
            }
            fechar(nova, atual, rota, buf);
            todas.put(AUT, nova);
            log(AUT + ": " + nova.size() + " viagens do horario de hoje");
        }
        viagens = todas;
    }

    static void fechar(List<Viag> out, String id, String rota, List<Object[]> b) {
        if (id == null || b.size() < 2) return;
        Viag v = new Viag(); v.id = id; v.rota = rota; int n = b.size();
        v.paragem = new String[n]; v.lat = new double[n]; v.lon = new double[n]; v.cheg = new int[n]; v.part = new int[n];
        for (int i = 0; i < n; i++) { Object[] o = b.get(i); v.paragem[i] = (String) o[0]; v.lat[i] = (Double) o[1]; v.lon[i] = (Double) o[2]; v.cheg[i] = (Integer) o[3]; v.part[i] = (Integer) o[4]; }
        out.add(v);
    }

    // ---- atraso simulado: por viagem, deterministico e a variar devagar (de -60 s a uns 6 min), em passos de 15 s ----------------------------------
    static int atrasoS(String viagem, long epoch) {
        int h = viagem.hashCode() * 0x9E3779B1; h ^= h >>> 15;
        double base = Math.floorMod(h, 240) - 60;                  // atraso "de base" da viagem: -60 a +179 s
        double amp = 40 + Math.floorMod(h >>> 8, 80);              // oscila 40 a 119 s
        double fase = Math.floorMod(h >>> 16, 628) / 100.0;
        double d = base + amp * Math.sin(2 * Math.PI * epoch / 1200.0 + fase);
        return (int) (Math.round(d / 15.0) * 15);
    }

    // ---- protobuf (so o que o ValidarTempoReal le) -----------------------------------------------------------------------------------------------------
    static void varint(ByteArrayOutputStream o, long v) { while ((v & ~0x7FL) != 0) { o.write((int) ((v & 0x7F) | 0x80)); v >>>= 7; } o.write((int) v); }
    static void tag(ByteArrayOutputStream o, int campo, int tipo) { varint(o, ((long) campo << 3) | tipo); }
    static void texto(ByteArrayOutputStream o, int campo, String s) { byte[] b = s.getBytes(StandardCharsets.UTF_8); tag(o, campo, 2); varint(o, b.length); o.write(b, 0, b.length); }
    static void sub(ByteArrayOutputStream o, int campo, ByteArrayOutputStream s) { byte[] b = s.toByteArray(); tag(o, campo, 2); varint(o, b.length); o.write(b, 0, b.length); }
    static void num(ByteArrayOutputStream o, int campo, long v) { tag(o, campo, 0); varint(o, v); }
    static void f32(ByteArrayOutputStream o, int campo, float f) { tag(o, campo, 5); int x = Float.floatToIntBits(f); for (int i = 0; i < 4; i++) o.write((x >>> (8 * i)) & 0xff); }

    static ByteArrayOutputStream cabecalho(long ts) {
        ByteArrayOutputStream f = new ByteArrayOutputStream(), h = new ByteArrayOutputStream();
        texto(h, 1, "2.0"); num(h, 2, 0); num(h, 3, ts); sub(f, 1, h);
        return f;
    }
    static ByteArrayOutputStream viagemRota(Viag v) { ByteArrayOutputStream t = new ByteArrayOutputStream(); texto(t, 1, v.id); texto(t, 5, v.rota); return t; }

    static void enviar(String AUT, String tipo, byte[] feed) throws Exception {
        ObjectNode m = om.createObjectNode();
        m.put("fonte", FONTE).put("autoridade", AUT).put("tipo", tipo).put("recurso", "Gateway simulado (horário + atrasos simulados)")
         .put("recebidoEm", Instant.now().toString()).put("base64", Base64.getEncoder().encodeToString(feed));
        Canal.enviar("map.tempo-real", AUT + "|" + tipo, om.writeValueAsString(m));
    }

    /** TM8 / FIA-02: um feed de veiculos com UM veiculo de latitude 999 (fora de Portugal), igual em tudo ao do gateway simulado. Devolve o id do veiculo. */
    static String injetarInvalido(String aut) throws Exception {
        long epoch = Instant.now().getEpochSecond(); if (epoch % 15 == 0) epoch++;     // hora diferente da do gateway (de 15 em 15 s), senao a validacao diz "sem novidades"
        String id = "tm8-invalido";
        ByteArrayOutputStream veic = cabecalho(epoch), e = new ByteArrayOutputStream(), vp = new ByteArrayOutputStream(), pos = new ByteArrayOutputStream(), ve = new ByteArrayOutputStream();
        texto(e, 1, id);
        f32(pos, 1, 999f); f32(pos, 2, -8.42f); sub(vp, 2, pos);
        num(vp, 5, epoch); texto(ve, 1, id); sub(vp, 8, ve);
        sub(e, 4, vp); sub(veic, 2, e);
        enviar(aut, "veiculos", veic.toByteArray());
        return id;
    }

    /** Uma passagem (de 15 em 15 s, rota "tempo-real" do Camel). Devolve 0 se correu bem. */
    static synchronized int executar() throws Exception {
        ZonedDateTime agora = ZonedDateTime.now();
        String carga = agora.toLocalDate() + "T" + agora.getHour();
        if (!carga.equals(cargaDe)) {
            try { carregar(agora.toLocalDate()); cargaDe = carga; semDados = false; }
            catch (Exception e) { if (!semDados) log("nao consegui ler o horario da BD: " + e.getMessage()); semDados = true; cargaDe = ""; return 1; }
        }
        if (viagens.values().stream().allMatch(List::isEmpty)) { if (!semDados) log("nenhuma autoridade tem horario ativo para hoje: nada a simular"); semDados = true; return 0; }
        long epoch = agora.toEpochSecond(); epoch -= epoch % 15;                         // a posicao so muda de 15 em 15 s, como no feed real
        int s = agora.toLocalTime().toSecondOfDay(); s -= s % 15;
        boolean mandaAtrasos = epoch / 30 != ultimoAtraso30;
        if (!canal) { Canal.abrir(); canal = true; }
        Set<String> parados = parados();
        for (Map.Entry<String, List<Viag>> en : viagens.entrySet()) {
        String AUT = en.getKey();
        if (parados.contains(AUT)) continue;                                            // gateway parado de proposito: nao envia nada
        ByteArrayOutputStream veic = cabecalho(epoch), atr = cabecalho(epoch);
        int n = 0;
        for (Viag v : en.getValue()) {
            int atraso = atrasoS(v.id, epoch - epoch % 30), tt = s - atraso;     // o atraso so muda de 30 em 30 s, como os atrasos do feed real                        // posicao que o horario daria ha "atraso" segundos
            int k = v.cheg.length;
            if (tt < v.part[0] || tt > v.cheg[k - 1]) continue;                        // fora de circulacao
            int i = 0; while (i < k - 2 && v.cheg[i + 1] <= tt) i++;
            double f = 0; boolean parado = tt <= v.part[i];
            if (!parado) { int dur = v.cheg[i + 1] - v.part[i]; f = dur > 0 ? Math.min(1, (tt - v.part[i]) / (double) dur) : 1; }
            double lat = v.lat[i] + (v.lat[i + 1] - v.lat[i]) * f, lon = v.lon[i] + (v.lon[i + 1] - v.lon[i]) * f;
            String seguinte = parado ? v.paragem[i] : v.paragem[i + 1];
            String idVeiculo = "sim-" + v.id;
            ByteArrayOutputStream e = new ByteArrayOutputStream(), vp = new ByteArrayOutputStream(), pos = new ByteArrayOutputStream(), ve = new ByteArrayOutputStream();
            texto(e, 1, idVeiculo);
            sub(vp, 1, viagemRota(v)); f32(pos, 1, (float) lat); f32(pos, 2, (float) lon); sub(vp, 2, pos);
            num(vp, 4, parado ? 1 : 2); num(vp, 5, epoch); texto(vp, 7, seguinte); texto(ve, 1, idVeiculo); sub(vp, 8, ve);
            sub(e, 4, vp); sub(veic, 2, e);
            ByteArrayOutputStream e2 = new ByteArrayOutputStream(), tu = new ByteArrayOutputStream();
            texto(e2, 1, idVeiculo);
            sub(tu, 1, viagemRota(v)); num(tu, 4, epoch); num(tu, 5, atraso);        // atraso da viagem (campo delay), negativo = adiantado
            sub(e2, 3, tu); sub(atr, 2, e2);
            n++;
        }
        if (n == 0 && !mandaAtrasos) continue;
        enviar(AUT, "veiculos", veic.toByteArray());
        if (mandaAtrasos) enviar(AUT, "atrasos", atr.toByteArray());   // atrasos de 30 em 30 s (veiculos de 15 em 15 s), o ritmo do feed real
        log(AUT + ": " + n + " viagens em circulacao, com atrasos simulados");
        }
        if (mandaAtrasos) ultimoAtraso30 = epoch / 30;
        return 0;
    }
}
