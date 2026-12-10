/* GeoTransit · Cliques e formulários do painel lateral (liga os casos de uso UC01, UC02 e UC03).
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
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
