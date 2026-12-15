/* ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
 Pacote(s) (M2):   Consulta do mapa; Veiculos em movimento; Paragem de entrada (aloja as interfaces destes pacotes)
 Papel (pattern):  Layers: camada de apresentacao (interfaces; no: browser do utilizador)
 UC folha (M2 s.10): 1.1, 1.4, 2.1, 3.1
 Objetos proprios:  {0a.1.1.i} pesquisa no mapa, {0a.1.4.i} temas do MAP, {0a.2.1.i} veiculos no mapa, {0a.3.1.i} perto de mim
 De outros UC:      {0a.1.1.i} faz tambem de interface do 1.2 (destino); {0a.3.1.i} faz tambem de interface do 3.2 (paragem de entrada)
 Requisitos (M1):  FUN-03, FUN-04, FUN-05, FUN-08, FUN-12, INT-12, DES-03, USA-05
 Decisoes (M2):    DC10
 ---------------------------------------------------------------------------------------------------------------------- */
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
  const mob = innerWidth <= 760;   // no telemóvel o pentágono encolhe mais para caber inteiro (os nomes ficam por cima dos pontos)
  $('#pent').style.zoom = (mob ? Math.max(0.3, Math.min(0.85, (h - 190) / 570, (w - 16) / 680)) : Math.max(0.25, Math.min(0.8, (h - 110) / 560, (w - 120) / 820))).toFixed(3);   // no computador conta com os nomes das cidades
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
// telemóvel: altura que a barra de navegação (Mapa / Ajuda / ...) ocupa em baixo, para nada ficar escondido atrás dela (--navh)
function medirNav() {
  const n = document.querySelector('#nav'), raiz = document.documentElement;
  if (!n || innerWidth > 760) { raiz.style.removeProperty('--navh'); return; }
  raiz.style.setProperty('--navh', Math.ceil(innerHeight - n.getBoundingClientRect().top + 8) + 'px');
}
window.addEventListener('resize', medirNav); window.addEventListener('load', medirNav); setTimeout(medirNav, 0);
// iPhone, app instalada: ao abrir a frio o iOS às vezes acerta o tamanho do ecrã (barra de estado, zona segura) DEPOIS de a página
// o ter medido, sem avisar com «resize», e pode deixar a página um pouco deslocada; o desenho fica fora do sítio e os toques
// não batem certo. Nos primeiros segundos, ao voltar à app e quando o ecrã muda, volta a pôr a página no topo e, se o tamanho
// mudou, refaz as medidas (mapa, pentágono, barra de navegação) como num «resize».
(function () {
  let w = innerWidth, h = innerHeight;
  function reajustar() {
    if (scrollX || scrollY) scrollTo(0, 0);
    if (document.scrollingElement && document.scrollingElement.scrollTop) document.scrollingElement.scrollTop = 0;
    if (innerWidth !== w || innerHeight !== h) { w = innerWidth; h = innerHeight; dispatchEvent(new Event('resize')); }
    else medirNav();
  }
  [50, 250, 600, 1200, 2500, 4000].forEach(t => setTimeout(reajustar, t));
  addEventListener('load', reajustar); addEventListener('pageshow', reajustar); addEventListener('orientationchange', () => setTimeout(reajustar, 300));
  document.addEventListener('visibilitychange', () => { if (!document.hidden) { setTimeout(reajustar, 50); setTimeout(reajustar, 600); } });
  if (window.visualViewport) visualViewport.addEventListener('resize', () => setTimeout(reajustar, 50));
  addEventListener('scroll', () => { if (scrollY) scrollTo(0, 0); }, { passive: true });   // a página nunca se desloca (só os painéis lá dentro)
})();
setTimeout(fitPentagon, 0);
// UC01 passo 1 · {0a.1.1.i} pesquisa no mapa (região): escolher a região no pentágono.
function chooseRegion(id) {            // UC01 passo 1
  S.rotaQ = '';                          // a pesquisa de linhas recomeça em cada região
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
  return loadRegion();   // devolve a promessa: quem precisa espera que a região esteja carregada
}
async function loadRegion() {
  renderMapPage();
  S.regionData = await consulta.regiao(S.region);            // UC01 passo 2
  S.enter = true; renderMapPage(); if (!S.semFit) GTMap.fit();   // semFit: «Aqui perto» vai direto à posição, sem passar pela vista da região
  if (!S.semFit && innerWidth <= 760) { const reg = S.region, t0 = Date.now(); [].forEach(ms => setTimeout(() => { if (S.region === reg && S.view === 'map' && S.mode === 'regiao' && !S.selRoute && !S.stop && !S.vehOn && !((folha.mexidaEm || 0) > t0) && GTMap.vistaAuto()) GTMap.fit(); }, ms)); }   // no telemóvel as paragens da região podem chegar tarde (servidor online): volta a enquadrar quando já lá estão   // não volta a enquadrar se a pessoa já mexeu na folha ou no mapa   // telemóvel: depois de as paragens da região chegarem e a folha estar no sítio, a região volta a caber certa (zoom das linhas da região)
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
// Região com uma linha escolhida: as paragens dela aparecem no mapa (e a caixa «Paragens» fica marcada), a não ser que se desmarque a caixa
function verParagensDaLinha() { return S.mode === 'regiao' && !!S.selRoute && !S.hideLines && S.semParLinha !== S.selRoute; }
// Destino com origem: a linha da viagem (a escolhida ou a melhor opção); as outras rotas da lista «Ver outras rotas que passam no destino» ficam mais claras
function linhaDoDestino() { const mb = S.dest.melhor; return S.selRoute || (mb && mb.route ? mb.route.id : null); }
function rotasDoDestino() {
  const mb = S.dest.melhor; if (!S.dest.origem || !mb || !mb.route) return null;
  const ids = [linhaDoDestino(), mb.route.id, ...(mb.outras || []).map(o => o.route && o.route.id)].filter(Boolean);
  return [...new Set(ids)];
}
function filteredRouteIds() {        // "rotas filtradas" (UC02)
  if (S.mode === 'destino' && S.dest.res && S.dest.res.routes.length) { const ld = S.dest.origem ? linhaDoDestino() : null; return ld ? [ld] : S.dest.res.routes.map(r => r.id); }   // com origem: só a linha da viagem (a escolhida ou a melhor opção), não as outras opções   // com origem: só a linha da viagem e as outras rotas da lista
  if (S.mode === 'perto' && S.perto.res && S.perto.res.route) return [S.perto.res.route.id];
  if (S.mode === 'regiao' && S.selRoute) return [S.selRoute];   // com uma linha selecionada, só os veículos dessa linha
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
  if (GT.real) { const g = mapRegion(), G = g && RG(g); if (G && G.hasData && !G.loaded) { const t0 = Date.now(); GT.loadRegion(g).then(() => { renderMapPage(); if (!((folha.mexidaEm || 0) > t0) && GTMap.vistaAuto()) GTMap.fit(); }).catch(() => {}); } }   // dados reais: a região vem do servidor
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
  $('#attrib').innerHTML = '<span class="attrib-i" tabindex="0" aria-label="Créditos do mapa">i</span><span class="attrib-t">© contribuidores do OpenStreetMap</span>';   // o crédito do OSM (obrigatório) fica escondido num pequeno «i»: vê-se ao passar o rato ou tocar
  { const l = $('.live'); l && l.remove(); }   // «Atualiza sozinho» tirado (ficava por cima do «Aqui perto»)
  // mapa
  const G = mapRegion() ? RG(mapRegion()) : null;
  const o = { region: S.view === 'pentagon' && S.mode === 'regiao' ? null : G, routes: S.view === 'pentagon' && S.mode === 'regiao' ? [] : mapRoutes(), showStops: S.mode === 'regiao' && S.themes.paragens, selectedStop: S.stop,
    chargers: (S.mode === 'regiao' && S.themes.carregadores && G) ? G.chargers : (S.mode === 'destino' && S.dest.res && S.dest.res.chargers && S.dest.temas.carregadores && !(S.dest.origem && S.dest.melhor) ? S.dest.res.chargers : []),   // no destino só se se ligar o tema
    parking: (S.mode === 'regiao' && S.themes.estacionamento && G) ? G.parking : (S.mode === 'destino' && S.dest.res && S.dest.res.parking && S.dest.temas.estacionamento && !(S.dest.origem && S.dest.melhor) ? S.dest.res.parking : []),
    vehicles: S.vehOn ? S.vehicles : S.stop && S.stopData && S.stopData.buses ? S.stopData.buses : [], selectedVehicle: S.veh, hideLines: S.hideLines, markers: {}, near: [],
    onStop: id => { if (S.vehOn) return; openStop(id); },
    onRoute: id => {                     // clicar numa linha no mapa faz o mesmo que escolhê-la na lista ao lado
      const noDestino = S.mode === 'destino' && S.dest.res && S.dest.res.routes.some(r => r.id === id);
      if (S.vehOn || !(noDestino || (S.mode === 'regiao' && regionRouteIds().includes(id)))) return;
      if (!S.selRoute && !noDestino) GTMap.guardarVista('linha');   // guarda a vista de antes de escolher a linha (ex.: a da sua posição) para voltar a ela ao tirar a escolha
      S.stop = null; S.semParLinha = null; S.selRoute = S.selRoute === id ? null : id; renderMapPage(); if (S.selRoute) GTMap.focusRoute(S.selRoute); else if (noDestino) GTMap.focusPonto(S.dest.res.place); else GTMap.voltarVista('linha');
      const b = document.querySelector(`#side [data-route="${id}"]`); if (b) b.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
    }, onVehicle: id => { S.veh = id; renderMapPage(); setTimeout(() => S.veh === id && irAoVeiculo(id), 520); } };   // depois de o painel acabar de mudar de altura (cortina), senão o ajuste do mapa cancela o voo
  if (S.selRoute) o.highlight = [S.selRoute];
  if (S.mode === 'regiao' && S.minhaPos) { o.markers.me = S.minhaPos.xy; o.markers.meLabel = 'Está aqui'; }   // ◎: onde estou
  if (S.mode === 'regiao' && S.selRoute) {   // linha escolhida: os temas mostram só o que é dessa linha (também com uma paragem aberta)
    o.stopRoute = S.selRoute; if (verParagensDaLinha()) o.showStops = true;   // e as paragens dessa linha aparecem logo, mesmo sem o tema Paragens (se as linhas estiverem escondidas, também se escondem)
    o.chargers = pertoDaLinha(S.selRoute, o.chargers); o.parking = pertoDaLinha(S.selRoute, o.parking);
  }
  if (S.stop && !S.selRoute) o.highlight = stopsById[S.stop].routes;   // com uma linha escolhida, fica só essa em destaque
  if (S.mode === 'destino') {   // origem do destino: marcador, caminho a pé até à paragem de entrada, e clicar no mapa para a escolher
    const rd = rotasDoDestino(); if (rd) { const lp = linhaDoDestino(); if (S.vehOn) { o.vehOnly = new Set([lp]); o.vehFaded = new Set(); } else { o.vehOnly = new Set(rd); o.vehFaded = new Set(rd.filter(i => i !== lp)); } }   // «Ver o autocarro»: só a linha da viagem, sem as outras rotas por baixo   // veículos: a linha da viagem e, mais claros, os das outras rotas
    const og = S.dest.origem, mb = S.dest.melhor;
    if (og && og.xy) { o.markers.me = og.xy; o.markers.meLabel = String(og.name).split(',')[0]; }
    const idOp = S.selRoute && opcaoDaLinha(S.selRoute) ? S.selRoute : mb && mb.route ? mb.route.id : null, op = idOp && opcaoDaLinha(idOp);
    if (op && consulta.usarSentido) consulta.usarSentido(op);   // a linha é desenhada no sentido em que se viaja
    const pr = og && idOp ? paragensDaLinha(idOp) : null;
    if (op) { o.markers.walkGeo = op.walkIn; o.markers.walkOutGeo = op.walkOut; }   // a pé pelas ruas (quando o serviço de rotas respondeu)   // entrada e saída da linha escolhida (ou da melhor)
    if (og && og.xy && pr && pr.entry) { o.markers.entry = pr.entry; o.markers.walk = [og.xy, [pr.entry.x, pr.entry.y]]; if (pr.exit) o.markers.exit = pr.exit; if (S.selRoute) o.keepRoutes = [S.selRoute]; if (S.dest.res && S.dest.res.place && pr.exit && pr.entry.geo && pr.exit.geo) o.troco = { id: idOp, a: pr.entry.geo, b: pr.exit.geo }; }   // «Ver esta linha no mapa» ou escolher uma linha: aparecem a linha e a paragem de saída, mesmo com as linhas escondidas
    if (S.dest.marcar) { o.marking = true; o.onMapClick = xy => escolherOrigemNoMapa(xy); }
    if (S.dest.marcarDest) { o.marking = true; o.onMapClick = xy => escolherDestinoNoMapa(xy); }   // o destino também se escolhe clicando no mapa
    if (!o.onMapClick) {   // sem carregar no alfinete: tocar no mapa marca logo a origem e, depois, o destino (com o resultado à vista, o toque já não muda nada)
      if (!S.dest.origem) o.onMapClick = xy => escolherOrigemNoMapa(xy);
      else if (!S.dest.res) o.onMapClick = xy => escolherDestinoNoMapa(xy);
    }
  }
  if (S.mode === 'destino' && S.dest.res && S.dest.res.place) {
    o.markers.dest = S.dest.res.place;
    if (S.dest.res.routes.length) o.highlight = S.dest.res.routes.map(r => r.id);
    else { o.highlight = []; o.near = S.dest.res.nearest.map(n => n.stop); o.showStops = true; o.onlyStops = o.near.map(n => n.id); }   // sem linhas: só as paragens mais próximas, não todas
    if (!S.selRoute && S.dest.origem && S.dest.melhor && S.dest.melhor.route) { o.highlight = [S.dest.melhor.route.id]; o.keepRoutes = [S.dest.melhor.route.id]; if (!(o.routes || []).includes(S.dest.melhor.route.id)) o.routes = [...(o.routes || []), S.dest.melhor.route.id]; }   // com origem: destaca a melhor linha
    if (S.selRoute && (S.dest.res.routes.some(r => r.id === S.selRoute) || opcaoDaLinha(S.selRoute))) { o.highlight = [S.selRoute]; o.routes = [S.selRoute]; o.keepRoutes = [S.selRoute]; o.stopRoute = S.selRoute; o.showStops = !S.hideLines && !S.dest.origem; const opL = opcaoDaLinha(S.selRoute); if (opL && opL.path && opL.path.stops) o.onlyStops = opL.path.stops; }   // linha escolhida no destino: ela e as suas paragens (escondidas com as linhas)
    if (S.dest.verParagens && S.dest.origem && S.dest.melhor && S.dest.melhor.route && (!S.selRoute || S.selRoute === S.dest.melhor.route.id)) {   // «Ver paragens»: só as paragens da viagem, da entrada à saída
      const ps = temposViagem(S.dest.melhor).paragens; if (ps.length) { o.showStops = true; o.onlyStops = ps.map(p => p.id); }
    }
    if (!S.selRoute && !(S.dest.origem && S.dest.melhor && S.dest.melhor.route) && S.dest.res.routes.length) { o.highlight = []; o.routes = []; o.noContext = true; }   // sem a melhor opção (sem origem, ou a origem ainda a carregar): as linhas só se desenham quando se escolhe uma da lista, nunca todas de uma vez
    if (o.highlight.length) { o.routes = o.routes.filter(id => o.highlight.includes(id)); o.noContext = true; }   // no destino só se desenham as linhas em destaque, sem as outras (nem as de outras regiões) esbatidas por baixo
  }
  if (S.mode === 'perto') {
    if (S.perto.me) { o.markers.me = S.perto.me; o.markers.meLabel = S.perto.meLabel; }
    if (S.perto.phase === 'marking') { o.marking = true; o.onMapClick = xy => { S.perto.me = xy.map(v => Math.round(v)); S.perto.meLabel = 'Ponto de partida'; S.perto.phase = 'ready'; renderMapPage(); }; }
    const r = S.perto.res;
    if (r && r.place) o.markers.dest = r.place;
    if (r && r.route) { o.highlight = [r.route.id]; o.markers.entry = r.stop; o.markers.walk = [S.perto.me, [r.stop.x, r.stop.y]]; o.markers.walkGeo = r.walkIn; o.markers.walkOutGeo = r.walkOut; if (r.destStop) o.markers.exit = r.destStop; }   // a pé pelas ruas e a paragem de saída, como no Destino
    else if (r && r.none) o.highlight = r.routes.map(x => x.id);
    else o.highlight = [];
    o.routes = o.highlight.length ? o.routes.filter(id => o.highlight.includes(id)) : []; o.noContext = true;   // Perto de mim: só a linha do resultado; antes de procurar não se vê nenhuma
  }
  // autocarro escolhido: o percurso dele fica em destaque (as outras linhas esbatidas) e continua desenhado com «Esconder linhas»
  const vSel = S.veh && (o.vehicles || []).find(v => v.id === S.veh);
  if (vSel && routesById[vSel.route]) {
    o.highlight = [vSel.route]; o.keepRoutes = [...(o.keepRoutes || []), vSel.route];
    if (!(o.routes || []).includes(vSel.route)) o.routes = [...(o.routes || []), vSel.route];
  }
  GTMap.render(o);
  renderSide();
}

// pega da folha (telemóvel): arrastar põe o painel à altura que se quiser (fica onde se larga), entre um mínimo (só o topo do painel,
// mapa quase todo) e um máximo (o mapa fica com 18% do ecrã); tocar alterna entre painel baixo e painel alto. A altura escolhida fica guardada.
// A altura é a do mapa (palco), em píxeis do ecrã: o painel tem zoom .8 e ocupa o resto.
const FOLHA = 'gt-folha-mapa';
const folha = {
  limites() { const app = $('#mapapp'), H = app ? app.getBoundingClientRect().height : innerHeight, nav = parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--navh')) || 84;
    return { H, min: Math.round(H * 0.18), max: Math.round(H - nav - 96) }; },   // max: fica sempre a pega e o título do painel à vista
  pôr(px, guardar) {
    const l = folha.limites(); px = Math.max(l.min, Math.min(l.max, px));
    const antes = document.body.style.getPropertyValue('--palco');
    document.body.classList.add('folha-livre'); document.body.style.setProperty('--palco', px + 'px');
    if (antes !== px + 'px') { clearTimeout(folha.tMapa); folha.tMapa = setTimeout(folha.refazMapa, 400); }   // o mapa mudou de altura: o pentágono e o fundo voltam a caber (senão ficava um retângulo branco)
    const b = document.querySelector('.folhapega'); if (b) { const alto = px < l.H * 0.5; b.setAttribute('aria-expanded', alto); b.setAttribute('aria-label', alto ? 'Baixar o painel (mais mapa)' : 'Subir o painel (ver mais informação)'); }
    if (guardar) try { localStorage.setItem(FOLHA, String(px / l.H)); } catch (e) {}
    return px;
  },
  atual() { const v = parseFloat(document.body.style.getPropertyValue('--palco')); return isNaN(v) ? $('#stage').getBoundingClientRect().height : v; },
  repor() { try { localStorage.removeItem(FOLHA); } catch (e) {} },   // 15/12: ao abrir a app a folha começa sempre no sítio dela (já não se guarda a altura)
  // volta ao sítio dela (a altura de origem): ao abrir a app e ao mudar de painel (ex.: escolher Braga)
  // altura de origem: o mapa fica com 48,3% do ecrã da app (como no print do Nuno, em Braga mostra até à 6.ª linha); se o painel tiver menos conteúdo, a folha fica à medida dele (folha.ajustar)
  ORIGEM: 0.4755,
  refazMapa() { fitPentagon(); if (S.view === 'pentagon' && S.mode === 'regiao') pentBackground(); if (!window.GTMap) return; const v = folha.vista || (GTMap.vistaAtual && GTMap.vistaAtual()); if (v) GTMap.porVista(v); else GTMap.resize(true); },   // o mapa cabe na nova altura sem mudar o zoom   // resize(false): o centro do mapa mantém-se e o zoom não muda
  reset() { if (innerWidth > 760) return; folha.razao = folha.ORIGEM; document.body.classList.add('folha-sem-anim'); requestAnimationFrame(() => requestAnimationFrame(() => document.body.classList.remove('folha-sem-anim')));   // ao mudar de painel a folha vai logo para o sítio (o mapa ajusta-se já à altura certa)
    folha.desejado = folha.pôr(Math.round(folha.limites().H * folha.ORIGEM)); setTimeout(() => window.GTMap && GTMap.resize(true), 60); },
  // a folha nunca fica mais alta do que o que tem dentro: sem espaço em branco por baixo (o mapa fica com o resto).
  // A altura que a pessoa escolheu (desejado) volta quando o conteúdo cresce.
  desejado: null,
  ajustar() {
    if (innerWidth > 760 || !document.body.classList.contains('folha-livre') || document.body.classList.contains('folha-a-arrastar')) return;
    const sd0 = $('#side'); if (sd0 && /\b(entering|tabgrow|tabshrink|troca-esq|troca-dir|volta)\b/.test(sd0.className)) return;   // a meio de uma animação as medidas enganam (os cartões ainda estão a crescer)
    const a = document.activeElement; if (a && a.matches && a.matches('#side input:not([type=checkbox]):not([type=radio]), #side textarea')) return;   // a escrever: fica no máximo (teclado)
    const side = $('#side'), ult = side && side.lastElementChild; if (!ult) return;
    if (folha.desejado == null) folha.desejado = folha.atual();
    const r = side.getBoundingClientRect(), z = r.height / side.offsetHeight || 1;   // o painel tem zoom (.8)
    const pad = parseFloat(getComputedStyle(side).paddingBottom) * z;
    let precisa = ult.getBoundingClientRect().bottom - r.top + side.scrollTop * z + pad;
    side.querySelectorAll(':scope > .sec.fill.routesec .list').forEach(l => { precisa += Math.max(0, l.scrollHeight - l.clientHeight) * z; });   // a lista encolhida conta com a altura toda
    const l = folha.limites(), alvo = Math.max(l.min, Math.min(l.max, Math.max(folha.desejado, l.H - precisa)));
    if (Math.abs(alvo - folha.atual()) < 2) return;
    folha.pôr(alvo); setTimeout(() => window.GTMap && GTMap.resize(true), 380);   // depois da cortina (transição em rotas.css)
  },
};
function ligarPega(b) {
  if (!b) return;
  b.style.touchAction = 'none';
  let y0 = null, p0 = 0, arrastou = false;
  b.addEventListener('pointerdown', e => { folha.mexidaEm = Date.now(); folha.vista = window.GTMap && GTMap.vistaAtual && GTMap.vistaAtual(); y0 = e.clientY; p0 = folha.atual(); arrastou = false; try { b.setPointerCapture(e.pointerId); } catch (er) {} document.body.classList.add('folha-a-arrastar'); });
  b.addEventListener('pointermove', e => { if (y0 == null) return; const dy = e.clientY - y0; if (Math.abs(dy) > 6) arrastou = true; if (arrastou) { folha.pôr(p0 + dy); if (folha.vista && !folha.rafV) folha.rafV = requestAnimationFrame(() => { folha.rafV = 0; GTMap.porVista(folha.vista); }); } });   // o mapa fica com o mesmo centro e zoom enquanto se arrasta
  const fim = e => { if (y0 == null) return; y0 = null; document.body.classList.remove('folha-a-arrastar');
    if (!arrastou) { const l = folha.limites(); folha.pôr(folha.atual() < l.H * 0.5 ? l.H * 0.62 : l.H * 0.22); }   // toque: alterna painel baixo / alto
    else folha.pôr(folha.atual());
    folha.desejado = folha.atual(); folha.razao = folha.desejado / folha.limites().H; folha.ajustar();
    setTimeout(() => { if (folha.vista) GTMap.porVista(folha.vista); else if (window.GTMap) GTMap.resize(true); }, 60); setTimeout(() => { if (folha.vista) GTMap.porVista(folha.vista); folha.vista = null; }, 450); };
  b.addEventListener('pointerup', fim); b.addEventListener('pointercancel', fim);
  b.onclick = e => e.preventDefault();
}
// telemóvel: ao escrever num campo do painel, o painel sobe até ao máximo e o campo fica à vista por cima do teclado; ao sair, volta à altura de antes
(() => {
  let antes = null;
  document.addEventListener('focusin', e => {
    const c = e.target; if (innerWidth > 760 || !c.matches || !c.matches('#side input:not([type=checkbox]):not([type=radio]), #side textarea')) return;
    if (antes == null) antes = document.body.classList.contains('folha-livre') ? folha.atual() : -1;
    folha.pôr(0);
    const ver = () => c.scrollIntoView({ block: 'start', behavior: 'smooth' });
    setTimeout(ver, 80); setTimeout(ver, 450);   // depois de o teclado acabar de abrir
  });
  document.addEventListener('focusout', () => setTimeout(() => {
    const a = document.activeElement; if (a && a.matches && a.matches('#side input, #side textarea')) return;
    if (antes == null) return; if (antes < 0) { document.body.classList.remove('folha-livre'); document.body.style.removeProperty('--palco'); } else folha.pôr(antes);
    antes = null; setTimeout(() => window.GTMap && GTMap.resize(true), 60);
  }, 120));
})();
// telemóvel: ao abrir a app as letras (Barlow) chegam depois do primeiro desenho e os cartões crescem; no fim das animações do painel, medir outra vez
// o ecrã da app muda de altura depois de abrir (iPhone: barras do sistema): a folha volta a calcular-se pela proporção
addEventListener('resize', () => { if (innerWidth > 760 || !folha.razao || !document.body.classList.contains('folha-livre')) return; clearTimeout(folha.tRes); folha.tRes = setTimeout(() => { folha.desejado = Math.round(folha.limites().H * folha.razao); folha.pôr(folha.desejado); folha.ajustar(); }, 80); });
if (document.fonts && document.fonts.ready) document.fonts.ready.then(() => setTimeout(folha.ajustar, 50));
document.addEventListener('animationend', e => { if (e.target && e.target.closest && e.target.closest('#side')) { clearTimeout(folha.tAnim); folha.tAnim = setTimeout(folha.ajustar, 30); } });
// telemóvel: volta a enquadrar a região (o zoom «de sempre»), se a pessoa não mexeu entretanto no mapa nem na folha
function voltarEnquadrar(ms) {
  const reg = S.region, t0 = Date.now();
  setTimeout(() => { if (S.region === reg && S.view === 'map' && S.mode === 'regiao' && !S.selRoute && !S.stop && !S.vehOn && !((folha.mexidaEm || 0) > t0)) GTMap.fit(); }, ms);
}
// telemóvel: ao voltar à app (sair e entrar outra vez), tudo volta ao sítio de sempre: a folha na altura de origem e o mapa com o zoom de sempre
(() => {
  let saiu = 0;
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) { saiu = Date.now(); return; }
    if (innerWidth > 760 || !saiu || Date.now() - saiu < 1500 || !$('#mapapp') || document.body.classList.contains('nomap')) return;
    saiu = 0; folha.reset(); setTimeout(folha.ajustar, 60);
    if (S.view === 'pentagon' && S.mode === 'regiao') setTimeout(folha.refazMapa, 120);
    else if (S.mode === 'regiao' && S.region && !S.selRoute && !S.stop && !S.vehOn) setTimeout(() => GTMap.fit(), 150);
  });
})();
// aviso cinzento dos avisos (seguir / deixar de seguir): fica 6 s e sai com animação (a animação continua entre redesenhos: animation-delay negativo)
function msgSeguir(m) {
  m.t = Date.now(); S.seguirMsg = m; clearTimeout(msgSeguir.to);
  if (m.ok) msgSeguir.to = setTimeout(() => { if (S.seguirMsg === m) { S.seguirMsg = null; renderSide(); } }, 6000);
}
// ---------------- painel direito ----------------
// parte de cima do painel (separadores Região / Destino / Perto de mim e as cidades), que fica também com os veículos abertos
function cabecalhoModo() {
  if (S.mode === 'regiao') return modelo('rotas/h-1');
  if (S.mode === 'destino') return `<div class="sec">${tabs()}<div class="chips">${D.regions.map(r => `<button type="button" class="chip" data-destcid="${r.id}" aria-pressed="${destCidade() === r.id}">${esc(r.name)}</button>`).join('')}</div></div>`;
  return `<div class="sec">${tabs()}</div>`;
}
// o painel passa da altura h0 à nova altura a deslizar; no fim o mapa ajusta-se ao espaço novo e volta a enquadrar a linha
function cortina(side, h0, focar) {
  const fim = () => { side.style.height = ''; side.style.transition = ''; if (window.GTMap) { GTMap.resize(true); if (focar && S.selRoute) GTMap.focusRoute(S.selRoute); } };
  const h1 = parseFloat(getComputedStyle(side).height); if (!h1 || Math.abs(h1 - h0) < 4) { fim(); return; }
  side.style.transition = 'none'; side.style.height = h0 + 'px'; void side.offsetHeight;
  side.style.transition = 'height .45s cubic-bezier(.4,0,.2,1)'; side.style.height = h1 + 'px';
  clearTimeout(cortina.t); cortina.t = setTimeout(fim, 470);
}
function tabs() {
  const t = [['regiao', 'Região'], ['perto', 'Onde quer ir?']];   // «Perto de mim» pergunta no painel se dá a localização: sim -> a origem fica marcada; não -> passa à interface do Destino, onde se escolhe a origem (loc-no)
  return modelo('mapa/tabs-1', { t });
}
function regionChips() {
  return modelo('mapa/regionChips-1');
}
// Painel lateral: UC01 (região, destino, paragem), UC02 (veículos) e UC03 (perto de mim), conforme o modo.
function renderSide() {
  const side = $('#side'); let h = '';
  if (S.mode === 'regiao') h = S.vehOn ? sideVehicles() : S.stop ? sideStop() : sideRegion();
  else if (S.mode === 'destino') h = S.vehOn ? sideVehicles() : S.stop ? sideStop() : sideDestino();   // no destino também se abre uma paragem
  else h = S.vehOn ? sideVehicles() : sidePerto();
  // telemóvel: com uma linha escolhida na Região, a lista mostra só essa linha e o painel desce como uma cortina (o mapa fica com mais espaço)
  const soLinha = S.mode === 'regiao' && !!S.selRoute && !S.stop && !S.vehOn, muda = side.classList.contains('solinha') !== soLinha;
  if (!renderSide.folhaReposta && innerWidth <= 760 && $('#mapapp')) { renderSide.folhaReposta = true; folha.repor(); folha.reset(); }   // ao abrir a app: a folha na altura de origem   // a altura do painel que se escolheu da última vez
  const h0 = muda && innerWidth <= 760 && !document.body.classList.contains('folha-livre') ? parseFloat(getComputedStyle(side).height) : 0;
  // ao escolher uma linha o painel volta a desenhar-se: a lista fica onde estava (não salta para o topo), desde que seja o mesmo painel
  const chave = [S.mode, !!S.vehOn, !!S.stop, S.region || '', !!S.dest.res, !!(S.dest.origem && S.dest.melhor), S.perto.phase].join('|');
  const antes = renderSide.chave === chave && !S.enter ? { p: side.scrollTop, l: ($('#side .list') || {}).scrollTop || 0 } : null; if (renderSide.chave && renderSide.chave !== chave && innerWidth <= 760) folha.reset(); renderSide.chave = chave;
  // troca de separador (Região ⇄ Onde quer ir?): o painel novo entra a deslizar do lado do separador (Região da esquerda, Onde quer ir? da direita)
  const grupo = S.mode === 'regiao' ? 'r' : 'd';
  if (renderSide.grupo && renderSide.grupo !== grupo) { side.classList.remove('troca-esq', 'troca-dir'); void side.offsetWidth; side.classList.add(grupo === 'r' ? 'troca-esq' : 'troca-dir'); clearTimeout(renderSide.tTroca); renderSide.tTroca = setTimeout(() => side.classList.remove('troca-esq', 'troca-dir'), 500); }
  renderSide.grupo = grupo;
  // telemóvel: o painel é uma folha com pega; fechada fica baixa (mais mapa), aberta sobe (tocar ou arrastar a pega)
  const aberta = document.body.classList.contains('folha-livre') && folha.atual() < folha.limites().H * 0.5;
  side.innerHTML = `<button type="button" class="folhapega" aria-expanded="${aberta}" aria-controls="side" aria-label="${aberta ? 'Baixar o painel (mais mapa)' : 'Subir o painel (ver mais informação)'}"><span></span></button>` + h;
  ligarPega(side.querySelector('.folhapega'));
  if (muda) { side.classList.toggle('solinha', soLinha); if (h0) cortina(side, h0, soLinha); }
  const home = S.mode === 'regiao' && !S.region && !S.vehOn, was = side.classList.contains('home');   // separadores grandes na lista de regiões
  side.classList.toggle('home', home);
  if (home !== was && renderSide.done) { side.classList.remove('tabgrow', 'tabshrink'); void side.offsetWidth; side.classList.add(home ? 'tabgrow' : 'tabshrink'); clearTimeout(renderSide.tt); renderSide.tt = setTimeout(() => side.classList.remove('tabgrow', 'tabshrink'), 600); }
  renderSide.done = true;
  // telemóvel: separadores e regiões também a flutuar sobre o mapa (no painel ficam escondidos)
  $('#mtabs').innerHTML = tabs();
  $('#mchips').innerHTML = S.mode === 'regiao' && S.region ? regionChips() : '';
  $('#stage').classList.toggle('haschips', !!(S.mode === 'regiao' && S.region));
  if (S.enter) { S.enter = false; side.classList.remove('entering'); void side.offsetWidth; side.classList.add('entering'); clearTimeout(renderSide.t); renderSide.t = setTimeout(() => side.classList.remove('entering'), 900); }
  bindSide(); centrarAquiPerto(); setTimeout(centrarAquiPerto, 400);   // outra vez quando o resto (Geográfico / Esquema) já está no sítio
  if (antes) { side.scrollTop = antes.p; const l = $('#side .list'); if (l && antes.l) l.scrollTop = antes.l; }
  // telemóvel: ao baixar a folha, a lista de linhas encolhe primeiro (até à pesquisa); «Temas» e «Ver veículos» continuam à vista
  if (innerWidth <= 760) side.querySelectorAll(':scope > .sec.fill.routesec').forEach(sec => { const l = sec.querySelector('.list'); if (!l) return;
    const z = sec.getBoundingClientRect().height / (sec.offsetHeight || 1) || 1; sec.style.minHeight = Math.ceil((l.getBoundingClientRect().top - sec.getBoundingClientRect().top) / z) + 'px'; });
  folha.ajustar(); setTimeout(folha.ajustar, 450); setTimeout(folha.ajustar, 950);
  // a altura do conteúdo ainda pode mudar depois (letras que só chegam agora, ao abrir a app; fim das animações): volta a medir sempre que mudar
  if (innerWidth <= 760 && window.ResizeObserver) { if (!renderSide.ro) renderSide.ro = new ResizeObserver(() => { clearTimeout(renderSide.roT); renderSide.roT = setTimeout(folha.ajustar, 60); }); renderSide.ro.disconnect(); [...side.children].forEach(c => renderSide.ro.observe(c)); }   // telemóvel: sem espaço em branco no fundo da folha (outra vez depois das animações)
}

