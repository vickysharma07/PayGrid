/*
 * PayGrid checkout SDK (sandbox). Opens the hosted checkout in an iframe, so account details are
 * typed on PayGrid's origin only. Needs a publishable key and a server-created session; never a secret key.
 * The result callback is a UI hint, NOT proof of payment: verify on your server.
 */
(function (global) {
  'use strict';
  var script = global.document && global.document.currentScript;
  var defaultUrl = script ? new URL(script.src).origin : 'http://localhost:5173';

  function PayGrid(options) {
    if (!options || !/^pg_test_pk_/.test(options.key || '')) throw new Error('PayGrid: a test publishable key is required');
    if (!/^cs_pay_/.test(options.paymentSessionId || '')) throw new Error('PayGrid: paymentSessionId is required');
    this.options = options;
  }

  PayGrid.prototype.open = function () {
    var o = this.options;
    var base = new URL(o.checkoutUrl || defaultUrl).origin;
    var overlay = document.createElement('div');
    overlay.setAttribute('role', 'dialog');
    overlay.setAttribute('aria-modal', 'true');
    overlay.setAttribute('aria-label', 'PayGrid test checkout');
    overlay.style.cssText = 'position:fixed;inset:0;background:rgba(15,23,42,.6);z-index:99999;display:flex;align-items:center;justify-content:center;padding:16px';
    var box = document.createElement('div');
    box.style.cssText = 'background:#fff;border-radius:16px;width:100%;max-width:420px;overflow:hidden';
    var close = document.createElement('button');
    close.type = 'button';
    close.textContent = 'Close ✕';
    close.style.cssText = 'display:block;margin-left:auto;border:0;background:none;padding:12px 16px;cursor:pointer';
    var frame = document.createElement('iframe');
    frame.title = 'PayGrid checkout';
    frame.style.cssText = 'border:0;width:100%;height:520px;max-height:80vh';
    frame.src = base + '/#/checkout/' + encodeURIComponent(o.paymentSessionId) + '?origin=' + encodeURIComponent(global.location.origin);

    function dismiss() {
      global.removeEventListener('message', onMessage);
      overlay.remove();
      if (o.onClose) o.onClose();
    }
    function onMessage(event) {
      if (event.origin !== base || event.source !== frame.contentWindow) return;
      if (event.data && event.data.type === 'paygrid:result' && o.onResult) o.onResult(event.data);
      if (event.data && event.data.type === 'paygrid:done') dismiss();
    }
    close.onclick = dismiss;
    global.addEventListener('message', onMessage);
    box.appendChild(close);
    box.appendChild(frame);
    overlay.appendChild(box);
    document.body.appendChild(overlay);
    close.focus();
    return { close: dismiss };
  };

  global.PayGrid = PayGrid;
})(window);
