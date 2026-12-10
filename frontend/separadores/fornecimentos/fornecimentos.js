/* GeoTransit · UC05 · Acompanhar os fornecimentos (estado, erros, teste da vigilância).
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html.
   4SRS: UC05 {0a.5.1.i}. */
// ======================= UC05 · Fornecimentos =======================
// O Pentágono Urbano vê, por autoridade, o estado de cada fornecimento, a data da última atualização e os erros.
const ST = {
  'a atualizar': modelo('fornecimentos/ST-1'),
  'desatualizado': modelo('fornecimentos/ST-2'),
  'sem ligação': modelo('fornecimentos/ST-3'),
  'desligado': modelo('fornecimentos/ST-4'),
};
// UC05 · {0a.5.1.i} painel de fornecimentos (estado e erro; serviço {0a.5.1.c}).
async function renderFornecimentos() {
  const U = S.sup; const all = await gestao.fornecimentos();
  const list = U.filter === 'todas' ? all : all.filter(s => s.authority === U.filter);
  const count = k => list.filter(s => s.state === k).length;
  const sel = all.find(s => s.id === U.sel);
  let main = modelo('fornecimentos/main-1', { U, count, list });
  let aside;
  if (!sel) aside = modelo('fornecimentos/renderFornecimentos-1', { all });
  else {
    const e = sel.lastError;
    aside = modelo('fornecimentos/renderFornecimentos-2', { U, e, sel });
  }
  $('#pageapp').innerHTML = modelo('fornecimentos/renderFornecimentos-3', { aside, main });
  const pg = $('#pageapp');
  $('#supfilter').onchange = e => { U.filter = e.target.value; renderFornecimentos(); };
  pg.querySelectorAll('[data-sup]').forEach(tr => { tr.onclick = () => { U.sel = tr.dataset.sup; U.retest = null; renderFornecimentos(); }; tr.onkeydown = e => { if (e.key === 'Enter') tr.onclick(); }; });
  pg.querySelectorAll('[data-pick]').forEach(b => b.onclick = () => { U.sel = b.dataset.pick || null; U.retest = null; renderFornecimentos(); });
  pg.querySelectorAll('[data-retest]').forEach(b => b.onclick = async () => { b.disabled = true; b.textContent = 'A testar…'; U.retest = await gestao.novoTeste(b.dataset.retest); renderFornecimentos(); });
  pg.querySelectorAll('[data-stopsend]').forEach(b => b.onclick = () => { gestao.pararEnvio(b.dataset.stopsend); renderFornecimentos(); });
  pg.querySelectorAll('[data-resume]').forEach(b => b.onclick = () => { gestao.retomarEnvio(b.dataset.resume); renderFornecimentos(); });
}
setInterval(() => { if (S.page === 'fornecimentos' && !document.activeElement.closest('select')) renderFornecimentos(); }, 5000);
