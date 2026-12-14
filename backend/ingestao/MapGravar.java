// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (nos: no de ingestao / importador do MAP / canais de mensagens)
// Papel (pattern): Data sink writer (ultimo filter: publica os dados validados na BD)
// Objeto(s) 4SRS:  escreve {0a.1.1.d}, {0a.1.4.d}, {0a.2.1.d}, {0a.4.1.d}; sem objeto proprio: e o passo F4 do {0a.4.6.c} (M2 9.2, pipe P6a): grava os dados validados
// UC folha (M2):   4.6 (passo F4); dados do 1.1, 1.4, 2.1 e 5.1
// Requisitos:      FUN-03, FUN-05, FUN-09, FUN-11, FIA-06, INT-06
// Decisoes:        DC1, DC6, DC7, DC13
// Entrada (pipe):  map.regioes.validado, map.gtfs.validado, map.temas.validado, map.tempo-real.validado, map.estado
// Saida (pipe):    MySQL (base de dados)
// Nota:            canais *.validado e este passo nao constam da tabela 9.3 do M2; ver docs/rastreabilidade-codigo.md
// ----------------------------------------------------------------------------------------------------------------------
// MapGravar.java  -  Kafka -> MySQL  (ultimo passo da ingestao)
//
// Le o que a validacao ({0a.4.6.c}) deixou nos canais *.validado e grava na base de dados.
// No 4SRS estes dados (parte "d") pertencem aos objetos de consulta; a ingestao so os alimenta (escreve neles). O unico "d" da ingestao e {0a.4.1.d}:
//   map.regioes.validado -> regiao                                   ({0a.1.1.d}, regra 5.4)
//   map.gtfs.validado    -> conjunto_versao, rota, paragem, viagem, horario_paragem, servico_calendario,
//                           servico_excecao, paragem_regiao, rota_regiao, tracado (se a base ja tiver db/04_tracados.sql)
//                           {0a.1.1.d} "dados de rotas e paragens" (rotas, paragens, horarios e regioes; FUN-03, FUN-11, regra 5.4)
//                           ({0a.4.4.d} "dados da ultima versao importada" foi fundido em {0a.1.1.d} no 4SRS)
//   map.temas.validado   -> conjunto_versao, ponto_tema               ({0a.1.4.d} "dados de temas do MAP", FUN-05)
//   map.estado           -> fornecimento (estado, ultimo_erro, validade_horarios_ate)
//                           {0a.4.1.d} "dados de fontes e fornecimentos" (estado, ultimo erro; UC05, FUN-11; alimenta {0a.5.1} e {0a.5.2})
//   map.tempo-real.validado -> veiculo_posicao                           ({0a.2.1.d} "dados de posicoes dos veiculos", FUN-09, INT-06)
//
// Versoes (DC6 / FUN-11): cada importacao nova cria uma versao nova e so no fim passa a ativa, tudo numa transacao.
// Se algo falhar, a versao anterior continua ativa e nada fica a meio. As versoes antigas ficam guardadas (historico).
//
// Uso (PowerShell, na pasta ingestao):
//   java -cp "C:\kafka\libs\*" MapGravar.java uma-vez      -> grava o que ha nos canais e termina
//   java -cp "C:\kafka\libs\*" MapGravar.java              -> fica a correr (tempo real continua a entrar)
//   java -cp "C:\kafka\libs\*" MapGravar.java uma-vez do-inicio   -> volta a ler tudo desde o inicio dos canais
// Precisa do driver do MySQL (mysql-connector-j-*.jar) em C:\kafka\libs.
// Ligacao: DB_URL (jdbc:mysql://localhost:3306/geotransit), DB_USER (root), DB_PASS (geotransit).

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

public class MapGravar extends GravarSql {


    // ------------------------------------------------------------------ Kafka
    interface Trata { void faz(Connection c, JsonNode m) throws Exception; }
    static class Fonte {
        final String topico; final Trata t; final boolean soUltimaPorChave;
        boolean falhou = false;
        Fonte(String topico, Trata t, boolean soUltimaPorChave) { this.topico = topico; this.t = t; this.soUltimaPorChave = soUltimaPorChave; }

