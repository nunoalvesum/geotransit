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
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.main.Main;

public class Ingestao extends RouteBuilder {
    static String[] args = new String[0];
    static volatile boolean falhou = false;
    static volatile Main principal;

    /** Canais Kafka (um por pipe do M2). Cada um tem a rota "canal-<nome>": direct:canal-<nome> -> kafka:<nome>. */
    static final String[] CANAIS = { "map.gtfs", "map.temas", "map.regioes", "map.gtfs.validado", "map.temas.validado", "map.regioes.validado",
        "map.tempo-real", "map.tempo-real.validado", "map.tempo-real.anonimizado", "map.estado", "map.rejeitados" };
    /** De que canal a gravacao do tempo real le (TM9, recombinar o pipeline). Por omissao, o do Validar; com o filter de anonimizar, map.tempo-real.anonimizado. */
    static final String GRAVAR_TEMPO_REAL_DE = System.getenv().getOrDefault("GRAVAR_TEMPO_REAL_DE", "map.tempo-real.validado");
    static final String REJEITADOS = "direct:canal-map.rejeitados";
    static final String HTTP = "?throwExceptionOnFailure=false&followRedirects=true&connectTimeout=20000&responseTimeout=60000";
    static final String SQL = "sql:geotransit?dataSource=#geotransitDS&batch=true";

