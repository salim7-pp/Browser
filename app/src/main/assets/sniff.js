(function () {
  var out = [], seen = {};
  var re = /\.(mp4|webm|mkv|mov|m4v|3gp|flv|avi|ogv|m3u8|mpd)([?#]|$)/i;
  function abs(u) { try { return new URL(u, location.href).href; } catch (e) { return u; } }
  function add(u, extra) {
    if (!u || seen[u] || u.indexOf('data:') === 0) return;
    seen[u] = 1;
    var o = { url: u };
    for (var k in extra) o[k] = extra[k];
    out.push(o);
  }
  document.querySelectorAll('video').forEach(function (v) {
    var info = {
      w: v.videoWidth || 0, h: v.videoHeight || 0,
      dur: isFinite(v.duration) ? Math.round(v.duration) : 0,
      blob: false
    };
    var s = v.currentSrc || v.src;
    if (s) {
      if (s.indexOf('blob:') === 0) { info.blob = true; add(s, info); }
      else add(abs(s), info);
    }
    v.querySelectorAll('source[src]').forEach(function (x) { add(abs(x.getAttribute('src')), info); });
  });
  document.querySelectorAll('a[href]').forEach(function (a) { if (re.test(a.href)) add(a.href, {}); });
  document.querySelectorAll('meta[property^="og:video"]').forEach(function (m) {
    if (m.content && /^https?:|^\//.test(m.content)) add(abs(m.content), {});
  });
  try {
    performance.getEntriesByType('resource').forEach(function (e) { if (re.test(e.name)) add(e.name, {}); });
  } catch (e) {}
  return JSON.stringify(out.slice(0, 150));
})();
