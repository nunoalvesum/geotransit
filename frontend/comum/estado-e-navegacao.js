/* GeoTransit · Estado da aplicação, utilitários, navegação entre páginas e língua.
   Parte da interface (ver scripts/LEIA-ME.md). Os scripts partilham o mesmo âmbito global e carregam pela ordem do index.html. */
const { D, routesById, stopsById, consulta, gestao, suporte, hhmm, dayType, authName, regName } = window.GT;
const RG = id => D.regions.find(r => r.id === id);
const regionAuth = id => D.authorities.find(a => a.region === id && a.published);
const $ = s => document.querySelector(s);
const esc = s => String(s ?? '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const badge = (r, big) => modelo('comum/badge-1', { big, r });
const vt = t => modelo('comum/vt-1', { t });
const TYPE = { observado: 'Observado', planeado: 'Planeado', simulado: 'Simulado' };
function toast(msg) { const t = document.createElement('div'); t.className = 'toast'; t.textContent = msg; document.body.appendChild(t); setTimeout(() => t.remove(), 2600); }

const S = {
  page: 'mapa', lang: 'pt', view: 'pentagon', region: null, regionData: null, mode: 'regiao',
  themes: { paragens: false, carregadores: false, estacionamento: false }, stop: null, stopData: null, day: dayType(),
  vehOn: false, veh: null, vehicles: [], selRoute: null,
  dest: { q: '', res: null, temas: { carregadores: false, estacionamento: false }, origem: null, oq: '', marcar: false, melhor: null },
  perto: { phase: 'ask', me: null, meLabel: null, q: '', res: null, region: 'braga' },
  wiz: { step: 1, kind: 'Gateway', authorityId: 'braga', url: '', secret: '', format: 'GTFS-Realtime (a confirmar)', simulated: false, datasets: true, test: null, testing: false, active: null },
  sup: { filter: 'todas', sel: null, retest: null, list: [] }, avisos: undefined,
  help: { open: false, sent: null, errors: {}, form: { modelo: 'Reportar um problema', texto: '', email: '', nome: '' }, topic: null },
};

// ======================= navegação =======================
$('#nav').addEventListener('click', e => { const b = e.target.closest('button'); if (b) go(b.dataset.page); });
$('#home').addEventListener('click', () => { resetMap(); go('mapa'); });
$('#lang').addEventListener('click', e => { const b = e.target.closest('button'); if (!b) return; S.lang = b.dataset.lang; document.documentElement.lang = S.lang === 'en' ? 'en' : 'pt-PT'; window.GTi18n && GTi18n.set(S.lang); renderAll(); });
function go(p) { S.page = p; renderAll(); window.scrollTo(0, 0); ['#pageapp', '#side'].forEach(s => { const el = $(s); if (el) el.scrollTop = 0; }); }
function resetMap() { Object.assign(S, { view: 'pentagon', region: null, regionData: null, mode: 'regiao', stop: null, vehOn: false, veh: null, selRoute: null }); S.themes = { paragens: false, carregadores: false, estacionamento: false }; $('#stage').classList.add('pentagon'); $('#stage').classList.remove('zooming'); $('#pent').style.transform = ''; fitPentagon(); pentBackground(); }

const T = {
  pt: { mapa: 'Mapa', fontes: 'Fontes de dados', fornecimentos: 'Fornecimentos', ajuda: 'Ajuda' },
  en: { mapa: 'Map', fontes: 'Data sources', fornecimentos: 'Supplies', ajuda: 'Help' },
};
function renderAll() {
  document.querySelectorAll('#nav button').forEach(b => { b.setAttribute('aria-pressed', b.dataset.page === S.page); (b.querySelector('.navtxt') || b).textContent = T[S.lang][b.dataset.page]; });
  document.querySelectorAll('#lang button').forEach(b => b.setAttribute('aria-pressed', b.dataset.lang === S.lang));
  const isMap = S.page === 'mapa';
  document.body.classList.toggle('nomap', !isMap); $('#mapapp').style.display = isMap ? '' : 'none'; $('#pageapp').style.display = isMap ? 'none' : '';
  if (isMap) { renderMapPage(); fitPentagon(); } else ({ fontes: renderFontes, fornecimentos: renderFornecimentos, ajuda: renderAjuda })[S.page]();
}
