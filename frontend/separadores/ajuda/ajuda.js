/* ---- RASTREABILIDADE (M2) ---------------------------------------------------------------------------------------------
 Pacote(s) (M2):   Ajuda e suporte
 Papel (pattern):  Layers: camada de apresentacao (interfaces; no: browser do utilizador)
 UC folha (M2 s.10): 6.1, 6.2
 Objetos proprios:  {0a.6.1.i} ajuda, {0a.6.2.i} pedido de suporte
 De outros UC:      -
 Requisitos (M1):  FUN-14, USA-05, CON-06 (email de contacto opcional)
 Decisoes (M2):    -
 ---------------------------------------------------------------------------------------------------------------------- */
/* GeoTransit · UC06 · Ajuda (perguntas frequentes) e abrir pedido de suporte.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html.
   4SRS: UC06 {0a.6.1.i} {0a.6.2.i}. */
// ======================= UC06 · Ajuda e suporte =======================
// O utilizador consulta a ajuda e, se não resolver a dúvida, abre um pedido de suporte a partir de um modelo predefinido.
const HELP = {
  pt: { eyebrow: 'Ajuda e suporte', title: 'Como podemos ajudar?', faqT: 'Perguntas frequentes', contacts: 'Contactos de suporte: suporte@geotransit.example · 253 000 000',
    topics: [['Encontrar rotas', 'Escolha uma região no pentágono ou escreva um destino. O mapa mostra só as rotas dessa zona, de todas as autoridades, com a próxima partida.'], ['Ver veículos', 'Depois de filtrar o mapa, carregue em «Ver veículos». Cada posição diz se é observada, planeada ou simulada.'], ['Ligar uma fonte', 'Em «Fontes de dados», o assistente guia a ligação de um gateway, do MAP ou de um GTFS direto: dados, teste, amostra e confirmação.'], ['Fornecimentos', 'O painel mostra o estado de cada fornecimento, a última atualização, os horários perto do fim e o último erro.']],
    faq: [['O que quer dizer «planeado»?', 'A posição foi calculada a partir do horário, porque não há dados do gateway ou o fornecimento está desatualizado. As posições planeadas e os atrasos são estimativas e não garantem a hora de passagem.'], ['Porque é que um autocarro diz «simulado»?', 'Vem de um gateway de teste do protótipo. Os dados simulados nunca se misturam com os reais.'], ['A minha localização fica guardada?', 'Não. Só é usada no momento da consulta «Perto de mim».'], ['Porque não aparece um percurso com transbordos?', 'O GeoTransit só mostra rotas diretas; não calcula transbordos.']],
    noAnswer: 'Não encontrou a resposta?', open: 'Abrir pedido', openTxt: 'Abra um pedido de suporte a partir de um modelo. Não é preciso conta.' },
  en: { eyebrow: 'Help and support', title: 'How can we help?', faqT: 'Frequently asked questions', contacts: 'Support contacts: suporte@geotransit.example · 253 000 000',
    topics: [['Finding routes', 'Choose a region in the pentagon or type a destination. The map shows only that area\'s routes, from every authority, with the next departure.'], ['Seeing vehicles', 'After filtering the map, press «Show vehicles». Each position says whether it is observed, planned or simulated.'], ['Connecting a source', 'In «Data sources», the wizard guides you through connecting a gateway, the MAP or a direct GTFS: details, test, sample and confirmation.'], ['Supplies', 'The panel shows each supply\'s state, last update, timetables about to expire and the last error.']],
    faq: [['What does «planned» mean?', 'The position was calculated from the timetable, because there is no gateway data or the supply is out of date. Planned positions and delays are estimates and do not guarantee the passing time.'], ['Why does a bus say «simulated»?', 'It comes from a prototype test gateway. Simulated data never mixes with real data.'], ['Is my location stored?', 'No. It is only used at the moment of the «Near me» search.'], ['Why is there no route with transfers?', 'GeoTransit only shows direct routes; it does not calculate transfers.']],
    noAnswer: 'Didn\'t find the answer?', open: 'Open a request', openTxt: 'Open a support request from a template. No account needed.' },
};
// UC06 · {0a.6.1.i} ajuda e {0a.6.2.i} pedido de suporte (serviços {0a.6.1.c} e {0a.6.2.c}).
function renderAjuda() {
  const H = HELP[S.lang], P = S.help;
  let main = modelo('ajuda/main-1', { H, P });
  let aside;
  if (P.sent) aside = modelo('ajuda/renderAjuda-1', { P });
  else if (!P.open) aside = modelo('ajuda/renderAjuda-2', { H });
  else {
    const E = P.errors, F = P.form;
    aside = modelo('ajuda/renderAjuda-3', { E, F });
  }
  $('#pageapp').innerHTML = modelo('ajuda/renderAjuda-4', { aside, main });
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
