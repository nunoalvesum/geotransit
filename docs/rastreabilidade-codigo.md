# Rastreabilidade do código (M2 -> M3)

Liga cada parte do código ao objeto do 4SRS, ao caso de uso, aos requisitos e às decisões de conceção do relatório M2.
Os identificadores `{0a.x.y.i/c/d}`, `UC0x`, `FUN/FIA/DES...` e `DCx` são os do M2. Cada classe de ingestão, cada secção do servidor e cada ficheiro principal do frontend têm o mesmo quadro
"RASTREABILIDADE (M2)" (no topo do ficheiro, ou no início da secção). Estado: só leitura do código, nada foi corrido para escrever esta tabela.

## 1. Ingestão (`backend/ingestao/`) - pacote "Ingestão de dados"

| Classe | Papel (Pipes and Filters) | Objeto(s) 4SRS | UC folha (M2 s.10) | Requisitos | Decisões | Entrada | Saída |
|---|---|---|---|---|---|---|---|
| `MapImportar` | Data source + filter (importação, de 6 em 6 h) | `{0a.4.4.i}`, `{0a.4.4.c}` | 4.4 | FUN-01, FUN-02, SUP-02, FIA-01, FIA-06, FUN-11, INT-14 | DC1, DC2, DC6, DC8, DC9 | API do MAP (externa) | `map.gtfs`, `map.temas`, `map.regioes`, `map.estado` |
| `MapTempoReal` | Data source + filter (tempo real do MAP, de 15 em 15 s) | `{0a.4.4.i}`, `{0a.4.4.c}`; supervisão segue o `{0a.4.5.c}` | 4.4, 4.5 | FIA-03, DES-01, DES-02 | DC1, DC5, DC9 | feeds GTFS-Realtime: o do MAP e os gateways configurados na tabela `fornecimento` (`tipo_fonte = gateway`) | `map.tempo-real`, `map.estado` |
| `GatewaySimulado` | Data source simulada (ambiente de teste) | simula o gateway que a `{0a.4.5.i}` receberia | 4.5 (ambiente de teste); 2.1 (A1) | FUN-06, FUN-09, FUN-10, SUP-03, CON-04 | DC7 | horário na BD (SELECT) | `map.tempo-real` |
| `ServidorTempoReal` (servidor online) | Data source + Filter (tempo real da TUB, pull de 15 s) | o mesmo caminho de `MapTempoReal` + `ValidarTempoReal` + `GravarTempoReal`, dentro do servidor quando a ingestão não corre | 4.4, 4.5, 4.6; 2.1 | FUN-09, FIA-02, FIA-03, INT-06, DES-01, DES-02 | DC2, DC5 | feeds GTFS-Realtime da MobiBus (posições e atrasos) | `veiculo_posicao` (tipo `observado`) |
| `ServidorSimulador` (servidor online) | Data source simulada (ambiente de teste) | o mesmo papel do `GatewaySimulado`, dentro do servidor quando a ingestão não corre (`SIMULADOR=sim`, só no Render) | 4.5 (ambiente de teste); 2.1 (A1) | FUN-06, FUN-09, FUN-10, SUP-03, CON-04 | DC7 | catálogo em memória (viagens ativas) | `veiculo_posicao` (tipo `simulado`) |
| `MapValidar` | Orquestrador do passo de validação (chama os 3 filters abaixo) + funções comuns (`emPortugal`, `estadoFornecimento`, conversão de coordenadas) | `{0a.4.6.c}` (coordenação) | 4.6 | FIA-02, FUN-02 | DC1, DC2, DC9 | - | - |
| `ValidarRegioes` | Filter: limites das regiões (regra 5.4) | `{0a.4.6.c}`; destino `{0a.1.1.d}` | 4.6 (alimenta o 1.1) | FIA-02, FUN-02, FUN-03 | DC1, DC2, DC4, DC9 | `map.regioes` | `map.regioes.validado`, `map.rejeitados` |
| `ValidarGtfs` | Filter: horários GTFS (inclui dar região a paragens e rotas) | `{0a.4.6.c}`; destino `{0a.1.1.d}` | 4.6 (alimenta o 1.1) | FIA-02, FUN-02, FUN-03, FUN-09, FUN-11, DES-04 | DC1, DC2, DC4, DC6, DC9 | `map.gtfs` | `map.gtfs.validado`, `map.rejeitados`, `map.estado` |
| `ValidarTemas` | Filter: temas do MAP (carregadores, estacionamento) | `{0a.4.6.c}`; destino `{0a.1.4.d}` | 4.6 (alimenta o 1.4) | FIA-02, FUN-02, FUN-05, FUN-09 | DC1, DC2, DC4, DC9 | `map.temas` | `map.temas.validado`, `map.rejeitados`, `map.estado` |
| `ValidarTempoReal` | Filter: tempo real (separado do `MapValidar`). Corre como rota Camel `tempo-real-validar`, que consome `map.tempo-real` à chegada (`validar`); a rota `tempo-real-supervisao`, de 15 em 15 s, marca "desatualizado" o gateway calado há mais de 60 s (`supervisionar`) | `{0a.4.6.c}` | 4.6 (recebe do 4.5; alimenta o 2.1 e o 5.1) | FIA-02, FIA-03, FUN-09, FUN-11, DES-01 | DC2, DC4, DC5 | `map.tempo-real` | `map.tempo-real.validado`, `map.rejeitados`, `map.estado` |
| `MapGravar` | Orquestrador do destino (Kafka -> classes Gravar*, verificação final da BD). No tempo real, cada mensagem é gravada por rotas Camel (`tempo-real-gravar`, `estado-gravar`, `gravar-bd`, `gravar-estado`, `gravar-posicoes`); o pipeline de 6 h é a rota `gravar` (`iniciarLote`, `distintas`, `aplicarUm`, `terminarLote`) | escreve `{0a.1.1.d}`, `{0a.1.4.d}`, `{0a.2.1.d}`, `{0a.4.1.d}` | 4.6 (passo F4, pipe P6a) | FUN-03, FUN-05, FUN-09, FIA-06, INT-06 | DC1, DC6, DC7, DC13 | `*.validado`, `map.estado` -> MySQL |
| `GravarSql` | Utilitários de SQL partilhados (herdados) | - | 4.6 (passo F4) | FUN-11 | DC6 | - |
| `GravarRegioes` | Destino: regiões | `{0a.1.1.d}` | 4.6 (dados do 1.1) | FUN-03 | DC6 | `map.regioes.validado` -> `regiao` |
| `GravarGtfs` | Destino: horários (versão ativa só no fim) | `{0a.1.1.d}` | 4.6 (dados do 1.1) | FUN-03, FUN-11, FIA-06 | DC6, DC13 | `map.gtfs.validado` -> BD |
| `GravarTemas` | Destino: temas do MAP (grava também a licença `license_id` em `conjunto_versao.licenca`; mostrada junto de cada tema no painel da região; a fonte direta dos TUB não tem licença) | `{0a.1.4.d}` | 4.6 (dados do 1.4) | FUN-05, CON-01 | DC6 | `map.temas.validado` -> BD |
| `GravarEstado` | Destino: estado dos fornecimentos (+ push) | `{0a.4.1.d}` | 4.6 (dados do 5.1) | FUN-11 | DC5, DC6 | `map.estado` -> `fornecimento` |
| `GravarTempoReal` | Destino: posições dos veículos | `{0a.2.1.d}` | 4.6 (dados do 2.1) | FUN-09, INT-06 | DC1, DC7 | `map.tempo-real.validado` -> `veiculo_posicao` |
| `Canal` | Pipe: adaptador Camel (canais Kafka como rotas `canal-*`, HTTP e SQL; um só contexto Camel) | realiza `{0a.4.4.c}`->`{0a.4.6.c}` e `{0a.4.5.c}`->`{0a.4.6.c}` | 4.4, 4.5, 4.6 | FIA-04, DES-02, DES-04 | DC1, DC9 | - | - |
| `Ingestao` | Rotas Camel: pipeline de 6 h (`importar`, `validar`, `gravar`, com `ler-canal` e `encaminhar`); timer de 15 s (gateway simulado e feeds); `tempo-real-validar`, `tempo-real-gravar` e `estado-gravar` (consomem o Kafka, com Dead Letter Channel para `map.rejeitados`); `tempo-real-supervisao` | liga os filters | 4.4, 4.5, 4.6 | DES-02, FIA-03, FIA-04 | DC1, DC2, DC9 | timers; `map.tempo-real`, `map.tempo-real.validado` e `map.estado` (rotas que consomem o Kafka) | chama os filters; `map.rejeitados` (Dead Letter Channel) |

