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

import java.util.*;
import org.apache.camel.CamelContext;
import org.apache.camel.ConsumerTemplate;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.impl.DefaultCamelContext;

public class Canal {
    static final String BROKERS = System.getenv().getOrDefault("KAFKA_BROKERS", "localhost:9092");
    static final long MAX = 33_554_432L;     // 32 MB: os GTFS e os temas podem passar 1 MB (o servidor Kafka tambem aceita 32 MB)

    static CamelContext ctx;
    static ProducerTemplate prod;
    static ConsumerTemplate cons;
    static int abertos = 0;

    /** Abre o Camel (se ainda nao estiver aberto). Cada abrir() tem de ter o seu fechar(). */
    static synchronized void abrir() throws Exception {
        if (abertos++ > 0) return;
        ctx = new DefaultCamelContext();
        ctx.disableJMX();
        ctx.start();
        prod = ctx.createProducerTemplate();
        cons = ctx.createConsumerTemplate();
    }

    static synchronized void fechar() {
        if (--abertos > 0) return;
        try { cons.stop(); prod.stop(); ctx.stop(); } catch (Exception e) { }
    }

    /** Escreve uma mensagem num canal (espera pela confirmacao do Kafka). */
    static void enviar(String canal, String chave, String valor) throws Exception {
        String uri = "kafka:" + canal + "?brokers=" + BROKERS + "&maxRequestSize=" + MAX + "&requestRequiredAcks=all";
        Exchange r = prod.send(uri, e -> { e.getIn().setHeader(KafkaConstants.KEY, chave); e.getIn().setBody(valor); });
        if (r.getException() != null) throw r.getException();
    }

    /** Uma mensagem lida de um canal. */
    static class Msg {
        String canal, chave, valor; int particao; long offset;
    }

    /**
     * Leitor de um canal. Leitura sempre "ate nao haver mais": quando ja nao chega nada durante um tempo, devolve vazio.
     *  - grupo != null  : le como esse grupo (guarda o que ja leu: so a partir de commit())
     *  - doInicio       : ignora o que o grupo ja leu e volta ao inicio do canal
     */
    static class Leitor {
        final String canal, uri; boolean primeira = true;
        Leitor(String canal, String grupo, boolean doInicio, boolean guardar) {
            this.canal = canal;
            this.uri = "kafka:" + canal + "?brokers=" + BROKERS + "&groupId=" + (doInicio ? grupo + "-" + System.currentTimeMillis() : grupo) + "&autoOffsetReset=earliest"
                + "&maxPartitionFetchBytes=" + MAX + "&fetchMaxBytes=" + (2 * MAX)
                + "&autoCommitEnable=" + guardar + "&autoCommitIntervalMs=1000";
        }
        /** Le uma mensagem, ou null se nao chegou nada dentro do tempo. */
        Msg ler(long esperaMs) {
            Exchange e = cons.receive(uri, primeira ? Math.max(esperaMs, 8000) : esperaMs);   // a 1a leitura inclui ligar ao Kafka
            if (e == null) return null;
            primeira = false;
            Msg m = new Msg();
            m.canal = canal;
            m.chave = e.getIn().getHeader(KafkaConstants.KEY, String.class);
            m.valor = e.getIn().getBody(String.class);
            Integer p = e.getIn().getHeader(KafkaConstants.PARTITION, Integer.class);
            Long o = e.getIn().getHeader(KafkaConstants.OFFSET, Long.class);
            m.particao = p == null ? 0 : p; m.offset = o == null ? -1 : o;
            return m;
        }
        /** Le tudo o que ha neste momento (3 esperas vazias seguidas = acabou), por ordem. */
        List<Msg> lerTudo() {
            List<Msg> r = new ArrayList<>();
            int vazios = 0;
            while (vazios < 3) {
                Msg m = ler(3000);
                if (m == null) { vazios++; continue; }
                vazios = 0; r.add(m);
            }
            return r;
        }
    }
}
