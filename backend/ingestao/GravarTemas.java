// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (no: no de ingestao)
// Papel (pattern): Data sink writer: temas do MAP
// Objeto(s) 4SRS:  {0a.1.4.d} dados de temas do MAP; passo F4 do {0a.4.6.c} (M2 9.2, pipe P6a): grava os dados validados
// UC folha (M2):   4.6 (passo F4); dados do 1.4
// Requisitos:      FUN-05
// Decisoes:        DC6
// Entrada (pipe):  map.temas.validado
// Saida (pipe):    MySQL (conjunto_versao, ponto_tema)
// Nota:            - (parte de MapGravar, dividido por tipo de dado; ver docs/rastreabilidade-codigo.md)
// ----------------------------------------------------------------------------------------------------------------------

// GravarTemas.java - map.temas.validado -> BD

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

public class GravarTemas extends GravarSql {

    // ------------------------------------------------------------------ temas  ({0a.1.4.d}; FUN-05)
    static void tema(Connection c, JsonNode m) throws Exception {
        String aut = m.path("autoridade").asText(), tm = m.path("tema").asText(), rec = m.path("recurso").asText(), dm = dia(m.path("data").asText());
        String origem = cut(dm + "|" + rec, 500);
        // zonas de tarifa sao poligonos, nao lugares (o validador ja as ignora; mensagens antigas ainda as trazem)
        if (rec.toLowerCase().contains("zonas_escalos")) { log("tema " + aut + " | " + tm + " | " + rec + ": ignorado (zonas de tarifa, nao sao lugares)"); return; }
        c.setAutoCommit(false);
        try {
            long aid = autoridade(c, aut), tid = tema(c, tm);
            List<String[]> at = q(c, 2, "SELECT id, origem FROM conjunto_versao WHERE autoridade_id = ? AND tipo = 'tema' AND tema_id = ? AND ativa = 1", aid, tid);
            if (!at.isEmpty() && at.get(0)[1] != null && at.get(0)[1].toLowerCase().contains("zonas_escalos")) {
                log("tema " + aut + " | " + tm + ": a versao " + at.get(0)[0] + " tem zonas de tarifa (lixo de uma validacao antiga): refaco");
                x(c, "DELETE FROM conjunto_versao WHERE id = ?", Long.parseLong(at.get(0)[0]));
                at = new ArrayList<>();
            }
            Long antiga = null; boolean junta = false; long vid = 0;
            if (!at.isEmpty()) {
                // um tema pode vir em varios ficheiros da mesma data (ex.: lugares_deficientes + lugares_privativos): juntam-se na mesma versao
                String[] o = (at.get(0)[1] == null ? "" : at.get(0)[1]).split("\\|", -1);
                List<String> recs = new ArrayList<>(Arrays.asList(o).subList(1, o.length));
                int cmp = dm.compareTo(o[0]);
                if (cmp < 0) { log("tema " + aut + " | " + tm + " | " + rec + ": ignorado (ja ha uma versao mais recente)"); c.rollback(); return; }
                if (cmp == 0 && recs.contains(rec)) {
                    // ja gravado: confirma que TODOS os pontos desta mensagem estao na versao (tambem quando ha varios ficheiros juntos); poe os que faltarem
                    long vv = Long.parseLong(at.get(0)[0]);
                    String[] ids = idsPontos(rec, m);
                    Set<String> existentes = new HashSet<>();
                    for (String[] l : q(c, 1, "SELECT id_externo FROM ponto_tema WHERE versao_id = ?", vv)) existentes.add(l[0]);
                    Set<String> faltam = new HashSet<>();
                    for (String id : ids) if (!existentes.contains(id)) faltam.add(id);
                    // versoes gravadas antes de os temas terem regiao: junta a regiao que a mensagem traz (so aos pontos que ainda nao a tem)
                    int nReg = completaRegiaoTemas(c, vv, m, ids);
                    boolean lic = licenca(c, vv, m);       // CON-01
                    String extra = (nReg > 0 ? " (regiao juntada a " + nReg + " pontos)" : "") + (lic ? " (licenca " + m.path("licenca").asText() + ")" : "");
                    if (faltam.isEmpty()) {
                        log("tema " + aut + " | " + tm + " | " + rec + ": ja estava gravado" + extra);
                        if (nReg > 0 || lic) c.commit(); else c.rollback();
                        return;
                    }
                    int n = inserePontos(c, vv, m, ids, faltam);
                    c.commit();
                    log("tema " + aut + " | " + tm + " | " + rec + ": faltavam pontos, completei a versao " + vv + " (" + n + " pontos)" + extra);
                    return;
                }
                {
                    if (cmp == 0) { junta = true; vid = Long.parseLong(at.get(0)[0]); x(c, "UPDATE conjunto_versao SET origem = ? WHERE id = ?", cut(at.get(0)[1] + "|" + rec, 500), vid); }
                    else antiga = Long.parseLong(at.get(0)[0]);
                }
            }
            if (!junta) {
                x(c, "INSERT INTO conjunto_versao(autoridade_id, tipo, tema_id, ativa, origem) VALUES (?, 'tema', ?, 0, ?)", aid, tid, origem);
                vid = Long.parseLong(q(c, 1, "SELECT MAX(id) FROM conjunto_versao WHERE autoridade_id = ? AND tipo = 'tema' AND tema_id = ?", aid, tid).get(0)[0]);
            }
            final long V = vid;
            licenca(c, V, m);       // CON-01
            int n = inserePontos(c, V, m, idsPontos(rec, m), null);
            if (!junta) {
                if (antiga != null) x(c, "UPDATE conjunto_versao SET ativa = 0 WHERE id = ?", antiga);
                x(c, "UPDATE conjunto_versao SET ativa = 1 WHERE id = ?", vid);
            }
            c.commit();
            log("tema " + aut + " | " + tm + " | " + rec + (junta ? " (juntei a versao " : " (versao ") + vid + "): " + n + " pontos");
        } catch (Exception e) { c.rollback(); throw e; }
    }

