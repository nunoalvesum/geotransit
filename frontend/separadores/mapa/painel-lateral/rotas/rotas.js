/* ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
 Pacote(s) (M2):   Consulta do mapa; Paragem de entrada
 Papel (pattern):  Layers: camada de apresentacao (interfaces; no: browser do utilizador)
 UC folha (M2 s.10): 1.1, 1.2, 1.3, 1.4, 3.1, 3.2
 Objetos proprios:  {0a.1.1.i} lista e pesquisa de rotas, {0a.1.3.i} detalhe da rota e horarios da paragem, {0a.1.4.i} temas, {0a.3.1.i} perto de mim
 De outros UC:      {0a.1.1.i} (caixa de destino do 1.2); {0a.3.1.i} (paragem de entrada do 3.2)
 Requisitos (M1):  FUN-03, FUN-04, FUN-05, FUN-12, INT-12, DES-03, CON-06
 Decisoes (M2):    DC10
 ---------------------------------------------------------------------------------------------------------------------- */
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
// rota sem partidas hoje: diz em que dias circula, para não parecer um erro
const semServicoTexto = r => ({ fimdesemana: 'Só ao fim de semana', sabados: 'Só aos sábados', domingos: 'Só aos domingos', uteis: 'Só em dias úteis', nenhum: 'Sem serviço esta semana' })[r.soCircula] || 'Sem serviço hoje';
// sugestões do Destino (testadas: todas dão um lugar com linhas perto). [texto do botão, o que se procura]
// [texto, o que se procura, tipo] - cinco por cidade, uma de cada cor do pentágono (testadas: todas dão um lugar com linhas perto)
const SUGESTOES_DESTINO = [
  ['braga', [['Sé de Braga', 'Sé de Braga', 'mon'], ['Theatro Circo', 'Theatro Circo', 'cul'], ['Bom Jesus do Monte', 'Bom Jesus do Monte', 'mon'], ['Hospital de Braga', 'Hospital de Braga', 'sau'], ['Universidade do Minho', 'Universidade do Minho', 'ens']]],
  ['guimaraes', [['Centro de Guimarães', 'Guimarães', 'cen'], ['Castelo de Guimarães', 'Castelo de Guimarães', 'mon'], ['Paço dos Duques', 'Paço dos Duques', 'mon'], ['Centro Cultural Vila Flor', 'Centro Cultural Vila Flor', 'cul'], ['Universidade do Minho (Azurém)', 'Universidade do Minho Azurém', 'ens']]],
  ['barcelos', [['Centro de Barcelos', 'Barcelos', 'cen'], ['Igreja do Senhor da Cruz', 'Igreja do Senhor da Cruz Barcelos', 'mon'], ['Teatro Gil Vicente', 'Teatro Gil Vicente', 'cul'], ['Hospital de Barcelos', 'Hospital Santa Maria Maior Barcelos', 'sau'], ['Museu de Olaria', 'Museu de Olaria', 'cul']]],
  ['famalicao', [['Centro de Famalicão', 'Famalicão', 'cen'], ['Casa das Artes', 'Casa das Artes Famalicão', 'cul'], ['Fundação Cupertino de Miranda', 'Fundação Cupertino de Miranda', 'cul'], ['Hospital de Famalicão', 'Hospital de Famalicão', 'sau'], ['Parque da Devesa', 'Parque da Devesa', 'par']]]];
