# GeoTransit · Pentágono Urbano

Projeto do Grupo 3 (ACSI/MEGSI 2026/27). Junta numa só pasta:

| Pasta / ficheiro | O que é |
|---|---|
| `app/` | Interface (mapa, Região / Destino / Perto de mim, Fontes de dados, Fornecimentos, Ajuda). Por agora usa dados fictícios em `app/js/api.js`, com as funções com os nomes dos servidores do M2 (consulta, gestão, suporte), para depois trocar pelos servidores reais. |
| `db/` | Scripts SQL da base de dados MySQL 8 (`01_esquema.sql`, `02_servico_excecao.sql`; o `03` só serve para bases antigas). |
| `ingestao/` | Programas Java que vão buscar os dados ao MAP, passam pelo Kafka, validam e gravam no MySQL (`correr.ps1` corre-os de 6 em 6 horas). |
| `docs/GeoTransit_Guia_instalacao.pdf` | Guia de instalação e execução da ingestão. |
| `instalar.bat` / `instalar.ps1` | Segue o guia automaticamente num PC Windows (Java 17, Kafka em `C:\kafka`, base de dados, primeira corrida). O MySQL instala-se à mão (guia, passo 3). |
| `arrancar-kafka.ps1` | Arranca o Kafka numa janela própria. |

## Ver a interface

Abrir `app/index.html` no browser (duplo clique), ou correr `app/iniciar.bat` para abrir em `http://localhost:8080`.
No VS Code também dá com a extensão Live Server: botão direito em `app/index.html` → *Open with Live Server*.

## Pôr a ingestão a correr

Seguir `docs/GeoTransit_Guia_instalacao.pdf`, ou fazer duplo clique em `instalar.bat`.
Antes de cada corrida, o Kafka (`arrancar-kafka.ps1`) e o MySQL têm de estar ligados.

## Regras para trabalhar em grupo

- Cada um trabalha num ramo (`git checkout -b nome-da-tarefa`) e junta ao `main` por pull request.
- Não pôr no repositório: `ingestao/importacao_estado.properties` (é a memória de cada PC), passwords, nem a pasta `C:\kafka`.
- Não mudar o esquema da base (`db/`) sem avisar o grupo: a ingestão depende dele.
