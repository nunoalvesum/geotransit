# Revisão dos critérios de verificação (estado do protótipo)

Fonte: tabelas de requisitos do Relatório M1 e do documento *System-Wide Requirements* (secções 4, 6, 7 e 8), com as métricas revistas no M2. Estado do código: `main` em 11-12-2026; linhas marcadas com 12-12-2026 atualizadas com o trabalho do branch Manel (ainda por commit).

Legenda: ✅ cumprido · 🟡 parcial · ❌ não cumprido · 🧪 falta correr o teste descrito no critério · ➖ não se aplica (decisão do M2)

## Funcionais

| ID | Critério de verificação (resumo) | Estado | Evidência / o que falta |
|---|---|---|---|
| FUN-01 | Importar conjuntos de 2 autoridades do MAP, com origem, formato e licença | ✅ | A ingestão traz conjuntos de 6 autoridades. `conjunto_versao` guarda autoridade, tipo e licença (a do MAP, gravada na passagem de 12-12). |
| FUN-02 | Ficheiros inválidos recusados com mensagem; após falha a versão anterior continua ativa | 🟡 | ✅ 5 ficheiros inválidos recusados com ficheiro, linha e motivo (`docs/validacao-uc05.md`). 🧪 Falta demonstrar que a versão anterior continua ativa depois de uma importação falhada. |
| FUN-03 | Amostra de rotas associada às regiões certas; «Guimarães» mostra só as rotas que o servem | ✅ | `rota_regiao`/`paragem_regiao`; a região mostra rotas de todas as autoridades com a origem e a próxima partida. 🧪 A verificação à mão da amostra fica por registar. |
| FUN-04 | «Hospital de Braga» devolve só rotas com paragem a ≤ 400 m, por próxima partida | ✅ | Decisão de 12-12-2026: o código mantém o raio que alarga (`r0`, depois 1000 m, 1600 m…) quando não encontra nada. O critério muda no relatório: 400 m, com alargamento quando não há rotas. |
| FUN-05 | Tema «carregadores» mostra só os da região | ✅ | Temas filtrados pela região/destino (`ponto_tema`). |
| FUN-06 | Gateway simulado envia posições e ficam disponíveis | ✅ | Gateway simulado a partir do GTFS; teste da vigilância no painel do UC05. |
| FUN-07 | Técnico altera o estado da ligação e vê os dados de teste | ✅ | «Fontes de dados» (UC04): ligar, desligar e testar com amostra. |
| FUN-08 | Veículos movem-se sem recarregar; sem gateway, pela posição planeada | ✅ | Mapa atualiza sozinho; posição planeada calculada pelo horário. |
| FUN-09 | Todos os registos têm tipo; nenhum simulado guardado como observado | 🧪 | Falta a inspeção da base de dados (consulta por tipo em `veiculo_posicao`). |
| FUN-10 | Veículos simulados com a marca «simulado» | ✅ | Marca visível no mapa e no detalhe do veículo. |
| FUN-11 | Ao parar o gateway simulado, o estado passa a «desatualizado» após o limite | ✅ | 12-12-2026: com `GATEWAY_SIMULADO_PARAR` o gateway de Famalicão passou a «desatualizado» ao fim de ~60–75 s (`ValidarTempoReal.supervisionar`) e voltou a «a atualizar» ao reiniciar sem a variável. Painel validado em produção (`docs/validacao-uc05.md`). |
| FUN-12 | Partida por GPS/texto/mapa devolve a paragem certa e a próxima hora; localização não guardada | ✅ | Separador «Como chegar»: começa pelo cartão «Perto de mim» (pede a localização, só em memória, nada vai para a BD); com autorização a origem vem preenchida, sem autorização escolhe-se no mapa ou por texto. Devolve a paragem de entrada, a distância e a próxima partida. |
| FUN-13 | Técnico da autoridade A recusado no gateway de B; passageiro consulta sem conta | ➖ | Não se aplica: o M2 (UC04 e UC05) diz «não é preciso conta nem sessão» e o relatório já o regista. A gestão só aceita alterações a partir da própria máquina do servidor (`daMaquina`), o que não é autenticação. A consulta sem conta cumpre. |
| FUN-14 | Pedido com o modelo «Reportar um problema» devolve número | ✅ | Ajuda (UC06) grava em `pedido_suporte` e devolve o número. 12-12-2026: o pedido exige descrição e um email válido (UC06 A2), compilado; 🧪 a mensagem de erro por testar no ecrã. Prioridade baixa. |

## Qualidade

