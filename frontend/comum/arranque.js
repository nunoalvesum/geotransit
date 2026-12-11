/* GeoTransit · Arranque: ajustes para o telemóvel e primeiro desenho da aplicação.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// telemóvel: quando o painel muda de altura, o mapa reajusta-se ao novo espaço
if (window.ResizeObserver) { let rt; new ResizeObserver(() => { if (innerWidth > 760 || S.view !== 'map' || document.body.classList.contains('nomap')) return; clearTimeout(rt); rt = setTimeout(() => { GTMap.resize(); GTMap.fit(); }, 120); }).observe($('#stage')); }
// a app abre no pentágono das regiões (também no telemóvel): a localização só é pedida quando se toca em «Perto de mim» (UC03)
// vindo de um aviso: abre o fornecimento (f) ou filtra a autoridade (a), e limpa o endereço
(() => {
  const q = new URLSearchParams(location.search);
  if (q.get('p') === 'fornecimentos') {
    S.page = 'fornecimentos';
    if (q.get('f')) S.sup.sel = q.get('f');
    if (q.get('a')) S.sup.filter = q.get('a');
    history.replaceState(null, '', location.pathname);
  }
})();
renderAll();
if (document.readyState === 'complete') GTCarregar.pronto(); else addEventListener('load', () => GTCarregar.pronto());   // tira o ecrã de carregamento
if (S.mode === 'perto') setTimeout(() => GTMap.fit(), 50);