## 2. Servidor (`backend/servidor/`)

Um só processo, que no M2 são dois nós (servidor de consulta e servidor de gestão), dividido em ficheiros por pacote do M2
(`ServidorBase` é a base comum e `ServidorGeoTransit` tem o HTTP e o arranque). Cada ficheiro tem o quadro "RASTREABILIDADE (M2)".

| API | Ficheiro | UC folha | Objeto(s) 4SRS |
|---|---|---|---|
| `/api/consulta/regiao`, `/api/consulta/paragem` | `ServidorConsulta` | 1.1, 1.3 | `{0a.1.1.c}` |
| `/api/consulta/inicio`, `/api/consulta/lugares` | `ServidorConsulta` | 1.1 | `{0a.1.1.c}` |
| `/api/consulta/destino` | `ServidorConsulta` | 1.2 | `{0a.1.2.c}` |
| temas do MAP (dentro da região) | `ServidorConsulta` | 1.4 | `{0a.1.4.c}` |
| `/api/consulta/veiculos` e `proximosVeiculos` | `ServidorVeiculos` | 2.1 (2.2 fundido) | `{0a.2.1.c}` |
| `/api/consulta/perto`, `/api/consulta/lugar`, `/api/consulta/morada`, `/api/consulta/caminho` | `ServidorParagem` | 3.1, 3.2 | `{0a.3.1.c}`, `{0a.3.2.c}` (usa `{0a.2.1.c}`: posição e atraso dos veículos, por `ServidorVeiculos.jaPassou`) |
| `/api/gestao/*` (`ativar`, `ligar`, `desligar`, `novoTeste`) | `ServidorGestao` | 4.1 (4.3 fundido) | `{0a.4.1.c}` |
| `/api/gestao/testar` | `ServidorGestao` | 4.2 | `{0a.4.2.c}` |
| `/api/gestao/fornecimentos` | `ServidorGestao` | 5.1 (5.2 fundido) | `{0a.5.1.c}` |
| `/api/suporte/ajuda`, `/api/suporte/pedido` | `ServidorSuporte` | 6.1, 6.2 | `{0a.6.1.c}`, `{0a.6.2.c}` (dados `{0a.6.1.d}`, `{0a.6.2.d}`) |
| `/api/push/*` | `ServidorPush` | nenhum (extra) | nenhum |
| `/api/push/seguir`, `/api/push/seguindo` | `ServidorAvisoAutocarro` | nenhum (extra; lê `{0a.2.1.c}`) | liga-se ao UC02 (2.1) |

