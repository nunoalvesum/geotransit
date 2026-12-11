// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no: no de ingestao)
// Papel (pattern): Data sink writer: posicoes dos veiculos
// Objeto(s) 4SRS:  {0a.2.1.d} dados de posicoes dos veiculos; passo F4 do {0a.4.6.c} (M2 9.2, pipe P6a): grava os dados validados
// UC folha (M2):   4.6 (passo F4); dados do 2.1
// Requisitos:      FUN-09, INT-06
// Decisoes:        DC1, DC7
// Entrada (pipe):  map.tempo-real.validado
// Saida (pipe):    MySQL (veiculo_posicao)
// Nota:            - (parte de MapGravar, dividido por tipo de dado; ver docs/rastreabilidade-codigo.md)
// ----------------------------------------------------------------------------------------------------------------------

// GravarTempoReal.java - map.tempo-real.validado -> veiculo_posicao

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

public class GravarTempoReal extends GravarSql {

    // ------------------------------------------------------------------ tempo real  ({0a.2.1.d}; FUN-09, INT-06)
    // O feed da MobiBus nao traz o atraso em segundos, so a hora prevista (epoch) na proxima paragem. Atraso = hora prevista (hora de Lisboa) - hora do horario dessa viagem nessa paragem.
    static Integer atrasoPelaHora(Connection c, String aut, JsonNode a) throws SQLException {
        if (!a.hasNonNull("horaPrevista") || !a.hasNonNull("paragem")) return null;
        List<String[]> r = q(c, 1, "SELECT TIME_TO_SEC(h.hora_chegada) FROM horario_paragem h JOIN viagem x ON x.id = h.viagem_id JOIN paragem p ON p.id = h.paragem_id "
            + "JOIN conjunto_versao v ON v.id = x.versao_id JOIN autoridade au ON au.id = v.autoridade_id "
            + "WHERE au.codigo = ? AND v.tipo = 'horarios' AND v.ativa = 1 AND x.id_externo = ? AND p.id_externo = ? LIMIT 1", aut, cut(a.path("viagem").asText(), 64), cut(a.path("paragem").asText(), 64));
        if (r.isEmpty() || r.get(0)[0] == null) return null;
        int prev = ZonedDateTime.ofInstant(Instant.ofEpochSecond(a.path("horaPrevista").asLong()), ZoneId.of("Europe/Lisbon")).toLocalTime().toSecondOfDay();
        int d = prev - (int) Double.parseDouble(r.get(0)[0]);
        if (d > 43200) d -= 86400; else if (d < -43200) d += 86400;          // viagens que passam da meia-noite
        return Math.abs(d) > 6 * 3600 ? null : d;
    }
    static void tempoReal(Connection c, JsonNode m) throws Exception {
        String aut = m.path("autoridade").asText(), tipo = m.path("tipo").asText();
        c.setAutoCommit(false);
        try {
            boolean sim = "simulado".equals(m.path("dado").asText());                       // vindo do gateway simulado: tipo "simulado", fornecimento proprio
            String tp = sim ? "simulado" : "observado";
            long fid = sim ? fornecimentoSimulado(c, autoridade(c, aut)) : fornecimento(c, autoridade(c, aut));
            if (sim) x(c, "UPDATE fornecimento SET ultima_atualizacao_valida = ? WHERE id = ?", ts(m.get("recebidoEm")), fid);
            if (m.hasNonNull("fornecimentoId")) x(c, "UPDATE fornecimento SET ultima_atualizacao_valida = ? WHERE id = ?", ts(m.get("recebidoEm")), m.get("fornecimentoId").asLong());   // gateway configurado
            if (tipo.equals("veiculos")) {
                int n = 0;
                x(c, "CREATE TEMPORARY TABLE IF NOT EXISTS tmp_veiculo (veiculo_id VARCHAR(64) NOT NULL PRIMARY KEY)");
                x(c, "DELETE FROM tmp_veiculo");
                try (Lote l = new Lote(c, "INSERT INTO veiculo_posicao(fornecimento_id, veiculo_id, rota_id_externo, viagem_id_externo, proxima_paragem_id_externo, posicao, tipo, atualizada_em) "
                        + "VALUES (?, ?, ?, ?, ?, " + GEO + ", '" + tp + "', ?) ON DUPLICATE KEY UPDATE rota_id_externo = VALUES(rota_id_externo), "
                        + "viagem_id_externo = VALUES(viagem_id_externo), proxima_paragem_id_externo = VALUES(proxima_paragem_id_externo), posicao = VALUES(posicao), "
                        + "tipo = '" + tp + "', atualizada_em = VALUES(atualizada_em)");
                     Lote t = new Lote(c, "INSERT IGNORE INTO tmp_veiculo(veiculo_id) VALUES (?)")) {
                    String recebido = ts(m.get("recebidoEm"));
                    for (JsonNode v : m.path("veiculos")) {
                        String id = cut(v.path("veiculo").asText(), 64);
                        if (id.isEmpty() || !v.has("lat") || !v.has("lon")) continue;
                        l.add(fid, id, v.hasNonNull("rota") ? cut(v.path("rota").asText(), 64) : null, v.hasNonNull("viagem") ? cut(v.path("viagem").asText(), 64) : null,
                              v.hasNonNull("paragem") ? cut(v.path("paragem").asText(), 64) : null,
                              "POINT(" + v.path("lon").asDouble() + " " + v.path("lat").asDouble() + ")", v.has("quando") ? ts(v.get("quando")) : recebido);
                        t.add(id);
                        n++;
                    }
                }
                // o que ja nao aparece no feed mantem a ultima posicao ate 10 min (como no servidor): num terminal o GPS cala-se ate a proxima partida
                x(c, "DELETE FROM veiculo_posicao WHERE fornecimento_id = ? AND tipo = '" + tp + "' AND veiculo_id NOT IN (SELECT veiculo_id FROM tmp_veiculo) AND atualizada_em < NOW() - INTERVAL 10 MINUTE", fid);
                c.commit();
                log("tempo real " + aut + ": " + n + " veiculos");
            } else if (tipo.equals("atrasos")) {
                int n = 0;
                for (JsonNode a : m.path("atrasos")) {
                    if (!a.hasNonNull("viagem")) continue;
                    // INT-06: o atraso vem do feed (atrasoSeg) ou, quando o feed so da a hora prevista na paragem (a MobiBus), calcula-se: hora prevista - hora do horario
                    Integer atr = a.hasNonNull("atrasoSeg") ? Integer.valueOf(a.path("atrasoSeg").asInt()) : atrasoPelaHora(c, aut, a);
                    if (atr == null) continue;
                    x(c, "UPDATE veiculo_posicao SET atraso_s = ? WHERE fornecimento_id = ? AND viagem_id_externo = ?", atr, fid, cut(a.path("viagem").asText(), 64));
                    n++;
                }
                c.commit();
                log("tempo real " + aut + ": " + n + " atrasos");
            } else c.rollback();
        } catch (Exception e) { c.rollback(); throw e; }
    }

}
