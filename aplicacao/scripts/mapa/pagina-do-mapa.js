/* GeoTransit · Página do mapa: o que se desenha no mapa e o painel lateral (separadores Região / Destino / Perto de mim).
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// ======================= página do mapa =======================
const regionRouteIds = () => (S.regionData && S.regionData.routes || []).map(r => r.id);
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
function renderMapPage() {
  const stage = $('#stage');
  if (GT.real) { const g = mapRegion(), G = g && RG(g); if (G && G.hasData && !G.loaded) GT.loadRegion(g).then(() => { renderMapPage(); GTMap.fit(); }).catch(() => {}); }   // dados reais: a região vem do servidor
  if (S.view === 'pentagon' && S.mode === 'regiao') { stage.classList.add('pentagon'); setTimeout(pentBackground, 0); }
  const chips = [];
  if (S.view === 'pentagon' && S.mode === 'regiao') chips.push('<span class="mchip dark">Toda a região</span>');
  else if (S.mode === 'regiao' && S.region) {
    chips.push(`<span class="mchip dark">Região: ${esc(D.regions.find(r => r.id === S.region).name)}</span>`);
    if (S.themes.paragens) chips.push('<span class="mchip">Tema: Paragens</span>');
    if (S.stop) chips.push(`<span class="mchip">Paragem: ${esc(stopsById[S.stop].name)}</span>`);
  } else if (S.mode === 'destino') chips.push(`<span class="mchip dark">Destino${S.dest.res && S.dest.res.place ? ': ' + esc(S.dest.res.place.name) : ''}</span>${S.dest.res && S.dest.res.region ? `<span class="mchip">${esc(regName(S.dest.res.region))}</span>` : ''}<span class="mchip">Sem transbordos</span>`);
  else if (S.mode === 'perto') chips.push(`<span class="mchip dark">Perto de mim</span><span class="mchip">${esc(regName(S.perto.region))}</span>` + (S.perto.phase === 'marking' ? '<span class="maphint">Clique no mapa para marcar o ponto de partida</span>' : ''));
  if (S.vehOn) chips.push('<span class="mchip dark">Veículos</span>');
  $('#mapchips').innerHTML = chips.join('');
  { const g = mapRegion(); const imp = g ? consulta.importacao(g) : null;
    $('#attrib').textContent = '© contribuidores do OpenStreetMap' +  (imp ? ` · importação do MAP de ${imp.last}` + (imp.state === 'sem ligação' ? ' (última versão válida: a API do MAP não respondeu)' : '') : ''); }
  if (S.vehOn) { $('.live') || stage.insertAdjacentHTML('beforeend', '<p class="live">Atualiza sozinho</p>'); } else { const l = $('.live'); l && l.remove(); }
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
  return `<div class="seg tabs3" role="tablist" aria-label="Modo de pesquisa">${t.map(([k, l]) => `<button role="tab" data-mode="${k}" aria-selected="${S.mode === k}">${l}</button>`).join('')}</div>`;
}
function regionChips() {
  return `<div class="chips">${D.regions.map(r => `<button class="chip" data-region="${r.id}" aria-pressed="${S.region === r.id && S.view === 'map'}">${esc(r.name)}</button>`).join('')}</div>`;
}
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