## 3. Frontend (`frontend/`)

Cada ficheiro tem no topo o quadro "RASTREABILIDADE (M2)", com o UC folha da tabela da secção 10 do M2, os objetos próprios, os de outros UC (objetos fundidos) e os requisitos do M1.

| Ficheiro | UC folha | Objetos próprios | Requisitos |
|---|---|---|---|
| `separadores/mapa/mapa.js` | 1.1, 1.4, 2.1, 3.1 | `{0a.1.1.i}`, `{0a.1.4.i}`, `{0a.2.1.i}`, `{0a.3.1.i}` | FUN-03, FUN-04, FUN-05, FUN-08, FUN-12, INT-12, DES-03, USA-05 |
| `separadores/mapa/desenho-do-mapa.js` | 1.1, 1.4, 2.1, 3.1 | as mesmas interfaces (desenho) | FUN-03, FUN-05, FUN-08, FUN-09, INT-06, INT-12 |
| `.../painel-lateral/rotas/rotas.js` | 1.1, 1.2, 1.3, 1.4, 3.1, 3.2 | `{0a.1.1.i}`, `{0a.1.3.i}`, `{0a.1.4.i}`, `{0a.3.1.i}` | FUN-03, FUN-04, FUN-05, FUN-12, INT-12, DES-03, CON-06 |
| `.../painel-lateral/veiculos/veiculos.js` | 2.1 (2.2 fundido) | `{0a.2.1.i}` | FUN-08, FUN-09, INT-06, DES-01, FIA-03 |
| `separadores/fontes-de-dados/fontes-de-dados.js` | 4.1, 4.2 (4.3 fundido) | `{0a.4.1.i}`, `{0a.4.2.i}` | FUN-07, USA-03 |
| `separadores/fornecimentos/fornecimentos.js` | 5.1 (5.2 fundido) | `{0a.5.1.i}` | FUN-11, USA-04 |
| `separadores/ajuda/ajuda.js` | 6.1, 6.2 | `{0a.6.1.i}`, `{0a.6.2.i}` | FUN-14, USA-05, CON-06 |
| `ligacao-ao-servidor/servidores-reais.js` | todos | chama os controlos `{0a.1.1.c}` a `{0a.6.2.c}` | DES-03, DES-01, INT-12 |

