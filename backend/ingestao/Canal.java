// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (nos: no de ingestao / importador do MAP / canais de mensagens)
// Papel (pattern): Pipe (Message Channel): adaptador Camel/Kafka usado por todos os filters
// Objeto(s) 4SRS:  nenhum proprio (os canais nao sao objetos do 4SRS: realizam as associacoes {0a.4.4.c}->{0a.4.6.c} e {0a.4.5.c}->{0a.4.6.c}, M2 9.3)
// UC folha (M2):   4.4, 4.5, 4.6 (os pipes ligam-nos)
// Requisitos:      FIA-04, DES-02, DES-04
// Decisoes:        DC1, DC9
// Entrada (pipe):  kafka:<canal> (Leitor)
// Saida (pipe):    kafka:<canal> (enviar)
// ----------------------------------------------------------------------------------------------------------------------
// Canal.java  -  a ligacao da ingestao ao Kafka, feita com Apache Camel (componente camel-kafka).
//
// DC9: "Java, com Apache Camel para as rotas do pipeline e a integracao com o MAP e os gateways, e Apache Kafka para os canais de mensagens".
// Os passos do pipeline (MapImportar, MapValidar, MapGravar, MapTempoReal) nao falam com o Kafka diretamente: enviam e leem pelo Camel,
// atraves desta classe. As rotas que encadeiam os passos estao em Ingestao.java.
//
//   enviar(...)   ->  ProducerTemplate  ->  kafka:<canal>        (escrever num canal)
//   Leitor        ->  ConsumerTemplate  <-  kafka:<canal>        (ler de um canal)

import java.sql.Connection;
import java.util.*;
import org.apache.camel.CamelContext;
import org.apache.camel.ConsumerTemplate;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.impl.DefaultCamelContext;

public class Canal {
    static final String BROKERS = System.getenv().getOrDefault("KAFKA_BROKERS", "localhost:9092");
    static final long MAX = 67_108_864L;     // 64 MB: os GTFS e os temas chegam aos 30 MB (em JSON ficam maiores); o servidor Kafka tem de aceitar pelo menos isto (message.max.bytes)

    /** Nos testes (-Dgeotransit.teste=true) os canais Kafka sao trocados por seda: (fila em memoria); as rotas nao mudam. */
    static final boolean TESTE = Boolean.getBoolean("geotransit.teste");
    static String uriEscrita(String canal) {
        return TESTE ? "seda:" + canal + "?size=10000&blockWhenFull=true" : "kafka:" + canal + "?brokers=" + BROKERS + "&maxRequestSize=" + MAX + "&bufferMemorySize=" + (2 * MAX) + "&requestRequiredAcks=all";
    }
    /** Consumo de um canal por uma rota (from): continua onde o grupo ficou; so le o que chega a partir de agora. */
    static String uriLeitura(String canal, String grupo) {
        return TESTE ? "seda:" + canal + "?size=10000&blockWhenFull=true"
            : "kafka:" + canal + "?brokers=" + BROKERS + "&groupId=" + grupo + "&autoOffsetReset=latest&autoCommitEnable=true&autoCommitIntervalMs=1000"
              + "&maxPartitionFetchBytes=" + MAX + "&fetchMaxBytes=" + (2 * MAX);
    }
    /**
     * Consumo de um canal por um filter com replicas (ponto 6.3 do guiao M3): "replicas" consumidores no MESMO grupo, por isso o Kafka divide as
     * particoes do canal entre eles (cada mensagem vai so a uma replica). Comeca no fim do canal da primeira vez; depois continua onde o grupo ficou.
     * Uma mensagem de cada vez e ate 30 min entre leituras: um GTFS grande pode demorar a validar.
     */
    static String uriLeituraReplicas(String canal, String grupo, int replicas) {
        return TESTE ? "seda:" + canal + "?size=10000&blockWhenFull=true&concurrentConsumers=" + replicas
            : "kafka:" + canal + "?brokers=" + BROKERS + "&groupId=" + grupo + "&consumersCount=" + replicas
              + "&autoOffsetReset=latest&autoCommitEnable=true&autoCommitIntervalMs=1000&maxPollRecords=1&maxPollIntervalMs=1800000"
              + "&maxPartitionFetchBytes=" + MAX + "&fetchMaxBytes=" + (2 * MAX);
    }
    /**
     * Consumo do canal de controlo map.ciclo (ponto 6.2 do guiao M3): um grupo fixo por passo; da primeira vez le desde o inicio (nao perde um
     * evento escrito antes de o grupo entrar), depois continua onde ficou. Uma mensagem de cada vez e ate 1 h entre leituras: validar e gravar demoram.
     */
    static String uriLeituraCiclo(String canal, String grupo) {
        return TESTE ? "seda:" + canal + "?size=100&multipleConsumers=true"
            : "kafka:" + canal + "?brokers=" + BROKERS + "&groupId=" + grupo
              + "&autoOffsetReset=earliest&autoCommitEnable=true&autoCommitIntervalMs=1000&maxPollRecords=1&maxPollIntervalMs=3600000";
    }
    /** Leitura de um canal desde o inicio, com um grupo novo (passos de 6 h): le tudo o que la esta e nao guarda onde ficou. */
    static String uriLeituraInicio(String canal) {
        return TESTE ? "seda:" + canal : "kafka:" + canal + "?brokers=" + BROKERS + "&groupId=validador-" + canal + "-" + UUID.randomUUID() + "&autoOffsetReset=earliest"
            + "&maxPartitionFetchBytes=" + MAX + "&fetchMaxBytes=" + (2 * MAX) + "&autoCommitEnable=false";
    }
    /** Um unico contexto do Camel: o da aplicacao (Main). Os passos usam-no em vez de abrirem o seu. */
    static boolean externo = false;
    static synchronized void usar(CamelContext c) {
        ctx = c; externo = true;
        prod = c.createProducerTemplate(); cons = c.createConsumerTemplate();
        geotransitDS(); leituraDS(); loteDS();                      // a BD fica no registo do Camel como beans: #geotransitDS (gravar) e #geotransitLeitura (so SELECT)
    }

