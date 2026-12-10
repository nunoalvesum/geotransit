/* GeoTransit · UC02 · Ver veículos no mapa (painel).
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// UC02 (+A1, A2)
function sideVehicles() {
  const vs = S.vehicles; const sel = vs.find(v => v.id === S.veh);
  let h = `<div class="sec"><div class="row between"><h2 class="lbl">Veículos · ${vs.length}</h2><button class="btn light small" data-act="veh-off">Esconder veículos</button></div></div>`;
  if (sel) {
    const r = routesById[sel.route];
    h += `<div class="sec"><button class="btn light small" data-act="veh-unsel" style="align-self:flex-start">← Todos os veículos</button><span class="lbl" style="color:var(--muted)">Veículo escolhido</span><div class="row">${badge(r, true)}<h1 class="h1" style="font-size:26px">${esc(r.name)}</h1></div>
      <dl class="kv"><dt>Linha</dt><dd><b>${esc(r.short)}</b> · sentido ${esc(sel.headsign)}</dd><dt>Próxima paragem</dt><dd>${esc(sel.nextStop)}</dd>
      ${sel.type === 'observado' ? `<dt>Atraso</dt><dd><b>${sel.delay > 0 ? '+' + sel.delay + ' min' : sel.delay < 0 ? sel.delay + ' min (adiantado)' : 'a horas'}</b></dd>` : ''}
      <dt>Tipo de dado</dt><dd class="row" style="gap:8px">${vt(sel.type)}${TYPE[sel.type]}</dd><dt>Última atualização</dt><dd>${sel.updated ? sel.updated.toLocaleTimeString('pt-PT') : 'posição calculada a partir do horário'}</dd></dl>
      ${sel.type === 'planeado' ? '<div class="note warn"><b>Planeado.</b> Sem dados dinâmicos para este veículo: a posição vem do horário. É uma estimativa.</div>' : '<p class="muted">O atraso só aparece quando há dados observados.</p>'}</div>`;
    return h;
  }
  if (!vs.length) {
    const rows = filteredRouteIds().map(id => routesById[id]);
    return h + `<div class="sec"><div class="note info"><b>Sem veículos em circulação.</b> Mostram-se as rotas e a próxima partida.</div></div><div class="sec" style="border:0"><ul class="list">${rows.map(r => `<li>${badge(r)}<span class="grow">${esc(r.name)}</span></li>`).join('')}</ul></div>`;
  }
  const byType = { observado: 0, planeado: 0, simulado: 0 }; vs.forEach(v => byType[v.type]++);
  h += `<div class="sec fill"><ul class="list">${vs.slice().sort((a, b) => (+a.route || 999) - (+b.route || 999)).map(v => { const r = routesById[v.route]; return `<li>${badge(r)}${vt(v.type)}<span class="grow"><button class="linklike" data-veh="${v.id}">${TYPE[v.type]}</button><br><span class="muted">→ ${esc(v.headsign)}</span></span><span class="muted">${v.updated ? v.updated.toLocaleTimeString('pt-PT') : 'do horário'}</span></li>`; }).join('')}</ul><p class="muted">Escolha um veículo no mapa ou na lista.</p></div>`;
  h += `<div class="sec"><h2 class="lbl">De onde vem cada posição</h2>
    <div class="row" style="align-items:flex-start">${vt('observado')}<span><b>Observado</b> (${byType.observado}) · enviado pelo gateway do operador.</span></div>
    <div class="row" style="align-items:flex-start">${vt('planeado')}<span><b>Planeado</b> (${byType.planeado}) · calculado a partir do horário.</span></div>
    <div class="row" style="align-items:flex-start">${vt('simulado')}<span><b>Simulado</b> (${byType.simulado}) · gateway de teste do protótipo.</span></div></div>`;
  if (byType.planeado) h += '<div class="sec" style="border:0"><div class="note warn">Há veículos <b>planeados</b>: sem dados dinâmicos ou com o fornecimento desatualizado, a posição vem do horário e está assinalada como tal.</div></div>';
  return h;
}