// ======================= eventos do painel lateral =======================
// Eventos do painel lateral: UC01 {0a.1.1.i}, {0a.1.4.i} (temas) · UC02 {0a.2.1.i} · UC03 {0a.3.1.i}.
function bindSide() {
  const side = $('#side');
  document.querySelectorAll('#side [data-mode], #mtabs [data-mode]').forEach(b => b.onclick = async () => {
    if (S.mode === b.dataset.mode && !S.stop && !S.vehOn) return;   // já está selecionado: não faz nada
    if (b.dataset.mode === 'perto') S.dest.viaLoc = false;
    S.mode = b.dataset.mode; S.stop = null; S.veh = null; S.vehOn = false; S.selRoute = null; if (S.region) S.perto.region = S.region;   // a linha escolhida num separador não passa para o outro
    if (S.mode !== 'regiao') { $('#stage').classList.remove('pentagon'); }
    else if (!S.region) { S.view = 'pentagon'; $('#pent').style.transform = ''; }
    if (S.mode === 'destino') { S.dest.melhor = null; S.dest.res = null; S.dest.q = ''; S.dest.marcarDest = false; S.dest.temas = { carregadores: false, estacionamento: false }; }   // ao entrar em «Como chegar» o destino começa sempre vazio
    renderMapPage(); GTMap.fit();
    if (S.mode === 'regiao' && S.region && innerWidth <= 760) voltarEnquadrar(500);   // telemóvel: ao voltar à Região, a região fica com o zoom de sempre (o primeiro enquadramento era desfeito)
    if (S.mode === 'destino' && !S.dest.origem && GT.real && GT.temLocalizacao && GT.temLocalizacao()) act['loc-yes']();   // localização em cache: a origem «A minha localização» entra logo
    if (S.mode === 'perto' && S.perto.phase === 'ask' && (S.locOk || (GT.real && GT.temLocalizacao && GT.temLocalizacao()))) act['loc-yes']();   // já disse «Sim» nesta visita: não volta a perguntar (ao atualizar a página, pergunta outra vez)
  });
  document.querySelectorAll('#side [data-region], #mchips [data-region]').forEach(b => b.onclick = () => chooseRegion(b.dataset.region));
  side.querySelectorAll('[data-theme]').forEach(c => c.onchange = () => {   // os símbolos do tema entram a crescer e saem a encolher
    const k = c.dataset.theme, sel = '#mapwrap .gt-' + k;
    if (k === 'paragens' && !S.themes.paragens && S.mode === 'regiao' && S.selRoute && !S.hideLines) { S.semParLinha = c.checked ? null : S.selRoute; renderMapPage(); return; }   // linha escolhida: a caixa mostra/esconde só as paragens dessa linha
    // só se animam os que estão à vista, numa onda a partir do centro do mapa (com milhares de pontos, animar todos encravava)
    const visiveis = () => {
      const r = $('#mapwrap').getBoundingClientRect(), cx = r.left + r.width / 2, cy = r.top + r.height / 2;
      return [...document.querySelectorAll(sel)].map(e => ({ e, b: e.getBoundingClientRect() }))
        .filter(({ b }) => b.width > 0 && b.height > 0 && b.right > r.left && b.left < r.right && b.bottom > r.top && b.top < r.bottom)   // o Leaflet põe os de fora do ecrã com tamanho 0
        .map(({ e, b }) => ({ e, d: Math.hypot(b.left + b.width / 2 - cx, b.top + b.height / 2 - cy) })).sort((a, b) => a.d - b.d);
    };
    if (c.checked) {
      for (const o in S.themes) if (o !== k) S.themes[o] = false;   // só um tema de cada vez: ao ligar um, os outros desligam
      if (k !== 'paragens') S.stop = null;
      S.themes[k] = true;
      if (!S.hideLines) { S.hideLines = true; linesBtn(); }   // ao ligar um tema, as linhas escondem-se (o botão «Mostrar linhas» volta a pô-las)
      renderMapPage();
      const v = visiveis(), n = Math.max(1, v.length - 1), dur = Math.min(1000, 25 * v.length);
      v.forEach(({ e }, i) => { e.classList.add('gt-pop'); e.style.animationDelay = Math.round(i / n * dur) + 'ms'; });
      setTimeout(() => v.forEach(({ e }) => { e.classList.remove('gt-pop'); e.style.animationDelay = ''; }), dur + 500);
    } else {
      const v = visiveis().reverse(), n = Math.max(1, v.length - 1), dur = Math.min(500, 15 * v.length);
      v.forEach(({ e }, i) => { e.style.animationDelay = Math.round(i / n * dur) + 'ms'; e.classList.add('gt-unpop'); });
      setTimeout(() => { S.themes[k] = false; if (!S.themes.paragens) S.stop = null; renderMapPage(); }, dur + 260);
    }
  });
  const rq = side.querySelector('[data-rota-q]');   // pesquisa de linhas na lista da região: filtra as linhas já desenhadas (número ou nome), sem redesenhar o painel, para o cursor não sair da caixa
  if (rq) {
    const norm = t => (t || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().trim();
    const filtrar = () => {
      const q = norm(S.rotaQ || ''); let n = 0;
      side.querySelectorAll('.routesec li.routerow').forEach(li => {
        const b = li.querySelector('.badge'), nm = li.querySelector('b'), ok = !q || norm((b ? b.textContent : '') + ' ' + (nm ? nm.textContent : '')).includes(q);
        li.style.display = ok ? '' : 'none'; if (ok) n++;
      });
      const c = side.querySelector('[data-rota-n]'); if (c) c.textContent = n;
    };
    rq.oninput = () => { S.rotaQ = rq.value; filtrar(); };
    filtrar();
  }
  side.querySelectorAll('[data-auth]').forEach(b => b.onclick = () => {   // liga/desliga uma autoridade na lista de rotas da região (clicar outra vez desliga; podem ficar todas desligadas)
    if (S.authAnim) return;
    const all = regionAuths(S.regionData).map(a => a.id), cur = authOn(S.region) || all, id = b.dataset.auth, sai = cur.includes(id);
    const nxt = sai ? cur.filter(x => x !== id) : [...cur, id], sel = '.gt-a-' + id;
    const aplicar = () => { S.authOn[S.region] = nxt.length === all.length ? null : nxt; S.selRoute = null; renderMapPage(); };
    S.authAnim = true;
    if (sai) { b.setAttribute('aria-pressed', 'false'); b.style.background = ''; b.style.color = '';   // o botão muda logo; as linhas recolhem e só depois saem
      recolherLinhas(sel, () => { S.authAnim = false; aplicar(); if (nxt.length) GTMap.fit(); }); return; }
    // ao ligar: as linhas novas ficam escondidas enquanto o mapa se ajusta e depois desenham-se do início ao fim
    const esc = document.createElement('style'); esc.textContent = `#mapwrap path${sel}{visibility:hidden}`; document.head.appendChild(esc);
    aplicar(); GTMap.fit();
    setTimeout(() => { drawLinesIn(sel); esc.remove(); S.authAnim = false; }, 450);
  });
  side.querySelectorAll('[data-selroute]').forEach(b => b.onclick = () => {   // numa paragem: escolher outra linha sem sair da paragem (clicar na escolhida tira-a)
    S.selRoute = S.selRoute === b.dataset.selroute ? null : b.dataset.selroute; renderMapPage();
  });
  side.querySelectorAll('[data-route]').forEach(b => b.onclick = () => { if (!S.selRoute && S.mode !== 'destino') GTMap.guardarVista('linha'); S.semParLinha = null; S.selRoute = S.selRoute === b.dataset.route ? null : b.dataset.route; renderMapPage(); if (S.selRoute) caminhoDaOpcao(S.selRoute); if (S.mode === 'destino') { if (S.dest.origem) GTMap.focusPontos(pontosDoPercurso()); return; } if (S.selRoute) GTMap.focusRoute(S.selRoute); else GTMap.voltarVista('linha'); });   // ao tirar a linha volta à vista de antes de a escolher   // no destino o zoom enquadra origem, destino, entrada e saída da linha   // a linha escolhida aparece toda, com uma animação
  side.querySelectorAll('[data-day]').forEach(b => b.onclick = async () => { S.day = b.dataset.day; S.stopData = await consulta.paragem(S.stop, S.day); renderSide(); GTMap.vehicles(S.stopData.buses || [], null); });
  side.querySelectorAll('[data-veh]').forEach(b => b.onclick = () => { const id = b.dataset.veh; S.veh = id; renderMapPage(); setTimeout(() => S.veh === id && irAoVeiculo(id), 520); });
  const act = {
    'veh-on': async () => {   // UC02 passo 1
      GTMap.guardarVista('veh'); S.vehOn = true; S.veh = null; S.stop = null; S.vehDireto = false; S.vehAlvo = null;
      const opV = S.mode === 'destino' && S.dest.origem ? opcaoDaLinha(linhaDoDestino()) : null;   // Destino com origem: só o autocarro que se vai apanhar (o primeiro da linha a chegar à paragem de entrada), não todos os da linha
      if (opV && opV.stop && opV.route) { const bus = await autocarroParaApanhar(opV); if (bus) S.vehAlvo = { stop: opV.stop.id, route: opV.route.id, id: bus.id, bus }; }
      await tickVehicles();   // guarda a vista para «Todos os veículos» voltar aonde estava
      const vs = S.vehicles || [];
      if (S.mode !== 'regiao' && vs.length === 1) { S.veh = vs[0].id; S.vehDireto = true; }     // Destino e Perto de mim: com um só autocarro, fica escolhido e o botão é «Voltar»
      renderMapPage();
      if (S.mode !== 'regiao' && vs.length) setTimeout(() => { GTMap.vehicles(vs, S.veh); if (vs.length === 1) GTMap.focusPonto(vs[0], 16.5); else GTMap.focusPontos(vs); }, 80);   // o mapa leva ao autocarro (ou aos autocarros da linha)
    },
    'linha-voltar': () => { S.semParLinha = null; S.selRoute = null; renderMapPage(); GTMap.voltarVista('linha'); },   // Região com uma linha escolhida: voltar a todas as rotas
    'veh-on-melhor': () => { const mb = S.dest.melhor; if (mb && mb.route) S.selRoute = mb.route.id; return act['veh-on'](); },   // «Ver o autocarro» da melhor opção: é o autocarro da linha da melhor opção, mesmo que antes se tivesse escolhido outra linha da lista
    'veh-off': () => { S.vehOn = false; S.veh = null; S.vehDireto = false; renderMapPage(); },
    'veh-voltar': () => { S.vehOn = false; S.veh = null; S.vehDireto = false; renderMapPage(); GTMap.voltarVista('veh'); },   // de «Ver o autocarro»: volta logo ao painel e à vista de antes
    'veh-unsel': () => { S.veh = null; renderMapPage(); if (S.vehOn) GTMap.voltarVista('veh'); },   // volta à vista de antes de escolher o autocarro
    'stop-back': () => { S.stop = null; renderMapPage(); },
    'loc-yes': async () => {
      if (GT.real) {                      // UC03 passo 3 com a localização verdadeira (A1: recusada ou fora da zona -> marcar no mapa)
        const p = await GT.localizar({ jaAutorizou: true });   // já respondeu «Sim» no painel: sem segundo popup
        if (!p) return act['loc-no']();   // localização recusada (ou indisponível): vai para o Destino
        S.locOk = true;                   // autorizou: nas próximas vezes não pergunta outra vez
        // «Perto de mim» com localização: abre a interface do Destino já com a origem «A minha localização»
        S.mode = 'destino'; S.stop = null; S.veh = null; S.vehOn = false; $('#stage').classList.remove('pentagon');
        if (p.longe) { S.dest.marcar = true; toast('A sua posição fica fora do Pentágono Urbano: marque no mapa de onde parte.'); renderMapPage(); GTMap.fit(); return; }
        S.dest.cidade = p.region;   // a origem monta-se logo (sem esperar pela morada nem pelos dados da região, que a pesquisa carrega quando precisa)
        S.dest.origem = { name: 'A minha localização', geo: GT.toLL(p.xy[0], p.xy[1]), xy: p.xy, region: p.region }; S.dest.oq = ''; S.dest.marcar = false; S.dest.melhor = null; S.dest.res = null; S.dest.q = ''; S.dest.viaLoc = true;   // autorizou: não aparece «selecionar a origem no mapa»
        renderMapPage(); GTMap.focusPonto(S.dest.origem, 16); return;
      } const c = stopsById[RG(S.perto.region).centerStop]; S.perto.me = [Math.round(c.x - 15), Math.round(c.y - 30)]; S.perto.meLabel = 'Está aqui'; S.perto.phase = 'ready'; renderMapPage(); GTMap.fit(); },   // UC03 passo 3
    'routes-toggle': () => { S.routesOpen = S.routesOpen === false; renderSide(); },
    'themes-toggle': () => { S.themesOpen = !S.themesOpen; renderSide(); },
    // melhor opção e outras rotas: abrir uma fecha a outra (para a lista ter espaço)
    'dest-ver-paragens': () => { S.dest.verParagens = !S.dest.verParagens; renderMapPage(); },   // as paragens da viagem (da entrada à saída) aparecem no mapa
    'dest-melhor-toggle': () => { S.dest.melhorFechada = !S.dest.melhorFechada; if (!S.dest.melhorFechada) S.dest.outrasAbertas = false; cortinasDestino(); },
    'dest-rotas-toggle': () => { S.dest.rotasFechada = !S.dest.rotasFechada; renderSide(); },   // sem origem: a lista «Rotas que passam no destino» recolhe e abre
    'dest-outras-toggle': () => { S.dest.outrasAbertas = !S.dest.outrasAbertas; if (S.dest.outrasAbertas) S.dest.melhorFechada = true; cortinasDestino(); },
    'dest-mapa': () => { S.dest.marcarDest = !S.dest.marcarDest; S.dest.marcar = false; if (S.dest.marcarDest) toast('Clique no mapa no sítio para onde quer ir.'); renderMapPage(); },
    'orig-mapa': () => { S.dest.marcar = !S.dest.marcar; if (S.dest.marcar) S.dest.marcarDest = false; if (S.dest.marcar) toast('Clique no mapa no sítio de onde parte.'); renderMapPage(); },
    'orig-limpar': () => { S.dest.viaLoc = false; S.dest.origem = null; S.dest.oq = ''; S.dest.melhor = null; S.dest.marcar = false; if (S.dest.q && S.dest.res) procurarDestino('', S.dest.q); else renderMapPage(); },
    'orig-gps': async () => {
      const p = await GT.localizar();
      if (!p) { toast('Sem localização: escreva a origem ou clique no mapa.'); S.dest.marcar = true; renderMapPage(); return; }
      const geo = GT.toLL(p.xy[0], p.xy[1]); S.dest.origem = Object.assign(await consulta.morada(geo), { name: 'A minha localização' }); S.dest.marcar = false;
      if (S.dest.q) procurarDestino(S.dest.origem.name, S.dest.q); else { renderMapPage(); if (S.dest.origem.xy) GTMap.focusPonto(S.dest.origem, 16); }
    },
    'loc-no': () => { S.dest.viaLoc = false; S.perto = { phase: 'ask', me: null, q: '', res: null, region: S.perto.region }; S.mode = 'destino'; S.stop = null; toast('Sem localização: escolha aqui para onde quer ir.'); renderMapPage(); },   // localização recusada: passa para o separador Destino
    'only-filter': () => { S.mode = 'regiao'; S.perto = { phase: 'ask', me: null, q: '', res: null, region: S.perto.region }; renderMapPage(); },
  };
  side.querySelectorAll('[data-act]').forEach(b => b.onclick = () => act[b.dataset.act]());
  // «Avisar-me deste autocarro» (chave «paragem|veiculo|rota»): GTPush.seguir tem de ser chamado logo no clique (o pedido de autorização é o primeiro await)
  side.querySelectorAll('[data-seguir]').forEach(b => b.onclick = async () => {
    const chave = b.dataset.seguir, [p, v, r] = chave.split('|'); b.disabled = true;
    msgSeguir(Object.assign({ chave }, await GTPush.seguir(p, v, r))); renderSide();
  });
  side.querySelectorAll('[data-seg-paragem]').forEach(s => s.onchange = () => { S.segParagem = { veh: S.veh, id: s.value }; S.seguirMsg = null; renderSide(); });
  side.querySelectorAll('[data-seguir-nao]').forEach(b => b.onclick = async () => {
    const chave = b.dataset.seguirNao, [p, v, r] = chave.split('|');
    await GTPush.deixarSeguir(p, v, r); msgSeguir({ chave, ok: true, texto: 'Deixou de receber estes avisos.' }); renderSide();
  });
  const fd = side.querySelector('[data-form=dest]');
  if (fd) side.querySelectorAll('[data-sugestao]').forEach(b => b.onclick = () => { fd.q.value = b.dataset.sugestao; fd.requestSubmit(); });   // sugestões: procura logo
  if (fd) ['o', 'q'].forEach(nome => { if (fd[nome]) autocompletarLocais(fd[nome], destCidade()); });
  if (S.mode === 'perto') { const fq = side.querySelector('[data-form=perto] [name=q]'); if (fq) autocompletarLocais(fq, S.perto.region); }
  side.querySelectorAll('[data-desttema]').forEach(c => c.onchange = () => { if (c.checked) for (const o in S.dest.temas) S.dest.temas[o] = false; S.dest.temas[c.dataset.desttema] = c.checked; renderMapPage(); });   // só um tema de cada vez   // carregadores/estacionamento perto do destino
  side.querySelectorAll('[data-destcid]').forEach(b => b.onclick = () => { S.dest.cidade = b.dataset.destcid; if (S.vehOn) { S.vehOn = false; S.veh = null; renderMapPage(); } else renderSide(); });   // sugestões de outra cidade
  if (fd) fd.onsubmit = e => { e.preventDefault(); procurarDestino(fd.o.value, fd.q.value); };
  const ps = side.querySelector('[data-pregsel]');
  if (ps) ps.onchange = () => { S.perto.region = ps.value; S.perto.res = null; if (GT.real) { renderMapPage(); GTMap.fit(); } else act['loc-yes'](); };
  const fp = side.querySelector('[data-form=perto]');
  if (fp) fp.onsubmit = async e => { e.preventDefault(); S.perto.q = fp.q.value; S.perto.res = await consulta.pertoDeMim(S.perto.me, S.perto.q, S.perto.region); renderMapPage(); };
}
let lastOpts = null;
function renderMapOnly() { renderMapPage(); }

// ======================= controlos do mapa =======================
// controlos do mapa
// paragens de entrada (a mais perto da origem) e de saída (a do destino) de uma linha; a melhor opção traz as suas do servidor
// as outras opções só trazem a estimativa em linha reta: ao escolher uma, pede-se o caminho a pé pelas ruas (um pedido de cada vez, como a melhor opção)
async function caminhoDaOpcao(id) {
  const op = opcaoDaLinha(id), og = S.dest.origem, pl = S.dest.res && S.dest.res.place;
  if (S.mode !== 'destino' || !op || op === S.dest.melhor || op._caminho || !og || !og.geo || !pl || !pl.geo || !consulta.caminho) return;
  op._caminho = true;
  try {
    if (!op.walkIn && op.stop && op.stop.geo) { const a = await consulta.caminho(og.geo, op.stop.geo); if (a) { op.walkIn = a.geo; op.walkInSecs = a.secs; op.meters = a.meters; } }
    if (!op.walkOut && op.destStop && op.destStop.geo) { const b = await consulta.caminho(op.destStop.geo, pl.geo); if (b) { op.walkOut = b.geo; op.walkOutSecs = b.secs; op.destMeters = b.meters; } }
  } catch (e) { op._caminho = false; return; }
  if (S.selRoute === id) renderMapPage();
}
// «Ver o autocarro» no Destino: o autocarro da linha que chega primeiro à paragem de entrada (o da hora prevista na opção); null se o servidor não der nenhum
async function autocarroParaApanhar(op) {
  try {
    const d = await consulta.paragem(op.stop.id, dayType());
    const bs = (d && d.buses || []).filter(b => (b.route && b.route.id ? b.route.id : b.route) === op.route.id);
    return bs[0] || null;   // o servidor já os dá pela ordem de chegada
  } catch (e) { return null; }
}
function opcaoDaLinha(id) {   // a opção direta (do servidor) da linha: a melhor ou uma das outras, cada uma com o seu sentido
  const mb = S.dest.melhor; if (!mb || !mb.route) return null;
  return mb.route.id === id ? mb : (mb.outras || []).find(o => o.route && o.route.id === id) || null;
}
function paragensDaLinha(id) {
  const mb = S.dest.melhor, og = S.dest.origem, pl = S.dest.res && S.dest.res.place;
  const op = opcaoDaLinha(id); if (op) return { entry: op.stop, exit: op.destStop };
  const rt = routesById[id]; if (!rt || !og || !og.geo) return null;
  let st = (rt.stops || []).map(s => stopsById[s]).filter(p => p && p.geo);
  if (!st.length) st = Object.values(stopsById).filter(p => p && p.geo && (p.routes || []).includes(id));   // sem lista de paragens na linha: as paragens por onde ela passa
  const dm = (a, b) => Math.hypot((a[0] - b[0]) * 110540, (a[1] - b[1]) * 111320 * Math.cos(a[0] * Math.PI / 180));
  // a linha desenhada no mapa é um só sentido: entrada e saída saem das paragens desse sentido, com a entrada antes da saída,
  // para o caminho a pé até à entrada e da saída até ao destino ser o mais curto (assim ficam sempre em cima da linha mostrada)
  if (!pl || !pl.geo || st.length < 2) return null;
  let melhor = null;
  for (let a = 0; a < st.length - 1; a++) { const da = dm(og.geo, st[a].geo); for (let b = a + 1; b < st.length; b++) { const c = da + dm(pl.geo, st[b].geo); if (!melhor || c < melhor.c) melhor = { c, a, b }; } }
  return melhor ? { entry: st[melhor.a], exit: st[melhor.b] } : null;
}
function pontosDoPercurso() {   // origem, destino, entrada e saída: o zoom enquadra estes pontos
  const og = S.dest.origem, pl = S.dest.res && S.dest.res.place, mb = S.dest.melhor;
  const id = S.selRoute && opcaoDaLinha(S.selRoute) ? S.selRoute : (mb && mb.route ? mb.route.id : null);
  const pr = og && id ? paragensDaLinha(id) : null;
  return [og, pl, ...(pr ? [pr.entry, pr.exit] : [])].filter(Boolean).map(p => p.xy ? p : { geo: p.geo, xy: [p.x, p.y] });
}

// esconder/mostrar as linhas das rotas (para ver melhor paragens, carregadores ou estacionamento)
function linesBtn() { const b = $('#linesbtn'); b.setAttribute('aria-pressed', !!S.hideLines); b.textContent = S.hideLines ? 'Mostrar linhas' : 'Esconder linhas'; }
function drawLinesIn(sel) {            // as linhas desenham-se do início ao fim; números e terminais aparecem a seguir (sel: só essas linhas)
  const paths = [...document.querySelectorAll('#mapwrap path.gt-route' + (sel || ''))], deco = sel ? [] : [...document.querySelectorAll('#mapwrap .gt-deco')];
  paths.forEach(e => { const L = e.getTotalLength ? e.getTotalLength() : 0; if (!L) return; e.style.transition = 'none'; e.style.strokeDasharray = L; e.style.strokeDashoffset = L; });
  deco.forEach(e => { e.style.transition = 'none'; e.style.opacity = 0; });
  requestAnimationFrame(() => requestAnimationFrame(() => {
    paths.forEach(e => { e.style.transition = 'stroke-dashoffset 1.6s cubic-bezier(.4,0,.2,1)'; e.style.strokeDashoffset = 0; });
    deco.forEach(e => { e.style.transition = 'opacity .4s 1.3s'; e.style.opacity = ''; });
    setTimeout(() => paths.forEach(e => { e.style.strokeDasharray = ''; e.style.strokeDashoffset = ''; e.style.transition = ''; }), 1750);
  }));
}
function recolherLinhas(sel, depois) {  // as linhas recolhem pelo caminho inverso (do fim para o início) até desaparecerem
  if (!sel) document.querySelectorAll('#mapwrap .gt-deco').forEach(e => e.classList.add('gt-fade'));
  document.querySelectorAll('#mapwrap path.gt-route' + (sel || '')).forEach(e => { const L = e.getTotalLength ? e.getTotalLength() : 0; if (!L) return; e.style.transition = 'none'; e.style.strokeDasharray = L; e.style.strokeDashoffset = 0; e.getBoundingClientRect(); e.style.transition = 'stroke-dashoffset 1.4s cubic-bezier(.4,0,.2,1)'; e.style.strokeDashoffset = L; });
  setTimeout(depois, 1430);
}
$('#linesbtn').onclick = () => {
  if (S.hideLines) { S.hideLines = false; linesBtn(); renderMapPage(); drawLinesIn(); return; }
  S.hideLines = true; linesBtn(); recolherLinhas('', renderMapPage);
};
// fechar/abrir a barra lateral
$('#sidetoggle').onclick = () => { const c = document.body.classList.toggle('sideclosed'); const b = $('#sidetoggle'); b.setAttribute('aria-expanded', !c); b.setAttribute('aria-label', c ? 'Abrir a barra lateral' : 'Fechar a barra lateral'); b.textContent = c ? '‹' : '›';
  // o mapa acompanha a animação sem se recentrar (não salta) e as linhas só se redesenham no fim (com muitas linhas, redesenhar a cada fotograma encravava)
  const t0 = performance.now();
  (function step() { fitPentagon(); if (bgMap) bgMap.invalidateSize({ animate: false }); GTMap.resize(true);
    if (performance.now() - t0 < 450) requestAnimationFrame(step); else window.dispatchEvent(new Event('resize')); })(); };
$('#zin').onclick = () => GTMap.zoomIn(); $('#zout').onclick = () => GTMap.zoomOut();
$('#zfit').onclick = () => GTMap.fit();
$('#zme').onclick = async () => {   // «Aqui perto»: leva ao mapa da região onde está (separador Região), aproxima à sua posição e tira as linhas
  if (S.mode === 'destino' || S.mode === 'perto') {   // em «Onde quer ir?»: passa para o separador Região e segue como no «Perto de si» normal
    S.mode = 'regiao'; S.stop = null; S.veh = null; S.vehOn = false; S.selRoute = null;
  }
  const p = await GT.localizar();
  if (!p) { toast('Sem localização.'); return; }
  if (p.longe || !p.region) { toast('A sua posição fica fora do Pentágono Urbano.'); return; }
  S.minhaPos = { xy: p.xy, geo: GT.toLL(p.xy[0], p.xy[1]) };
  S.themes.carregadores = false; S.themes.estacionamento = false;   // só um tema de cada vez
  if (!(S.view === 'map' && S.region === p.region)) {   // do ecrã inicial (ou de outra região): entra na região onde está, já sem linhas e sem passar pela vista geral
    S.hideLines = true; linesBtn(); S.vehOn = false;
    await chooseRegion(p.region);   // o zoom do ecrã inicial para a região continua como antes
    await new Promise(r => setTimeout(r, 500));   // e só depois aproxima à sua posição (dois tempos seguidos, sem saltar)
    GTMap.focusPonto(S.minhaPos, 17, 2.2);   // mais perto do que o «Perto de mim», a deslizar devagar
  } else {
    S.stop = null; S.vehOn = false; S.selRoute = null;
    GTMap.focusPonto(S.minhaPos, 17, 2.2);
    if (!S.hideLines) { S.hideLines = true; linesBtn(); recolherLinhas('', renderMapPage); } else renderMapPage();   // já na região: as linhas recolhem ao mesmo tempo que o zoom
  }
  // primeiro chega à localização; só depois o tema «Paragens» liga-se (com a mesma animação de quando se marca a caixa)
  setTimeout(() => { if (S.mode !== 'regiao') return; const cb = document.querySelector('#side [data-theme=paragens]'); if (cb && !cb.checked) cb.click(); }, 2500);
};
$('#styleseg').addEventListener('click', e => { const b = e.target.closest('button'); if (!b) return; document.querySelectorAll('#styleseg button').forEach(x => x.setAttribute('aria-pressed', x === b)); GTMap.setMode(b.dataset.style); setTimeout(() => GTMap.fit(), 120); });

// «Voltar» (e os outros botões de voltar do painel): o painel anterior entra a deslizar da esquerda, como numa app
document.addEventListener('click', e => {
  if (!e.target.closest('#side .voltar')) return;
  requestAnimationFrame(() => { const sd = document.getElementById('side'); if (!sd) return; sd.classList.remove('volta'); void sd.offsetWidth; sd.classList.add('volta'); setTimeout(() => sd.classList.remove('volta'), 450); });
}, true);

// fechar o destino (botão X): limpa a pesquisa e o mapa volta, com animação, para onde estava antes
function limparDestino() { S.dest.geoDest = null; S.selRoute = null; S.dest.melhor = null; S.dest.res = null; S.dest.q = ''; S.stop = null; S.dest.temas = { carregadores: false, estacionamento: false }; renderMapPage(); GTMap.voltarVista(); }

// Destino com origem (como as direções do Google Maps): a origem escreve-se, clica-se no mapa ou é a localização do dispositivo
async function escolherOrigemNoMapa(xy) {
  const geo = GT.toLL(xy[0], xy[1]); S.dest.marcar = false; S.dest.origem = { name: 'A obter a morada…', geo, xy }; renderMapPage();
  S.dest.origem = await consulta.morada(geo);
  if (S.dest.q) procurarDestino(S.dest.origem.name, S.dest.q); else { renderMapPage(); if (S.dest.origem.xy) GTMap.focusPonto(S.dest.origem, 16); }
}
// sugestões de locais de referência ao escrever (Destino: origem e destino; Perto de mim: o destino); a cidade escolhida aparece primeiro
function autocompletarLocais(inp, cidade) {
  const sem = s => String(s).normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase();
  const lista = document.createElement('ul'); lista.className = 'sugdd'; lista.hidden = true; inp.parentNode.appendChild(lista);
  const todos = SUGESTOES_DESTINO.slice().sort((a, b) => (b[0] === cidade) - (a[0] === cidade)).flatMap(g => g[1].map(s => ({ nome: s[0], q: s[1], tipo: (TIPO_SUGESTAO[s[2]] || ['', ''])[1], cid: (D.regions.find(r => r.id === g[0]) || {}).name || '' })));
  let ativo = -1;
  const mostrar = () => {
    const q = sem(inp.value.trim()), r = (q ? todos.filter(s => sem(s.nome).includes(q) || sem(s.q).includes(q)) : todos.slice(0, 5)).slice(0, 6);
    lista.innerHTML = r.map((s, i) => `<li><button type="button" data-i="${i}"><b>${esc(s.nome)}</b><span>${esc(s.tipo)}${s.tipo && s.cid ? ' · ' : ''}${esc(s.cid)}</span></button></li>`).join(''); ativo = -1;
    lista.hidden = !r.length; lista._r = r;
  };
  const escolher = s => { inp.value = s.q; lista.hidden = true; inp.focus(); };
  inp.addEventListener('input', mostrar); inp.addEventListener('focus', mostrar);
  inp.addEventListener('blur', () => setTimeout(() => { lista.hidden = true; }, 150));
  inp.addEventListener('keydown', e => {
    if (lista.hidden || !lista._r || !lista._r.length) return;
    const bs = [...lista.querySelectorAll('button')];
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); ativo = (ativo + (e.key === 'ArrowDown' ? 1 : -1) + bs.length) % bs.length; bs.forEach((b, i) => b.classList.toggle('on', i === ativo)); }
    else if (e.key === 'Enter' && ativo >= 0) { e.preventDefault(); escolher(lista._r[ativo]); }
    else if (e.key === 'Escape') lista.hidden = true;
  });
  lista.addEventListener('mousedown', e => { const b = e.target.closest('button'); if (b) { e.preventDefault(); escolher(lista._r[+b.dataset.i]); } });
}
async function escolherDestinoNoMapa(xy) {   // como a origem: o ponto clicado dá a morada, e procura-se por ela
  const geo = GT.toLL(xy[0], xy[1]); S.dest.marcarDest = false; renderMapPage();
  const pl = await consulta.morada(geo);
  if (!pl || !pl.name) { toast('Não foi possível obter a morada desse ponto.'); return; }
  S.dest.geoDest = { q: pl.name, geo }; procurarDestino(S.dest.origem ? S.dest.origem.name : S.dest.oq || '', pl.name);
}
const geoDoDestino = q => S.dest.geoDest && S.dest.geoDest.q === q ? S.dest.geoDest.geo : null;   // só vale se o destino ainda é o do clique
async function procurarDestino(oTxt, qTxt) {
  oTxt = (oTxt || '').trim(); qTxt = (qTxt || '').trim();
  if (!oTxt) S.dest.origem = null;
  else if (!S.dest.origem || oTxt !== S.dest.origem.name) {   // origem escrita: procura-se como os destinos
    S.dest.oq = oTxt; const o = await consulta.lugar(oTxt, destCidade());
    if (!o) { toast('Não encontrámos essa origem: escreva outra ou clique no mapa.'); S.dest.origem = null; } else S.dest.origem = o;
  }
  if (!qTxt) { renderMapPage(); if (S.dest.origem && S.dest.origem.xy) GTMap.focusPonto(S.dest.origem, 16); return; }   // só com origem: aproxima à origem
  if (!S.dest.res) GTMap.guardarVista();
  S.selRoute = null; S.stop = null; S.dest.q = qTxt; S.dest.marcar = false; S.dest.marcarDest = false;
  const og = S.dest.origem, reg = og && og.region ? og.region : destCidade();
  S.dest.res = await consulta.destino(qTxt, reg, geoDoDestino(qTxt));
  S.dest.melhor = og && S.dest.res && S.dest.res.place ? await consulta.rota(og, qTxt, reg, false, geoDoDestino(qTxt)) : null;
  S.dest.verParagens = false;
  renderMapPage();
  // o mapa mostra a origem, as paragens de entrada e saída e o destino
  if (S.dest.res && S.dest.res.place) { if (og) { const mb = S.dest.melhor; GTMap.focusPontos([og, S.dest.res.place, ...(mb ? [mb.stop, mb.destStop].filter(Boolean).map(p => ({ geo: p.geo, xy: [p.x, p.y] })) : [])]); } else GTMap.focusPonto(S.dest.res.place); } else GTMap.fit();
}