const TIPO_SUGESTAO = { mon: ['MON', 'Monumento'], cul: ['CUL', 'Cultura'], sau: ['SAÚ', 'Saúde'], ens: ['ENS', 'Ensino'], cen: ['CEN', 'Centro da cidade'], par: ['PAR', 'Parque'] };
// as 5 cores das regiões (pela mesma ordem e no mesmo tom claro da lista de regiões): cada sugestão fica com uma
const CORES_PENTAGONO = ['#0f6b3f', '#dc0a14', '#424848', '#f5ad00', '#006a87'];
// cidade das sugestões: a escolhida aqui ou, se ainda não se escolheu, a região aberta no separador Região
const destCidade = () => S.dest.cidade || S.region || 'braga';
// primeiro as rotas que ainda têm partidas hoje (à noite ficam em cima as noturnas), depois as que já acabaram hoje, por fim as que não circulam hoje; dentro de cada grupo, por número
const grupoPartida = r => r.next ? 0 : r.semServicoHoje ? 2 : 1;
const porPartida = (a, b) => grupoPartida(a) - grupoPartida(b) || porNumero(a, b);
function regionRoutesShown() { const rd = S.regionData; if (!rd || !rd.routes) return []; if (!GT.real || !S.region) return rd.routes.slice().sort(porNumero); const ofer = regionAuths(rd).map(a => a.id), on = authOn(S.region); return rd.routes.filter(r => ofer.includes(r.authority) && (!on || on.includes(r.authority))).sort(porPartida); }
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
  // CON-01: a licença de cada tema por baixo do seu nome (curta, para os três continuarem na mesma linha); a autoridade de origem vai no título (ao passar o rato)
  const theme = k => modelo('rotas/theme-1', { TH, k, T: (G.temas || {})[k] });
  const warn = Object.keys(TH).filter(k => empty[k] && S.themes[k]).map(k => modelo('rotas/warn-1', { TH, k })).join('');
  if (rd.semServicoHoje) h += modelo('rotas/sideRegion-4', { rd });   // dados reais
  h += modelo('rotas/sideRegion-5', { a3, rd, rows, chips, shown });
  const nOn = Object.values(S.themes).filter(Boolean).length;
  h += modelo('rotas/sideRegion-6', { au, nOn, theme, warn });
  h += modelo('rotas/sideRegion-7');
  // (a data da última importação do MAP já não aparece aqui, para poupar espaço: FIA-06 continua a vê-la nos Fornecimentos, UC05)
  return h;
}
// UC01 passo 4 (+A5)
// UC01 · {0a.1.3.i} detalhe da rota: horários de uma paragem (serviço {0a.1.1.c}).
// abrir uma paragem: o mapa fica onde está (sem zoom); só desliza se a paragem ficou tapada pelos botões ou pelo painel
async function openStop(id) { if (S.stop === id) { S.stop = null; S.stopData = null; renderMapPage(); return; }   // clicar outra vez na mesma paragem fecha-a
  S.stop = id; S.stopData = null; S.veh = null; renderMapPage(); { const s = stopsById[id]; if (s && s.geo) GTMap.mostrar(s.geo); } S.stopData = await consulta.paragem(id, S.day); renderSide(); GTMap.vehicles(S.stopData.buses || [], null); }
