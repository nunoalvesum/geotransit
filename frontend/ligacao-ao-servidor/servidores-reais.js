/* ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
 Pacote(s) (M2):   transversal
 Papel (pattern):  Cliente HTTP da camada de apresentacao: chama os controlos do servidor (backend/servidor)
 UC folha (M2 s.10): 1.1 a 1.4, 2.1, 3.1, 3.2, 4.1, 4.2, 5.1, 6.1, 6.2
 Objetos proprios:  chama {0a.1.1.c}, {0a.1.2.c}, {0a.1.4.c}, {0a.2.1.c}, {0a.3.1.c}, {0a.3.2.c}, {0a.4.1.c}, {0a.4.2.c}, {0a.5.1.c}, {0a.6.1.c}, {0a.6.2.c}
 De outros UC:      -
 Requisitos (M1):  DES-03, DES-01, INT-12
 Decisoes (M2):    DC10
 ---------------------------------------------------------------------------------------------------------------------- */
/* GeoTransit · ligação aos servidores reais (consulta, gestão e suporte do M2, em backend/servidor/ServidorGeoTransit.java).
   Tem as mesmas funções que servidores-simulados.js, por isso o resto da interface não muda.
   Este ficheiro só é usado quando a interface é aberta pelo servidor (http://localhost:8080): o servidor põe no
   index.html os dados de arranque (window.GT_INICIO) e troca os dados fictícios por este ficheiro.
   Os dados vêm da base MySQL que a ingestão preenche. O que a base não tem (traçado das linhas, licenças, Viana do
   Castelo, posições observadas) aparece como "sem dados"; não se inventa nada aqui.
   Objetos de controlo do 4SRS: UC01 {0a.1.1.c} {0a.1.2.c} {0a.1.4.c} · UC02 {0a.2.1.c} · UC03 {0a.3.1.c} {0a.3.2.c} · UC04 {0a.4.1.c} {0a.4.2.c} · UC05 {0a.5.1.c} · UC06 {0a.6.1.c} {0a.6.2.c}. */
