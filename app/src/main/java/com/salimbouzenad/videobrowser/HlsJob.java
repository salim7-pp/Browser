package com.salimbouzenad.videobrowser;

/*
 * تحميل بث HLS (m3u8): يجمع المقاطع في ملف واحد، ويدعم التشفير AES-128.
 * Salim Bouzenad — Développeur de programmes
 */

import android.content.ContentResolver;
import android.content.ContentValues;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class HlsJob implements Runnable {

    static final Pattern ATTR = Pattern.compile("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)");

    final MainActivity act;
    final String id, url, name;
    volatile boolean cancelled;

    Uri outUri;
    File outFile;

    HlsJob(MainActivity act, String id, String url, String name) {
        this.act = act;
        this.id = id;
        this.url = url;
        this.name = name.replaceAll("(?i)\\.(m3u8|mp4|ts)$", "");
    }

    static Map<String, String> attrs(String s) {
        Map<String, String> m = new HashMap<>();
        Matcher x = ATTR.matcher(s);
        while (x.find()) {
            String v = x.group(2);
            if (v.startsWith("\"") && v.endsWith("\"") && v.length() >= 2) v = v.substring(1, v.length() - 1);
            m.put(x.group(1), v);
        }
        return m;
    }

    static final class Seg {
        String uri, keyUri;
        byte[] iv;
        long seq;
    }

    static String resolve(String base, String rel) throws IOException {
        return new URL(new URL(base), rel).toString();
    }

    static byte[] hex(String h) {
        h = h.replaceFirst("(?i)^0x", "");
        while (h.length() < 32) h = "0" + h;
        byte[] b = new byte[16];
        for (int i = 0; i < 16; i++) b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    void report(String status, int pct, String msg) {
        act.js("onJob", id, name, status, pct, msg);
    }

    @Override
    public void run() {
        OutputStream out = null;
        try {
            report("run", 0, "جارٍ قراءة قائمة التشغيل...");
            String playlistUrl = url;
            String text = new String(act.fetch(playlistUrl), "UTF-8");
            if (!text.contains("#EXTM3U")) throw new IOException("ملف m3u8 غير صالح");

            // قائمة رئيسية: نختار أعلى جودة
            if (text.contains("#EXT-X-STREAM-INF")) {
                String[] lines = text.split("\\r?\\n");
                long best = -1;
                String bestUrl = null;
                for (int i = 0; i < lines.length; i++) {
                    String l = lines[i].trim();
                    if (!l.startsWith("#EXT-X-STREAM-INF")) continue;
                    long bw = 0;
                    try { bw = Long.parseLong(attrs(l.substring(l.indexOf(':') + 1)).get("BANDWIDTH")); } catch (Exception ignored) {}
                    for (int j = i + 1; j < lines.length; j++) {
                        String n = lines[j].trim();
                        if (n.isEmpty() || n.startsWith("#")) continue;
                        if (bw > best) { best = bw; bestUrl = resolve(playlistUrl, n); }
                        i = j;
                        break;
                    }
                }
                if (bestUrl == null) throw new IOException("لا توجد جودات في القائمة");
                playlistUrl = bestUrl;
                text = new String(act.fetch(playlistUrl), "UTF-8");
            }

            // قراءة المقاطع
            List<Seg> segs = new ArrayList<>();
            String[] lines = text.split("\\r?\\n");
            long seq = 0;
            String keyUri = null;
            byte[] keyIv = null;
            String initUri = null;
            for (String raw : lines) {
                String l = raw.trim();
                if (l.isEmpty()) continue;
                if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                    try { seq = Long.parseLong(l.substring(22).trim()); } catch (Exception ignored) {}
                } else if (l.startsWith("#EXT-X-KEY:")) {
                    Map<String, String> a = attrs(l.substring(11));
                    String method = a.containsKey("METHOD") ? a.get("METHOD") : "NONE";
                    if (method.equals("NONE")) {
                        keyUri = null;
                        keyIv = null;
                    } else if (method.equals("AES-128") && a.containsKey("URI")) {
                        keyUri = resolve(playlistUrl, a.get("URI"));
                        keyIv = a.containsKey("IV") ? hex(a.get("IV")) : null;
                    } else {
                        throw new IOException("هذا الفيديو محمي بنظام DRM ولا يمكن تحميله");
                    }
                } else if (l.startsWith("#EXT-X-MAP:")) {
                    Map<String, String> a = attrs(l.substring(11));
                    if (a.containsKey("URI")) initUri = resolve(playlistUrl, a.get("URI"));
                } else if (l.startsWith("#EXT-X-BYTERANGE")) {
                    throw new IOException("صيغة BYTERANGE غير مدعومة — انسخ الرابط واستعمل VLC");
                } else if (!l.startsWith("#")) {
                    Seg s = new Seg();
                    s.uri = resolve(playlistUrl, l);
                    s.keyUri = keyUri;
                    s.iv = keyIv;
                    s.seq = seq + segs.size();
                    segs.add(s);
                }
            }
            if (segs.isEmpty()) throw new IOException("لا توجد مقاطع في البث");

            boolean fmp4 = initUri != null;
            String fileName = name + (fmp4 ? ".mp4" : ".ts");
            out = new BufferedOutputStream(openOutput(fileName, fmp4 ? "video/mp4" : "video/mp2t"), 1 << 16);

            if (fmp4) out.write(act.fetch(initUri));

            Map<String, byte[]> keys = new HashMap<>();
            for (int i = 0; i < segs.size(); i++) {
                if (cancelled) throw new IOException("تم الإلغاء");
                Seg s = segs.get(i);
                byte[] data = act.fetch(s.uri);
                if (s.keyUri != null) {
                    byte[] key = keys.get(s.keyUri);
                    if (key == null) { key = act.fetch(s.keyUri); keys.put(s.keyUri, key); }
                    byte[] iv = s.iv;
                    if (iv == null) {
                        iv = new byte[16];
                        long v = s.seq;
                        for (int k = 15; k >= 8; k--) { iv[k] = (byte) (v & 0xff); v >>= 8; }
                    }
                    Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
                    c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
                    data = c.doFinal(data);
                }
                out.write(data);
                int pct = (int) ((i + 1) * 100L / segs.size());
                report("run", pct, (i + 1) + " / " + segs.size());
            }
            out.flush();
            out.close();
            out = null;
            finish();
            report("done", 100, "تم الحفظ في Download/" + MainActivity.FOLDER + "/" + fileName);
            act.toast("✅ اكتمل تحميل: " + fileName);
        } catch (Exception e) {
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            cleanup();
            report(cancelled ? "cancel" : "error", 0, String.valueOf(e.getMessage()));
        } finally {
            act.jobs.remove(id);
        }
    }

    OutputStream openOutput(String fileName, String mime) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver r = act.getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + MainActivity.FOLDER);
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
            outUri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (outUri == null) throw new IOException("تعذّر إنشاء الملف");
            OutputStream os = r.openOutputStream(outUri);
            if (os == null) throw new IOException("تعذّر فتح الملف");
            return os;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), MainActivity.FOLDER);
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("تعذّر إنشاء المجلد (تحقق من الأذونات)");
            File f = new File(dir, fileName);
            int n = 1;
            while (f.exists()) f = new File(dir, fileName.replaceFirst("(\\.[a-z0-9]+)$", " (" + (n++) + ")$1"));
            outFile = f;
            return new FileOutputStream(f);
        }
    }

    void finish() {
        if (outUri != null && Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
            act.getContentResolver().update(outUri, cv, null, null);
        } else if (outFile != null) {
            MediaScannerConnection.scanFile(act, new String[]{outFile.getPath()}, null, null);
        }
    }

    void cleanup() {
        try {
            if (outUri != null) act.getContentResolver().delete(outUri, null, null);
            if (outFile != null) //noinspection ResultOfMethodCallIgnored
                outFile.delete();
        } catch (Exception ignored) {}
    }
}
