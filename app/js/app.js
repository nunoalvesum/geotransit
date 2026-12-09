/* GeoTransit · interface (as 10 interfaces do 4SRS). O painel direito segue os casos de uso do M2. */
(function () {
  const { D, routesById, stopsById, consulta, gestao, suporte, hhmm, dayType, authName, regName } = window.GT;
  const RG = id => D.regions.find(r => r.id === id);
  const regionAuth = id => D.authorities.find(a => a.region === id && a.published);
  const $ = s => document.querySelector(s);
  const esc = s => String(s ?? '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const badge = (r, big) => `<span class="badge" style="background:${r.color}${big ? ';font-size:26px;min-width:52px' : ''}">${esc(r.short)}</span>`;
  const vt = t => `<span class="vt ${t}" aria-hidden="true"></span>`;
  const TYPE = { observado: 'Observado', planeado: 'Planeado', simulado: 'Simulado' };
  function toast(msg) { const t = document.createElement('div'); t.className = 'toast'; t.textContent = msg; document.body.appendChild(t); setTimeout(() => t.remove(), 2600); }

  const S = {
    page: 'mapa', lang: 'pt', view: 'pentagon', region: null, regionData: null, mode: 'regiao',
    themes: { paragens: false, carregadores: false, estacionamento: false }, stop: null, stopData: null, day: dayType(),
    vehOn: false, veh: null, vehicles: [], selRoute: null,
    dest: { q: '', res: null },
    perto: { phase: 'ask', me: null, meLabel: null, q: '', res: null, region: 'braga' },
    wiz: { step: 1, kind: 'Gateway', authorityId: 'braga', url: '', secret: '', format: 'GTFS-Realtime (a confirmar)', simulated: false, datasets: true, test: null, testing: false, active: null },
    sup: { filter: 'todas', sel: null, retest: null, list: [] },
    help: { open: false, sent: null, errors: {}, form: { modelo: 'Reportar um problema', texto: '', email: '', nome: '' }, topic: null },
  };

  // ======================= navegação =======================
  $('#nav').addEventListener('click', e => { const b = e.target.closest('button'); if (b) go(b.dataset.page); });
  $('#home').addEventListener('click', () => { resetMap(); go('mapa'); });
  $('#lang').addEventListener('click', e => { const b = e.target.closest('button'); if (!b) return; S.lang = b.dataset.lang; document.documentElement.lang = S.lang === 'en' ? 'en' : 'pt-PT'; window.GTi18n && GTi18n.set(S.lang); renderAll(); });
  function go(p) { S.page = p; renderAll(); window.scrollTo(0, 0); }
  function resetMap() { Object.assign(S, { view: 'pentagon', region: null, regionData: null, mode: 'regiao', stop: null, vehOn: false, veh: null, selRoute: null }); S.themes = { paragens: false, carregadores: false, estacionamento: false }; $('#stage').classList.add('pentagon'); $('#stage').classList.remove('zooming'); $('#pent').style.transform = ''; fitPentagon(); pentBackground(); }

  const T = {
    pt: { mapa: 'Mapa', fontes: 'Fontes de dados', fornecimentos: 'Fornecimentos', ajuda: 'Ajuda' },
    en: { mapa: 'Map', fontes: 'Data sources', fornecimentos: 'Supplies', ajuda: 'Help' },
  };
  function renderAll() {
    document.querySelectorAll('#nav button').forEach(b => { b.setAttribute('aria-pressed', b.dataset.page === S.page); (b.querySelector('.navtxt') || b).textContent = T[S.lang][b.dataset.page]; });
    document.querySelectorAll('#lang button').forEach(b => b.setAttribute('aria-pressed', b.dataset.lang === S.lang));
    const isMap = S.page === 'mapa';
    document.body.classList.toggle('nomap', !isMap); $('#mapapp').style.display = isMap ? '' : 'none'; $('#pageapp').style.display = isMap ? 'none' : '';
    if (isMap) { renderMapPage(); fitPentagon(); } else ({ fontes: renderFontes, fornecimentos: renderFornecimentos, ajuda: renderAjuda })[S.page]();
  }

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

  // ======================= página do mapa =======================
  const regionRouteIds = () => (S.regionData && S.regionData.routes || []).map(r => r.id);
  function mapRegion() {
    if (S.mode === 'regiao') return S.region;
    if (S.mode === 'destino') return S.dest.res && S.dest.res.region || null;
    return S.perto.region;
  }
  function mapRoutes() {
    if (S.mode === 'regiao') return regionRouteIds();
    const g = mapRegion(); return g ? D.routes.filter(r => r.region === g).map(r => r.id) : [];
  }
  function filteredRouteIds() {        // "rotas filtradas" (UC02)
    if (S.mode === 'destino' && S.dest.res && S.dest.res.routes.length) return S.dest.res.routes.map(r => r.id);
    if (S.mode === 'perto' && S.perto.res && S.perto.res.route) return [S.perto.res.route.id];
    return mapRoutes();
  }
  function renderMapPage() {
    const stage = $('#stage');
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
      onStop: id => { if (S.vehOn) return; openStop(id); }, onVehicle: id => { S.veh = id; renderSide(); GTMap.vehicles(S.vehicles, S.veh); } };
    if (S.selRoute) o.highlight = [S.selRoute];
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
  // UC01 — passos 1 a 3 (+A3, A4)
  function sideRegion() {
    let h = `<div class="sec">${tabs()}${regionChips()}</div>`;
    if (!S.region) {                     // lista das regiões, como a lista de rotas
      const REGC = { braga: ['#0f6b3f', 'BRG'], viana: ['#006a87', 'VCT'], guimaraes: ['#f5ad00', 'GMR'], barcelos: ['#dc0a14', 'BCL'], famalicao: ['#424848', 'VNF'] };   // cores dos vértices do símbolo (Famalicão fica a cinzento para não repetir o amarelo)
      const rows = D.regions.map(g => { const n = D.routes.filter(r => r.region === g.id).length; const a = regionAuth(g.id); const [col, ab] = REGC[g.id] || ['#1b2026', g.name.slice(0, 3).toUpperCase()];
        return `<li class="routerow regrow" style="--rc:${col};--rt:${col === '#f5ad00' ? '#1b2026' : '#fffefb'}"><button class="rowbtn" data-region="${g.id}"><span class="badge regbadge">${ab}</span><span class="grow"><b style="font-weight:600">${esc(g.name)}</b><br><span class="muted">${n} rotas${a && a.name !== g.name ? ' · ' + esc(a.name) : ''}</span></span><span class="chev" aria-hidden="true">›</span></button></li>`; }).join('');
      return `<div class="sec">${tabs()}</div><div class="sec fill"><h2 class="lbl">Regiões</h2><ul class="list reglist">${rows}</ul></div>`;
    }
    const rd = S.regionData;
    if (!rd) return h + `<div class="sec"><p class="muted">A carregar…</p></div>`;
    if (rd.noData) return h + `<div class="sec" style="border:0"><h2 class="lbl">Rotas de ${esc(rd.region.name)}</h2><div class="note info"><b>Sem dados publicados.</b> Esta região ainda não tem dados publicados.</div></div>`;
    const rows = rd.routes.map(r => `<li class="routerow${S.selRoute === r.id ? ' on' : ''}"><button class="rowbtn" data-route="${r.id}" aria-pressed="${S.selRoute === r.id}">${badge(r)}<span class="grow"><b style="font-weight:600">${esc(r.name)}</b><br><span class="muted">${esc(authName(r.authority))}</span></span><span class="time">${r.timetable ? (r.next || '—') : '<span class="muted">Sem horários publicados</span>'}</span></button></li>`).join('');
    const a3 = rd.authorities.filter(a => !a.published).map(a => `<li><span class="badge" style="background:none;border:1.5px dashed var(--muted);color:var(--muted)">—</span><span class="grow"><b style="font-weight:600">${esc(a.name)}</b><br><span class="muted">Sem dados publicados</span></span></li>`).join('');
    const G = RG(S.region), au = regionAuth(S.region);
    const TH = { paragens: 'Paragens', carregadores: 'Carregadores', estacionamento: 'Estacionamento' };
    const empty = { paragens: false, carregadores: !G.chargers.length, estacionamento: !G.parking.length };
    const theme = k => `<label class="chk"><input type="checkbox" data-theme="${k}" ${S.themes[k] ? 'checked' : ''}><span><b style="font-weight:600">${TH[k]}</b></span></label>`;
    const warn = Object.keys(TH).filter(k => empty[k] && S.themes[k]).map(k => `<span class="err" style="color:#5c3700">⚠ ${TH[k]}: sem dados deste tema nesta região</span>`).join('');
    h += `<div class="sec fill routesec ${S.routesOpen === false ? 'closed' : ''}"><div class="row between"><h2 class="lbl">Rotas de ${esc(rd.region.name)} · próxima partida</h2><span class="muted">${rd.routes.length} rotas<button class="routetoggle" data-act="routes-toggle" aria-expanded="${S.routesOpen !== false}" aria-label="Mostrar ou esconder as rotas"><span class="tchev" aria-hidden="true">▾</span></button></span></div><ul class="list">${rows}${a3}</ul></div>`;
    const nOn = Object.values(S.themes).filter(Boolean).length;
    h += `<div class="sec themes ${S.themesOpen ? 'open' : ''}"><h2 class="lbl themehead"><button class="themetoggle" data-act="themes-toggle" aria-expanded="${!!S.themesOpen}"><span>Temas do MAP nesta região${nOn ? ` · ${nOn}` : ''}</span><span class="tchev" aria-hidden="true">▾</span></button><span class="themetitle">Temas do MAP nesta região</span></h2><div class="themerow">${theme('paragens')}${theme('carregadores')}${theme('estacionamento')}</div>${warn}<p class="muted">${esc(au.name)} · licença: ${esc(au.license)}</p>${S.themes.paragens ? '<p class="muted">Escolha uma paragem no mapa para ver os horários.</p>' : ''}</div>`;
    h += `<div class="sec grow"><button class="btn" data-act="veh-on">Ver veículos</button></div>`;
    return h;
  }
  // UC01 passo 4 (+A5)
  async function openStop(id) { S.stop = id; S.stopData = null; renderMapPage(); S.stopData = await consulta.paragem(id, S.day); renderSide(); }
  function sideStop() {
    const s = stopsById[S.stop]; const d = S.stopData;
    let h = `<div class="sec"><button class="btn light small" data-act="stop-back" style="align-self:flex-start">← Paragens de ${esc(regName(s.region))}</button></div>`;
    h += `<div class="sec"><span class="lbl" style="color:var(--muted)">Paragem</span><h1 class="h1">${esc(s.name)}</h1><div class="row" style="flex-wrap:wrap;gap:6px">${s.routes.map(id => badge(routesById[id])).join('')}</div></div>`;
    const days = [['uteis', 'Dias úteis'], ['sabados', 'Sábados'], ['domingos', 'Domingos']];
    h += `<div class="sec" style="border:0"><div class="seg tabs3" role="tablist" aria-label="Dia">${days.map(([k, l]) => `<button role="tab" data-day="${k}" aria-selected="${S.day === k}">${l}</button>`).join('')}</div>`;
    if (!d) return h + '<p class="muted">A carregar…</p></div>';
    const today = S.day === dayType();
    h += `<table class="t"><caption class="lbl" style="text-align:left;padding-bottom:6px">${today ? 'Próximas partidas' : 'Primeiras partidas'}</caption><thead><tr><th>Linha</th><th>Sentido</th><th style="text-align:right">Horas</th></tr></thead><tbody>`;
    for (const row of d.rows) {
      const t = row.times === null ? '<span class="muted">Sem horários publicados</span>' : row.times.length ? `<span class="time">${row.times.join(' · ')}</span>` : '<span class="muted">Sem mais partidas hoje</span>';
      h += `<tr><td>${badge(row.route)}</td><td>${esc(row.headsign)}</td><td style="text-align:right">${t}</td></tr>`;
    }
    h += '</tbody></table>';
    if (d.rows.some(r => r.times === null)) h += '<p class="muted">Sem horários publicados: mostram-se só as paragens e o itinerário dessa linha.</p>';
    h += `</div><div class="sec grow"><p class="muted">Fonte: ${esc(regionAuth(s.region).name)}, dados importados do MAP · licença ${esc(regionAuth(s.region).license)}</p></div>`;
    return h;
  }
  // UC01 A1 / A2
  function sideDestino() {
    const r = S.dest.res;
    let h = `<div class="sec">${tabs()}<form class="row" data-form="dest" style="align-items:flex-end"><label class="f" style="flex:1">Destino (paragem, localidade ou ponto de interesse)<input type="text" name="q" list="lugares" value="${esc(S.dest.q)}" placeholder="Ex.: Hospital de Braga" autocomplete="off"></label><button class="btn" style="width:auto">Procurar</button></form><datalist id="lugares">${consulta.lugares().map(n => `<option value="${esc(n)}">`).join('')}</datalist></div>`;
    if (!r) return h + '<div class="sec" style="border:0"><p class="muted">Experimente «Hospital de Braga», «Termas Romanas» ou «Câmara Municipal (Guimarães)». Pode procurar em qualquer das cinco regiões.</p></div>';
    if (r.notFound) return h + '<div class="sec" style="border:0"><div class="note info">Não encontrámos esse destino. Escreva o nome de uma paragem, localidade ou ponto de interesse.</div></div>';
    if (r.routes.length) {
      h += `<div class="sec"><h2 class="lbl">Rotas que passam no destino</h2><ul class="list">${r.routes.map(x => `<li>${badge(x)}<span class="grow"><b style="font-weight:600">${esc(x.name)}</b><br><span class="muted">${esc(authName(x.authority))} · paragem ${esc(x.stopName)}</span></span><span class="time">${x.timetable ? (x.next || '—') : '<span class="muted">Sem horários</span>'}</span></li>`).join('')}</ul><p class="muted">Só rotas diretas, sem transbordos.</p></div>`;
      h += `<div class="sec"><h2 class="lbl">Temas perto do destino</h2><p style="margin:0">Carregadores · ${r.chargers.length ? r.chargers.length + ' perto' : 'nenhum perto'}</p><p style="margin:0">Estacionamento · ${r.parking.length ? r.parking.length + ' perto' : RG(r.region).parking.length ? 'nenhum perto' : '<span class="muted">Sem dados deste tema nesta região</span>'}</p></div>`;
      h += '<div class="sec grow"><button class="btn" data-act="veh-on">Ver veículos</button></div>';
    } else {
      h += `<div class="sec" style="border:0"><div class="note warn"><b>Nenhuma rota passa neste destino.</b> Estas são as paragens mais próximas com rotas.</div><ul class="list">${r.nearest.map(n => `<li><span class="grow"><b style="font-weight:600">${esc(n.stop.name)}</b><br><span class="muted">${n.meters} m do destino</span></span><span class="row" style="gap:4px">${n.routes.map(x => badge(x)).join('')}</span></li>`).join('')}</ul></div>`;
    }
    return h;
  }
  // UC03 (+A1, A2)
  function sidePerto() {
    const P = S.perto; let h = `<div class="sec">${tabs()}</div>`;
    if (P.phase === 'ask') {
      return h + `<div class="sec" style="border:0"><div class="card strong"><b style="font-family:var(--display);font-size:22px">Usar a sua localização?</b><p style="margin:0">Para encontrar a paragem mais próxima de si, o GeoTransit precisa da localização do dispositivo.</p><p class="muted">A localização só é usada nesta consulta e não fica guardada.</p><div style="display:grid;grid-template-columns:1fr 1fr;gap:8px"><button class="btn" data-act="loc-yes">Autorizar</button><button class="btn light" data-act="loc-no">Recusar</button></div></div></div>`;
    }
    if (P.phase === 'marking') {
      return h + `<div class="sec" style="border:0"><div class="note info">Localização recusada. <b>Clique no mapa para marcar de onde parte</b>, ou use só o filtro por região e por destino.</div><button class="btn light" data-act="only-filter">Usar só região e destino</button></div>`;
    }
    h += `<div class="sec"><label class="f">Região da demonstração<select data-pregsel>${D.regions.map(g => `<option value="${g.id}" ${g.id === P.region ? 'selected' : ''}>${esc(g.name)}</option>`).join('')}</select></label><p class="muted">${P.meLabel === 'Ponto de partida' ? 'Ponto de partida marcado no mapa.' : `Posição de demonstração (centro de ${esc(regName(P.region))}).`}</p><form class="row" data-form="perto" style="align-items:flex-end"><label class="f" style="flex:1">Para onde vai?<input type="text" name="q" list="lugares" value="${esc(P.q)}" placeholder="Ex.: Hospital de Braga" autocomplete="off"></label><button class="btn" style="width:auto">Procurar</button></form><datalist id="lugares">${consulta.lugares(P.region).map(n => `<option value="${esc(n)}">`).join('')}</datalist></div>`;
    const r = P.res;
    if (r && r.notFound) h += '<div class="sec"><div class="note info">Não encontrámos esse destino.</div></div>';
    else if (r && r.none) h += `<div class="sec"><div class="note warn"><b>Não há rota direta daqui para o destino.</b> O GeoTransit não calcula transbordos. Estas são as rotas que servem o destino.</div><ul class="list">${r.routes.map(x => `<li>${badge(x)}<span class="grow"><b style="font-weight:600">${esc(x.name)}</b></span></li>`).join('') || '<li class="muted">Nenhuma rota serve este destino.</li>'}</ul></div>`;
    else if (r && r.route) h += `<div class="sec"><span class="lbl" style="color:var(--muted)">Entre aqui</span><h1 class="h1" style="font-size:34px">${esc(r.stop.name)}</h1><div class="row" style="flex-wrap:wrap;gap:14px">${badge(r.route)}<span>sentido <b>${esc(r.headsign)}</b></span></div><div class="row" style="gap:18px;flex-wrap:wrap"><span><b>${r.meters} m</b> a pé</span><span>Próxima partida <b style="font-family:var(--display);font-size:24px">${r.next || (r.route.timetable ? '—' : 'sem horários')}</b></span></div><p class="muted">Rota direta. A paragem fica antes do destino (${esc(r.destStop.name)}) e no sentido da rota.</p></div><div class="sec"><button class="btn" data-act="veh-on">Ver o autocarro</button></div>`;
    h += '<div class="sec grow"><p class="muted">A localização só é usada nesta consulta e não fica guardada.</p></div>';
    return h;
  }
  // UC02 (+A1, A2)
  function sideVehicles() {
    const vs = S.vehicles; const sel = vs.find(v => v.id === S.veh);
    let h = `<div class="sec"><div class="row between"><h2 class="lbl">Veículos · ${vs.length}</h2><button class="btn light small" data-act="veh-off">Esconder veículos</button></div></div>`;
    if (sel) {
      const r = routesById[sel.route];
      h += `<div class="sec"><button class="btn light small" data-act="veh-unsel" style="align-self:flex-start">← Todos os veículos</button><span class="lbl" style="color:var(--muted)">Veículo escolhido</span><div class="row">${badge(r, true)}<h1 class="h1" style="font-size:26px">${esc(r.name)}</h1></div>
        <dl class="kv"><dt>Linha</dt><dd><b>${esc(r.short)}</b> · sentido ${esc(sel.headsign)}</dd><dt>Próxima paragem</dt><dd>${esc(sel.nextStop)}</dd>
        ${sel.type === 'observado' ? `<dt>Atraso</dt><dd><b>${sel.delay > 0 ? '+' + sel.delay + ' min' : sel.delay < 0 ? sel.delay + ' min (adiantado)' : 'a horas'}</b></dd>` : ''}
        <dt>Tipo de dado</dt><dd class="row" style="gap:8px">${vt(sel.type)}${TYPE[sel.type]}</dd><dt>Última atualização</dt><dd>${sel.updated ? sel.updated.toLocaleTimeString('pt-PT') : 'posição calculada a partir do horário'}</dd></dl>
        ${sel.type === 'planeado' ? '<div class="note warn"><b>Planeado.</b> Sem dados dinâmicos para este veículo: a posição vem do horário. É uma estimativa.</div>' : '<p class="muted">O atraso só aparece quando há dados observados.</p>'}</div>`;
      return h;
    }
    if (!vs.length) {
      const rows = filteredRouteIds().map(id => routesById[id]);
      return h + `<div class="sec"><div class="note info"><b>Sem veículos em circulação.</b> Mostram-se as rotas e a próxima partida.</div></div><div class="sec" style="border:0"><ul class="list">${rows.map(r => `<li>${badge(r)}<span class="grow">${esc(r.name)}</span></li>`).join('')}</ul></div>`;
    }
    const byType = { observado: 0, planeado: 0, simulado: 0 }; vs.forEach(v => byType[v.type]++);
    h += `<div class="sec fill"><ul class="list">${vs.slice().sort((a, b) => (+a.route || 999) - (+b.route || 999)).map(v => { const r = routesById[v.route]; return `<li>${badge(r)}${vt(v.type)}<span class="grow"><button class="linklike" data-veh="${v.id}">${TYPE[v.type]}</button><br><span class="muted">→ ${esc(v.headsign)}</span></span><span class="muted">${v.updated ? v.updated.toLocaleTimeString('pt-PT') : 'do horário'}</span></li>`; }).join('')}</ul><p class="muted">Escolha um veículo no mapa ou na lista.</p></div>`;
    h += `<div class="sec"><h2 class="lbl">De onde vem cada posição</h2>
      <div class="row" style="align-items:flex-start">${vt('observado')}<span><b>Observado</b> (${byType.observado}) · enviado pelo gateway do operador.</span></div>
      <div class="row" style="align-items:flex-start">${vt('planeado')}<span><b>Planeado</b> (${byType.planeado}) · calculado a partir do horário.</span></div>
      <div class="row" style="align-items:flex-start">${vt('simulado')}<span><b>Simulado</b> (${byType.simulado}) · gateway de teste do protótipo.</span></div></div>`;
    if (byType.planeado) h += '<div class="sec" style="border:0"><div class="note warn">Há veículos <b>planeados</b>: sem dados dinâmicos ou com o fornecimento desatualizado, a posição vem do horário e está assinalada como tal.</div></div>';
    return h;
  }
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
      if (c.checked) { S.themes[k] = true; renderMapPage(); const els = [...document.querySelectorAll(sel)]; els.forEach((e, i) => { e.classList.add('gt-pop'); e.style.animationDelay = Math.min(i * 6, 450) + 'ms'; }); setTimeout(() => els.forEach(e => { e.classList.remove('gt-pop'); e.style.animationDelay = ''; }), 1000); }
      else { document.querySelectorAll(sel).forEach(e => e.classList.add('gt-unpop')); setTimeout(() => { S.themes[k] = false; if (!S.themes.paragens) S.stop = null; renderMapPage(); }, 260); }
    });
    side.querySelectorAll('[data-route]').forEach(b => b.onclick = () => { S.selRoute = S.selRoute === b.dataset.route ? null : b.dataset.route; renderMapPage(); });
    side.querySelectorAll('[data-day]').forEach(b => b.onclick = async () => { S.day = b.dataset.day; S.stopData = await consulta.paragem(S.stop, S.day); renderSide(); });
    side.querySelectorAll('[data-veh]').forEach(b => b.onclick = () => { S.veh = b.dataset.veh; renderSide(); GTMap.vehicles(S.vehicles, S.veh); });
    const act = {
      'veh-on': async () => { S.vehOn = true; S.veh = null; S.stop = null; await tickVehicles(); renderMapPage(); },   // UC02 passo 1
      'veh-off': () => { S.vehOn = false; S.veh = null; renderMapPage(); },
      'veh-unsel': () => { S.veh = null; renderSide(); GTMap.vehicles(S.vehicles, null); },
      'stop-back': () => { S.stop = null; renderMapPage(); },
      'loc-yes': () => { const c = stopsById[RG(S.perto.region).centerStop]; S.perto.me = [Math.round(c.x - 15), Math.round(c.y - 30)]; S.perto.meLabel = 'Está aqui'; S.perto.phase = 'ready'; renderMapPage(); GTMap.fit(); },   // UC03 passo 3
      'routes-toggle': () => { S.routesOpen = S.routesOpen === false; renderSide(); },
      'themes-toggle': () => { S.themesOpen = !S.themesOpen; renderSide(); },
      'loc-no': () => { S.perto.phase = 'marking'; renderMapPage(); },                                                       // UC03 A1
      'only-filter': () => { S.mode = 'regiao'; S.perto = { phase: 'ask', me: null, q: '', res: null, region: S.perto.region }; renderMapPage(); },
    };
    side.querySelectorAll('[data-act]').forEach(b => b.onclick = () => act[b.dataset.act]());
    const fd = side.querySelector('[data-form=dest]');
    if (fd) fd.onsubmit = async e => { e.preventDefault(); S.dest.q = fd.q.value; S.dest.res = await consulta.destino(S.dest.q); S.stop = null; renderMapPage(); GTMap.fit(); };
    const ps = side.querySelector('[data-pregsel]');
    if (ps) ps.onchange = () => { S.perto.region = ps.value; S.perto.res = null; act['loc-yes'](); };
    const fp = side.querySelector('[data-form=perto]');
    if (fp) fp.onsubmit = async e => { e.preventDefault(); S.perto.q = fp.q.value; S.perto.res = await consulta.pertoDeMim(S.perto.me, S.perto.q, S.perto.region); renderMapPage(); };
  }
  let lastOpts = null;
  function renderMapOnly() { renderMapPage(); }

  // veículos: atualização contínua (na versão final, ligação persistente ao servidor de consulta)
  async function tickVehicles() {
    if (!S.vehOn || S.page !== 'mapa') return;
    S.vehicles = await consulta.veiculos(filteredRouteIds());
    if (S.veh && !S.vehicles.find(v => v.id === S.veh)) S.veh = null;
    GTMap.vehicles(S.vehicles, S.veh);
  }
  let n = 0;
  setInterval(async () => { if (!S.vehOn || S.page !== 'mapa') return; await tickVehicles(); if (++n % 3 === 0) { const sc = ($('#side .list') || {}).scrollTop; renderSide(); const l = $('#side .list'); if (l && sc) l.scrollTop = sc; } }, 1000);

  // controlos do mapa
  // esconder/mostrar as linhas das rotas (para ver melhor paragens, carregadores ou estacionamento)
  function linesBtn() { const b = $('#linesbtn'); b.setAttribute('aria-pressed', !!S.hideLines); b.textContent = S.hideLines ? 'Mostrar linhas' : 'Esconder linhas'; }
  function drawLinesIn() {               // as linhas desenham-se do início ao fim; números e terminais aparecem a seguir
    const paths = [...document.querySelectorAll('#mapwrap path.gt-route')];
    paths.forEach(e => { const L = e.getTotalLength ? e.getTotalLength() : 0; if (!L) return; e.style.transition = 'none'; e.style.strokeDasharray = L; e.style.strokeDashoffset = L; });
    document.querySelectorAll('#mapwrap .gt-deco').forEach(e => { e.style.transition = 'none'; e.style.opacity = 0; });
    requestAnimationFrame(() => requestAnimationFrame(() => {
      paths.forEach(e => { e.style.transition = 'stroke-dashoffset .8s cubic-bezier(.4,0,.2,1)'; e.style.strokeDashoffset = 0; });
      document.querySelectorAll('#mapwrap .gt-deco').forEach(e => { e.style.transition = 'opacity .3s .6s'; e.style.opacity = ''; });
      setTimeout(() => paths.forEach(e => { e.style.strokeDasharray = ''; e.style.strokeDashoffset = ''; e.style.transition = ''; }), 950);
    }));
  }
  $('#linesbtn').onclick = () => {
    if (S.hideLines) { S.hideLines = false; linesBtn(); renderMapPage(); drawLinesIn(); return; }
    // as linhas recolhem pelo caminho inverso (do fim para o início) até desaparecerem
    document.querySelectorAll('#mapwrap .gt-deco').forEach(e => e.classList.add('gt-fade'));
    document.querySelectorAll('#mapwrap path.gt-route').forEach(e => { const L = e.getTotalLength ? e.getTotalLength() : 0; if (!L) return; e.style.transition = 'none'; e.style.strokeDasharray = L; e.style.strokeDashoffset = 0; e.getBoundingClientRect(); e.style.transition = 'stroke-dashoffset .7s cubic-bezier(.4,0,.2,1)'; e.style.strokeDashoffset = L; });
    S.hideLines = true; linesBtn(); setTimeout(renderMapPage, 720);
  };
  // fechar/abrir a barra lateral
  $('#sidetoggle').onclick = () => { const c = document.body.classList.toggle('sideclosed'); const b = $('#sidetoggle'); b.setAttribute('aria-expanded', !c); b.setAttribute('aria-label', c ? 'Abrir a barra lateral' : 'Fechar a barra lateral'); b.textContent = c ? '‹' : '›';
    const t0 = performance.now(); (function step() { GTMap.resize(); fitPentagon(); if (bgMap) bgMap.invalidateSize({ animate: false }); if (performance.now() - t0 < 450) requestAnimationFrame(step); else window.dispatchEvent(new Event('resize')); })(); };   // o mapa acompanha a animação
  $('#zin').onclick = () => GTMap.zoomIn(); $('#zout').onclick = () => GTMap.zoomOut();
  $('#zfit').onclick = () => GTMap.fit();
  $('#zme').onclick = () => { S.mode = 'perto'; S.vehOn = false; S.perto.region = S.region || S.perto.region; $('#stage').classList.remove('pentagon'); renderMapPage(); GTMap.fit(); };
  $('#styleseg').addEventListener('click', e => { const b = e.target.closest('button'); if (!b) return; document.querySelectorAll('#styleseg button').forEach(x => x.setAttribute('aria-pressed', x === b)); GTMap.setMode(b.dataset.style); setTimeout(() => GTMap.fit(), 120); });

  // ======================= UC04 · Fontes de dados =======================
  const AUTHS = [...D.authorities.map(a => ({ id: a.id, name: a.name })), { id: 'barcelos', name: 'Município de Barcelos' }, { id: 'famalicao', name: 'Município de Famalicão' }, { id: 'guimaraes', name: 'Município de Guimarães' }, { id: 'viana', name: 'Município de Viana do Castelo' }];
  const authLabel = id => (AUTHS.find(a => a.id === id) || { name: authName(id) }).name;
  function steps(cur) { return `<ol class="steps" aria-label="Passos do assistente">${['Fonte e dados', 'Teste e amostra', 'Confirmar', 'Ativo'].map((n, i) => `<li class="${i + 1 < cur ? 'done' : i + 1 === cur ? 'cur' : ''}" ${i + 1 === cur ? 'aria-current="step"' : ''}>${i + 1} · ${n}${i + 1 < cur ? ' ✓' : ''}</li>`).join('')}</ol>`; }
  async function renderFontes() {
    const W = S.wiz; const list = await gestao.fornecimentos(); const pg = $('#pageapp');
    const err = W.test && !W.test.ok ? W.test : null;
    let main = `<div style="display:flex;flex-direction:column;gap:6px"><span class="lbl" style="color:var(--muted)">Pentágono Urbano · Fontes de dados</span><h1 class="h1" style="font-size:44px">${W.step === 4 ? 'Fonte ativa' : 'Ligar fonte de dados'}</h1></div>${steps(W.step)}`;
    if (W.step === 1) {
      const isMap = W.kind === 'MAP';
      main += (err ? `<div class="note bad" role="alert"><b>A fonte não respondeu ou recusou a ligação.</b> ${esc(err.reason)} Corrija os dados e teste outra vez.</div>` : '') +
        `<form class="card" data-form="wiz"><h2 class="lbl">1 · Que fonte quer ligar?</h2>
        <div class="seg" role="radiogroup" style="display:grid;grid-template-columns:1fr 1fr"><button type="button" role="radio" data-kind="Gateway" aria-checked="${!isMap}" aria-pressed="${!isMap}">Gateway</button><button type="button" role="radio" data-kind="MAP" aria-checked="${isMap}" aria-pressed="${isMap}">MAP</button></div>
        <p class="muted">${isMap ? 'MAP: rotas, paragens, horários e temas de uma autoridade.' : 'Gateway: posição e estado dos veículos, enviados pelo operador.'}</p>
        <label class="f">Autoridade de transporte<select name="authorityId">${AUTHS.map(a => `<option value="${a.id}" ${a.id === W.authorityId ? 'selected' : ''}>${esc(a.name)}</option>`).join('')}</select></label>
        ${isMap ? `<fieldset style="margin:0;padding:0;border:0;display:flex;flex-direction:column;gap:8px"><legend class="muted" style="padding-bottom:6px">Conjuntos de dados a importar</legend><label class="chk"><input type="checkbox" checked name="ds1"><span>GTFS · rotas, paragens e horários</span></label><label class="chk"><input type="checkbox" checked name="ds2"><span>Temas · carregadores e estacionamento</span></label></fieldset>`
        : `<label class="f">Endereço do gateway<input type="url" name="url" value="${esc(W.url)}" placeholder="https://…" ${err && err.field === 'url' ? 'aria-invalid="true"' : ''}></label>
        <label class="f">Credencial<input type="password" name="secret" value="${esc(W.secret)}" autocomplete="off" ${err && err.field === 'secret' ? 'aria-invalid="true"' : ''}><span>Guardada cifrada. Não volta a ser mostrada.</span></label>
        <label class="f">Formato<select name="format"><option>GTFS-Realtime (a confirmar)</option></select></label>
        <label class="chk"><input type="checkbox" name="simulated" ${W.simulated ? 'checked' : ''} style="accent-color:var(--focus)"><span>Gateway simulado (protótipo): os dados ficam com o tipo «simulado»</span></label>`}
        <p class="muted">Dica da demonstração: um endereço com «erro» simula uma fonte que não responde.</p>
        <div class="row"><button class="btn" style="width:auto" ${W.testing ? 'disabled' : ''}>${W.testing ? 'A testar…' : 'Testar ligação →'}</button></div></form>`;
    } else if (W.step === 2 || W.step === 3) {
      const s = W.test.sample;
      main += `<div class="card strong"><div class="row"><span style="width:22px;height:22px;border-radius:50%;background:var(--ok);display:inline-block"></span><h2 class="lbl">Ligação de teste resultou · ${esc(authLabel(W.authorityId))}</h2></div>
        ${s.datasets ? `<p style="margin:0">Conjuntos encontrados no MAP:</p><ul style="margin:0">${s.datasets.map(d => `<li>${esc(d)}</li>`).join('')}</ul>` : `<div class="stats"><div class="stat"><b>${s.vehicles}</b><span class="muted">veículos ativos</span></div><div class="stat"><b>${s.trips}</b><span class="muted">viagens reconhecidas</span></div></div>`}</div>
        <div class="card"><h2 class="lbl">3 · Confirmar a ativação</h2><p style="margin:0">Depois de ativado, o fornecimento fica no estado «a atualizar» e o sistema ${W.kind === 'MAP' ? 'importa os dados periodicamente' : 'recebe as posições'}, valida-os e vigia o fornecimento sozinho.</p></div>
        <div class="row"><button class="btn light" style="width:auto" data-wiz="back">← Corrigir dados</button><button class="btn" style="width:auto" data-wiz="confirm">Confirmar ativação</button></div>`;
    } else {
      main += `<div class="card strong"><div class="row"><span style="width:22px;height:22px;border-radius:50%;background:var(--ok);display:inline-block"></span><h2 class="lbl">${esc(W.active.kind)} de ${esc(authLabel(W.authorityId))} ativado</h2></div><p style="margin:0" class="st"><span style="width:12px;height:12px;border-radius:50%;background:var(--ok)"></span><b>Estado: a atualizar</b></p><p class="muted">A partir de agora o sistema importa ou recebe os dados, valida-os, marca o tipo de dado e vigia o fornecimento sem intervenção de ninguém. Se passarem 60 s sem dados válidos, marca-o como desatualizado e o mapa volta aos dados planeados.</p></div>
        <div class="row"><button class="btn" style="width:auto" data-go="fornecimentos">Ver fornecimentos</button><button class="btn light" style="width:auto" data-wiz="again">Ligar outra fonte</button></div>`;
    }
    const aside = `<h2 class="lbl">Fontes ligadas</h2><ul class="list">${list.map(s => `<li><span class="grow"><b style="font-weight:600">${esc(s.kind)} · ${esc(s.authorityName)}</b><br><span class="muted">${esc(s.state)}${s.isNew ? ' · novo' : ''}</span></span>${s.state === 'desligado' ? `<button class="btn light small" data-on="${s.id}">Ligar</button>` : `<button class="btn light small" data-off="${s.id}">Desligar</button>`}</li>`).join('')}</ul><p class="muted">Ao desligar, a rede passa a mostrar só dados planeados, assinalados como tal.</p>`;
    pg.innerHTML = `<div class="page"><main>${main}</main><aside>${aside}</aside></div>`;
    const f = pg.querySelector('[data-form=wiz]');
    if (f) {
      f.querySelectorAll('[data-kind]').forEach(b => b.onclick = () => { W.kind = b.dataset.kind; W.test = null; renderFontes(); });
      f.onsubmit = async e => {
        e.preventDefault(); W.authorityId = f.authorityId.value;
        if (W.kind !== 'MAP') { W.url = f.url.value; W.secret = f.secret.value; W.simulated = f.simulated.checked; }
        W.testing = true; renderFontes();
        W.test = await gestao.testar({ kind: W.kind, url: W.url, secret: W.secret, simulated: W.simulated, authority: W.authorityId });   // UC04 passos 2–3
        W.testing = false; if (W.test.ok) W.step = 3; renderFontes();
      };
    }
    pg.querySelectorAll('[data-wiz]').forEach(b => b.onclick = async () => {
      const a = b.dataset.wiz;
      if (a === 'back') { W.step = 1; W.test = null; }
      if (a === 'confirm') { W.active = await gestao.ativar({ kind: W.kind, simulated: W.simulated, authorityId: W.authorityId }); W.step = 4; }   // UC04 passos 4–5
      if (a === 'again') Object.assign(W, { step: 1, test: null, url: '', secret: '', simulated: false, active: null });
      renderFontes();
    });
    pg.querySelectorAll('[data-off]').forEach(b => b.onclick = async () => { await gestao.desligar(b.dataset.off); toast('Fornecimento desligado: a rede passa a dados planeados.'); renderFontes(); });   // UC04 A3
    pg.querySelectorAll('[data-on]').forEach(b => b.onclick = async () => { await gestao.ligar(b.dataset.on); renderFontes(); });
    pg.querySelectorAll('[data-go]').forEach(b => b.onclick = () => go(b.dataset.go));
  }

  // ======================= UC05 · Fornecimentos =======================
  const ST = {
    'a atualizar': '<svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true"><circle cx="8" cy="8" r="7" fill="#1f7a4d"/></svg>',
    'desatualizado': '<svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true"><circle cx="8" cy="8" r="6.5" fill="none" stroke="#8a5200" stroke-width="2"/><path d="M8 1.5a6.5 6.5 0 0 1 0 13z" fill="#8a5200"/></svg>',
    'sem ligação': '<svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true"><rect x="1" y="1" width="14" height="14" fill="#b42318"/><path d="M5 5l6 6M11 5l-6 6" stroke="#fffefb" stroke-width="2"/></svg>',
    'desligado': '<svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true"><circle cx="8" cy="8" r="6.5" fill="none" stroke="#5b646e" stroke-width="2"/></svg>',
  };
  async function renderFornecimentos() {
    const U = S.sup; const all = await gestao.fornecimentos();
    const list = U.filter === 'todas' ? all : all.filter(s => s.authority === U.filter);
    const count = k => list.filter(s => s.state === k).length;
    const sel = all.find(s => s.id === U.sel);
    let main = `<div class="row between" style="flex-wrap:wrap;align-items:flex-end"><div><span class="lbl" style="color:var(--muted)">Pentágono Urbano · Fornecimentos</span><h1 class="h1" style="font-size:44px">Estão os dados a chegar?</h1></div>
      <label class="f" style="min-width:240px">Autoridade<select id="supfilter"><option value="todas">Todas as autoridades</option>${D.authorities.map(a => `<option value="${a.id}" ${U.filter === a.id ? 'selected' : ''}>${esc(a.name)}</option>`).join('')}</select></label></div>
      <div class="stats">${['a atualizar', 'desatualizado', 'sem ligação', 'desligado'].map(k => `<div class="stat"><span class="st" style="font-weight:600">${ST[k]}${k[0].toUpperCase() + k.slice(1)}</span><b>${count(k)}</b></div>`).join('')}</div>
      <div class="tablebox"><table><thead><tr><th>Fornecimento</th><th>Autoridade</th><th>Estado</th><th>Última atualização</th><th>Validade dos horários</th></tr></thead><tbody>
      ${list.map(s => `<tr class="click ${s.id === U.sel ? 'sel' : ''}" data-sup="${s.id}" tabindex="0"><td data-label="Fornecimento">${esc(s.kind)}${s.simulated ? ' <span class="badge" style="background:#0b6bcb;font-size:11px;min-width:0;padding:1px 6px">SIMULADO</span>' : ''}</td><td data-label="Autoridade">${esc(s.authorityName)}</td><td data-label="Estado"><span class="st">${ST[s.state]}${esc(s.state)}</span></td><td data-label="Última atualização">${s.kind.startsWith('Gateway') ? (s.state === 'desligado' ? '—' : 'há ' + Math.round((Date.now() - s.lastSeen) / 1000) + ' s') : esc(s.last)}</td><td data-label="Validade dos horários">${s.validityWarn ? `<span class="st" style="color:#5c3700;font-weight:600">⚠ ${esc(s.validity)} · acaba em ≤ 15 dias</span>` : esc(s.validity || '—')}</td></tr>`).join('')}
      </tbody></table></div><p class="muted">O sistema apenas regista. As sanções aos operadores cabem à autoridade.</p>`;
    let aside;
    if (!sel) aside = `<h2 class="lbl">Fornecimentos com problemas</h2><p style="margin:0">Filtre pela autoridade e escolha um fornecimento na tabela para ver o último erro.</p>${all.filter(s => s.state !== 'a atualizar' || s.lastError).map(s => `<button class="btn light" data-pick="${s.id}">${esc(s.kind)} · ${esc(s.authorityName)} · ${esc(s.state)}</button>`).join('')}`;
    else {
      const e = sel.lastError;
      aside = `<span class="lbl" style="color:var(--muted)">Fornecimento</span><h2 style="margin:0;font-family:var(--display);font-size:28px;line-height:1.05">${esc(sel.kind)} · ${esc(sel.authorityName)}</h2><p class="st">${ST[sel.state]}<b>${esc(sel.state)}</b></p>
        <h3 class="lbl" style="margin-top:6px">Último erro</h3>${e ? `<dl class="kv" style="grid-template-columns:80px 1fr">${e.when ? `<dt>Quando</dt><dd>${esc(e.when)}</dd>` : ''}${e.file ? `<dt>Ficheiro</dt><dd><code>${esc(e.file)}</code></dd><dt>Linha</dt><dd>${e.line}</dd><dt>Campo</dt><dd><code>${esc(e.field)}</code></dd>` : ''}<dt>Motivo</dt><dd>${esc(e.reason)}</dd></dl>` : `<p class="muted">${sel.state === 'desatualizado' ? 'Ligado, mas sem dados válidos há mais de 60 s.' : 'Sem erros registados.'}</p>`}
        <button class="btn" data-retest="${sel.id}">Pedir novo teste de ligação</button>${U.retest ? `<div class="note ${U.retest.ok ? 'ok' : 'bad'}">${esc(U.retest.reason)}</div>` : ''}
        ${sel.id === 'gw-sim' ? `<div class="note info" style="display:flex;flex-direction:column;gap:8px"><b>Teste da vigilância (FUN-06)</b><span>Pare o envio do gateway simulado: ao fim de 60 s fica «desatualizado» e os veículos simulados passam a planeados no mapa.</span>${sel.sending ? '<button class="btn light small" data-stopsend="gw-sim">Parar envio</button>' : `<span>Envio parado há ${Math.round((Date.now() - (sel.stoppedAt || Date.now())) / 1000)} s.</span><button class="btn light small" data-resume="gw-sim">Retomar envio</button>`}</div>` : ''}
        <button class="btn light small" data-pick="" style="align-self:flex-start">← Todos</button>`;
    }
    $('#pageapp').innerHTML = `<div class="page"><main>${main}</main><aside>${aside}</aside></div>`;
    const pg = $('#pageapp');
    $('#supfilter').onchange = e => { U.filter = e.target.value; renderFornecimentos(); };
    pg.querySelectorAll('[data-sup]').forEach(tr => { tr.onclick = () => { U.sel = tr.dataset.sup; U.retest = null; renderFornecimentos(); }; tr.onkeydown = e => { if (e.key === 'Enter') tr.onclick(); }; });
    pg.querySelectorAll('[data-pick]').forEach(b => b.onclick = () => { U.sel = b.dataset.pick || null; U.retest = null; renderFornecimentos(); });
    pg.querySelectorAll('[data-retest]').forEach(b => b.onclick = async () => { b.disabled = true; b.textContent = 'A testar…'; U.retest = await gestao.novoTeste(b.dataset.retest); renderFornecimentos(); });
    pg.querySelectorAll('[data-stopsend]').forEach(b => b.onclick = () => { gestao.pararEnvio(b.dataset.stopsend); renderFornecimentos(); });
    pg.querySelectorAll('[data-resume]').forEach(b => b.onclick = () => { gestao.retomarEnvio(b.dataset.resume); renderFornecimentos(); });
  }
  setInterval(() => { if (S.page === 'fornecimentos' && !document.activeElement.closest('select')) renderFornecimentos(); }, 5000);

  // ======================= UC06 · Ajuda e suporte =======================
  const HELP = {
    pt: { eyebrow: 'Ajuda e suporte', title: 'Como podemos ajudar?', faqT: 'Perguntas frequentes', contacts: 'Contactos de suporte: suporte@geotransit.example · 253 000 000',
      topics: [['Encontrar rotas', 'Escolha uma região no pentágono ou escreva um destino. O mapa mostra só as rotas dessa zona, de todas as autoridades, com a próxima partida.'], ['Ver veículos', 'Depois de filtrar o mapa, carregue em «Ver veículos». Cada posição diz se é observada, planeada ou simulada.'], ['Ligar uma fonte', 'Em «Fontes de dados», o assistente guia a ligação de um gateway ou do MAP: dados, teste, amostra e confirmação.'], ['Fornecimentos', 'O painel mostra o estado de cada fornecimento, a última atualização, os horários perto do fim e o último erro.']],
      faq: [['O que quer dizer «planeado»?', 'A posição foi calculada a partir do horário, porque não há dados do gateway ou o fornecimento está desatualizado. As posições planeadas e os atrasos são estimativas e não garantem a hora de passagem.'], ['Porque é que um autocarro diz «simulado»?', 'Vem de um gateway de teste do protótipo. Os dados simulados nunca se misturam com os reais.'], ['A minha localização fica guardada?', 'Não. Só é usada no momento da consulta «Perto de mim».'], ['Porque não aparece um percurso com transbordos?', 'O GeoTransit só mostra rotas diretas; não calcula transbordos.']],
      noAnswer: 'Não encontrou a resposta?', open: 'Abrir pedido', openTxt: 'Abra um pedido de suporte a partir de um modelo. Não é preciso conta.' },
    en: { eyebrow: 'Help and support', title: 'How can we help?', faqT: 'Frequently asked questions', contacts: 'Support contacts: suporte@geotransit.example · 253 000 000',
      topics: [['Finding routes', 'Choose a region in the pentagon or type a destination. The map shows only that area\'s routes, from every authority, with the next departure.'], ['Seeing vehicles', 'After filtering the map, press «Show vehicles». Each position says whether it is observed, planned or simulated.'], ['Connecting a source', 'In «Data sources», the wizard guides you through connecting a gateway or the MAP: details, test, sample and confirmation.'], ['Supplies', 'The panel shows each supply\'s state, last update, timetables about to expire and the last error.']],
      faq: [['What does «planned» mean?', 'The position was calculated from the timetable, because there is no gateway data or the supply is out of date. Planned positions and delays are estimates and do not guarantee the passing time.'], ['Why does a bus say «simulated»?', 'It comes from a prototype test gateway. Simulated data never mixes with real data.'], ['Is my location stored?', 'No. It is only used at the moment of the «Near me» search.'], ['Why is there no route with transfers?', 'GeoTransit only shows direct routes; it does not calculate transfers.']],
      noAnswer: 'Didn\'t find the answer?', open: 'Open a request', openTxt: 'Open a support request from a template. No account needed.' },
  };
  function renderAjuda() {
    const H = HELP[S.lang], P = S.help;
    let main = `<div><span class="lbl" style="color:var(--muted)">${H.eyebrow}</span><h1 class="h1" style="font-size:44px">${H.title}</h1></div>
      <div class="grid4">${H.topics.map(([t, d], i) => `<button class="tile" data-topic="${i}" aria-expanded="${P.topic === i}"><b>${esc(t)}</b>${P.topic === i ? `<span style="display:block;margin-top:6px">${esc(d)}</span>` : ''}</button>`).join('')}</div>
      <section class="card" style="padding:0;gap:0"><h2 class="lbl" style="padding:14px 18px">${H.faqT}</h2>${H.faq.map(([q, a], i) => `<details class="faq" ${i === 0 ? 'open' : ''}><summary>${esc(q)}</summary><p style="margin:8px 0 0">${esc(a)}</p></details>`).join('')}</section>
      <p style="margin:0">${H.contacts}</p>`;
    let aside;
    if (P.sent) aside = `<div class="row"><span style="width:22px;height:22px;border-radius:50%;background:var(--ok)"></span><h2 style="margin:0;font-family:var(--display);font-size:30px">Pedido registado</h2></div><p style="margin:0">Número do pedido</p><p style="margin:0;font-family:var(--display);font-weight:700;font-size:44px;line-height:1">${esc(P.sent)}</p><p class="muted">Guarde este número. A resposta chega ao email que indicou.</p><button class="btn light" data-help="reset">Voltar à ajuda</button>`;
    else if (!P.open) aside = `<h2 style="margin:0;font-family:var(--display);font-size:30px">${H.noAnswer}</h2><p style="margin:0">${H.openTxt}</p><button class="btn" data-help="open">${H.open}</button>`;
    else {
      const E = P.errors, F = P.form;
      aside = `<form data-form="help" novalidate style="display:flex;flex-direction:column;gap:14px"><h2 style="margin:0;font-family:var(--display);font-size:30px">Abrir pedido</h2>
        ${Object.keys(E).length ? `<div class="note bad" role="alert">Faltam campos obrigatórios: ${Object.values(E).join(', ')}. O pedido não foi enviado.</div>` : ''}
        <label class="f">Modelo<select name="modelo"><option value="Reportar um problema" ${F.modelo === 'Reportar um problema' ? 'selected' : ''}>Reportar um problema</option><option value="Pedir ajuda sobre um tópico" ${F.modelo === 'Pedir ajuda sobre um tópico' ? 'selected' : ''}>Pedir ajuda sobre um tópico</option></select></label>
        <label class="f">${F.modelo === 'Reportar um problema' ? 'O que aconteceu' : 'Sobre que tópico precisa de ajuda'} *<textarea name="texto" rows="4" ${E.texto ? 'aria-invalid="true"' : ''}>${esc(F.texto)}</textarea></label>
        <label class="f">Nome (opcional)<input type="text" name="nome" value="${esc(F.nome)}"></label>
        <label class="f">Email de contacto (obrigatório sem conta) *<input type="email" name="email" value="${esc(F.email)}" ${E.email ? 'aria-invalid="true"' : ''}></label>
        <button class="btn">Enviar pedido</button><p class="muted">Depois de enviar, recebe o número do pedido.</p></form>`;
    }
    $('#pageapp').innerHTML = `<div class="page"><main>${main}</main><aside>${aside}</aside></div>`;
    const pg = $('#pageapp');
    pg.querySelectorAll('[data-topic]').forEach(b => b.onclick = () => { P.topic = P.topic === +b.dataset.topic ? null : +b.dataset.topic; renderAjuda(); });
    pg.querySelectorAll('[data-help]').forEach(b => b.onclick = () => { if (b.dataset.help === 'open') P.open = true; else Object.assign(P, { open: false, sent: null, errors: {}, form: { modelo: 'Reportar um problema', texto: '', email: '', nome: '' } }); renderAjuda(); });
    const f = pg.querySelector('[data-form=help]');
    if (f) {
      f.modelo.onchange = () => { P.form.modelo = f.modelo.value; P.form.texto = f.texto.value; renderAjuda(); };
      f.onsubmit = async e => {
        e.preventDefault(); Object.assign(P.form, { modelo: f.modelo.value, texto: f.texto.value.trim(), email: f.email.value.trim(), nome: f.nome.value.trim() });
        P.errors = {};
        if (!P.form.texto) P.errors.texto = 'descrição';
        if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(P.form.email)) P.errors.email = 'email de contacto';
        if (Object.keys(P.errors).length) return renderAjuda();       // UC06 A2
        const r = await suporte.abrirPedido(P.form); P.sent = r.numero; renderAjuda();   // UC06 passo 5
      };
    }
  }

  // telemóvel: quando o painel muda de altura, o mapa reajusta-se ao novo espaço
  if (window.ResizeObserver) { let rt; new ResizeObserver(() => { if (innerWidth > 760 || S.view !== 'map' || document.body.classList.contains('nomap')) return; clearTimeout(rt); rt = setTimeout(() => { GTMap.resize(); GTMap.fit(); }, 120); }).observe($('#stage')); }
  // no telemóvel a página principal é «Perto de mim» (UC03)
  if (window.matchMedia('(max-width:760px)').matches) { S.mode = 'perto'; S.view = 'map'; $('#stage').classList.remove('pentagon'); }
  renderAll();
  if (S.mode === 'perto') setTimeout(() => GTMap.fit(), 50);
})();