## 4. Lacunas de rastreabilidade (a decidir: acrescentar ao M2 ou assumir como acrescento do protótipo)

- **`{0a.4.5.i}` (interface com os gateways):** é o único dos 32 objetos vivos sem implementação (os outros 31 têm código e comentário). A receção de gateways é feita pelo `MapTempoReal`, que lê da tabela `fornecimento` os gateways configurados (só formato GTFS-Realtime, URL `https`); a supervisão ({0a.4.5.c}) está em `MapTempoReal` (feed do MAP) e em `ValidarTempoReal.supervisionar` (gateways: 60 s sem dados = "desatualizado", testado com o gateway simulado de Famalicão).
- **`MapGravar` e os canais `*.validado`:** não constam da tabela 9.3 do M2 (só há o canal de recebidos e o de rejeitados).
- **Tarifas** (`06_tarifas.sql`, `bilhete()`): o M2 deixa o tarifário integrado fora do âmbito.
- **Notificações push** (`05_notificacoes.sql`, `/api/push/*`, `notificacoes.js`): sem caso de uso.
- **Cálculo a pé (OSRM) em `perto()`:** serve o UC03, mas o relatório M2 não o menciona.
- **Tempo real na melhor opção (UC03):** `perto()` usa o tempo real dos veículos (`ServidorVeiculos.jaPassou`): conta com o atraso (horário + atraso) e não conta com uma viagem cujo autocarro já passou pela paragem de entrada. Antes o UC03 só usava o horário; agora o `{0a.3.2.c}` também usa o serviço de veículos `{0a.2.1.c}`.
- **DC3:** os gateways já saem da configuração (`fornecimento`), mas só há um formato (GTFS-Realtime); o tipo do feed (posições ou atrasos) deduz-se do URL. O M2 prevê adaptadores por formato, que não existem.
- **Credenciais dos gateways (UC04):** o assistente não as guarda, porque falta a chave de cifra no servidor (o M2 pede que sejam guardadas cifradas).
- **Fonte do MAP «por configuração» (4SRS 4.4, DC3, SUP-01):** só o endereço do MAP é configurável (`-Dmap.api`). As fontes diretas (GTFS fora do MAP) vêm de três sítios: a TUB (sempre), `-Dmap.diretas` (`DIRETAS` em `MapImportar`) e o assistente, na opção «GTFS direto» (`ServidorGestao.testar`/`ativar` gravam um fornecimento `tipo_fonte='gtfs'`, valor novo do enum em `01_esquema.sql`; a rota `importar-diretas` de `Ingestao` lê-os da BD por `to sql:` e passa-os a `MapImportar.fontesDiretas`, com a mesma validação e gravação). O teste do assistente é um `HEAD`, ou um `GET` só de cabeçalhos se o servidor recusar `HEAD`. O importador continua a trazer todos os conjuntos de todas as autoridades do catálogo, com 6 h fixas: não lê os conjuntos nem a periodicidade escolhidos no assistente.
- **Validação sem estado (4SRS 4.6, DC2, DES-04):** a validação de 6 h não tem estado, mas `ValidarTempoReal` guarda em memória o estado e as horas dos feeds (`estadoRT`, `chegouRT`, `fidRT`, `feedRT`, `tsAnteriorRT`), por isso não aguenta réplicas.
- **Validade dos horários (4SRS 4.4):** o M2 diz que a importação a calcula; no código calcula-a o `ValidarGtfs` e guarda-a o passo de gravar. O efeito é o mesmo.
- **Camel (DC9, DC13):** há um só contexto Camel (o do `Main`; `Canal` usa-o). Todo o caminho da ingestão é feito por rotas em `Ingestao.java`: importar, validar e gravar (6 h), tempo real (uma rota por feed, supervisão com reinício), estado e push, e os canais Kafka (`canal-*`, com Dead Letter Channel para `map.rejeitados`). Os pedidos HTTP usam `camel-http`, o SQL das rotas de tempo real e de estado usa `to(sql)` sobre beans de ligação (`geotransitDS`, `geotransitLeitura`), e a leitura do horário do gateway e dos feeds usa o bean `geotransitLeitura`. Continuam em Java, chamados pelas rotas: a lógica dos filters (validar, converter, decidir) e a decisão do que gravar em `GravarGtfs`, `GravarTemas` e `GravarRegioes`. O SQL de todas estas classes é executado pelo componente `sql:` do Camel (`Canal.sqlConsultar`, `sqlAtualizar` e `sqlLote` enviam para `sql:geotransit?dataSource=#...` através do `ProducerTemplate`), sobre a ligação do lote de 6 h (`geotransitLote`), dentro de processors da rota `gravar`; não há JDBC direto no pipeline. As regiões vão mais longe: o Java só converte (`GravarRegioes.planear`) e o passo `sql:` em lote está declarado na própria rota (`gravar-regioes` e `gravar-regioes-sql`), com rollback e registo do erro no fornecimento se falhar. No modo `uma-vez`, o Camel pára quando a rota `ingestao` termina. **Fora do Camel, por serem servidores e não parte do pipeline:** o servidor de consulta (`backend/servidor/Servidor*`, JDBC direto, serve a API e o frontend) e, só para a versão online no Render, `ServidorTempoReal`, `ServidorSimulador` e `ServidorAvisoAutocarro` (no PC ficam desligados: o tempo real vem da ingestão em Camel). A deduplicação do pipeline de 6 h (`distintas`: conta a última mensagem de cada chave) é Java. Testado fora do MySQL e do Kafka (servidor HTTP local, H2 em modo MySQL, `seda` no lugar do Kafka): cadeia de tempo real completa, Dead Letter Channel, rollback, supervisão, estado e push, importar, validar e o mecanismo da rota `gravar`. Só se provam no PC: o Kafka real (`pollEnrich` em `ler-canal`), as funções espaciais do MySQL (`ST_GeomFromText`) e o SQL específico do MySQL.
- **UC01 A1 e UC03 (interface):** o destino pesquisa-se hoje no separador «Como chegar», que começa pelo cartão «Perto de mim» (pede a localização, UC03) e depois mostra a interface do Destino (com a origem preenchida se autorizou, ou escolhida pelo utilizador se recusou). O M2 põe a caixa de destino na interface do 1.1 e a pergunta da localização na `{0a.3.1.i}`.

