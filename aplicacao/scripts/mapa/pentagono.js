/* GeoTransit · Ecrã inicial: símbolo do Pentágono Urbano, fundo do Minho e animação ao escolher uma região.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// ======================= pentágono e animação =======================
const PS = 440 / 509;
const CITY = { braga: [261, 9, 'translate(-50%,-150%)'], guimaraes: [498, 183, 'translate(18px,-50%)'], famalicao: [400, 489, 'translate(14px,6px)'], barcelos: [101, 497, 'translate(calc(-100% - 14px),6px)'], viana: [9, 206, 'translate(calc(-100% - 18px),-50%)'] };
(function buildPentagon() {
  const p = $('#pent');
  for (const [id, [x, y, tr]] of Object.entries(CITY)) {
    const name = D.regions.find(r => r.id === id).name;
    p.insertAdjacentHTML('beforeend', `<button class="dot" data-pregion="${id}" aria-label="${esc(name)}" style="left:${x * PS - 9}px;top:${y * PS - 9}px"></button><button class="city" data-pregion="${id}" style="left:${x * PS}px;top:${y * PS}px;transform:${tr}">${esc(name)}</button>`);
  }
  p.addEventListener('click', e => { const b = e.target.closest('[data-pregion]'); if (b && S.view === 'pentagon') chooseRegion(b.dataset.pregion); });
})();
function fitPentagon() {               // o pentágono cabe sempre no espaço do mapa
  const st = $('#stage'); const h = st.clientHeight, w = st.clientWidth; if (!h || !w) return;
  const mob = w < 600;   // no telemóvel o pentágono encolhe mais para caber inteiro
  $('#pent').style.zoom = (mob ? Math.max(0.3, Math.min(0.85, (h - 190) / 570, (w - 24) / 590)) : Math.max(0.35, Math.min(0.8, (h - 110) / 560, (w - 80) / 860))).toFixed(3);
}
// fundo do pentágono: o Minho (mapa do OpenStreetMap em cinzento claro, para não competir com as cinco cidades)
let bgMap = null;
function pentBackground() {
  if (typeof L === 'undefined') return;
  if (bgMap) { bgMap.invalidateSize({ animate: false }); bgMap.fitBounds([[41.36, -8.92], [41.80, -8.22]], { animate: false }); return; }   // volta a ajustar ao tamanho atual (ex.: telemóvel)
  const el = $('#pentbg'); if (!el.clientHeight) return;
  bgMap = L.map(el, { zoomControl: false, attributionControl: false, dragging: false, scrollWheelZoom: false, doubleClickZoom: false, boxZoom: false, keyboard: false, touchZoom: false, zoomSnap: 0 });
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19 }).addTo(bgMap);
  bgMap.fitBounds([[41.36, -8.92], [41.80, -8.22]]);   // Viana do Castelo, Barcelos, Braga, Famalicão e Guimarães
}
window.addEventListener('resize', () => { if (bgMap) { bgMap.invalidateSize({ animate: false }); bgMap.fitBounds([[41.36, -8.92], [41.80, -8.22]], { animate: false }); } });
setTimeout(pentBackground, 0);
window.addEventListener('resize', fitPentagon);
setTimeout(fitPentagon, 0);
function chooseRegion(id) {            // UC01 passo 1
  const stage = $('#stage');
  if (S.view === 'map' && S.region === id && S.mode === 'regiao') { resetMap(); S.enter = true; renderMapPage(); return; }   // voltar a carregar desseleciona
  if (S.view === 'pentagon') {
    const [x, y] = CITY[id]; const p = $('#pent');
    p.style.transformOrigin = `${x * PS}px ${y * PS}px`;
    p.style.transform = 'translate(-50%,-46%) scale(5)';
    const pr = p.getBoundingClientRect(), sr = stage.getBoundingClientRect();
    $('#mapwrap').style.transformOrigin = `${pr.left - sr.left + x * PS}px ${pr.top - sr.top + y * PS}px`;
    stage.classList.add('zooming'); stage.classList.remove('pentagon');
    setTimeout(() => { stage.classList.remove('zooming'); }, 750);
  }
  Object.assign(S, { view: 'map', region: id, stop: null, veh: null, mode: 'regiao', selRoute: null, regionData: null }); S.perto.region = id;
  loadRegion();
}
async function loadRegion() {
  renderMapPage();
  S.regionData = await consulta.regiao(S.region);            // UC01 passo 2
  S.enter = true; renderMapPage(); GTMap.fit();
}
