# GeoTransit · Pentágono Urbano

Projeto do Grupo 3 (ACSI/MEGSI 2026/27). O repositório tem duas partes, `frontend/` e `backend/`:

```
geotransit/
├─ frontend/        a interface que o utilizador vê (mapa, rotas, fontes de dados, fornecimentos, ajuda)
└─ backend/
   ├─ servidor/     servidor Java (consulta, gestão e suporte): liga a interface à base de dados
   ├─ ingestao/     programas Java que importam os dados do MAP (Kafka) e os gravam no MySQL
   ├─ db/           scripts SQL da base de dados
   ├─ docs/         guia de instalação (PDF)
   └─ instalar.bat/.ps1 · arrancar-kafka.ps1
```

## Pôr tudo a funcionar com dados reais

**Versões usadas:** Java 17, Apache Camel 4.8.9 (rotas no Java DSL), Apache Kafka 3.9.1 (cliente kafka-clients 3.8.1) e MySQL 8.0.

1. A base tem de ter dados: ingestão em `backend/` (guia em `backend/docs/`).
2. Arrancar o servidor: duplo clique em `backend/servidor/iniciar-servidor.bat`, ou no VS Code *Terminal → Run Task… → GeoTransit: servidor*.
3. Abrir `http://localhost:8080`.

Aberta pelo servidor, a interface usa os dados reais da base. Pela demonstração (`frontend/demonstracao/iniciar.bat`), usa dados fictícios. Detalhes e limites conhecidos em `backend/servidor/LEIA-ME.md`.

## `frontend/` · interface

| Pasta | O que tem |
|---|---|
| `index.html` | A página. Carrega os scripts e os estilos pela ordem certa. |
| `separadores/` | Uma pasta por botão do topo, cada uma com o seu `.html`, `.js` e `.css`: `mapa` (com `rotas` e `veiculos`), `fontes-de-dados`, `fornecimentos`, `ajuda`. |
| `comum/` | O que é de todos: `base.css`, estado e navegação, arranque, `modelos.js`, tradução para inglês. |
| `ligacao-ao-servidor/` | `servidores-reais.js` liga a interface ao servidor Java. |
| `recursos/` | Imagens, Leaflet e tipos de letra. |
| `demonstracao/` | Só para a demonstração sem servidor: dados fictícios, `servidores-simulados.js`, `iniciar.*` e as ferramentas que geram os dados. |

Detalhe de cada ficheiro em `frontend/LEIA-ME.md`.

**Ver a interface:** correr `frontend/demonstracao/iniciar.bat` (abre em `http://localhost:8080`). Precisa de servidor: com duplo clique no `index.html` não abre.
No VS Code, com a extensão Live Server: botão direito em `frontend/index.html` → *Open with Live Server*.

## `backend/` · servidor, ingestão e base de dados

| Pasta / ficheiro | O que tem |
|---|---|
| `db/` | Scripts SQL da base de dados MySQL 8 (`01_esquema.sql`, `02_servico_excecao.sql`, `04_tracados.sql`; o `03` só serve para bases antigas). |
| `ingestao/` | Programas Java que vão buscar os dados ao MAP, passam pelo Kafka, validam e gravam no MySQL (`correr.ps1` corre-os de 6 em 6 horas). |
| `docs/GeoTransit_Guia_instalacao.pdf` | Guia de instalação e execução da ingestão. |
| `instalar.bat` / `instalar.ps1` | Segue o guia automaticamente num PC Windows (Java 17, Kafka em `C:\kafka`, base de dados, primeira corrida). O MySQL instala-se à mão (guia, passo 3). |
| `arrancar-kafka.ps1` | Arranca o Kafka numa janela própria. |

As pastas `db/` e `ingestao/` mantêm os nomes do guia: dentro de `backend/`, os passos do guia são os mesmos.

**Pôr a ingestão a correr:** seguir `backend/docs/GeoTransit_Guia_instalacao.pdf`, ou duplo clique em `backend/instalar.bat`.
Antes de cada corrida, o Kafka (`backend/arrancar-kafka.ps1`) e o MySQL têm de estar ligados. No VS Code também há as tarefas *GeoTransit: arrancar Kafka* e *GeoTransit: ingestao uma vez*.

**Quem já tinha a base instalada:** correr uma vez `backend/db/04_tracados.sql` (tabela do traçado das linhas) e depois a ingestão; a importação volta a descarregar os GTFS, agora com o traçado.

## Ingestão: réplicas e canal de controlo (ponto 6 do guião M3)