// abre/fecha as secções do Destino sem redesenhar o painel, para a animação (cortina) se ver a abrir e a recolher
function cortinasDestino() {
  const m = document.querySelector('#side .dsec.melhor'), o = document.querySelector('#side .dsec.outras');
  if (!m && !o) return renderSide();
  if (m) { m.classList.toggle('open', !S.dest.melhorFechada); m.querySelector('.dtoggle').setAttribute('aria-expanded', !S.dest.melhorFechada); }
  if (o) { o.classList.toggle('open', !!S.dest.outrasAbertas); o.querySelector('.dtoggle').setAttribute('aria-expanded', !!S.dest.outrasAbertas); }
}

// Destino com origem: as horas da melhor opção e das outras ficam desatualizadas quando o autocarro passa (as horas são as de quando se pesquisou).
// De 10 em 10 s, se alguma «próxima hora» já passou, pede-se o resultado outra vez (sem ecrã de carregamento) e a lista e a opção escolhida atualizam-se sozinhas.
let destAtualizando = false, destAtualizadoEm = 0;
const minutosDe = s => { const m = /^(\d{1,2}):(\d{2})/.exec(s || ''); return m ? (+m[1]) * 60 + (+m[2]) : null; };
async function atualizarDestino() {
  const mb = S.dest.melhor, og = S.dest.origem, q = S.dest.q;
  if (S.page !== 'mapa' || S.mode !== 'destino' || !mb || !og || !q || destAtualizando || document.hidden) return;
  const d = new Date(), agora = d.getHours() * 60 + d.getMinutes();
  const passou = [mb, ...(mb.outras || [])].some(o => { const m = minutosDe(o && o.next); return m !== null && m <= agora && agora - m < 720; });   // a hora de partida já passou (menos de 12 h: não é a de depois da meia-noite)
  if (!passou || Date.now() - destAtualizadoEm < 20000) return;
  destAtualizando = true; destAtualizadoEm = Date.now();
  try {
    const nova = await consulta.rota(og, q, og.region ? og.region : destCidade(), true, geoDoDestino(q));
    if (nova && S.dest.melhor === mb && S.dest.origem === og && S.dest.q === q && S.mode === 'destino') {   // entretanto não mudou nada
      S.dest.melhor = nova;
      if (S.selRoute && !opcaoDaLinha(S.selRoute)) S.selRoute = null;   // a linha escolhida já não tem partidas hoje: sai da escolha
      renderMapPage();
      if (S.selRoute) caminhoDaOpcao(S.selRoute);
    }
  } catch (e) { /* sem resposta: tenta outra vez daqui a 20 s */ }
  finally { destAtualizando = false; }
}
setInterval(atualizarDestino, 10000);