| ID | Critério de verificação | Estado | Evidência / o que falta |
|---|---|---|---|
| USA-01 | 4 em 5 utilizadores encontram as rotas de uma região em < 2 min | 🧪 | Guia pronto em `docs/teste-de-usabilidade.md` (tarefa 1). Falta fazer o teste. |
| USA-02 | Todas as vistas identificam o tipo de dado e a hora da última atualização | ✅ | Planeado/observado/simulado com cor, ícone e texto; hora junto dos dados dinâmicos. |
| USA-03 | Técnico não informático liga o gateway só com o guia | 🧪 | Assistente por passos em «Fontes de dados». Falta o teste com uma pessoa. |
| USA-04 | Mensagens de 5 tipos de erro indicam ficheiro, linha/campo e motivo | ✅ | 5 tipos testados (`docs/testes/TesteValidacao.java`); o painel separa ficheiro, linha, valor e motivo. |
| USA-05 | Todos os textos em PT e EN | ✅ | `comum/traducao/ingles.js`; botão PT/EN. Os textos novos do UC05 já estão traduzidos. Inspeção completa das outras páginas fica por registar. |
| USA-06 | WCAG 2.1 AA: ferramenta automática + revisão manual | 🧪 | Contrastes do tema foram escolhidos para AA. Falta correr uma ferramenta (Lighthouse/axe) e registar. |
| FIA-01 | Amostra importada igual ao original; nenhuma escrita na API do MAP | ✅ | A ingestão só faz pedidos de leitura ao CKAN. 🧪 A comparação de amostra fica por registar. |
| FIA-02 | Dados inválidos não aparecem no mapa nem nas listas | 🟡 | Só se usa a versão ativa válida. 🧪 Liga-se ao teste do FUN-02. |
| FIA-03 | Gateway parado → «desatualizado» em cerca de 60 s | ✅ | Gateways: 60 s, testado por mim com Famalicão em 12-12-2026. Feed do MAP: 60 s (`MAX_IDADE_FEED_S` em `MapTempoReal`), testado pelo utilizador em 12-12-2026 (resultado medido por ele, não por mim). |
| FIA-04 | Parar um gateway e os outros continuam | ✅ | 12-12-2026: com Famalicão parado, Braga, Ave, Cávado, Guimarães e Barcelos continuaram «a atualizar». |
| FIA-05 | Reiniciar o gateway e a receção retoma sozinha | ✅ | Testado pelo utilizador em 12-12-2026 (resultado medido por ele, não por mim). Antes, Famalicão tinha voltado a «a atualizar» depois de reiniciar a ingestão. |
| FIA-06 | Falha total do MAP: continua com os dados em cache e a data da importação | 🟡 | Usa a última versão importada e mostra a data no UC05. 🧪 Falta simular a API em baixo. |
| DES-01 | Gateway → mapa em ≤ 30 s | 🧪 | Falta medir. |
| DES-02 | Envio a cada 15 s por veículo, sem perdas | 🟡 | 12-12-2026: a gravação das posições avança de 15 em 15 s (gateways simulados e Braga), medido na BD. 🧪 Falta medir perdas. |
| DES-03 | Filtros mostram o resultado em < 2 s | ✅ | 12-12-2026, no localhost: região 120–190 ms; pesquisa por destino 785 ms; «perto» 264 ms. 🧪 Não medido no Render (a primeira chamada demora ~1 min a acordar). |
| SUP-01 | Integrar um fornecedor de teste sem alterar código | ✅ | Autoridades e fontes acrescentam-se em «Fontes de dados» (configuração). |
| SUP-02 | Importar os conjuntos GTFS atuais do MAP | ✅ | Importação real a funcionar. |
| SUP-03 | Separação real/simulado; teste de não mistura | 🟡 | Dados simulados marcados e separados por tipo. 🧪 Falta o teste de não mistura. |
| SUP-04 | Teste de carga com recursos diferentes | ❌ | Não feito. Prioridade média. |

## Restrições, interfaces e conformidade

