// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no: no de ingestao)
// Papel (pattern): Data sink writer: estado dos fornecimentos (+ aviso push ao servidor)
// Objeto(s) 4SRS:  {0a.4.1.d} dados de fontes e fornecimentos; passo F4 do {0a.4.6.c} (M2 9.2, pipe P6a): grava os dados validados
// UC folha (M2):   4.6 (passo F4); dados do 5.1 (o 5.2 fundiu-se no 5.1)
// Requisitos:      FUN-11
// Decisoes:        DC5, DC6
// Entrada (pipe):  map.estado
// Saida (pipe):    MySQL (fornecimento); HTTP para o servidor (push)
// Nota:            as notificacoes push nao constam do M2 (parte de MapGravar, dividido por tipo de dado; ver docs/rastreabilidade-codigo.md)
// ----------------------------------------------------------------------------------------------------------------------

// GravarEstado.java - map.estado -> fornecimento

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

public class GravarEstado extends GravarSql {

    // ------------------------------------------------------------------ estado do fornecimento  ({0a.4.1.d}; UC05, FUN-11)
    static void aviso(List<String[]> l, String[] a) { for (String[] z : l) if (Arrays.equals(z, a)) return; l.add(a); }      // um aviso so, mesmo que o estado va para duas linhas (MAP e gateway)
    static final Set<String> ESTADOS = Set.of("a_atualizar", "desatualizado", "sem_ligacao", "desligado");
    /** O que ha a gravar para uma mensagem de estado: os UPDATE (a rota grava-os com to("sql:...")), os avisos push e a linha de registo. */
    static class PlanoEstado {
        final List<Object[]> updates = new ArrayList<>();      // {sql com ?, List<Object> parametros}
        final List<String[]> avisos = new ArrayList<>();       // {tipo, autoridade, estado, motivo}
        String linha;
        void up(String sql, Object... p) { updates.add(new Object[] { sql, new ArrayList<>(Arrays.asList(p)) }); }
    }
    /** Le o que precisa da BD e prepara os UPDATE; null se a mensagem nao e um estado valido. Nao grava nada. */
    static PlanoEstado planear(Connection c, JsonNode m) throws Exception {
        String aut = m.path("autoridade").asText(), est = m.path("estado").asText(), tipo = m.path("tipo").asText("");
        if (aut.isEmpty() || !ESTADOS.contains(est)) return null;
        String quando = ts(m.get("quando"));
        PlanoEstado p = new PlanoEstado();
        List<Long> ids = new ArrayList<>();
        if (aut.equals("*")) for (String[] l : q(c, 1, "SELECT id FROM fornecimento WHERE tipo_fonte = 'mapa'")) ids.add(Long.parseLong(l[0]));
        else if (doGatewaySimulado(m)) ids.add(fornecimentoSimulado(c, autoridade(c, aut)));      // o estado do gateway simulado nao mexe no fornecimento do MAP
        else ids.add(fornecimento(c, autoridade(c, aut)));
        if (m.hasNonNull("fornecimentoId") && !ids.contains(m.get("fornecimentoId").asLong())) ids.add(m.get("fornecimentoId").asLong());   // gateway configurado: tambem a sua linha
        boolean doValidador = !tipo.isEmpty() && !tipo.startsWith("tempo-real");
        boolean erroDado = m.path("erroDado").asBoolean(false);           // tempo real: um dado recusado pela validacao (FIA-02) fica como ultimo erro, sem mudar o estado
        String motivo = m.path("motivo").asText("");
        for (long id : ids) {
            List<String[]> antes = q(c, 3, "SELECT f.estado, f.ultimo_erro, a.codigo FROM fornecimento f JOIN autoridade a ON a.id = f.autoridade_id WHERE f.id = ?", id);
            if (!antes.isEmpty()) {
                String[] a = antes.get(0);
                if (!est.equals(a[0])) aviso(p.avisos, new String[] { "estado", a[2], est, motivo });
                if (!motivo.isEmpty() && !motivo.equals(a[1]) && (doValidador || erroDado || !est.equals("a_atualizar"))) aviso(p.avisos, new String[] { "erros", a[2], est, motivo });
            }
            p.up("UPDATE fornecimento SET estado = ? WHERE id = ?", est, id);
            if (est.equals("a_atualizar") && doValidador) {
                p.up("UPDATE fornecimento SET ultima_atualizacao_valida = ? WHERE id = ?", quando, id);
                String val = tipo.equals("horarios") ? data(m.path("validadeAte").asText()) : null;
                if (val != null) p.up("UPDATE fornecimento SET validade_horarios_ate = ? WHERE id = ?", val, id);
            }
            // ultimo erro: do validador (dado rejeitado) ou de qualquer estado que nao seja "a_atualizar" (UC05 passo 3)
            if (!motivo.isEmpty() && (doValidador || erroDado || !est.equals("a_atualizar")))
                p.up("UPDATE fornecimento SET ultimo_erro = ?, ultimo_erro_em = ? WHERE id = ?", motivo, quando, id);
        }
        if (PUSH_URL.isEmpty() || PUSH_TOKEN.isEmpty()) p.avisos.clear();                  // sem push configurado nao ha avisos
        p.linha = "estado " + aut + (tipo.isEmpty() ? "" : " | " + tipo) + ": " + est + (motivo.isEmpty() ? "" : " (" + cut(motivo, 80) + ")");
        return p;
    }
    /** O corpo JSON do aviso push. */
    static String corpoAviso(String[] a) { return new ObjectMapper().createObjectNode().put("tipo", a[0]).put("autoridade", a[1]).put("estado", a[2]).put("motivo", a[3]).toString(); }
    static void concluir(Connection c, PlanoEstado p) throws Exception { c.commit(); log(p.linha); }

