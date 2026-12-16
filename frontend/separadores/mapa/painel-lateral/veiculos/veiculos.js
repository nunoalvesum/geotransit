/* ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
 Pacote(s) (M2):   Veiculos em movimento
 Papel (pattern):  Layers: camada de apresentacao (interfaces; no: browser do utilizador)
 UC folha (M2 s.10): 2.1 (o 2.2 foi fundido no 2.1)
 Objetos proprios:  {0a.2.1.i} veiculos no mapa e ficha do veiculo; lista de autocarros da paragem
 De outros UC:      {0a.2.1.i} (interface e ficha do 2.2)
 Requisitos (M1):  FUN-08, FUN-09, INT-06, DES-01, FIA-03
 Decisoes (M2):    DC5, DC10
 ---------------------------------------------------------------------------------------------------------------------- */
/* GeoTransit · Painel lateral · Veículos no mapa: painel e atualização contínua das posições.
   Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html.
   4SRS: UC02 {0a.2.1.i}. */

// ======================= UC02 · Ver veículos em movimento =======================
// Depois de filtrar o mapa, o utilizador vê os veículos das rotas filtradas a mexer, e o Sistema indica sempre se a posição é observada, planeada ou simulada.
// UC02 (+A1, A2)
// UC02 · {0a.2.1.i} veículos no mapa (camada e ficha); serviço {0a.2.1.c}.
function sideVehicles() {
  const vs = S.vehicles; const sel = vs.find(v => v.id === S.veh);
  let h = cabecalhoModo() + modelo('veiculos/h-1', { vs, sel });   // «Voltar» fica no canto superior esquerdo   // os separadores e as cidades ficam em cima, como nos outros painéis
  if (sel) {
    const r = routesById[sel.route];
    const mb = S.mode === 'destino' && S.dest.melhor;   // Onde quer ir?: os avisos são até à paragem onde se apanha o autocarro (da melhor opção ou da linha escolhida na lista)
    const opA = S.mode === 'destino' && S.vehAlvo && S.vehAlvo.op && S.vehAlvo.op.route.id === sel.route ? S.vehAlvo.op : (mb && mb.stop && mb.route && mb.route.id === sel.route ? mb : null);
    const chega = opA && opA.stop && sel.etaMin != null ? { nome: opA.stop.name, min: sel.etaMin } : null;   // quanto falta para chegar à paragem de entrada
    h += modelo('veiculos/sideVehicles-1', { r, sel, chega });
    if (opA && opA.stop) h += seguirHtml(opA.stop.id, sel.id, sel.route);
    else h += seguirVeiculo(sel);
    return h;
  }
  if (!vs.length && S.vehAlvo) return h + modelo('veiculos/sideVehicles-nenhum', { op: S.vehAlvo.op });   // Destino: nenhum autocarro desta linha a caminho da paragem de entrada
  if (!vs.length) {
    const rows = filteredRouteIds().map(id => routesById[id]);
    return h + modelo('veiculos/sideVehicles-2', { rows });
  }
  const byType = { observado: 0, planeado: 0, simulado: 0 }; vs.forEach(v => byType[v.type]++);
  h += modelo('veiculos/sideVehicles-3', { vs });
  h += modelo('veiculos/sideVehicles-4', { byType });
  return h;
}