(function () {
  const INI = window.GT_INICIO;
  const API = 'api/';
  document.documentElement.classList.add('dados-reais');
  document.title = 'GeoTransit · Pentágono Urbano';

  // ---------- relógio (com ?hora=HH:MM para testar, como na demonstração; a hora também vai para o servidor) ----------
  const q = new URLSearchParams(location.search);
  const forced = q.get('hora');
  const t0 = Date.now();
  function clock() {
    const d = new Date();
    if (forced && /^\d{1,2}:\d{2}$/.test(forced)) { const [h, m] = forced.split(':').map(Number); d.setHours(h, m, 0, 0); d.setSeconds(d.getSeconds() + (Date.now() - t0) / 1000); }
    return d;
  }
  const minutesNow = () => { const d = clock(); return d.getHours() * 60 + d.getMinutes() + d.getSeconds() / 60; };
  function dayType(d = clock()) { const w = d.getDay(); return w === 0 ? 'domingos' : w === 6 ? 'sabados' : 'uteis'; }
  const hhmm = m => { m = Math.round(m); const h = Math.floor(m / 60) % 24; return String(h).padStart(2, '0') + ':' + String(m % 60).padStart(2, '0'); };

  // ---------- pedidos ao servidor ----------
  function url(path, params = {}) {
    const u = new URLSearchParams(Object.entries(params).filter(([, v]) => v !== undefined && v !== null && v !== ''));
    if (forced) u.set('hora', forced);
    const s = u.toString(); return API + path + (s ? '?' + s : '');
  }
  function aviso(msg) { if (typeof window.toast === 'function') window.toast(msg); else console.warn(msg); }
  const SEM_ECRA = /^(consulta\/veiculos|consulta\/paragem|consulta\/caminho|push)/;   // pedidos repetidos de segundo a segundo: sem ecrã de carregamento
  async function get(path, params, semEcra) {   // semEcra: pedido de fundo (atualização automática), sem o ecrã de carregamento
    const r = await (SEM_ECRA.test(path) || semEcra || !window.GTCarregar ? fetch(url(path, params)) : GTCarregar.durante(fetch(url(path, params))));
    const j = await r.json().catch(() => ({ erro: 'Resposta inválida do servidor.' }));
    if (!r.ok || (j && j.erro)) { aviso(j.erro || 'O servidor não respondeu.'); throw new Error(j.erro); }
    return j;
  }
  async function post(path, body) {
    const r = await fetch(url(path), { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Aparelho': (window.GTPush && GTPush.endpoint()) || '' }, body: JSON.stringify(body || {}) });
    const j = await r.json().catch(() => ({ erro: 'Resposta inválida do servidor.' }));
    if (!r.ok || (j && j.erro)) { aviso(j.erro || 'O servidor não respondeu.'); return Object.assign({ ok: false, reason: j.erro }, j); }
    return j;
  }

  // ---------- coordenadas: a interface trabalha em "xy" (herdado do esquema); aqui xy é só uma projeção da latitude/longitude ----------
  // O mesmo centro e a mesma escala para todas as regiões, para que xy seja igual em todo o lado.
  // K = 5: uma unidade ~ 40 m, assim as quatro cidades cabem no quadro de 1000 x 760 do esquema.
  const PROJ = [41.49, -8.46], K = 5;
  const toXY = (lat, lng) => [500 + (lng - PROJ[1]) / (0.000096 * K), 380 - (lat - PROJ[0]) / (0.000072 * K)];
  const toLL = (x, y) => [PROJ[0] - (y - 380) * 0.000072 * K, PROJ[1] + (x - 500) * 0.000096 * K];

  // ---------- Esquema 45° automático ----------
  // Não há um esquema desenhado à mão para os dados reais. Cada rota é simplificada (Douglas-Peucker) e cada troço
  // passa a ter só ângulos de 0°, 45° e 90°. O mesmo troço entre dois pontos dá sempre o mesmo desenho, por isso as
  // rotas que partilham paragens ficam lado a lado como num mapa de metro. As posições continuam geográficas.
  function simplificar(p, tol) {
    if (p.length < 3) return p.slice();
    const [a, b] = [p[0], p[p.length - 1]]; let dm = 0, im = 0;
    const L = Math.hypot(b[0] - a[0], b[1] - a[1]);
    for (let i = 1; i < p.length - 1; i++) {   // distância à reta a-b (ou ao ponto a, nas rotas circulares)
      const d = L < 1e-6 ? Math.hypot(p[i][0] - a[0], p[i][1] - a[1]) : Math.abs((b[0] - a[0]) * (a[1] - p[i][1]) - (a[0] - p[i][0]) * (b[1] - a[1])) / L;
      if (d > dm) { dm = d; im = i; }
    }
    if (dm <= tol) return [a, b];
    const e = simplificar(p.slice(0, im + 1), tol), d = simplificar(p.slice(im), tol);
    return e.slice(0, -1).concat(d);
  }
  // tol: quanto se simplifica; passo: grelha onde os pontos ficam presos (assim os troços partilhados coincidem)
  function octilinear(pts, tol = 4, passo = 2) {
    const grelha = v => Math.round(v / passo) * passo;
    const p = simplificar(pts, tol).map(([x, y]) => [grelha(x), grelha(y)]);
    const out = [p[0]];
    for (let i = 1; i < p.length; i++) {
      let [a, b] = [p[i - 1], p[i]]; if (a[0] === b[0] && a[1] === b[1]) continue;
      const inv = a[0] > b[0] || (a[0] === b[0] && a[1] > b[1]); const [u, v] = inv ? [b, a] : [a, b];   // ordem canónica
      const dx = v[0] - u[0], dy = v[1] - u[1], ax = Math.abs(dx), ay = Math.abs(dy);
      const c = ax > ay ? [u[0] + Math.sign(dx) * (ax - ay), u[1]] : [u[0], u[1] + Math.sign(dy) * (ay - ax)];   // reto primeiro, depois 45°
      if (!(c[0] === u[0] && c[1] === u[1]) && !(c[0] === v[0] && c[1] === v[1])) out.push(c);
      out.push(b);
    }
    return out;
  }
  const caminho = p => 'M' + p.map(q => q[0].toFixed(1) + ' ' + q[1].toFixed(1)).join(' L');
  const dist = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]);

  // ---------- dados da interface (o mesmo formato dos dados fictícios) ----------
  const D = { regions: [], authorities: INI.autoridades, routes: [], stops: [], pxToMeters: 7.7 };
  for (const g of INI.regioes) D.regions.push(Object.assign({}, g, { center: PROJ, geoScale: K, chargers: [], parking: [], pois: [], loaded: false, parks: [], river: '', riverLabel: [0, 0], transform: '' }));
  const routesById = {}, stopsById = {};
  for (const r of INI.rotas || []) addRoute(r);
  function addRoute(r) {
    let o = routesById[r.id];
    if (!o) { o = { id: r.id, short: r.short, name: r.name, color: r.color, authority: r.authority, region: r.region || (r.regions || [])[0] || null, timetable: true, stops: [], geo: [], pts: [], svg: '', length: 1, offsets: [] }; routesById[o.id] = o; D.routes.push(o); }
    if (r.regions) o.regions = r.regions;
    if (r.geo && r.geo.length && !o.geo.length) { o.geo = r.geo; o.stops = r.stops || []; o.xy = r.geo.map(g => toXY(g[0], g[1])); o.pts = octilinear(o.xy); o.svg = caminho(o.pts); o.esq = {}; }
    return o;
  }
  function addStop(s, region) {
    let o = stopsById[s.id];
    if (!o) { const [x, y] = toXY(s.geo[0], s.geo[1]); o = { id: s.id, name: s.name, geo: s.geo, x, y, routes: s.routes || [], region: region || (s.regions || [])[0] || null }; stopsById[o.id] = o; D.stops.push(o); }
    return o;
  }
  const withXY = p => Object.assign({}, p, { xy: toXY(p.geo[0], p.geo[1]), x: toXY(p.geo[0], p.geo[1])[0], y: toXY(p.geo[0], p.geo[1])[1] });
  const RG = id => D.regions.find(r => r.id === id);
  const regName = id => (RG(id) || { name: id }).name;
  const authName = id => (D.authorities.find(a => a.id === id) || { name: id }).name;

  // ---------- regiões: carregadas do servidor da primeira vez que são abertas ----------
  const loading = {};
  async function loadRegion(id) {
    const G = RG(id); if (!G) return null;
    if (!loading[id]) loading[id] = get('consulta/regiao', { id }).then(d => {
      d.routes.forEach(r => addRoute(r));
      d.stops.forEach(s => addStop(s, id));
      G.chargers = d.chargers.map(withXY); G.parking = d.parking.map(withXY);
      G.loaded = true; G.semServicoHoje = d.semServicoHoje; G.validade = d.validade; G.temas = d.temas || {};   // temas: autoridade de origem e licença (CON-01)
      return d;
    }).catch(e => { delete loading[id]; throw e; });
    return loading[id];
  }

  // =============== servidor de consulta ===============
  let lugaresCache = [];
  get('consulta/lugares').then(l => { lugaresCache = l; }).catch(() => {});
  const vehCache = { key: '', at: 0, p: null, ultimo: { key: '', data: [] } };   // p: o pedido em curso desta chave; ultimo: a última resposta boa (se um pedido falhar, os veículos não desaparecem)

  // linha que não circula no dia escolhido: diz em que dias circula nesta paragem (em vez de parecer um erro)
  function soOutrosDias(o) {
    const k = (o || []).slice().sort().join(',');
    return ({ 'domingos,sabados': 'Só ao fim de semana', 'sabados': 'Só aos sábados', 'domingos': 'Só aos domingos', 'uteis': 'Só em dias úteis',
      'sabados,uteis': 'Só em dias úteis e sábados', 'domingos,uteis': 'Só em dias úteis e domingos' })[k] || 'Não circula neste dia';
  }
  // a linha passa a ser desenhada no sentido da viagem escolhida (a entrada e a saída ficam em cima dela)
  function usarSentido(opc) {
    const rt = opc && opc.route, pa = opc && opc.path; if (!rt || !pa || !pa.geo || pa.geo.length < 2) return;
    rt.geo = pa.geo; rt.stops = pa.stops.filter(id => stopsById[id]); rt.xy = rt.geo.map(g => toXY(g[0], g[1])); rt.pts = octilinear(rt.xy); rt.svg = caminho(rt.pts); rt.esq = {};
  }
  const consulta = {
    async regiao(regionId) {             // UC01 passo 2
      const G = RG(regionId);
      if (!G || !G.hasData) return { region: G, routes: [], authorities: [], noData: true };
      const d = await loadRegion(regionId);
      const fresh = await get('consulta/regiao', { id: regionId, so: 'proximas' });   // próxima partida sempre atual
      const next = Object.fromEntries(fresh.routes.map(r => [r.id, r]));
      const routes = d.routes.map(r => Object.assign({}, routesById[r.id], { next: (next[r.id] || {}).next, semServicoHoje: (next[r.id] || {}).semServicoHoje, soCircula: (next[r.id] || {}).soCircula }));
      const auths = D.authorities.filter(a => routes.some(r => r.authority === a.id));
      return { region: G, routes, authorities: auths, semServicoHoje: fresh.semServicoHoje, validade: fresh.validade };
    },
    async paragem(stopId, day, maxMin) {   // UC01 passo 4 (maxMin: ate quantos minutos vao os proximos autocarros; sem ele, 30)
      const d = await get('consulta/paragem', Object.assign({ id: stopId, dia: day }, maxMin ? { max: maxMin } : {}));
      const rows = d.rows.map(r => ({ route: routesById[r.route] || { short: '?', color: '#5b646e', name: '' }, headsign: r.headsign, times: r.times, origem: r.origem,
        note: r.headsign === 'Não circula neste dia' ? soOutrosDias(r.outrosDias) : null }));
      let notice = null;
      if (d.semServico) notice = `Nenhuma linha desta paragem tem horários válidos para ${d.date.split('-').reverse().join('-')}.` + (d.validade ? ` Os horários publicados no MAP são válidos até ${d.validade}.` : '');
      const buses = (d.buses || []).filter(b => routesById[b.route]).map(b => Object.assign({}, b, { xy: toXY(b.geo[0], b.geo[1]), dir: 0, updated: b.updated ? new Date(b.updated) : null }));   // UC02: os autocarros mais próximos a chegar, por linha
      return { stop: stopsById[stopId], rows, day, notice, buses };
    },
    async destino(qq, region, geo) {          // UC01 A1 / A2 (geo: ponto clicado no mapa, se o destino foi escolhido assim)
      const d = await get('consulta/destino', Object.assign({ q: qq, regiao: region }, geo ? { dlat: geo[0].toFixed(6), dlng: geo[1].toFixed(6) } : {}));
      if (d.notFound) return { notFound: true };
      await loadRegion(d.region);
      const place = withXY(d.place);
      const routes = d.routes.map(r => Object.assign({}, addRoute(r), { stopName: r.stopName, next: r.next, fromStop: r.fromStop, meters: r.meters }));
      const res = { place, region: d.region, from: d.from, routes, chargers: d.chargers.map(withXY), parking: d.parking.map(withXY) };
      if (d.nearest) res.nearest = d.nearest.map(n => ({ stop: addStop(n.stop, d.region), meters: n.meters, routes: n.routes.map(id => routesById[id]).filter(Boolean) }));
      return res;
    },
    // Destino com origem (como as direções do Google Maps): a origem escrita, ou um ponto clicado no mapa (com a morada)
    async lugar(qq, region) { const d = await get('consulta/lugar', { q: qq, regiao: region }); if (d.notFound) return null; if (d.place.region) await loadRegion(d.place.region); return withXY(d.place); },
    async morada(geo) { const d = await get('consulta/morada', { lat: geo[0].toFixed(6), lng: geo[1].toFixed(6) }); return withXY(d.place); },
    async rota(origem, qq, region, semEcra, geo) {     // melhor linha direta da origem ao destino: entrar, sair e a pé
      const d = await get('consulta/perto', Object.assign({ lat: origem.geo[0].toFixed(6), lng: origem.geo[1].toFixed(6), q: qq, regiao: region, hoje: 1 }, geo ? { dlat: geo[0].toFixed(6), dlng: geo[1].toFixed(6) } : {}), semEcra);
      if (d.notFound || d.none) return null;
      if (d.place.region) await loadRegion(d.place.region);
      const opc = o => ({ route: routesById[o.route], headsign: o.headsign, stop: addStop(o.stop, origem.region), destStop: addStop(o.destStop, d.place.region), meters: o.meters, next: o.next, nextPlan: o.nextPlan, nexts: o.nexts, arrive: o.arrive, destMeters: o.destMeters, path: o.path, walkIn: o.walkIn, walkOut: o.walkOut, walkInSecs: o.walkInSecs, walkOutSecs: o.walkOutSecs, busSecs: o.busSecs, fare: o.fare });
      const melhor = opc(d); melhor.aPe = d.aPe || null; melhor.outras = (d.outras || []).map(o => { addRoute(o.info); return opc(o); }); 
      usarSentido(melhor);
      return melhor;
    },
    usarSentido,
    async caminho(a, b) {   // caminho a pé pelas ruas entre dois pontos [lat, lng]; null se o serviço de rotas não respondeu
      const d = await get('consulta/caminho', { la1: a[0].toFixed(6), ln1: a[1].toFixed(6), la2: b[0].toFixed(6), ln2: b[1].toFixed(6) });
      return d.none ? null : d;
    },
    async pertoDeMim(me, qq, region) {   // UC03 passo 4 (+A2)
      if (!me) return { notFound: true };
      const [lat, lng] = toLL(me[0], me[1]);
      const d = await get('consulta/perto', { lat: lat.toFixed(6), lng: lng.toFixed(6), q: qq, regiao: region, hoje: 1 });   // a mesma regra do Destino: só viagens de hoje e só se compensar face a ir a pé (medido pelas ruas)
      if (d.notFound) return { notFound: true };
      await loadRegion(region);
      const place = withXY(d.place);
      if (d.none) return { place, none: true, routes: (d.routes || []).map(r => addRoute(r)) };
      const res = { place, route: routesById[d.route], dir: 0, headsign: d.headsign, stop: addStop(d.stop, region), destStop: addStop(d.destStop, d.place.region || region), meters: d.meters, next: d.next, nextPlan: d.nextPlan, nexts: d.nexts,
        arrive: d.arrive, destMeters: d.destMeters, path: d.path, walkIn: d.walkIn, walkOut: d.walkOut, walkInSecs: d.walkInSecs, walkOutSecs: d.walkOutSecs, busSecs: d.busSecs, fare: d.fare };
      usarSentido(res);   // a linha é desenhada no sentido em que se viaja
      return res;
    },
    async veiculos(routeIds) {           // UC02: o servidor calcula as posições planeadas e junta as observadas
      const key = routeIds.join(',');
      if (key === vehCache.key && vehCache.p && Date.now() - vehCache.at < 1000) return vehCache.p;   // o mesmo pedido (ainda em curso ou de há menos de 1 s): nunca devolve os veículos de outras rotas
      vehCache.key = key; vehCache.at = Date.now();
      const p = (async () => {
        const vs = await get('consulta/veiculos', { rotas: key }).catch(() => null);
        if (vs === null) return vehCache.ultimo.key === key ? vehCache.ultimo.data : [];   // o pedido falhou: mantém os últimos veículos destas rotas
        const data = vs.filter(v => routesById[v.route]).map(v => Object.assign(v, { xy: toXY(v.geo[0], v.geo[1]), dir: 0, updated: v.updated ? new Date(v.updated) : null }));
        vehCache.ultimo = { key, data };
        return data;
      })();
      vehCache.p = p;
      return p;
    },
    lugares(region) {
      if (!region) return lugaresCache;
      const sfx = ' · ' + regName(region);
      return lugaresCache.filter(n => n.endsWith(sfx)).map(n => n.slice(0, -sfx.length));
    },
    importacao(region) { const G = RG(region); return G && G.importacao ? G.importacao : null; },
  };

  // =============== servidor de gestão ===============
  const gestao = {
    async testar(f) { return post('gestao/testar', { kind: f.kind, authority: f.authority, url: f.url, simulated: !!f.simulated }); },   // UC04 passos 2–3
    async ativar(f) { return post('gestao/ativar', { kind: f.kind, authorityId: f.authorityId, url: f.url, simulated: !!f.simulated }); },   // UC04 passos 4–5
    async desligar(id) { return post('gestao/desligar', { id }); },   // UC04 A3
    async ligar(id) { return post('gestao/ligar', { id }); },
    pararEnvio() {}, retomarEnvio() {},   // só existem no gateway simulado da demonstração
    async fornecimentos() {               // UC05 passo 2
      const l = await get('gestao/fornecimentos').catch(() => []);
      return l.map(s => Object.assign(s, { lastSeen: s.lastIso ? new Date(s.lastIso).getTime() : Date.now(), sending: s.state === 'a atualizar' }));
    },
    async novoTeste(id) { return post('gestao/novoTeste', { id }); },   // UC05 passo 4
  };

  // =============== suporte (UC06) ===============
  const suporte = {
    async abrirPedido(p) { return post('suporte/pedido', { modelo: p.modelo, texto: p.texto, email: p.email, nome: p.nome, topic: p.topic }); },
  };

  // UC03 passo 3: localização do dispositivo (só para esta consulta; não é guardada nem enviada a mais nada)
  // Pede sempre autorização antes de usar a localização (cada vez, não só a primeira): Permitir / Agora não.
  function pedirAutorizacao() {
    return new Promise(resolve => {
      const ov = document.createElement('div');
      ov.style.cssText = 'position:fixed;inset:0;background:rgba(27,32,38,.45);z-index:100000;display:flex;align-items:center;justify-content:center;font-family:Barlow,sans-serif';
      ov.innerHTML = '<div role="dialog" aria-modal="true" aria-labelledby="gt-loc-t" style="background:#fffefb;border:2px solid #1b2026;max-width:360px;width:calc(100% - 32px);padding:20px 22px;box-shadow:0 8px 28px rgba(0,0,0,.3)">'
        + '<h2 id="gt-loc-t" style="margin:0 0 8px;font-size:18px;color:#1b2026">Permite usar a sua localização?</h2>'
        + '<p style="margin:0 0 16px;font-size:14px;line-height:1.4;color:#1b2026">O GeoTransit quer usar a localização do seu dispositivo só para esta consulta. Não é guardada nem enviada a mais ninguém.</p>'
        + '<div style="display:flex;gap:8px;justify-content:flex-end"><button type="button" data-n style="padding:9px 16px;border:2px solid #1b2026;background:#fffefb;color:#1b2026;font:600 14px Barlow,sans-serif;cursor:pointer">Agora não</button>'
        + '<button type="button" data-s style="padding:9px 16px;border:2px solid #1b2026;background:#1b2026;color:#fffefb;font:600 14px Barlow,sans-serif;cursor:pointer">Permitir</button></div></div>';
      const fim = ok => { document.removeEventListener('keydown', tecla, true); ov.remove(); resolve(ok); };
      const tecla = e => { if (e.key === 'Escape') { e.preventDefault(); fim(false); } };
      ov.querySelector('[data-s]').onclick = () => fim(true); ov.querySelector('[data-n]').onclick = () => fim(false);
      document.addEventListener('keydown', tecla, true); document.body.appendChild(ov); ov.querySelector('[data-s]').focus();
    });
  }
  // Localização do utilizador em cache: só na memória desta página (perde-se ao atualizar, e então volta a perguntar); nunca vai para o servidor. Dura 5 min.
  const CACHE_MS = 300000; let cacheLoc = null;
  const lerLoc = () => cacheLoc;
  const guardarLoc = c => { cacheLoc = Object.assign({ t: Date.now() }, c); };
  const comoResultado = c => ({ xy: toXY(c.ll[0], c.ll[1]), region: c.region, longe: c.longe });
  async function localizar(opcoes) {   // opcoes.jaAutorizou: o utilizador já disse que sim no painel («Como chegar»), por isso não se mostra a pergunta outra vez
    const c = lerLoc();
    if (c && Date.now() - c.t < CACHE_MS) return comoResultado(c);   // posição recente em cache: instantâneo
    if (!(opcoes && opcoes.jaAutorizou) && !c && !(await pedirAutorizacao())) return null;   // já autorizou antes (há cache): não pergunta
    const pedido = new Promise(resolve => {
      if (!navigator.geolocation) return resolve(null);
      navigator.geolocation.getCurrentPosition(p => {
        const ll = [p.coords.latitude, p.coords.longitude];
        let best = null, bd = Infinity;   // a região com dados mais perto
        for (const g of D.regions.filter(g => g.hasData)) { const d = Math.hypot(ll[0] - g.cityCenter[0], (ll[1] - g.cityCenter[1]) * 0.75); if (d < bd) { bd = d; best = g; } }
        const r = { ll, region: best && best.id, longe: bd > 0.25 };   // ~25 km
        guardarLoc(r); resolve(comoResultado(r));
      }, () => resolve(null), { enableHighAccuracy: false, timeout: 8000, maximumAge: 300000 });
    });
    return window.GTCarregar ? GTCarregar.durante(pedido) : pedido;   // enquanto o telemóvel procura a posição (se demorar mais de 400 ms): o ecrã de carregamento
  }
  const temLocalizacao = () => !!lerLoc();

  window.GT = { D, routesById, stopsById, consulta, gestao, suporte, clock, minutesNow, dayType, hhmm, meters: px => Math.round(px * D.pxToMeters / 10) * 10, dist, authName, forced, regName,
    real: true, toXY, toLL, localizar, temLocalizacao, loadRegion,
    // esquema 45° ao zoom atual (f = unidades por píxel): afastado, mais simplificado e numa grelha mais larga; perto, com mais detalhe
    esquema(r, f) {
      if (!r.xy) return r.pts || [];
      const n = Math.round(Math.log(Math.max(f, 0.05)) / Math.log(1.5)), F = Math.pow(1.5, n);
      if (!r.esq[n]) r.esq[n] = octilinear(r.xy, 7 * F, 3 * F);
      return r.esq[n];
    },
    limites(ids) {   // retângulo das rotas, em xy (para ajustar o esquema)
      const ps = ids.flatMap(id => (routesById[id] || {}).pts || []); if (!ps.length) return null;
      const xs = ps.map(p => p[0]), ys = ps.map(p => p[1]); return [Math.min(...xs), Math.min(...ys), Math.max(...xs), Math.max(...ys)];
    } };
})();