// «Aqui perto»: fica encostado à esquerda dos controlos do mapa (+ / −), à altura do «+» (ecrãs estreitos: o CSS põe-no em baixo)
function centrarAquiPerto() {
  const z = document.getElementById('zme'), st = document.getElementById('stage'), c = document.querySelector('#stage .ctrl');
  if (!z || !st || !c) return;
  z.style.left = ''; z.style.top = ''; z.classList.remove('baixo', 'junto', 'linha');
  if (innerWidth <= 760) {   // telemóvel: na mesma linha do «Toda a região» / «Região: …», encostado à direita
    const ch = document.querySelector('#stage .mapchips > *');
    if (!ch) return;   // sem etiquetas: fica em baixo à direita (CSS)
    const s = st.getBoundingClientRect(), r = ch.getBoundingClientRect();
    z.classList.add('linha');
    let top = r.top - s.top + (r.height - z.offsetHeight) / 2;
    const sg = document.getElementById('styleseg'), g = sg && sg.offsetParent ? sg.getBoundingClientRect() : null;
    if (g && g.width && g.top < r.bottom && g.bottom > r.top) top = g.bottom - s.top + 6;   // nas regiões, à direita está o Geográfico / Esquema: fica logo por baixo
    z.style.top = Math.round(top) + 'px';
    return;
  }
  if (innerWidth <= 1100) return;
  const s = st.getBoundingClientRect(), k = c.getBoundingClientRect(), b = c.querySelector('button');
  const h = b ? b.getBoundingClientRect().height : z.offsetHeight;
  z.classList.add('junto');
  z.style.left = Math.round(k.left - s.left - 8) + 'px';
  z.style.top = Math.round(k.top - s.top + (h - z.offsetHeight) / 2) + 'px';
}
addEventListener('resize', centrarAquiPerto); setTimeout(centrarAquiPerto, 0); setTimeout(centrarAquiPerto, 600);
