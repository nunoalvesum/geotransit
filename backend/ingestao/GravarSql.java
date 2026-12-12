// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no: no de ingestao)
// Papel (pattern): Suporte do Data sink writer: SQL, lotes, conversoes e ids partilhados pelas classes Gravar*
// Objeto(s) 4SRS:  escreve {0a.1.1.d}, {0a.1.4.d}, {0a.2.1.d}, {0a.4.1.d} (so utilitarios)
// UC folha (M2):   4.6 (passo F4, utilitarios)
// Requisitos:      FUN-11
// Decisoes:        DC6
// Entrada (pipe):  -
// Saida (pipe):    MySQL
// Nota:            - (parte de MapGravar, dividido por tipo de dado; ver docs/rastreabilidade-codigo.md)
// ----------------------------------------------------------------------------------------------------------------------

// GravarSql.java - utilitarios partilhados pelas classes Gravar* (herdados por estas)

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

public class GravarSql {

    static final DateTimeFormatter D8 = DateTimeFormatter.BASIC_ISO_DATE;
    static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    static final String GEO = "ST_GeomFromText(?, 4326, 'axis-order=long-lat')";
    static final int LOTE = 2000;
    static final Set<String> VERIFICADOS = new HashSet<>();     // cada versao so e confirmada uma vez por execucao

    static void log(String m) { System.out.println("[" + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "] " + m); }

