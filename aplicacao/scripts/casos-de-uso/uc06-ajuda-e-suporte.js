/* GeoTransit · UC06 · Ajuda (perguntas frequentes) e abrir pedido de suporte.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
// ======================= UC06 · Ajuda e suporte =======================
const HELP = {
  pt: { eyebrow: 'Ajuda e suporte', title: 'Como podemos ajudar?', faqT: 'Perguntas frequentes', contacts: 'Contactos de suporte: suporte@geotransit.example · 253 000 000',
    topics: [['Encontrar rotas', 'Escolha uma região no pentágono ou escreva um destino. O mapa mostra só as rotas dessa zona, de todas as autoridades, com a próxima partida.'], ['Ver veículos', 'Depois de filtrar o mapa, carregue em «Ver veículos». Cada posição diz se é observada, planeada ou simulada.'], ['Ligar uma fonte', 'Em «Fontes de dados», o assistente guia a ligação de um gateway ou do MAP: dados, teste, amostra e confirmação.'], ['Fornecimentos', 'O painel mostra o estado de cada fornecimento, a última atualização, os horários perto do fim e o último erro.']],
    faq: [['O que quer dizer «planeado»?', 'A posição foi calculada a partir do horário, porque não há dados do gateway ou o fornecimento está desatualizado. As posições planeadas e os atrasos são estimativas e não garantem a hora de passagem.'], ['Porque é que um autocarro diz «simulado»?', 'Vem de um gateway de teste do protótipo. Os dados simulados nunca se misturam com os reais.'], ['A minha localização fica guardada?', 'Não. Só é usada no momento da consulta «Perto de mim».'], ['Porque não aparece um percurso com transbordos?', 'O GeoTransit só mostra rotas diretas; não calcula transbordos.']],
    noAnswer: 'Não encontrou a resposta?', open: 'Abrir pedido', openTxt: 'Abra um pedido de suporte a partir de um modelo. Não é preciso conta.' },
  en: { eyebrow: 'Help and support', title: 'How can we help?', faqT: 'Frequently asked questions', contacts: 'Support contacts: suporte@geotransit.example · 253 000 000',
    topics: [['Finding routes', 'Choose a region in the pentagon or type a destination. The map shows only that area\'s routes, from every authority, with the next departure.'], ['Seeing vehicles', 'After filtering the map, press «Show vehicles». Each position says whether it is observed, planned or simulated.'], ['Connecting a source', 'In «Data sources», the wizard guides you through connecting a gateway or the MAP: details, test, sample and confirmation.'], ['Supplies', 'The panel shows each supply\'s state, last update, timetables about to expire and the last error.']],
    faq: [['What does «planned» mean?', 'The position was calculated from the timetable, because there is no gateway data or the supply is out of date. Planned positions and delays are estimates and do not guarantee the passing time.'], ['Why does a bus say «simulated»?', 'It comes from a prototype test gateway. Simulated data never mixes with real data.'], ['Is my location stored?', 'No. It is only used at the moment of the «Near me» search.'], ['Why is there no route with transfers?', 'GeoTransit only shows direct routes; it does not calculate transfers.']],
    noAnswer: 'Didn\'t find the answer?', open: 'Open a request', openTxt: 'Open a support request from a template. No account needed.' },
};
function renderAjuda() {
  const H = HELP[S.lang], P = S.help;
  let main = `<div><span class="lbl" style="color:var(--muted)">${H.eyebrow}</span><h1 class="h1" style="font-size:44px">${H.title}</h1></div>
    <div class="grid4">${H.topics.map(([t, d], i) => `<button class="tile" data-topic="${i}" aria-expanded="${P.topic === i}"><b>${esc(t)}</b>${P.topic === i ? `<span style="display:block;margin-top:6px">${esc(d)}</span>` : ''}</button>`).join('')}</div>
    <section class="card" style="padding:0;gap:0"><h2 class="lbl" style="padding:14px 18px">${H.faqT}</h2>${H.faq.map(([q, a], i) => `<details class="faq" ${i === 0 ? 'open' : ''}><summary>${esc(q)}</summary><p style="margin:8px 0 0">${esc(a)}</p></details>`).join('')}</section>
    <p style="margin:0">${H.contacts}</p>`;
  let aside;
  if (P.sent) aside = `<div class="row"><span style="width:22px;height:22px;border-radius:50%;background:var(--ok)"></span><h2 style="margin:0;font-family:var(--display);font-size:30px">Pedido registado</h2></div><p style="margin:0">Número do pedido</p><p style="margin:0;font-family:var(--display);font-weight:700;font-size:44px;line-height:1">${esc(P.sent)}</p><p class="muted">Guarde este número. A resposta chega ao email que indicou.</p><button class="btn light" data-help="reset">Voltar à ajuda</button>`;
  else if (!P.open) aside = `<h2 style="margin:0;font-family:var(--display);font-size:30px">${H.noAnswer}</h2><p style="margin:0">${H.openTxt}</p><button class="btn" data-help="open">${H.open}</button>`;
  else {
    const E = P.errors, F = P.form;
    aside = `<form data-form="help" novalidate style="display:flex;flex-direction:column;gap:14px"><h2 style="margin:0;font-family:var(--display);font-size:30px">Abrir pedido</h2>
      ${Object.keys(E).length ? `<div class="note bad" role="alert">Faltam campos obrigatórios: ${Object.values(E).join(', ')}. O pedido não foi enviado.</div>` : ''}
      <label class="f">Modelo<select name="modelo"><option value="Reportar um problema" ${F.modelo === 'Reportar um problema' ? 'selected' : ''}>Reportar um problema</option><option value="Pedir ajuda sobre um tópico" ${F.modelo === 'Pedir ajuda sobre um tópico' ? 'selected' : ''}>Pedir ajuda sobre um tópico</option></select></label>
      <label class="f">${F.modelo === 'Reportar um problema' ? 'O que aconteceu' : 'Sobre que tópico precisa de ajuda'} *<textarea name="texto" rows="4" ${E.texto ? 'aria-invalid="true"' : ''}>${esc(F.texto)}</textarea></label>
      <label class="f">Nome (opcional)<input type="text" name="nome" value="${esc(F.nome)}"></label>
      <label class="f">Email de contacto (obrigatório sem conta) *<input type="email" name="email" value="${esc(F.email)}" ${E.email ? 'aria-invalid="true"' : ''}></label>
      <button class="btn">Enviar pedido</button><p class="muted">Depois de enviar, recebe o número do pedido.</p></form>`;
  }
  $('#pageapp').innerHTML = `<div class="page"><main>${main}</main><aside>${aside}</aside></div>`;
  const pg = $('#pageapp');
  pg.querySelectorAll('[data-topic]').forEach(b => b.onclick = () => { P.topic = P.topic === +b.dataset.topic ? null : +b.dataset.topic; renderAjuda(); });
  pg.querySelectorAll('[data-help]').forEach(b => b.onclick = () => { if (b.dataset.help === 'open') P.open = true; else Object.assign(P, { open: false, sent: null, errors: {}, form: { modelo: 'Reportar um problema', texto: '', email: '', nome: '' } }); renderAjuda(); });
  const f = pg.querySelector('[data-form=help]');
  if (f) {
    f.modelo.onchange = () => { P.form.modelo = f.modelo.value; P.form.texto = f.texto.value; renderAjuda(); };
    f.onsubmit = async e => {
      e.preventDefault(); Object.assign(P.form, { modelo: f.modelo.value, texto: f.texto.value.trim(), email: f.email.value.trim(), nome: f.nome.value.trim() });
      P.errors = {};
      if (!P.form.texto) P.errors.texto = 'descrição';
      if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(P.form.email)) P.errors.email = 'email de contacto';
      if (Object.keys(P.errors).length) return renderAjuda();       // UC06 A2
      const r = await suporte.abrirPedido(P.form); P.sent = r.numero; renderAjuda();   // UC06 passo 5
    };
  }
}
