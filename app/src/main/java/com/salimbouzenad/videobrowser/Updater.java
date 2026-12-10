package com.salimbouzenad.videobrowser;

/*
 * تحديث تلقائي: يقرأ آخر إصدار من GitHub Releases ويثبّت ملف APK الجديد.
 * Salim Bouzenad — Développeur de programmes
 */

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public final class Updater {

    // مستودع البناء على GitHub
    static final String REPO = "salim7-pp/Browser";
    static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";

    private Updater() {}

    /** استخراج رقم البناء من الوسم build-N */
    static int tagNumber(String tag) {
        if (tag == null) return -1;
        StringBuilder d = new StringBuilder();
        for (int i = 0; i < tag.length(); i++) {
            char c = tag.charAt(i);
            if (c >= '0' && c <= '9') d.append(c);
        }
        try { return d.length() > 0 ? Integer.parseInt(d.toString()) : -1; } catch (Exception e) { return -1; }
    }

    public static void check(final MainActivity act, final boolean manual) {
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(API).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "SalimBrowser");
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                if (c.getResponseCode() != 200) { if (manual) act.js("onUpdate", false, "", "", "تعذّر الوصول إلى الخادم"); return; }
                String body;
                try (InputStream in = c.getInputStream()) { body = new String(MainActivity.readAll(in), "UTF-8"); }
                JSONObject rel = new JSONObject(body);
                String tag = rel.optString("tag_name", "");
                String name = rel.optString("name", tag);
                int latest = tagNumber(tag);

                String apk = "";
                JSONArray assets = rel.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        if (a.optString("name", "").toLowerCase().endsWith(".apk")) {
                            apk = a.optString("browser_download_url", "");
                            break;
                        }
                    }
                }

                boolean hasNew = latest > MainActivity.VERSION_CODE && !apk.isEmpty();
                if (hasNew) {
                    act.js("onUpdate", true, name, apk, "");
                } else if (manual) {
                    act.js("onUpdate", false, "", "", "أنت تستعمل آخر إصدار ✅");
                }
            } catch (Exception e) {
                if (manual) act.js("onUpdate", false, "", "", "خطأ: " + e.getMessage());
            } finally {
                if (c != null) c.disconnect();
            }
        }).start();
    }

    /** تنزيل ملف APK ثم فتح شاشة التثبيت تلقائياً عند اكتماله */
    public static void download(final MainActivity act, final String url) {
        try {
            if (url == null || !url.startsWith("http")) { act.toast("رابط التحديث غير صالح"); return; }
            act.toast("⬇️ جارٍ تنزيل التحديث...");
            final File out = new File(act.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "SalimBrowser-update.apk");
            //noinspection ResultOfMethodCallIgnored
            if (out.exists()) out.delete();

            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            r.setTitle("تحديث متصفح سليم");
            r.setMimeType("application/vnd.android.package-archive");
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationUri(Uri.fromFile(out));
            final DownloadManager dm = (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE);
            final long id = dm.enqueue(r);

            BroadcastReceiver rec = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    long done = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                    if (done != id) return;
                    try { ctx.unregisterReceiver(this); } catch (Exception ignored) {}
                    DownloadManager.Query q = new DownloadManager.Query().setFilterById(id);
                    Cursor cur = dm.query(q);
                    boolean ok = false;
                    if (cur != null && cur.moveToFirst()) {
                        int si = cur.getColumnIndex(DownloadManager.COLUMN_STATUS);
                        ok = si >= 0 && cur.getInt(si) == DownloadManager.STATUS_SUCCESSFUL;
                        cur.close();
                    }
                    if (ok) install(act, out);
                    else act.toast("فشل تنزيل التحديث");
                }
            };
            if (Build.VERSION.SDK_INT >= 33) {
                act.registerReceiver(rec, new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), Context.RECEIVER_EXPORTED);
            } else {
                act.registerReceiver(rec, new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE));
            }
        } catch (Exception e) {
            act.toast("خطأ في التحديث: " + e.getMessage());
        }
    }

    /** فتح شاشة تثبيت ملف APK */
    static void install(MainActivity act, File apk) {
        try {
            Uri uri;
            if (Build.VERSION.SDK_INT >= 24) {
                uri = androidx.core.content.FileProvider.getUriForFile(
                        act, act.getPackageName() + ".fileprovider", apk);
            } else {
                uri = Uri.fromFile(apk);
            }
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(uri, "application/vnd.android.package-archive");
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(it);
        } catch (Exception e) {
            act.toast("افتح الملف يدوياً من مجلد التنزيلات: " + e.getMessage());
        }
    }
}