    // ---- A base de dados como bean do Camel (DC13): as rotas to("sql:...?dataSource=#geotransitDS") usam esta ligacao.
    static org.springframework.jdbc.datasource.SingleConnectionDataSource dsGeo, dsLeitura;
    /** A ligacao do passo de gravar de 6 h (transaccao por mensagem, em lotes): separada das do tempo real. */
    static synchronized org.springframework.jdbc.datasource.SingleConnectionDataSource loteDS() {
        if (dsLote == null) {
            String url = System.getenv().getOrDefault("DB_URL", "jdbc:mysql://localhost:3306/geotransit");
            if (!url.contains("rewriteBatchedStatements")) url += (url.contains("?") ? "&" : "?") + "rewriteBatchedStatements=true&characterEncoding=UTF-8";
            dsLote = new org.springframework.jdbc.datasource.SingleConnectionDataSource(url, System.getenv().getOrDefault("DB_USER", "root"), System.getenv().getOrDefault("DB_PASS", "geotransit"), true);
            dsLote.setAutoCommit(false);
        }
        // bean do Camel para as rotas do gravar de 6 h (to("sql:...?dataSource=#geotransitLote")): e a MESMA ligacao do cLote, por isso a mesma transaccao
        if (ctx != null && ctx.getRegistry().lookupByName("geotransitLote") == null) ctx.getRegistry().bind("geotransitLote", dsLote);
        return dsLote;
    }
    static org.springframework.jdbc.datasource.SingleConnectionDataSource dsLote;
    /** A segunda ligacao, so para ler (feeds dos gateways, horario do gateway simulado): nao se mistura com as transaccoes de gravar. */
    static synchronized org.springframework.jdbc.datasource.SingleConnectionDataSource leituraDS() {
        if (dsLeitura == null) {
            String url = System.getenv().getOrDefault("DB_URL", "jdbc:mysql://localhost:3306/geotransit");
            dsLeitura = new org.springframework.jdbc.datasource.SingleConnectionDataSource(url, System.getenv().getOrDefault("DB_USER", "root"), System.getenv().getOrDefault("DB_PASS", "geotransit"), true);
            dsLeitura.setAutoCommit(true);
            if (ctx != null) ctx.getRegistry().bind("geotransitLeitura", dsLeitura);
        }
        return dsLeitura;
    }
    static synchronized org.springframework.jdbc.datasource.SingleConnectionDataSource geotransitDS() {
        if (dsGeo == null) {
            String url = System.getenv().getOrDefault("DB_URL", "jdbc:mysql://localhost:3306/geotransit");
            if (!url.contains("rewriteBatchedStatements")) url += (url.contains("?") ? "&" : "?") + "rewriteBatchedStatements=true&characterEncoding=UTF-8";
            dsGeo = new org.springframework.jdbc.datasource.SingleConnectionDataSource(url, System.getenv().getOrDefault("DB_USER", "root"), System.getenv().getOrDefault("DB_PASS", "geotransit"), true);
            dsGeo.setAutoCommit(false);                   // a transaccao e a da ligacao: a rota grava e depois faz commit (ou rollback se falhar)
            if (ctx != null) ctx.getRegistry().bind("geotransitDS", dsGeo);
        }
        return dsGeo;
    }