**Extras do protótipo (fora do M2, decisão pendente):** atraso calculado a partir da hora prevista (o feed da MobiBus só dá a hora), pesquisa de linhas na lista da região, interruptor `GATEWAY_SIMULADO_PARAR` para testes, tarifas, notificações push, percurso a pé (OSRM/Valhalla) e os canais `*.validado` com o passo `MapGravar` (este último é o passo F4 do `{0a.4.6.c}` do M2, mas os canais não estão na tabela 9.3).

## 5. Divisão do código (feita, por testar ao vivo)

Feito (lógica igual; a ingestão foi testada ao vivo no PC em 12-12-2026; o servidor não foi revisto aqui): `ValidarTempoReal`, `ValidarRegioes`, `ValidarGtfs` e `ValidarTemas`
saíram do `MapValidar`, que ficou como orquestrador (regiões -> horários -> temas) e funções comuns. O `MapGravar` também foi dividido por tipo de dado (classes `Gravar*`, que herdam de `GravarSql`). O servidor também: `ServidorBase` (config, catálogo, SQL, JSON), `ServidorConsulta` (UC01), `ServidorVeiculos` (UC02), `ServidorParagem` (UC03), `ServidorGestao` (UC04–UC05), `ServidorSuporte` (UC06), `ServidorPush` (extra), `ServidorAvisoAutocarro` (extra: avisos de um autocarro), `ServidorSimulador` (gateway simulado online), `ServidorTempoReal` (autocarros reais online) e `ServidorGeoTransit` (HTTP e arranque). Arranque: `iniciar-servidor.bat` compila e corre (o Java 17 não corre vários ficheiros diretamente).
Cada nova classe leva o quadro "RASTREABILIDADE (M2)" e uma linha na tabela 1.
