# Validação do UC05 «Acompanhar o estado dos fornecimentos»

Data: 11-12-2026. Ambiente: produção (https://geotransit.onrender.com, versão `?v=62`) e servidor local com a mesma base, para os testes que alteram dados.
Referências: fluxo básico do UC05 (Relatório M2), objetos 5.1 «consultar painel de estado» e 5.2 «ver erro do fornecimento» do 4SRS, requisitos do M1 / System-Wide Requirements.

## Resultado

| # | O que se verificou | Critério | Onde | Resultado |
|---|---|---|---|---|
| 1 | O painel lista os 6 fornecimentos com estado, data da última atualização e validade dos horários | FUN-11, 5.1.i | Produção | ✅ |
| 2 | Contadores por estado (a atualizar 6, desatualizado 0, sem ligação 0, desligado 0), cada um com ícone, texto e cor | INT-07, 5.1.i | Produção | ✅ |
| 3 | Filtrar por «Município de Barcelos» deixa só o fornecimento de Barcelos, na tabela e na lista de problemas (62 ms) | UC05 passo 2, DC12, DES-03 | Produção | ✅ |
| 4 | Escolher o fornecimento com problemas mostra o último erro: quando, ficheiro, motivo e número de ocorrências | UC05 passo 3, 5.2, USA-04 | Produção (erro real de Barcelos) e local | ✅ (ver nota A) |
| 5 | «Pedir novo teste de ligação» devolve «O MAP respondeu ao teste.» e a amostra com os conjuntos encontrados | UC05 passo 4, 4.2.i reutilizada, FIA-01 | Produção | ✅ (31,6 s; ver nota B) |
| 6 | Validade a 10 dias → «⚠ acaba em ≤ 15 dias»; validade ontem → «⚠ expirou»; a 20 dias → sem aviso | FUN-11, regra 5.3 | Local (datas alteradas e repostas) | ✅ |
| 7 | 5 ficheiros GTFS inválidos conhecidos são recusados com ficheiro, linha, valor e motivo; as linhas válidas continuam | FUN-02, FIA-02, USA-04 | `docs/testes/TesteValidacao.java` | ✅ 7/7 |
| 8 | Todos os textos do painel em PT e EN, incluindo o glossário e os campos do erro | USA-05 | Local | ✅ (ver nota C) |
| 9 | Contraste dos 90 textos do painel (com o glossário e o detalhe abertos) | INT-03, USA-06 (parte automática) | Local | ✅ mínimo 4,69:1 (AA pede 4,5:1) |
| 10 | Avisos no telemóvel: teste, erro da ingestão e validade recebidos | extra pedido pelo grupo | Produção, 10-12-2026 | ✅ (ver nota D) |
| 11 | Fornecimento parado passa a «desatualizado» ao fim de 60 s | FIA-03, FUN-11 | Modo de demonstração | 🟡 (ver nota E) |

### Testes com ficheiros inválidos (linha 7)

```
PASSA 0. GTFS valido (controlo)                  rejeitados={}
PASSA 1. paragem sem coordenadas                 stops.txt, linha 4: coordenadas em falta ou invalidas [S3] (1)
PASSA 2. paragem fora de Portugal                stops.txt, linha 4: coordenadas fora de Portugal [S4] (1)
PASSA 3. viagem de uma rota inexistente          trips.txt, linha 3: rota inexistente ou rejeitada [T2] (1)
PASSA 4. hora invalida no horario                stop_times.txt, linha 4: hora invalida [T1 8h20 08:20:00] (1)
PASSA 5. calendario com inicio depois do fim     calendar.txt, linha 3: inicio depois do fim [SV2] (1)
PASSA 6. erro ja gravado em producao             shapes.txt · tracado com menos de 2 pontos · 11 ocorrências
PASSA 7. erro do conjunto (sem linha)            shapes.txt: tracado com menos de 2 pontos [SH7] (11)
```

Para repetir (na raiz do repositório, PowerShell):

```
javac --release 17 -encoding UTF-8 -cp "backend\ingestao\lib\*;backend\ingestao\mysql-connector-j-26.10.0.jar" -d out backend\ingestao\MapValidar.java backend\ingestao\Canal.java backend\servidor\ServidorGeoTransit.java docs\testes\TesteValidacao.java
java -cp "out;backend\ingestao\lib\*" TesteValidacao
```

## Notas

**A. Linha do erro.** Até hoje a ingestão gravava o último erro num só texto («shapes.txt: tracado com menos de 2 pontos (11)») e o painel não mostrava o ficheiro nem a linha à parte, como pedem o 4SRS (5.1.i) e o USA-04. Corrigido neste dia: a ingestão grava «ficheiro, linha N: motivo [valor] (total)» e o servidor separa-o em campos. O erro de Barcelos já gravado em produção passa a mostrar ficheiro, motivo e ocorrências; a linha e o valor aparecem a partir da próxima importação. Este erro em concreto é do conjunto (um traçado inteiro com menos de 2 pontos), por isso não tem linha.

**B. Tempo do novo teste.** 31,6 s em produção: o servidor gratuito pede ao MAP a lista de conjuntos da autoridade. Não há métrica de tempo para este passo nos requisitos.

**C. Motivos em português.** Os motivos dos erros vêm da validação da ingestão e ficam em português também com EN ativo (são dados, como os nomes das paragens).

**D. Avisos push.** Não fazem parte do UC05 no M1, no M2 nem no 4SRS. Foram acrescentados a pedido do grupo. Guardam o endereço do aparelho e o `user_agent`, o que tem de ser acrescentado ao CON-06 ou retirado. **Decisão do grupo pendente.**

**E. FIA-03 (60 s).** Em produção não há gateways: os 6 fornecimentos são importações do MAP. A regra dos 60 s está no modo de demonstração (`frontend/demonstracao/servidores-simulados.js`, «Teste da vigilância» no detalhe do gateway simulado). Na ingestão real, a vigilância do tempo real do MAP (`MapTempoReal.java`) usa 180 s, porque o feed da TUB só pode ser lido de 60 em 60 s e um limite de 60 s marcaria «desatualizado» a cada leitura. **Divergência a registar no relatório:** o M2 fixa 60 s para gateways; o feed do MAP não é um gateway.

## Conclusão

Os 4 passos do UC05 e os objetos 5.1 e 5.2 do 4SRS estão implementados e verificados. Fica por decidir em grupo: os avisos push (nota D) e a explicação dos 180 s no relatório (nota E). Fica por fazer com pessoas: as tarefas 4, 5 e 6 do `docs/teste-de-usabilidade.md`.