// «Avisar-me deste autocarro» a partir do mapa: escolhe-se a paragem entre as que o autocarro ainda vai servir nos próximos 30 min
// (o servidor sabe a viagem, por isso é a paragem certa e não a do outro lado da rua com o mesmo nome);
// por omissão a paragem de onde se veio, se o autocarro lá passar, ou a próxima
function seguirVeiculo(sel) {
  if (typeof GTPush === 'undefined') return '';
  const L = S.segStops, mesmo = L && L.veh === sel.id;
  if (!mesmo || (!L.aPedir && Date.now() - L.t > 60e3)) {   // pede a lista (e atualiza-a de minuto a minuto)
    S.segStops = { veh: sel.id, stops: mesmo ? L.stops : null, t: mesmo ? L.t : 0, aPedir: true };
    fetch('/api/push/paragens-do-autocarro?id=' + encodeURIComponent(sel.id)).then(r => r.json()).catch(() => ({ stops: [] }))
      .then(j => { if (S.veh !== sel.id) return; S.segStops = { veh: sel.id, stops: (j.stops || []).filter(x => stopsById[x.id]), t: Date.now(), aPedir: false }; renderSide(); });
  }
  if (!S.segStops.stops) return '';
  const frente = S.segStops.stops;
  if (!frente.length) return '';
  const ids = frente.map(x => x.id);
  if (!S.segParagem || S.segParagem.veh !== sel.id || !ids.includes(S.segParagem.id)) S.segParagem = { veh: sel.id, id: ids.includes(S.stop) ? S.stop : ids[0] };
  const p = S.segParagem.id;
  return modelo('veiculos/seguir-paragem', { frente, p }) + seguirHtml(p, sel.id, sel.route);
}

