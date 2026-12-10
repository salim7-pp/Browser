(function () {
  if (window.__salimHook || typeof SalimSniff === 'undefined') return;
  window.__salimHook = 1;
  var EXT = /\.(mp4|webm|mkv|mov|m4v|m3u8|mpd)([?#/&]|$)/i;
  var TYPE = /(mpegurl|dash\+xml)/i;
  function rep(u, t) {
    try {
      if (!u || !/^https?:/.test(u)) return;
      t = t || '';
      if (EXT.test(u) || TYPE.test(t)) SalimSniff.report(String(u), String(t));
    } catch (e) {}
  }
  // مراقبة fetch
  var of = window.fetch;
  if (of) {
    window.fetch = function () {
      return of.apply(this, arguments).then(function (r) {
        try { rep(r.url, r.headers.get('content-type')); } catch (e) {}
        return r;
      });
    };
  }
  // مراقبة XMLHttpRequest
  var P = XMLHttpRequest.prototype, oo = P.open, os = P.send;
  P.open = function (m, u) { this.__u = u; return oo.apply(this, arguments); };
  P.send = function () {
    var x = this;
    x.addEventListener('readystatechange', function () {
      try {
        if (x.readyState === 2) rep(x.responseURL || x.__u, x.getResponseHeader('content-type'));
        if (x.readyState === 4 && (x.responseType === '' || x.responseType === 'text')) {
          var s = x.responseText;
          if (s && s.slice(0, 7) === '#EXTM3U') SalimSniff.report(String(x.responseURL || x.__u), 'application/x-mpegurl');
        }
      } catch (e) {}
    });
    return os.apply(this, arguments);
  };
  // مراقبة تغيّر مصدر عناصر الفيديو
  setInterval(function () {
    try {
      document.querySelectorAll('video').forEach(function (v) {
        var s = v.currentSrc || v.src;
        if (s && s !== v.__salimSeen && s.indexOf('blob:') !== 0) { v.__salimSeen = s; if (/^https?:/.test(s)) SalimSniff.report(String(s), 'element'); }
      });
    } catch (e) {}
  }, 2000);
})();
