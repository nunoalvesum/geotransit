/* GeoTransit · Arranque: ajustes para o telemóvel e primeiro desenho da aplicação.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// telemóvel: quando o painel muda de altura, o mapa reajusta-se ao novo espaço sem mexer no que se
// está a ver (o painel sobe ou desce por cima, como uma folha); se a paragem escolhida ficar tapada, o mapa desliza até ela.
// Só volta a enquadrar a região se a vista ainda é a automática (ninguém mexeu no mapa): antes enquadrava sempre, e tocar numa
// paragem (o painel muda) afastava o mapa para a região toda
if (window.ResizeObserver) { let rt; new ResizeObserver(() => { if (innerWidth > 760 || S.view !== 'map' || document.body.classList.contains('nomap')) return; clearTimeout(rt); rt = setTimeout(() => { if (typeof folha !== 'undefined' && (document.body.classList.contains('folha-a-arrastar') || Date.now() - (folha.mexidaEm || 0) < 4000)) return;   /* 15/12: foi a pessoa a arrastar a folha: o mapa fica como estava (mapa.js mantém o centro e o zoom), sem voltar a enquadrar (era o «zoom out sozinho») */
    if (S.mode === 'regiao' && S.region && !S.stop) { const v = GTMap.vistaAtual && GTMap.vistaAtual(); if (v) { GTMap.porVista(v); return; } }   /* telemóvel, região: o painel mudou de altura — o mapa fica com o mesmo centro e zoom (enquadrar outra vez fazia o mapa piscar) */
    GTMap.resize(true); if (GTMap.vistaAuto()) GTMap.fit(); else { const p = S.stop && stopsById[S.stop]; if (p && p.geo) GTMap.mostrar(p.geo); } }, 120); }).observe($('#stage')); }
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