- **Validação GTFS com 2 réplicas:** a rota `gtfs-validar` corre com 2 consumidores no mesmo grupo Kafka. O canal `map.gtfs` tem 4 partições, para as duas réplicas receberem trabalho. `ValidarGtfs` espera pelas regiões e fica com a versão mais recente de cada autoridade.
- **Passos de 6 h ligados por `map.ciclo`:** importar, validar e gravar comunicam pelo canal Kafka `map.ciclo` (eventos «importado» e «validado»), em vez de `direct:`. O `correr.ps1` cria o `map.ciclo` com retenção ilimitada.
- **Rastreio:** cada mensagem leva um `id_mensagem`, que aparece nos logs de cada rota.
- **Variáveis novas (opcionais):** `GTFS_REPLICAS` (2 por omissão) e `GTFS_PARTICOES` (4 por omissão).
- **Testar:** `backend/ingestao/correr.ps1 uma-vez` e procurar no log `[Kafka] canal map.gtfs: 4 particoes`, `gtfs-validar, thread #1/#2`, `<- map.ciclo importado`, `<- map.ciclo validado` e `BD CERTA`.
- **Kafka em Windows:** se cair ao arrancar, acrescentar `log.cleaner.enable=false` a `C:\kafka\config\kraft\server.properties`.

## Atalho: MySQL e Kafka em Docker

Com o Docker Desktop instalado não é preciso instalar o MySQL nem o Kafka no Windows:

```powershell
docker compose up -d
```

Fica igual ao guia: MySQL 8.0 em `localhost:3306` (root / geotransit), já com o esquema criado, e Kafka em `localhost:9092`. Depois corre-se a ingestão (`backend/ingestao/correr.ps1 uma-vez`) e o servidor (`backend/servidor/iniciar-servidor.bat`). O aviso `Kafka: retencao FALHOU` é normal neste modo: o Docker já arranca o Kafka com retenção infinita.

## Online (Vercel + Render) e app instalável (PWA)

- **Site na Vercel: https://geotransit.vercel.app** (instalar a app a partir deste endereço). A interface (`frontend/`) é publicada na Vercel a cada push para o `main`. O `vercel.json` corre `deploy/vercel-build.mjs`, que copia `frontend/` para `vercel-site/` e troca os dados fictícios pelos servidores reais (o mesmo que o servidor Java faz ao servir o `index.html`). Os pedidos `/api/...` são reencaminhados pela Vercel para o servidor Java no Render, por isso o site e a API ficam no mesmo endereço (o push e o service worker funcionam).
- **Servidor Java no Render.** O `Dockerfile` junta num só contentor o MySQL 8.0, com os dados de `deploy/geotransit.sql.gz`, e o servidor Java. O `render.yaml` cria o serviço gratuito, que volta a publicar a cada push para o `main`.
- **Autocarros reais (TUB, Braga).** A MobiBus passou a servir o tempo real da TUB em `https://mobibus-gateway.fleetaware.pt/gtfs-rt/feed/vehicle_positions.pb` e `.../trip_updates.pb` (o catálogo do MAP ainda tem os endereços antigos, parados). Online, o servidor lê-os de 15 em 15 s (`ServidorTempoReal.java`), valida-os com as regras do `ValidarTempoReal` e grava-os em `veiculo_posicao` como **observados**, com o atraso calculado como no `GravarTempoReal`. No PC, o `MapTempoReal` da ingestão usa os mesmos endereços em vez dos do catálogo. Ambos lêem `TEMPO_REAL_FEEDS` (`autoridade|posições|atrasos`); `TEMPO_REAL=nao` desliga-o no servidor. Enquanto chegam autocarros reais de uma autoridade, o simulador não a simula; se o feed parar, a simulação volta.
- **Autocarros simulados online.** No Render não corre a ingestão (nem o Kafka), por isso o servidor faz de gateway simulado (`ServidorSimulador.java`, ligado por `SIMULADOR=sim` em `deploy/arrancar.sh`): de 15 em 15 s grava em `veiculo_posicao` as viagens a circular com o mesmo atraso simulado do `GatewaySimulado` da ingestão. Desligar o fornecimento simulado em *Fontes de dados* esconde-os, como no PC.
- **Sempre acordado, sem cron-job.org.** O servidor pede `/api/estado` a si próprio de 10 em 10 min pelo endereço público (`RENDER_EXTERNAL_URL`) e faz o aviso dos horários a acabar entre as 9h e as 10h. O GitHub Action `.github/workflows/manter-acordado.yml` é a rede de segurança: acorda-o se tiver adormecido.
- **Atualizar os dados online:** correr a ingestão no PC, depois `deploy/exportar-dados.ps1`, commit de `deploy/geotransit.sql.gz` e push.
- Os pedidos de suporte e as mudanças de fornecimentos feitos online perdem-se quando o serviço reinicia: a base online é sempre a do último `geotransit.sql.gz`.
- PWA: `frontend/manifest.webmanifest`, `frontend/sw.js` (funciona sem rede com a última cópia) e os ícones em `frontend/recursos/icones/`. O service worker vai sempre primeiro à rede, por isso um deploy nunca deixa a app com ficheiros antigos.

