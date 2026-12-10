/* GeoTransit · UC04 · Ligar uma fonte de dados (assistente) e lista de fontes ligadas.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// ======================= UC04 · Fontes de dados =======================
const AUTHS = GT.real ? D.authorities.map(a => ({ id: a.id, name: a.name })) : [...D.authorities.map(a => ({ id: a.id, name: a.name })), { id: 'barcelos', name: 'Município de Barcelos' }, { id: 'famalicao', name: 'Município de Famalicão' }, { id: 'guimaraes', name: 'Município de Guimarães' }, { id: 'viana', name: 'Município de Viana do Castelo' }];
const authLabel = id => (AUTHS.find(a => a.id === id) || { name: authName(id) }).name;
function steps(cur) { return `<ol class="steps" aria-label="Passos do assistente">${['Fonte e dados', 'Teste e amostra', 'Confirmar', 'Ativo'].map((n, i) => `<li class="${i + 1 < cur ? 'done' : i + 1 === cur ? 'cur' : ''}" ${i + 1 === cur ? 'aria-current="step"' : ''}>${i + 1} · ${n}${i + 1 < cur ? ' ✓' : ''}</li>`).join('')}</ol>`; }
async function renderFontes() {
  const W = S.wiz; const list = await gestao.fornecimentos(); const pg = $('#pageapp');
  const err = W.test && !W.test.ok ? W.test : null;
  let main = `<div style="display:flex;flex-direction:column;gap:6px"><span class="lbl" style="color:var(--muted)">Pentágono Urbano · Fontes de dados</span><h1 class="h1" style="font-size:44px">${W.step === 4 ? 'Fonte ativa' : 'Ligar fonte de dados'}</h1></div>${steps(W.step)}`;
  if (W.step === 1) {
    const isMap = W.kind === 'MAP';
    main += (err ? `<div class="note bad" role="alert"><b>A fonte não respondeu ou recusou a ligação.</b> ${esc(err.reason)} Corrija os dados e teste outra vez.</div>` : '') +
      `<form class="card" data-form="wiz"><h2 class="lbl">1 · Que fonte quer ligar?</h2>
      <div class="seg" role="radiogroup" style="display:grid;grid-template-columns:1fr 1fr"><button type="button" role="radio" data-kind="Gateway" aria-checked="${!isMap}" aria-pressed="${!isMap}">Gateway</button><button type="button" role="radio" data-kind="MAP" aria-checked="${isMap}" aria-pressed="${isMap}">MAP</button></div>
      <p class="muted">${isMap ? 'MAP: rotas, paragens, horários e temas de uma autoridade.' : 'Gateway: posição e estado dos veículos, enviados pelo operador.'}</p>
      <label class="f">Autoridade de transporte<select name="authorityId">${AUTHS.map(a => `<option value="${a.id}" ${a.id === W.authorityId ? 'selected' : ''}>${esc(a.name)}</option>`).join('')}</select></label>
      ${isMap ? `<fieldset style="margin:0;padding:0;border:0;display:flex;flex-direction:column;gap:8px"><legend class="muted" style="padding-bottom:6px">Conjuntos de dados a importar</legend><label class="chk"><input type="checkbox" checked name="ds1"><span>GTFS · rotas, paragens e horários</span></label><label class="chk"><input type="checkbox" checked name="ds2"><span>Temas · carregadores e estacionamento</span></label></fieldset>`
      : `<label class="f">Endereço do gateway<input type="url" name="url" value="${esc(W.url)}" placeholder="https://…" ${err && err.field === 'url' ? 'aria-invalid="true"' : ''}></label>
      <label class="f">Credencial<input type="password" name="secret" value="${esc(W.secret)}" autocomplete="off" ${err && err.field === 'secret' ? 'aria-invalid="true"' : ''}><span>Guardada cifrada. Não volta a ser mostrada.</span></label>
      <label class="f">Formato<select name="format"><option>GTFS-Realtime (a confirmar)</option></select></label>
      <label class="chk"><input type="checkbox" name="simulated" ${W.simulated ? 'checked' : ''} style="accent-color:var(--focus)"><span>Gateway simulado (protótipo): os dados ficam com o tipo «simulado»</span></label>`}
      ${GT.real ? '' : '<p class="muted">Dica da demonstração: um endereço com «erro» simula uma fonte que não responde.</p>'}
      <div class="row"><button class="btn" style="width:auto" ${W.testing ? 'disabled' : ''}>${W.testing ? 'A testar…' : 'Testar ligação →'}</button></div></form>`;
  } else if (W.step === 2 || W.step === 3) {
    const s = W.test.sample;
    main += `<div class="card strong"><div class="row"><span style="width:22px;height:22px;border-radius:50%;background:var(--ok);display:inline-block"></span><h2 class="lbl">Ligação de teste resultou · ${esc(authLabel(W.authorityId))}</h2></div>
      ${s.datasets ? `<p style="margin:0">Conjuntos encontrados no MAP:</p><ul style="margin:0">${s.datasets.map(d => `<li>${esc(d)}</li>`).join('')}</ul>` : `<div class="stats"><div class="stat"><b>${s.vehicles}</b><span class="muted">veículos ativos</span></div><div class="stat"><b>${s.trips}</b><span class="muted">viagens reconhecidas</span></div></div>`}</div>
      <div class="card"><h2 class="lbl">3 · Confirmar a ativação</h2><p style="margin:0">Depois de ativado, o fornecimento fica no estado «a atualizar» e o sistema ${W.kind === 'MAP' ? 'importa os dados periodicamente' : 'recebe as posições'}, valida-os e vigia o fornecimento sozinho.</p></div>
      <div class="row"><button class="btn light" style="width:auto" data-wiz="back">← Corrigir dados</button><button class="btn" style="width:auto" data-wiz="confirm">Confirmar ativação</button></div>`;
  } else {
    main += `<div class="card strong"><div class="row"><span style="width:22px;height:22px;border-radius:50%;background:var(--ok);display:inline-block"></span><h2 class="lbl">${esc(W.active.kind)} de ${esc(authLabel(W.authorityId))} ativado</h2></div><p style="margin:0" class="st"><span style="width:12px;height:12px;border-radius:50%;background:var(--ok)"></span><b>Estado: a atualizar</b></p><p class="muted">A partir de agora o sistema importa ou recebe os dados, valida-os, marca o tipo de dado e vigia o fornecimento sem intervenção de ninguém. Se passarem 60 s sem dados válidos, marca-o como desatualizado e o mapa volta aos dados planeados.</p></div>
      <div class="row"><button class="btn" style="width:auto" data-go="fornecimentos">Ver fornecimentos</button><button class="btn light" style="width:auto" data-wiz="again">Ligar outra fonte</button></div>`;
  }
  const aside = `<h2 class="lbl">Fontes ligadas</h2><ul class="list">${list.map(s => `<li><span class="grow"><b style="font-weight:600">${esc(s.kind)} · ${esc(s.authorityName)}</b><br><span class="muted">${esc(s.state)}${s.isNew ? ' · novo' : ''}</span></span>${s.state === 'desligado' ? `<button class="btn light small" data-on="${s.id}">Ligar</button>` : `<button class="btn light small" data-off="${s.id}">Desligar</button>`}</li>`).join('')}</ul><p class="muted">Ao desligar, a rede passa a mostrar só dados planeados, assinalados como tal.</p>`;
  pg.innerHTML = `<div class="page"><main>${main}</main><aside>${aside}</aside></div>`;
  const f = pg.querySelector('[data-form=wiz]');
  if (f) {
    f.querySelectorAll('[data-kind]').forEach(b => b.onclick = () => { W.kind = b.dataset.kind; W.test = null; renderFontes(); });
    f.onsubmit = async e => {
      e.preventDefault(); W.authorityId = f.authorityId.value;
      if (W.kind !== 'MAP') { W.url = f.url.value; W.secret = f.secret.value; W.simulated = f.simulated.checked; }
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
