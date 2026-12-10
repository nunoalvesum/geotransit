/* GeoTransit · Painel lateral · Veículos no mapa: painel e atualização contínua das posições.
   Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html.
   4SRS: UC02 {0a.2.1.i}. */

// ======================= UC02 · Ver veículos em movimento =======================
// Depois de filtrar o mapa, o utilizador vê os veículos das rotas filtradas a mexer, e o Sistema indica sempre se a posição é observada, planeada ou simulada.
// UC02 (+A1, A2)
// UC02 · {0a.2.1.i} veículos no mapa (camada e ficha); serviço {0a.2.1.c}.
function sideVehicles() {
  const vs = S.vehicles; const sel = vs.find(v => v.id === S.veh);
  let h = modelo('veiculos/h-1', { vs });
  if (sel) {
    const r = routesById[sel.route];
    h += modelo('veiculos/sideVehicles-1', { r, sel });
    return h;
  }
  if (!vs.length) {
    const rows = filteredRouteIds().map(id => routesById[id]);
    return h + modelo('veiculos/sideVehicles-2', { rows });
  }
  const byType = { observado: 0, planeado: 0, simulado: 0 }; vs.forEach(v => byType[v.type]++);
  h += modelo('veiculos/sideVehicles-3', { vs });
  h += modelo('veiculos/sideVehicles-4', { byType });
  if (byType.planeado) h += modelo('veiculos/sideVehicles-5');
  return h;
}

// ======================= atualização contínua =======================
// veículos: atualização contínua (na versão final, ligação persistente ao servidor de consulta)
// UC02 · {0a.2.1.i}: atualização contínua das posições (serviço {0a.2.1.c}).
async function tickVehicles() {
  if (!S.vehOn || S.page !== 'mapa') return;
  S.vehicles = await consulta.veiculos(filteredRouteIds());
  if (S.veh && !S.vehicles.find(v => v.id === S.veh)) S.veh = null;
  GTMap.vehicles(S.vehicles, S.veh);
}
let n = 0;
setInterval(async () => { if (!S.vehOn || S.page !== 'mapa') return; await tickVehicles(); if (++n % 3 === 0) { const sc = ($('#side .list') || {}).scrollTop; renderSide(); const l = $('#side .list'); if (l && sc) l.scrollTop = sc; } }, 1000);
