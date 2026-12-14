// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no: no de ingestao)
// Papel (pattern): Data sink writer: regioes
// Objeto(s) 4SRS:  {0a.1.1.d} dados de rotas e paragens (regioes, regra 5.4); passo F4 do {0a.4.6.c} (M2 9.2, pipe P6a): grava os dados validados
// UC folha (M2):   4.6 (passo F4); dados do 1.1
// Requisitos:      FUN-03
// Decisoes:        DC6
// Entrada (pipe):  map.regioes.validado
// Saida (pipe):    MySQL (regiao)
// Nota:            - (parte de MapGravar, dividido por tipo de dado; ver docs/rastreabilidade-codigo.md)
// ----------------------------------------------------------------------------------------------------------------------

// GravarRegioes.java - map.regioes.validado -> regiao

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

public class GravarRegioes extends GravarSql {

    // ------------------------------------------------------------------ regioes  ({0a.1.1.d}, regra 5.4)
    // A rota Camel "gravar-regioes" (Ingestao.java) faz: planear (Java: converte a mensagem em linhas) -> to("sql:...&batch=true") (Camel: grava) -> commit.
    static final String SQL = "INSERT IGNORE INTO regiao(nome) VALUES (#)";
    static List<List<Object>> planear(JsonNode m) {      // uma lista por linha (o mesmo formato do GravarTempoReal.Plano.posicoes)
        List<List<Object>> linhas = new ArrayList<>();
        for (JsonNode r : m.path("regioes")) linhas.add(new ArrayList<>(Arrays.asList((Object) cut(r.path("nome").asText(), 120))));
        return linhas;
    }

    // Versao anterior (grava ela propria em JDBC): ja nao e chamada pela rota, fica como referencia e para o MapGravar.Fonte.
    static void regioes(Connection c, JsonNode m) throws Exception {
        c.setAutoCommit(false);
        try {
            int n = 0;
            for (JsonNode r : m.path("regioes")) {
                x(c, "INSERT IGNORE INTO regiao(nome) VALUES (?)", cut(r.path("nome").asText(), 120));
                n++;
            }
            c.commit();
            log("regioes: " + n + " gravadas");
        } catch (Exception e) { c.rollback(); throw e; }
    }

}
