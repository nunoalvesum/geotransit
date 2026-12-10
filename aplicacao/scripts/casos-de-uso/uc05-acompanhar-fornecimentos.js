/* GeoTransit · UC05 · Acompanhar os fornecimentos (estado, erros, teste da vigilância).
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// ======================= UC05 · Fornecimentos =======================
const ST = {
  'a atualizar': '<svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true"><circle cx="8" cy="8" r="7" fill="#1f7a4d"/></svg>',
  'desatualizado': '<svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true"><circle cx="8" cy="8" r="6.5" fill="none" stroke="#8a5200" stroke-width="2"/><path d="M8 1.5a6.5 6.5 0 0 1 0 13z" fill="#8a5200"/></svg>',
  'sem ligação': '<svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true"><rect x="1" y="1" width="14" height="14" fill="#b42318"/><path d="M5 5l6 6M11 5l-6 6" stroke="#fffefb" stroke-width="2"/></svg>',
  'desligado': '<svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true"><circle cx="8" cy="8" r="6.5" fill="none" stroke="#5b646e" stroke-width="2"/></svg>',
};
async function renderFornecimentos() {
  const U = S.sup; const all = await gestao.fornecimentos();
  const list = U.filter === 'todas' ? all : all.filter(s => s.authority === U.filter);
  const count = k => list.filter(s => s.state === k).length;
  const sel = all.find(s => s.id === U.sel);
  let main = `<div class="row between" style="flex-wrap:wrap;align-items:flex-end"><div><span class="lbl" style="color:var(--muted)">Pentágono Urbano · Fornecimentos</span><h1 class="h1" style="font-size:44px">Estão os dados a chegar?</h1></div>
    <label class="f" style="min-width:240px">Autoridade<select id="supfilter"><option value="todas">Todas as autoridades</option>${D.authorities.map(a => `<option value="${a.id}" ${U.filter === a.id ? 'selected' : ''}>${esc(a.name)}</option>`).join('')}</select></label></div>
    <div class="stats">${['a atualizar', 'desatualizado', 'sem ligação', 'desligado'].map(k => `<div class="stat"><span class="st" style="font-weight:600">${ST[k]}${k[0].toUpperCase() + k.slice(1)}</span><b>${count(k)}</b></div>`).join('')}</div>
    <div class="tablebox"><table><thead><tr><th>Fornecimento</th><th>Autoridade</th><th>Estado</th><th>Última atualização</th><th>Validade dos horários</th></tr></thead><tbody>
    ${list.map(s => `<tr class="click ${s.id === U.sel ? 'sel' : ''}" data-sup="${s.id}" tabindex="0"><td data-label="Fornecimento">${esc(s.kind)}${s.simulated ? ' <span class="badge" style="background:#0b6bcb;font-size:11px;min-width:0;padding:1px 6px">SIMULADO</span>' : ''}</td><td data-label="Autoridade">${esc(s.authorityName)}</td><td data-label="Estado"><span class="st">${ST[s.state]}${esc(s.state)}</span></td><td data-label="Última atualização">${s.kind.startsWith('Gateway') ? (s.state === 'desligado' ? '—' : 'há ' + Math.round((Date.now() - s.lastSeen) / 1000) + ' s') : esc(s.last)}</td><td data-label="Validade dos horários">${s.validityWarn ? `<span class="st" style="color:#5c3700;font-weight:600">⚠ ${esc(s.validity)} · ${esc(s.validityNote || 'acaba em ≤ 15 dias')}</span>` : esc(s.validity || '—')}</td></tr>`).join('')}
    </tbody></table></div><p class="muted">O sistema apenas regista. As sanções aos operadores cabem à autoridade.</p>`;
  let aside;
  if (!sel) aside = `<h2 class="lbl">Fornecimentos com problemas</h2><p style="margin:0">Filtre pela autoridade e escolha um fornecimento na tabela para ver o último erro.</p>${all.filter(s => s.state !== 'a atualizar' || s.lastError).map(s => `<button class="btn light" data-pick="${s.id}">${esc(s.kind)} · ${esc(s.authorityName)} · ${esc(s.state)}</button>`).join('')}`;
  else {
    const e = sel.lastError;
    aside = `<span class="lbl" style="color:var(--muted)">Fornecimento</span><h2 style="margin:0;font-family:var(--display);font-size:28px;line-height:1.05">${esc(sel.kind)} · ${esc(sel.authorityName)}</h2><p class="st">${ST[sel.state]}<b>${esc(sel.state)}</b></p>
      <h3 class="lbl" style="margin-top:6px">Último erro</h3>${e ? `<dl class="kv" style="grid-template-columns:80px 1fr">${e.when ? `<dt>Quando</dt><dd>${esc(e.when)}</dd>` : ''}${e.file ? `<dt>Ficheiro</dt><dd><code>${esc(e.file)}</code></dd><dt>Linha</dt><dd>${e.line}</dd><dt>Campo</dt><dd><code>${esc(e.field)}</code></dd>` : ''}<dt>Motivo</dt><dd>${esc(e.reason)}</dd></dl>` : `<p class="muted">${sel.state === 'desatualizado' ? 'Ligado, mas sem dados válidos há mais de 60 s.' : 'Sem erros registados.'}</p>`}
      <button class="btn" data-retest="${sel.id}">Pedir novo teste de ligação</button>${U.retest ? `<div class="note ${U.retest.ok ? 'ok' : 'bad'}">${esc(U.retest.reason)}</div>` : ''}
      ${sel.id === 'gw-sim' ? `<div class="note info" style="display:flex;flex-direction:column;gap:8px"><b>Teste da vigilância (FUN-06)</b><span>Pare o envio do gateway simulado: ao fim de 60 s fica «desatualizado» e os veículos simulados passam a planeados no mapa.</span>${sel.sending ? '<button class="btn light small" data-stopsend="gw-sim">Parar envio</button>' : `<span>Envio parado há ${Math.round((Date.now() - (sel.stoppedAt || Date.now())) / 1000)} s.</span><button class="btn light small" data-resume="gw-sim">Retomar envio</button>`}</div>` : ''}
      <button class="btn light small" data-pick="" style="align-self:flex-start">← Todos</button>`;
  }
  $('#pageapp').innerHTML = `<div class="page"><main>${main}</main><aside>${aside}</aside></div>`;
  const pg = $('#pageapp');
  $('#supfilter').onchange = e => { U.filter = e.target.value; renderFornecimentos(); };
  pg.querySelectorAll('[data-sup]').forEach(tr => { tr.onclick = () => { U.sel = tr.dataset.sup; U.retest = null; renderFornecimentos(); }; tr.onkeydown = e => { if (e.key === 'Enter') tr.onclick(); }; });
  pg.querySelectorAll('[data-pick]').forEach(b => b.onclick = () => { U.sel = b.dataset.pick || null; U.retest = null; renderFornecimentos(); });
  pg.querySelectorAll('[data-retest]').forEach(b => b.onclick = async () => { b.disabled = true; b.textContent = 'A testar…'; U.retest = await gestao.novoTeste(b.dataset.retest); renderFornecimentos(); });
  pg.querySelectorAll('[data-stopsend]').forEach(b => b.onclick = () => { gestao.pararEnvio(b.dataset.stopsend); renderFornecimentos(); });
  pg.querySelectorAll('[data-resume]').forEach(b => b.onclick = () => { gestao.retomarEnvio(b.dataset.resume); renderFornecimentos(); });
}
setInterval(() => { if (S.page === 'fornecimentos' && !document.activeElement.closest('select')) renderFornecimentos(); }, 5000);
