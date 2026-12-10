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
- No plano gratuito o serviço adormece ao fim de 15 minutos sem visitas. A primeira visita a seguir mostra «A abrir o GeoTransit» durante cerca de 2 minutos e depois entra sozinha.
- Os pedidos de suporte e as mudanças de fornecimentos feitos online perdem-se quando o serviço reinicia: a base online é sempre a do último `geotransit.sql.gz`.
- PWA: `frontend/manifest.webmanifest`, `frontend/sw.js` (funciona sem rede com a última cópia) e os ícones em `frontend/recursos/icones/`. Ao mudar ficheiros da interface, subir `VERSAO` no `sw.js`.

## Regras para trabalhar em grupo

- Cada um trabalha num ramo (`git checkout -b nome-da-tarefa`) e junta ao `main` por pull request.
- Não pôr no repositório: `backend/ingestao/importacao_estado.properties` (é a memória de cada PC), passwords, nem a pasta `C:\kafka`.
- Não mudar o esquema da base (`backend/db/`) sem avisar o grupo: a ingestão depende dele.
