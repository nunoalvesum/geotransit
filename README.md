# GeoTransit · Pentágono Urbano

Projeto do Grupo 3 (ACSI/MEGSI 2026/27). O repositório tem duas partes separadas:

```
geotransit/
├─ aplicacao/   a interface que o utilizador vê (mapa, rotas, fontes de dados, fornecimentos, ajuda)
└─ dados/       ingestão dos dados do MAP, Kafka e base de dados MySQL
```

## `aplicacao/` · interface

| Pasta | O que tem |
|---|---|
| `index.html` | A página. Carrega os scripts pela ordem certa. |
| `scripts/casos-de-uso/` | Um ficheiro por caso de uso do M2: `uc01-rotas-por-regiao`, `uc01-procurar-destino`, `uc02-veiculos`, `uc03-perto-de-mim`, `uc04-ligar-fonte-de-dados`, `uc05-acompanhar-fornecimentos`, `uc06-ajuda-e-suporte`. |
| `scripts/mapa/` | Pentágono inicial, página do mapa, painel lateral, controlos e desenho do mapa. |
| `scripts/nucleo/` | Estado da aplicação, navegação e arranque. |
| `scripts/servidores/servidores-simulados.js` | Simula os servidores de consulta, gestão e suporte do M2. **É o ficheiro a trocar pelas chamadas aos servidores reais em Java.** |
| `scripts/traducao/` | Tradução para inglês. |
| `estilos/`, `imagens/`, `bibliotecas/` | Aspeto, símbolo do Pentágono Urbano, Leaflet e tipos de letra. |
| `dados/dados-ficticios.js` | Dados fictícios da demonstração (gerados por `ferramentas/`). |

Detalhe de cada ficheiro em `aplicacao/LEIA-ME.md`.

**Ver a interface:** abrir `aplicacao/index.html` no browser, ou correr `aplicacao/iniciar.bat` (abre em `http://localhost:8080`).
No VS Code, com a extensão Live Server: botão direito em `aplicacao/index.html` → *Open with Live Server*.

## `dados/` · ingestão e base de dados

| Pasta / ficheiro | O que tem |
|---|---|
| `db/` | Scripts SQL da base de dados MySQL 8 (`01_esquema.sql`, `02_servico_excecao.sql`; o `03` só serve para bases antigas). |
| `ingestao/` | Programas Java que vão buscar os dados ao MAP, passam pelo Kafka, validam e gravam no MySQL (`correr.ps1` corre-os de 6 em 6 horas). |
| `docs/GeoTransit_Guia_instalacao.pdf` | Guia de instalação e execução da ingestão. |
| `instalar.bat` / `instalar.ps1` | Segue o guia automaticamente num PC Windows (Java 17, Kafka em `C:\kafka`, base de dados, primeira corrida). O MySQL instala-se à mão (guia, passo 3). |
| `arrancar-kafka.ps1` | Arranca o Kafka numa janela própria. |

As pastas `db/` e `ingestao/` mantêm os nomes do guia: dentro de `dados/`, os passos do guia são os mesmos.

**Pôr a ingestão a correr:** seguir `dados/docs/GeoTransit_Guia_instalacao.pdf`, ou duplo clique em `dados/instalar.bat`.
Antes de cada corrida, o Kafka (`dados/arrancar-kafka.ps1`) e o MySQL têm de estar ligados.

## Regras para trabalhar em grupo

- Cada um trabalha num ramo (`git checkout -b nome-da-tarefa`) e junta ao `main` por pull request.
- Não pôr no repositório: `dados/ingestao/importacao_estado.properties` (é a memória de cada PC), passwords, nem a pasta `C:\kafka`.
- Não mudar o esquema da base (`dados/db/`) sem avisar o grupo: a ingestão depende dele.
