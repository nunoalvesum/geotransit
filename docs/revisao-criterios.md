# Revisão dos critérios de verificação (estado do protótipo)

Fonte: tabelas de requisitos do Relatório M1 e do documento *System-Wide Requirements* (secções 4, 6, 7 e 8), com as métricas revistas no M2. Estado do código: `main` em 11-12-2026; linhas marcadas com 12-12-2026 atualizadas com o trabalho do branch Manel (ainda por commit).

Legenda: ✅ cumprido · 🟡 parcial · ❌ não cumprido · 🧪 falta correr o teste descrito no critério

## Funcionais

| ID | Critério de verificação (resumo) | Estado | Evidência / o que falta |
|---|---|---|---|
| FUN-01 | Importar conjuntos de 2 autoridades do MAP, com origem, formato e licença | ✅ | A ingestão traz conjuntos de 6 autoridades. `conjunto_versao` guarda autoridade, tipo e licença. |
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
| FUN-13 | Técnico da autoridade A recusado no gateway de B; passageiro consulta sem conta | ❌ | Não há autenticação. A gestão só aceita alterações a partir da própria máquina do servidor (`daMaquina`). A consulta sem conta cumpre. Nota: o M2 (UC04 e UC05) já diz «não é preciso conta nem sessão»; registar no relatório que este critério mudou. |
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
| INT-05 | Área reservada só para autenticados | ❌ | Separada do mapa na navegação, mas sem autenticação (ver FUN-13). |
| INT-07 | Mesma cor, ícone e texto por tipo/estado; cor nunca sozinha | ✅ | Estados do UC05 com ícone + texto + cor. |
| INT-09 | O mapa abre na vista de toda a região | ✅ | Desde o PR #5 também no telemóvel. |
| INT-14 | HTTPS com TLS ≥ 1.2; credenciais cifradas | 🟡 | Render serve HTTPS; o código só aceita endereços `https://` para os gateways. As credenciais **não** são guardadas: o assistente avisa que falta a chave de cifra no servidor. |
| RES-04 | Java, Apache Camel e Kafka | ✅ | `backend/ingestao`. |
| RES-07 | Só ferramentas gratuitas | ✅ | Render gratuito + cron-job.org + push sem Firebase. |
| RES-08 | Arranca com um comando (Docker Compose) | ✅ | `docker compose up`. |
| CON-01 | Licença e autoridade de cada conjunto visíveis | 🟡 | Licença guardada em `conjunto_versao`; a autoridade aparece nas rotas. 🧪 Falta confirmar que a licença está visível na interface (CC-BY e CC-BY-NC). |
| CON-02 | Atribuição do mapa de fundo | ✅ | «© contribuidores do OpenStreetMap». |
| CON-03 | Ficheiro de licença no repositório | ❌ | Não existe `LICENSE`. Fácil de resolver: escolher a licença em grupo. |
| CON-04 | «Simulado» sempre visível | ✅ | Ver FUN-10. |
| CON-06 | Não guarda dados pessoais além dos previstos | ✅ | Localização não guardada. Os avisos push guardam o endereço do aparelho e o `user_agent`, dados técnicos sem identificação pessoal. Decisão de 12-12-2026: o código fica como está e o `user_agent` acrescenta-se ao requisito no relatório. |
| DOC-02/03 | Ajuda no ecrã / guia do gestor | 🟡 | Ajuda existe; o UC05 tem agora o glossário. O guia do gestor como documento não existe. |
| DOC-04 | Manual de instalação e operação | ✅ | README e `LEIA-ME.md`. |

## Resumo

- **Não cumpridos:** FUN-13/INT-05 (autenticação; o M2 já tira a conta), CON-03 (licença), SUP-04 (teste de carga). **Parcial:** INT-14 (credenciais não são guardadas).
- **Decididos em 12-12-2026 (muda o critério no relatório, o código fica):** FUN-04 (raio que alarga) e CON-06 (`user_agent` dos avisos push).
- **Falta só correr o teste:** USA-01, USA-03, USA-06, FUN-09, FIA-06, DES-01, SUP-03 (FIA-04, FIA-05, DES-02 e DES-03 já têm medição de 12-12-2026). Quase todos se fazem numa sessão com o gateway simulado.