    static CamelContext ctx;
    static ProducerTemplate prod;
    static ConsumerTemplate cons;
    static int abertos = 0;
    static boolean aberturaPeloSql = false;    // aberto pelo primeiro SQL (rota de tempo real): nao se fecha por causa dos outros passos

    /** Abre o Camel (se ainda nao estiver aberto). Cada abrir() tem de ter o seu fechar(). */
    static synchronized void abrir() throws Exception {
        abertos++;
        if (ctx != null) return;                         // ja aberto (por outro passo, ou pelo primeiro SQL)
        ctx = new DefaultCamelContext();
        ctx.disableJMX();
        ctx.start();
        prod = ctx.createProducerTemplate();
        cons = ctx.createConsumerTemplate();
        geotransitDS(); leituraDS(); loteDS();
    }

    static synchronized void fechar() {
        if (--abertos > 0) return;
        abertos = 0;
        if (aberturaPeloSql || externo) return;
        try { cons.stop(); prod.stop(); ctx.stop(); } catch (Exception e) { }
        ctx = null; prod = null; cons = null; fontes.clear();
    }

    /**
     * Escreve uma mensagem num canal. Se a aplicacao tem a rota "canal-<canal>" (direct:canal-<canal> -> kafka:<canal>, ver Ingestao.java),
     * a mensagem vai por essa rota; senao (passos corridos sozinhos) vai diretamente ao endpoint.
     */
    static void enviar(String canal, String chave, String valor) throws Exception {
        boolean rota = ctx != null && ctx.getRoute("canal-" + canal) != null;
        String uri = rota ? "direct:canal-" + canal : uriEscrita(canal);
        String corpo = rota ? valor : comCabecalho(valor, novoId());   // com rota, e a rota do canal que poe a versao e o id
        Exchange r = prod.send(uri, e -> { e.getIn().setHeader(KafkaConstants.KEY, chave); e.getIn().setBody(corpo); });
        if (r.getException() != null) throw r.getException();
    }

    /** Versao do esquema das mensagens (catalogo, seccao 6.2 do relatorio M3). Sobe quando o formato de um canal muda. */
    static final int VERSAO_ESQUEMA = 1;

    /** Poe "versao" no inicio da mensagem JSON, se ainda nao a tiver. Nao le o JSON todo (os GTFS chegam aos 30 MB). */
    static String comVersao(String json) {
        if (json == null) return null;
        String t = json.stripLeading();
        if (!t.startsWith("{") || t.startsWith("{\"versao\"")) return json;
        String resto = t.substring(1).stripLeading();
        return "{\"versao\":" + VERSAO_ESQUEMA + (resto.startsWith("}") ? "" : ",") + resto;
    }

