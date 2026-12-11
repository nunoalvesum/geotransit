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

## Atalho: MySQL e Kafka em Docker

Com o Docker Desktop instalado não é preciso instalar o MySQL nem o Kafka no Windows:

```powershell
docker compose up -d
```

Fica igual ao guia: MySQL 8.0 em `localhost:3306` (root / geotransit), já com o esquema criado, e Kafka em `localhost:9092`. Depois corre-se a ingestão (`backend/ingestao/correr.ps1 uma-vez`) e o servidor (`backend/servidor/iniciar-servidor.bat`). O aviso `Kafka: retencao FALHOU` é normal neste modo: o Docker já arranca o Kafka com retenção infinita.

## Online (Render) e app instalável (PWA)

- O `Dockerfile` junta num só contentor o MySQL 8.0, com os dados de `deploy/geotransit.sql.gz`, e o servidor Java. O `render.yaml` cria o serviço gratuito no Render, que volta a publicar a cada push para o `main`.
- **Atualizar os dados online:** correr a ingestão no PC, depois `deploy/exportar-dados.ps1`, commit de `deploy/geotransit.sql.gz` e push.
- No plano gratuito o serviço adormece ao fim de 15 minutos sem visitas. A primeira visita a seguir (e cada deploy) mostra «A abrir o GeoTransit» durante cerca de 40 s e depois entra sozinha: o catálogo das rotas já vem calculado na imagem (`catalogo.bin`, gerado no build), por isso o arranque só tem de o ler.
- **Sempre acordado:** o [cron-job.org](https://cron-job.org) chama `/api/estado` de 10 em 10 minutos (o serviço não adormece; cabe nas 750 horas grátis por mês) e `/api/push/verificar` todos os dias às 9h (aviso de horários a acabar).
- Os pedidos de suporte e as mudanças de fornecimentos feitos online perdem-se quando o serviço reinicia: a base online é sempre a do último `geotransit.sql.gz`.
- PWA: `frontend/manifest.webmanifest`, `frontend/sw.js` (funciona sem rede com a última cópia) e os ícones em `frontend/recursos/icones/`. O service worker vai sempre primeiro à rede, por isso um deploy nunca deixa a app com ficheiros antigos.

## Avisos no telemóvel e vibração

- **Ativar:** em *Fornecimentos*, secção «Avisos neste aparelho» → *Ativar avisos*. Na app instalada aparece também um cartão uma vez por aparelho.
  - **iPhone (iOS 16.4+):** só funciona com a app no ecrã principal (Safari → Partilhar → *Adicionar ao ecrã principal*) e aberta pelo ícone. A app mostra estas instruções quando é preciso.
  - **Android:** funciona no Chrome, instalada ou não.
- **Avisos enviados:** fornecimento ligado, desligado, sem ligação ou desatualizado; erro novo na importação; horários a acabar (às 9h, nos dias 15, 7, 3, 1 e 0 antes do fim). Ao tocar, abre o fornecimento. Quem faz a ação não recebe o aviso dela.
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
