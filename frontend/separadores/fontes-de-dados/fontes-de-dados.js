/* ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
 Pacote(s) (M2):   Gestao de fontes
 Papel (pattern):  Layers: camada de apresentacao (interfaces; no: browser do utilizador)
 UC folha (M2 s.10): 4.1, 4.2 (o 4.3 foi fundido no 4.1)
 Objetos proprios:  {0a.4.1.i} gestao de fontes, {0a.4.2.i} teste de ligacao
 De outros UC:      {0a.4.1.i} (opcao de desligar do 4.3)
 Requisitos (M1):  FUN-07, USA-03
 Decisoes (M2):    DC11
 ---------------------------------------------------------------------------------------------------------------------- */
/* GeoTransit · UC04 · Ligar uma fonte de dados (assistente) e lista de fontes ligadas.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html.
   4SRS: UC04 {0a.4.1.i} {0a.4.2.i}. */
// ======================= UC04 · Fontes de dados =======================
// O Pentágono Urbano liga (ou desliga) uma fonte de dados de uma rede, um gateway ou o MAP, e testa a ligação com uma amostra antes de a ativar.
const AUTHS = GT.real ? D.authorities.map(a => ({ id: a.id, name: a.name })) : [...D.authorities.map(a => ({ id: a.id, name: a.name })), { id: 'barcelos', name: 'Município de Barcelos' }, { id: 'famalicao', name: 'Município de Famalicão' }, { id: 'guimaraes', name: 'Município de Guimarães' }, { id: 'viana', name: 'Município de Viana do Castelo' }];
const authLabel = id => (AUTHS.find(a => a.id === id) || { name: S.wiz.kind === 'GTFS' ? id : authName(id) }).name;   // no GTFS direto a autoridade é escrita à mão
function steps(cur) { return modelo('fontes-de-dados/steps-1', { cur }); }
// UC04 · {0a.4.1.i} gestão de fontes (ligar e desligar; serviço {0a.4.1.c}) e {0a.4.2.i} teste de ligação (serviço {0a.4.2.c}).
async function renderFontes() {
  const W = S.wiz; const list = await gestao.fornecimentos(); const pg = $('#pageapp');
  const err = W.test && !W.test.ok ? W.test : null;
  let main = modelo('fontes-de-dados/main-1', { W });
  if (W.step === 1) {
    const isMap = W.kind === 'MAP', isGtfs = W.kind === 'GTFS';
    main += (err ? modelo('fontes-de-dados/renderFontes-1', { err }) : '') +
      modelo('fontes-de-dados/renderFontes-2', { W, err, isMap, isGtfs });
  } else if (W.step === 2 || W.step === 3) {
    const s = W.test.sample;
    main += modelo('fontes-de-dados/renderFontes-3', { W, s });
  } else {
    main += modelo('fontes-de-dados/renderFontes-4', { W });
  }
  const aside = modelo('fontes-de-dados/aside-1', { list });
  pg.innerHTML = modelo('fontes-de-dados/renderFontes-5', { aside, main });
  const f = pg.querySelector('[data-form=wiz]');
  if (f) {
    f.querySelectorAll('[data-kind]').forEach(b => b.onclick = () => { W.kind = (b.dataset.kind === 'MAP' && W.kind === 'GTFS') ? 'GTFS' : b.dataset.kind; W.test = null; renderFontes(); });   // «MAP» abrange os dois: dados já no MAP, ou GTFS direto
    const origem = f.querySelector('[name=origemMap]'); if (origem) origem.onchange = () => { W.kind = origem.value; W.test = null; renderFontes(); };
    f.onsubmit = async e => {
      e.preventDefault();
      if (W.kind === 'GTFS') { W.authorityTexto = f.authorityTexto.value.trim(); W.authorityId = W.authorityTexto; W.url = f.url.value.trim(); } else W.authorityId = f.authorityId.value;
      if (W.kind === 'Gateway') { W.url = f.url.value; W.secret = f.secret.value; W.simulated = f.simulated.checked; }
      W.testing = true; renderFontes();
      W.test = await gestao.testar({ kind: W.kind, url: W.url, secret: W.secret, simulated: W.simulated, authority: W.authorityId });   // UC04 passos 2–3
      W.testing = false; if (W.test.ok) W.step = 3; renderFontes();
    };
  }
  pg.querySelectorAll('[data-wiz]').forEach(b => b.onclick = async () => {
    const a = b.dataset.wiz;
    if (a === 'back') { W.step = 1; W.test = null; }
    if (a === 'confirm') { W.active = await gestao.ativar({ kind: W.kind, simulated: W.simulated, authorityId: W.authorityId, url: W.url }); if (W.active.erro) { W.step = 3; W.active = null; renderFontes(); return; } W.step = 4; if (W.active.aviso) toast(W.active.aviso); }   // UC04 passos 4–5
    if (a === 'again') Object.assign(W, { step: 1, test: null, url: '', secret: '', simulated: false, active: null });
    renderFontes();
  });
  pg.querySelectorAll('[data-off]').forEach(b => b.onclick = async () => { await gestao.desligar(b.dataset.off); toast('Fornecimento desligado: a rede passa a dados planeados.'); renderFontes(); });   // UC04 A3
  pg.querySelectorAll('[data-on]').forEach(b => b.onclick = async () => { await gestao.ligar(b.dataset.on); renderFontes(); });
  pg.querySelectorAll('[data-go]').forEach(b => b.onclick = () => go(b.dataset.go));
}
