# Servidores do GeoTransit

Um só programa (vários ficheiros, um por pacote do M2: `ServidorConsulta`, `ServidorVeiculos`, `ServidorParagem`, `ServidorGestao`, `ServidorSuporte`, `ServidorPush`, `ServidorBase` e `ServidorGeoTransit` com o arranque e o HTTP) faz de servidor de **consulta** (UC01, UC02, UC03), de **gestão** (UC04, UC05) e de **suporte** (UC06), como no M2. Também serve a interface (`frontend/`), por isso abre-se tudo em `http://localhost:8080`.

## Arrancar

1. O MySQL tem de estar ligado, com a base que a ingestão preenche (`backend/`).
2. Duplo clique em `backend/servidor/iniciar-servidor.bat` (Windows), ou no VS Code: *Terminal → Run Task… → GeoTransit: servidor*.
3. Abrir `http://localhost:8080` no browser.

Não é preciso compilar nem instalar nada: só o Java 17 (já instalado para a ingestão) e o driver do MySQL que está em `backend/ingestao/`.

Configuração (variáveis de ambiente, os mesmos nomes da ingestão): `DB_URL`, `DB_USER` (root), `DB_PASS` (geotransit), `PORTA` (8080).

Para testar sem browser: tarefa *GeoTransit: testar servidor*, que escreve `backend/servidor/teste-servidor.txt`.

## O que lê e o que escreve

- Lê as versões **ativas** da base (rotas, paragens, viagens, horários, calendários, temas). Ao arrancar carrega-as para memória e, de 5 em 5 minutos, vê se a ingestão ativou versões novas.
- Escreve só em `fornecimento` (UC04: ligar, desligar, nova fonte) e em `pedido_suporte` (UC06).

## Pedidos (API)

| Pedido | Caso de uso |
|---|---|
| `GET /api/consulta/regiao?id=braga` | UC01: rotas da região com a próxima partida, paragens e temas |
| `GET /api/consulta/paragem?id=…&dia=uteis` | UC01: horários de uma paragem |
| `GET /api/consulta/destino?q=…` | UC01 A1/A2: rotas diretas para um destino |
| `GET /api/consulta/perto?lat=…&lng=…&q=…` | UC03: paragem onde entrar |
| `GET /api/consulta/veiculos?rotas=…` | UC02: veículos (planeados a partir do horário; observados se houver `veiculo_posicao`) |
| `GET /api/gestao/fornecimentos` | UC05 |
| `POST /api/gestao/testar`, `ativar`, `ligar`, `desligar`, `novoTeste` | UC04 e UC05 |
| `POST /api/suporte/pedido` | UC06 |

Todos aceitam `?hora=HH:MM` para testar outra hora do dia.

## Limites conhecidos (vêm dos dados, não do servidor)

- **Traçado das linhas:** vem do `shapes.txt` do GTFS (tabela `tracado`, criada por `backend/db/04_tracados.sql`). Se uma base ainda não tiver essa tabela, cada rota é desenhada paragem a paragem.
- **Esquema 45°:** com dados reais é gerado automaticamente (cada rota simplificada e com ângulos de 0°, 45° e 90°); as posições continuam geográficas.
- **Cores das linhas:** o GTFS gravado não tem cores; o servidor atribui cores fixas por autoridade.
- **Viana do Castelo:** não há dados no MAP; a região aparece como «sem dados publicados».
- **Licenças:** a coluna `licenca` está vazia; aparece «não indicada no MAP».
- **Veículos observados:** só aparecem se `MapTempoReal.java` e `MapGravar.java` estiverem a correr (hoje `correr.ps1` não os põe a correr em contínuo).
- **Gestão:** ainda não há autenticação do gestor; por isso, mudar fornecimentos só é aceite a partir do próprio computador do servidor (ou com `GESTAO_ABERTA=sim`). A credencial dos gateways não é guardada enquanto não houver chave de cifra.
