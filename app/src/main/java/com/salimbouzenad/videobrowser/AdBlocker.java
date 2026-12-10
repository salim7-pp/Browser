package com.salimbouzenad.videobrowser;

/*
 * حاجب إعلانات ومتتبّعات — يعمل بقائمة نطاقات مدمجة.
 * Salim Bouzenad — Développeur de programmes
 */

import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class AdBlocker {

    // نطاقات شبكات الإعلانات والتتبّع الأكثر انتشاراً
    static final Set<String> HOSTS = new HashSet<>(Arrays.asList(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "google-analytics.com", "googletagmanager.com", "googletagservices.com",
            "adservice.google.com", "pagead2.googlesyndication.com", "securepubads.g.doubleclick.net",
            "adnxs.com", "adsrvr.org", "rubiconproject.com", "pubmatic.com", "openx.net",
            "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "revcontent.com",
            "mgid.com", "propellerads.com", "popads.net", "popcash.net", "adcash.com",
            "exoclick.com", "juicyads.com", "trafficjunky.net", "ad-maven.com", "hilltopads.net",
            "onclickads.net", "adsterra.com", "clickadu.com", "adroll.com",
            "amazon-adsystem.com", "advertising.com", "adform.net", "smartadserver.com",
            "yieldmo.com", "sharethrough.com", "33across.com", "bidswitch.net",
            "scorecardresearch.com", "quantserve.com", "quantcount.com", "chartbeat.com",
            "hotjar.com", "mouseflow.com", "crazyegg.com", "fullstory.com", "mixpanel.com",
            "segment.com", "segment.io", "amplitude.com", "branch.io", "appsflyer.com",
            "adjust.com", "kochava.com", "bugsnag.com", "sentry.io",
            "facebook.net", "connect.facebook.net", "ads-twitter.com", "analytics.twitter.com",
            "bat.bing.com", "clarity.ms", "yandex.ru/metrika", "mc.yandex.ru",
            "zedo.com", "casalemedia.com", "contextweb.com", "gumgum.com", "inmobi.com",
            "mopub.com", "flurry.com", "unityads.unity3d.com", "applovin.com", "startapp.com",
            "vungle.com", "chartboost.com", "tapjoy.com", "ironsrc.com", "supersonicads.com",
            "moatads.com", "adsafeprotected.com", "serving-sys.com", "2mdn.net",
            "bidr.io", "crwdcntrl.net", "demdex.net", "everesttech.net", "rlcdn.com",
            "agkn.com", "mathtag.com", "turn.com", "tapad.com", "eyeota.net",
            "onesignal.com", "pushwoosh.com", "pushengage.com", "webpushs.com",
            "histats.com", "statcounter.com", "cpmstar.com", "adblade.com", "bidvertiser.com"
    ));

    public static final AtomicInteger BLOCKED = new AtomicInteger(0);

    private AdBlocker() {}

    /** هل يُحجب هذا المضيف؟ (يشمل النطاقات الفرعية) */
    public static boolean isAd(String host) {
        if (host == null) return false;
        host = host.toLowerCase();
        if (HOSTS.contains(host)) return true;
        // تطابق النطاق الأب: ads.example.com ⊂ example.com
        int dot = host.indexOf('.');
        while (dot >= 0) {
            String parent = host.substring(dot + 1);
            if (HOSTS.contains(parent)) return true;
            dot = host.indexOf('.', dot + 1);
        }
        // كلمات دالة في اسم المضيف نفسه
        return host.startsWith("ads.") || host.startsWith("adserver.")
                || host.startsWith("analytics.") || host.contains(".ads.")
                || host.startsWith("telemetry.") || host.startsWith("tracker.");
    }

    /** ردّ فارغ يُرجَع بدل طلب الإعلان */
    public static WebResourceResponse blank() {
        BLOCKED.incrementAndGet();
        return new WebResourceResponse("text/plain", "utf-8",
                new ByteArrayInputStream(new byte[0]));
    }
}
