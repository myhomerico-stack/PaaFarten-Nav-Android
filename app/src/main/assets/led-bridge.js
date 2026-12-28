(function () {
  'use strict';
  if (!window.PaaFartenLed || window.__PF_LED_BRIDGE) return;
  window.__PF_LED_BRIDGE = true;
  function post(payload) {
    try { window.PaaFartenLed.postMessage(JSON.stringify(payload)); } catch (_) {}
  }
  function state() {
    try {
      const first = (document.querySelector('.nav-header span')?.textContent || '').trim().split(/\s+/u)[0];
      if (!first || typeof workday === 'undefined' || typeof selectedBus === 'undefined') return;
      const bus = String(selectedBus?.bus_reg || workday?.bus_reg || '').trim();
      const status = workday?.status || '';
      post({action: 'state', firstName: first, bus, status, day: String(workday?.id || ''),
            driver: String(window.PF_DRIVER_ID || '')});
    } catch (_) {}
  }
  function install() {
    const header = document.querySelector('.nav-header');
    if (!header || document.getElementById('pfLedSettings')) return;
    const b = document.createElement('button');
    b.type = 'button'; b.id = 'pfLedSettings'; b.textContent = 'LED';
    b.setAttribute('aria-label', 'Indstil LED-display');
    b.style.cssText = 'flex:0 0 auto;padding:5px 9px;font-size:12px;min-height:30px;border:1px solid #738398;border-radius:8px;background:#172b44;color:white;';
    b.addEventListener('click', () => { state(); post({action:'settings'}); });
    header.insertBefore(b, header.lastElementChild);
  }
  function tick() { install(); state(); }
  setInterval(tick, 2000);
  document.addEventListener('visibilitychange', () => { if (!document.hidden) tick(); });
  tick();
})();