        /** Identidade de uma mensagem: duas mensagens com a mesma chave dizem o mesmo e so a ultima conta (o canal guarda todas as passagens). */
        static String chaveDe(String topico, JsonNode m) {
            if (topico.equals("map.estado") && m.path("tipo").asText("").startsWith("tempo-real"))      // estado do feed: so conta o ultimo de cada autoridade, tipo e fornecimento
                return "tr|" + m.path("autoridade").asText("") + "|" + m.path("tipo").asText("") + "|" + m.path("fornecimentoId").asText("");
            if (topico.equals("map.estado")) {            // o mesmo estado repetido: igual em tudo menos na hora
                com.fasterxml.jackson.databind.node.ObjectNode o = m.deepCopy();
                o.remove("quando"); o.remove("recebidoEm");
                return o.toString();
            }
            return m.path("autoridade").asText("") + "|" + m.path("tipo").asText("") + "|" + m.path("tema").asText("") + "|" + m.path("recurso").asText("");   // horarios, temas, regioes: o ficheiro
        }

        /** Grava uma mensagem; se falhar, nada fica a meio (rollback) e regista o erro. */
        void aplicar(Connection c, ObjectMapper om, Canal.Msg r, JsonNode msg0, boolean aplicarMesmo) {
            JsonNode msg = msg0;
            try {
                if (msg == null) msg = om.readTree(r.valor);
                if (aplicarMesmo) t.faz(c, msg);
            } catch (Exception e) {
                falhar(c, e, msg, r.offset);
            }
        }

        /** Falhou a gravar uma mensagem: nada fica a meio (rollback) e a versao anterior continua ativa (DC6); regista-se o erro e segue-se para a mensagem seguinte. */
        void falhar(Connection c, Exception e, JsonNode msg, long offset) {
            falhou = true;
            log("ERRO em " + topico + " (offset " + offset + "): " + cut(String.valueOf(e), 300) + "  -> a versao anterior mantem-se");
            try {
                c.rollback();
                String aut = msg == null ? "" : msg.path("autoridade").asText("");
                if (!aut.isEmpty() && !aut.equals("*")) {
                    x(c, "UPDATE fornecimento SET ultimo_erro = ?, ultimo_erro_em = ? WHERE id = ?", "gravar na BD (" + topico + "): " + cut(String.valueOf(e), 300),
                      ts(null), fornecimento(c, autoridade(c, aut)));
                    c.commit();
                }
            } catch (Exception e2) { try { c.rollback(); } catch (Exception e3) { } }
        }

    }

