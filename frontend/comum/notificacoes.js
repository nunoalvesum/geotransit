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
  async function ativar(chave) {
    const perm = await Notification.requestPermission();
    if (perm !== 'granted') return 'denied';
    if (!chave) return 'no-key';
    const reg = await registo();
    if (!reg) return 'no-sw';
    try { return (await enviar(await subscrever(reg, chave))) ? 'ok' : 'failed'; }
    catch { return 'failed'; }
  }
  async function desativar() {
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
    const reg = await registo(); const sub = reg && await reg.pushManager.getSubscription();
    if (!sub) return { ok: false, erro: 'Este aparelho não está inscrito.' };
    const r = await fetch('/api/push/teste', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ endpoint: sub.endpoint }) }).catch(() => null);
    const j = r ? await r.json().catch(() => ({})) : {};
    return r && r.ok && j.ok ? { ok: true } : { ok: false, erro: j.erro || 'O aviso não saiu. Tente outra vez.' };
  }
  // ao abrir: se já há permissão, volta a enviar a subscrição sem perguntar
  async function sincronizar() {
    if (!suportado() || Notification.permission !== 'granted') return;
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
    e.subscrito = !!sub && e.permissao === 'granted'; subAtual = sub || null;
    return e;
  }
  // para a gestão: o servidor não avisa o aparelho que fez a ação
  const endpoint = () => subAtual ? subAtual.endpoint : '';

  // registo do service worker (raiz, sem cache do próprio ficheiro)
  if (swPermitido && 'serviceWorker' in navigator && location.protocol !== 'file:') {
    addEventListener('load', () => navigator.serviceWorker.register('/sw.js', { scope: '/', updateViaCache: 'none' }).then(() => sincronizar()).catch(() => {}));
  } else if (LOCAL && 'serviceWorker' in navigator) {
    navigator.serviceWorker.getRegistrations().then(rs => rs.forEach(r => r.unregister())).catch(() => {});
  }

  return { TIPOS, ehIOS, instalada, suportado, obterInfo, ativar, desativar, guardarPrefs, teste, estado, endpoint, sincronizar };
})();

/* Cartão «Ativar avisos», mostrado uma vez por aparelho: só na app instalada, com permissão por decidir,
   sem subscrição e sem «Agora não» guardado. */
(async function cartaoAvisos() {
  if (!GTPush.suportado() || !GTPush.instalada() || Notification.permission !== 'default' || localStorage.getItem('gt-push-agora-nao')) return;
  const e = await GTPush.estado();
  if (!e.servidor || e.subscrito) return;
  const c = document.createElement('div');
  c.className = 'avisocard'; c.setAttribute('role', 'dialog'); c.setAttribute('aria-labelledby', 'avisocard-t');
  c.innerHTML = `<b id="avisocard-t">Quer receber avisos?</b><span>Avisamos neste aparelho quando um fornecimento de dados pára ou os horários estão a acabar.</span>
    <div class="row"><button class="btn light" data-av="nao">Agora não</button><button class="btn" data-av="sim" data-haptic>Ativar avisos</button></div>`;
  document.body.appendChild(c);
  c.querySelector('[data-av="nao"]').onclick = () => { localStorage.setItem('gt-push-agora-nao', '1'); c.remove(); };
  c.querySelector('[data-av="sim"]').onclick = async () => {
    const r = await GTPush.ativar(e.chave);   // primeiro await do clique: o pedido de permissão
    c.remove();
    toast({ ok: 'Avisos ligados neste aparelho.', denied: 'Sem autorização, não podemos enviar avisos.', 'no-key': 'Os avisos estão desligados neste servidor.' }[r] || 'Não foi possível ligar os avisos. Tente outra vez em Fornecimentos.');
  };
})();
