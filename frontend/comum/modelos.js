/* GeoTransit · Modelos HTML.
   O HTML de cada separador vive no .html da sua pasta (blocos «<!-- @@ nome --> … <!-- /@@ -->»).
   Este ficheiro carrega esses .html e fornece modelo('nome', { variáveis }), que devolve o HTML já preenchido.
   Tem de ser o PRIMEIRO script a correr (os outros usam modelo()). Precisa de servidor (iniciar.bat / iniciar.sh). */
(function () {
  const FICHEIROS = [
    'comum/comum.html',
    'separadores/mapa/mapa.html',
    'separadores/mapa/painel-lateral/rotas/rotas.html',
    'separadores/mapa/painel-lateral/veiculos/veiculos.html',
    'separadores/fontes-de-dados/fontes-de-dados.html',
    'separadores/fornecimentos/fornecimentos.html',
    'separadores/ajuda/ajuda.html',
  ];
  const VERSAO_MODELOS = 146;   // subir ao mudar qualquer .html desta lista (o service worker guarda-os pela versão)
  const textos = {}, compilados = {};
  try {
    for (const f of FICHEIROS) {
      const x = new XMLHttpRequest(); x.open('GET', f + '?v=' + VERSAO_MODELOS, false); x.send();
      if (x.status !== 200) throw new Error(f + ' (' + x.status + ')');
      x.responseText.replace(/\r\n/g, '\n').replace(/<!-- @@ (\S+) -->\n([\s\S]*?)\n<!-- \/@@ -->/g, (_, nome, texto) => { textos[nome] = texto; return ''; });
    }
  } catch (e) {
    document.body.innerHTML = '<p style="font:16px sans-serif;padding:24px">Não foi possível carregar os ficheiros .html da aplicação. Abra a aplicação pelo servidor (frontend/demonstracao/iniciar.bat, ou backend/servidor/iniciar-servidor.bat), não com duplo clique no index.html.<br><small>' + e.message + '</small></p>';
    throw e;
  }
  window.modelo = function (nome, dados) {
    let f = compilados[nome];
    if (!f) {
      if (textos[nome] === undefined) throw new Error('Modelo HTML em falta: ' + nome);
      f = compilados[nome] = new Function('c', 'with (c) { return `' + textos[nome] + '`; }');
    }
    return f(Object.assign(Object.create(null), dados));
  };
  document.getElementById('mapapp').innerHTML = textos['mapa/pagina'];   // estrutura fixa da página do Mapa
})();
