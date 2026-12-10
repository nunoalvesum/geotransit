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

## Estrutura (uma pasta por função)

| Pasta / ficheiro | O que tem |
|---|---|
| `index.html` | A página: cabeçalho, mapa e painel lateral. Carrega os scripts pela ordem certa. |
| `estilos/geotransit.css` | Aspeto da aplicação (computador e telemóvel). |
| `scripts/nucleo/estado-e-navegacao.js` | Estado da aplicação, utilitários, navegação entre páginas, PT/EN. |
| `scripts/nucleo/arranque.js` | Arranque (no telemóvel começa em «Perto de mim»). |
| `scripts/mapa/pentagono.js` | Ecrã inicial com o símbolo do Pentágono Urbano e a animação para a região. |
| `scripts/mapa/pagina-do-mapa.js` | O que se desenha no mapa e o painel lateral (separadores). |
| `scripts/mapa/painel-lateral-eventos.js` | Cliques e formulários do painel lateral. |
| `scripts/mapa/controlos-do-mapa.js` | Zoom, esconder linhas, fechar a barra lateral, Geográfico / Esquema 45°. |
| `scripts/mapa/desenho-do-mapa.js` | Desenho do mapa geográfico (Leaflet + OpenStreetMap) e do esquema a 45° (SVG). |
| `scripts/casos-de-uso/uc01-rotas-por-regiao.js` | UC01 · rotas da região, temas do MAP e horários da paragem. |
| `scripts/casos-de-uso/uc01-procurar-destino.js` | UC01 (A1/A2) · procurar por destino. |
| `scripts/casos-de-uso/uc02-veiculos.js` e `uc02-veiculos-atualizacao.js` | UC02 · veículos no mapa e atualização das posições. |
| `scripts/casos-de-uso/uc03-perto-de-mim.js` | UC03 · paragem mais perto de mim. |
| `scripts/casos-de-uso/uc04-ligar-fonte-de-dados.js` | UC04 · ligar uma fonte de dados. |
| `scripts/casos-de-uso/uc05-acompanhar-fornecimentos.js` | UC05 · acompanhar os fornecimentos. |
| `scripts/casos-de-uso/uc06-ajuda-e-suporte.js` | UC06 · ajuda e pedido de suporte. |
| `scripts/servidores/servidores-simulados.js` | Simula os servidores de consulta, gestão e suporte do M2. **É este ficheiro que se troca pelas chamadas aos servidores reais em Java.** |
| `scripts/traducao/ingles.js` | Tradução da interface para inglês. |
| `dados/dados-ficticios.js` | Dados fictícios das 5 regiões, gerados por `ferramentas/gerar-dados-ficticios.py`. |
| `imagens/` | Símbolo do Pentágono Urbano. |
| `bibliotecas/` | Leaflet 1.9.4 (BSD-2) e tipos de letra Barlow (SIL OFL). |
| `iniciar.bat` / `.sh` / `.command` | Abrem a aplicação em `http://localhost:8080`. |

Os scripts são ficheiros JavaScript simples (sem módulos): partilham o mesmo âmbito global e têm de carregar pela ordem do `index.html`.