// ======================= atualização contínua =======================
// veículos: atualização contínua (na versão final, ligação persistente ao servidor de consulta)
// UC02 · {0a.2.1.i}: atualização contínua das posições (serviço {0a.2.1.c}).
// Com uma paragem aberta (e a camada "Veículos" desligada) atualiza os autocarros da paragem, de 1 em 1 s
// os veículos que estão no mapa: os da camada "Veículos" ou, com uma paragem aberta, os autocarros dessa paragem
function veiculosAtuais() { return S.vehOn ? S.vehicles : (S.stop && S.stopData && S.stopData.buses) || []; }
// com uma paragem aberta, clicar num autocarro leva o mapa até ele (e à paragem, para se ver a distância entre os dois)
function irAoVeiculo(id) {
  if (window.GTMap && GTMap.acompanhar) GTMap.acompanhar(null, true);   // escolher um autocarro volta a ligar o acompanhamento
  if (S.vehOn) { const v = (S.vehicles || []).find(x => x.id === id); if (v) GTMap.focusPonto(v, 16.5); return; }   // camada «Veículos»: aproxima ao autocarro escolhido
  if (!S.stop) return;
  const b = ((S.stopData && S.stopData.buses) || []).find(x => x.id === id); if (!b) return;
  const s = stopsById[S.stop];
  GTMap.focusPontos(s ? [{ xy: [s.x, s.y], geo: s.geo }, b] : [b]);
}
let ultimaParagem = 0;
async function atualizarParagem() {
  if (Date.now() - ultimaParagem < 1000) return;
  ultimaParagem = Date.now();
  const id = S.stop, dia = S.day;
  const d = await consulta.paragem(id, dia);
  if (S.stop !== id || S.day !== dia || S.vehOn) return;           // mudou entretanto
  S.stopData = d; if (S.veh && !(d.buses || []).some(b => b.id === S.veh)) { S.veh = null; return renderMapPage(); }
  GTMap.vehicles(d.buses || [], S.veh); acompanharEscolhido(d.buses || []);
}
// o mapa acompanha o autocarro escolhido: quando ele se aproxima da borda, o mapa desliza (até o utilizador arrastar o mapa)
function acompanharEscolhido(vs) { const v = S.veh && vs.find(x => x.id === S.veh); if (v && GTMap.acompanhar) GTMap.acompanhar(v); }
// Destino: «Ver o autocarro» mostra só o autocarro que se vai apanhar (S.vehAlvo = { op: opção da linha, id }), nunca os outros da linha:
// o que a paragem de entrada diz que chega primeiro dessa linha (o servidor só dá os que ainda vêm a caminho dela; aqui pedem-se os próximos 60 min).
// Sem nenhum a caminho: a lista fica vazia, com a próxima partida (não se escolhe um autocarro qualquer, que pode já ter passado a paragem).
async function soOAlvo(vs) {
  const a = S.vehAlvo, op = a.op;
  let bs = [];   // os que a paragem de entrada diz que vêm a caminho dela (com o tempo até lá e o sentido da viagem que vão fazer)
  try { const dd = await consulta.paragem(op.stop.id, dayType(), 60); bs = (dd && dd.buses || []).filter(b => (b.route && b.route.id ? b.route.id : b.route) === op.route.id); } catch (e) { }
  // só os que ainda se apanham: chegam à paragem depois de a pessoa lá chegar a pé. Um que já não se alcança sai logo (passa-se ao seguinte).
  const aPeMin = Math.floor(op.walkInSecs ? op.walkInSecs / 60 : (op.meters || 0) / 80);
  // os 60 min sao para os autocarros em tempo real; um planeado (so horario, sem atraso nem adiantamento) so aparece se chegar dentro de 30 min,
  // senao fica a mensagem com a hora do horario
  const apanha = b => (b.type !== 'planeado' || b.etaMin == null || b.etaMin <= 30) && (b.etaMin == null || b.etaMin >= aPeMin);
  if (a.id) { const b = bs.find(x => x.id === a.id); if (b && apanha(b)) return [b]; }
  // o da partida da opção (op.next): entre os que se apanham, o que chega mais perto dessa hora
  const hm = t => { const [h, m] = String(t).split(':').map(Number); return h * 60 + m; };
  const agora = new Date(), agoraMin = agora.getHours() * 60 + agora.getMinutes();
  const dif = b => b.etaMin == null || !op.next ? 0 : Math.abs(agoraMin + b.etaMin - hm(op.next));
  const n = bs.filter(apanha).sort((x, y) => dif(x) - dif(y))[0];
  if (n) { a.id = n.id; return [n]; }
  a.id = null; return [];
}
async function tickVehicles() {
  if (S.page === 'mapa' && !S.vehOn && S.stop && S.day === dayType()) return atualizarParagem();
  if (!S.vehOn || S.page !== 'mapa') return;
  const rotas = filteredRouteIds().join(',');
  let vs = await consulta.veiculos(filteredRouteIds());
  if (!S.vehOn || rotas !== filteredRouteIds().join(',')) return;   // chegou tarde: entretanto mudou a origem, o destino ou a linha (ou saiu-se dos veículos); uma resposta antiga não apaga os veículos certos
  if (S.vehAlvo) vs = await soOAlvo(vs);
  if (!S.vehOn) return;
  S.vehicles = vs;
  if (S.veh && !S.vehicles.find(v => v.id === S.veh)) { S.veh = null; return renderMapPage(); }
  GTMap.vehicles(S.vehicles, S.veh); acompanharEscolhido(S.vehicles);
}
let n = 0;
// enquanto o dedo está no ecrã (e logo a seguir), o painel não se redesenha: um toque que apanhasse a troca da lista perdia-se
let ultimoToque = 0;
addEventListener('touchstart', () => { ultimoToque = Date.now(); }, { passive: true, capture: true });
addEventListener('touchend', () => { ultimoToque = Date.now(); }, { passive: true, capture: true });
addEventListener('pointerdown', () => { ultimoToque = Date.now(); }, { passive: true, capture: true });
setInterval(async () => { if (S.page !== 'mapa' || (!S.vehOn && !S.stop)) return; await tickVehicles(); if (++n % 3 === 0 && Date.now() - ultimoToque > 800 && !(document.activeElement && document.activeElement.tagName === 'SELECT' && document.activeElement.closest('#side'))) {   // com uma lista aberta no painel (ex.: a paragem do aviso) não se redesenha, senão fecha-se
 const sc = ($('#side .list') || {}).scrollTop; renderSide(); const l = $('#side .list'); if (l && sc) l.scrollTop = sc; } }, 1000);