    // ---- identificador da mensagem (ponto 6.6 do guiao M3: seguir uma mensagem nos logs, do principio ao fim)
    /** Um id novo: so quando a mensagem entra no pipeline (receber ou importar). Os filters seguintes mantem o id da mensagem que leram. */
    static String novoId() { return UUID.randomUUID().toString(); }
    /** Poe "versao" e "id_mensagem" no inicio da mensagem JSON, se ainda nao os tiver. Tal como comVersao, nao le o JSON todo. */
    static String comCabecalho(String json, String id) {
        if (json == null) return null;
        String t = json.stripLeading();
        if (!t.startsWith("{") || t.startsWith("{\"versao\"")) return json;
        String resto = t.substring(1).stripLeading();
        return "{\"versao\":" + VERSAO_ESQUEMA + ",\"id_mensagem\":\"" + id + "\"" + (resto.startsWith("}") ? "" : ",") + resto;
    }
    static final java.util.regex.Pattern ID_MENSAGEM = java.util.regex.Pattern.compile("^\\s*\\{\\s*\"versao\"\\s*:\\s*\\d+\\s*,\\s*\"id_mensagem\"\\s*:\\s*\"([^\"]+)\"");
    /** O id de uma mensagem lida de um canal (fica no inicio, posto por comCabecalho); null nas mensagens antigas, sem id. */
    static String idDe(String json) {
        if (json == null) return null;
        java.util.regex.Matcher m = ID_MENSAGEM.matcher(json.length() > 300 ? json.substring(0, 300) : json);
        return m.find() ? m.group(1) : null;
    }
    /** Uma linha de log com o id: "grep <id>" mostra o caminho todo da mensagem (receber -> validar -> gravar, ou -> map.rejeitados). */
    static void logId(String id, String texto) {
        System.out.println("[" + java.time.LocalTime.now().withNano(0) + "] id=" + (id == null ? "-" : id) + "  " + texto);
    }

    // ---- particoes e consumo dos grupos (Kafka Admin): usado pelo filter com replicas
    static org.apache.kafka.clients.admin.Admin admin;
    static synchronized org.apache.kafka.clients.admin.Admin admin() {
        if (admin == null) {
            Properties p = new Properties();
            p.put("bootstrap.servers", BROKERS); p.put("request.timeout.ms", "15000"); p.put("default.api.timeout.ms", "30000");
            admin = org.apache.kafka.clients.admin.Admin.create(p);
        }
        return admin;
    }
    /** O canal fica com pelo menos n particoes (cria-o, ou acrescenta particoes; nunca tira). Cada replica do grupo fica com uma parte. */
    static void garantirParticoes(String topico, int n) throws Exception {
        if (TESTE) return;
        var a = admin();
        if (!a.listTopics().names().get(30, java.util.concurrent.TimeUnit.SECONDS).contains(topico)) {
            a.createTopics(List.of(new org.apache.kafka.clients.admin.NewTopic(topico, n, (short) 1))).all().get(30, java.util.concurrent.TimeUnit.SECONDS);
            System.out.println("[Kafka] canal " + topico + " criado com " + n + " particoes");
            return;
        }
        int atual = a.describeTopics(List.of(topico)).allTopicNames().get(30, java.util.concurrent.TimeUnit.SECONDS).get(topico).partitions().size();
        if (atual < n) {
            a.createPartitions(Map.of(topico, org.apache.kafka.clients.admin.NewPartitions.increaseTo(n))).all().get(30, java.util.concurrent.TimeUnit.SECONDS);
            System.out.println("[Kafka] canal " + topico + ": " + atual + " -> " + n + " particoes");
        } else System.out.println("[Kafka] canal " + topico + ": " + atual + " particoes");
    }
    /** Mensagens do canal que o grupo ainda nao consumiu (fim de cada particao - offset confirmado pelo grupo). -1: o grupo ainda nao confirmou todas as particoes. */
    static long porConsumir(String grupo, String topico) throws Exception {
        if (TESTE) return 0;
        var a = admin();
        var conf = a.listConsumerGroupOffsets(grupo).partitionsToOffsetAndMetadata().get(15, java.util.concurrent.TimeUnit.SECONDS);
        int np = a.describeTopics(List.of(topico)).allTopicNames().get(15, java.util.concurrent.TimeUnit.SECONDS).get(topico).partitions().size();
        Map<org.apache.kafka.common.TopicPartition, org.apache.kafka.clients.admin.OffsetSpec> q = new HashMap<>();
        for (int i = 0; i < np; i++) q.put(new org.apache.kafka.common.TopicPartition(topico, i), org.apache.kafka.clients.admin.OffsetSpec.latest());
        var fim = a.listOffsets(q).all().get(15, java.util.concurrent.TimeUnit.SECONDS);
        long total = 0;
        for (var tp : q.keySet()) {
            var c = conf.get(tp);
            if (c == null) return -1;
            total += Math.max(0, fim.get(tp).offset() - c.offset());
        }
        return total;
    }