    /** Modo sem rota (6 h, MapGravar.Fonte): o mesmo plano, gravado aqui e com os avisos enviados depois do commit. */
    static void estado(Connection c, JsonNode m) throws Exception {
        c.setAutoCommit(false);
        try {
            PlanoEstado p = planear(c, m);
            if (p == null) return;
            for (Object[] u : p.updates) { @SuppressWarnings("unchecked") List<Object> pr = (List<Object>) u[1]; x(c, (String) u[0], pr.toArray()); }
            c.commit();
            for (String[] a : p.avisos) avisarServidor(a[0], a[1], a[2], a[3]);
            log(p.linha);
        } catch (Exception e) { c.rollback(); throw e; }
    }

    // Avisos push: se PUSH_URL e PUSH_TOKEN estiverem definidos (o endereço do servidor online e o token do Render),
    // cada mudança de estado ou erro novo de um fornecimento é enviada para PUSH_URL/api/push/evento. Sem eles, não faz nada.
    static final String PUSH_URL = System.getenv().getOrDefault("PUSH_URL", "").replaceAll("/+$", "");
    static final String PUSH_TOKEN = System.getenv().getOrDefault("PUSH_TOKEN", "");
    static void avisarServidor(String tipo, String autoridade, String estado, String motivo) {
        if (PUSH_URL.isEmpty() || PUSH_TOKEN.isEmpty()) return;
        try {
            ObjectNode corpo = new ObjectMapper().createObjectNode().put("tipo", tipo).put("autoridade", autoridade).put("estado", estado).put("motivo", motivo);
            int cod;
            Canal.abrir();                   // pedido feito pelo Camel (camel-http); 90 s porque o Render gratuito pode estar a acordar
            try { cod = Canal.http("POST", PUSH_URL + "/api/push/evento", 90, Map.of("Content-Type", "application/json", "Authorization", "Bearer " + PUSH_TOKEN), corpo.toString()).codigo; }
            finally { Canal.fechar(); }
            log("aviso push (" + tipo + " " + autoridade + "): " + (cod == 200 ? "enviado" : "o servidor respondeu " + cod));
        } catch (Exception e) { log("aviso push falhou: " + e.getMessage()); }
    }

}
