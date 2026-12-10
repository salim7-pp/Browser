(function () {
  if (window.__salimYt) return;
  window.__salimYt = 1;
  function skip() {
    try {
      // زر «تخطّي الإعلان»
      var b = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, button[class*="skip"]');
      if (b) b.click();
      // إعلان يُشغَّل حالياً: اقفز إلى نهايته
      var ad = document.querySelector('.ad-showing, .ad-interrupting');
      if (ad) {
        var v = document.querySelector('video');
        if (v && v.duration && isFinite(v.duration)) { v.currentTime = v.duration; v.muted = true; }
      }
      // إخفاء لافتات وإعلانات الصفحة
      ['.ytp-ad-overlay-container', '.ytp-ad-image-overlay', '.ytp-ad-overlay-slot',
       'ytd-display-ad-renderer', 'ytd-ad-slot-renderer', '#player-ads', '.ytd-companion-slot-renderer',
       'ytd-in-feed-ad-layout-renderer', 'ytd-promoted-video-renderer'].forEach(function (s) {
        document.querySelectorAll(s).forEach(function (e) { e.style.display = 'none'; });
      });
      var close = document.querySelector('.ytp-ad-overlay-close-button');
      if (close) close.click();
    } catch (e) {}
  }
  setInterval(skip, 500);
})();
