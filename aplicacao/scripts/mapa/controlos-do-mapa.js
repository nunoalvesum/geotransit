/* GeoTransit · Controlos a flutuar sobre o mapa: zoom, esconder linhas, fechar a barra lateral, Geográfico / Esquema 45°.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// controlos do mapa
// esconder/mostrar as linhas das rotas (para ver melhor paragens, carregadores ou estacionamento)
function linesBtn() { const b = $('#linesbtn'); b.setAttribute('aria-pressed', !!S.hideLines); b.textContent = S.hideLines ? 'Mostrar linhas' : 'Esconder linhas'; }
function drawLinesIn() {               // as linhas desenham-se do início ao fim; números e terminais aparecem a seguir
  const paths = [...document.querySelectorAll('#mapwrap path.gt-route')];
  paths.forEach(e => { const L = e.getTotalLength ? e.getTotalLength() : 0; if (!L) return; e.style.transition = 'none'; e.style.strokeDasharray = L; e.style.strokeDashoffset = L; });
  document.querySelectorAll('#mapwrap .gt-deco').forEach(e => { e.style.transition = 'none'; e.style.opacity = 0; });
  requestAnimationFrame(() => requestAnimationFrame(() => {
    paths.forEach(e => { e.style.transition = 'stroke-dashoffset 1.6s cubic-bezier(.4,0,.2,1)'; e.style.strokeDashoffset = 0; });
    document.querySelectorAll('#mapwrap .gt-deco').forEach(e => { e.style.transition = 'opacity .4s 1.3s'; e.style.opacity = ''; });
    setTimeout(() => paths.forEach(e => { e.style.strokeDasharray = ''; e.style.strokeDashoffset = ''; e.style.transition = ''; }), 1750);
  }));
}
$('#linesbtn').onclick = () => {
  if (S.hideLines) { S.hideLines = false; linesBtn(); renderMapPage(); drawLinesIn(); return; }
  // as linhas recolhem pelo caminho inverso (do fim para o início) até desaparecerem
  document.querySelectorAll('#mapwrap .gt-deco').forEach(e => e.classList.add('gt-fade'));
  document.querySelectorAll('#mapwrap path.gt-route').forEach(e => { const L = e.getTotalLength ? e.getTotalLength() : 0; if (!L) return; e.style.transition = 'none'; e.style.strokeDasharray = L; e.style.strokeDashoffset = 0; e.getBoundingClientRect(); e.style.transition = 'stroke-dashoffset 1.4s cubic-bezier(.4,0,.2,1)'; e.style.strokeDashoffset = L; });
  S.hideLines = true; linesBtn(); setTimeout(renderMapPage, 1430);
};
// fechar/abrir a barra lateral
$('#sidetoggle').onclick = () => { const c = document.body.classList.toggle('sideclosed'); const b = $('#sidetoggle'); b.setAttribute('aria-expanded', !c); b.setAttribute('aria-label', c ? 'Abrir a barra lateral' : 'Fechar a barra lateral'); b.textContent = c ? '‹' : '›';
  const t0 = performance.now(); (function step() { GTMap.resize(); fitPentagon(); if (bgMap) bgMap.invalidateSize({ animate: false }); if (performance.now() - t0 < 450) requestAnimationFrame(step); else window.dispatchEvent(new Event('resize')); })(); };   // o mapa acompanha a animação
$('#zin').onclick = () => GTMap.zoomIn(); $('#zout').onclick = () => GTMap.zoomOut();
$('#zfit').onclick = () => GTMap.fit();
$('#zme').onclick = () => { S.mode = 'perto'; S.vehOn = false; S.perto.region = S.region || S.perto.region; $('#stage').classList.remove('pentagon'); renderMapPage(); GTMap.fit(); };
$('#styleseg').addEventListener('click', e => { const b = e.target.closest('button'); if (!b) return; document.querySelectorAll('#styleseg button').forEach(x => x.setAttribute('aria-pressed', x === b)); GTMap.setMode(b.dataset.style); setTimeout(() => GTMap.fit(), 120); });