## Avisos no telemóvel e vibração

- **Ativar:** em *Fornecimentos*, secção «Avisos neste aparelho» → *Ativar avisos*. Na app instalada aparece também um cartão uma vez por aparelho.
  - **iPhone (iOS 16.4+):** só funciona com a app no ecrã principal (Safari → Partilhar → *Adicionar ao ecrã principal*) e aberta pelo ícone. A app mostra estas instruções quando é preciso.
  - **Android:** funciona no Chrome, instalada ou não.
- **Avisos enviados:** fornecimento ligado, desligado, sem ligação ou desatualizado; erro novo na importação; horários a acabar (às 9h, nos dias 15, 7, 3, 1 e 0 antes do fim). Ao tocar, abre o fornecimento. Quem faz a ação não recebe o aviso dela.
- **Ao abrir a app:** se os avisos estão desligados, aparece logo o cartão «Ativar avisos?» (uma vez por sessão). No iPhone fora da app instalada, o cartão explica como a instalar.
- **Aviso de exemplo:** 10 s depois de ativar os avisos (no cartão ou em Fornecimentos), o servidor envia um aviso de exemplo com um autocarro simulado que esteja a circular (`/api/push/demo`). Para o repetir na apresentação: Fornecimentos → *Desligar avisos* e voltar a ativar.
- **Avisos de um autocarro (UC02):** há três sítios com *Avisar-me deste autocarro*: na melhor opção do «Onde quer ir?» (o próximo autocarro da linha na paragem onde se entra), na ficha de um autocarro escolhido (a partir da paragem ou do «Ver o autocarro») e, na paragem, «Avisar-me do próximo autocarro da linha». O servidor (`ServidorAvisoAutocarro.java`) vê-o de 15 em 15 s e avisa quando vem a caminho, fica atrasado (2 min ou mais), adiantado (1 min ou mais), volta a horas, passa a paragem anterior à sua («a próxima é a sua, prepare-se»), está a chegar (2 min ou menos) e chega à paragem. O primeiro aviso sai logo, para confirmar que chegam ao aparelho. Num autocarro planeado (sem dados dinâmicos) só há «a caminho», «a chegar» e «chegou».
- **Demonstração:** com os avisos ligados no telemóvel, desligue um fornecimento em *Fontes de dados* no portátil. O telemóvel avisa em segundos.
- **A ingestão no PC também avisa:** antes de `correr.ps1`, defina `$env:PUSH_URL = "https://<endereço do Render>"` e `$env:PUSH_TOKEN = "<valor do PUSH_TOKEN no Render → Environment>"`. Sem estas variáveis, a ingestão não envia nada.
- **Servidor:** as chaves derivam de `VAPID_SEED`. No Render é gerada sozinha (`render.yaml`). Sem ela, os avisos ficam desligados sem erro. Testes das regras e da cifra: `java -cp ... ServidorGeoTransit testar-push`.
- **Testar no computador:** arranque o servidor com `$env:VAPID_SEED = "qualquer-texto"` e abra `http://localhost:8080/?sw=1`. Em localhost o service worker só se regista com `?sw=1`; `?sw=0` desliga-o.
- **Um deploy apaga a lista de aparelhos** (a base online volta ao `geotransit.sql.gz`). Cada aparelho volta a inscrever-se sozinho na próxima vez que abrir a app.
- **Vibração:** os botões com `data-haptic` vibram ao toque: Autorizar localização, Confirmar ativação, Ligar/Desligar, Pedir novo teste de ligação e Enviar pedido. No Android usa `navigator.vibrate`; no iPhone (iOS 18+) usa o interruptor nativo escondido. Ver `frontend/comum/vibracao.js`.

## Regras para trabalhar em grupo

- Cada um trabalha num ramo (`git checkout -b nome-da-tarefa`) e junta ao `main` por pull request.
- Não pôr no repositório: `backend/ingestao/importacao_estado.properties` (é a memória de cada PC), passwords, nem a pasta `C:\kafka`.
- Não mudar o esquema da base (`backend/db/`) sem avisar o grupo: a ingestão depende dele.
