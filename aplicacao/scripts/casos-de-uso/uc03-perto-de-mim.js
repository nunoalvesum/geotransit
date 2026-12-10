/* GeoTransit · UC03 · Encontrar a paragem mais perto de mim.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// UC03 (+A1, A2)
function sidePerto() {
  const P = S.perto; let h = `<div class="sec">${tabs()}</div>`;
  if (P.phase === 'ask') {
    return h + `<div class="sec" style="border:0"><div class="card strong"><b style="font-family:var(--display);font-size:22px">Usar a sua localização?</b><p style="margin:0">Para encontrar a paragem mais próxima de si, o GeoTransit precisa da localização do dispositivo.</p><p class="muted">A localização só é usada nesta consulta e não fica guardada.</p><div style="display:grid;grid-template-columns:1fr 1fr;gap:8px"><button class="btn" data-act="loc-yes">Autorizar</button><button class="btn light" data-act="loc-no">Recusar</button></div></div></div>`;
  }
  if (P.phase === 'marking') {
    return h + `<div class="sec" style="border:0"><div class="note info">Localização recusada. <b>Clique no mapa para marcar de onde parte</b>, ou use só o filtro por região e por destino.</div><button class="btn light" data-act="only-filter">Usar só região e destino</button></div>`;
  }
  h += `<div class="sec"><label class="f">${GT.real ? 'Região' : 'Região da demonstração'}<select data-pregsel>${D.regions.filter(g => !GT.real || g.hasData).map(g => `<option value="${g.id}" ${g.id === P.region ? 'selected' : ''}>${esc(g.name)}</option>`).join('')}</select></label><p class="muted">${P.meLabel === 'Ponto de partida' ? 'Ponto de partida marcado no mapa.' : GT.real ? 'A sua localização, dada pelo dispositivo.' : `Posição de demonstração (centro de ${esc(regName(P.region))}).`}</p><form class="row" data-form="perto" style="align-items:flex-end"><label class="f" style="flex:1">Para onde vai?<input type="text" name="q" list="lugares" value="${esc(P.q)}" placeholder="${GT.real ? 'Nome de uma paragem ou parque' : 'Ex.: Hospital de Braga'}" autocomplete="off"></label><button class="btn" style="width:auto">Procurar</button></form><datalist id="lugares">${consulta.lugares(P.region).map(n => `<option value="${esc(n)}">`).join('')}</datalist></div>`;
  const r = P.res;
  if (r && r.notFound) h += '<div class="sec"><div class="note info">Não encontrámos esse destino.</div></div>';
  else if (r && r.none) h += `<div class="sec"><div class="note warn"><b>Não há rota direta daqui para o destino.</b> O GeoTransit não calcula transbordos. Estas são as rotas que servem o destino.</div><ul class="list">${r.routes.map(x => `<li>${badge(x)}<span class="grow"><b style="font-weight:600">${esc(x.name)}</b></span></li>`).join('') || '<li class="muted">Nenhuma rota serve este destino.</li>'}</ul></div>`;
  else if (r && r.route) h += `<div class="sec"><span class="lbl" style="color:var(--muted)">Entre aqui</span><h1 class="h1" style="font-size:34px">${esc(r.stop.name)}</h1><div class="row" style="flex-wrap:wrap;gap:14px">${badge(r.route)}<span>sentido <b>${esc(r.headsign)}</b></span></div><div class="row" style="gap:18px;flex-wrap:wrap"><span><b>${r.meters} m</b> a pé</span><span>Próxima partida <b style="font-family:var(--display);font-size:24px">${r.next || (r.route.timetable ? '—' : 'sem horários')}</b></span></div><p class="muted">Rota direta. A paragem fica antes do destino (${esc(r.destStop.name)}) e no sentido da rota.</p></div><div class="sec"><button class="btn" data-act="veh-on">Ver o autocarro</button></div>`;
  h += '<div class="sec grow"><p class="muted">A localização só é usada nesta consulta e não fica guardada.</p></div>';
  return h;
}