    /** Resposta de um pedido HTTP feito pelo Camel. */
    static class Resp {
        int codigo; byte[] corpo = new byte[0]; String ultimaModificacao = "";
    }

    /**
     * Pedido HTTP feito pelo Camel (componente camel-http), para o MAP e para os gateways (DC9).
     * Segue redirecionamentos e nao lanca excecao por causa do codigo: quem chama ve o codigo. So lanca se nao houver ligacao.
     */
    static Resp http(String metodo, String url, int segundos) throws Exception { return http(metodo, url, segundos, Map.of(), null); }

    /** O mesmo, com cabecalhos e corpo (usado no aviso push do servidor). */
    static Resp http(String metodo, String url, int segundos, Map<String, String> cabecalhos, String corpo) throws Exception {
        if (prod == null) throw new IllegalStateException("o Camel nao esta aberto (Canal.abrir)");
        String esquema = url.startsWith("https") ? "https" : "http";
        String uri = esquema + "://geotransit?throwExceptionOnFailure=false&followRedirects=true&connectTimeout=20000&responseTimeout=" + (segundos * 1000L);
        Exchange r = prod.send(uri, e -> {
            e.getIn().setHeader(Exchange.HTTP_URI, url);
            e.getIn().setHeader(Exchange.HTTP_METHOD, metodo);
            e.getIn().setHeader("User-Agent", "GeoTransit");
            cabecalhos.forEach((k, v) -> e.getIn().setHeader(k, v));
            e.getIn().setBody(corpo);
        });
        if (r.getException() != null) throw r.getException();
        Resp x = new Resp();
        x.codigo = r.getMessage().getHeader(Exchange.HTTP_RESPONSE_CODE, Integer.class);
        byte[] b = r.getMessage().getBody(byte[].class);
        if (b != null) x.corpo = b;
        String lm = r.getMessage().getHeader("Last-Modified", String.class);
        if (lm != null) x.ultimaModificacao = lm;
        return x;
    }

    /** GET que falha se a resposta nao for 2xx (o MAP falhou: quem chama trata como "sem ligacao"). */
    static byte[] get(String url, int segundos) throws Exception {
        Resp x = http("GET", url, segundos);
        if (x.codigo < 200 || x.codigo >= 300) throw new java.io.IOException("HTTP " + x.codigo + " em " + url);
        return x.corpo;
    }

    // ------------------------------------------------------------------ base de dados pelo Camel (componente camel-sql, DC13)
    // O SQL do GravarSql (consultar, atualizar, inserir em lote) e executado por rotas sql: do Camel, sobre a ligacao que a classe que chama ja abriu
    // (a transaccao continua a ser dessa ligacao: commit e rollback nao mudam).
    static final Map<Connection, String> fontes = new WeakHashMap<>();

    private static synchronized String fonte(Connection c) throws Exception {
        if (ctx == null || prod == null) {                 // pode ser chamado por uma rota que ainda nao abriu o Camel
            ctx = new DefaultCamelContext(); ctx.disableJMX(); ctx.start();
            prod = ctx.createProducerTemplate(); cons = ctx.createConsumerTemplate();
            aberturaPeloSql = true;
            geotransitDS(); leituraDS(); loteDS();
        }
        String nome = fontes.get(c);
        if (nome == null) {
            nome = "bd" + System.identityHashCode(c);
            ctx.getRegistry().bind(nome, new org.springframework.jdbc.datasource.SingleConnectionDataSource(c, true));
            fontes.put(c, nome);
        }
        return nome;
    }

    /** Larga a ligacao do Camel quando a classe que chama a fecha (para nao ficarem ligacoes mortas no registo). */
    static synchronized void soltar(Connection c) {
        String nome = fontes.remove(c);
        if (nome != null && ctx != null) ctx.getRegistry().unbind(nome);
    }

