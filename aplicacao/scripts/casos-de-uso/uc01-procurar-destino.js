/* GeoTransit · UC01 (A1/A2) · Procurar por destino.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// UC01 A1 / A2
function sideDestino() {
  const r = S.dest.res;
  let h = `<div class="sec">${tabs()}<form class="row" data-form="dest" style="align-items:flex-end"><label class="f" style="flex:1">Destino (paragem, localidade ou ponto de interesse)<input type="text" name="q" list="lugares" value="${esc(S.dest.q)}" placeholder="${GT.real ? 'Nome de uma paragem ou parque' : 'Ex.: Hospital de Braga'}" autocomplete="off"></label><button class="btn" style="width:auto">Procurar</button></form><datalist id="lugares">${consulta.lugares().map(n => `<option value="${esc(n)}">`).join('')}</datalist></div>`;
  if (!r) return h + (GT.real ? '<div class="sec" style="border:0"><p class="muted">Escreva o nome de uma paragem ou de um parque de estacionamento. Pode procurar em Braga, Barcelos, Famalicão e Guimarães.</p></div>'
    : '<div class="sec" style="border:0"><p class="muted">Experimente «Hospital de Braga», «Termas Romanas» ou «Câmara Municipal (Guimarães)». Pode procurar em qualquer das cinco regiões.</p></div>');
  if (r.notFound) return h + '<div class="sec" style="border:0"><div class="note info">Não encontrámos esse destino. Escreva o nome de uma paragem, localidade ou ponto de interesse.</div></div>';
  if (r.routes.length) {
    h += `<div class="sec"><h2 class="lbl">Rotas que passam no destino</h2><ul class="list">${r.routes.map(x => `<li>${badge(x)}<span class="grow"><b style="font-weight:600">${esc(x.name)}</b><br><span class="muted">${esc(authName(x.authority))} · paragem ${esc(x.stopName)}</span></span><span class="time">${x.timetable ? (x.next || '—') : '<span class="muted">Sem horários</span>'}</span></li>`).join('')}</ul><p class="muted">Só rotas diretas, sem transbordos.</p></div>`;
    h += `<div class="sec"><h2 class="lbl">Temas perto do destino</h2><p style="margin:0">Carregadores · ${r.chargers.length ? r.chargers.length + ' perto' : 'nenhum perto'}</p><p style="margin:0">Estacionamento · ${r.parking.length ? r.parking.length + ' perto' : (RG(r.region).parking || []).length ? 'nenhum perto' : '<span class="muted">Sem dados deste tema nesta região</span>'}</p></div>`;
    h += '<div class="sec grow"><button class="btn" data-act="veh-on">Ver veículos</button></div>';
  } else {
    h += `<div class="sec" style="border:0"><div class="note warn"><b>Nenhuma rota passa neste destino.</b> Estas são as paragens mais próximas com rotas.</div><ul class="list">${r.nearest.map(n => `<li><span class="grow"><b style="font-weight:600">${esc(n.stop.name)}</b><br><span class="muted">${n.meters} m do destino</span></span><span class="row" style="gap:4px">${n.routes.map(x => badge(x)).join('')}</span></li>`).join('')}</ul></div>`;
  }
  return h;
}
