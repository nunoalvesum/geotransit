/* ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
 Pacote(s) (M2):   Consulta do mapa; Veiculos em movimento; Paragem de entrada (desenha o mapa destas interfaces)
 Papel (pattern):  Layers: camada de apresentacao (interfaces; no: browser do utilizador)
 UC folha (M2 s.10): 1.1, 1.4, 2.1, 3.1
 Objetos proprios:  {0a.1.1.i}, {0a.1.4.i}, {0a.2.1.i}, {0a.3.1.i} (desenho: regioes, paragens, linhas, veiculos)
 De outros UC:      -
 Requisitos (M1):  FUN-03, FUN-05, FUN-08, FUN-09, INT-06, INT-12
 Decisoes (M2):    DC10
 ---------------------------------------------------------------------------------------------------------------------- */
/* Desenho do mapa: esquema a 45° (SVG) ou traçado geográfico sobre OpenStreetMap (Leaflet).
   Apoio gráfico de UC01, UC02 e UC03 (sem objeto próprio do 4SRS). */
(function () {
  const { D, routesById, stopsById, regName } = window.GT;
  const NS = 'http://www.w3.org/2000/svg';
  const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

  // ---------------- esquema (SVG) ----------------
  const svg = document.getElementById('svgmap');
  let opts = {}, mode = 'geo';   // o mapa geográfico é o predefinido; o esquema 45° é a segunda opção
  let vb = { x: 0, y: 0, w: 1000, h: 760 };
  const real = () => !!(window.GT && GT.real);
  // paragens de uma linha que ficam em cima do traçado desenhado (até 45 m): as de variantes que passam noutras ruas não aparecem soltas no mapa
  const cacheLinha = {};
  function naLinha(rid, s) {
    if (!s.routes.includes(rid)) return false;
    const r = (window.GT && GT.routesById || {})[rid]; if (!r || !r.geo || r.geo.length < 2 || !s.geo) return true;
    let c = cacheLinha[rid]; if (!c || c._g !== r.geo) c = cacheLinha[rid] = { _g: r.geo };   // o desenho da linha mudou: volta a calcular
    if (s.id in c) return c[s.id];
    const kx = 111320 * Math.cos(s.geo[0] * Math.PI / 180), ky = 110540, px = s.geo[1] * kx, py = s.geo[0] * ky; let best = Infinity;
    for (let i = 1; i < r.geo.length && best > 45; i++) {
      const ax = r.geo[i - 1][1] * kx, ay = r.geo[i - 1][0] * ky, dx = r.geo[i][1] * kx - ax, dy = r.geo[i][0] * ky - ay, l2 = dx * dx + dy * dy;
      const t = l2 ? Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2)) : 0; best = Math.min(best, Math.hypot(px - ax - t * dx, py - ay - t * dy));
    }
    return (c[s.id] = best <= 45);
  }
  // com dados reais, números, paragens e espessuras ficam do mesmo tamanho no ecrã em qualquer zoom (f = unidades por píxel)
  let f = 1, redesenho = 0;
  const escala = () => real() ? vb.w / Math.max(1, svg.clientWidth || 1000) : 1;
  const sc = (x, y) => f === 1 ? '' : ` transform="translate(${x} ${y}) scale(${f.toFixed(4)}) translate(${-x} ${-y})"`;
  const nse = () => real() ? ' vector-effect="non-scaling-stroke"' : '';
  // fundo do esquema: grelha de pontos discreta que acompanha o arrastar e o zoom (o espaçamento fica sempre entre ~18 e ~36 px no ecrã)
  const fundo = () => {
    const cw = svg.clientWidth, ch = svg.clientHeight; if (!cw || !ch) return;
    const s = Math.min(cw / vb.w, ch / vb.h), g = Math.pow(2, Math.round(Math.log2(26 / s))) * s;
    const x0 = (cw - vb.w * s) / 2 - vb.x * s, y0 = (ch - vb.h * s) / 2 - vb.y * s, m = (a) => ((a % g) + g) % g;
    svg.style.backgroundSize = `${g}px ${g}px`; svg.style.backgroundPosition = `${m(x0) - g / 2}px ${m(y0) - g / 2}px`;
  };
  addEventListener('resize', fundo);
  const setVB = () => {
    svg.setAttribute('viewBox', `${vb.x} ${vb.y} ${vb.w} ${vb.h}`); fundo();
    if (real() && mode === 'esquema' && Math.abs(escala() - f) / f > 0.02) { cancelAnimationFrame(redesenho); redesenho = requestAnimationFrame(() => drawSchema()); }
  };
  setVB();

  function zoom(f, cx = vb.x + vb.w / 2, cy = vb.y + vb.h / 2) {
    const real = window.GT && GT.real;   // com dados reais as regiões são maiores: deixa afastar e aproximar mais
    const nw = Math.min(real ? 5000 : 1400, Math.max(real ? 20 : 180, vb.w * f)); const k = nw / vb.w;   // dados reais: deixa aproximar bem mais (antes parava a 40; agora a 20)
    vb = { x: cx - (cx - vb.x) * k, y: cy - (cy - vb.y) * k, w: nw, h: vb.h * k }; setVB();
  }
  function fit() {
    const b = window.GT && GT.real && GT.limites ? GT.limites(opts.routes || []) : null;
    if (b) {   // dados reais: ajusta às rotas mostradas, com margem, mantendo a proporção 1000 x 760
      const m = 30, w = Math.max(b[2] - b[0] + 2 * m, 200), h = Math.max(b[3] - b[1] + 2 * m, 152), k = Math.max(w / 1000, h / 760);
      const cx = (b[0] + b[2]) / 2, cy = (b[1] + b[3]) / 2; vb = { x: cx - 500 * k, y: cy - 380 * k, w: 1000 * k, h: 760 * k };
    } else vb = { x: 0, y: 0, w: 1000, h: 760 };
    setVB();
  }
  // esquema: anima o viewBox até "fim" (zoom em escala logarítmica, o centro acompanha)
  function animarVB(fim, dur = 850) {
    const ini = { ...vb }, t0 = performance.now(), cx = fim.x + fim.w / 2, cy = fim.y + fim.h / 2;
    const ease = t => t < .5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
    cancelAnimationFrame(voo);
    (function passo() {
      const t = Math.min(1, (performance.now() - t0) / dur), e = ease(t);
      const lw = Math.exp(Math.log(ini.w) + (Math.log(fim.w) - Math.log(ini.w)) * e), lh = lw * fim.h / fim.w;
      const icx = ini.x + ini.w / 2 + (cx - ini.x - ini.w / 2) * e, icy = ini.y + ini.h / 2 + (cy - ini.y - ini.h / 2) * e;
      vb = { x: icx - lw / 2, y: icy - lh / 2, w: lw, h: lh }; setVB();
      if (t < 1) voo = requestAnimationFrame(passo);
    })();
  }
  // guardar a vista antes de procurar um destino, e voltar a ela (com animação) quando se fecha o destino
  const vistasGuardadas = {};   // vista(s) guardada(s): '' é a do Destino; 'veh' é a de antes de escolher um autocarro (fica guardada até voltar a ser guardada)
  function guardarVista(k) { vistasGuardadas[k || ''] = mode === 'esquema' ? { mode, vb: { ...vb } } : lmap ? { mode, c: lmap.getCenter(), z: lmap.getZoom() } : null; }
  function voltarVista(k) {
    k = k || ''; const v = vistasGuardadas[k]; if (k === '') vistasGuardadas[k] = null;
    if (!v || v.mode !== mode) return window.GTMap.fit();
    if (mode === 'esquema') animarVB(v.vb);
    else if (k === 'linha' && v.z > lmap.getZoom() && lmap.getBounds().contains(v.c)) lmap.flyTo(v.c, v.z, { duration: 1.6, easeLinearity: 0.2 });   // tirar a linha: volta a aproximar devagar onde estava (ex.: a sua posição)
    else lmap.setView(v.c, v.z, { animate: true, duration: 0.8, easeLinearity: 0.2 });   // sem o voo que afastava muito
  }
  // voar até um ponto (ex.: o destino encontrado)
  function focusPonto(pl, zoom, dur) {   vistaAuto = false;   // pl: lugar com xy (e geo, nos dados reais)
    const xy = pl.xy;
    if (mode === 'esquema') { const w = real() ? 220 : 500, h = w * 0.76; animarVB({ x: xy[0] - w / 2, y: xy[1] - h / 2, w, h }); }
    else if (lmap) {
      const alvo = pl.geo || xyToLL(xy[0], xy[1]), z = zoom || 15.5, z0 = lmap.getZoom(), t = dur || 0.8, op = { animate: true, easeLinearity: 0.2 };
      if (z > z0 && lmap.getBounds().contains(alvo)) { lmap.flyTo(alvo, z, { duration: t, easeLinearity: 0.2 }); return; }   // o ponto já está à vista: aproxima devagar e sem afastar (ex.: «Aqui perto»)
      if (z - z0 > 3.5) {   // zoom grande: em dois tempos (o Leaflet só anima até 4 níveis seguidos, e acima disso dava um salto com o mapa desfocado)
        lmap.setView(alvo, z0 + (z - z0) / 2, Object.assign({ duration: t * 0.55 }, op));
        lmap.once('zoomend', () => lmap.setView(alvo, z, Object.assign({ duration: t * 0.55 }, op)));
      } else lmap.setView(alvo, z, Object.assign({ duration: t }, op));   // desliza e aproxima, sem afastar primeiro (o flyTo afastava muito)
    }
  }
  // voar até mostrar vários lugares (ex.: origem e destino)
  function focusPontos(pls) { vistaAuto = false;
    pls = pls.filter(p => p && p.xy); if (!pls.length) return;
    if (pls.length === 1) return focusPonto(pls[0]);
    if (mode === 'esquema') {
      const xs = pls.map(p => p.xy[0]), ys = pls.map(p => p.xy[1]), bw = Math.max(...xs) - Math.min(...xs), bh = Math.max(...ys) - Math.min(...ys), m = Math.max(bw, bh) * 0.2 + 20;
      const w = Math.max(bw + 2 * m, 120), h = Math.max(bh + 2 * m, 91), k = Math.max(w / 1000, h / 760), cx = (Math.max(...xs) + Math.min(...xs)) / 2, cy = (Math.max(...ys) + Math.min(...ys)) / 2;
      animarVB({ x: cx - 500 * k, y: cy - 380 * k, w: 1000 * k, h: 760 * k });
    } else if (lmap) {
      const mob = innerWidth <= 760;
      const pad = mob ? { paddingTopLeft: [16, 140], paddingBottomRight: [16, 70] } : { paddingTopLeft: [80, 150], paddingBottomRight: [90, 90] }, b = L.latLngBounds(pls.map(p => p.geo || xyToLL(p.xy[0], p.xy[1]))), z = Math.min(16, lmap.getBoundsZoom(b, false, L.point(pad.paddingTopLeft).add(pad.paddingBottomRight)));
      const perto = Math.abs(z - lmap.getZoom()) < 1.5 && lmap.latLngToContainerPoint(b.getCenter()).distanceTo(lmap.getSize().divideBy(2)) < lmap.getSize().x * 0.5;   // mudança pequena: desliza, sem afastar e voltar a aproximar (parecia que o mapa tremia)
      if (perto) lmap.fitBounds(b, Object.assign({}, pad, { maxZoom: 16, animate: true, duration: 0.6 }));
      else lmap.fitBounds(b, Object.assign({}, pad, { maxZoom: 16, animate: true, duration: 0.8, easeLinearity: 0.2 }));   // sem o voo que afastava muito
    }
  }
  // ao escolher uma linha: o mapa voa até ela e mostra-a toda (geográfico: flyToBounds; esquema: viewBox animado)
  let voo = 0, vistaAuto = true;
  function focusRoute(id) { vistaAuto = false;
    const r = (window.GT && GT.routesById || {})[id] || D.routes.find(x => x.id === id); if (!r) return;
    if (mode === 'esquema') {
      const b = window.GT && GT.real && GT.limites ? GT.limites([id]) : null; if (!b) return;
      const bw = b[2] - b[0], bh = b[3] - b[1], m = Math.max(bw, bh) * 0.12 + 10, w = Math.max(bw + 2 * m, 60), h = Math.max(bh + 2 * m, 46), k = Math.max(w / 1000, h / 760);
      const cx = (b[0] + b[2]) / 2, cy = (b[1] + b[3]) / 2;
      animarVB({ x: cx - 500 * k, y: cy - 380 * k, w: 1000 * k, h: 760 * k });
    } else if (lmap && r.geo && r.geo.length) {
      const mob = innerWidth <= 760, pad = mob ? { paddingTopLeft: [16, 140], paddingBottomRight: [16, 70] } : { paddingTopLeft: [70, 140], paddingBottomRight: [90, 90] };
      // se a linha nova fica quase no mesmo sítio (ex.: trocar entre a 101 e a 9304), o mapa desliza em vez de "voar"
      // (o voo afasta e volta a aproximar, e para mudanças pequenas parece que o mapa treme)
      const b = L.latLngBounds(r.geo), z = Math.min(16, lmap.getBoundsZoom(b, false, L.point(pad.paddingTopLeft).add(pad.paddingBottomRight)));
      const perto = Math.abs(z - lmap.getZoom()) < 1.5 && lmap.latLngToContainerPoint(b.getCenter()).distanceTo(lmap.getSize().divideBy(2)) < lmap.getSize().x * 0.5;
      if (perto) lmap.fitBounds(b, Object.assign({}, pad, { maxZoom: 16, animate: true, duration: 0.6 }));
      else lmap.flyToBounds(b, Object.assign({}, pad, { duration: 1.1, easeLinearity: 0.2, maxZoom: 16 }));
    }
  }
  function toSvg(ev) { const p = svg.createSVGPoint(); p.x = ev.clientX; p.y = ev.clientY; const m = svg.getScreenCTM().inverse(); const r = p.matrixTransform(m); return [r.x, r.y]; }
  svg.addEventListener('wheel', e => { e.preventDefault(); const [x, y] = toSvg(e); zoom(e.deltaY > 0 ? 1.15 : 1 / 1.15, x, y); }, { passive: false });
  let drag = null, moved = false;
  svg.addEventListener('pointerdown', e => { drag = { x: e.clientX, y: e.clientY, vb: { ...vb } }; moved = false; svg.classList.add('dragging'); });
  // telemóvel: zoom com dois dedos (pinça) no esquema 45° — antes só havia a roda do rato
  const toques = new Map(); let pinca = null;
  const distToques = () => { const [a, b] = [...toques.values()]; return Math.hypot(a[0] - b[0], a[1] - b[1]) || 1; };
  svg.addEventListener('pointerdown', e => { toques.set(e.pointerId, [e.clientX, e.clientY]); if (toques.size === 2) { pinca = { d: distToques(), w: vb.w }; drag = null; moved = true; } });
  svg.addEventListener('pointermove', e => {
    if (!toques.has(e.pointerId)) return; toques.set(e.pointerId, [e.clientX, e.clientY]);
    if (!pinca || toques.size < 2) return;
    if (pinca.raf) return;   // um passo por fotograma: com milhares de linhas, redesenhar a cada movimento do dedo encravava
    pinca.raf = requestAnimationFrame(() => { if (!pinca) return; pinca.raf = 0; if (toques.size < 2) return;
      const [a, b] = [...toques.values()], [cx, cy] = toSvg({ clientX: (a[0] + b[0]) / 2, clientY: (a[1] + b[1]) / 2 });
      zoom((pinca.w * pinca.d / distToques()) / vb.w, cx, cy); });
  });
  const fimToque = e => { toques.delete(e.pointerId); if (toques.size < 2) pinca = null; };
  ['pointerup', 'pointercancel', 'pointerleave'].forEach(t => svg.addEventListener(t, fimToque));
  window.addEventListener('pointermove', e => {
    if (!drag) return; const r = svg.getBoundingClientRect(); const k = Math.max(vb.w / r.width, vb.h / r.height);
    const dx = (e.clientX - drag.x) * k, dy = (e.clientY - drag.y) * k; if (Math.abs(dx) + Math.abs(dy) > 3) moved = true;
    vb = { ...drag.vb, x: drag.vb.x - dx, y: drag.vb.y - dy }; setVB();
  });
  window.addEventListener('pointerup', e => {
    if (drag && !moved && e.target.closest('#svgmap')) {
      const rt = e.target.closest('[data-route]');
      if (rt && opts.onRoute) opts.onRoute(rt.dataset.route);         // clicar numa linha = escolhê-la na lista
      else if (opts.onMapClick) opts.onMapClick(toSvg(e));
    }
    drag = null; svg.classList.remove('dragging');
  });

  const pinSvg = (x, y, label, col = '#0b6bcb') => `<g pointer-events="none"><path d="M${x} ${y} l-11 -18 a13 13 0 1 1 22 0 z" fill="${col}" stroke="#fffefb" stroke-width="2"/><circle cx="${x}" cy="${y - 27}" r="4.5" fill="#fffefb"/><text x="${x}" y="${y + 18}" text-anchor="middle" font-family="Barlow Semi Condensed" font-weight="700" font-size="15" fill="#1b2026" paint-order="stroke" stroke="#f8f7f3" stroke-width="4">${esc(String(label).split(',')[0])}</text></g>`;   // nome por baixo do alfinete

  function drawSchema() {
    f = escala();
    const o = opts; const on = new Set(o.routes || []); const hi = o.highlight ? new Set(o.highlight) : null;
    const op = id => (hi && !hi.has(id)) ? 0.16 : 1;
    let h = '<rect x="-2000" y="-2000" width="5000" height="5000" fill="transparent"/>';   // transparente: o fundo (papel com pontos) vem do CSS do #svgmap
    const G = o.region;
    if (G && G.river) {   // fundo desenhado à mão (só na demonstração)
      h += `<g transform="${G.transform}">${G.parks.map(p => `<path d="${p}" fill="#dfeccf"/>`).join('')}<path d="${G.river}" fill="none" stroke="#a9d3ee" stroke-width="5"/></g>`;
      h += `<text x="${G.riverLabel[0]}" y="${G.riverLabel[1]}" text-anchor="middle" font-family="Barlow" font-style="italic" font-size="12" fill="#5d8fb0">Rio</text>`;
      G.pois.filter(p => p.name !== 'Hospital de Braga').forEach(p => h += `<g pointer-events="none"><rect x="${p.x - 5}" y="${p.y - 5}" width="10" height="10" fill="#fffefb" stroke="#8a4b2a" stroke-width="1.8"/><path d="M${p.x} ${p.y - 3}v6M${p.x - 3} ${p.y}h6" stroke="#8a4b2a" stroke-width="1.6"/><text x="${p.x + 9}" y="${p.y + 4}" font-family="Barlow" font-style="italic" font-size="11" fill="#6b3a1f">${esc(p.name)}</text></g>`);
    }
    const keep = new Set(o.keepRoutes || []); const rs = D.routes.filter(r => on.has(r.id) && (!o.hideLines || keep.has(r.id)));   // «Esconder linhas»: ficam só paragens, temas e veículos
    if (hi) rs.sort((a, b) => hi.has(a.id) - hi.has(b.id));              // a linha escolhida fica por cima das outras
    if (real()) {
      // dados reais: linhas finas (2 px); onde várias partilham o mesmo troço ficam lado a lado, cada uma no seu carril
      const geom = new Map(rs.map(r => [r.id, GT.esquema(r, f)]));
      const chave = (a, b) => { const k1 = a[0].toFixed(1) + ',' + a[1].toFixed(1), k2 = b[0].toFixed(1) + ',' + b[1].toFixed(1); return k1 < k2 ? k1 + '|' + k2 : k2 + '|' + k1; };
      const troco = new Map(), ordem = (o.routes || []);
      for (const r of rs) { const p = geom.get(r.id); for (let i = 0; i < p.length - 1; i++) { const k = chave(p[i], p[i + 1]); if (!troco.has(k)) troco.set(k, []); const l = troco.get(k); if (!l.includes(r.id)) l.push(r.id); } }
      for (const l of troco.values()) l.sort((x, y) => ordem.indexOf(x) - ordem.indexOf(y));
      const ESP = 2.4 * f;                                  // 2,4 px entre linhas vizinhas
      const desenho = r => {
        const p = geom.get(r.id); if (p.length < 2) return '';
        const off = i => {
          const a = p[i], b = p[i + 1], l = troco.get(chave(a, b)), n = l.length; if (n < 2) return [0, 0];
          const inv = a[0] > b[0] || (a[0] === b[0] && a[1] > b[1]); const [u, v] = inv ? [b, a] : [a, b];   // normal pela ordem canónica
          const dx = v[0] - u[0], dy = v[1] - u[1], L = Math.hypot(dx, dy) || 1, e = Math.min(ESP, 4 * ESP / (n - 1)), d = (l.indexOf(r.id) - (n - 1) / 2) * e;
          return [-dy / L * d, dx / L * d];
        };
        const q = p.map((pt, i) => { const o1 = i > 0 ? off(i - 1) : null, o2 = i < p.length - 1 ? off(i) : null; const oo = o1 && o2 ? [(o1[0] + o2[0]) / 2, (o1[1] + o2[1]) / 2] : (o1 || o2); return [pt[0] + oo[0], pt[1] + oo[1]]; });
        return 'M' + q.map(v => v[0].toFixed(2) + ' ' + v[1].toFixed(2)).join(' L');
      };
      for (const r of rs) {
        const sel = hi && hi.has(r.id);
        h += `<g data-route="${r.id}" style="cursor:pointer"><path d="${desenho(r)}" fill="none" stroke="transparent" stroke-width="9"${nse()}/><path class="gt-route gt-a-${r.authority}" d="${desenho(r)}" fill="none" stroke="${r.color}" stroke-width="${sel ? 3.5 : 2}" stroke-linecap="round" stroke-linejoin="round" opacity="${op(r.id)}"${nse()}/></g>`;
      }
      rs.forEach(r => { r._esq = geom.get(r.id); });
    } else
    for (const r of rs) h += `<g data-route="${r.id}" style="cursor:pointer"><path class="gt-route gt-a-${r.authority}" d="${r.svg}" fill="none" stroke="#f8f7f3" stroke-width="${hi && hi.has(r.id) ? 11 : 9}" stroke-linecap="round" stroke-linejoin="round" opacity="${op(r.id)}"${nse()}/><path class="gt-route gt-a-${r.authority}" d="${r.svg}" fill="none" stroke="${r.color}" stroke-width="${hi && hi.has(r.id) ? 7 : 6}" stroke-linecap="round" stroke-linejoin="round" opacity="${op(r.id)}"${nse()}/></g>`;
    // números no traço
    for (const r of rs) {
      if (hi && !hi.has(r.id)) continue;
      if (real() && !hi && f > 0.8) continue;   // dados reais, mapa afastado: sem números (eram mais de cem uns por cima dos outros)
      const p = real() ? (r._esq || r.pts) : r.pts; let bi = 0, bl = 0; if (!p || p.length < 2) continue;
      for (let i = 0; i < p.length - 1; i++) { const L = Math.hypot(p[i + 1][0] - p[i][0], p[i + 1][1] - p[i][1]); if (L > bl && p[i][1] !== 330 && !(p[i][0] === p[i + 1][0] && p[i][0] > 690 && p[i][0] < 712)) { bl = L; bi = i; } }
      const x = (p[bi][0] + p[bi + 1][0]) / 2, y = (p[bi][1] + p[bi + 1][1]) / 2, w = 10 + 7 * r.short.length;
      h += `<g class="gt-deco" pointer-events="none"${sc(x, y)}><rect x="${x - w / 2}" y="${y - 8}" width="${w}" height="16" rx="2" fill="${r.color}" stroke="#fffefb" stroke-width="1.5"/><text x="${x}" y="${y + 4.5}" text-anchor="middle" font-family="Barlow Condensed" font-weight="700" font-size="13" fill="#fffefb">${esc(r.short)}</text></g>`;
    }
    // terminais
    const ends = new Map();
    for (const r of rs) for (const sid of [r.stops[0], r.stops[r.stops.length - 1]]) if (sid && sid.includes(':T_')) ends.set(sid, r);
    for (const [sid, r] of ends) { const s = stopsById[sid]; h += `<circle class="gt-deco" cx="${s.x}" cy="${s.y}" r="6.5" fill="#fffefb" stroke="${r.color}" stroke-width="3.2" opacity="${op(r.id)}" pointer-events="none"/>`; }
    // paragens (tema Paragens)
    if (o.showStops) {
      const shown = D.stops.filter(s => o.onlyStops ? o.onlyStops.includes(s.id) : o.stopRoute ? naLinha(o.stopRoute, s) : s.routes.some(id => on.has(id)));   // linha escolhida: só as paragens dela
      for (const s of shown) {
        const hub = s.id.includes(':H_'); const sel = o.selectedStop === s.id;
        const dim = hi && !s.routes.some(id => hi.has(id));
        h += hub
          ? `<g class="stop-hit gt-paragens" data-stop="${s.id}" opacity="${dim ? .35 : 1}"${sc(s.x, s.y)}><rect x="${s.x - 7}" y="${s.y - 13}" width="14" height="26" rx="7" fill="#fffefb" stroke="#1b2026" stroke-width="2.4"/><rect x="${s.x - 18}" y="${s.y - 18}" width="36" height="36" fill="transparent"/></g>`
          : `<g class="stop-hit gt-paragens" data-stop="${s.id}" opacity="${dim ? .35 : 1}"${sc(s.x, s.y)}><circle cx="${s.x}" cy="${s.y}" r="4.6" fill="#fffefb" stroke="#1b2026" stroke-width="2"/><circle cx="${s.x}" cy="${s.y}" r="13" fill="transparent"/></g>`;
        if (sel) h += `<circle${sc(s.x, s.y)} cx="${s.x}" cy="${s.y}" r="24" fill="none" stroke="#0b6bcb" stroke-width="3" pointer-events="none"/>`;
      }
      for (const s of shown.filter(s => s.id.includes(':H_'))) h += `<text class="gt-paragens" x="${s.x + 14}" y="${s.y + 30}" font-family="Barlow Semi Condensed" font-weight="700" font-size="13" fill="#1b2026" paint-order="stroke" stroke="#f8f7f3" stroke-width="4" pointer-events="none">${esc(s.name)}</text>`;
    }
    // nomes dos terminais
    for (const [sid] of ends) { const s = stopsById[sid]; h += `<text x="${s.x}" y="${s.y + 22}" text-anchor="middle" font-family="Barlow Semi Condensed" font-weight="700" font-size="12" fill="#1b2026" paint-order="stroke" stroke="#f8f7f3" stroke-width="4" pointer-events="none">${esc(s.name)}</text>`; }
    // temas pontuais
    (o.chargers || []).forEach(c => h += `<g class="gt-carregadores" pointer-events="none"${sc(c.x, c.y)}><circle cx="${c.x}" cy="${c.y}" r="9" fill="#2e9a47" stroke="#fffefb" stroke-width="2"/><path d="M${c.x - 1} ${c.y - 5} l-3 6 h4 l-1 5 l4 -7 h-4 z" fill="#fffefb"/></g>`);
    (o.parking || []).forEach(c => h += `<g class="gt-estacionamento" pointer-events="none"${sc(c.x, c.y)}><rect x="${c.x - 9}" y="${c.y - 9}" width="18" height="18" rx="3" fill="#1f6fb8" stroke="#fffefb" stroke-width="2"/><text x="${c.x}" y="${c.y + 5}" text-anchor="middle" font-family="Barlow Condensed" font-weight="700" font-size="14" fill="#fffefb">P</text></g>`);
    for (const n of (o.near || [])) h += `<circle${sc(n.x, n.y)} cx="${n.x}" cy="${n.y}" r="22" fill="none" stroke="#0b6bcb" stroke-width="3" pointer-events="none"/>`;
    const m = o.markers || {};
    const cam = pts => 'M' + pts.map(q => q.join(' ')).join(' L');
    const aPe = (g) => g && g.length > 1 && window.GT && GT.toXY ? g.map(q => GT.toXY(q[0], q[1])) : null;
    const wi = aPe(m.walkGeo), wo = aPe(m.walkOutGeo);
    if (m.walk) h += `<path d="${wi ? cam(wi) : `M${m.walk[0][0]} ${m.walk[0][1]} L${m.walk[1][0]} ${m.walk[1][1]}`}" stroke="#0b6bcb" stroke-width="3" stroke-dasharray="6 5" fill="none" pointer-events="none"${nse()}/>`;
    if (wo) h += `<path d="${cam(wo)}" stroke="#0b6bcb" stroke-width="3" stroke-dasharray="6 5" fill="none" pointer-events="none"${nse()}/>`;
    if (m.exit) h += `<g pointer-events="none"${sc(m.exit.x, m.exit.y)}><circle cx="${m.exit.x}" cy="${m.exit.y}" r="11" fill="#fffefb" stroke="#1b2026" stroke-width="3.5"/><text x="${m.exit.x + 16}" y="${m.exit.y + 5}" font-family="Barlow Semi Condensed" font-weight="700" font-size="15" fill="#1b2026" paint-order="stroke" stroke="#f8f7f3" stroke-width="4">Saída: ${esc(m.exit.name)}</text></g>`;
    if (m.entry) h += `<g pointer-events="none"${sc(m.entry.x, m.entry.y)}><circle cx="${m.entry.x}" cy="${m.entry.y}" r="11" fill="#fffefb" stroke="#1b2026" stroke-width="3.5"/><text x="${m.entry.x}" y="${m.me && m.entry.y > m.me[1] ? m.entry.y + 28 : m.entry.y - 18}" text-anchor="middle" font-family="Barlow Semi Condensed" font-weight="700" font-size="15" fill="#1b2026" paint-order="stroke" stroke="#f8f7f3" stroke-width="4">Entrada: ${esc(m.entry.name)}</text></g>`;
    if (m.dest) h += `<g${sc(m.dest.xy[0], m.dest.xy[1])}>` + pinSvg(m.dest.xy[0], m.dest.xy[1], m.dest.name) + '</g>';
    if (m.me) h += `<g pointer-events="none"${sc(m.me[0], m.me[1])}><circle cx="${m.me[0]}" cy="${m.me[1]}" r="10" fill="#0b6bcb" stroke="#fffefb" stroke-width="3"/><text x="${m.entry ? m.me[0] : m.me[0] + 15}" y="${m.entry ? (m.entry.y <= m.me[1] ? m.me[1] + 26 : m.me[1] - 16) : m.me[1] + 5}"${m.entry ? ' text-anchor="middle"' : ''} font-family="Barlow Semi Condensed" font-weight="700" font-size="15" fill="#1b2026" paint-order="stroke" stroke="#f8f7f3" stroke-width="4">${esc(m.meLabel || 'Está aqui')}</text></g>`;
    h += '<g id="vehlayer"></g>';
    svg.innerHTML = h;
    svg.querySelectorAll('[data-stop]').forEach(g => g.addEventListener('click', e => { e.stopPropagation(); if (o.onStop) o.onStop(g.dataset.stop); }));
    svg.classList.toggle('marking', !!o.marking);
    drawVehiclesSchema();
  }
  function vehSvg(v, sel) {
    const r = routesById[v.route]; const [x, y] = v.xy; const w = 14 + 7 * r.short.length;
    let box = v.type === 'observado' ? `<rect x="${-w / 2}" y="-12" width="${w}" height="24" rx="5" fill="#1b2026" stroke="#fffefb" stroke-width="2"/><text y="5" text-anchor="middle" font-family="Barlow Condensed" font-weight="700" font-size="15" fill="#fffefb">${r.short}</text>`
      : v.type === 'planeado' ? `<rect x="${-w / 2}" y="-12" width="${w}" height="24" rx="5" fill="#fffefb" stroke="#1b2026" stroke-width="2.5" stroke-dasharray="4 3"/><text y="5" text-anchor="middle" font-family="Barlow Condensed" font-weight="700" font-size="15" fill="#1b2026">${r.short}</text>`
      : `<rect x="${-w / 2}" y="-12" width="${w}" height="24" rx="5" fill="url(#simpat)" stroke="#0b6bcb" stroke-width="2.5"/><text y="5" text-anchor="middle" font-family="Barlow Condensed" font-weight="700" font-size="15" fill="#1b2026" paint-order="stroke" stroke="#fffefb" stroke-width="3">${r.short}</text><rect x="-27" y="14" width="54" height="15" fill="#0b6bcb"/><text y="25" text-anchor="middle" font-family="Barlow Condensed" font-weight="700" font-size="11" fill="#fffefb">SIMULADO</text>`;
    if (opts.vehFaded && opts.vehFaded.has(v.route)) box = box.replace(/(<rect[^>]*?)stroke="[^"]*"/, '$1stroke="#f2b705"');   // outras rotas que passam no destino: o contorno (tracejado) a amarelo
    return `<g class="veh${sel ? ' sel' : ''}" data-veh="${v.id}" transform="translate(${x.toFixed(1)} ${y.toFixed(1)})${f === 1 ? '' : ` scale(${f.toFixed(4)})`}" role="button" aria-label="Veículo da linha ${r.short}, ${v.type}">${sel ? '<circle r="26" fill="none" stroke="#0b6bcb" stroke-width="3"/>' : ''}${box}</g>`;
  }
  // com uma paragem aberta e um autocarro escolhido, o mapa mostra so esse autocarro (a lista do painel continua completa)
  function vistos() { const vs = (opts.vehicles || []).filter(v => !opts.vehOnly || opts.vehOnly.has(v.route)); return opts.selectedVehicle && typeof S !== 'undefined' && S && !S.vehOn && S.stop ? vs.filter(v => v.id === opts.selectedVehicle) : vs; }
  function drawVehiclesSchema() {
    const L = svg.querySelector('#vehlayer'); if (!L) return;
    const vs = vistos();
    L.classList.toggle('temsel', !!opts.selectedVehicle && vs.some(x => x.id === opts.selectedVehicle));
    L.innerHTML = '<defs><pattern id="simpat" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)"><rect width="6" height="6" fill="#fffefb"/><rect width="3" height="6" fill="#0b6bcb"/></pattern></defs>' + vs.map(v => vehSvg(v, v.id === opts.selectedVehicle)).join('');
    L.querySelectorAll('[data-veh]').forEach(g => g.addEventListener('click', e => { e.stopPropagation(); opts.onVehicle && opts.onVehicle(g.dataset.veh); }));
  }

  // ---------------- linhas lado a lado ----------------
  // Quando várias linhas passam na mesma rua, ficam em paralelo, cada uma com a sua cor (como num mapa de metro):
  //  1. para cada troço vê-se que outras linhas passam a menos de 15 m e na mesma direção;
  //  2. as linhas desse grupo passam a usar o traçado de uma só (a primeira da lista), para ficarem mesmo paralelas
  //     (os GTFS de redes diferentes desenham a mesma rua com pontos ligeiramente diferentes);
  //  3. cada linha fica num "carril" (a sua posição no grupo, pela ordem da lista), alisado para não saltar de troço em troço.
  const estilo = z => z >= 16 ? { w: 4, e: 5 } : z >= 15 ? { w: 3.2, e: 4 } : z >= 14 ? { w: 2.6, e: 3.2 } : z >= 13 ? { w: 2, e: 2.6 } : { w: 1.6, e: 2 };
  const carris = new Map();
  function calcularCarris(rs) {
    const chave = rs.map(r => r.id + ':' + (r.geo || []).length).join(','); if (carris.has(chave)) return carris.get(chave);
    const kx = 111320 * Math.cos(41.5 * Math.PI / 180), ky = 110540, TOL = 15, CEL = 40, ANG = 0.4;
    const P = rs.map(r => (r.geo || []).map(([la, lo]) => [lo * kx, la * ky]));
    const segs = [], grelha = new Map();
    const porCelula = (x0, y0, x1, y1, fn) => { for (let gx = Math.floor(x0 / CEL); gx <= Math.floor(x1 / CEL); gx++) for (let gy = Math.floor(y0 / CEL); gy <= Math.floor(y1 / CEL); gy++) fn(gx + ',' + gy); };
    P.forEach((pts, ri) => {
      for (let i = 0; i < pts.length - 1; i++) {
        const a = pts[i], b = pts[i + 1], dx = b[0] - a[0], dy = b[1] - a[1], len = Math.hypot(dx, dy); if (len < 0.5) continue;
        const sg = { ri, i, a, b, dx, dy, len, ang: ((Math.atan2(dy, dx) % Math.PI) + Math.PI) % Math.PI, canon: dx > 0 || (dx === 0 && dy > 0) ? 1 : -1 };
        segs.push(sg);
        porCelula(Math.min(a[0], b[0]) - TOL, Math.min(a[1], b[1]) - TOL, Math.max(a[0], b[0]) + TOL, Math.max(a[1], b[1]) + TOL, k => { if (!grelha.has(k)) grelha.set(k, []); grelha.get(k).push(sg); });
      }
    });
    const proj = (p, sg) => { const t = Math.max(0, Math.min(1, ((p[0] - sg.a[0]) * sg.dx + (p[1] - sg.a[1]) * sg.dy) / (sg.len * sg.len))); const q = [sg.a[0] + t * sg.dx, sg.a[1] + t * sg.dy]; return { q, d: Math.hypot(p[0] - q[0], p[1] - q[1]) }; };
    const vizinhos = (p, ang, ri) => {   // troços de outras linhas perto de p e na mesma direção
      const out = []; for (const t of grelha.get(Math.floor(p[0] / CEL) + ',' + Math.floor(p[1] / CEL)) || []) {
        if (t.ri === ri) continue; let da = Math.abs(t.ang - ang); da = Math.min(da, Math.PI - da);
        if (da < ANG) { const pr = proj(p, t); if (pr.d <= TOL) out.push({ t, q: pr.q, d: pr.d }); }
      } return out;
    };
    const lugar = P.map(pts => new Array(Math.max(0, pts.length - 1)).fill(0));
    const tam = P.map(pts => new Array(Math.max(0, pts.length - 1)).fill(1));   // quantas linhas há no grupo de cada troço
    const novo = P.map(pts => pts.map(p => p.slice()));
    for (const sg of segs) {
      const m = [(sg.a[0] + sg.b[0]) / 2, (sg.a[1] + sg.b[1]) / 2], vz = vizinhos(m, sg.ang, sg.ri);
      if (!vz.length) continue;
      const grupo = [...new Set([sg.ri, ...vz.map(v => v.t.ri)])].sort((x, y) => x - y);
      lugar[sg.ri][sg.i] = (grupo.indexOf(sg.ri) - (grupo.length - 1) / 2) * sg.canon; tam[sg.ri][sg.i] = grupo.length;
      const ref = grupo[0];                                     // a primeira linha do grupo dá o traçado comum
      if (ref !== sg.ri) for (const k of [sg.i, sg.i + 1]) {
        const p = P[sg.ri][k]; let best = null;
        for (const v of vizinhos(p, sg.ang, sg.ri)) if (v.t.ri === ref && (!best || v.d < best.d)) best = v;
        if (best) novo[sg.ri][k] = best.q;
      }
    }
    // alisar o carril: valor mais frequente numa janela de 9 troços (tira os saltos de um troço só)
    const alisado = lugar.map(l => l.map((_, i) => {
      const c = new Map(); for (let k = Math.max(0, i - 4); k <= Math.min(l.length - 1, i + 4); k++) c.set(l[k], (c.get(l[k]) || 0) + 1);
      let mv = l[i], mc = 0; for (const [v, n] of c) if (n > mc || (n === mc && v === l[i])) { mv = v; mc = n; } return mv;
    }));
    const out = Object.fromEntries(rs.map((r, ri) => [r.id, { desl: alisado[ri], tam: tam[ri], geo: novo[ri].map(([x, y]) => [y / ky, x / kx]) }]));
    carris.set(chave, out); return out;
  }
  // traçado da rota no seu carril, ao zoom atual (os carris são em píxeis)
  function deslocar(r, c) {
    if (!c || !c.desl.some(v => v)) return c ? c.geo : r.geo;
    const z = lmap.getZoom(), e = estilo(z).e, P = c.geo.map(ll => lmap.project(ll, z)), n = P.length, out = [];
    // o feixe nunca fica mais largo do que ~5 linhas: com mais linhas na mesma rua, ficam mais juntas (faixa às riscas)
    const off = i => { const a = P[i], b = P[i + 1], dx = b.x - a.x, dy = b.y - a.y, l = Math.hypot(dx, dy) || 1, n = c.tam[i] || 1, d = c.desl[i] * Math.min(e, 4 * e / Math.max(1, n - 1)); return [-dy / l * d, dx / l * d]; };
    for (let i = 0; i < n; i++) {
      const o1 = i > 0 ? off(i - 1) : null, o2 = i < n - 1 ? off(i) : null;
      const o = o1 && o2 ? [(o1[0] + o2[0]) / 2, (o1[1] + o2[1]) / 2] : (o1 || o2);
      out.push(lmap.unproject(L.point(P[i].x + o[0], P[i].y + o[1]), z));
    }
    return out;
  }
  let linhasGeo = [];                  // [polyline, rota, carril, escolhida] para refazer os carris e a espessura quando o zoom muda

  // ---------------- geográfico (Leaflet + OpenStreetMap) ----------------
  let lmap = null, lyr = null, vlyr = null, ctxLyr = null, plyr = null, estac = [], segue = true;
  let ultimoPin = null;   // último destino desenhado (para não repetir a animação do alfinete)
  // as rotas das outras regiões aparecem sempre, mais finas, por baixo das da região escolhida
  function ensureLeaflet() {
    if (lmap) return;
    // toque no telemóvel: o Leaflet trata como arrasto (e ignora o clique no autocarro ou na paragem) qualquer toque em que o dedo se mexa
    // mais de 3 px, o que no iPhone acontece muitas vezes; com 12 px um toque normal conta sempre como toque, e arrastar o mapa continua igual
    L.Draggable.prototype.options.clickTolerance = 12;
    // vistaAuto: a vista é a que a app escolheu (enquadrar a região) e ninguém mexeu no mapa desde então; um toque, arrasto ou roda tira-a
    ['pointerdown', 'touchstart', 'wheel'].forEach(t => document.getElementById('geomap').addEventListener(t, () => { vistaAuto = false; }, { passive: true, capture: true }));
    lmap = L.map('geomap', { zoomControl: false, attributionControl: false, zoomSnap: 0.25, zoomDelta: 0.5, maxZoom: 22 }).setView([41.5505, -8.42], 13);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 22, maxNativeZoom: 19 }).addTo(lmap);
    ctxLyr = L.layerGroup().addTo(lmap); lyr = L.layerGroup().addTo(lmap); plyr = L.layerGroup().addTo(lmap); vlyr = L.layerGroup().addTo(lmap);
    // no flyTo o Leaflet só estica o desenho (paragens, linhas) e redesenha no fim: as bolas cresciam muito e depois saltavam para o tamanho certo.
    // Aqui redesenha-se a cada passo do voo, para tudo manter o tamanho e o zoom ser gradual.
    // nomes que aparecem ao passar o rato (paragens, linhas): fecham-se quando o mapa mexe, porque com o mapa a andar por baixo do rato
    // o «mouseout» às vezes não chega e o nome ficava preso no mapa (as legendas fixas, como «Está aqui», ficam)
    const fecharDicas = () => lmap.eachLayer(l => { const t = l.getTooltip && l.getTooltip(); if (t && !t.options.permanent && l.isTooltipOpen()) l.closeTooltip(); });
    lmap.on('movestart zoomstart moveend zoomend', fecharDicas);
    lmap.getContainer().addEventListener('mouseleave', fecharDicas);
    const voar = lmap.flyTo;
    lmap.flyTo = function () {
      const passo = () => { const rs = new Set(); lmap.eachLayer(l => { if (l._renderer) rs.add(l._renderer); }); rs.forEach(r => { r._center = lmap.getCenter(); r._zoom = lmap.getZoom(); r._reset(); }); };
      const fim = () => { lmap.off('zoom', passo); };
      lmap.off('zoom', passo); lmap.on('zoom', passo); lmap.once('moveend', fim);
      return voar.apply(lmap, arguments);
    };
    
    lmap.on('click', e => { if (opts.onMapClick) { const ll = e.latlng; opts.onMapClick(latlngToXY(ll.lat, ll.lng)); } });
    lmap.on('zoomend', () => {           // os carris e a espessura são em píxeis: refazem-se a cada zoom
      desenharEstacionamento();           // primeiro o estacionamento, para um erro nas linhas não o deixar por refazer
      const st = estilo(lmap.getZoom());
      for (const [pl, r, c, sel, extra] of linhasGeo) { pl.setLatLngs(deslocar(r, c)); pl.setStyle({ weight: st.w + (extra != null ? extra : sel ? 1.5 : 0) }); }
    });
  }
  // Estacionamento: ao afastar, os lugares próximos juntam-se em bolhas com o nº de lugares (célula de 56 px);
  // a partir do zoom 15 aparecem todos os lugares, um a um. Clicar numa bolha aproxima o mapa para essa zona.
  function desenharEstacionamento() {
    if (!plyr) return; plyr.clearLayers();
    const z = lmap.getZoom(), cel = 56, g = new Map();
    for (const c of estac) {
      const pt = lmap.project(c.geo, z), k = Math.floor(pt.x / cel) + '|' + Math.floor(pt.y / cel);
      (g.get(k) || g.set(k, []).get(k)).push(c);
    }
    for (const zona of g.values()) {
      if (zona.length === 1 || z >= 15) { zona.forEach(c => L.circleMarker(c.geo, { radius: 8, color: '#fffefb', weight: 2, fillColor: '#1f6fb8', fillOpacity: 1, className: 'gt-estacionamento' }).bindTooltip(c.name).addTo(plyr)); continue; }
      const la = zona.reduce((s, c) => s + c.geo[0], 0) / zona.length, lo = zona.reduce((s, c) => s + c.geo[1], 0) / zona.length, n = zona.length;
      const d = n > 99 ? 38 : n > 9 ? 32 : 26;
      L.marker([la, lo], { icon: L.divIcon({ className: '', iconSize: [d, d], html: `<div class="gt-estacionamento" style="width:${d}px;height:${d}px;border-radius:50%;background:#1f6fb8;border:2px solid #fffefb;color:#fffefb;font:700 12px Barlow,sans-serif;display:flex;align-items:center;justify-content:center;box-shadow:0 1px 4px rgba(0,0,0,.35)">${n}</div>` }) })
        .bindTooltip(n + ' lugares de estacionamento').on('click', e => { L.DomEvent.stopPropagation(e); lmap.fitBounds(L.latLngBounds(zona.map(c => c.geo)), { padding: [60, 60], maxZoom: 20 }); }).addTo(plyr);
    }
  }
  const ctr = () => (opts.region && opts.region.center) || [41.5505, -8.42];
  const gk = () => (opts.region && opts.region.geoScale) || 1;   // escala geográfica da região (Viana é mais compacta)
  // com dados reais usa-se sempre a mesma projeção do servidor (GT.toXY/toLL); a da demonstração depende da região aberta
  // (sem região aberta, ex.: no Destino antes de procurar, um clique no mapa ia parar a outro sítio: Dume aparecia como Barcelos)
  const xyToLL = (x, y) => real() ? GT.toLL(x, y) : [ctr()[0] - (y - 380) * 0.000072 * gk(), ctr()[1] + (x - 500) * 0.000096 * gk()];
  const latlngToXY = (lat, lng) => real() ? GT.toXY(lat, lng) : [500 + (lng - ctr()[1]) / (0.000096 * gk()), 380 - (lat - ctr()[0]) / (0.000072 * gk())];
  function drawContext() {             // rotas das outras regiões, só com o mapa afastado
    if (!ctxLyr) return; ctxLyr.clearLayers();
    if (!opts.region || opts.hideLines || opts.noContext) return;
    const on = new Set(opts.routes || []);
    for (const r of D.routes.filter(r => !on.has(r.id) && r.region !== opts.region.id)) {
      const real = window.GT && GT.real;   // com dados reais há centenas de rotas: as das outras regiões ficam mais leves
      if (!r.geo.length) continue;
      L.polyline(r.geo, { color: r.color, weight: real ? 1.5 : 4, opacity: real ? (opts.highlight ? .1 : .3) : .8, className: 'gt-route gt-a-' + r.authority }).bindTooltip(`${regName(r.region)} · ${r.short} · ${r.name}`, { className: 'gt-tip-lenta' }).addTo(ctxLyr);
    }
  }
  function trocoDaLinha(geo, a, b) {   // parte da linha entre a paragem de entrada (a) e a de saida (b), cortada a altura de cada uma; null se nao der
    if (!geo || geo.length < 2 || !a || !b) return null;
    const kx = 83000, ky = 110540;
    const proj = p => {   // ponto da linha mais perto de p: segmento k e posicao t (0..1) nele
      let best = { d: Infinity, k: 0, t: 0, pt: geo[0] };
      for (let k = 0; k < geo.length - 1; k++) {
        const ax = geo[k][1] * kx, ay = geo[k][0] * ky, dx = geo[k + 1][1] * kx - ax, dy = geo[k + 1][0] * ky - ay, l2 = dx * dx + dy * dy;
        const t = l2 ? Math.max(0, Math.min(1, ((p[1] * kx - ax) * dx + (p[0] * ky - ay) * dy) / l2)) : 0;
        const d = Math.hypot(p[1] * kx - (ax + t * dx), p[0] * ky - (ay + t * dy));
        if (d < best.d) best = { d, k, t, pt: [geo[k][0] + t * (geo[k + 1][0] - geo[k][0]), geo[k][1] + t * (geo[k + 1][1] - geo[k][1])] };
      }
      return best;
    };
    const A = proj(a), B = proj(b), pos = x => x.k + x.t; if (Math.abs(pos(A) - pos(B)) < 1e-6) return null;
    const frente = (X, Y) => [X.pt].concat(geo.slice(X.k + 1, Y.k + 1), [Y.pt]);   // de X ate Y, no sentido da linha (X antes de Y)
    if (pos(A) < pos(B)) return frente(A, B);
    if (Math.hypot((geo[0][0] - geo[geo.length - 1][0]) * ky, (geo[0][1] - geo[geo.length - 1][1]) * kx) < 60)   // circuito: segue ate ao fim e volta ao inicio
      return [A.pt].concat(geo.slice(A.k + 1), geo.slice(1, B.k + 1), [B.pt]);
    return frente(B, A).reverse();                                                                              // linha desenhada ao contrario
  }
  function drawGeo() {
    ensureLeaflet(); lyr.clearLayers(); drawContext();
    const o = opts; const on = new Set(o.routes || []); const hi = o.highlight ? new Set(o.highlight) : null;
    const keep = new Set(o.keepRoutes || []); const rs = D.routes.filter(r => on.has(r.id) && r.geo && r.geo.length && (!o.hideLines || keep.has(r.id)));
    if (hi) rs.sort((a, b) => hi.has(a.id) - hi.has(b.id));              // a linha escolhida fica por cima das outras, sempre com a mesma cor
    // com origem e destino, a linha da viagem desenha-se so entre a paragem de entrada e a de saida
    let resto = null;   // a linha toda, para o resto do percurso aparecer mais claro por baixo do troco da viagem
    if (o.troco) for (let i = 0; i < rs.length; i++) if (rs[i].id === o.troco.id) { const g = trocoDaLinha(rs[i].geo, o.troco.a, o.troco.b); if (g) { resto = rs[i]; rs[i] = Object.assign({}, rs[i], { geo: g }); } }
    linhasGeo = [];
    // Destino com os veículos ligados: as outras rotas que passam no destino (autocarros a amarelo) aparecem clarinhas, por baixo
    if (o.rotasClaras) for (const id of o.rotasClaras) { const r = D.routes.find(x => x.id === id); if (r && r.geo && r.geo.length > 1 && !rs.some(x => x.id === id)) L.polyline(r.geo, { color: r.color, weight: 4, opacity: .3, interactive: false, className: 'gt-route gt-a-' + r.authority, lineJoin: 'round' }).addTo(lyr); }
    if (resto) L.polyline(resto.geo, { color: resto.color, weight: 4, opacity: .3, interactive: false, className: 'gt-route gt-a-' + resto.authority, lineJoin: 'round' }).addTo(lyr);
    if (real()) {                        // dados reais: linhas finas, sem contorno, as que partilham a rua lado a lado
      const c = rs.length > 1 ? calcularCarris(rs.slice().sort((a, b) => (o.routes || []).indexOf(a.id) - (o.routes || []).indexOf(b.id))) : {};
      const st = estilo(lmap.getZoom());
      for (const r of rs) {
        const dim = hi && !hi.has(r.id), sel = !!(hi && hi.has(r.id));
        const ir = e => { L.DomEvent.stopPropagation(e); o.onRoute && o.onRoute(r.id); };   // clicar numa linha = escolhê-la na lista
        const doVeic = sel && o.selectedVehicle && (o.vehicles || []).some(v => v.id === o.selectedVehicle && v.route === r.id);   // percurso do autocarro escolhido: bem grosso, com contorno branco
        if (doVeic) linhasGeo.push([L.polyline(deslocar(r, c[r.id]), { color: '#fffefb', weight: st.w + 7, opacity: .95, interactive: false, lineJoin: 'round', lineCap: 'round' }).addTo(lyr), r, c[r.id], false, 7]);
        const pl = L.polyline(deslocar(r, c[r.id]), { color: r.color, weight: doVeic ? st.w + 3.5 : sel ? st.w + 1.5 : st.w, opacity: dim ? (o.selectedVehicle ? .12 : .18) : 1, className: 'gt-route gt-a-' + r.authority, lineJoin: 'round', lineCap: 'round' })
          .bindTooltip(`${r.short} · ${r.name}`, { sticky: true, className: 'gt-tip-lenta' }).on('click', ir).addTo(lyr);
        linhasGeo.push([pl, r, c[r.id], sel, doVeic ? 3.5 : sel ? 1.5 : 0]);
      }
    } else for (const r of rs) {
      const dim = hi && !hi.has(r.id);
      const ir = e => { L.DomEvent.stopPropagation(e); o.onRoute && o.onRoute(r.id); };
      L.polyline(r.geo, { color: '#fffefb', weight: 8, opacity: dim ? .2 : .9, className: 'gt-route gt-a-' + r.authority }).on('click', ir).addTo(lyr);
      L.polyline(r.geo, { color: r.color, weight: 5, opacity: dim ? .2 : 1, className: 'gt-route gt-a-' + r.authority }).bindTooltip(`${r.short} · ${r.name}`, { className: 'gt-tip-lenta' }).on('click', ir).addTo(lyr);
    }
    if (o.showStops) for (const s of D.stops.filter(s => o.onlyStops ? o.onlyStops.includes(s.id) : o.stopRoute ? naLinha(o.stopRoute, s) : s.routes.some(id => on.has(id)))) {   // linha escolhida: só as paragens dela
      L.circleMarker(s.geo, { radius: s.id.includes(':H_') ? 7 : 4.5, color: '#1b2026', weight: 2, fillColor: '#fffefb', fillOpacity: 1, className: 'gt-paragens', interactive: false }).addTo(lyr);
      // área de clique maior que a bolinha (invisível, por cima das linhas): clicar perto de uma paragem abre a paragem e não a linha que passa por baixo
      const c = L.circleMarker(s.geo, { radius: 13, stroke: false, fillColor: '#000', fillOpacity: 0, className: 'gt-stop-hit' }).bindTooltip(s.name).addTo(lyr);
      c.on('click', e => { L.DomEvent.stopPropagation(e); o.onStop && o.onStop(s.id); });
      if (o.selectedStop === s.id) L.circleMarker(s.geo, { radius: 16, color: '#0b6bcb', weight: 3, fill: false }).addTo(lyr);
    }
    (o.chargers || []).forEach(c => L.circleMarker(c.geo, { radius: 8, color: '#fffefb', weight: 2, fillColor: '#2e9a47', fillOpacity: 1, className: 'gt-carregadores' }).bindTooltip(c.name).addTo(lyr));
    estac = o.parking || []; desenharEstacionamento();
    (o.near || []).forEach(n => L.circleMarker(n.geo, { radius: 16, color: '#0b6bcb', weight: 3, fill: false }).addTo(lyr));
    const m = o.markers || {};
    // o alfinete só cai (animação) quando o destino é novo; ao redesenhar o mapa (ex.: esconder/mostrar linhas) fica quieto
    const chavePin = m.dest ? m.dest.name + '|' + m.dest.xy.join(',') : null, pinNovo = chavePin !== ultimoPin; ultimoPin = chavePin;
    if (m.dest) L.marker(xyToLL(...m.dest.xy), { interactive: false, icon: L.divIcon({ className: '', iconSize: null, html: `<div class="gt-pin${pinNovo ? '' : ' fixo'}"><span class="gt-pin-i"></span><span class="gt-pin-t" title="${esc(m.dest.name)}">${esc(String(m.dest.name).split(',')[0])}</span></div>` }) }).addTo(lyr);   // alfinete com o nome por baixo
    // nomes da origem e da entrada: um por cima e o outro por baixo, conforme qual fica mais acima no mapa, para não se taparem
    const entCima = m.me && m.entry ? m.entry.y <= m.me[1] : true;
    const dirMe = m.entry ? (entCima ? 'bottom' : 'top') : 'right', dirEnt = entCima ? 'top' : 'bottom';
    legendas = [];
    const comLegenda = (mk, txt, dir) => { mk.bindTooltip(txt, { permanent: true, direction: dir, offset: OFF_LEG[dir], className: 'gt-leg' }).addTo(lyr); legendas.push({ mk, dir }); };
    if (m.me) comLegenda(L.circleMarker(xyToLL(...m.me), { radius: 6, color: '#fffefb', weight: 2.5, fillColor: '#0b6bcb', fillOpacity: 1 }), m.meLabel || 'Está aqui', dirMe);
    if (m.entry) comLegenda(L.circleMarker(m.entry.geo, { radius: 6, color: '#1b2026', weight: 2.5, fillColor: '#fffefb', fillOpacity: 1 }), 'Entrada: ' + m.entry.name, dirEnt);
    if (m.exit) comLegenda(L.circleMarker(m.exit.geo, { radius: 6, color: '#1b2026', weight: 2.5, fillColor: '#fffefb', fillOpacity: 1 }), 'Saída: ' + m.exit.name, 'bottom');   // a saída tem a legenda sempre por baixo (só muda se aí tapasse outra)
    requestAnimationFrame(arrumarLegendas);
    if (m.walk) L.polyline(m.walkGeo && m.walkGeo.length > 1 ? m.walkGeo : [xyToLL(...m.walk[0]), xyToLL(...m.walk[1])], { color: '#0b6bcb', weight: 3, dashArray: '6 5' }).addTo(lyr);   // a pé: pelas ruas, se o servidor as mediu
    if (m.walkOutGeo && m.walkOutGeo.length > 1) L.polyline(m.walkOutGeo, { color: '#0b6bcb', weight: 3, dashArray: '6 5' }).addTo(lyr);   // da saída ao destino
    else if (m.exit && m.exit.geo && m.dest && m.dest.geo) L.polyline([m.exit.geo, m.dest.geo], { color: '#0b6bcb', weight: 3, dashArray: '6 5' }).addTo(lyr);   // sem o caminho pelas ruas (outras rotas): em linha reta, como a entrada
    drawVehiclesGeo();
    setTimeout(() => lmap.invalidateSize({ pan: false }), 50);   // sem recentrar: se o painel mudou de altura a meio, o mapa não salta
  }
  // legendas da origem, entrada e saída: nunca se podem tapar umas às outras nem ao nome do destino.
  // Cada uma tenta primeiro o lado preferido e depois os outros (cima, baixo, direita, esquerda), até ficar livre.
  const OFF_LEG = { top: [0, -6], bottom: [0, 6], right: [6, 0], left: [-6, 0] };
  let legendas = [], legendasLigadas = false;
  function arrumarLegendas() {
    if (!lmap) return;
    if (!legendasLigadas) { lmap.on('zoomend', () => requestAnimationFrame(arrumarLegendas)); legendasLigadas = true; }
    const caixa = el => { const r = el.getBoundingClientRect(); return { l: r.left - 3, t: r.top - 3, r: r.right + 3, b: r.bottom + 3 }; };
    const choca = (a, b) => a.l < b.r && b.l < a.r && a.t < b.b && b.t < a.b;
    const ocupadas = [...lmap.getContainer().querySelectorAll('.gt-pin-t, .gt-pin-i')].map(caixa);
    const bolas = legendas.map(lg => lg.mk._path ? caixa(lg.mk._path) : null);   // as bolinhas também não podem ficar tapadas por outra legenda
    legendas.forEach((lg, k) => {
      const tt = lg.mk.getTooltip(); if (!tt || !lg.mk._map) return;
      const lados = [lg.dir, ...['top', 'bottom', 'right', 'left'].filter(d => d !== lg.dir)];
      let escolhida = null;
      for (const d of lados) {
        tt.options.direction = d; tt.options.offset = L.point(OFF_LEG[d]); lg.mk.closeTooltip(); lg.mk.openTooltip();
        const el = tt.getElement(); if (!el) break;
        const cx = caixa(el);
        if (!ocupadas.some(o => choca(cx, o)) && !bolas.some((b, n) => n !== k && b && choca(cx, b))) { escolhida = cx; break; }
      }
      if (!escolhida) { tt.options.direction = lg.dir; tt.options.offset = L.point(OFF_LEG[lg.dir]); lg.mk.closeTooltip(); lg.mk.openTooltip(); const el = tt.getElement(); if (el) escolhida = caixa(el); }
      if (escolhida) ocupadas.push(escolhida);
    });
  }
  const vmk = new Map();   // marcadores dos veículos por id: só se movem (não se apagam e recriam todos os segundos, o que fazia o mapa tremer)
  function drawVehiclesGeo() {
    if (!vlyr) return;
    const vivos = new Set();
    for (const v of vistos()) {
      const r = routesById[v.route]; vivos.add(v.id);
      const st = v.type === 'observado' ? 'background:#1b2026;color:#fffefb' : v.type === 'planeado' ? 'background:#fffefb;color:#1b2026;border:2.5px dashed #1b2026' : 'background:repeating-linear-gradient(45deg,#0b6bcb 0 3px,#fffefb 3px 6px);color:#1b2026;border:2.5px solid #0b6bcb';
      const tag = v.type === 'simulado' ? '<div style="background:#0b6bcb;color:#fffefb;font:700 10px \'Barlow Condensed\';padding:1px 4px;margin-top:2px;text-align:center">SIMULADO</div>' : '';
      const temSel = !!opts.selectedVehicle && vistos().some(x => x.id === opts.selectedVehicle), eSel = v.id === opts.selectedVehicle;
      // com um autocarro escolhido: ele fica maior, com um halo a pulsar e por cima; os outros ficam pequenos e esbatidos
      const sel = eSel ? 'outline:3px solid #0b6bcb;outline-offset:3px;box-shadow:0 0 0 7px rgba(11,107,203,.25);font-size:19px !important;' : '';
      const fora = temSel && !eSel ? 'opacity:.4;transform:translate(-50%,-50%) scale(.8)' : 'transform:translate(-50%,-50%)';
      const amarelo = !(opts.vehFaded && opts.vehFaded.has(v.route)) ? '' : v.type === 'planeado' ? ';border:3px dashed #f2b705' : ';border:3px solid #f2b705';   // outras rotas que passam no destino: o contorno (tracejado) a amarelo
      const html = `<div class="${eSel ? 'gt-veh-sel' : ''}" style="${fora};display:inline-block"><div style="${st}${amarelo};border-radius:5px;padding:2px 7px;font:700 15px 'Barlow Condensed';text-align:center;${sel}">${r.short}</div>${tag}</div>`;
      let mk = vmk.get(v.id);
      if (mk && vlyr.hasLayer(mk)) { mk.setLatLng(v.geo); if (mk._html !== html) { mk.setIcon(L.divIcon({ className: '', html })); mk._html = html; } }
      else { mk = L.marker(v.geo, { icon: L.divIcon({ className: '', html }) }).addTo(vlyr); mk._html = html; mk.on('click', () => opts.onVehicle && opts.onVehicle(v.id)); vmk.set(v.id, mk); }
      mk.setZIndexOffset(eSel ? 2000 : 0);
    }
    for (const [id, mk] of vmk) if (!vivos.has(id)) { vlyr.removeLayer(mk); vmk.delete(id); }
  }

  // ---------------- API ----------------
  window.GTMap = {
    render(o) { opts = o; mode === 'esquema' ? drawSchema() : drawGeo(); },
    vehicles(vs, sel) { opts.vehicles = vs; opts.selectedVehicle = sel; mode === 'esquema' ? drawVehiclesSchema() : drawVehiclesGeo(); },
    // acompanhar o autocarro escolhido: desliza o mapa quando ele sai do centro do ecrã; pára quando o utilizador arrasta o mapa
    acompanhar(v, ligar) {
      if (ligar) { segue = true; return; }
      if (!segue || !v || mode !== 'geo' || !lmap || !v.geo) return;
      if (!lmap._gtArrasto) { lmap._gtArrasto = true; lmap.on('dragstart', () => { segue = false; }); }
      if (!lmap.getBounds().pad(-0.25).contains(v.geo)) lmap.panTo(v.geo, { animate: true, duration: 0.8 });
    },
    setMode(m) {
      const at = document.getElementById('attrib'); if (at) at.classList.toggle('esquema', m === 'esquema');   // no esquema não há mapa do OSM por baixo, por isso o crédito sai
      mode = m;
      document.getElementById('svgmap').style.display = m === 'esquema' ? '' : 'none';
      document.getElementById('geomap').style.display = m === 'geo' ? '' : 'none';
      this.render(opts);
    },
    mode: () => mode,
    resize(suave) { if (lmap) lmap.invalidateSize(suave ? { pan: false, debounceMoveend: true } : { animate: false }); if (mode === 'esquema' && real()) setVB(); },   // suave: o mapa não se recentra (não salta) e só se redesenha no fim
    zoomIn() { mode === 'esquema' ? zoom(1 / 1.3) : lmap.zoomIn(); },
    zoomOut() { mode === 'esquema' ? zoom(1.3) : lmap.zoomOut(); },
    focusRoute, guardarVista, voltarVista, focusPonto, focusPontos,
    // telemóvel: a vista exata (centro e zoom) para a manter enquanto a folha sobe e desce — o mapa não pode mudar de zoom sozinho
    vistaAtual() { return mode === 'esquema' ? { mode, vb: { ...vb } } : lmap ? { mode, c: lmap.getCenter(), z: lmap.getZoom() } : null; },
    porVista(v) { if (!v || v.mode !== mode) return; if (mode === 'esquema') { vb = { ...v.vb }; setVB(); } else if (lmap) { lmap.invalidateSize({ animate: false, pan: false }); lmap.setView(v.c, v.z, { animate: false }); } },
    vistaAuto: () => vistaAuto,
    // mostrar um ponto escolhido (ex.: a paragem tocada) sem mudar o zoom: só desliza se estiver tapado pelos botões ou pelo painel
    mostrar(geo) {
      if (!lmap || mode === 'esquema' || !geo) return;
      const p = lmap.latLngToContainerPoint(geo), t = lmap.getSize(), mob = innerWidth <= 760;
      const m = mob ? { t: 150, b: 70, l: 40, r: 40 } : { t: 140, b: 80, l: 70, r: 90 };
      const dx = p.x < m.l ? p.x - m.l - 20 : p.x > t.x - m.r ? p.x - (t.x - m.r) + 20 : 0, dy = p.y < m.t ? p.y - m.t - 20 : p.y > t.y - m.b ? p.y - (t.y - m.b) + 20 : 0;
      if (dx || dy) lmap.panBy([dx, dy], { animate: true, duration: 0.35 });
    },
    fit() { vistaAuto = true; if (mode === 'esquema') fit(); else { const reg = opts.region && opts.region.id, own = (window.GT && GT.real && reg) ? D.stops.filter(s => s.region === reg && s.geo).map(s => s.geo) : [];
      if (innerWidth <= 760 && window.GT && GT.real && reg && own.length <= 20 && typeof RG === 'function' && RG(reg) && RG(reg).hasData && !RG(reg).loaded) return;   // telemóvel: espera pelas paragens da região (enquadrar antes e depois fazia o mapa piscar)   // dados reais: vai para a propria regiao (as linhas do CIM atravessam varios concelhos)
      const all = own.length > 20 ? own : D.routes.filter(r => (opts.routes || []).includes(r.id)).flatMap(r => r.geo); if (all.length) { const mob = innerWidth <= 760; lmap.invalidateSize({ animate: false, pan: false });   /* o tamanho do mapa tem de estar certo ANTES de enquadrar: com o tamanho antigo (painel ainda noutra altura) ficava mais perto e desviado para a direita */
        lmap.fitBounds(all, mob ? { paddingTopLeft: [8, 128], paddingBottomRight: [8, 56], animate: false } : { padding: [30, 30] }); if (mob) lmap.invalidateSize({ animate: false }); const hy = lmap.getContainer().clientHeight, extra = mob ? Math.max(0, Math.min(1.5, Math.log2(330 / Math.max(120, hy - 184)))) : 0; const mais = (own.length > 20 ? 0.5 : 0) + extra; if (mais) lmap.setZoom(lmap.getZoom() + mais, { animate: false }); if (mob && own.length > 20) lmap.panBy([-35, 12], { animate: false });   /* telemóvel: as linhas da região um pouco mais à direita e mais acima (como no print do Nuno, 15/12 02:17) */ } } },   // telemóvel: com a folha mais alta o mapa é mais baixo; o zoom fica como com o mapa maior (as linhas da região enchem o mapa)   // no telemóvel desconta os botões a flutuar
    focus(x, y) { if (mode === 'esquema') { vb = { x: x - 300, y: y - 228, w: 600, h: 456 }; setVB(); } else lmap.setView(xyToLL(x, y), 15); },
  };
})();
