/* GeoTransit · Avisos push (Web Push padrão, sem Firebase) e registo do service worker.
   Regras (testadas em iPhone e Android):
   - iPhone (iOS 16.4+): só há push na app instalada no ecrã principal. Fora dela mostram-se as instruções para instalar.
   - Notification.requestPermission() é o PRIMEIRO await do clique (senão o iOS ignora o pedido). Nunca se pede ao abrir.
   - Subscrição com userVisibleOnly: true; se a chave do servidor mudar, a subscrição é refeita.
   - Ao abrir a app com permissão dada, a subscrição volta a ser enviada sem perguntar nada (o iOS troca-a em silêncio
     e um deploy no Render apaga a lista de aparelhos).
   - Em localhost o service worker só se regista com ?sw=1 (fica guardado; ?sw=0 desliga). */
const GTPush = (() => {
  const LOCAL = ['localhost', '127.0.0.1', '[::1]'].includes(location.hostname);
  const qs = new URLSearchParams(location.search);
  if (qs.has('sw')) localStorage.setItem('gt-sw', qs.get('sw') === '0' ? '0' : '1');
  const swPermitido = !LOCAL || localStorage.getItem('gt-sw') === '1';
  const ehIOS = () => /iPad|iPhone|iPod/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
  const instalada = () => matchMedia('(display-mode: standalone)').matches || matchMedia('(display-mode: fullscreen)').matches || navigator.standalone === true;
  const suportado = () => swPermitido && 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window;
  const TIPOS = { estado: 'Fornecimento parado ou desligado', erros: 'Erro novo na importação', validade: 'Horários a acabar' };

  let info = null, subAtual = null;
  async function obterInfo() {
    if (!info) info = await fetch('/api/push', { cache: 'no-store' }).then(r => r.json()).catch(() => ({}));
    return info;
  }
  function urlBase64ToUint8Array(b64) {
    const pad = '='.repeat((4 - b64.length % 4) % 4);
    const raw = atob((b64 + pad).replace(/-/g, '+').replace(/_/g, '/'));
    return Uint8Array.from(raw, c => c.charCodeAt(0));
  }
  async function registo() {
    if (!('serviceWorker' in navigator)) return null;
    return (await navigator.serviceWorker.getRegistration('/')) ||
      await Promise.race([navigator.serviceWorker.ready, new Promise(r => setTimeout(() => r(null), 4000))]);
  }
  function prefs() {
    try { return Object.assign({ estado: true, erros: true, validade: true }, JSON.parse(localStorage.getItem('gt-push-prefs') || '{}')); }
    catch { return { estado: true, erros: true, validade: true }; }
  }
  async function enviar(sub) {
    const r = await fetch('/api/push/subscricoes', { method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ subscription: sub.toJSON(), prefs: prefs() }) }).catch(() => null);
    return !!(r && r.ok);
  }
  async function subscrever(reg, chave) {
    let sub = await reg.pushManager.getSubscription();
    if (sub && localStorage.getItem('gt-push-chave') !== chave) { try { await sub.unsubscribe(); } catch {} sub = null; }
    if (!sub) sub = await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: urlBase64ToUint8Array(chave) });
    localStorage.setItem('gt-push-chave', chave);
    subAtual = sub;
    return sub;
  }

  // chamada DIRETAMENTE no clique, com a chave já obtida antes (requestPermission tem de ser o primeiro await)
  // «Desligar avisos» fica guardado neste aparelho: a autorização do sistema continua dada (o site não a pode retirar),
  // por isso sem esta marca a app voltava a inscrever-se sozinha ao abrir. Ativar (ou «Avisar-me deste autocarro») tira a marca.
  const DESLIGADO = 'gt-push-desligado';
  const desligadoPeloUtilizador = () => localStorage.getItem(DESLIGADO) === '1';
  async function ativar(chave) {
    const perm = await Notification.requestPermission();
    if (perm !== 'granted') return 'denied';
    localStorage.removeItem(DESLIGADO);
    if (!chave) return 'no-key';
    const reg = await registo();
    if (!reg) return 'no-sw';
    try { const sub = await subscrever(reg, chave); if (!(await enviar(sub))) return 'failed'; exemplo(sub); return 'ok'; }
    catch { return 'failed'; }
  }
  // logo a seguir a ativar: o servidor manda um aviso de exemplo de um autocarro daqui a 10 s (sai do servidor: chega mesmo com a app fechada)
  function exemplo(sub) {
    fetch('/api/push/demo', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ subscription: sub.toJSON() }) }).catch(() => {});
  }
  async function desativar() {
    localStorage.setItem(DESLIGADO, '1'); localStorage.removeItem(SEG);   // fica desligado até o utilizador voltar a ativar; os autocarros seguidos acabam
    sessionStorage.removeItem('gt-convite');
    const reg = await registo(); const sub = reg && await reg.pushManager.getSubscription();
    if (!sub) return;
    await fetch('/api/push/subscricoes', { method: 'DELETE', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ endpoint: sub.endpoint }) }).catch(() => {});
    try { await sub.unsubscribe(); } catch {}
    subAtual = null;
  }
  async function guardarPrefs(p) {
    localStorage.setItem('gt-push-prefs', JSON.stringify(p));
    const reg = await registo(); const sub = reg && await reg.pushManager.getSubscription();
    if (sub) await enviar(sub);
  }
  async function teste() {
    const reg = await registo(); let sub = reg && await reg.pushManager.getSubscription();
    if (!sub) return { ok: false, erro: 'Este aparelho não está inscrito.' };
    const pedir = () => fetch('/api/push/teste', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ endpoint: sub.endpoint }) }).catch(() => null);
    let r = await pedir();
    // a base de produção vem dentro da imagem: depois de cada publicação o servidor esquece as inscrições. Reinscreve e tenta de novo
    if (r && r.status === 404) { await enviar(sub); r = await pedir(); }
    let j = r ? await r.json().catch(() => ({})) : {};
    // o serviço da Apple/Google diz que a inscrição morreu (o aparelho trocou-a): faz uma nova e tenta de novo
    if (r && r.ok && j.morta) {
      try {
        const i = await obterInfo(); try { await sub.unsubscribe(); } catch {}
        sub = await subscrever(reg, i.publicKey); await enviar(sub);
        r = await pedir(); j = r ? await r.json().catch(() => ({})) : {};
      } catch {}
    }
    if (r && r.ok && j.ok) return { ok: true };
    if (r && r.ok && j.codigo === -1) return { ok: false, erro: 'O servidor não conseguiu contactar o serviço de avisos. Tente outra vez.' };
    if (r && r.ok && j.codigo) return { ok: false, erro: 'O serviço de avisos do telemóvel respondeu ' + j.codigo + (j.motivo ? ' (' + j.motivo + ')' : '') + '. Tente outra vez.' };
    if (!r || r.status >= 502) return { ok: false, erro: 'O servidor está a arrancar. Tente daqui a um minuto.' };
    return { ok: false, erro: j.erro || 'O aviso não saiu. Tente outra vez.' };
  }
  // ao abrir: se já há permissão (e o utilizador não desligou os avisos), volta a enviar a subscrição sem perguntar
  async function sincronizar() {
    if (!suportado() || Notification.permission !== 'granted' || desligadoPeloUtilizador()) return;
    const i = await obterInfo(); if (!i.publicKey) return;
    const reg = await registo(); if (!reg) return;
    try { await enviar(await subscrever(reg, i.publicKey)); } catch {}
  }
  // estado para desenhar a secção «Avisos neste aparelho»
  async function estado() {
    const e = { ios: ehIOS(), instalada: instalada(), suportado: suportado(), permissao: 'Notification' in window ? Notification.permission : 'default', subscrito: false, servidor: false, prefs: prefs(), chave: null };
    if (!e.suportado) return e;
    const i = await obterInfo(); e.servidor = !!i.publicKey; e.chave = i.publicKey || null;
    const reg = await registo(); const sub = reg && await reg.pushManager.getSubscription();
    e.subscrito = !!sub && e.permissao === 'granted' && !desligadoPeloUtilizador(); subAtual = sub || null;
    return e;
  }
  // para a gestão: o servidor não avisa o aparelho que fez a ação
  const endpoint = () => subAtual ? subAtual.endpoint : '';

  // ---- «Avisar-me deste autocarro» (UC02): avisos de atraso, adiantado, a chegar e chegou, para um autocarro a caminho de uma paragem
  // A chave do servidor tem de estar pronta ANTES do clique (requestPermission tem de ser o primeiro await, por causa do iPhone).
  const SEG = 'gt-seguidos', DUR = 2 * 3600e3;
  const seguidos = () => { try { const o = JSON.parse(localStorage.getItem(SEG) || '{}'), agora = Date.now(); for (const k in o) if (o[k] < agora) delete o[k]; return o; } catch { return {}; } };
  // segue-se um autocarro (veiculo) ou o próximo autocarro de uma linha (rota) a caminho de uma paragem
  const alvo = (paragem, veiculo, rota) => paragem + '|' + (veiculo || 'linha:' + rota);
  const aSeguir = (paragem, veiculo, rota) => !!seguidos()[alvo(paragem, veiculo, rota)];
  function marcar(paragem, veiculo, rota, sim) { const o = seguidos(); if (sim) o[alvo(paragem, veiculo, rota)] = Date.now() + DUR; else delete o[alvo(paragem, veiculo, rota)]; localStorage.setItem(SEG, JSON.stringify(o)); }
  const chavePronta = () => (info && info.publicKey) || null;
  obterInfo().catch(() => {});
  // devolve { ok, texto } para mostrar no painel
  async function seguir(paragem, veiculo, rota) {
    if (!suportado()) return { ok: false, texto: ehIOS() && !instalada() ? 'No iPhone, os avisos só funcionam com a app no ecrã principal: Safari → Partilhar → «Adicionar ao ecrã principal», e abrir pelo ícone.' : 'Este browser não permite avisos.' };
    const chave = chavePronta();
    const perm = Notification.permission === 'granted' ? 'granted' : await Notification.requestPermission();   // primeiro await do clique
    if (perm !== 'granted') return { ok: false, texto: 'Sem autorização para avisos. Pode dá-la nas definições do browser (ou do telemóvel) para este site.' };
    const k = chave || (await obterInfo()).publicKey;
    if (!k) return { ok: false, texto: 'Os avisos estão desligados no servidor.' };
    const reg = await registo(); if (!reg) return { ok: false, texto: 'O serviço de avisos ainda não está pronto. Recarregue a página e tente outra vez.' };
    const pedir = async sub => fetch('/api/push/seguir', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ subscription: sub.toJSON(), paragem, veiculo: veiculo || '', rota: rota || '' }) }).catch(() => null);
    try {
      let sub = await subscrever(reg, k), r = await pedir(sub);
      if (r && r.status === 410) { try { await sub.unsubscribe(); } catch {} localStorage.removeItem('gt-push-chave'); sub = await subscrever(reg, k); r = await pedir(sub); }
      const j = r ? await r.json().catch(() => ({})) : {};
      if (r && r.ok) { marcar(paragem, veiculo, rota, true); localStorage.removeItem(DESLIGADO); return { ok: true, texto: j.aCaminho === false ? 'Ainda não vem nenhum a caminho: avisamos quando o próximo vier, se atrasar, quando passar a paragem anterior à sua e quando chegar. O primeiro aviso já foi enviado.' : 'Vai receber avisos deste autocarro: atraso, adiantado, quando passar a paragem anterior à sua, a chegar e quando chegar. O primeiro aviso já foi enviado.' }; }
      if (!r || r.status >= 502) return { ok: false, texto: 'O servidor está a arrancar. Tente daqui a um minuto.' };
      return { ok: false, texto: j.erro || 'Não foi possível ligar os avisos. Tente outra vez.' };
    } catch { return { ok: false, texto: 'Não foi possível ligar os avisos neste aparelho.' }; }
  }
  async function deixarSeguir(paragem, veiculo, rota) {
    marcar(paragem, veiculo, rota, false);
    const reg = await registo(); const sub = reg && await reg.pushManager.getSubscription();
    if (sub) await fetch('/api/push/seguir', { method: 'DELETE', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ endpoint: sub.endpoint, paragem, veiculo: veiculo || '', rota: rota || '' }) }).catch(() => {});
  }

  // ---- ao abrir a app: se os avisos estão desligados, pergunta logo (uma vez por sessão; «Agora não» fecha até à próxima vez que abrir).
  // O pedido de autorização só pode sair de um toque (iPhone), por isso aparece primeiro um cartão com o botão «Ativar avisos».
  // No iPhone fora da app instalada não há avisos: o cartão explica como instalar.
  function convite() {
    if (sessionStorage.getItem('gt-convite') || !('Notification' in window)) return;
    const iosSemApp = ehIOS() && !instalada();
    // pergunta se ainda não respondeu ao sistema, ou se deu autorização mas desligou os avisos na app
    if (!iosSemApp && (!suportado() || !(Notification.permission === 'default' || (Notification.permission === 'granted' && desligadoPeloUtilizador())))) return;
    const el = document.createElement('div'); el.className = 'gt-convite'; el.setAttribute('role', 'dialog'); el.setAttribute('aria-modal', 'true'); el.setAttribute('aria-labelledby', 'gt-convite-t');
    el.innerHTML = iosSemApp
      ? '<div class="caixa"><b id="gt-convite-t">Avisos do seu autocarro</b><p>No iPhone, os avisos só funcionam com a app no ecrã principal: no Safari toque em Partilhar → «Adicionar ao ecrã principal» e abra o GeoTransit pelo ícone.</p><div class="acoes"><button type="button" class="btn" data-c="nao">Percebi</button></div></div>'
      : '<div class="caixa"><b id="gt-convite-t">Ativar avisos?</b><p>Saiba no telemóvel quando o seu autocarro se atrasa, se adianta, está a chegar e chegou à paragem.</p><div class="acoes"><button type="button" class="btn" data-c="sim" data-haptic>Ativar avisos</button><button type="button" class="gt-convite-nao" data-c="nao">Agora não</button></div></div>';
    const fechar = () => { sessionStorage.setItem('gt-convite', '1'); el.remove(); };
    el.querySelector('[data-c=nao]').onclick = fechar;
    const sim = el.querySelector('[data-c=sim]');
    if (sim) sim.onclick = async () => {
      const r = await ativar(chavePronta());   // o pedido de autorização é o primeiro await do clique
      if (r === 'no-key') { await sincronizar(); if (subAtual) exemplo(subAtual); }
      fechar();
      const t = window.toast || (() => {});
      t(r === 'ok' || r === 'no-key' ? 'Avisos ligados. Daqui a 10 s chega um aviso de exemplo.' : r === 'denied' ? 'Avisos recusados. Pode ligá-los nas definições do browser.' : 'Não foi possível ligar os avisos. Tente em Fornecimentos → Avisos neste aparelho.');
    };
    document.body.appendChild(el);
    (sim || el.querySelector('button')).focus();
  }
  addEventListener('load', () => setTimeout(convite, 2500));

  // registo do service worker (raiz, sem cache do próprio ficheiro)
  if (swPermitido && 'serviceWorker' in navigator && location.protocol !== 'file:') {
    addEventListener('load', () => navigator.serviceWorker.register('/sw.js', { scope: '/', updateViaCache: 'none' }).then(() => sincronizar()).catch(() => {}));
  } else if (LOCAL && 'serviceWorker' in navigator) {
    navigator.serviceWorker.getRegistrations().then(rs => rs.forEach(r => r.unregister())).catch(() => {});
  }

  return { TIPOS, ehIOS, instalada, suportado, obterInfo, ativar, desativar, guardarPrefs, teste, estado, endpoint, sincronizar, seguir, deixarSeguir, aSeguir };
})();