    // ------------------------------------------------------------------ verificacao final da BD (so le)
    /** Confere a BD (versoes ativas) e escreve "BD CERTA" ou a lista do que esta mal. Devolve true se houver problemas. */
    static boolean verificaBD(Connection c) {
        List<String> prob = new ArrayList<>();
        try {
            System.out.println();
            log("==== VERIFICACAO DA BD (so le) ====");
            String hv = "FROM conjunto_versao v WHERE v.tipo = 'horarios' AND v.ativa = 1";
            for (String[] l : q(c, 8, "SELECT a.codigo, v.id, "
                + "(SELECT COUNT(*) FROM paragem p WHERE p.versao_id = v.id), "
                + "(SELECT COUNT(*) FROM rota r WHERE r.versao_id = v.id), "
                + "(SELECT COUNT(*) FROM viagem w WHERE w.versao_id = v.id), "
                + "(SELECT COUNT(*) FROM horario_paragem h JOIN viagem w ON w.id = h.viagem_id WHERE w.versao_id = v.id), "
                + "(SELECT COUNT(*) FROM paragem_regiao pr JOIN paragem p ON p.id = pr.paragem_id WHERE p.versao_id = v.id), "
                + "(SELECT COUNT(DISTINCT rr.rota_id) FROM rota_regiao rr JOIN rota r ON r.id = rr.rota_id WHERE r.versao_id = v.id) "
                + "FROM conjunto_versao v JOIN autoridade a ON a.id = v.autoridade_id WHERE v.tipo = 'horarios' AND v.ativa = 1 ORDER BY a.codigo")) {
                System.out.printf("  horarios %-26s versao %-4s paragens %6s rotas %4s viagens %5s horarios %7s | com regiao: %6s paragens, %4s rotas%n", l[0], l[1], l[2], l[3], l[4], l[5], l[6], l[7]);
                String nome = "horarios " + l[0];
                if (l[2].equals("0")) prob.add(nome + ": sem paragens");
                if (l[3].equals("0")) prob.add(nome + ": sem rotas");
                if (l[4].equals("0")) prob.add(nome + ": sem viagens");
                if (l[5].equals("0")) prob.add(nome + ": sem horarios");
                if (l[6].equals("0")) prob.add(nome + ": nenhuma paragem com regiao");
                if (l[7].equals("0")) prob.add(nome + ": nenhuma rota com regiao");
            }
            String[][] testes = {
                { "viagens sem horarios", "SELECT COUNT(*) FROM viagem w JOIN conjunto_versao v ON v.id = w.versao_id AND v.ativa = 1 WHERE NOT EXISTS (SELECT 1 FROM horario_paragem h WHERE h.viagem_id = w.id)" },
                { "rotas sem viagens", "SELECT COUNT(*) FROM rota r JOIN conjunto_versao v ON v.id = r.versao_id AND v.ativa = 1 WHERE NOT EXISTS (SELECT 1 FROM viagem w WHERE w.rota_id = r.id)" },
                { "horarios com partida antes da chegada", "SELECT COUNT(*) FROM horario_paragem h JOIN viagem w ON w.id = h.viagem_id JOIN conjunto_versao v ON v.id = w.versao_id AND v.ativa = 1 WHERE h.hora_partida < h.hora_chegada" },
                { "paragens sem nome", "SELECT COUNT(*) FROM paragem p JOIN conjunto_versao v ON v.id = p.versao_id AND v.ativa = 1 WHERE p.nome IS NULL OR TRIM(p.nome) = ''" },
                { "paragens fora de Portugal", "SELECT COUNT(*) FROM paragem p JOIN conjunto_versao v ON v.id = p.versao_id AND v.ativa = 1 WHERE ST_Latitude(p.posicao) NOT BETWEEN 36 AND 43 OR ST_Longitude(p.posicao) NOT BETWEEN -10 AND -6" },
                { "pontos de tema fora de Portugal", "SELECT COUNT(*) FROM ponto_tema p JOIN conjunto_versao v ON v.id = p.versao_id AND v.ativa = 1 WHERE ST_Latitude(p.posicao) NOT BETWEEN 36 AND 43 OR ST_Longitude(p.posicao) NOT BETWEEN -10 AND -6" },
            };
            for (String[] t : testes) {
                long n = n1(c, t[1]);
                System.out.printf("  %-45s %d%n", t[0], n);
                if (n > 0) prob.add(t[0] + ": " + n);
            }
            for (String[] l : q(c, 5, "SELECT a.codigo AS autoridade, t.codigo AS tema, v.id, COUNT(p.id), "
                + "SUM(JSON_EXTRACT(p.atributos, '$.regiao') IS NULL) "
                + "FROM conjunto_versao v JOIN autoridade a ON a.id = v.autoridade_id JOIN tema t ON t.id = v.tema_id "
                + "LEFT JOIN ponto_tema p ON p.versao_id = v.id WHERE v.tipo = 'tema' AND v.ativa = 1 GROUP BY a.codigo, t.codigo, v.id ORDER BY a.codigo, t.codigo")) {
                String semReg = l[4] == null ? "0" : l[4];
                System.out.printf("  tema     %-26s %-15s versao %-4s pontos %6s | sem regiao: %s%n", l[0], l[1], l[2], l[3], semReg);
                String nome = "tema " + l[0] + " | " + l[1];
                if (l[3].equals("0")) prob.add(nome + ": sem pontos");
                if (!semReg.equals("0")) prob.add(nome + ": " + semReg + " pontos sem regiao");
            }
            c.rollback();
        } catch (Exception e) {
            try { c.rollback(); } catch (Exception ignorado) { }
            prob.add("a verificacao falhou: " + e.getMessage());
        }
        if (prob.isEmpty()) log("BD CERTA.");
        else { log("BD COM PROBLEMAS:"); for (String p : prob) System.out.println("  - " + p); }
        return !prob.isEmpty();
    }

