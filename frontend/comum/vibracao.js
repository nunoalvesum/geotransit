/* GeoTransit · Vibração curta ao tocar nos botões importantes (os que têm data-haptic).
   - Android: navigator.vibrate(20).
   - iPhone (iOS 18+): as páginas não podem vibrar, mas o interruptor nativo <input type="checkbox" switch> dá um toque
     háptico quando a pessoa lhe toca. Por isso cada botão ganha, AO LADO (nunca dentro: o WebKit ignora um label dentro
     de um botão), um switch invisível e um <label> por cima do botão. O toque no label muda o switch (vibra) e só depois,
     com setTimeout, carrega no botão: se o clique fosse imediato e a interface mudasse, o switch desaparecia antes de vibrar.
   Os separadores redesenham o HTML a cada passo; um MutationObserver envolve os botões novos. */
(function () {
  let n = 0;
  function envolver(botao) {
    if (botao.dataset.hapticPronto || botao.closest('.haptic')) return;
    botao.dataset.hapticPronto = '1';
    const id = 'gt-haptic-' + (++n);
    const caixa = document.createElement('span');
    caixa.className = 'haptic';
    botao.replaceWith(caixa);
    caixa.appendChild(botao);
    const sw = document.createElement('input');
    sw.type = 'checkbox'; sw.setAttribute('switch', ''); sw.id = id; sw.tabIndex = -1; sw.setAttribute('aria-hidden', 'true');
    sw.className = 'haptic-sw';
    const lb = document.createElement('label');
    lb.htmlFor = id; lb.setAttribute('aria-hidden', 'true'); lb.className = 'haptic-lb';
    lb.addEventListener('click', () => {
      if (botao.disabled) return;
      try { navigator.vibrate && navigator.vibrate(20); } catch {}
      setTimeout(() => { if (!botao.disabled && botao.isConnected) botao.click(); }, 0);
    });
    caixa.append(sw, lb);
  }
  const varrer = raiz => (raiz.querySelectorAll ? raiz.querySelectorAll('button[data-haptic]') : []).forEach(envolver);
  new MutationObserver(ms => ms.forEach(m => m.addedNodes.forEach(nd => { if (nd.nodeType === 1) { if (nd.matches('button[data-haptic]')) envolver(nd); else varrer(nd); } })))
    .observe(document.body, { childList: true, subtree: true });
  varrer(document);
})();