    private static Object correr(Connection c, String opcoes, String sql, Object corpo) throws Exception { return correrEm(fonte(c), opcoes, sql, corpo); }
    private static Object correrEm(String bd, String opcoes, String sql, Object corpo) throws Exception {
        if (prod == null) throw new IllegalStateException("o Camel nao esta aberto (Canal.abrir)");
        Exchange r = prod.send("sql:geotransit?dataSource=#" + bd + opcoes, e -> {
            e.getIn().setHeader("CamelSqlQuery", sql.replace('?', '#'));          // o camel-sql escreve os parametros com #
            e.getIn().setBody(corpo);
        });
        if (r.getException() != null) throw r.getException();
        return r.getMessage().getBody();
    }

    /** SELECT: devolve as linhas, cada uma com as colunas em texto (como getString). */
    static List<String[]> sqlConsultar(Connection c, int colunas, String sql, Object... a) throws Exception { return linhas(correr(c, "&outputType=SelectList", sql, new ArrayList<>(Arrays.asList(a))), colunas, sql); }
    /** O mesmo SELECT, sobre um bean DataSource do Camel (ex.: "geotransitLeitura"). */
    static List<String[]> consultar(String bean, int colunas, String sql, Object... a) throws Exception { return linhas(correrEm(bean, "&outputType=SelectList", sql, new ArrayList<>(Arrays.asList(a))), colunas, sql); }
    @SuppressWarnings("unchecked")
    private static List<String[]> linhas(Object corpo, int colunas, String sql) {
        List<Map<String, Object>> ls = (List<Map<String, Object>>) corpo;
        List<String[]> r = new ArrayList<>();
        if (ls == null) return r;
        for (Map<String, Object> m : ls) {
            if (m.size() < colunas) throw new IllegalStateException("o SELECT tem colunas com o mesmo nome (poe um AS): " + sql);
            String[] l = new String[colunas]; int i = 0;
            for (Object v : m.values()) { if (i >= colunas) break; l[i++] = v == null ? null : v.toString(); }
            r.add(l);
        }
        return r;
    }

    /** INSERT / UPDATE / DELETE com uma linha de parametros. */
    static void sqlAtualizar(Connection c, String sql, Object... a) throws Exception { correr(c, "", sql, new ArrayList<>(Arrays.asList(a))); }

    /** O mesmo SQL para varias linhas de parametros de uma vez (lote). */
    static void sqlLote(Connection c, String sql, List<List<Object>> linhas) throws Exception { correr(c, "&batch=true", sql, linhas); }

    // ---- Saidas dos filters: um filter nao escreve nos canais; "emite" e a ROTA encaminha cada saida (split + choice, ver Ingestao.java).
    // Fora de uma rota (passos corridos sozinhos) emite diretamente para o canal.
    static class Saida { final String canal, chave, valor; Saida(String c, String k, String v) { canal = c; chave = k; valor = v; } }
    static final ThreadLocal<List<Saida>> saidas = new ThreadLocal<>();
    static void emitir(String canal, String chave, String valor) throws Exception {
        List<Saida> l = saidas.get();
        if (l != null) l.add(new Saida(canal, chave, valor)); else enviar(canal, chave, valor);
    }
    /** Mensagem de erro (catalogo 6.2/6.3): junta o componente que rejeitou e o instante, e emite para map.rejeitados. */
    static void rejeitar(String componente, String chave, com.fasterxml.jackson.databind.node.ObjectNode o) throws Exception {
        o.put("componente", componente).put("instante", java.time.Instant.now().toString());
        emitir("map.rejeitados", chave, o.toString());
    }
    interface Passo { void faz() throws Exception; }
    /** Corre um passo de um filter e devolve o que ele emitiu. */
    static List<Saida> recolher(Passo p) throws Exception {
        List<Saida> l = new ArrayList<>();
        saidas.set(l);
        try { p.faz(); } finally { saidas.remove(); }
        return l;
    }

    /** Uma mensagem lida de um canal. */
    static class Msg {
        String canal, chave, valor; int particao; long offset;
    }
}