    /** Identificador de cada ponto da mensagem (o ponto nao traz id: deriva-se do ficheiro, nome e posicao; estavel entre importacoes). */
    static String[] idsPontos(String rec, JsonNode m) throws Exception {
        Set<String> vistos = new HashSet<>();
        String[] r = new String[m.path("pontos").size()];
        int i = 0;
        for (JsonNode p : m.path("pontos")) {
            double lat = p.path("lat").asDouble(), lon = p.path("lon").asDouble();
            String nome = p.path("nome").asText("");
            String id = sha1(rec + "|" + nome + "|" + lat + "|" + lon).substring(0, 32);
            for (int k = 2; !vistos.add(id); k++) id = sha1(rec + "|" + nome + "|" + lat + "|" + lon).substring(0, 28) + "-" + k;
            r[i++] = id;
        }
        return r;
    }
    /** Versao de tema ja gravada sem regiao nos pontos: poe a regiao que a mensagem traz (so em pontos que ainda nao a tem). Devolve quantos. */
    static int completaRegiaoTemas(Connection c, long vv, JsonNode m, String[] ids) throws Exception {
        Set<String> semReg = new HashSet<>();
        for (String[] l : q(c, 1, "SELECT id_externo FROM ponto_tema WHERE versao_id = ? AND (atributos IS NULL OR JSON_EXTRACT(atributos, '$.regiao') IS NULL)", vv)) semReg.add(l[0]);
        if (semReg.isEmpty()) return 0;
        int n = 0, i = 0;
        try (Lote l = new Lote(c, "UPDATE ponto_tema SET atributos = JSON_SET(IFNULL(atributos, JSON_OBJECT()), '$.regiao', ?) WHERE versao_id = ? AND id_externo = ?")) {
            for (JsonNode p : m.path("pontos")) {
                String id = ids[i++];
                if (!p.hasNonNull("regiao") || !semReg.contains(id)) continue;
                l.add(p.path("regiao").asText(), vv, id);
                n++;
            }
        }
        return n;
    }

    /** Grava os pontos da mensagem na versao (so os ids de 'so', se vier). */
    static int inserePontos(Connection c, long versao, JsonNode m, String[] ids, Set<String> so) throws Exception {
        int n = 0, i = 0;
        ObjectMapper om = new ObjectMapper();
        try (Lote l = new Lote(c, "INSERT INTO ponto_tema(versao_id, id_externo, nome, posicao, atributos) VALUES (?, ?, ?, " + GEO + ", ?)")) {
            for (JsonNode p : m.path("pontos")) {
                String id = ids[i++];
                if (so != null && !so.contains(id)) continue;
                double lat = p.path("lat").asDouble(), lon = p.path("lon").asDouble();
                String nome = p.path("nome").asText("");
                ObjectNode at2 = om.createObjectNode();
                if (!p.path("tipo").isMissingNode() && !p.path("tipo").isNull()) at2.put("tipo", p.path("tipo").asText());
                if (p.hasNonNull("regiao")) at2.put("regiao", p.path("regiao").asText());
                l.add(versao, id, nome.isEmpty() ? null : cut(nome, 200), "POINT(" + lon + " " + lat + ")", om.writeValueAsString(at2));
                n++;
            }
        }
        return n;
    }

}
