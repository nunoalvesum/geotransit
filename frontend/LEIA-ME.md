# GeoTransit · demonstração com dados fictícios

Protótipo navegável da interface do GeoTransit (Grupo 3, ACSI 2026/27). Segue os mockups da página
«Aplicação completa (final)» e os casos de uso UC01 a UC06 do relatório M2.

**Todos os dados são FICTÍCIOS.** Rotas, paragens, horários, veículos e fornecimentos são inventados
para a demonstração e não vêm do MAP. Os números 33, 72, 73 e 7 e os nomes de locais servem só de exemplo.

## Como abrir

A interface precisa de um servidor local (o HTML de cada separador está em ficheiros `.html` que o browser vai buscar; com duplo clique no `index.html` não funciona).

### No localhost

Precisa de Python 3 (já vem no macOS e na maioria dos Linux; no Windows instale de python.org).

- **Windows:** duplo clique em `demonstracao/iniciar.bat`
- **macOS:** duplo clique em `demonstracao/iniciar.command` (da primeira vez: botão direito › Abrir)
- **Linux / terminal:** `./demonstracao/iniciar.sh`  (ou `python3 -m http.server 8080` nesta pasta)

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

## Estrutura (uma pasta por separador)

```
frontend/
├─ index.html              cabeçalho com os 4 botões (Mapa, Fontes de dados, Fornecimentos, Ajuda), PT/EN, e carrega tudo
├─ separadores/            uma pasta por botão do topo, cada uma com o seu .html, .js e .css
│  ├─ mapa/                   mapa.html · mapa.css · mapa.js · desenho-do-mapa.js
│  │  └─ painel-lateral/
│  │     ├─ rotas/            rotas.html · rotas.css · rotas.js      (por região, por destino, perto de mim)
│  │     └─ veiculos/         veiculos.html · veiculos.css · veiculos.js
│  ├─ fontes-de-dados/        fontes-de-dados.html · .css · .js      (UC04)
│  ├─ fornecimentos/          fornecimentos.html · .css · .js        (UC05)
│  └─ ajuda/                  ajuda.html · .css · .js                (UC06)
├─ comum/                  o que é de todos os separadores
│  ├─ base.css · estado-e-navegacao.js · arranque.js
│  ├─ modelos.js              carrega os .html e dá a função modelo('nome', {dados})
│  ├─ comum.html              pequenos blocos HTML partilhados (etiqueta da linha, símbolo do tipo)
│  └─ traducao/ingles.js
├─ ligacao-ao-servidor/    servidores-reais.js (pede os dados ao servidor Java)
├─ recursos/               imagens/ (símbolo do Pentágono) · bibliotecas/ (Leaflet 1.9.4 e letras Barlow)
└─ demonstracao/           só para a demonstração sem servidor
   ├─ dados-ficticios.js · servidores-simulados.js
   ├─ iniciar.bat / .sh / .command   (abrem a demonstração em http://localhost:8080)
   └─ ferramentas/                   gerar-dados-ficticios.py · metro.py
```

**Onde mexer:** o aspeto de um separador está no `.css` da sua pasta; o HTML no `.html`; o comportamento no `.js`.
O `.html` de cada separador tem blocos `<!-- @@ nome -->` … `<!-- /@@ -->`. Cada bloco é um bocado de HTML; onde aparece `${...}` entra um valor
calculado pelo `.js` (por exemplo `${esc(s.name)}`). O `.js` pede o bloco com `modelo('nome', { variáveis })`.

`demonstracao/servidores-simulados.js` é o ficheiro que o servidor troca por `ligacao-ao-servidor/servidores-reais.js`.

Os scripts são ficheiros JavaScript simples (sem módulos): partilham o mesmo âmbito global e têm de carregar pela ordem do `index.html` (`comum/modelos.js` primeiro).
