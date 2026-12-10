/* GeoTransit · Painel lateral · Rotas: por região (lista de rotas, temas do MAP e horários de uma paragem), por destino e perto de mim.
   Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html.
   4SRS: UC01 {0a.1.1.i} {0a.1.3.i} {0a.1.4.i} e UC03 {0a.3.1.i}. */

// ======================= UC01 · Consultar o mapa por região ou destino =======================
// O utilizador escolhe uma região (ou um destino) e o mapa mostra só as rotas e as paragens dessa zona, com a próxima partida, e os temas do MAP.
// Por região (passos 1 a 3):
// Autoridades ligadas por região (dados reais): por defeito só a do município; as outras (CIM Cávado, CIM Ave...) ligam-se nos botões. null = todas.
// UC01 · {0a.1.1.i}: autoridades ligadas por região (filtro das rotas mostradas).
function authOn(region) { S.authOn = S.authOn || {}; if (!(region in S.authOn)) { const m = regionAuth(region); S.authOn[region] = m ? [m.id] : null; } return S.authOn[region]; }
// autoridades que a regiao oferece: a do proprio municipio e as CIM (rotas de outros municipios que so passam pela regiao nao entram)
function regionAuths(rd) { const m = regionAuth(S.region); return rd.authorities.filter(a => (m && a.id === m.id) || a.id.startsWith('cim-')); }
// ordem numérica crescente pelo número da linha (5, 12, 13 ... 101, 9304); as que não começam por número vão para o fim, por ordem alfabética
const numLinha = r => { const m = String(r.short || '').match(/^\d+/); return m ? +m[0] : Infinity; };
const porNumero = (a, b) => numLinha(a) - numLinha(b) || String(a.short).localeCompare(String(b.short), 'pt', { numeric: true });
function regionRoutesShown() { const rd = S.regionData; if (!rd || !rd.routes) return []; if (!GT.real || !S.region) return rd.routes.slice().sort(porNumero); const ofer = regionAuths(rd).map(a => a.id), on = authOn(S.region); return rd.routes.filter(r => ofer.includes(r.authority) && (!on || on.includes(r.authority))).sort(porNumero); }
// UC01 — passos 1 a 3 (+A3, A4)
// UC01 · {0a.1.1.i} pesquisa no mapa (lista de rotas da região) e {0a.1.4.i} temas do MAP.
function sideRegion() {
  let h = modelo('rotas/h-1');
  if (!S.region) {                     // lista das regiões, como a lista de rotas
    const REGC = { braga: ['#0f6b3f', 'BRG'], viana: ['#006a87', 'VCT'], guimaraes: ['#f5ad00', 'GMR'], barcelos: ['#dc0a14', 'BCL'], famalicao: ['#424848', 'VNF'] };   // cores dos vértices do símbolo (Famalicão fica a cinzento para não repetir o amarelo)
    const rows = D.regions.map(g => { const n = g.nRoutes ?? D.routes.filter(r => r.region === g.id).length; const a = regionAuth(g.id); const [col, ab] = REGC[g.id] || ['#1b2026', g.name.slice(0, 3).toUpperCase()];
      return modelo('rotas/rows-1', { a, ab, col, g, n }); }).join('');
    return modelo('rotas/sideRegion-1', { rows });
  }
  const rd = S.regionData;
  if (!rd) return h + modelo('rotas/sideRegion-2');
  if (rd.noData) return h + modelo('rotas/sideRegion-3', { rd });
  const shown = regionRoutesShown();
  const rows = shown.map(r => modelo('rotas/rows-2', { r })).join('');
  const onA = GT.real ? authOn(S.region) : null;
  const chips = GT.real && regionAuths(rd).length > 1 ? regionAuths(rd).map(a => { const on = !onA || onA.includes(a.id), n = rd.routes.filter(r => r.authority === a.id).length;
    return `<button class="btn light small" data-auth="${a.id}" aria-pressed="${on}" title="${esc(a.name)}" style="${on ? 'background:#1b2026;color:#fffefb;' : ''}">${esc(a.id.startsWith('cm-') ? 'Município' : a.name.replace(/^CIM d[oa] /, 'CIM '))} · ${n}</button>`; }).join('') : '';   // nome curto para caberem os três numa linha; o completo fica no title
  const a3 = rd.authorities.filter(a => !a.published).map(a => modelo('rotas/a3-1', { a })).join('');
  const G = RG(S.region), au = regionAuth(S.region);
  const TH = { paragens: 'Paragens', carregadores: 'Carregadores', estacionamento: 'Estacionamento' };
  const empty = { paragens: false, carregadores: !G.chargers.length, estacionamento: !G.parking.length };
  const theme = k => modelo('rotas/theme-1', { TH, k });
  const warn = Object.keys(TH).filter(k => empty[k] && S.themes[k]).map(k => modelo('rotas/warn-1', { TH, k })).join('');
  if (rd.semServicoHoje) h += modelo('rotas/sideRegion-4', { rd });   // dados reais
  h += modelo('rotas/sideRegion-5', { a3, rd, rows, chips, shown });
  const nOn = Object.values(S.themes).filter(Boolean).length;
  h += modelo('rotas/sideRegion-6', { au, nOn, theme, warn });
  h += modelo('rotas/sideRegion-7');
  return h;
}
// UC01 passo 4 (+A5)
// UC01 · {0a.1.3.i} detalhe da rota: horários de uma paragem (serviço {0a.1.1.c}).
async function openStop(id) { S.stop = id; S.stopData = null; renderMapPage(); S.stopData = await consulta.paragem(id, S.day); renderSide(); }
// UC01 · {0a.1.3.i} detalhe da rota: horários da paragem e rotas que passam nela.
function sideStop() {
  const s = stopsById[S.stop]; const d = S.stopData;
  let h = modelo('rotas/h-2', { s });
  h += modelo('rotas/sideStop-1', { s });
  const days = [['uteis', 'Dias úteis'], ['sabados', 'Sábados'], ['domingos', 'Domingos']];
  h += modelo('rotas/sideStop-2', { days });
  if (!d) return h + modelo('rotas/sideStop-3');
  const today = S.day === dayType();
  h += modelo('rotas/sideStop-4', { today });
  for (const row of d.rows) {
    const t = row.note ? modelo('rotas/t-1', { row }) : row.times === null ? modelo('rotas/t-2') : row.times.length ? modelo('rotas/t-3', { row }) : modelo('rotas/t-4');
    h += modelo('rotas/sideStop-5', { row, t });
  }
  h += modelo('rotas/sideStop-6');
  if (d.notice) h += modelo('rotas/sideStop-7', { d });
  if (d.rows.some(r => r.times === null)) h += modelo('rotas/sideStop-8');
  h += modelo('rotas/sideStop-9', { s });
  return h;
}