| ID | Requisito | Estado | Nota |
|---|---|---|---|
| INT-02 | Funciona em computador e telemóvel | ✅ | Testado a 375, 768, 1024 e 1440 px; instalável como PWA. |
| INT-03 | Contraste suficiente | ✅ | Ver USA-06 para a medição formal. |
| INT-05 | Área reservada só para autenticados | ➖ | Não se aplica (ver FUN-13). A área de gestão está separada do mapa na navegação. |
| INT-07 | Mesma cor, ícone e texto por tipo/estado; cor nunca sozinha | ✅ | Estados do UC05 com ícone + texto + cor. |
| INT-09 | O mapa abre na vista de toda a região | ✅ | Desde o PR #5 também no telemóvel. |
| INT-14 | HTTPS com TLS ≥ 1.2; credenciais cifradas | 🟡 | Render serve HTTPS; o código só aceita endereços `https://` para os gateways. As credenciais **não** são guardadas: o assistente avisa que falta a chave de cifra no servidor. |
| RES-04 | Java, Apache Camel e Kafka | ✅ | `backend/ingestao`. |
| RES-07 | Só ferramentas gratuitas | ✅ | Render gratuito + cron-job.org + push sem Firebase. |
| RES-08 | Arranca com um comando (Docker Compose) | ✅ | `docker compose up`. |
| CON-01 | Licença e autoridade de cada conjunto visíveis | 🟡 | Licença do MAP (`license_id`) guardada em `conjunto_versao.licenca` e mostrada junto de cada tema («Licença CC BY», «Licença CC NC» ou «Sem licença»); a fonte direta dos TUB não indica licença. Passagem de 12-12 sem erros. 🧪 Falta confirmar por SELECT o valor gravado e registar as restantes vistas. |
| CON-02 | Atribuição do mapa de fundo | ✅ | «© contribuidores do OpenStreetMap». |
| CON-03 | Ficheiro de licença no repositório | ➖ | Critério retirado da verificação por decisão do grupo. |
| CON-04 | «Simulado» sempre visível | ✅ | Ver FUN-10. |
| CON-06 | Não guarda dados pessoais além dos previstos | ✅ | Localização não guardada. Os avisos push guardam o endereço do aparelho e o `user_agent`, dados técnicos sem identificação pessoal. Decisão de 12-12-2026: o código fica como está e o `user_agent` acrescenta-se ao requisito no relatório. |
| DOC-02/03 | Ajuda no ecrã / guia do gestor | 🟡 | Ajuda existe; o UC05 tem agora o glossário. O guia do gestor como documento não existe. |
| DOC-04 | Manual de instalação e operação | ✅ | README e `LEIA-ME.md`. |

## Ingestão: revisão face ao 4SRS (4.4, 4.5, 4.6) e ao UC04 (12-12-2026)

Âmbito: só a ingestão (`backend/ingestao`), comparada com o texto do 4SRS do M2 e com os passos 6 a 8 e a variante A4 do UC04. Os UC01 a UC03, UC05 e UC06 e a interface não foram revistos aqui; para esses vale a tabela acima. Estado do código: branch Manel, ainda por commit. Testado ao vivo no PC (Kafka e MySQL reais) em 12-12-2026 às 19:19: passagem completa sem `ERRO`, termina em `BD CERTA`. O que só foi provado na cloud (H2 e `seda` no lugar do MySQL e do Kafka, ou um Kafka local) está dito em cada linha.

