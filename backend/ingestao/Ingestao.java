// ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
// Pacote (M2):     Ingestao de dados (nos: no de ingestao / importador do MAP / canais de mensagens)
// Papel (pattern): Routes (Camel): encadeiam os filters; temporizadores de 6 h e de 15 s
// Objeto(s) 4SRS:  nenhum proprio (liga {0a.4.4.c}, {0a.4.5.c}, {0a.4.6.c} e o passo de gravacao)
// UC folha (M2):   4.4, 4.5, 4.6
// Requisitos:      DES-02, FIA-03, FIA-04
// Decisoes:        DC1, DC2, DC9
// Entrada (pipe):  timers do Camel
// Saida (pipe):    chama os filters; os dados passam pelos canais Kafka (ver Canal.java)
// ----------------------------------------------------------------------------------------------------------------------
// Ingestao.java  -  as rotas do Apache Camel que encadeiam o pipeline da ingestao (DC9).
//
//   timer  ->  direct:importar  ->  direct:validar  ->  direct:gravar
//   (6 h)      MAP -> Kafka         Kafka -> Kafka       Kafka -> MySQL
//
// Cada passo le e escreve nos canais Kafka pelo Camel (ver Canal.java). Se um passo falhar, a rota pára e o erro fica registado.
//
// Correr:   java -cp "classes;lib\*;mysql-connector-j-26.10.0.jar" Ingestao uma-vez     (uma passagem e termina)
//           java -cp "classes;lib\*;mysql-connector-j-26.10.0.jar" Ingestao               (repete de 6 em 6 horas)
// O passo de gravar le sempre os canais desde o principio (nao duplica: o que ja esta gravado e saltado).
import java.util.Arrays;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.main.Main;

public class Ingestao extends RouteBuilder {
    static String[] args = new String[0];
    static volatile boolean falhou = false;

    @Override public void configure() {
        boolean umaVez = Arrays.asList(args).contains("uma-vez");
        String timer = "timer:ingestao?period=" + (6L * 3600 * 1000) + (umaVez ? "&repeatCount=1" : "");

        // um passo que falha pára esta passagem (os seguintes nao correm); na proxima volta tenta-se outra vez
        onException(Exception.class).handled(true)
            .process(x -> { falhou = true; System.out.println("ERRO na ingestao: " + x.getProperty(Exchange.EXCEPTION_CAUGHT, Exception.class).getMessage()); });

        from(timer).routeId("ingestao")
            .process(x -> System.out.println("\n[Camel] rota ingestao: PASSO 1/3 - importar do MAP para o Kafka"))
            .to("direct:importar")
            .process(x -> System.out.println("\n[Camel] rota ingestao: PASSO 2/3 - validar"))
            .to("direct:validar")
            .process(x -> System.out.println("\n[Camel] rota ingestao: PASSO 3/3 - gravar na BD"))
            .to("direct:gravar")
            .process(x -> System.out.println("\n[Camel] rota ingestao concluida" + (Arrays.asList(args).contains("uma-vez") ? "." : ". Proxima passagem daqui a 6 horas (Ctrl+C para parar).")));

        // Tempo real (4.5 receber e supervisionar -> gravar): de 15 em 15 s, o ritmo a que o feed da TUB e atualizado (DES-02). Corre ao lado da rota de 6 horas.
        // Nao corre em "uma-vez" (essa passagem e so do pipeline de 6 h). Um erro aqui nao pára a rota: regista-se e tenta-se outra vez na passagem seguinte.
        if (!umaVez) from("timer:tempo-real?period=15000&delay=20000").routeId("tempo-real")
            .process(x -> {
                try {
                    try { GatewaySimulado.executar(); }                      // gateway de teste (horario + atrasos simulados): entra no mesmo canal e e validado como os outros
                    catch (Exception e) { System.out.println("[Camel] gateway simulado: " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
                    passo("MapTempoReal", MapTempoReal.executar(new String[0]));
                    passo("ValidarTempoReal", ValidarTempoReal.executar(new String[0]));
                    passo("MapGravar", MapGravar.executar(new String[]{"so-tempo-real"}));
                } catch (Exception e) { System.out.println("[Camel] rota tempo-real: " + e.getClass().getSimpleName() + ": " + e.getMessage() + " (tenta outra vez daqui a 15 s)"); }
            });

        from("direct:importar").routeId("importar").process(x -> passo("MapImportar", MapImportar.executar(new String[]{"uma-vez"})));
        from("direct:validar").routeId("validar").process(x -> passo("MapValidar", MapValidar.executar(new String[0])));
        from("direct:gravar").routeId("gravar").process(x -> passo("MapGravar", MapGravar.executar(new String[]{"uma-vez", "do-inicio"})));
    }

    static void passo(String nome, int codigo) {
        if (codigo != 0) throw new IllegalStateException(nome + " terminou com erros (codigo " + codigo + ")");
    }

    public static void main(String[] a) throws Exception {
        args = a;
        System.out.println("[Camel] Apache Camel a iniciar (rota ingestao: importar -> validar -> gravar)...");
        Main m = new Main();
        m.configure().addRoutesBuilder(new Ingestao());
        if (Arrays.asList(a).contains("uma-vez")) m.configure().withDurationMaxMessages(1);
        m.run();
        if (falhou && Arrays.asList(a).contains("uma-vez")) System.exit(1);
    }
}
