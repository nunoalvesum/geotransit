/* GeoTransit · UC02 · Atualização contínua das posições dos veículos.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// veículos: atualização contínua (na versão final, ligação persistente ao servidor de consulta)
async function tickVehicles() {
  if (!S.vehOn || S.page !== 'mapa') return;
  S.vehicles = await consulta.veiculos(filteredRouteIds());
  if (S.veh && !S.vehicles.find(v => v.id === S.veh)) S.veh = null;
  GTMap.vehicles(S.vehicles, S.veh);
}
let n = 0;
setInterval(async () => { if (!S.vehOn || S.page !== 'mapa') return; await tickVehicles(); if (++n % 3 === 0) { const sc = ($('#side .list') || {}).scrollTop; renderSide(); const l = $('#side .list'); if (l && sc) l.scrollTop = sc; } }, 1000);