| Origem | O que o M2 pede | Estado | Evidência / diferença |
|---|---|---|---|
| 4.4 | Importa do MAP, periodicamente, só a ler (FIA-01) | ✅ | Rota `importar`, de 6 em 6 h; só GET e HEAD. Corrida real: 23 ficheiros vistos. |
| 4.4 | Entrega à validação por mensagens assíncronas (DC1, DC2) | ✅ | Canais Kafka `map.gtfs`, `map.temas`, `map.regioes`. |
| 4.4 | API do MAP em baixo: continua com a última versão válida, «sem ligação» e data da importação (FIA-06, DC6) | 🟡 | Cloud: um recurso com HTTP 500 falha sozinho, o estado passa a «sem ligação» e as outras fontes seguem. 🧪 Falta simular o MAP todo em baixo no PC. |
| 4.4 | Fonte por configuração, sem alterar código (DC3, SUP-01) | 🟡 | O endereço do MAP é configurável (`-Dmap.api`) e as fontes diretas também: a da TUB está sempre ligada, outras entram ao arrancar a ingestão (`-Dmap.diretas`, em `MapImportar`) ou pelo assistente, na opção «GTFS direto» (a autoridade e o endereço `https` do ficheiro ficam em `fornecimento`, `tipo_fonte='gtfs'`, e a rota `importar-diretas` lê-os da BD por `to sql:` em cada ciclo; a validação é a mesma do MAP). A TUB foi testada ao vivo a 14-12-2026 e uma fonte `gtfs` criada pelo assistente (Metropolitano de Lisboa) foi ligada e importada nessa data, confirmado pelo utilizador (resultado medido por ele, não por mim); o teste do assistente aceita servidores que recusam `HEAD`, com um `GET` só para os cabeçalhos. 🧪 O caminho com `-Dmap.diretas` só foi testado isolado. Continua a faltar a escolha de conjuntos e da periodicidade: o importador traz todos os conjuntos de todas as autoridades do catálogo, de 6 em 6 h, e o assistente já o diz. |
| 4.4 | A importação calcula a validade dos horários | ✅ | Diferença de sítio: calcula-a o `ValidarGtfs` e guarda-a o passo de gravar (`validade_horarios_ate`). O efeito é o mesmo (FUN-11). |
| 4.4 | HTTPS com TLS ≥ 1.2 (INT-14, DC8) | ✅ | Todos os endereços são `https`; o Java 17 negoceia TLS 1.2 ou 1.3. |
| 4.5 | Uma falha de um gateway não afeta os outros (FIA-04) | ✅ | Uma rota Camel por feed; testado com Famalicão parado em 12-12-2026. |
| 4.5 | 60 s sem dados válidos → «desatualizado» (FIA-03, DC5) | ✅ | Rota `tempo-real-supervisao`; ver FIA-03. |
| 4.5 | Retoma sozinho depois de uma falha (FIA-05, DC5) | 🟡 | A retoma depois de reiniciar o gateway foi vista pelo utilizador. O reinício automático da rota de um feed em mau estado só foi provado na cloud. |
| 4.5 | Sem perdas, com buffer (DES-02); aguenta 3 vezes o volume (DES-04) | 🟡 | O Kafka faz de buffer. 🧪 Falta medir perdas e o teste de volume. |
| 4.5 | Credenciais cifradas (INT-14) | ❌ | Não são guardadas (ver INT-14). |
| 4.5 | Um adaptador por formato (DC3) | 🟡 | Só GTFS-Realtime. |
| 4.5 | Gateways simulados separados do real (DC7, FUN-10) | ✅ | Tipo «simulado» e fornecimento próprio. |
| 4.6 | Verifica formato e campos; o inválido segue para os rejeitados, com o motivo no fornecimento (FIA-02, DC4, FUN-02, USA-04) | ✅ | Corrida real: 290 linhas de `fare_rules`, 11 traçados e 2 estacionamentos sem geometria rejeitados com motivo, a seguir para `map.rejeitados`; o motivo fica no estado do fornecimento. |
| 4.6 | Converte para um formato comum e marca planeado, observado ou simulado (FUN-09, CON-04) | ✅ | 🧪 A inspeção da BD fica por fazer (FUN-09). |
| 4.6 | Regista a data da última atualização válida, a validade dos horários e «a atualizar» (FIA-03, FUN-11) | ✅ | Escrito pelo passo de gravar, a partir do estado que a validação emite. |
| 4.6 | Sem estado próprio, pode ter réplicas (DC2, DES-04) | 🟡 | A validação de 6 h não tem estado. A do tempo real (`ValidarTempoReal`) guarda mapas em memória (`estadoRT`, `chegouRT`, `fidRT`, `feedRT`, `tsAnteriorRT`): duas réplicas não os partilhariam. |
| 4.6 | A posição chega ao mapa em ≤ 30 s (DES-01) | 🧪 | Falta medir. |
| 4.6 | Publica nos objetos de dados que o mapa lê (DC2, DC10) | 🟡 | Passa pelos canais `*.validado` e pelo passo de gravar (ver `docs/rastreabilidade-codigo.md`, secção 4). |
| UC04 passos 6 a 8 | Importa e recebe, valida, marca o tipo e vigia os 60 s | ✅ | Ver as linhas acima. |
| UC04 A4 | Falha depois de ativada: «sem ligação» e volta a tentar sozinho; a API do MAP em baixo mantém a última versão e a data | 🟡 | «Sem ligação» e a nova tentativa: ✅. A data da importação no painel: ver FIA-06. |

Camel (DC9, DC13), na ingestão: todo o caminho passa por rotas em `Ingestao.java`; ficam em Java, chamados pelas rotas, a lógica dos filters e a sequência de SQL de `GravarGtfs`, `GravarTemas` e `GravarRegioes`. O que só se prova no PC já foi provado em 12-12-2026: a leitura de canais do Kafka (corrigida nesse dia: lia só 1 mensagem por canal) e o gravar sem bloqueios.

## Resumo

- **Não cumprido:** SUP-04 (teste de carga). **Não se aplicam (M2):** FUN-13 e INT-05 (autenticação). **Parcial:** INT-14 (credenciais não são guardadas).
- **Decididos em 12-12-2026 (muda o critério no relatório, o código fica):** FUN-04 (raio que alarga) e CON-06 (`user_agent` dos avisos push).
- **Ingestão (4SRS 4.4 a 4.6):** cumpre o essencial; ficam em parte a fonte «por configuração» (as fontes GTFS diretas já se ligam pelo assistente e pela configuração, mas continua sem escolha de conjuntos nem de periodicidade), a validação do tempo real com estado em memória (réplicas) e as credenciais (ver a secção acima).
- **Falta só correr o teste:** USA-01, USA-03, USA-06, FUN-09, FIA-06, DES-01, SUP-03 (FIA-04, FIA-05, DES-02 e DES-03 já têm medição de 12-12-2026). Quase todos se fazem numa sessão com o gateway simulado.
