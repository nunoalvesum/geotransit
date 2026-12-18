# GeoTransit · Pentágono Urbano

Projeto do Grupo 3 (ACSI/MEGSI 2026/27).

```
geotransit/
├─ frontend/        interface (mapa, rotas, fontes de dados, fornecimentos, ajuda)
├─ backend/
│  ├─ servidor/     servidor Java (consulta, gestão e suporte)
│  ├─ ingestao/     pipeline Camel + Kafka: importa, valida e grava os dados no MySQL
│  ├─ db/           scripts SQL da base de dados
│  └─ docs/         guia de instalação (PDF)
├─ deploy/          versão online (Vercel + Render)
└─ docs/            documentação extra
```

## Online

- **Site:** https://geotransit-beta.vercel.app (a app instala-se a partir deste endereço).
- **Servidor no Render:** https://geotransit.onrender.com

A interface está na Vercel e os pedidos `/api/...` seguem para o Render. O Render corre o servidor Java e o MySQL num só contentor (`Dockerfile`, `render.yaml`), com os dados de `deploy/geotransit.sql.gz`, e volta a publicar a cada push para o `main`. Online não correm a ingestão nem o Kafka: o servidor lê o tempo real da TUB e simula os outros autocarros. Para atualizar os dados online: correr a ingestão no PC, `deploy/exportar-dados.ps1`, commit de `deploy/geotransit.sql.gz` e push. Pormenores, incluindo os avisos no telemóvel, em `docs/online-e-avisos.md`.

## O que é preciso

- **Java 17** ou mais recente.
- **MySQL 8.0 e Apache Kafka:** com o Docker Desktop vêm do `docker-compose.yml`; sem Docker, `backend/instalar.bat` instala o Java e o Kafka e prepara a base (o MySQL instala-se à mão, passo 3 do guia).

**Versões usadas:** Java 17, Apache Camel 4.8.9 (rotas no Java DSL), Apache Kafka 3.9.1 (cliente kafka-clients 3.8.1) e MySQL 8.0.

## Arrancar

```powershell
docker compose up -d                        # MySQL (localhost:3306, root / geotransit) e Kafka (localhost:9092)
.\backend\ingestao\correr.ps1 uma-vez       # importa, valida e grava os dados uma vez
.\backend\ingestao\correr.ps1               # ingestão contínua, de 6 em 6 horas (deixar a janela aberta)
.\backend\servidor\iniciar-servidor.bat     # servidor
```

Abrir http://localhost:8080.

- **Sem Docker:** arrancar o Kafka com `backend\arrancar-kafka.ps1` e ligar o MySQL antes da ingestão. Guia completo em `backend/docs/GeoTransit_Guia_instalacao.pdf`.
- Com Docker, o aviso `Kafka: retencao FALHOU` é normal: o Kafka já arranca com retenção infinita.
- **Kafka em Windows:** se cair ao arrancar, acrescentar `log.cleaner.enable=false` a `C:\kafka\config\kraft\server.properties`.
- **Só a interface, sem servidor nem base:** `frontend\demonstracao\iniciar.bat` (dados fictícios).

## Gerar dados

Na pasta `backend\ingestao`:

- `.\correr.ps1 tempo-real` arranca sem voltar a importar (para demonstrações).
- **Gateway simulado:** arranca com a ingestão e publica posições de 15 em 15 s para as autoridades com horários na base, menos as que já têm tempo real verdadeiro (`GATEWAY_SIMULADO_EXCETO`, por omissão `cm-braga`). `GATEWAY_SIMULADO_AUT` limita-o a algumas autoridades.
- **Parar um gateway (TM3):** `GATEWAY_SIMULADO_PARAR=<autoridade>` antes de arrancar, ou escrever a autoridade em `parar-gateway.txt`, sem reiniciar.
- **Dado inválido (TM8):** `.\correr.ps1 injetar-invalido` envia para `map.tempo-real` um veículo com latitude 999 e termina.
- **Réplicas em processos separados (TM5):** `.\correr.ps1 validar-gtfs` em cada janela e `.\correr.ps1 republicar-gtfs` para voltar a publicar os horários.

## Exemplos das mensagens

Na pasta `geotransit`, com o Kafka a correr (Docker ou `C:\kafka`):

- `.\ler-exemplos.ps1` guarda a última mensagem de cada um dos 11 canais em `exemplos\<canal>.json`, encurtada para caber no relatório.
- `.\rejeicao-exemplo.ps1` (com a ingestão a correr) envia uma mensagem sem feed para `map.tempo-real`; a validação rejeita-a e a rejeição fica em `exemplos\map.rejeitados.json`.

## Testes

Os testes TM1 a TM9 são manuais e estão descritos no capítulo 10 do relatório (condições iniciais, passos, o que se mede e com que ferramenta). Para confirmar que a ingestão está bem, correr `.\backend\ingestao\correr.ps1 uma-vez` e procurar no log `[Kafka] canal map.gtfs: 4 particoes`, `gtfs-validar, thread #1/#2`, `<- map.ciclo importado`, `<- map.ciclo validado` e `BD CERTA`.

## Configuração

Variáveis de ambiente da ingestão (todas opcionais):

| Variável | Para que serve | Por omissão |
|---|---|---|
| `KAFKA_BROKERS` | Endereço do Kafka | `localhost:9092` |
| `DB_URL`, `DB_USER`, `DB_PASS` | Ligação ao MySQL | `localhost:3306/geotransit` |
| `GTFS_REPLICAS` / `GTFS_PARTICOES` | Réplicas da validação dos horários e partições de `map.gtfs` | 2 / 4 |
| `MAX_IDADE_FEED_S` | Idade máxima de um feed de tempo real | 60 |
| `SUPERVISAO_S` | Período da supervisão dos feeds | 15 |
| `GRAVAR_TEMPO_REAL_DE` | Tópico de onde a gravação do tempo real lê (TM9) | `map.tempo-real.validado` |
| `PUSH_URL` / `PUSH_TOKEN` | Avisos no telemóvel a partir da ingestão | sem avisos |

Cada mensagem leva um `id_mensagem`, que aparece nos logs de cada rota e permite seguir a mesma mensagem do princípio ao fim.

## Regras para trabalhar em grupo

- Cada um trabalha num ramo (`git checkout -b nome-da-tarefa`) e junta ao `main` por pull request.
- Não pôr no repositório: `backend/ingestao/importacao_estado.properties` (é a memória de cada PC), passwords, nem a pasta `C:\kafka`.
- Não mudar o esquema da base (`backend/db/`) sem avisar o grupo: a ingestão depende dele.
