/* GeoTransit · aviso de versão nova.
   A app instalada (PWA) pode ficar dias aberta em segundo plano e continuar com a versão antiga.
   Quando volta ao ecrã (e de 5 em 5 minutos), compara a versão deste ficheiro (?v= no index.html)
   com a que o servidor está a servir; se mudou, mostra «Há uma versão nova» com o botão Atualizar. */
(function () {
  const meu = document.currentScript && document.currentScript.src;
  const atual = meu && (meu.match(/[?&]v=(\d+)/) || [])[1];
  let ultima = 0, mostrado = false;

  async function verificar() {
    if (!atual || mostrado || Date.now() - ultima < 60000 || !navigator.onLine) return;
    ultima = Date.now();
    try {
      const r = await fetch('/?versao=' + Date.now(), { cache: 'no-store' });
      if (!r.ok) return;
      const nova = ((await r.text()).match(/atualizacao\.js\?v=(\d+)/) || [])[1];   // «A abrir o GeoTransit» não tem versão: não avisa
      if (nova && nova !== atual) mostrar();
    } catch (e) { /* sem rede: tenta outra vez mais tarde */ }
  }

  function mostrar() {
    mostrado = true;
    const d = document.createElement('div');
    d.className = 'novaversao'; d.setAttribute('role', 'status');
    d.innerHTML = '<span>Há uma versão nova.</span><button type="button" data-haptic>Atualizar</button>';
    d.querySelector('button').onclick = async e => {
      e.target.disabled = true; e.target.textContent = 'A atualizar…';
      try { const reg = navigator.serviceWorker && await navigator.serviceWorker.getRegistration(); if (reg) await reg.update(); } catch (x) {}
      location.reload();
    };
    document.body.appendChild(d);
  }

  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') verificar(); });
  addEventListener('focus', verificar);
  addEventListener('online', verificar);
  setInterval(verificar, 5 * 60000);
  window.GTAtualizacao = { verificar: () => { ultima = 0; return verificar(); } };
})();