    /**
     * Antes de a mensagem seguir para map.rejeitados (Dead Letter Channel, DC4): poe a origem e o motivo no corpo e faz o que cada rota precisa
     * (as rotas de gravar desfazem o que ficou a meio; as do pipeline de 6 h marcam a passagem como falhada).
     */
    static void aoFalhar(Exchange x) {
        Throwable e = x.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class);
        String corpo = x.getIn().getBody(String.class);
        String motivo = e == null ? "erro" : e.getClass().getSimpleName() + ": " + e.getMessage();
        String rota = x.getFromRouteId() == null ? "" : x.getFromRouteId();
        if (rota.equals("gravar-bd")) MapGravar.reverterRT(x.getIn().getHeader("topico", String.class), corpo, e);
        if (Set.of("ingestao", "importar", "validar", "gravar").contains(rota)) { falhou = true; System.out.println("ERRO na ingestao: " + (e == null ? "" : e.getMessage())); }
        com.fasterxml.jackson.databind.node.ObjectNode o = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        o.put("origem", rota).put("motivo", motivo).put("mensagem", corpo == null ? "" : corpo.length() > 2000 ? corpo.substring(0, 2000) + "..." : corpo);
        x.getIn().setHeader("kafka.KEY", rota);
        x.getIn().setBody(o.toString());
        System.out.println("[Camel] rota " + rota + ": mensagem rejeitada -> map.rejeitados (" + motivo + ")");
    }

    @Override public void configure() {
        Canal.usar(getContext());                              // um so contexto do Camel: este (os passos usam-no atraves do Canal)
        boolean umaVez = Arrays.asList(args).contains("uma-vez");
        boolean soTempoReal = Arrays.asList(args).contains("tempo-real");   // arrancar sem voltar a importar o MAP agora (a base ja tem os dados): a primeira importacao fica para daqui a 6 h
        String timer = "timer:ingestao?period=" + (6L * 3600 * 1000) + (umaVez ? "&repeatCount=1" : "") + (soTempoReal ? "&delay=" + (6L * 3600 * 1000) : "");

        // Dead Letter Channel para todas as rotas: o que nao se conseguiu processar segue para map.rejeitados, com a origem e o motivo.
        errorHandler(deadLetterChannel(REJEITADOS).useOriginalMessage().maximumRedeliveries(0).onPrepareFailure(Ingestao::aoFalhar));

        // Os canais: tudo o que os filters escrevem passa por uma rota (direct -> kafka). Sem handler proprio: se o Kafka falhar, quem escreve ve o erro.
        // Cada mensagem leva a versao do esquema ("versao": 1, catalogo 6.2), posta aqui para todos os canais.
        for (String c : CANAIS) from("direct:canal-" + c).routeId("canal-" + c).errorHandler(noErrorHandler())
            .process(x -> x.getIn().setBody(Canal.comVersao(x.getIn().getBody(String.class))))
            .to(Canal.uriEscrita(c));

        // TM5 / SUP-04: modos so para as replicas da validacao dos horarios (nao arrancam o resto da ingestao)
        if (Arrays.asList(args).contains("validar-gtfs")) { gtfsValidar(); return; }
        if (Arrays.asList(args).contains("republicar-gtfs")) { republicarGtfs(); return; }
        // TM8 / FIA-02: envia para map.tempo-real UMA leitura com um veiculo invalido (latitude 999) e termina
        if (Arrays.asList(args).contains("injetar-invalido")) {
            from("timer:injetar-invalido?repeatCount=1&delay=1000").routeId("injetar-invalido")
                .process(x -> MapImportar.log("injetar-invalido: enviado para map.tempo-real o veiculo " + GatewaySimulado.injetarInvalido("cim-ave") + " (cim-ave, lat 999)"))
                .process(x -> new Thread(() -> principal.completed()).start());
            return;
        }

        from(timer).routeId("ingestao")
            // uma-vez: quando a passagem acaba (bem ou mal) o Camel para. (Nao usar withDurationMaxMessages: cada mensagem enviada ao Kafka no passo 1 contava e o Camel desligava a meio.)
            .onCompletion().process(x -> { if (umaVez) new Thread(() -> principal.completed()).start(); }).end()
            .process(x -> System.out.println("\n[Camel] rota ingestao: PASSO 1/3 - importar do MAP para o Kafka"))
            .to("direct:importar")
            .process(x -> System.out.println("\n[Camel] rota ingestao: PASSO 2/3 - validar"))
            .to("direct:validar")
            .process(x -> System.out.println("\n[Camel] rota ingestao: PASSO 3/3 - gravar na BD"))
            .to("direct:gravar")
            .process(x -> System.out.println("\n[Camel] rota ingestao concluida" + (umaVez ? "." : ". Proxima passagem daqui a 6 horas (Ctrl+C para parar).")));

        if (!umaVez) {
            // ---------------------------------------------------------------- tempo real: receber (4.5)
            // Catalogo do MAP: de hora a hora, pedido HTTP pelo Camel; a rota entrega o JSON ao MapTempoReal (descobre os feeds).
            from("timer:tempo-real-catalogo?period=3600000&delay=1000").routeId("tempo-real-catalogo")
                .setHeader(Exchange.HTTP_URI, constant(MapTempoReal.API)).setHeader(Exchange.HTTP_METHOD, constant("GET"))
                .to("https://geotransit" + HTTP)
                .process(x -> MapTempoReal.catalogo(x.getIn().getBody(String.class)));

            // Adaptadores por configuracao (DC3): de 15 em 15 s, compara os feeds que devem existir (catalogo do MAP + gateways da tabela fornecimento)
            // com as rotas que estao a correr, e cria uma rota por feed (timer -> http -> kafka) ou retira a que ja nao existe.
            // Um gateway novo na BD vale na passagem seguinte, sem mexer no codigo.
            from("timer:tempo-real-feeds?period=15000&delay=10000").routeId("tempo-real-feeds")
                .process(x -> sincronizarFeeds(x.getContext()));

            // Gateway de teste (horario + atrasos simulados): entra no mesmo canal e e validado como os outros
            from("timer:gateway-simulado?period=15000&delay=20000").routeId("gateway-simulado")
                .process(x -> { try { GatewaySimulado.executar(); } catch (Exception e) { System.out.println("[Camel] gateway simulado: " + e.getClass().getSimpleName() + ": " + e.getMessage()); } });

            // ---------------------------------------------------------------- tempo real: validar (4.6)
            // O filter valida cada leitura assim que chega (DES-01) e devolve o que ha a enviar; a rota separa-o (split) e encaminha cada saida pelo seu destino (choice).
            from(Canal.uriLeitura("map.tempo-real", "geotransit-validar-tempo-real")).routeId("tempo-real-validar")
                .process(x -> x.getIn().setBody(ValidarTempoReal.classificar(x.getIn().getBody(String.class))))
                .split(body())
                    .process(x -> {
                        Canal.Saida sd = x.getIn().getBody(Canal.Saida.class);
                        x.getIn().setHeader("kafka.KEY", sd.chave); x.getIn().setHeader("canal", sd.canal); x.getIn().setBody(sd.valor);
                    })
                    .choice()
                        .when(header("canal").isEqualTo("map.tempo-real.validado")).to("direct:canal-map.tempo-real.validado")
                        .when(header("canal").isEqualTo("map.estado")).to("direct:canal-map.estado")
                        .otherwise().to(REJEITADOS)
                    .end()
                .end();

            // Supervisao (4.5 · FIA-03): de 15 em 15 s, os gateways calados ha mais de 60 s passam a "desatualizado"; um feed em mau estado tem a sua rota reiniciada (DC5)
            from("timer:tempo-real-supervisao?period=" + (1000L * Long.parseLong(System.getenv().getOrDefault("SUPERVISAO_S", "15"))) + "&delay=25000").routeId("tempo-real-supervisao")   // ritmo da supervisao: SUPERVISAO_S, 15 s por omissao
                .process(x -> ValidarTempoReal.supervisionar())
                .process(x -> supervisarFeeds(x.getContext()));

            // ---------------------------------------------------------------- tempo real: gravar (4.6 F4)
            // Os dois canais (posicoes/atrasos validados e estado dos fornecimentos) desaguam numa fila com um unico consumidor: a BD tem uma ligacao so (#geotransitDS)
            // e cada mensagem e gravada de uma vez, sem se misturar com outra.
            // ---------------------------------------------------------------- tempo real: anonimizar (filter opcional, TM9)
            // So existe quando a gravacao le de map.tempo-real.anonimizado: le o que o Validar escreveu, troca o id dos veiculos e passa ao canal seguinte.
            if (GRAVAR_TEMPO_REAL_DE.equals("map.tempo-real.anonimizado"))
                from(Canal.uriLeitura("map.tempo-real.validado", "geotransit-anonimizar-tempo-real")).routeId("tempo-real-anonimizar")
                    .process(x -> { String k = x.getIn().getHeader("kafka.KEY", String.class); String b = AnonimizarTempoReal.anonimizar(x.getIn().getBody(String.class)); x.getIn().removeHeaders("*"); x.getIn().setHeader("kafka.KEY", k); x.getIn().setBody(b); })
                    .to("direct:canal-map.tempo-real.anonimizado");

            System.out.println("[Camel] tempo real: a gravacao le de " + GRAVAR_TEMPO_REAL_DE);
            for (String[] r : new String[][] { { GRAVAR_TEMPO_REAL_DE, "tempo-real-gravar" }, { "map.estado", "estado-gravar" } })
                from(Canal.uriLeitura(r[0], "geotransit-" + r[1])).routeId(r[1])
                    .setHeader("topico", constant(r[0]))
                    .to("seda:gravar-bd?size=5000&blockWhenFull=true");

            from("seda:gravar-bd?concurrentConsumers=1&size=5000&blockWhenFull=true").routeId("gravar-bd")
                .choice()
                    .when(header("topico").isEqualTo("map.estado")).to("direct:gravar-estado")
                    .otherwise().to("direct:gravar-posicoes")
                .end();

            // Estado: os UPDATE do fornecimento (to sql), o commit e os avisos push (to https)
            from("direct:gravar-estado").routeId("gravar-estado")
            .process(x -> x.setProperty("estado", MapGravar.planearEstado(x.getIn().getBody(String.class))))
            .filter(x -> x.getProperty("estado") != null)
                // os UPDATE do fornecimento (to sql), depois o commit, depois os avisos push (to https)
                .process(x -> x.getIn().setBody(((GravarEstado.PlanoEstado) x.getProperty("estado")).updates))
                .split(body())
                    .process(x -> { Object[] u = x.getIn().getBody(Object[].class); x.getIn().setHeader("CamelSqlQuery", ((String) u[0]).replace('?', '#')); x.getIn().setBody(u[1]); })
                    .to("sql:geotransit?dataSource=#geotransitDS")
                .end()
                .process(x -> MapGravar.concluirEstado((GravarEstado.PlanoEstado) x.getProperty("estado")))
                .process(x -> x.getIn().setBody(((GravarEstado.PlanoEstado) x.getProperty("estado")).avisos))
                .split(body())
                    .doTry()
                        .process(x -> {
                            String[] a = x.getIn().getBody(String[].class);
                            x.getIn().setHeader(Exchange.HTTP_URI, GravarEstado.PUSH_URL + "/api/push/evento"); x.getIn().setHeader(Exchange.HTTP_METHOD, "POST");
                            x.getIn().setHeader("Content-Type", "application/json"); x.getIn().setHeader("Authorization", "Bearer " + GravarEstado.PUSH_TOKEN);
                            x.getIn().setHeader("esquema", GravarEstado.PUSH_URL.startsWith("https") ? "https" : "http");
                            x.getIn().setHeader("aviso", a[0] + " " + a[1]);
                            x.getIn().setBody(GravarEstado.corpoAviso(a));
                        })
                        .toD("${header.esquema}://geotransit?throwExceptionOnFailure=false&followRedirects=true&connectTimeout=20000&responseTimeout=90000")
                        .process(x -> { Integer c = x.getIn().getHeader(Exchange.HTTP_RESPONSE_CODE, Integer.class);
                            GravarSql.log("aviso push (" + x.getIn().getHeader("aviso") + "): " + (c != null && c == 200 ? "enviado" : "o servidor respondeu " + c)); })
                    .doCatch(Exception.class)
                        .process(x -> GravarSql.log("aviso push falhou: " + x.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class).getMessage()))
                    .end()
                .end()
            .end()
                ;

            // Posicoes e atrasos: to sql em lote, depois limpeza e commit
            from("direct:gravar-posicoes").routeId("gravar-posicoes")
            .process(x -> x.setProperty("plano", MapGravar.planearRT(x.getIn().getBody(String.class))))
            // veiculos: upsert das posicoes e lista dos ids presentes (to sql, em lote); atrasos: um UPDATE por viagem (to sql, em lote)
            .filter(x -> plano(x) != null && plano(x).veiculos() && plano(x).temPosicoes())
                .process(x -> { x.getIn().setBody(plano(x).posicoes); x.getIn().setHeader("CamelSqlQuery", plano(x).sqlPosicoes); })
                .to(SQL)
                .process(x -> { x.getIn().setBody(plano(x).ids); x.getIn().setHeader("CamelSqlQuery", GravarTempoReal.SQL_IDS); })
                .to(SQL)
            .end()
            .filter(x -> plano(x) != null && !plano(x).veiculos() && plano(x).temAtrasos())
                .process(x -> { x.getIn().setBody(plano(x).atrasos); x.getIn().setHeader("CamelSqlQuery", GravarTempoReal.SQL_ATRASO); })
                .to(SQL)
            .end()
            .filter(x -> plano(x) != null).process(x -> MapGravar.concluirRT(plano(x))).end()
                ;
        }

        // ---------------------------------------------------------------- pipeline de 6 h, passo 1: importar (4.4)
        // catalogo do MAP (http) -> fontes diretas (http HEAD) -> um pedido por recurso (http) -> canal map.gtfs / map.temas -> regioes (http) -> canal map.regioes
        from("direct:importar").routeId("importar")
            .process(x -> x.setProperty("ciclo", MapImportar.iniciar()))
            .doTry()
                .process(x -> pedido(x, MapImportar.API, "GET"))
                .toD(httpDinamico(60))
                .process(x -> x.setProperty("ok", MapImportar.catalogo(ciclo(x), codigo(x), x.getIn().getBody(byte[].class), null)))
            .doCatch(Exception.class)
                .process(x -> x.setProperty("ok", MapImportar.catalogo(ciclo(x), null, null, x.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class))))
            .end()
            .filter(x -> Boolean.TRUE.equals(x.getProperty("ok")))
                .to("direct:importar-diretas")
                .to("direct:importar-recursos")
                .process(x -> MapImportar.fim(ciclo(x)))
            .end()
            .to("direct:importar-regioes")
            .process(x -> MapImportar.guardar(ciclo(x)));

        // fontes que nao vem do MAP (HEAD para saber a data de atualizacao)
        // a lista: as de configuracao (TUB, -Dmap.diretas) + as GTFS ligadas pelo assistente, lidas da BD por to sql: (so SELECT)
        from("direct:importar-diretas").routeId("importar-diretas")
            .doTry()
                .process(x -> { x.getIn().setHeader("CamelSqlQuery", MapImportar.SQL_GTFS_DIRETAS); x.getIn().setBody(new java.util.ArrayList<>()); })
                .to("sql:geotransit?dataSource=#geotransitLeitura&outputType=SelectList")
                .process(x -> x.getIn().setBody(MapImportar.fontesDiretas(x.getIn().getBody(java.util.List.class))))
            .doCatch(Exception.class)
                .process(x -> { MapImportar.log("nao consegui ler as fontes GTFS diretas da BD (" + x.getProperty(Exchange.EXCEPTION_CAUGHT, Exception.class) + "): so as da configuracao"); x.getIn().setBody(MapImportar.fontesDiretas(null)); })
            .end()
            .removeHeader("CamelSqlQuery")
            .split(body())
                .process(x -> x.setProperty("direta", x.getIn().getBody(String[].class)))
                .doTry()
                    .process(x -> pedido(x, ((String[]) x.getProperty("direta"))[4], "HEAD"))
                    .toD(httpDinamico(30))
                    .process(x -> { MapImportar.Rec r = MapImportar.direta((String[]) x.getProperty("direta"), codigo(x), x.getIn().getHeader("Last-Modified", String.class)); if (r != null) ciclo(x).recs.add(r); })
                .doCatch(Exception.class)
                    .process(x -> MapImportar.log("FONTE DIRETA " + ((String[]) x.getProperty("direta"))[2] + " sem ligacao: " + x.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class).getClass().getSimpleName() + " (ignorada)"))
                .end()
            .end();

        // cada recurso: decidir -> descarregar (http) -> montar a mensagem -> canal Kafka. Uma falha so afeta esse recurso.
        from("direct:importar-recursos").routeId("importar-recursos")
            .process(x -> x.getIn().setBody(new ArrayList<>(ciclo(x).recs)))
            .split(body())
                .process(x -> { x.setProperty("rec", x.getIn().getBody(MapImportar.Rec.class)); x.setProperty("saltar", !MapImportar.precisaDescarregar(ciclo(x), rec(x))); })
                .doTry()
                    .to("direct:importar-recurso")
                .doCatch(Exception.class)
                    .process(x -> MapImportar.falhou(ciclo(x), rec(x), x.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class)))
                .end()
            .end();

        // os passos de um recurso (sem tratamento de erros: quem chama apanha a falha)
        from("direct:importar-recurso").routeId("importar-recurso").errorHandler(noErrorHandler())
            .filter(x -> !saltar(x)).process(x -> pedido(x, rec(x).url, "GET")).toD(httpDinamico(180)).end()
            .filter(x -> !saltar(x)).process(x -> {
                String[] m = MapImportar.mensagem(ciclo(x), rec(x), codigo(x), x.getIn().getBody(byte[].class));
                if (m == null) x.setProperty("saltar", true);
                else { x.getIn().removeHeaders("*"); x.getIn().setHeader("canal", m[0]); x.getIn().setHeader("kafka.KEY", m[1]); x.getIn().setBody(m[2]); }
            }).end()
            .filter(x -> !saltar(x)).toD("direct:canal-${header.canal}").process(x -> MapImportar.enviado(ciclo(x), rec(x))).end()
            ;

        // regioes (DGT): so de 30 em 30 dias; ficheiro local ou pedido http; canal map.regioes
        from("direct:importar-regioes").routeId("importar-regioes")
            .doTry()
                .to("direct:importar-regioes-passos")
            .doCatch(Exception.class)
                .process(x -> MapImportar.regioesFalhou(x.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class)))
            .end();

        from("direct:importar-regioes-passos").routeId("importar-regioes-passos").errorHandler(noErrorHandler())
            .process(x -> { x.setProperty("saltar", !MapImportar.regioesPrecisa(ciclo(x))); x.setProperty("local", false); })
            .filter(x -> !saltar(x)).process(x -> {
                byte[] b = MapImportar.regioesLocal();
                if (b != null) { x.getIn().setBody(b); x.setProperty("local", true); } else pedido(x, MapImportar.URL_CAOP, "GET");
            }).end()
            .filter(x -> !saltar(x) && !Boolean.TRUE.equals(x.getProperty("local"))).toD(httpDinamico(300)).end()
            .filter(x -> !saltar(x)).process(x -> {
                if (!Boolean.TRUE.equals(x.getProperty("local")) && (codigo(x) == null || codigo(x) != 200)) throw new java.io.IOException("HTTP " + codigo(x));
                String m = MapImportar.regioesMensagem(ciclo(x), x.getIn().getBody(byte[].class));
                if (m == null) x.setProperty("saltar", true);
                else { x.getIn().removeHeaders("*"); x.getIn().setHeader("kafka.KEY", "DGT"); x.getIn().setBody(m); }
            }).end()
            .filter(x -> !saltar(x)).to("direct:canal-map.regioes").end()
            ;

        // ---------------------------------------------------------------- pipeline de 6 h, passo 2: validar (4.6)
        // Ler um canal ate nao haver mais (ConsumerTemplate do Camel sobre o Kafka, grupo novo, desde o inicio): o corpo fica com a lista de mensagens. 3 esperas vazias seguidas = acabou.
        from("direct:ler-canal").routeId("ler-canal").errorHandler(noErrorHandler())
            .process(x -> { x.setProperty("msgs", new ArrayList<Canal.Msg>()); x.setProperty("vazios", 0); })
            .loopDoWhile(x -> (Integer) x.getProperty("vazios") < 3)
                .process(Ingestao::lerUm)
            .end()
            .process(x -> x.getIn().setBody(x.getProperty("msgs")));

        // O que um filter emitiu (estado, rejeitados, validado): split e choice pelo destino.
        from("direct:encaminhar").routeId("encaminhar").errorHandler(noErrorHandler())
            .split(body())
                .process(x -> {
                    Canal.Saida sd = x.getIn().getBody(Canal.Saida.class);
                    x.getIn().setHeader("kafka.KEY", sd.chave); x.getIn().setHeader("canal", sd.canal); x.getIn().setBody(sd.valor);
                })
                .choice()
                    .when(header("canal").isEqualTo("map.rejeitados")).to(REJEITADOS)
                    .when(header("canal").isEqualTo("map.estado")).to("direct:canal-map.estado")
                    .otherwise().toD("direct:canal-${header.canal}")
                .end()
            .end();

        // regioes -> horarios -> temas (as regioes primeiro: dao a regiao a cada paragem, rota e ponto)
        from("direct:validar").routeId("validar")
            .process(x -> { x.setProperty("om", MapValidar.om()); x.getIn().setHeader("fonte", Canal.uriLeituraInicio("map.regioes")); })
            .to("direct:ler-canal")
            .process(x -> {
                ObjectMapper om = om(x); com.fasterxml.jackson.databind.JsonNode ult = ValidarRegioes.ultima(om, msgs(x));
                List<ValidarRegioes.ResRegiao>[] regs = new List[1];
                x.getIn().setBody(Canal.recolher(() -> regs[0] = ValidarRegioes.validar(om, ult)));
                x.setProperty("regs", regs[0]);
                System.out.println();
            })
            .to("direct:encaminhar")
            .process(x -> x.getIn().setHeader("fonte", Canal.uriLeituraInicio("map.gtfs")))
            .to("direct:ler-canal")
            .process(x -> x.getIn().setBody(ValidarGtfs.escolher(om(x), msgs(x))))
            .split(body())
                .process(x -> { var m = x.getIn().getBody(com.fasterxml.jackson.databind.JsonNode.class); x.getIn().setBody(Canal.recolher(() -> ValidarGtfs.validarUm(om(x), m, regs(x)))); })
                .to("direct:encaminhar")
            .end()
            .process(x -> x.getIn().setHeader("fonte", Canal.uriLeituraInicio("map.temas")))
            .to("direct:ler-canal")
            .process(x -> {
                var ultimos = ValidarTemas.escolher(om(x), msgs(x));
                x.setProperty("ultimos", ultimos);
                System.out.println(); System.out.println("==== TEMAS ====");
                x.getIn().setBody(new ArrayList<>(ultimos.keySet()));
            })
            .split(body())
                .process(x -> { String k = x.getIn().getBody(String.class); x.getIn().setBody(Canal.recolher(() -> ValidarTemas.validarUm(om(x), ultimos(x), k, regs(x)))); })
                .to("direct:encaminhar")
            .end()
            .process(x -> System.out.println("Fim."));

        // ---------------------------------------------------------------- pipeline de 6 h, passo 3: gravar (4.6 F4)
        // Para cada canal validado: ler-canal (pollEnrich do Kafka) -> so as mensagens distintas -> split -> gravar cada uma na BD
        // (as classes Gravar* fazem o SQL pelo camel-sql, DC13) -> no fim, a verificacao da BD.
        from("direct:gravar").routeId("gravar")
            .process(x -> { MapGravar.iniciarLote(); x.setProperty("om", MapValidar.om()); x.getIn().setBody(Arrays.asList(MapGravar.CANAIS_LOTE)); })
            .split(body())
                .process(x -> { String t = x.getIn().getBody(String.class); x.setProperty("topico", t); x.getIn().setHeader("fonte", Canal.uriLeituraInicio(t)); })
                .to("direct:ler-canal")
                .process(x -> x.getIn().setBody(MapGravar.distintas((String) x.getProperty("topico"), msgs(x), om(x))))
                .split(body())
                    .choice()
                        .when(x -> MapGravar.TOPICO_REGIOES.equals(x.getProperty("topico"))).to("direct:gravar-regioes")   // o Java converte, o Camel grava (sql:)
                        .otherwise().process(x -> MapGravar.aplicarUm((String) x.getProperty("topico"), x.getIn().getBody(Canal.Msg.class), om(x)))
                    .end()
                .end()
            .end()
            .process(x -> passo("MapGravar", MapGravar.terminarLote()));

        // regioes: planear (Java) -> sql: em lote (Camel) -> commit; se falhar, rollback e o erro fica registado no fornecimento (como as outras mensagens)
        from("direct:gravar-regioes").routeId("gravar-regioes").errorHandler(noErrorHandler())
            .doTry()
                .process(x -> {
                    Canal.Msg m = x.getIn().getBody(Canal.Msg.class); x.setProperty("regMsg", m);
                    List<List<Object>> linhas = MapGravar.planearRegioes(m, om(x)); x.setProperty("regN", linhas.size());
                    x.getIn().setBody(linhas); x.getIn().setHeader("CamelSqlQuery", GravarRegioes.SQL);
                })
                .to("direct:gravar-regioes-sql")
                .process(x -> MapGravar.concluirRegioes((Integer) x.getProperty("regN")))
            .doCatch(Exception.class)
                .process(x -> MapGravar.falharRegioes(x.getProperty("regMsg", Canal.Msg.class), om(x), x.getProperty(Exchange.EXCEPTION_CAUGHT, Exception.class)))
            .end();
        // o passo do Camel que grava (so se houver linhas); a excecao sobe para o doTry acima
        from("direct:gravar-regioes-sql").routeId("gravar-regioes-sql").errorHandler(noErrorHandler())
            .filter(x -> (Integer) x.getProperty("regN") > 0)
                .to("sql:geotransit?dataSource=#geotransitLote&batch=true")
            .end();
    }

    // ---------------------------------------------------------------- replicas de gtfs-validar (TM5, SUP-04, DC2)
    // "Ingestao validar-gtfs": uma replica do filter gtfs-validar (4.6). Consome map.gtfs no grupo geotransit-validar-gtfs:
    // cada replica que arranca entra no grupo e o Kafka reparte as particoes do topico entre elas (e volta a repartir quando uma para).
    // O offset so e confirmado (commit) depois de a mensagem estar validada e emitida: se a replica parar a meio, a mensagem volta a ser
    // entregue a outra replica do grupo. Uma mensagem de cada vez (maxPollRecords=1), porque cada GTFS demora segundos a validar.
    static final String GRUPO_GTFS = "geotransit-validar-gtfs";
    static List<ValidarRegioes.ResRegiao> regsReplica;
    void gtfsValidar() {
        String uri = "kafka:map.gtfs?brokers=" + Canal.BROKERS + "&groupId=" + GRUPO_GTFS + "&autoOffsetReset=latest"
            + "&autoCommitEnable=false&allowManualCommit=true&maxPollRecords=1"
            + "&maxPartitionFetchBytes=" + Canal.MAX + "&fetchMaxBytes=" + (2 * Canal.MAX);
        from(uri).routeId("gtfs-validar")
            .process(x -> {
                ObjectMapper om = MapValidar.om();
                if (regsReplica == null) {          // as regioes (regra 5.4) leem-se uma vez, do canal map.regioes, sem voltar a emitir map.regioes.validado
                    com.fasterxml.jackson.databind.JsonNode ult = ValidarRegioes.ultima(om, lerTudo(Canal.uriLeituraInicio("map.regioes")));
                    Canal.recolher(() -> regsReplica = ValidarRegioes.validar(om, ult));
                }
                com.fasterxml.jackson.databind.JsonNode m = om.readTree(x.getIn().getBody(String.class));
                Integer p = x.getIn().getHeader("kafka.PARTITION", Integer.class); Long o = x.getIn().getHeader("kafka.OFFSET", Long.class);
                long t0 = System.currentTimeMillis();
                MapImportar.log("gtfs-validar: particao " + p + " offset " + o + " | " + m.path("autoridade").asText() + " | " + m.path("recurso").asText() + " -> a validar");
                for (Canal.Saida sd : Canal.recolher(() -> ValidarGtfs.validarUm(om, m, regsReplica))) Canal.enviar(sd.canal, sd.chave, sd.valor);
                x.getIn().getHeader(org.apache.camel.component.kafka.KafkaConstants.MANUAL_COMMIT, org.apache.camel.component.kafka.consumer.KafkaManualCommit.class).commit();
                MapImportar.log(String.format("gtfs-validar: particao %d | %s validado em %.1f s (offset confirmado)", p, m.path("autoridade").asText(), (System.currentTimeMillis() - t0) / 1000.0));
            });
        System.out.println("[Camel] replica gtfs-validar: grupo " + GRUPO_GTFS + " (Ctrl+C para parar esta replica)");
    }
    // "Ingestao republicar-gtfs": volta a pôr em map.gtfs a ultima versao dos horarios de cada autoridade (le o proprio canal, nao vai ao MAP),
    // com a chave autoridade, para as replicas terem trabalho. Com o topico em 4 particoes, a chave decide a particao de cada autoridade.
    // Repetidas nao fazem mal: a validacao e a gravacao ficam so com a ultima de cada ficheiro.
    void republicarGtfs() {
        from("timer:republicar-gtfs?repeatCount=1&delay=1000").routeId("republicar-gtfs")
            .process(x -> {
                ObjectMapper om = MapValidar.om();
                List<com.fasterxml.jackson.databind.JsonNode> ult = ValidarGtfs.escolher(om, lerTudo(Canal.uriLeituraInicio("map.gtfs")));
                MapImportar.log("republicar-gtfs: " + ult.size() + " redes a enviar para map.gtfs (inicio)");
                for (com.fasterxml.jackson.databind.JsonNode m : ult) {
                    Canal.enviar("map.gtfs", m.path("autoridade").asText(), om.writeValueAsString(m));
                    MapImportar.log("republicar-gtfs: enviado " + m.path("autoridade").asText() + " | " + m.path("recurso").asText());
                }
                MapImportar.log("republicar-gtfs: fim");
            })
            .process(x -> new Thread(() -> principal.completed()).start());
    }
    /** Le um canal inteiro (grupo novo, desde o inicio) ate 3 esperas vazias seguidas, como a rota "ler-canal". */
    static List<Canal.Msg> lerTudo(String uri) {
        List<Canal.Msg> l = new ArrayList<>();
        int vazios = 0; boolean primeira = true;
        while (vazios < 3) {
            Exchange e = Canal.cons.receive(uri, primeira ? 8000 : 3000); primeira = false;
            if (e == null || e.getIn().getBody() == null) { vazios++; continue; }
            Canal.Msg m = new Canal.Msg();
            m.chave = e.getIn().getHeader("kafka.KEY", String.class); m.valor = e.getIn().getBody(String.class);
            l.add(m); vazios = 0;
        }
        return l;
    }

    // ---- pecas das rotas de importar: pedido http pelo Camel (camel-http)
    static MapImportar.Ciclo ciclo(Exchange x) { return x.getProperty("ciclo", MapImportar.Ciclo.class); }
    static MapImportar.Rec rec(Exchange x) { return x.getProperty("rec", MapImportar.Rec.class); }
    static boolean saltar(Exchange x) { return Boolean.TRUE.equals(x.getProperty("saltar")); }
    static Integer codigo(Exchange x) { return x.getIn().getHeader(Exchange.HTTP_RESPONSE_CODE, Integer.class); }
    /** Prepara um pedido http: o endereco e o metodo vao em cabecalhos e o esquema escolhe o componente (http ou https). */
    static void pedido(Exchange x, String url, String metodo) {
        x.getIn().removeHeaders("*");
        x.getIn().setHeader(Exchange.HTTP_URI, url); x.getIn().setHeader(Exchange.HTTP_METHOD, metodo);
        x.getIn().setHeader("User-Agent", "GeoTransit"); x.getIn().setHeader("esquema", url.startsWith("https") ? "https" : "http");
        x.getIn().setBody(null);
    }
    static String httpDinamico(int segundos) { return "${header.esquema}://geotransit?throwExceptionOnFailure=false&followRedirects=true&connectTimeout=20000&responseTimeout=" + (segundos * 1000L); }

    // ---- pecas das rotas de validar
    static ObjectMapper om(Exchange x) { return x.getProperty("om", ObjectMapper.class); }
    @SuppressWarnings("unchecked") static List<Canal.Msg> msgs(Exchange x) { return x.getIn().getBody(List.class); }
    @SuppressWarnings("unchecked") static List<ValidarRegioes.ResRegiao> regs(Exchange x) { return x.getProperty("regs", List.class); }
    @SuppressWarnings("unchecked") static Map<String, com.fasterxml.jackson.databind.JsonNode> ultimos(Exchange x) { return x.getProperty("ultimos", Map.class); }
    /** Estrategia do pollEnrich de "ler-canal": junta a mensagem lida a lista; sem mensagem conta uma leitura vazia (3 seguidas = acabou). */
    @SuppressWarnings("unchecked")
    /** Le uma mensagem do canal (header "fonte"); a 1a leitura espera mais (inclui ligar ao Kafka). Sem nada dentro do tempo conta como espera vazia. */
    static void lerUm(Exchange x) {
        List<Canal.Msg> l = x.getProperty("msgs", List.class);
        boolean primeira = x.getProperty("primeira") == null; x.setProperty("primeira", false);
        Exchange e = Canal.cons.receive(x.getIn().getHeader("fonte", String.class), primeira ? 8000 : 3000);
        if (e == null || e.getIn().getBody() == null) { x.setProperty("vazios", (Integer) x.getProperty("vazios") + 1); return; }
        Canal.Msg m = new Canal.Msg();
        m.chave = e.getIn().getHeader("kafka.KEY", String.class); m.valor = e.getIn().getBody(String.class);
        Integer p = e.getIn().getHeader("kafka.PARTITION", Integer.class); Long o = e.getIn().getHeader("kafka.OFFSET", Long.class);
        m.particao = p == null ? 0 : p; m.offset = o == null ? -1 : o;
        l.add(m); x.setProperty("vazios", 0);
    }
    static GravarTempoReal.Plano plano(Exchange x) { return x.getProperty("plano", GravarTempoReal.Plano.class); }

    // ---------------------------------------------------------------- uma rota por feed (DC3) e supervisao (DC5)
    static final Map<String, MapTempoReal.Feed> feedsAtivos = new ConcurrentHashMap<>();    // idDaRota -> feed
    static final Map<String, Long> reiniciadaEm = new ConcurrentHashMap<>();
    static String idRota(MapTempoReal.Feed f) { return "feed-" + f.aut + "-" + f.tipo; }

    static synchronized void sincronizarFeeds(CamelContext ctx) throws Exception {
        Map<String, MapTempoReal.Feed> querem = new LinkedHashMap<>();
        for (MapTempoReal.Feed f : MapTempoReal.feedsAgora()) querem.put(idRota(f), f);
        for (String id : new ArrayList<>(feedsAtivos.keySet())) {
            MapTempoReal.Feed q = querem.get(id);
            if (q == null || !q.url.equals(feedsAtivos.get(id).url)) {            // feed que desapareceu ou mudou de endereco
                ctx.getRouteController().stopRoute(id); ctx.removeRoute(id); feedsAtivos.remove(id);
                System.out.println("[Camel] feed " + id + ": rota retirada");
            }
        }
        for (var e : querem.entrySet()) if (!feedsAtivos.containsKey(e.getKey())) {
            ctx.addRoutes(rotaDoFeed(e.getKey(), e.getValue()));
            feedsAtivos.put(e.getKey(), e.getValue());
            System.out.println("[Camel] feed " + e.getKey() + ": rota criada (" + e.getValue().url + ")");
        }
    }

    /** A rota de um feed: timer -> http -> kafka. A MobiBus limita os pedidos (HTTP 429): veiculos de 15 em 15 s, atrasos de 30 em 30 s. */
    static RouteBuilder rotaDoFeed(String id, MapTempoReal.Feed f) {
        return new RouteBuilder() {
            @Override public void configure() {
                from("timer:" + id + "?period=" + (f.tipo.equals("atrasos") ? 30000 : 15000) + "&delay=0").routeId(id)
                    .doTry()
                        .process(x -> {
                            MapTempoReal.sincronizar(f);
                            x.getIn().setHeader(Exchange.HTTP_URI, f.url); x.getIn().setHeader(Exchange.HTTP_METHOD, "GET");
                            x.getIn().setHeader("User-Agent", "GeoTransit"); x.getIn().setHeader("esquema", f.url.startsWith("https") ? "https" : "http");
                            x.getIn().setBody(null);
                        })
                        .toD("${header.esquema}://geotransit" + HTTP)
                        .process(x -> {
                            x.getIn().setBody(MapTempoReal.mensagem(f, x.getIn().getHeader(Exchange.HTTP_RESPONSE_CODE, Integer.class), x.getIn().getBody(byte[].class)));
                            x.getIn().setHeader("kafka.KEY", f.aut + "|" + f.tipo);
                        })
                        .to("direct:canal-map.tempo-real")
                    .doCatch(Exception.class)
                        .process(x -> MapTempoReal.falhou(f, x.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class)))
                    .end();
            }
        };
    }

    /** Supervisao dos feeds: um feed "desatualizado" ou "sem_ligacao" tem a sua rota parada e iniciada outra vez (no maximo de 5 em 5 min). */
    static void supervisarFeeds(CamelContext ctx) throws Exception {
        long agora = System.currentTimeMillis();
        for (var e : feedsAtivos.entrySet()) {
            MapTempoReal.Feed f = e.getValue();
            String chave = f.aut + "|" + f.tipo;
            boolean mau = "desatualizado".equals(ValidarTempoReal.estadoRT.get(chave)) || "sem_ligacao".equals(MapTempoReal.estadoAnterior.get(chave));
            if (!mau || agora - reiniciadaEm.getOrDefault(e.getKey(), 0L) < 300_000) continue;
            reiniciadaEm.put(e.getKey(), agora);
            ctx.getRouteController().stopRoute(e.getKey()); ctx.getRouteController().startRoute(e.getKey());
            System.out.println("[Camel] supervisao: feed " + e.getKey() + " em mau estado -> rota reiniciada");
        }
    }

    static void passo(String nome, int codigo) {
        if (codigo != 0) throw new IllegalStateException(nome + " terminou com erros (codigo " + codigo + ")");
    }

    public static void main(String[] a) throws Exception {
        args = a;
        System.out.println("[Camel] Apache Camel a iniciar (rota ingestao: importar -> validar -> gravar)...");
        Main m = new Main();
        m.configure().addRoutesBuilder(new Ingestao());
        principal = m;
        m.run();
        if (falhou && Arrays.asList(a).contains("uma-vez")) System.exit(1);
    }
}
