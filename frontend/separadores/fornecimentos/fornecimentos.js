/* ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
 Pacote(s) (M2):   Gestao de fontes
 Papel (pattern):  Layers: camada de apresentacao (interfaces; no: browser do utilizador)
 UC folha (M2 s.10): 5.1 (o 5.2 foi fundido no 5.1)
 Objetos proprios:  {0a.5.1.i} painel de fornecimentos
 De outros UC:      {0a.5.1.i} (detalhe do erro do 5.2); usa {0a.4.2.i} (teste)
 Requisitos (M1):  FUN-11, USA-04
 Decisoes (M2):    DC12
 ---------------------------------------------------------------------------------------------------------------------- */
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
  if (!sel) aside = modelo('fornecimentos/renderFornecimentos-1', { list }) + modelo('fornecimentos/avisos', { A: S.avisos });
  else {
    const e = sel.lastError;
    aside = modelo('fornecimentos/renderFornecimentos-2', { U, e, sel });
  }
  $('#pageapp').innerHTML = modelo('fornecimentos/renderFornecimentos-3', { aside, main });
  const pg = $('#pageapp');
  const gl = pg.querySelector('.glossario'); if (gl) gl.ontoggle = () => { U.gloss = gl.open; };
  $('#supfilter').onchange = e => { U.filter = e.target.value; renderFornecimentos(); };
  pg.querySelectorAll('[data-sup]').forEach(tr => { tr.onclick = () => { U.sel = tr.dataset.sup; U.retest = null; renderFornecimentos(); }; tr.onkeydown = e => { if (e.key === 'Enter') tr.onclick(); }; });
  pg.querySelectorAll('[data-pick]').forEach(b => b.onclick = () => { U.sel = b.dataset.pick || null; U.retest = null; renderFornecimentos(); });
  pg.querySelectorAll('[data-retest]').forEach(b => b.onclick = async () => { b.disabled = true; b.textContent = 'A testar…'; U.retest = await gestao.novoTeste(b.dataset.retest); renderFornecimentos(); });
  pg.querySelectorAll('[data-stopsend]').forEach(b => b.onclick = () => { gestao.pararEnvio(b.dataset.stopsend); renderFornecimentos(); });
  ligarAvisos(pg);
  if (S.avisos === undefined) atualizarAvisos();
  pg.querySelectorAll('[data-resume]').forEach(b => b.onclick = () => { gestao.retomarEnvio(b.dataset.resume); renderFornecimentos(); });
}
// ---- avisos push neste aparelho (estado guardado em S.avisos; o painel redesenha-se de 5 em 5 s)
async function atualizarAvisos(msg) {
  S.avisos = Object.assign(await GTPush.estado(), { msg: msg || null });
  if (S.page === 'fornecimentos') renderFornecimentos();
}
function ligarAvisos(pg) {
  const A = S.avisos; if (!A) return;
  const b = pg.querySelector('[data-av="ativar"]');
  if (b) b.onclick = async () => {
    b.disabled = true; b.textContent = 'A ligar avisos…';   // mudança síncrona: não conta como await
    const r = await GTPush.ativar(A.chave);   // tem de ser o primeiro await do clique (iPhone)
    atualizarAvisos({ ok: { ok: true, t: 'Avisos ligados. Daqui a 10 s chega um aviso de exemplo de um autocarro.' }, denied: { ok: false, t: 'Sem a sua autorização não podemos enviar avisos.' }, 'no-key': { ok: false, t: 'Os avisos estão desligados neste servidor.' }, 'no-sw': { ok: false, t: 'A app ainda está a preparar-se. Tente daqui a uns segundos.' } }[r] || { ok: false, t: 'Não foi possível ligar os avisos. Tente outra vez.' });
  };
  const t = pg.querySelector('[data-av="teste"]');
  if (t) t.onclick = async () => { t.disabled = true; t.textContent = 'A enviar…'; const r = await GTPush.teste(); atualizarAvisos(r.ok ? { ok: true, t: 'Aviso enviado. Deve aparecer daqui a uns segundos.' } : { ok: false, t: r.erro }); };
  const d = pg.querySelector('[data-av="desligar"]');
  if (d) d.onclick = async () => { await GTPush.desativar(); atualizarAvisos({ ok: true, t: 'Avisos desligados neste aparelho.' }); };
  pg.querySelectorAll('[data-avtipo]').forEach(c => c.onchange = async () => {
    const p = Object.assign({}, A.prefs, { [c.dataset.avtipo]: c.checked });
    await GTPush.guardarPrefs(p); A.prefs = p;
  });
}
// redesenha de 5 em 5 s, mas não a meio de um toque (senão o botão é trocado e o toque perde-se)
let ultimoToqueForn = 0; addEventListener('pointerdown', () => { ultimoToqueForn = Date.now(); }, true);
setInterval(() => { if (S.page === 'fornecimentos' && !document.activeElement.closest('select') && Date.now() - ultimoToqueForn > 4000) renderFornecimentos(); }, 5000);
