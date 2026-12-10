/* GeoTransit · UC01 · Consultar rotas por região: lista de rotas, temas do MAP e horários de uma paragem.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// UC01 — passos 1 a 3 (+A3, A4)
function sideRegion() {
  let h = `<div class="sec">${tabs()}${regionChips()}</div>`;
  if (!S.region) {                     // lista das regiões, como a lista de rotas
    const REGC = { braga: ['#0f6b3f', 'BRG'], viana: ['#006a87', 'VCT'], guimaraes: ['#f5ad00', 'GMR'], barcelos: ['#dc0a14', 'BCL'], famalicao: ['#424848', 'VNF'] };   // cores dos vértices do símbolo (Famalicão fica a cinzento para não repetir o amarelo)
    const rows = D.regions.map(g => { const n = g.nRoutes ?? D.routes.filter(r => r.region === g.id).length; const a = regionAuth(g.id); const [col, ab] = REGC[g.id] || ['#1b2026', g.name.slice(0, 3).toUpperCase()];
      return `<li class="routerow regrow" style="--rc:${col};--rt:${col === '#f5ad00' ? '#1b2026' : '#fffefb'}"><button class="rowbtn" data-region="${g.id}"><span class="badge regbadge">${ab}</span><span class="grow"><b style="font-weight:600">${esc(g.name)}</b><br><span class="muted">${n} rotas${a && a.name !== g.name ? ' · ' + esc(a.name) : ''}</span></span><span class="chev" aria-hidden="true">›</span></button></li>`; }).join('');
    return `<div class="sec">${tabs()}</div><div class="sec fill"><h2 class="lbl">Regiões</h2><ul class="list reglist">${rows}</ul></div>`;
  }
  const rd = S.regionData;
  if (!rd) return h + `<div class="sec"><p class="muted">A carregar…</p></div>`;
  if (rd.noData) return h + `<div class="sec" style="border:0"><h2 class="lbl">Rotas de ${esc(rd.region.name)}</h2><div class="note info"><b>Sem dados publicados.</b> Esta região ainda não tem dados publicados.</div></div>`;
  const rows = rd.routes.map(r => `<li class="routerow${S.selRoute === r.id ? ' on' : ''}"><button class="rowbtn" data-route="${r.id}" aria-pressed="${S.selRoute === r.id}">${badge(r)}<span class="grow"><b style="font-weight:600">${esc(r.name)}</b><br><span class="muted">${esc(authName(r.authority))}</span></span><span class="time">${r.timetable ? (r.next || (r.semServicoHoje ? '<span class="muted">Sem serviço hoje</span>' : '—')) : '<span class="muted">Sem horários publicados</span>'}</span></button></li>`).join('');
  const a3 = rd.authorities.filter(a => !a.published).map(a => `<li><span class="badge" style="background:none;border:1.5px dashed var(--muted);color:var(--muted)">—</span><span class="grow"><b style="font-weight:600">${esc(a.name)}</b><br><span class="muted">Sem dados publicados</span></span></li>`).join('');
  const G = RG(S.region), au = regionAuth(S.region);
  const TH = { paragens: 'Paragens', carregadores: 'Carregadores', estacionamento: 'Estacionamento' };
  const empty = { paragens: false, carregadores: !G.chargers.length, estacionamento: !G.parking.length };
  const theme = k => `<label class="chk"><input type="checkbox" data-theme="${k}" ${S.themes[k] ? 'checked' : ''}><span><b style="font-weight:600">${TH[k]}</b></span></label>`;
  const warn = Object.keys(TH).filter(k => empty[k] && S.themes[k]).map(k => `<span class="err" style="color:#5c3700">⚠ ${TH[k]}: sem dados deste tema nesta região</span>`).join('');
  if (rd.semServicoHoje) h += `<div class="sec" style="border:0;padding-bottom:0"><div class="note warn"><b>Hoje não há partidas.</b> Os horários publicados no MAP ${rd.validade ? `são válidos até ${esc(rd.validade)}` : 'não cobrem o dia de hoje'}.</div></div>`;   // dados reais
  h += `<div class="sec fill routesec ${S.routesOpen === false ? 'closed' : ''}"><div class="row between"><h2 class="lbl">Rotas de ${esc(rd.region.name)} · próxima partida</h2><span class="muted">${rd.routes.length} rotas<button class="routetoggle" data-act="routes-toggle" aria-expanded="${S.routesOpen !== false}" aria-label="Mostrar ou esconder as rotas"><span class="tchev" aria-hidden="true">▾</span></button></span></div><ul class="list">${rows}${a3}</ul></div>`;
  const nOn = Object.values(S.themes).filter(Boolean).length;
  h += `<div class="sec themes ${S.themesOpen ? 'open' : ''}"><h2 class="lbl themehead"><button class="themetoggle" data-act="themes-toggle" aria-expanded="${!!S.themesOpen}"><span>Temas do MAP nesta região${nOn ? ` · ${nOn}` : ''}</span><span class="tchev" aria-hidden="true">▾</span></button><span class="themetitle">Temas do MAP nesta região</span></h2><div class="themerow">${theme('paragens')}${theme('carregadores')}${theme('estacionamento')}</div>${warn}<p class="muted">${esc(au.name)} · licença: ${esc(au.license)}</p>${S.selRoute && nOn ? `<p class="muted">Linha ${esc((routesById[S.selRoute] || {}).short || '')} escolhida: só as paragens dela e os carregadores e o estacionamento a menos de 300 m.</p>` : ''}${S.themes.paragens ? '<p class="muted">Escolha uma paragem no mapa para ver os horários.</p>' : ''}</div>`;
  h += `<div class="sec grow"><button class="btn" data-act="veh-on">Ver veículos</button></div>`;
  return h;
}
// UC01 passo 4 (+A5)
async function openStop(id) { S.stop = id; S.stopData = null; renderMapPage(); S.stopData = await consulta.paragem(id, S.day); renderSide(); }
function sideStop() {
  const s = stopsById[S.stop]; const d = S.stopData;
  let h = `<div class="sec"><button class="btn light small" data-act="stop-back" style="align-self:flex-start">← Paragens de ${esc(regName(s.region))}</button></div>`;
  h += `<div class="sec"><span class="lbl" style="color:var(--muted)">Paragem</span><h1 class="h1">${esc(s.name)}</h1><div class="row" style="flex-wrap:wrap;gap:6px">${s.routes.map(id => badge(routesById[id])).join('')}</div></div>`;
  const days = [['uteis', 'Dias úteis'], ['sabados', 'Sábados'], ['domingos', 'Domingos']];
  h += `<div class="sec" style="border:0"><div class="seg tabs3" role="tablist" aria-label="Dia">${days.map(([k, l]) => `<button role="tab" data-day="${k}" aria-selected="${S.day === k}">${l}</button>`).join('')}</div>`;
  if (!d) return h + '<p class="muted">A carregar…</p></div>';
  const today = S.day === dayType();
  h += `<table class="t"><caption class="lbl" style="text-align:left;padding-bottom:6px">${today ? 'Próximas partidas' : 'Primeiras partidas'}</caption><thead><tr><th>Linha</th><th>Sentido</th><th style="text-align:right">Horas</th></tr></thead><tbody>`;
  for (const row of d.rows) {
    const t = row.note ? `<span class="muted">${esc(row.note)}</span>` : row.times === null ? '<span class="muted">Sem horários publicados</span>' : row.times.length ? `<span class="time">${row.times.join(' · ')}</span>` : '<span class="muted">Sem mais partidas hoje</span>';
    h += `<tr><td>${badge(row.route)}</td><td>${row.note ? '' : esc(row.headsign)}</td><td style="text-align:right">${t}</td></tr>`;
  }
  h += '</tbody></table>';
  if (d.notice) h += `<div class="note warn">${esc(d.notice)}</div>`;
  if (d.rows.some(r => r.times === null)) h += '<p class="muted">Sem horários publicados: mostram-se só as paragens e o itinerário dessa linha.</p>';
  h += `</div><div class="sec grow"><p class="muted">Fonte: ${esc(GT.real ? [...new Set(s.routes.map(id => routesById[id] && routesById[id].authority).filter(Boolean))].map(authName).join(', ') : regionAuth(s.region).name)}, dados importados do MAP · licença ${esc(regionAuth(s.region).license)}</p></div>`;
  return h;
}
