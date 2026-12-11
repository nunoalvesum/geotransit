/* GeoTransit · Service worker da PWA (cache sem rede + avisos push).
   - A página (index.html) e a API vão primeiro à rede: depois de um deploy a página nova pede os ficheiros novos.
   - JS/CSS/HTML com versão (?v=N) e os recursos fixos (recursos/) vêm da cache: a app abre logo, sem esperar pela rede.
     Ao mudar um destes ficheiros, subir o ?v= dele (no index.html, ou o VERSAO_MODELOS no modelos.js).
   - Mosaicos do mapa: guardados à medida que se veem, até um limite.
   - Em localhost não interceta nada (só recebe push, para testar avisos no computador).
   Ao mudar a lista de ficheiros pré-guardados, subir VERSAO. */
const VERSAO = 'gt-v3';
const CACHE_APP = VERSAO + '-app';
const CACHE_MAPA = 'gt-mosaicos';
const MAX_MOSAICOS = 400;
const OFFLINE = '/offline.html';
const ICONE = '/recursos/icones/icone-192.png';
const LOCAL = ['localhost', '127.0.0.1', '[::1]'].includes(self.location.hostname);

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE_APP).then(c => c.addAll([OFFLINE, ICONE, '/manifest.webmanifest'])).then(() => self.skipWaiting()));
});

self.addEventListener('activate', e => {
  e.waitUntil(caches.keys()
    .then(ks => Promise.all(ks.filter(k => k !== CACHE_APP && k !== CACHE_MAPA).map(k => caches.delete(k))))
    .then(() => self.clients.claim()));
});

async function redePrimeiro(req) {
  const cache = await caches.open(CACHE_APP);
  try {
    const r = await fetch(req);
    if (r.ok && !new URL(req.url).pathname.startsWith('/api/push')) cache.put(req, r.clone());
    return r;
  } catch (err) {
    const guardada = await cache.match(req, { ignoreSearch: req.mode === 'navigate' });
    if (guardada) return guardada;
    if (req.mode === 'navigate') return (await cache.match(OFFLINE)) || Response.error();
    return Response.error();
  }
}

async function cachePrimeiro(req) {
  const cache = await caches.open(CACHE_APP);
  const guardada = await cache.match(req);
  if (guardada) return guardada;
  const r = await fetch(req);
  if (r.ok) cache.put(req, r.clone());
  return r;
}

async function mosaico(req) {
  const cache = await caches.open(CACHE_MAPA);
  const guardado = await cache.match(req);
  if (guardado) return guardado;
  const r = await fetch(req);
  if (r.ok || r.type === 'opaque') {
    await cache.put(req, r.clone());
    const ks = await cache.keys();
    for (let i = 0; i < ks.length - MAX_MOSAICOS; i++) await cache.delete(ks[i]);
  }
  return r;
}

self.addEventListener('fetch', e => {
  if (LOCAL) return;
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin === self.location.origin) {
    const fixo = /[?&]v=/.test(url.search) || url.pathname.startsWith('/recursos/');
    e.respondWith(fixo ? cachePrimeiro(req).catch(() => redePrimeiro(req)) : redePrimeiro(req));
    return;
  }
  if (/tile|basemaps|openstreetmap|cartocdn/.test(url.hostname)) e.respondWith(mosaico(req).catch(() => Response.error()));
});

// ---------------------------------------------------------------- avisos push
// Cada push TEM de mostrar uma notificação (o Safari cancela a assinatura se não mostrar).
const urlSegura = u => {
  try { const x = new URL(u || '/', self.location.origin); return x.origin === self.location.origin ? x.pathname + x.search + x.hash : '/'; }
  catch { return '/'; }
};

self.addEventListener('push', e => {
  let d = {};
  try { d = e.data ? e.data.json() : {}; } catch { d = { body: e.data ? e.data.text() : '' }; }
  const titulo = d.title || 'GeoTransit';
  const opcoes = { body: d.body || '', icon: ICONE, badge: ICONE, data: { url: urlSegura(d.url) }, lang: 'pt-PT' };
  if (d.tag) { opcoes.tag = d.tag; opcoes.renotify = true; }
  e.waitUntil(self.registration.showNotification(titulo, opcoes));
});

self.addEventListener('notificationclick', e => {
  e.notification.close();
  const url = urlSegura(e.notification.data && e.notification.data.url);
  e.waitUntil((async () => {
    const janelas = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    const aberta = janelas.find(c => new URL(c.url).origin === self.location.origin);
    if (aberta) {
      try { await aberta.focus(); } catch {}
      try { await aberta.navigate(url); return; } catch {}
    }
    await self.clients.openWindow(url);
  })());
});
