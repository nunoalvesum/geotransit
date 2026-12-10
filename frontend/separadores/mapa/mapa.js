/* GeoTransit · Página do Mapa: pentágono inicial, desenho da página e do painel lateral, eventos do painel e controlos sobre o mapa.
   Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html.
   4SRS: página que aloja as interfaces de UC01 {0a.1.1.i} {0a.1.4.i}, UC02 {0a.2.1.i} e UC03 {0a.3.1.i}. */

// ======================= pentágono e animação =======================
const PS = 440 / 509;
const CITY = { braga: [261, 9, 'translate(-50%,-150%)'], guimaraes: [498, 183, 'translate(18px,-50%)'], famalicao: [400, 489, 'translate(14px,6px)'], barcelos: [101, 497, 'translate(calc(-100% - 14px),6px)'], viana: [9, 206, 'translate(calc(-100% - 18px),-50%)'] };
(function buildPentagon() {
  const p = $('#pent');
  for (const [id, [x, y, tr]] of Object.entries(CITY)) {
    const name = D.regions.find(r => r.id === id).name;
    p.insertAdjacentHTML('beforeend', modelo('mapa/buildPentagon-1', { id, name, tr, x, y }));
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
// UC01 passo 1 · {0a.1.1.i} pesquisa no mapa (região): escolher a região no pentágono.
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

// ======================= página do mapa =======================
const regionRouteIds = () => regionRoutesShown().map(r => r.id);
function mapRegion() {
  if (S.mode === 'regiao') return S.region;
  if (S.mode === 'destino') return S.dest.res && S.dest.res.region || null;
  return S.perto.region;
}
function mapRoutes() {
  if (S.mode === 'regiao') return regionRouteIds();
  const g = mapRegion(); const ids = g ? D.routes.filter(r => r.region === g || (r.regions || []).includes(g)).map(r => r.id) : [];
  const extra = S.mode === 'destino' && S.dest.res && S.dest.res.routes ? S.dest.res.routes.map(r => r.id) : S.mode === 'perto' && S.perto.res && S.perto.res.route ? [S.perto.res.route.id] : [];
  return [...new Set([...ids, ...extra])];
}
function filteredRouteIds() {        // "rotas filtradas" (UC02)
  if (S.mode === 'destino' && S.dest.res && S.dest.res.routes.length) return S.dest.res.routes.map(r => r.id);
  if (S.mode === 'perto' && S.perto.res && S.perto.res.route) return [S.perto.res.route.id];
  return mapRoutes();
}
// carregadores e estacionamento a menos de 300 m (~4 min a pé) de alguma paragem da linha
const PERTO_DA_LINHA_M = 300, pertoCache = new Map();
function pertoDaLinha(routeId, pontos) {
  if (!pontos || !pontos.length) return pontos || [];
  const k = routeId + '|' + pontos.length + '|' + (pontos[0].name || ''); if (pertoCache.has(k)) return pertoCache.get(k);
  const ps = D.stops.filter(s => s.routes.includes(routeId) && s.geo).map(s => s.geo);
  const m = (a, b) => Math.hypot((a[0] - b[0]) * 110540, (a[1] - b[1]) * 111320 * Math.cos(a[0] * Math.PI / 180));
  const r = pontos.filter(p => p.geo && ps.some(s => m(s, p.geo) <= PERTO_DA_LINHA_M));
  pertoCache.set(k, r); return r;
}
// Aloja as interfaces do mapa: UC01 {0a.1.1.i}, {0a.1.4.i} · UC02 {0a.2.1.i} · UC03 {0a.3.1.i}.
function renderMapPage() {
  const stage = $('#stage');
  if (GT.real) { const g = mapRegion(), G = g && RG(g); if (G && G.hasData && !G.loaded) GT.loadRegion(g).then(() => { renderMapPage(); GTMap.fit(); }).catch(() => {}); }   // dados reais: a região vem do servidor
  if (S.view === 'pentagon' && S.mode === 'regiao') { stage.classList.add('pentagon'); setTimeout(pentBackground, 0); }
  const chips = [];
  if (S.view === 'pentagon' && S.mode === 'regiao') chips.push(modelo('mapa/renderMapPage-1'));
  else if (S.mode === 'regiao' && S.region) {
    chips.push(modelo('mapa/renderMapPage-2'));
    if (S.themes.paragens) chips.push(modelo('mapa/renderMapPage-3'));
    if (S.stop) chips.push(modelo('mapa/renderMapPage-4'));
  } else if (S.mode === 'destino') chips.push(modelo('mapa/renderMapPage-5'));
  else if (S.mode === 'perto') chips.push(modelo('mapa/renderMapPage-6') + (S.perto.phase === 'marking' ? modelo('mapa/renderMapPage-7') : ''));
  if (S.vehOn) chips.push(modelo('mapa/renderMapPage-8'));
  $('#mapchips').innerHTML = chips.join('');
  { const g = mapRegion(); const imp = g ? consulta.importacao(g) : null;
    $('#attrib').textContent = '© contribuidores do OpenStreetMap' +  (imp ? ` · importação do MAP de ${imp.last}` + (imp.state === 'sem ligação' ? ' (última versão válida: a API do MAP não respondeu)' : '') : ''); }
  if (S.vehOn) { $('.live') || stage.insertAdjacentHTML('beforeend', modelo('mapa/renderMapPage-9')); } else { const l = $('.live'); l && l.remove(); }
  // mapa
  const G = mapRegion() ? RG(mapRegion()) : null;
  const o = { region: S.view === 'pentagon' && S.mode === 'regiao' ? null : G, routes: S.view === 'pentagon' && S.mode === 'regiao' ? [] : mapRoutes(), showStops: S.mode === 'regiao' && S.themes.paragens, selectedStop: S.stop,
    chargers: (S.mode === 'regiao' && S.themes.carregadores && G) ? G.chargers : (S.mode === 'destino' && S.dest.res && S.dest.res.chargers ? S.dest.res.chargers : []),
    parking: (S.mode === 'regiao' && S.themes.estacionamento && G) ? G.parking : (S.mode === 'destino' && S.dest.res && S.dest.res.parking ? S.dest.res.parking : []),
    vehicles: S.vehOn ? S.vehicles : [], selectedVehicle: S.veh, hideLines: S.hideLines, markers: {}, near: [],
    onStop: id => { if (S.vehOn) return; openStop(id); },
    onRoute: id => {                     // clicar numa linha no mapa faz o mesmo que escolhê-la na lista ao lado
      if (S.vehOn || S.mode !== 'regiao' || !regionRouteIds().includes(id)) return;
      S.stop = null; S.selRoute = S.selRoute === id ? null : id; renderMapPage();
      const b = document.querySelector(`#side [data-route="${id}"]`); if (b) b.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
    }, onVehicle: id => { S.veh = id; renderSide(); GTMap.vehicles(S.vehicles, S.veh); } };
  if (S.selRoute) o.highlight = [S.selRoute];
  if (S.mode === 'regiao' && S.selRoute && !S.stop) {   // linha escolhida: os temas mostram só o que é dessa linha
    o.stopRoute = S.selRoute;
    o.chargers = pertoDaLinha(S.selRoute, o.chargers); o.parking = pertoDaLinha(S.selRoute, o.parking);
  }
  if (S.stop) o.highlight = stopsById[S.stop].routes;
  if (S.mode === 'destino' && S.dest.res && S.dest.res.place) {
    o.markers.dest = S.dest.res.place;
    if (S.dest.res.routes.length) o.highlight = S.dest.res.routes.map(r => r.id);
    else { o.highlight = []; o.near = S.dest.res.nearest.map(n => n.stop); o.showStops = true; }
  }
  if (S.mode === 'perto') {
    if (S.perto.me) { o.markers.me = S.perto.me; o.markers.meLabel = S.perto.meLabel; }
    if (S.perto.phase === 'marking') { o.marking = true; o.onMapClick = xy => { S.perto.me = xy.map(v => Math.round(v)); S.perto.meLabel = 'Ponto de partida'; S.perto.phase = 'ready'; renderMapPage(); }; }
    const r = S.perto.res;
    if (r && r.place) o.markers.dest = r.place;
    if (r && r.route) { o.highlight = [r.route.id]; o.markers.entry = r.stop; o.markers.walk = [S.perto.me, [r.stop.x, r.stop.y]]; }
    else if (r && r.none) o.highlight = r.routes.map(x => x.id);
    else o.highlight = [];
  }
  GTMap.render(o);
  renderSide();
}

// ---------------- painel direito ----------------
function tabs() {
  const t = [['regiao', 'Região'], ['destino', 'Destino'], ['perto', 'Perto de mim']];
  return modelo('mapa/tabs-1', { t });
}
function regionChips() {
  return modelo('mapa/regionChips-1');
}
// Painel lateral: UC01 (região, destino, paragem), UC02 (veículos) e UC03 (perto de mim), conforme o modo.
function renderSide() {
  const side = $('#side'); let h = '';
  if (S.mode === 'regiao') h = S.vehOn ? sideVehicles() : S.stop ? sideStop() : sideRegion();
  else if (S.mode === 'destino') h = S.vehOn ? sideVehicles() : sideDestino();
  else h = S.vehOn ? sideVehicles() : sidePerto();
  side.innerHTML = h;
  const home = S.mode === 'regiao' && !S.region && !S.vehOn, was = side.classList.contains('home');   // separadores grandes na lista de regiões
  side.classList.toggle('home', home);
  if (home !== was && renderSide.done) { side.classList.remove('tabgrow', 'tabshrink'); void side.offsetWidth; side.classList.add(home ? 'tabgrow' : 'tabshrink'); clearTimeout(renderSide.tt); renderSide.tt = setTimeout(() => side.classList.remove('tabgrow', 'tabshrink'), 600); }
  renderSide.done = true;
  // telemóvel: separadores e regiões também a flutuar sobre o mapa (no painel ficam escondidos)
  $('#mtabs').innerHTML = tabs();
  $('#mchips').innerHTML = S.mode === 'regiao' && S.region ? regionChips() : '';
  $('#stage').classList.toggle('haschips', !!(S.mode === 'regiao' && S.region));
  if (S.enter) { S.enter = false; side.classList.remove('entering'); void side.offsetWidth; side.classList.add('entering'); clearTimeout(renderSide.t); renderSide.t = setTimeout(() => side.classList.remove('entering'), 900); }
  bindSide();
}

// ======================= eventos do painel lateral =======================
// Eventos do painel lateral: UC01 {0a.1.1.i}, {0a.1.4.i} (temas) · UC02 {0a.2.1.i} · UC03 {0a.3.1.i}.
function bindSide() {
  const side = $('#side');
  document.querySelectorAll('#side [data-mode], #mtabs [data-mode]').forEach(b => b.onclick = () => {
    if (S.mode === b.dataset.mode && !S.stop && !S.vehOn) return;   // já está selecionado: não faz nada
    S.mode = b.dataset.mode; S.stop = null; S.veh = null; S.vehOn = false; if (S.region) S.perto.region = S.region;
    if (S.mode !== 'regiao') { $('#stage').classList.remove('pentagon'); }
    else if (!S.region) { S.view = 'pentagon'; $('#pent').style.transform = ''; }
    renderMapPage(); GTMap.fit();
  });
  document.querySelectorAll('#side [data-region], #mchips [data-region]').forEach(b => b.onclick = () => chooseRegion(b.dataset.region));
  side.querySelectorAll('[data-theme]').forEach(c => c.onchange = () => {   // os símbolos do tema entram a crescer e saem a encolher
    const k = c.dataset.theme, sel = '#mapwrap .gt-' + k;
    // só se animam os que estão à vista, numa onda a partir do centro do mapa (com milhares de pontos, animar todos encravava)
    const visiveis = () => {
      const r = $('#mapwrap').getBoundingClientRect(), cx = r.left + r.width / 2, cy = r.top + r.height / 2;
      return [...document.querySelectorAll(sel)].map(e => ({ e, b: e.getBoundingClientRect() }))
        .filter(({ b }) => b.width > 0 && b.height > 0 && b.right > r.left && b.left < r.right && b.bottom > r.top && b.top < r.bottom)   // o Leaflet põe os de fora do ecrã com tamanho 0
        .map(({ e, b }) => ({ e, d: Math.hypot(b.left + b.width / 2 - cx, b.top + b.height / 2 - cy) })).sort((a, b) => a.d - b.d);
    };
    if (c.checked) {
      S.themes[k] = true; renderMapPage();
      const v = visiveis(), n = Math.max(1, v.length - 1), dur = Math.min(1000, 25 * v.length);
      v.forEach(({ e }, i) => { e.classList.add('gt-pop'); e.style.animationDelay = Math.round(i / n * dur) + 'ms'; });
      setTimeout(() => v.forEach(({ e }) => { e.classList.remove('gt-pop'); e.style.animationDelay = ''; }), dur + 500);
    } else {
      const v = visiveis().reverse(), n = Math.max(1, v.length - 1), dur = Math.min(500, 15 * v.length);
      v.forEach(({ e }, i) => { e.style.animationDelay = Math.round(i / n * dur) + 'ms'; e.classList.add('gt-unpop'); });
      setTimeout(() => { S.themes[k] = false; if (!S.themes.paragens) S.stop = null; renderMapPage(); }, dur + 260);
    }
  });
  side.querySelectorAll('[data-auth]').forEach(b => b.onclick = () => {   // liga/desliga uma autoridade na lista de rotas da região
    const all = regionAuths(S.regionData).map(a => a.id), cur = authOn(S.region) || all, id = b.dataset.auth;
    const nxt = cur.includes(id) ? cur.filter(x => x !== id) : [...cur, id];
    if (!nxt.length) return; S.authOn[S.region] = nxt.length === all.length ? null : nxt; S.selRoute = null; renderMapPage(); GTMap.fit();
  });
  side.querySelectorAll('[data-route]').forEach(b => b.onclick = () => { S.selRoute = S.selRoute === b.dataset.route ? null : b.dataset.route; renderMapPage(); });
  side.querySelectorAll('[data-day]').forEach(b => b.onclick = async () => { S.day = b.dataset.day; S.stopData = await consulta.paragem(S.stop, S.day); renderSide(); });
  side.querySelectorAll('[data-veh]').forEach(b => b.onclick = () => { S.veh = b.dataset.veh; renderSide(); GTMap.vehicles(S.vehicles, S.veh); });
  const act = {
    'veh-on': async () => { S.vehOn = true; S.veh = null; S.stop = null; await tickVehicles(); renderMapPage(); },   // UC02 passo 1
    'veh-off': () => { S.vehOn = false; S.veh = null; renderMapPage(); },
    'veh-unsel': () => { S.veh = null; renderSide(); GTMap.vehicles(S.vehicles, null); },
    'stop-back': () => { S.stop = null; renderMapPage(); },
    'loc-yes': async () => {
      if (GT.real) {                      // UC03 passo 3 com a localização verdadeira (A1: recusada ou fora da zona -> marcar no mapa)
        const p = await GT.localizar();
        if (!p || p.longe) { S.perto.phase = 'marking'; toast(p ? 'A sua posição fica fora do Pentágono Urbano: marque no mapa de onde parte.' : 'Não foi possível obter a localização: marque no mapa de onde parte.'); renderMapPage(); GTMap.fit(); return; }
        Object.assign(S.perto, { region: p.region, me: p.xy, meLabel: 'Está aqui', phase: 'ready' }); await GT.loadRegion(p.region); renderMapPage(); GTMap.fit(); return;
      } const c = stopsById[RG(S.perto.region).centerStop]; S.perto.me = [Math.round(c.x - 15), Math.round(c.y - 30)]; S.perto.meLabel = 'Está aqui'; S.perto.phase = 'ready'; renderMapPage(); GTMap.fit(); },   // UC03 passo 3
    'routes-toggle': () => { S.routesOpen = S.routesOpen === false; renderSide(); },
    'themes-toggle': () => { S.themesOpen = !S.themesOpen; renderSide(); },
    'loc-no': () => { S.perto.phase = 'marking'; renderMapPage(); },                                                       // UC03 A1
    'only-filter': () => { S.mode = 'regiao'; S.perto = { phase: 'ask', me: null, q: '', res: null, region: S.perto.region }; renderMapPage(); },
  };
  side.querySelectorAll('[data-act]').forEach(b => b.onclick = () => act[b.dataset.act]());
  const fd = side.querySelector('[data-form=dest]');
  if (fd) fd.onsubmit = async e => { e.preventDefault(); S.dest.q = fd.q.value; S.dest.res = await consulta.destino(S.dest.q); S.stop = null; renderMapPage(); GTMap.fit(); };
  const ps = side.querySelector('[data-pregsel]');
  if (ps) ps.onchange = () => { S.perto.region = ps.value; S.perto.res = null; if (GT.real) { renderMapPage(); GTMap.fit(); } else act['loc-yes'](); };
  const fp = side.querySelector('[data-form=perto]');
  if (fp) fp.onsubmit = async e => { e.preventDefault(); S.perto.q = fp.q.value; S.perto.res = await consulta.pertoDeMim(S.perto.me, S.perto.q, S.perto.region); renderMapPage(); };
}
let lastOpts = null;
function renderMapOnly() { renderMapPage(); }

// ======================= controlos do mapa =======================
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
