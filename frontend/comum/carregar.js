/* GeoTransit · Ecrã de carregamento (comum/carregar.css). Parte da interface (ver scripts/LEIA-ME.md).
   - Ao abrir a app: está à vista desde o primeiro instante (está no index.html) e sai quando a app está pronta (GTCarregar.pronto, no arranque.js).
   - Depois: um pedido ao servidor que demore mais de 400 ms mostra-o por cima de tudo, até a resposta chegar (GTCarregar.durante). */
(function () {
  const el = document.getElementById('carregar'); if (!el) { window.GTCarregar = { pronto() {}, durante: p => p }; return; }
  let n = 0, t = null, inicio = true;
  const esconder = () => { el.classList.add('sai'); setTimeout(() => { if (n) { el.classList.remove('sai'); return; } el.hidden = true; el.classList.remove('sai', 'sobre'); }, 400); };
  window.GTCarregar = {
    pronto() {   // fica pelo menos o tempo de uma volta das linhas (~1,4 s desde que a página começou a abrir)
      setTimeout(() => { inicio = false; if (!n) esconder(); }, Math.max(0, 1400 - performance.now()));
    },
    async durante(p) {
      n++;
      if (!inicio && !t) t = setTimeout(() => { if (n) { el.classList.add('sobre'); el.classList.remove('sai'); el.hidden = false; } }, 400);
      try { return await p; }
      finally { if (--n === 0) { clearTimeout(t); t = null; if (!inicio && !el.hidden) esconder(); } }
    },
  };
})();