    // ------------------------------------------------------------------ tempo real: uma mensagem de cada vez (rotas do Camel em Ingestao.java)
    // "tempo-real-gravar" (map.tempo-real.validado) e "estado-gravar" (map.estado): cada mensagem e gravada assim que chega, sem esperar pelo relogio de 15 s.
    static ObjectMapper omRT;
    /** A ligacao da BD do tempo real: a do bean #geotransitDS do Camel (a mesma que as rotas to("sql:...") usam). Volta a ligar-se se tiver caido. */
    static synchronized Connection ligacaoRT() throws Exception {
        var ds = Canal.geotransitDS();
        Connection c;
        try { c = ds.getConnection(); if (!c.isValid(2)) throw new SQLException("ligacao invalida"); }
        catch (SQLException e) {
            ds.resetConnection();
            c = ds.getConnection();
            preparar(c); c.commit();
        }
        if (!preparadoRT) { preparar(c); c.commit(); preparadoRT = true; }
        return c;
    }
    static boolean preparadoRT = false;
    static synchronized ObjectMapper omRT() {
        if (omRT == null) omRT = new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxStringLength(Integer.MAX_VALUE).build()).build());
        return omRT;
    }
    /** Planear a gravacao de uma mensagem validada (veiculos/atrasos): a rota "tempo-real-gravar" grava depois com to("sql:...") e chama GravarTempoReal.concluir. */
    static synchronized GravarTempoReal.Plano planearRT(String valor) throws Exception {
        return GravarTempoReal.planear(ligacaoRT(), omRT().readTree(valor));
    }
    static synchronized void concluirRT(GravarTempoReal.Plano p) throws Exception { GravarTempoReal.concluir(ligacaoRT(), p); }
    /** Estado: prepara os UPDATE e os avisos (a rota grava com to("sql:...") e envia o push com to("https:...")). */
    static synchronized GravarEstado.PlanoEstado planearEstado(String valor) throws Exception {
        return GravarEstado.planear(ligacaoRT(), omRT().readTree(valor));
    }
    static synchronized void concluirEstado(GravarEstado.PlanoEstado p) throws Exception { GravarEstado.concluir(ligacaoRT(), p); }
    /** Falha ao gravar: desfaz o que ficou a meio e regista o erro no fornecimento. Chamado pelo Dead Letter Channel antes de a mensagem seguir para map.rejeitados. */
    static synchronized void reverterRT(String topico, String valor, Throwable e) {
        log("ERRO em " + topico + ": " + cut(String.valueOf(e), 300) + "  -> a versao anterior mantem-se");
        try {
            Connection c = Canal.geotransitDS().getConnection();
            c.rollback();
            JsonNode msg = null;
            try { msg = omRT().readTree(valor); } catch (Exception e0) { }
            String aut = msg == null ? "" : msg.path("autoridade").asText("");
            if (!aut.isEmpty() && !aut.equals("*")) {
                x(c, "UPDATE fornecimento SET ultimo_erro = ?, ultimo_erro_em = ? WHERE id = ?", "gravar na BD (" + topico + "): " + cut(String.valueOf(e), 300), ts(null), fornecimento(c, autoridade(c, aut)));
                c.commit();
            }
        } catch (Exception e2) { Canal.geotransitDS().resetConnection(); }
    }
    // ------------------------------------------------------------------ gravar de 6 h, em pecas para a rota "gravar" (Ingestao.java):
    //   para cada canal: ler-canal (rota) -> distintas -> split -> aplicarUm  ;  no fim: terminarLote (verificacao da BD)
    static final String[] CANAIS_LOTE = { "map.regioes.validado", "map.gtfs.validado", "map.temas.validado", "map.estado" };       // a ordem importa: as regioes primeiro
    // Sem synchronized: so a rota "gravar" (um fio) chama estes metodos, com a sua propria ligacao. Se partilhassem o monitor da classe com os metodos do tempo real
    // (planearRT/concluirRT, que deixam uma transacao aberta entre os dois), o lote ficava a espera de uma linha bloqueada por uma transacao que so acaba quando ele largar o monitor.
    static Map<String, Fonte> lote = new LinkedHashMap<>(); static Connection cLote;
    static void iniciarLote() throws Exception {
        lote.clear();
        lote.put("map.regioes.validado", new Fonte("map.regioes.validado", GravarRegioes::regioes, false));
        lote.put("map.gtfs.validado", new Fonte("map.gtfs.validado", GravarGtfs::horarios, false));
        lote.put("map.temas.validado", new Fonte("map.temas.validado", GravarTemas::tema, false));
        lote.put("map.estado", new Fonte("map.estado", GravarEstado::estado, false));
        var ds = Canal.loteDS();
        ds.resetConnection();
        cLote = ds.getConnection();
        log("ligado a " + System.getenv().getOrDefault("DB_URL", "jdbc:mysql://localhost:3306/geotransit").split("\\?")[0]);
        preparar(cLote);
        cLote.setAutoCommit(false); cLote.commit();
    }
    /** Das mensagens lidas de um canal ficam so as distintas: de cada ficheiro (ou estado) conta a ultima, pela ordem em que chegaram. */
    static List<Canal.Msg> distintas(String topico, List<Canal.Msg> msgs, ObjectMapper om) {
        Map<String, Canal.Msg> ultimas = new LinkedHashMap<>();
        int n = 0;
        for (Canal.Msg m : msgs) {
            String chave;
            try { chave = Fonte.chaveDe(topico, om.readTree(m.valor)); } catch (Exception e) { chave = "ilegivel|" + (n++) + "|" + ultimas.size(); }   // o erro regista-se ao gravar
            ultimas.remove(chave);                                   // a mais recente passa para o fim
            ultimas.put(chave, m);
        }
        if (!msgs.isEmpty() && msgs.size() > ultimas.size()) log(topico + ": " + msgs.size() + " mensagens lidas, " + ultimas.size() + " distintas (so conta a ultima de cada)");
        return new ArrayList<>(ultimas.values());
    }
    // ---- regioes: o Java converte, o Camel grava (rota "gravar-regioes" em Ingestao.java; usa a mesma ligacao e transaccao do cLote)
    static final String TOPICO_REGIOES = "map.regioes.validado";
    static List<List<Object>> planearRegioes(Canal.Msg m, ObjectMapper om) throws Exception { return GravarRegioes.planear(om.readTree(m.valor)); }
    static void concluirRegioes(int n) throws Exception { cLote.commit(); log("regioes: " + n + " gravadas"); }
    static void falharRegioes(Canal.Msg m, ObjectMapper om, Exception e) {
        JsonNode msg = null;
        try { msg = om.readTree(m.valor); } catch (Exception ilegivel) { }
        lote.get(TOPICO_REGIOES).falhar(cLote, e, msg, m.offset);
    }
    /** Grava uma mensagem (se falhar, nada fica a meio e regista-se o erro: a rota segue para a seguinte). */
    static void aplicarUm(String topico, Canal.Msg m, ObjectMapper om) { lote.get(topico).aplicar(cLote, om, m, null, true); }
    /** No fim: confere a BD e devolve 0 se correu tudo bem, 1 se houve erros. */
    static int terminarLote() {
        boolean erro = lote.values().stream().anyMatch(f -> f.falhou);
        boolean bdMal = verificaBD(cLote);
        log(erro ? "Terminou COM ERROS (ver acima)." : bdMal ? "Terminou: a BD tem problemas (ver acima)." : "Fim.");
        Canal.loteDS().resetConnection();
        return (erro || bdMal) ? 1 : 0;
    }
}
