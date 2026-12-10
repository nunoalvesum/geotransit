/* GeoTransit · Service worker da PWA.
   - Página e pedidos à API: primeiro a rede (os horários têm de estar certos); sem rede, usa a última cópia guardada.
   - Ficheiros da interface (js, css, imagens, tipos de letra): primeiro a cópia guardada, atualizada por trás.
   - Mosaicos do mapa (OpenStreetMap): guardados à medida que se veem, até um limite.
   Ao mudar ficheiros da interface, subir VERSAO para os telemóveis receberem a versão nova. */
const VERSAO = 'gt-v1';
const CACHE_APP = VERSAO + '-app';
const CACHE_MAPA = 'gt-mosaicos';
const MAX_MOSAICOS = 400;
const OFFLINE = '/offline.html';

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE_APP).then(c => c.addAll(['/', OFFLINE, '/manifest.webmanifest', '/recursos/icones/icone-192.png'])).then(() => self.skipWaiting()));
});

self.addEventListener('activate', e => {
  e.waitUntil(caches.keys()
    .then(ks => Promise.all(ks.filter(k => k !== CACHE_APP && k !== CACHE_MAPA).map(k => caches.delete(k))))
    .then(() => self.clients.claim()));
});

async function redePrimeiro(req, fallback) {
  const cache = await caches.open(CACHE_APP);
  try {
    const r = await fetch(req);
    if (r.ok && req.method === 'GET') cache.put(req, r.clone());
    return r;
  } catch (err) {
    return (await cache.match(req, { ignoreSearch: req.mode === 'navigate' })) || (fallback && await cache.match(fallback)) || Response.error();
  }
}

async function cachePrimeiro(req, nomeCache, limite) {
  const cache = await caches.open(nomeCache);
  const guardada = await cache.match(req);
  const rede = fetch(req).then(async r => {
    if (r.ok || r.type === 'opaque') {
      await cache.put(req, r.clone());
      if (limite) { const ks = await cache.keys(); for (let i = 0; i < ks.length - limite; i++) await cache.delete(ks[i]); }
    }
    return r;
  }).catch(() => guardada);
  return guardada || rede;
}

self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (req.mode === 'navigate') { e.respondWith(redePrimeiro(req, OFFLINE)); return; }
  if (url.origin === location.origin) {
    if (url.pathname.startsWith('/api/')) { e.respondWith(redePrimeiro(req)); return; }
    e.respondWith(cachePrimeiro(req, CACHE_APP));
    return;
  }
  if (/tile|basemaps|openstreetmap|cartocdn/.test(url.hostname)) e.respondWith(cachePrimeiro(req, CACHE_MAPA, MAX_MOSAICOS));
});