    // ------------------------------------------------------------------ utilitarios de SQL
    // O SQL e executado pelo Apache Camel (componente camel-sql, DC13): ver Canal.sqlConsultar / sqlAtualizar / sqlLote.
    /** O Camel/Spring embrulha o erro da BD; os chamadores continuam a ver o SQLException de sempre. */
    static SQLException sql(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof SQLException se) return se;
        return new SQLException(e.getMessage(), e);
    }
    static List<String[]> q(Connection c, int cols, String sql, Object... a) throws SQLException {
        try { return Canal.sqlConsultar(c, cols, sql, a); } catch (Exception e) { throw sql(e); }
    }
    /** CON-01: poe na versao a licenca que a mensagem traz (o "license_id" do MAP). Devolve true se mudou; sem licenca na mensagem nao toca em nada. */
    static boolean licenca(Connection c, long versao, JsonNode m) throws SQLException {
        String l = m.path("licenca").asText("");
        if (l.isEmpty()) return false;
        List<String[]> a = q(c, 1, "SELECT licenca FROM conjunto_versao WHERE id = ?", versao);
        if (a.isEmpty() || l.equals(a.get(0)[0])) return false;
        x(c, "UPDATE conjunto_versao SET licenca = ? WHERE id = ?", cut(l, 200), versao);
        return true;
    }

    static void x(Connection c, String sql, Object... a) throws SQLException {
        try { Canal.sqlAtualizar(c, sql, a); } catch (Exception e) { throw sql(e); }
    }
    /** Insercao em lotes: guarda as linhas e envia de LOTE em LOTE. */
    static class Lote implements AutoCloseable {
        final Connection c; final String sql; final List<List<Object>> linhas = new ArrayList<>(); int n = 0; long total = 0;
        Lote(Connection c, String sql) throws SQLException { this.c = c; this.sql = sql; }
        void add(Object... a) throws SQLException {
            linhas.add(new ArrayList<>(Arrays.asList(a)));
            if (++n >= LOTE) fecha();
        }
        void fecha() throws SQLException {
            if (n > 0) {
                try { Canal.sqlLote(c, sql, new ArrayList<>(linhas)); } catch (Exception e) { throw sql(e); }
                total += n; n = 0; linhas.clear();
            }
        }
        public void close() throws SQLException { fecha(); }
    }

    static String cut(String s, int n) { return s == null ? null : s.length() <= n ? s : s.substring(0, n); }
    static String dia(String s) { return s != null && s.length() >= 10 ? s.substring(0, 10) : (s == null ? "" : s); }
    static String sha1(String s) throws Exception {
        StringBuilder b = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8))) b.append(String.format("%02x", x));
        return b.toString();
    }
    static String nomeBonito(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1).replace('-', ' ').replace('_', ' '); }
    /** "2026-12-08T10:00:00Z" ou segundos/milissegundos desde 1970 -> "2026-12-08 10:00:00.000" (UTC). */
    static String ts(JsonNode n) {
        try {
            if (n == null || n.isMissingNode() || n.isNull()) return LocalDateTime.now(ZoneOffset.UTC).format(DT);
            if (n.isNumber() || n.asText().matches("\\d+")) {
                long v = n.asLong();
                return LocalDateTime.ofInstant(v > 100_000_000_000L ? Instant.ofEpochMilli(v) : Instant.ofEpochSecond(v), ZoneOffset.UTC).format(DT);
            }
            return LocalDateTime.ofInstant(Instant.parse(n.asText()), ZoneOffset.UTC).format(DT);
        } catch (Exception e) { return LocalDateTime.now(ZoneOffset.UTC).format(DT); }
    }
    /** "20261231" ou "2026-12-31..." -> "2026-12-31"; senao null. */
    static String data(String s) {
        if (s == null) return null;
        s = s.trim();
        try {
            if (s.matches("\\d{8}")) return LocalDate.parse(s, D8).toString();
            if (s.length() >= 10 && s.substring(0, 10).matches("\\d{4}-\\d{2}-\\d{2}")) return LocalDate.parse(s.substring(0, 10)).toString();
        } catch (Exception e) { }
        return null;
    }

    // ------------------------------------------------------------------ preparacao
    static void preparar(Connection c) throws SQLException {
        // O esquema nao tem onde guardar de que importacao veio cada versao; juntamos uma coluna (so uma vez).
        if (q(c, 1, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'conjunto_versao' AND column_name = 'origem'")
                .get(0)[0].equals("0")) {
            x(c, "ALTER TABLE conjunto_versao ADD COLUMN origem VARCHAR(500) NULL COMMENT 'data|recurso(s) do MAP de onde veio esta versao'");
            log("BD: juntei a coluna conjunto_versao.origem");
        }
        if (q(c, 1, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'servico_excecao'").get(0)[0].equals("0"))
            throw new SQLException("falta a tabela servico_excecao: corre db/02_servico_excecao.sql no MySQL");
    }

    static long autoridade(Connection c, String codigo) throws SQLException {
        x(c, "INSERT INTO autoridade(codigo, nome) VALUES (?, ?) ON DUPLICATE KEY UPDATE nome = nome", cut(codigo, 40), cut(codigo, 120));
        return Long.parseLong(q(c, 1, "SELECT id FROM autoridade WHERE codigo = ?", cut(codigo, 40)).get(0)[0]);
    }
    static long fornecimento(Connection c, long autId) throws SQLException {
        List<String[]> r = q(c, 1, "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'mapa' ORDER BY id LIMIT 1", autId);
        if (!r.isEmpty()) return Long.parseLong(r.get(0)[0]);
        x(c, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, estado) VALUES (?, 'mapa', 0, 'a_atualizar')", autId);
        return Long.parseLong(q(c, 1, "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'mapa' ORDER BY id LIMIT 1", autId).get(0)[0]);
    }
    // DC7 / FUN-10: o gateway simulado tem o seu proprio fornecimento (simulado = 1), separado do real e do MAP
    static long fornecimentoSimulado(Connection c, long autId) throws SQLException {
        String sel = "SELECT id FROM fornecimento WHERE autoridade_id = ? AND tipo_fonte = 'gateway' AND simulado = 1 ORDER BY id LIMIT 1";
        List<String[]> r = q(c, 1, sel, autId);
        if (!r.isEmpty()) return Long.parseLong(r.get(0)[0]);
        x(c, "INSERT INTO fornecimento(autoridade_id, tipo_fonte, simulado, endereco, formato, estado) VALUES (?, 'gateway', 1, 'gateway-simulado', 'GTFS-Realtime', 'a_atualizar')", autId);
        return Long.parseLong(q(c, 1, sel, autId).get(0)[0]);
    }
    static boolean doGatewaySimulado(JsonNode m) { return "gateway-simulado".equals(m.path("fonte").asText()); }
    static long tema(Connection c, String codigo) throws SQLException {
        x(c, "INSERT INTO tema(codigo, nome) VALUES (?, ?) ON DUPLICATE KEY UPDATE nome = nome", cut(codigo, 40), cut(nomeBonito(codigo), 120));
        return Long.parseLong(q(c, 1, "SELECT id FROM tema WHERE codigo = ?", cut(codigo, 40)).get(0)[0]);
    }
    static Map<String, Long> mapa(Connection c, String sql, Object... a) throws SQLException {
        Map<String, Long> m = new HashMap<>();
        for (String[] l : q(c, 2, sql, a)) m.put(l[1], Long.parseLong(l[0]));
        return m;
    }
    static long n1(Connection c, String sql, Object... a) throws SQLException { return Long.parseLong(q(c, 1, sql, a).get(0)[0]); }
}