// UC01 A1/A2 · procurar por destino (paragem, localidade ou ponto de interesse):
// UC01 A1 / A2
// UC01 A1/A2 · {0a.1.1.i} pesquisa no mapa (destino); serviço {0a.1.2.c}.
function sideDestino() {
  const r = S.dest.res;
  let h = modelo('rotas/h-3');
  if (!r) return h + (GT.real ? modelo('rotas/sideDestino-1')
    : modelo('rotas/sideDestino-2'));
  if (r.notFound) return h + modelo('rotas/sideDestino-3');
  if (r.routes.length) {
    h += modelo('rotas/sideDestino-4', { r });
    h += modelo('rotas/sideDestino-5', { r });
    h += modelo('rotas/sideDestino-6');
  } else {
    h += modelo('rotas/sideDestino-7', { r });
  }
  return h;
}

// ======================= UC03 · Encontrar a paragem mais próxima a partir da minha localização =======================
// O passageiro indica o destino e o Sistema mostra a paragem mais próxima a partir da sua localização (ou do ponto marcado no mapa, A1).
// UC03 (+A1, A2)
// UC03 · {0a.3.1.i} perto de mim e paragem de entrada; serviços {0a.3.1.c} e {0a.3.2.c}.
function sidePerto() {
  const P = S.perto; let h = modelo('rotas/h-4');
  if (P.phase === 'ask') {
    return h + modelo('rotas/sidePerto-1');
  }
  if (P.phase === 'marking') {
    return h + modelo('rotas/sidePerto-2');
  }
  h += modelo('rotas/sidePerto-3', { P });
  const r = P.res;
  if (r && r.notFound) h += modelo('rotas/sidePerto-4');
  else if (r && r.none) h += modelo('rotas/sidePerto-5', { r });
  else if (r && r.route) h += modelo('rotas/sidePerto-6', { r });
  h += modelo('rotas/sidePerto-7');
  return h;
}
