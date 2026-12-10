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