// UC02: quando chega o autocarro mais próximo e de que tipo é a posição
// «Avisar-me deste autocarro»: um autocarro (veiculo) ou o próximo da linha (rota) a caminho da paragem; chave «paragem|veiculo|rota»
function seguirHtml(paragem, veiculo, rota, compacto) {
  if (typeof GTPush === 'undefined' || !paragem || !stopsById[paragem]) return '';
  const chave = paragem + '|' + (veiculo || '') + '|' + (rota || '');
  return modelo('veiculos/seguir-1', { chave, veiculo, rota, compacto, nome: stopsById[paragem].name, seguir: GTPush.aSeguir(paragem, veiculo, rota), msg: S.seguirMsg && S.seguirMsg.chave === chave ? S.seguirMsg : null });
}
function etaTexto(b) { return b.etaMin == null ? `a ${b.meters} m` : b.etaMin <= 0 ? 'a chegar' : `${b.etaMin} min · ${b.meters} m`; }
function tipoVeiculoTexto(t) { return t === 'observado' ? 'tempo real' : t === 'simulado' ? 'simulado' : 'planeado'; }
// sentido "origem → destino": a origem é a outra ponta do nome da linha (ex.: PONTE DE PRADO - BOM JESUS) ou, se o destino não for uma das pontas, a primeira paragem da viagem
const semAcento = x => String(x || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toUpperCase().replace(/\s+/g, ' ').trim();
function sentidoTexto(row) {
  const dest = row.headsign, pontas = String(row.route.name || '').split(/\s+-\s+/);
  let orig = null;
  if (pontas.length === 2) { if (semAcento(pontas[1]) === semAcento(dest)) orig = pontas[0]; else if (semAcento(pontas[0]) === semAcento(dest)) orig = pontas[1]; }
  if (!orig && row.origem && semAcento(row.origem) !== semAcento(dest)) orig = row.origem.toUpperCase();
  return orig ? orig + ' → ' + dest : dest;
}
// UC01 · {0a.1.3.i} detalhe da rota: horários da paragem e rotas que passam nela.
function sideStop() {
  const s = stopsById[S.stop]; const d = S.stopData;
  const bus = S.veh && d && d.buses ? d.buses.find(b => b.id === S.veh) : null;
  let h = modelo('rotas/h-2', { s, bus });   // com um autocarro escolhido, «Voltar» volta à paragem
  const days = [['uteis', 'Dias úteis'], ['sabados', 'Sábados'], ['domingos', 'Domingos']];
  h += modelo('rotas/sideStop-1', { s, days: bus ? null : days });   // os dias ficam ao lado do nome da paragem
  if (bus) return h + modelo('veiculos/sideVehicles-1', { r: routesById[bus.route], sel: bus, chega: bus.etaMin != null ? { nome: s.name, min: bus.etaMin } : null })   // UC02 passo 3-4: o autocarro escolhido
    + seguirHtml(S.stop, bus.id, bus.route);   // avisos deste autocarro
  h += modelo('rotas/sideStop-2', {});
  if (!d) return h + modelo('rotas/sideStop-3');
  const today = S.day === dayType();
  if (today) h += d.buses && d.buses.length ? modelo('rotas/sideStop-10', { buses: d.buses }) : modelo('rotas/sideStop-11');   // UC02: o autocarro mais próximo (ou, sem nenhum a circular, A2: as partidas)
  if (today && typeof GTPush !== 'undefined') {   // avisos do próximo autocarro de cada linha desta paragem
    const ids = new Set([...d.rows.filter(r => r.route && r.times && r.times.length).map(r => r.route.id), ...(d.buses || []).map(b => b.route)]);   // só linhas com partidas hoje ou um autocarro a caminho
    const linhas = [...ids].map(id => routesById[id]).filter(Boolean).sort(porNumero);
    const msg = S.seguirMsg && S.seguirMsg.chave.startsWith(S.stop + '||') ? S.seguirMsg : null;
    if (linhas.length) h += modelo('veiculos/seguir-linhas', { s, linhas, msg });
  }
  h += modelo('rotas/sideStop-4', { today });
  const linhas = d.rows.slice().sort((a, b) => porNumero(a.route, b.route));   // por número de linha (2, 3, 9, 52, 98, 949)
  for (const row of linhas) {
    const t = row.note ? modelo('rotas/t-1', { row }) : row.times === null ? modelo('rotas/t-2') : row.times.length ? modelo('rotas/t-3', { row }) : modelo('rotas/t-4');
    h += modelo('rotas/sideStop-5', { row, t });
  }
  h += modelo('rotas/sideStop-6');
  if (d.notice) h += modelo('rotas/sideStop-7', { d });
  if (d.rows.some(r => r.times === null)) h += modelo('rotas/sideStop-8');
  h += modelo('rotas/sideStop-9', { s });
  return h;
}

// tempos da melhor opção: a pé (pelas ruas, se o servidor os mediu; senão ~80 m/min), de autocarro (pelo horário) e total; hora de sair e de chegar
// nomes em maiúsculas (ex.: «AVENIDA DA LIBERDADE») passam a «Avenida da Liberdade», para caberem e lerem-se melhor
// tempo real face ao horario: «+3 min» (atrasado) ou «−2 min» (adiantado); '' se for a mesma hora ou faltar uma das horas
function difHorario(plan, real) {
  if (!plan || !real || plan === real) return '';
  const m = t => { const [h, mi] = String(t).split(':').map(Number); return h * 60 + mi; };
  let d = m(real) - m(plan); if (d > 720) d -= 1440; if (d < -720) d += 1440;
  return d ? (d > 0 ? '+' : '−') + Math.abs(d) + ' min' : '';
}
function nomeBonito(t) {
  t = String(t || ''); if (t !== t.toUpperCase()) return t;
  return t.toLowerCase().replace(/(^|[\s(\-\/])([a-zà-ÿ])/g, (m, a, c) => a + c.toUpperCase()).replace(/ (Da|De|Do|Das|Dos|E|A|O)(?= )/g, s => s.toLowerCase());
}
function temposViagem(b) {
  const pe = (s, m) => Math.max(1, Math.round(s ? s / 60 : (m || 0) / 80));
  const hm = x => { const [h, m] = x.split(':').map(Number); return h * 60 + m; }, fmt = x => { x = ((x % 1440) + 1440) % 1440; return String(Math.floor(x / 60)).padStart(2, '0') + ':' + String(x % 60).padStart(2, '0'); };
  const pe1 = pe(b.walkInSecs, b.meters), pe2 = b.destMeters > 30 ? pe(b.walkOutSecs, b.destMeters) : 0;
  const bus = b.busSecs != null ? Math.max(1, Math.round(b.busSecs / 60)) : (b.next && b.arrive ? hm(b.arrive) - hm(b.next) : null);
  // paragens da viagem desde a entrada até à saída (do percurso que o servidor manda para desenhar a linha)
  const ids = (b.path && b.path.stops) || [], i = ids.indexOf(b.stop && b.stop.id), j = i < 0 ? -1 : ids.indexOf(b.destStop && b.destStop.id, i + 1);
  const paragens = i >= 0 && j > i ? ids.slice(i, j + 1).map(id => stopsById[id]).filter(Boolean) : [];
  return { paragens, pe1, pe2, bus, total: bus != null ? pe1 + bus + pe2 : null, sair: b.next ? fmt(hm(b.next) - pe1) : null, chega: b.arrive ? fmt(hm(b.arrive) + pe2) : null };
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
  if (S.dest.origem && S.dest.melhor && S.dest.melhor.aPe) h += modelo('rotas/sideDestino-aPe', { a: S.dest.melhor.aPe });   // o autocarro não poupa 3 min: primeiro a sugestão de ir a pé
  if (S.dest.origem && S.dest.melhor) h += modelo('rotas/sideDestino-8', { b: S.dest.melhor, t: temposViagem(S.dest.melhor) });   // com origem: a melhor linha direta, passo a passo
  if (r.routes.length) {
    if (!(S.dest.origem && S.dest.melhor)) {
      h += modelo('rotas/sideDestino-4', { r });
      if (S.dest.rotasFechada) h += '<div class="dspacer"></div>';   // lista recolhida: os temas ficam encostados em baixo
    } else {   // com origem: as outras rotas ficam numa secção que abre e fecha, por ordem de distância à origem
      const og = S.dest.origem.geo, dm = (a, b) => Math.hypot((a[0] - b[0]) * 110540, (a[1] - b[1]) * 111320 * Math.cos(a[0] * Math.PI / 180));
      const rs = (S.dest.melhor.outras || []).map(o => ({ x: Object.assign({}, o.route, { stopName: o.destStop.name, timetable: true, next: o.next, nextPlan: o.nextPlan, nexts: o.nexts }), m: o.meters }));   // as melhores primeiro (o servidor ordena), só no sentido certo e com partida hoje
      const mb = S.dest.melhor;   // a melhor opcao tambem entra na lista, com as suas proximas horas
      if (mb && mb.route && mb.destStop) rs.unshift({ x: Object.assign({}, mb.route, { stopName: mb.destStop.name, timetable: true, next: mb.next, nextPlan: mb.nextPlan, nexts: mb.nexts, melhor: true }), m: mb.meters });
      h += modelo('rotas/sideDestino-9', { rs });
      h += '<div class="dspacer"></div>';   // o espaço livre fica por cima dos temas: os temas e «Ver veículos» ficam sempre encostados em baixo
    }
    if (!(S.dest.origem && S.dest.melhor)) { h += modelo('rotas/sideDestino-5', { r }); h += modelo('rotas/sideDestino-6'); }   // com origem é só a viagem (rotas): sem temas nem «Ver veículos» no fundo   // com origem, «Ver o autocarro» fica por baixo da linha escolhida (e na melhor opção), não no fundo
  } else {
    h += modelo('rotas/sideDestino-7', { r });
    h += modelo('rotas/sideDestino-5', { r });   // também sem rotas diretas: os temas perto do destino aparecem sempre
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
