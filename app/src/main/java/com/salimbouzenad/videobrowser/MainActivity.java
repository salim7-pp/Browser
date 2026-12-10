package com.salimbouzenad.videobrowser;

/*
 * متصفح سليم — محمّل الفيديو
 * Salim Bouzenad — Développeur de programmes
 */

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    static final String HOME = "https://www.google.com";
    static final String FOLDER = "SalimBrowser";
    static final Pattern MEDIA = Pattern.compile(
            "(?i)^https?://.*\\.(mp4|webm|mkv|mov|m4v|3gp|flv|avi|ogv|m3u8|mpd)([?#/&].*)?$");
    /** ملفات ليست فيديو أو أجزاء بث لا فائدة منها */
    static final Pattern SKIP = Pattern.compile(
            "(?i)^[^?#]*\\.(ts|m4s|aac|m4a|mp3|jpg|jpeg|png|gif|webp|svg|ico|js|css|woff2?|ttf|json|html?)([?#].*)?$");

    WebView ui, web;
    FrameLayout root, fullHolder, webHolder;
    final java.util.List<WebView> tabs = new java.util.ArrayList<>();
    int cur = -1;
    LinearLayout column;
    View customView;
    WebChromeClient.CustomViewCallback customCb;
    ValueCallback<Uri[]> fileCb;
    volatile String pageUrl = "";
    volatile String userAgent = "";
    String sniffJs = "", hookJs = "", ytJs = "";
    static String VERSION_NAME = "1.0";
    static int VERSION_CODE = 1;
    static int APP_BUILD = 0;   // رقم النسخة الداخلي (من version.txt) لفحص التحديثات
    volatile boolean adBlock = true;
    final Set<String> checked = Collections.synchronizedSet(new HashSet<String>());
    int barPx;
    boolean expanded;
    final Set<String> probed = Collections.synchronizedSet(new HashSet<String>());
    final Map<String, HlsJob> jobs = new ConcurrentHashMap<>();
    int jobCounter = 0;

    /** نص JSON يُمرَّر كما هو إلى جافاسكربت */
    static final class Raw {
        final String s;
        Raw(String s) { this.s = s; }
    }

    // ───────────────────────── دورة الحياة ─────────────────────────

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xff0f172a);
        barPx = dp(60);
        sniffJs = readAsset("sniff.js");
        hookJs = readAsset("hook.js");
        ytJs = readAsset("yt.js");
        try { APP_BUILD = Integer.parseInt(readAsset("version.txt").trim()); } catch (Exception ignored) {}
        adBlock = getSharedPreferences("salim", MODE_PRIVATE).getBoolean("adblock", true);
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            VERSION_NAME = pi.versionName;
            VERSION_CODE = pi.versionCode;
        } catch (Exception ignored) {}

        root = new FrameLayout(this);
        root.setFitsSystemWindows(true);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        // شريط التحكم (واجهة HTML)
        ui = new WebView(this);
        ui.setBackgroundColor(0xff0f172a);
        WebSettings us = ui.getSettings();
        us.setJavaScriptEnabled(true);
        us.setDomStorageEnabled(true);
        ui.addJavascriptInterface(new Bridge(), "App");
        ui.setWebViewClient(new WebViewClient());
        ui.loadUrl("file:///android_asset/ui.html");
        column.addView(ui, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barPx));

        // حاوية التبويبات
        webHolder = new FrameLayout(this);
        column.addView(webHolder, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // حاوية ملء الشاشة للفيديو
        fullHolder = new FrameLayout(this);
        fullHolder.setBackgroundColor(0xff000000);
        fullHolder.setVisibility(View.GONE);
        root.addView(fullHolder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);

        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }

        String start = urlFromIntent(getIntent());
        addTab(start != null ? start : HOME);

        // فحص التحديثات بصمت عند بدء التشغيل
        web.postDelayed(() -> Updater.check(this, false), 4000);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String u = urlFromIntent(intent);
        if (u != null) web.loadUrl(u);
    }

    String urlFromIntent(Intent i) {
        if (i == null) return null;
        if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) return i.getData().toString();
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            String t = i.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null) {
                java.util.regex.Matcher m = Pattern.compile("https?://\\S+").matcher(t);
                if (m.find()) return m.group();
                return normalize(t);
            }
        }
        return null;
    }

    @Override
    protected void onResume() { super.onResume(); web.onResume(); }

    @Override
    protected void onPause() { super.onPause(); web.onPause(); }

    @Override
    protected void onDestroy() {
        for (HlsJob j : jobs.values()) j.cancelled = true;
        for (WebView w : tabs) w.destroy();
        ui.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            hideCustomView();
        } else if (expanded) {
            setExpanded(false);
            js("collapse");
        } else if (web.canGoBack()) {
            web.goBack();
        } else if (tabs.size() > 1) {
            closeTab(cur);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 77 && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            fileCb = null;
        }
    }

    // ───────────────────────── أدوات ─────────────────────────

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            return new String(readAll(in), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    void toast(final String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
    }

    /** استدعاء دالة في واجهة HTML */
    void js(String fn, Object... args) {
        StringBuilder sb = new StringBuilder("try{").append(fn).append('(');
        for (int i = 0; i < args.length; i++) {
            if (i > 0) sb.append(',');
            Object a = args[i];
            if (a == null) sb.append("null");
            else if (a instanceof Raw) sb.append(((Raw) a).s);
            else if (a instanceof Number || a instanceof Boolean) sb.append(a);
            else sb.append(JSONObject.quote(a.toString()));
        }
        sb.append(")}catch(e){console.log(e)}");
        final String code = sb.toString();
        runOnUiThread(() -> { if (ui != null) ui.evaluateJavascript(code, null); });
    }

    String normalize(String s) {
        s = s == null ? "" : s.trim();
        if (s.isEmpty()) return HOME;
        if (s.matches("(?i)^[a-z][a-z0-9+.-]*://.*") || s.startsWith("about:")) return s;
        if (!s.contains(" ") && s.contains(".")) return "https://" + s;
        try {
            return "https://www.google.com/search?q=" + URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return HOME;
        }
    }

    // ───────────────────────── التبويبات (النوافذ) ─────────────────────────

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    WebView newWeb() {
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        if (userAgent.isEmpty()) userAgent = s.getUserAgentString();
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        w.addJavascriptInterface(new Sniff(), "SalimSniff");
        w.setWebViewClient(new BrowserClient());
        w.setWebChromeClient(new ChromeClient());
        w.setDownloadListener((url, ua, cd, mime, len) ->
                startDownload(url, URLUtil.guessFileName(url, cd, mime), mime));
        return w;
    }

    void addTab(String url) {
        WebView w = newWeb();
        tabs.add(w);
        webHolder.addView(w, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        selectTab(tabs.size() - 1);
        w.loadUrl(url == null || url.isEmpty() ? HOME : normalize(url));
    }

    void selectTab(int i) {
        if (i < 0 || i >= tabs.size()) return;
        cur = i;
        web = tabs.get(i);
        for (int k = 0; k < tabs.size(); k++) {
            tabs.get(k).setVisibility(k == i ? View.VISIBLE : View.GONE);
        }
        pageUrl = web.getUrl() == null ? "" : web.getUrl();
        probed.clear();
        checked.clear();
        js("onPage", pageUrl, web.getTitle() == null ? "" : web.getTitle(), false);
        js("onNav", web.canGoBack(), web.canGoForward());
        js("onTabs", tabs.size(), cur);
        scan();
    }

    void closeTab(int i) {
        if (i < 0 || i >= tabs.size()) return;
        WebView w = tabs.remove(i);
        webHolder.removeView(w);
        w.destroy();
        if (tabs.isEmpty()) { addTab(HOME); return; }
        selectTab(Math.min(i, tabs.size() - 1));
    }

    void setExpanded(boolean on) {
        expanded = on;
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) ui.getLayoutParams();
        lp.height = on ? Math.max(barPx, (int) (root.getHeight() * 0.75f)) : barPx;
        ui.setLayoutParams(lp);
    }

    /** فتح اتصال يحمل نفس هوية المتصفح (الكوكيز + المرجع) */
    HttpURLConnection open(String url, String method) throws java.io.IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", userAgent);
        String ref = pageUrl;
        if (ref != null && ref.startsWith("http")) c.setRequestProperty("Referer", ref);
        String ck = CookieManager.getInstance().getCookie(url);
        if (ck != null) c.setRequestProperty("Cookie", ck);
        return c;
    }

    byte[] fetch(String url) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpURLConnection c = null;
            try {
                c = open(url, "GET");
                int code = c.getResponseCode();
                if (code >= 400) throw new java.io.IOException("HTTP " + code);
                try (InputStream in = c.getInputStream()) { return readAll(in); }
            } catch (Exception e) {
                last = e;
                Thread.sleep(800L * (attempt + 1));
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw last;
    }

    // ───────────────────────── اكتشاف الفيديو ─────────────────────────

    /** طلب بدون امتداد واضح: نتحقق من نوعه الحقيقي من الخادم */
    void check(final String url) {
        if (!checked.add(url)) return;
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = open(url, "GET");
                c.setRequestProperty("Range", "bytes=0-0");
                c.getResponseCode();
                String t = c.getContentType();
                t = t == null ? "" : t.toLowerCase();
                boolean video = t.startsWith("video/") && !t.contains("mp2t") && !t.contains("iso.segment");
                boolean stream = t.contains("mpegurl") || t.contains("dash+xml");
                if (video || stream) {
                    c.disconnect();
                    c = null;
                    found(url, t);
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
        }).start();
    }

    void found(final String url) { found(url, null); }

    void found(final String url, String type) {
        js("onMedia", url);
        if (type != null) js("onMediaInfo", url, type, -1);
        if (!probed.add(url)) return;
        String low = url.toLowerCase();
        if (low.contains(".m3u8") || low.contains(".mpd")) return;
        new Thread(() -> probe(url)).start();
    }

    /** معرفة حجم ونوع الملف */
    void probe(String url) {
        HttpURLConnection c = null;
        try {
            c = open(url, "GET");
            c.setRequestProperty("Range", "bytes=0-0");
            c.getResponseCode();
            String type = c.getContentType();
            long size = -1;
            String cr = c.getHeaderField("Content-Range");
            if (cr != null && cr.contains("/")) {
                try { size = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); } catch (Exception ignored) {}
            }
            if (size < 0) {
                String cl = c.getHeaderField("Content-Length");
                if (cl != null) try { size = Long.parseLong(cl.trim()); } catch (Exception ignored) {}
                if (size <= 1) size = -1;
            }
            js("onMediaInfo", url, type == null ? "" : type, size);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
    }

    void scan() {
        runOnUiThread(() -> web.evaluateJavascript(sniffJs, value -> {
            if (value != null && value.startsWith("\"")) js("onScan", new Raw(value));
        }));
    }

    // ───────────────────────── التحميل ─────────────────────────

    void startDownload(String url, String name, String mime) {
        try {
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                toast("هذا الفيديو محمي ولا يمكن تحميله مباشرة");
                return;
            }
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            String ck = CookieManager.getInstance().getCookie(url);
            if (ck != null) r.addRequestHeader("Cookie", ck);
            r.addRequestHeader("User-Agent", userAgent);
            if (pageUrl.startsWith("http")) r.addRequestHeader("Referer", pageUrl);
            if (mime != null && !mime.isEmpty()) r.setMimeType(mime);
            name = safeName(name);
            r.setTitle(name);
            r.setDescription(getString(R.string.app_name));
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, FOLDER + "/" + name);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(r);
            toast("⬇️ بدأ التحميل: " + name);
            js("onDirect", name);
        } catch (Exception e) {
            toast("تعذّر التحميل: " + e.getMessage());
        }
    }

    static String safeName(String n) {
        if (n == null || n.trim().isEmpty()) n = "video.mp4";
        n = n.replaceAll("[\\\\/:*?\"<>|\\n\\r\\t]+", " ").replaceAll("\\s+", " ").trim();
        if (n.length() > 120) n = n.substring(0, 120);
        return n;
    }

    void hlsInfo(String url) {
        try {
            String text = new String(fetch(url), "UTF-8");
            JSONArray arr = new JSONArray();
            if (text.contains("#EXT-X-STREAM-INF")) {
                String[] lines = text.split("\\r?\\n");
                for (int i = 0; i < lines.length; i++) {
                    String l = lines[i].trim();
                    if (!l.startsWith("#EXT-X-STREAM-INF")) continue;
                    Map<String, String> a = HlsJob.attrs(l.substring(l.indexOf(':') + 1));
                    for (int j = i + 1; j < lines.length; j++) {
                        String n = lines[j].trim();
                        if (n.isEmpty() || n.startsWith("#")) continue;
                        JSONObject o = new JSONObject();
                        o.put("url", new URL(new URL(url), n).toString());
                        long bw = 0;
                        try { bw = Long.parseLong(a.containsKey("BANDWIDTH") ? a.get("BANDWIDTH") : "0"); } catch (Exception ignored) {}
                        o.put("bw", bw);
                        o.put("res", a.containsKey("RESOLUTION") ? a.get("RESOLUTION") : "");
                        arr.put(o);
                        i = j;
                        break;
                    }
                }
            }
            js("onHlsInfo", url, new Raw(arr.toString()), "");
        } catch (Exception e) {
            js("onHlsInfo", url, new Raw("null"), String.valueOf(e.getMessage()));
        }
    }

    // ───────────────────────── ملء الشاشة ─────────────────────────

    void hideCustomView() {
        if (customView == null) return;
        fullHolder.removeView(customView);
        fullHolder.setVisibility(View.GONE);
        customView = null;
        if (customCb != null) customCb.onCustomViewHidden();
        customCb = null;
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        // إعادة ضبط التخطيط حتى يملأ المتصفح العرض كاملاً دون إزاحة
        root.requestLayout();
        web.requestLayout();
        web.postDelayed(() -> { web.requestLayout(); web.invalidate(); }, 150);
    }

    // ───────────────────────── عملاء WebView ─────────────────────────

    class BrowserClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            String u = req.getUrl().toString();
            if (!u.startsWith("http") || u.contains("googlevideo.com")) return null;
            // حجب الإعلانات والمتتبّعات
            if (adBlock && !req.isForMainFrame()) {
                String host = req.getUrl().getHost();
                if (AdBlocker.isAd(host)) {
                    js("onAdBlocked", AdBlocker.BLOCKED.get());
                    return AdBlocker.blank();
                }
            }
            if (MEDIA.matcher(u).matches()) {
                found(u);
            } else if (!req.isForMainFrame() && !SKIP.matcher(u).matches()) {
                // مشغّل الفيديو يطلب الملف بترويسة Range — نتحقق من نوعه
                Map<String, String> h = req.getRequestHeaders();
                if (h != null) {
                    for (String k : h.keySet()) {
                        if ("range".equalsIgnoreCase(k)) { check(u); break; }
                    }
                }
            }
            return null;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            view.evaluateJavascript(hookJs, null);
            if (adBlock && url != null && url.contains("youtube.com")) view.evaluateJavascript(ytJs, null);
            if (view != web) return;
            pageUrl = url;
            js("onPage", url, "", true);
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            if (view == web) js("onNav", view.canGoBack(), view.canGoForward());
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            view.evaluateJavascript(hookJs, null);
            if (adBlock && url != null && url.contains("youtube.com")) view.evaluateJavascript(ytJs, null);
            if (view != web) return;
            js("onNav", view.canGoBack(), view.canGoForward());
            pageUrl = url;
            js("onPage", url, view.getTitle(), false);
            js("onTabs", tabs.size(), cur);
            scan();
            view.postDelayed(MainActivity.this::scan, 4000);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            Uri uri = req.getUrl();
            String sch = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if (sch.equals("http") || sch.equals("https") || sch.equals("about")
                    || sch.equals("data") || sch.equals("blob") || sch.equals("javascript")) {
                return false;
            }
            try {
                Intent it;
                if (sch.equals("intent")) {
                    it = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME);
                    try {
                        startActivity(it);
                    } catch (Exception e) {
                        String fb = it.getStringExtra("browser_fallback_url");
                        if (fb != null) view.loadUrl(fb);
                    }
                } else {
                    it = new Intent(Intent.ACTION_VIEW, uri);
                    startActivity(it);
                }
            } catch (Exception ignored) {}
            return true;
        }
    }

    class ChromeClient extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int p) { if (view == web) js("onProgress", p); }

        @Override
        public void onReceivedTitle(WebView view, String title) { if (view == web) js("onTitle", title); }

        @Override
        public void onShowCustomView(View view, CustomViewCallback cb) {
            if (customView != null) { cb.onCustomViewHidden(); return; }
            customView = view;
            customCb = cb;
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.gravity = android.view.Gravity.CENTER;
            fullHolder.addView(view, lp);
            fullHolder.setVisibility(View.VISIBLE);
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            // تدوير تلقائي إلى الوضع الأفقي ليملأ الفيديو الشاشة
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }

        @Override
        public void onHideCustomView() { hideCustomView(); }

        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
            if (fileCb != null) fileCb.onReceiveValue(null);
            fileCb = cb;
            try {
                startActivityForResult(params.createIntent(), 77);
                return true;
            } catch (Exception e) {
                fileCb = null;
                return false;
            }
        }
    }

    /** يُتاح للصفحات: الإبلاغ عن روابط فيديو/بث فقط */
    class Sniff {
        @JavascriptInterface
        public void report(String url, String type) {
            if (url == null || !url.startsWith("http") || url.length() > 4000) return;
            if (url.contains("googlevideo.com")) return;
            String t = type == null ? "" : type.toLowerCase();
            if (MEDIA.matcher(url).matches()) found(url);
            else if (t.contains("mpegurl") || t.contains("dash+xml")) found(url, t);
            else if (t.equals("element")) check(url);
        }
    }

    // ───────────────────────── الجسر مع واجهة HTML ─────────────────────────

    class Bridge {
        @JavascriptInterface public void go(final String s) { runOnUiThread(() -> web.loadUrl(normalize(s))); }
        @JavascriptInterface public void back() { runOnUiThread(() -> { if (web.canGoBack()) web.goBack(); }); }
        @JavascriptInterface public void forward() { runOnUiThread(() -> { if (web.canGoForward()) web.goForward(); }); }
        @JavascriptInterface public void reload() { runOnUiThread(() -> web.reload()); }
        @JavascriptInterface public void stop() { runOnUiThread(() -> web.stopLoading()); }
        @JavascriptInterface public void home() { runOnUiThread(() -> web.loadUrl(HOME)); }
        @JavascriptInterface public void expand(final boolean on) { runOnUiThread(() -> setExpanded(on)); }
        @JavascriptInterface public void scan() { MainActivity.this.scan(); }

        @JavascriptInterface public void newTab() { runOnUiThread(() -> addTab(HOME)); }
        @JavascriptInterface public void switchTab(final int i) { runOnUiThread(() -> selectTab(i)); }
        @JavascriptInterface public void closeTab(final int i) { runOnUiThread(() -> closeTab(i)); }
        @JavascriptInterface public int tabCount() { return tabs.size(); }
        @JavascriptInterface public int tabCurrent() { return cur; }
        @JavascriptInterface
        public String tabTitle(int i) {
            if (i < 0 || i >= tabs.size()) return "";
            WebView w = tabs.get(i);
            String t = w.getTitle();
            if (t == null || t.isEmpty()) t = w.getUrl();
            return t == null ? "تبويب" : t;
        }

        @JavascriptInterface public boolean adBlockOn() { return adBlock; }
        @JavascriptInterface public int adBlockCount() { return AdBlocker.BLOCKED.get(); }

        @JavascriptInterface
        public void setAdBlock(boolean on) {
            adBlock = on;
            getSharedPreferences("salim", MODE_PRIVATE).edit().putBoolean("adblock", on).apply();
            toast(on ? "✅ حجب الإعلانات مُفعّل" : "حجب الإعلانات متوقّف");
            runOnUiThread(() -> web.reload());
        }

        @JavascriptInterface public String appVersion() { return VERSION_NAME + " (" + APP_BUILD + ")"; }
        @JavascriptInterface public void checkUpdate(final boolean manual) { Updater.check(MainActivity.this, manual); }
        @JavascriptInterface public void installUpdate(final String url) { Updater.download(MainActivity.this, url); }

        @JavascriptInterface
        public void download(final String url, final String name) {
            runOnUiThread(() -> startDownload(url, name, null));
        }

        @JavascriptInterface
        public void hlsInfo(final String url) { new Thread(() -> MainActivity.this.hlsInfo(url)).start(); }

        @JavascriptInterface
        public String hls(String url, String name) {
            String id = "j" + (++jobCounter);
            HlsJob job = new HlsJob(MainActivity.this, id, url, safeName(name));
            jobs.put(id, job);
            new Thread(job).start();
            return id;
        }

        @JavascriptInterface
        public void cancel(String id) {
            HlsJob j = jobs.get(id);
            if (j != null) j.cancelled = true;
        }

        @JavascriptInterface
        public void copy(final String text) {
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("url", text));
                Toast.makeText(MainActivity.this, "📋 تم نسخ الرابط", Toast.LENGTH_SHORT).show();
            });
        }

        @JavascriptInterface
        public void openWith(final String url) {
            runOnUiThread(() -> {
                try {
                    Intent it = new Intent(Intent.ACTION_VIEW);
                    it.setDataAndType(Uri.parse(url), "video/*");
                    startActivity(Intent.createChooser(it, "فتح الفيديو بواسطة"));
                } catch (Exception e) {
                    toast("لا يوجد تطبيق لفتح الفيديو");
                }
            });
        }

        @JavascriptInterface
        public void share(final String text) {
            runOnUiThread(() -> {
                Intent it = new Intent(Intent.ACTION_SEND);
                it.setType("text/plain");
                it.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(it, "مشاركة"));
            });
        }

        @JavascriptInterface
        public void openDownloads() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
                } catch (Exception e) {
                    toast("الملفات في: Download/" + FOLDER);
                }
            });
        }

        @JavascriptInterface public void toast(String t) { MainActivity.this.toast(t); }
    }
}
