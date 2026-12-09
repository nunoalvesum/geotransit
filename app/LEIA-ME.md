# GeoTransit · demonstração com dados fictícios

Protótipo navegável da interface do GeoTransit (Grupo 3, ACSI 2026/27). Segue os mockups da página
«Aplicação completa (final)» e os casos de uso UC01 a UC06 do relatório M2.

**Todos os dados são FICTÍCIOS.** Rotas, paragens, horários, veículos e fornecimentos são inventados
para a demonstração e não vêm do MAP. Os números 33, 72, 73 e 7 e os nomes de locais servem só de exemplo.

## Como abrir

**Mais simples:** duplo clique em `index.html` (abre no browser sem servidor).

### No localhost

Precisa de Python 3 (já vem no macOS e na maioria dos Linux; no Windows instale de python.org).

- **Windows:** duplo clique em `iniciar.bat`
- **macOS:** duplo clique em `iniciar.command` (da primeira vez: botão direito › Abrir)
- **Linux / terminal:** `./iniciar.sh`  (ou `python3 -m http.server 8080` nesta pasta)

Depois abra **http://localhost:8080** no browser. **Não feche a janela preta** enquanto usa a aplicação: é ela que serve a página. Se o browser abrir antes do servidor, carregue em Recarregar.

O modo «Geográfico» usa os mosaicos do OpenStreetMap e precisa de internet. O resto funciona sem internet.

## O que se pode experimentar

| Caso de uso | Onde |
|---|---|
| UC01 · região | Clicar numa cidade do pentágono (ou na lista) → animação → rotas com a próxima partida. Clicar outra vez na mesma região volta ao pentágono. Clicar numa rota da lista destaca-a no mapa; ligar o tema **Paragens**; clicar numa paragem → horários (a 73 não tem horários publicados: A5). As cinco regiões têm dados fictícios. Em Braga, o Estacionamento mostra «Sem dados deste tema nesta região» (A4) e a «Outra autoridade» aparece com «Sem dados publicados» (A3). Guimarães mostra a última versão válida porque a API do MAP «não respondeu». |
| UC01 · destino | Separador **Destino**: «Hospital de Braga» (A1) ou «Termas Romanas» (A2, nenhuma rota serve o destino). |
| UC02 · veículos | **Ver veículos** → Braga: observados (preto) e planeados (tracejado); Famalicão: simulados (riscas azuis, com etiqueta); Barcelos, Guimarães e Viana: planeados (sem gateway). Clicar num veículo → linha, próxima paragem, atraso. Fora do horário: abrir `http://localhost:8080/?hora=23:30` (A2). |
| UC03 · perto de mim | Separador **Perto de mim** ou botão ◎: Autorizar (posição fictícia no centro de Braga) ou Recusar e marcar no mapa (A1). |
| UC04 · fontes | **Fontes de dados**: assistente gateway/MAP, teste, amostra, confirmar. Um endereço com «erro» simula a fonte que não responde (A1). Desligar uma fonte (A3). |
| UC05 · fornecimentos | **Fornecimentos**: filtrar por autoridade, escolher um fornecimento, ver o último erro e pedir novo teste. No gateway simulado: «Parar envio» → ao fim de 60 s fica «desatualizado» e os veículos simulados passam a planeados. |
| UC06 · ajuda | **Ajuda**: guia por temas, perguntas frequentes, abrir pedido (campos em falta: A2) e número do pedido. Botão EN para a ajuda em inglês. |

## Estrutura

- `index.html`, `css/app.css` — interface
- `js/api.js` — simula os servidores de consulta e de gestão e a ingestão (na versão final: Java com Apache Camel, Kafka e MySQL 8, DC9 e DC13)
- `js/mapa.js` — mapa esquemático a 45° (SVG) e geográfico (Leaflet + OpenStreetMap)
- `js/app.js` — ecrãs e painel direito por caso de uso
- `data/dados.js` — dados fictícios, gerados por `tools/gen_data.py`
- `vendor/` — Leaflet 1.9.4 (BSD-2) e tipos de letra Barlow (SIL OFL)
