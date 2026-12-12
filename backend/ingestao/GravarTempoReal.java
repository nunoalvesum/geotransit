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
    // ---- Gravar uma mensagem validada em duas partes, para a rota do Camel (Ingestao.java, "tempo-real-gravar"):
    //   planear(): prepara o que ha a gravar (fornecimento, linhas)    ->  a rota grava com to("sql:...")   ->  concluir(): limpeza, commit e registo
    static final String SQL_IDS = "INSERT IGNORE INTO tmp_veiculo(veiculo_id) VALUES (#)";
    static final String SQL_ATRASO = "UPDATE veiculo_posicao SET atraso_s = # WHERE fornecimento_id = # AND viagem_id_externo = #";
    static class Plano {
        String aut, tipo, tp, sqlPosicoes; long fid; int n;
        List<List<Object>> posicoes = new ArrayList<>(), ids = new ArrayList<>(), atrasos = new ArrayList<>();
        boolean veiculos() { return tipo.equals("veiculos"); }
        boolean temPosicoes() { return !posicoes.isEmpty(); }
        boolean temIds() { return !ids.isEmpty(); }
        boolean temAtrasos() { return !atrasos.isEmpty(); }
        // getters para as expressoes das rotas
        public boolean isTemPosicoes() { return temPosicoes(); }
        public boolean isTemIds() { return temIds(); }
        public boolean isTemAtrasos() { return temAtrasos(); }
        public String getSqlPosicoes() { return sqlPosicoes; }
    }
    static String sqlPosicoes(String tp) {
        return ("INSERT INTO veiculo_posicao(fornecimento_id, veiculo_id, rota_id_externo, viagem_id_externo, proxima_paragem_id_externo, posicao, tipo, atualizada_em) "
            + "VALUES (?, ?, ?, ?, ?, " + GEO + ", '" + tp + "', ?) ON DUPLICATE KEY UPDATE rota_id_externo = VALUES(rota_id_externo), "
            + "viagem_id_externo = VALUES(viagem_id_externo), proxima_paragem_id_externo = VALUES(proxima_paragem_id_externo), posicao = VALUES(posicao), "
            + "tipo = '" + tp + "', atualizada_em = VALUES(atualizada_em)").replace('?', '#');
    }
    /** Devolve null se a mensagem nao e de veiculos nem de atrasos. */
    static Plano planear(Connection c, JsonNode m) throws Exception {
        Plano p = new Plano();
        p.aut = m.path("autoridade").asText(); p.tipo = m.path("tipo").asText();
        if (!p.tipo.equals("veiculos") && !p.tipo.equals("atrasos")) return null;
        boolean sim = "simulado".equals(m.path("dado").asText());                       // vindo do gateway simulado: tipo "simulado", fornecimento proprio
        p.tp = sim ? "simulado" : "observado";
        p.fid = sim ? fornecimentoSimulado(c, autoridade(c, p.aut)) : fornecimento(c, autoridade(c, p.aut));
        if (sim) x(c, "UPDATE fornecimento SET ultima_atualizacao_valida = ? WHERE id = ?", ts(m.get("recebidoEm")), p.fid);
        if (m.hasNonNull("fornecimentoId")) x(c, "UPDATE fornecimento SET ultima_atualizacao_valida = ? WHERE id = ?", ts(m.get("recebidoEm")), m.get("fornecimentoId").asLong());   // gateway configurado
        if (p.veiculos()) {
            x(c, "CREATE TEMPORARY TABLE IF NOT EXISTS tmp_veiculo (veiculo_id VARCHAR(64) NOT NULL PRIMARY KEY)");
            x(c, "DELETE FROM tmp_veiculo");
            p.sqlPosicoes = sqlPosicoes(p.tp);
            String recebido = ts(m.get("recebidoEm"));
            for (JsonNode v : m.path("veiculos")) {
                String id = cut(v.path("veiculo").asText(), 64);
                if (id.isEmpty() || !v.has("lat") || !v.has("lon")) continue;
                p.posicoes.add(new ArrayList<>(Arrays.asList(p.fid, id, v.hasNonNull("rota") ? cut(v.path("rota").asText(), 64) : null, v.hasNonNull("viagem") ? cut(v.path("viagem").asText(), 64) : null,
                      v.hasNonNull("paragem") ? cut(v.path("paragem").asText(), 64) : null,
                      "POINT(" + v.path("lon").asDouble() + " " + v.path("lat").asDouble() + ")", v.has("quando") ? ts(v.get("quando")) : recebido)));
                p.ids.add(new ArrayList<>(Arrays.asList(id)));
                p.n++;
            }
        } else {
            for (JsonNode a : m.path("atrasos")) {
                if (!a.hasNonNull("viagem")) continue;
                // INT-06: o atraso vem do feed (atrasoSeg) ou, quando o feed so da a hora prevista na paragem (a MobiBus), calcula-se: hora prevista - hora do horario
                Integer atr = a.hasNonNull("atrasoSeg") ? Integer.valueOf(a.path("atrasoSeg").asInt()) : atrasoPelaHora(c, p.aut, a);
                if (atr == null) continue;
                p.atrasos.add(new ArrayList<>(Arrays.asList(atr, p.fid, cut(a.path("viagem").asText(), 64))));
                p.n++;
            }
        }
        return p;
    }
    static void concluir(Connection c, Plano p) throws Exception {
        if (p.veiculos()) {
            // o que ja nao aparece no feed mantem a ultima posicao ate 10 min (como no servidor): num terminal o GPS cala-se ate a proxima partida
            x(c, "DELETE FROM veiculo_posicao WHERE fornecimento_id = ? AND tipo = '" + p.tp + "' AND veiculo_id NOT IN (SELECT veiculo_id FROM tmp_veiculo) AND atualizada_em < NOW() - INTERVAL 10 MINUTE", p.fid);
            c.commit();
            log("tempo real " + p.aut + ": " + p.n + " veiculos");
        } else {
            c.commit();
            log("tempo real " + p.aut + ": " + p.n + " atrasos");
        }
    }

    /** Grava uma mensagem sem rota (modo antigo e testes): o mesmo plano, gravado em lotes. */
    static void tempoReal(Connection c, JsonNode m) throws Exception {
        c.setAutoCommit(false);
        try {
            Plano p = planear(c, m);
            if (p == null) { c.rollback(); return; }
            if (p.veiculos()) {
                if (p.temPosicoes()) Canal.sqlLote(c, p.sqlPosicoes.replace('#', '?'), p.posicoes);
                if (p.temIds()) Canal.sqlLote(c, SQL_IDS.replace('#', '?'), p.ids);
            } else if (p.temAtrasos()) Canal.sqlLote(c, SQL_ATRASO.replace('#', '?'), p.atrasos);
            concluir(c, p);
        } catch (Exception e) { c.rollback(); throw e; }
    }

}
