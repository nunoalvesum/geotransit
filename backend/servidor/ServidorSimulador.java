// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no: servidor online, quando a ingestao do PC nao esta a correr)
// Papel (pattern): Data source simulada (faz de gateway de operador; ambiente de teste)
// Objeto(s) 4SRS:  o mesmo papel do GatewaySimulado da ingestao: simula o gateway externo da interface {0a.4.5.i}
// UC folha (M2):   4.5 (gateway simulado do ambiente de teste); 2.1 (A1: dados simulados no mapa)
// Requisitos:      FUN-06, FUN-09, FUN-10, SUP-03, CON-04
// Decisoes:        DC7
// Entrada:         catalogo em memoria (as viagens ativas hoje)
// Saida:           veiculo_posicao (tipo "simulado", fornecimento simulado da autoridade), como faria o GravarTempoReal
// Nota:            online nao ha Kafka nem ingestao a correr; este gateway faz o mesmo que GatewaySimulado + GravarTempoReal, com o MESMO atraso por viagem
// ----------------------------------------------------------------------------------------------------------------------
// ServidorSimulador.java - gateway simulado dentro do servidor (so com SIMULADOR=sim, por omissao desligado)
//
// No PC, o gateway simulado e o GatewaySimulado.java da ingestao (Kafka -> ValidarTempoReal -> GravarTempoReal -> veiculo_posicao).
// No servidor online (Render) a ingestao nao corre, por isso nao havia autocarros simulados: so os planeados, parados no horario.
// Com SIMULADOR=sim o servidor faz esse papel: de 15 em 15 s pega nas viagens que pelo horario estao a circular, aplica-lhes o atraso
// simulado (a mesma formula do GatewaySimulado, por isso a mesma viagem tem o mesmo atraso nos dois sitios) e grava a posicao em
// veiculo_posicao com o fornecimento simulado da autoridade. Dai em diante e tudo igual: ServidorVeiculos le essas linhas.
//   - Desligar o fornecimento simulado (Fontes de dados, UC04/UC05) esconde-os: o servidor so mostra os de fornecimentos "a_atualizar".
//   - GATEWAY_SIMULADO_EXCETO: autoridades que nao se simulam (por omissao cm-braga, como na ingestao; "nenhuma" simula todas).
//   - GATEWAY_SIMULADO_AUT: limita a estas autoridades (lista separada por virgulas).
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class ServidorSimulador extends ServidorBase {
    static final boolean LIGADO = env("SIMULADOR", "nao").equalsIgnoreCase("sim");
    static final Set<String> EXCETO = new HashSet<>(Arrays.asList(env("GATEWAY_SIMULADO_EXCETO", "cm-braga").split("\\s*,\\s*")));
    static final String SO = env("GATEWAY_SIMULADO_AUT", "");
    static final String GEO = "ST_GeomFromText(?, 4326, 'axis-order=long-lat')";   // o mesmo do GravarSql da ingestao
    static final Map<String, Long> fornecimentoDe = new HashMap<>();             // autoridade -> fornecimento simulado
    static volatile String ultimo = "ainda nao correu";

    static void iniciar() {
        if (!LIGADO) return;
        System.out.println("Gateway simulado: ligado (de 15 em 15 s; exceto " + EXCETO + ").");
        Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "gateway-simulado"); t.setDaemon(true); return t; })
            .scheduleWithFixedDelay(() -> {
                try { executar(); }
                catch (Throwable e) { ultimo = "erro: " + e.getMessage(); System.out.println("gateway simulado: " + e.getMessage()); }
            }, 5, 15, TimeUnit.SECONDS);
    }

    // ---- atraso simulado: copia exata de GatewaySimulado.atrasoS (por viagem, deterministico, de -60 s a uns 6 min, em passos de 15 s) ----
    static int atrasoS(String viagem, long epoch) {
        int h = viagem.hashCode() * 0x9E3779B1; h ^= h >>> 15;
        double base = Math.floorMod(h, 240) - 60;
        double amp = 40 + Math.floorMod(h >>> 8, 80);
        double fase = Math.floorMod(h >>> 16, 628) / 100.0;
        double d = base + amp * Math.sin(2 * Math.PI * epoch / 1200.0 + fase);
        return (int) (Math.round(d / 15.0) * 15);
    }

    static boolean simula(String aut) {
        if (EXCETO.contains(aut)) return false;
        if (ServidorTempoReal.ativo(aut)) return false;          // ha autocarros reais desta autoridade a chegar: nao se poe uma copia simulada por cima
        if (SO.isBlank()) return true;
        return Arrays.asList(SO.split("\\s*,\\s*")).contains(aut);
    }

    // o fornecimento simulado da autoridade (DC7: separado do real e do MAP); cria-o como faz a ingestao (GravarSql.fornecimentoSimulado)
    static long fornecimento(Connection db, String aut) throws SQLException {
        Long f = fornecimentoDe.get(aut); if (f != null) return f;
        List<String[]> a = q(db, "SELECT id FROM autoridade WHERE codigo = ?", aut);
        if (a.isEmpty()) return -1;
        String sel = "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'gateway' AND simulado = 1 ORDER BY id LIMIT 1";
        List<String[]> l = q(db, sel, a.get(0)[0]);
        if (l.isEmpty()) {
            x(db, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, endereco, formato, estado) VALUES (?, 'gateway', 1, 'gateway-simulado', 'GTFS-Realtime', 'a_atualizar')", a.get(0)[0]);
            l = q(db, sel, a.get(0)[0]);
        }
        long id = Long.parseLong(l.get(0)[0]); fornecimentoDe.put(aut, id);
        return id;
    }

    /** Uma passagem: grava a posicao de todas as viagens simuladas que estao a circular agora. */
    static synchronized void executar() throws SQLException {
        Catalogo c = cat; if (c == null) return;
        ZonedDateTime agora = ZonedDateTime.now(FUSO);
        long epoch = agora.toEpochSecond(); epoch -= epoch % 15;                    // a posicao so muda de 15 em 15 s, como no feed real
        int s = agora.toLocalTime().toSecondOfDay(); s -= s % 15;
        LocalDate hoje = agora.toLocalDate();
        Timestamp quando = Timestamp.valueOf(agora.toLocalDateTime().withNano(0).minusSeconds(agora.getSecond() % 15));
        Map<String, List<Object[]>> porAut = new LinkedHashMap<>();                  // autoridade -> {veiculo, rota, viagem, paragem, POINT}
        for (Viagem v : c.viagens.values()) {
            Rota r = c.rotas.get(v.rota); if (r == null || !simula(r.aut)) continue;
            int n = v.paragens.length; if (n < 2 || v.ext == null) continue;
            int atraso = atrasoS(v.ext, epoch - epoch % 30), tt = s - atraso;          // o atraso so muda de 30 em 30 s, como no GatewaySimulado
            if (tt < v.partida[0] || tt > v.chegada[n - 1] || !c.ativo(v, hoje)) continue;   // fora de circulacao
            int i = 0; while (i < n - 2 && v.chegada[i + 1] <= tt) i++;
            boolean parado = tt <= v.partida[i]; double f = 0;
            if (!parado) { int dur = v.chegada[i + 1] - v.partida[i]; f = dur > 0 ? Math.min(1, (tt - v.partida[i]) / (double) dur) : 1; }
            Paragem a = c.paragens.get(c.paragemDb.get(v.paragens[i])), b = c.paragens.get(c.paragemDb.get(v.paragens[i + 1]));
            if (a == null || b == null) continue;
            double lat = a.lat + (b.lat - a.lat) * f, lon = a.lng + (b.lng - a.lng) * f;
            Paragem seg = parado ? a : b;
            String pExt = seg.ext.isEmpty() ? null : seg.ext.iterator().next();
            porAut.computeIfAbsent(r.aut, k -> new ArrayList<>()).add(new Object[] { "sim-" + v.ext, r.ext, v.ext, pExt, "POINT(" + lon + " " + lat + ")", atraso });
        }
        int total = 0;
        try (Connection db = ligar()) {
            db.setAutoCommit(false);
            for (Map.Entry<String, List<Object[]>> en : porAut.entrySet()) {
                long fid = fornecimento(db, en.getKey()); if (fid < 0) continue;
                // o fornecimento desligado pelo gestor (UC04) fica desligado: as posicoes continuam a ser gravadas, mas o servidor nao as mostra
                x(db, "UPDATE fornecimento SET ultima_atualizacao_valida = ?, estado = IF(estado = 'desligado', 'desligado', 'a_atualizar') WHERE id = ?", quando, fid);
                List<Object[]> vs = en.getValue();
                for (int k = 0; k < vs.size(); k += 200) {                             // em blocos, para o pedido nao ficar enorme
                    List<Object[]> bloco = vs.subList(k, Math.min(vs.size(), k + 200));
                    StringBuilder sql = new StringBuilder("INSERT INTO veiculo_posicao(fornecimento_id, veiculo_id, rota_id_externo, viagem_id_externo, proxima_paragem_id_externo, posicao, tipo, atraso_s, atualizada_em) VALUES ");
                    for (int j = 0; j < bloco.size(); j++) sql.append(j == 0 ? "" : ",").append("(?, ?, ?, ?, ?, ").append(GEO).append(", 'simulado', ?, ?)");
                    sql.append(" ON DUPLICATE KEY UPDATE rota_id_externo = VALUES(rota_id_externo), viagem_id_externo = VALUES(viagem_id_externo), proxima_paragem_id_externo = VALUES(proxima_paragem_id_externo), "
                        + "posicao = VALUES(posicao), tipo = 'simulado', atraso_s = VALUES(atraso_s), atualizada_em = VALUES(atualizada_em)");
                    try (PreparedStatement ps = db.prepareStatement(sql.toString())) {
                        int p = 1;
                        for (Object[] o : bloco) { ps.setLong(p++, fid); ps.setString(p++, (String) o[0]); ps.setString(p++, (String) o[1]); ps.setString(p++, (String) o[2]); ps.setString(p++, (String) o[3]); ps.setString(p++, (String) o[4]); ps.setInt(p++, (Integer) o[5]); ps.setTimestamp(p++, quando); }
                        ps.executeUpdate();
                    }
                }
                total += vs.size();
            }
            // o que acabou a viagem sai (o GravarTempoReal deixa-o 10 min; aqui sabe-se que acabou, por isso sai logo)
            for (long fid : fornecimentoDe.values()) x(db, "DELETE FROM veiculo_posicao WHERE fornecimento_id = ? AND tipo = 'simulado' AND atualizada_em < ?", fid, quando);
            db.commit();
        }
        ultimo = agora.toLocalTime().withNano(0) + ": " + total + " viagens simuladas em " + porAut.size() + " autoridades";
    }
}
