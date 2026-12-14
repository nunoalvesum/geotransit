/* GeoTransit · demonstração
   Simula os dois servidores do M2 (consulta e gestão) e a ingestão, no próprio browser.
   Todos os dados são FICTÍCIOS (demonstracao/dados-ficticios.js). Na versão final, estas funções passam a ser
   pedidos HTTP aos servidores Java (DC9), que leem a base de dados MySQL (DC13). */
(function () {
  const D = window.GT_DATA;
  const routesById = Object.fromEntries(D.routes.map(r => [r.id, r]));
  const stopsById = Object.fromEntries(D.stops.map(s => [s.id, s]));
  const wait = (ms = 120) => new Promise(r => setTimeout(r, ms));

  // ---------- relógio (com ?hora=HH:MM para testar, p. ex. ?hora=23:30) ----------
  const q = new URLSearchParams(location.search);
  const forced = q.get('hora');
  const t0 = Date.now();
  function clock() {
    const d = new Date();
    if (forced && /^\d{1,2}:\d{2}$/.test(forced)) {
      const [h, m] = forced.split(':').map(Number);
      const el = (Date.now() - t0) / 1000;
      d.setHours(h, m, 0, 0); d.setSeconds(d.getSeconds() + el);
    }
    return d;
  }
  const minutesNow = () => { const d = clock(); return d.getHours() * 60 + d.getMinutes() + d.getSeconds() / 60; };
  function dayType(d = clock()) { const w = d.getDay(); return w === 0 ? 'domingos' : w === 6 ? 'sabados' : 'uteis'; }
  const hhmm = m => { m = Math.round(m); const h = Math.floor(m / 60) % 24; return String(h).padStart(2, '0') + ':' + String(m % 60).padStart(2, '0'); };

  // ---------- horários (fictícios) ----------
  function departures(r, day, forSim = false) {
    if (!r.timetable && !forSim) return [];
    let hw = r.headway;
    if (day === 'sabados') hw = Math.round(hw * 1.5);
    if (day === 'domingos') { if (['21', '24', '60'].includes(r.id)) return []; hw = hw * 2; }
    const out = []; for (let t = r.first; t <= r.last; t += hw) out.push(t); return out;
  }
  const duration = r => r.length * r.minutesPerPx;
  // dir 0: origem → destino; dir 1: destino → origem
  const offsetAt = (r, i, dir) => dir === 0 ? r.offsets[i] : r.length - r.offsets[i];
  function timesAtStop(r, stopId, dir, day) {
    const i = r.stops.indexOf(stopId); if (i < 0) return [];
    if (dir === 0 && i === r.stops.length - 1) return [];
    if (dir === 1 && i === 0) return [];
    return departures(r, day).map(d => d + offsetAt(r, i, dir) * r.minutesPerPx);
  }
  function nextAt(r, stopId, dir, n = 1, day = dayType()) {
    const now = minutesNow();
    return timesAtStop(r, stopId, dir, day).filter(t => t >= now).slice(0, n);
  }
  const headsign = (r, dir) => stopsById[dir === 0 ? r.stops[r.stops.length - 1] : r.stops[0]].name;

  // ---------- fornecimentos (estado da gestão / ingestão) ----------
  const supplies = [
    { id: 'map-braga', kind: 'MAP', name: 'MAP · rotas, paragens, horários e temas', authority: 'braga', state: 'a atualizar', last: '09-12-2026 06:00', validity: '21-12-2026', validityWarn: true,
      lastError: { when: '09-12-2026 06:00', file: 'stops.txt', line: 214, field: 'stop_lat', reason: 'Paragem sem coordenadas. O dado foi posto de lado e não aparece no mapa.' } },
    { id: 'gw-braga', kind: 'Gateway', name: 'Gateway dos autocarros', authority: 'braga', state: 'a atualizar', sending: true, lastSeen: Date.now(), feeds: 'observado' },
    { id: 'map-barcelos', kind: 'MAP', authority: 'barcelos', state: 'a atualizar', last: '09-12-2026 06:00', validity: '31-03-2027' },
    { id: 'map-famalicao', kind: 'MAP', authority: 'famalicao', state: 'a atualizar', last: '09-12-2026 06:00', validity: '30-06-2027' },
    { id: 'gw-sim', kind: 'Gateway simulado', name: 'Gateway simulado (ambiente de teste)', authority: 'famalicao', simulated: true, state: 'a atualizar', sending: true, lastSeen: Date.now(), feeds: 'simulado' },
    { id: 'map-guimaraes', kind: 'MAP', authority: 'guimaraes', state: 'sem ligação', last: '08-12-2026 06:00', validity: '28-02-2027',
      lastError: { when: '09-12-2026 06:00', reason: 'A API do MAP não respondeu ao pedido de importação. O mapa continua com a última versão válida (08-12-2026 06:00). Nova tentativa automática dentro de 5 min.' } },
    { id: 'map-viana', kind: 'MAP', authority: 'viana', state: 'a atualizar', last: '09-12-2026 06:00', validity: '15-12-2026', validityWarn: true },
    { id: 'map-outra', kind: 'MAP', name: 'MAP · conjuntos da autoridade', authority: 'outra', state: 'sem ligação', last: '—', validity: '—',
      lastError: { when: '09-12-2026 06:00', reason: 'A API do MAP não respondeu ao pedido de importação. Esta autoridade ainda não tem dados publicados.' } },
  ];
  const regionOfAuth = id => (D.authorities.find(a => a.id === id) || {}).region;
  const authName = id => (D.authorities.find(a => a.id === id) || { name: id }).name;
  setInterval(() => {   // vigilância do fornecimento (FUN-06: 60 s sem dados válidos → desatualizado)
    const now = Date.now();
    for (const s of supplies) {
      if (s.kind.startsWith('Gateway') && s.state !== 'desligado') {
        if (s.sending) s.lastSeen = now;
        if (!s.sending && now - s.lastSeen > 60000 && s.state === 'a atualizar') s.state = 'desatualizado';
        if (s.sending && s.state === 'desatualizado') s.state = 'a atualizar';
      }
    }
  }, 1000);
  function feedActive(type, region) {
    const s = supplies.find(x => x.feeds === type && regionOfAuth(x.authority) === region);
    return !!s && s.state === 'a atualizar';
  }

  // ---------- veículos ----------
  function seeded(n) { const x = Math.sin(n * 9301 + 49297) * 233280; return x - Math.floor(x); }
  function pointAt(r, dist) {
    const p = r.pts; let acc = 0;
    const total = p.reduce((a, _, i) => i ? a + Math.hypot(p[i][0] - p[i - 1][0], p[i][1] - p[i - 1][1]) : 0, 0);
    dist = Math.max(0, Math.min(1, dist / r.length)) * total;
    for (let i = 1; i < p.length; i++) {
      const L = Math.hypot(p[i][0] - p[i - 1][0], p[i][1] - p[i - 1][1]);
      if (acc + L >= dist) { const t = (dist - acc) / L; return [p[i - 1][0] + (p[i][0] - p[i - 1][0]) * t, p[i - 1][1] + (p[i][1] - p[i - 1][1]) * t]; }
      acc += L;
    }
    return p[p.length - 1];
  }
  function geoAt(r, dist) {
    const g = r.geo; const f = Math.max(0, Math.min(1, dist / r.length)) * (g.length - 1);
    const i = Math.min(g.length - 2, Math.floor(f)), t = f - i;
    return [g[i][0] + (g[i + 1][0] - g[i][0]) * t, g[i][1] + (g[i + 1][1] - g[i][1]) * t];
  }
  function vehicles(routeIds) {
    const now = minutesNow(), day = dayType(), out = [];
    for (const id of routeIds) {
      const r = routesById[id]; const dur = duration(r);
      let type = r.dynamic;                                 // tipo do fornecimento da rota
      if (type !== 'planeado' && !feedActive(type, r.region)) type = 'planeado';   // UC02 A1
      if (type === 'planeado' && !r.timetable) continue;   // sem dinâmicos nem horário: não há posição
      for (const dep of departures(r, day, type !== 'planeado')) {
        for (const dir of [0, 1]) {
          const key = r.id.length * 1000 + dep * 2 + dir;
          const delay = type === 'observado' ? Math.round(seeded(key) * 5 - 1) : 0;   // min
          const el = now - dep - delay; if (el < 0 || el > dur) continue;
          const along = el / r.minutesPerPx;
          const dist = dir === 0 ? along : r.length - along;
          let nextIdx = -1;
          if (dir === 0) nextIdx = r.offsets.findIndex(o => o > along);
          else { for (let i = r.offsets.length - 1; i >= 0; i--) if (r.length - r.offsets[i] > along) { nextIdx = i; break; } }
          const ageS = type === 'planeado' ? null : Math.floor(seeded(key + Math.floor(Date.now() / 10000)) * 10);
          out.push({ id: `${r.id}-${dep}-${dir}`, route: r.id, dir, headsign: headsign(r, dir), type, delay: type === 'observado' ? delay : null,
            xy: pointAt(r, dist), geo: geoAt(r, dist), nextStop: nextIdx >= 0 ? stopsById[r.stops[nextIdx]].name : '—',
            updated: ageS === null ? null : new Date(clock().getTime() - ageS * 1000) });
        }
      }
    }
    return out;
  }

  // ---------- geometria ----------
  const dist = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]);
  const meters = px => Math.round(px * D.pxToMeters / 10) * 10;
  const NEAR = 45;   // px: até onde uma paragem "serve" um destino (fictício)
  const regName = id => D.regions.find(r => r.id === id).name;
  function allPlaces(region) {
    const out = [];
    for (const g of D.regions) {
      if (region && g.id !== region) continue;
      g.pois.forEach(p => out.push({ name: p.name, xy: [p.x, p.y], kind: 'poi', region: g.id }));
    }
    const seen = new Set();
    D.stops.forEach(s => { if (region && s.region !== region) return; const k = s.region + s.name; if (!seen.has(k)) { seen.add(k); out.push({ name: s.name, xy: [s.x, s.y], kind: 'paragem', id: s.id, region: s.region }); } });
    return out;
  }
  function placeByName(q, region) {
    q = (q || '').trim().toLowerCase(); if (!q) return null;
    let reg = region;
    if (q.includes(' · ')) { const [n, r] = q.split(' · '); q = n.trim(); const g = D.regions.find(x => x.name.toLowerCase() === r.trim()); if (g) reg = g.id; }
    const all = allPlaces(reg);
    return all.find(p => p.name.toLowerCase() === q) || all.find(p => p.name.toLowerCase().includes(q)) || null;
  }

  // =============== API do servidor de consulta ===============
  const consulta = {
    async regiao(regionId) {             // UC01 passo 2
      await wait();
      const reg = D.regions.find(r => r.id === regionId);
      const auths = D.authorities.filter(a => a.region === regionId);
      if (!reg || !reg.hasData) return { region: reg, routes: [], authorities: auths, noData: true };
      const routes = D.routes.filter(r => r.region === regionId && auths.some(a => a.id === r.authority && a.published)).map(r => {
        const nx = r.timetable ? [0, 1].flatMap(dir => nextAt(r, r.stops[dir === 0 ? 0 : r.stops.length - 1], dir)).sort((a, b) => a - b)[0] : null;
        return { ...r, next: nx == null ? null : hhmm(nx) };
      });
      return { region: reg, routes, authorities: auths };
    },
    async paragem(stopId, day) {         // UC01 passo 4
      await wait();
      const s = stopsById[stopId]; const now = minutesNow(); const today = day === dayType();
      const rows = [];
      for (const rid of s.routes) {
        const r = routesById[rid];
        for (const dir of [0, 1]) {
          const ts = timesAtStop(r, stopId, dir, day);
          if (!r.timetable) { if (dir === 0) rows.push({ route: r, headsign: 'Ambos os sentidos', times: null }); continue; }
          if ((dir === 0 && r.stops.indexOf(stopId) === r.stops.length - 1) || (dir === 1 && r.stops.indexOf(stopId) === 0)) continue;
          const next = (today ? ts.filter(t => t >= now) : ts).slice(0, 4).map(hhmm);
          rows.push({ route: r, headsign: headsign(r, dir), times: next });
        }
      }
      return { stop: s, rows, day };
    },
    async destino(q, region) {           // UC01 A1 / A2
      await wait();
      const place = placeByName(q, region); if (!place) return { notFound: true };
      const G = D.regions.find(g => g.id === place.region);
      const near = D.stops.filter(s => s.region === place.region && dist([s.x, s.y], place.xy) <= NEAR);
      const routeIds = [...new Set(near.flatMap(s => s.routes))];
      const chargers = G.chargers.filter(p => dist([p.x, p.y], place.xy) < 140); const parking = G.parking.filter(p => dist([p.x, p.y], place.xy) < 160);
      if (!routeIds.length) {
        const nearest = D.stops.filter(s => s.region === place.region && s.routes.length).map(s => ({ s, d: dist([s.x, s.y], place.xy) })).sort((a, b) => a.d - b.d).slice(0, 3)
          .map(({ s, d }) => ({ stop: s, meters: meters(d), routes: s.routes.map(id => routesById[id]) }));
        return { place, region: place.region, routes: [], nearest, chargers, parking };
      }
      const routes = routeIds.map(id => {
        const r = routesById[id]; const st = near.filter(s => s.routes.includes(id)).sort((a, b) => dist([a.x, a.y], place.xy) - dist([b.x, b.y], place.xy))[0];
        const nx = r.timetable ? [0, 1].flatMap(dir => nextAt(r, st.id, dir)).sort((a, b) => a - b)[0] : null;
        return { ...r, stopName: st.name, next: nx == null ? null : hhmm(nx) };
      });
      return { place, region: place.region, routes, chargers, parking };
    },
    async pertoDeMim(me, q, region) {    // UC03 passo 4 (+A2)
      await wait(250);
      const place = placeByName(q, region); if (!place) return { notFound: true };
      let best = null;
      for (const r of D.routes.filter(r => r.region === region)) {
        for (const dir of [0, 1]) {
          const order = dir === 0 ? r.stops.map((_, i) => i) : r.stops.map((_, i) => r.stops.length - 1 - i);
          const pos = order.map(i => stopsById[r.stops[i]]);
          const di = pos.findIndex(s => dist([s.x, s.y], place.xy) <= NEAR);
          if (di <= 0) continue;
          for (let k = 0; k < di; k++) {              // a entrada fica antes do destino, no sentido da rota
            const s = pos[k]; const walk = dist([s.x, s.y], me);
            const nx = r.timetable ? nextAt(r, s.id, dir)[0] : undefined;
            const score = walk + (nx === undefined ? 60 : 0);   // prefere rotas com próxima partida conhecida
            if (!best || score < best.score) best = { route: r, dir, stop: s, walk, next: nx, destStop: pos[di], score };
          }
        }
      }
      if (!best) {
        const d = await consulta.destino(q, region);
        return { place, none: true, routes: d.routes };
      }
      return { place, route: best.route, dir: best.dir, headsign: headsign(best.route, best.dir), stop: best.stop, destStop: best.destStop,
        meters: meters(best.walk), next: best.next == null ? null : hhmm(best.next) };
    },
    async veiculos(routeIds) { return vehicles(routeIds); },   // UC02 (ligação persistente na versão final)
    lugares(region) { return allPlaces(region).map(p => region ? p.name : `${p.name} · ${regName(p.region)}`); },
    importacao(region) { const s = supplies.find(x => x.kind === 'MAP' && regionOfAuth(x.authority) === region); return s ? { last: s.last, state: s.state } : null; },
  };

  // =============== API do servidor de gestão ===============
  let ticketN = 41;
  const gestao = {
    async testar(f) {                     // UC04 passos 2–3 (+A1)
      await wait(900);
      if (f.kind === 'MAP') {
        if (!f.authority) return { ok: false, reason: 'Falta indicar a autoridade.' , field: 'authority'};
        return { ok: true, sample: { datasets: ['GTFS · rotas, paragens e horários', 'Tema · carregadores'] } };
      }
      if (!/^https:\/\//i.test(f.url || '')) return { ok: false, field: 'url', reason: 'O endereço tem de começar por https:// (as ligações usam HTTPS com TLS 1.2 ou superior).' };
      if (f.kind === 'GTFS' && !/erro|falha|offline/i.test(f.url)) return { ok: true, sample: { datasets: ['Ficheiro GTFS · application/zip · atualizado em hoje'] } };
      if (/erro|falha|offline/i.test(f.url)) return { ok: false, field: 'url', reason: 'A fonte não respondeu ao pedido de ligação (tempo esgotado ao fim de 10 s).' };
      if (!f.secret) return { ok: false, field: 'secret', reason: 'A fonte recusou a ligação: falta a credencial.' };
      const vs = vehicles(D.routes.map(r => r.id)).filter(v => f.simulated ? v.type === 'simulado' || true : true);
      return { ok: true, sample: { vehicles: Math.max(3, Math.round(vs.length / 4)), trips: Math.max(2, Math.round(vs.length / 6)) } };
    },
    async ativar(f) {                     // UC04 passos 4–5
      await wait(400);
      const s = { id: 'new-' + Date.now(), kind: f.kind === 'MAP' ? 'MAP' : f.kind === 'GTFS' ? 'GTFS direto' : (f.simulated ? 'Gateway simulado' : 'Gateway'), name: f.kind === 'MAP' ? 'MAP · conjuntos escolhidos' : f.kind === 'GTFS' ? 'GTFS direto' : (f.simulated ? 'Gateway simulado' : 'Gateway'),
        authority: f.authorityId, simulated: !!f.simulated, state: 'a atualizar', sending: true, lastSeen: Date.now(), last: 'agora', validity: '—', isNew: true };
      supplies.push(s); return s;
    },
    async desligar(id) { await wait(); const s = supplies.find(x => x.id === id); s.state = 'desligado'; s.sending = false; return s; },   // UC04 A3
    async ligar(id) { await wait(); const s = supplies.find(x => x.id === id); s.state = 'a atualizar'; s.sending = true; s.lastSeen = Date.now(); return s; },
    pararEnvio(id) { const s = supplies.find(x => x.id === id); s.sending = false; s.stoppedAt = Date.now(); },
    retomarEnvio(id) { const s = supplies.find(x => x.id === id); s.sending = true; },
    async fornecimentos() { await wait(); return supplies.map(s => ({ ...s, authorityName: authName(s.authority) })); },   // UC05 passo 2
    async novoTeste(id) {                 // UC05 passo 4 (reutiliza o teste do UC04)
      await wait(1200); const s = supplies.find(x => x.id === id);
      if (s.authority === 'outra') return { ok: false, reason: 'A fonte continua sem responder.' };
      return { ok: true, reason: 'A fonte respondeu ao teste.' };
    },
  };

  // =============== suporte (UC06) ===============
  const suporte = {
    async abrirPedido(p) { await wait(300); ticketN += 1; return { numero: `GT-2026-${String(ticketN).padStart(5, '0')}` }; },
  };

  window.GT = { D, routesById, stopsById, consulta, gestao, suporte, clock, minutesNow, dayType, hhmm, meters, dist, authName, forced, regName };
})();
