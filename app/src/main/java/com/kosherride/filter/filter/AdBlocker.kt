package com.kosherride.filter.filter

import android.content.Context

/**
 * חסימת פרסומות בתוך אפליקציות.
 *
 * עובד דרך מנוע ה-DNS (DnsFilter), כמו סינון המפות: שאילתה לשרת פרסומות מקבלת NXDOMAIN,
 * והפרסומת לא נטענת. חל על כל האפליקציות. פעיל רק כשחומת האש במצב "סינון דומיינים" —
 * הפעלת החסימה מדליקה אותה במצב הזה בעצמה.
 *
 * הרשימה כוללת רק שרתי פרסום (ולא שרתי התחברות או תשלום), כדי לא לשבור אפליקציות.
 * כתובת שנמצאת ברשימת "דומיינים מותרים" לא נחסמת כאן — כך משחררים חריג אם אפליקציה נשברת.
 * לא חוסם פרסומות שמוגשות מאותו שרת של התוכן עצמו (למשל בתוך סרטונים).
 */
class AdBlocker(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences("kosherride_dns", Context.MODE_PRIVATE)

    companion object {
        /** שרתי פרסום. כל תת-דומיין נחסם גם הוא. */
        val BUILTIN: Set<String> = setOf(
            // Google
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
            "adservice.google.com", "pagead2.googlesyndication.com", "admob.com", "adsense.com",
            "googleads.g.doubleclick.net", "ads.google.com", "imasdk.googleapis.com",
            "partner.googleadservices.com", "tpc.googlesyndication.com",
            // רשתות פרסום באפליקציות
            "unityads.unity3d.com", "ads.unity3d.com", "auction.unityads.unity3d.com", "config.unityads.unity3d.com",
            "applovin.com", "applvn.com", "applovin.co", "aplvn.com",
            "supersonicads.com", "ironsrc.com", "ironsrc.mobi",
            "vungle.com", "vungle.akadns.net", "chartboost.com", "inmobi.com", "inmobicdn.net",
            "adcolony.com", "tapjoy.com", "tapjoyads.com", "startappservice.com", "startapp.com",
            "fyber.com", "inner-active.mobi", "smaato.net", "smaato.com", "ogury.co", "ogury.io",
            "mintegral.com", "mintegral.net", "rayjump.com", "mobvista.com",
            "pangle.io", "pangleglobal.com", "ads-sg.tiktok.com", "ads.tiktok.com",
            "bytedance-ads.com", "mopub.com",
            "liftoff.io", "liftoff-creatives.io", "digitalturbine.com", "adfalcon.com",
            "yandexadexchange.net", "an.yandex.ru",
            "an.facebook.com", "ads.facebook.com",
            "ads.twitter.com", "ads-api.twitter.com", "ads.linkedin.com",
            "amazon-adsystem.com", "aax.amazon-adsystem.com",
            // מכרזי פרסום ורשתות תצוגה
            "adnxs.com", "rubiconproject.com", "pubmatic.com", "openx.net", "adsrvr.org",
            "criteo.com", "criteo.net", "taboola.com", "taboolasyndication.com", "outbrain.com",
            "zemanta.com", "smartadserver.com", "casalemedia.com", "indexww.com", "contextweb.com",
            "lijit.com", "sovrn.com", "33across.com", "sharethrough.com", "triplelift.com",
            "teads.tv", "teads.com", "spotxchange.com", "spotx.tv", "springserve.com",
            "yieldmo.com", "media.net", "adform.net", "adtech.de", "advertising.com",
            "bidswitch.net", "mathtag.com", "adroll.com", "quantserve.com", "scorecardresearch.com",
            "moatads.com", "adsafeprotected.com", "doubleverify.com", "serving-sys.com",
            "zedo.com", "revcontent.com", "mgid.com", "propellerads.com", "popads.net",
            "popcash.net", "exoclick.com", "adsterra.com", "hilltopads.net", "admitad.com",
            // פרסום בישראל
            "adkit.co.il", "walla-ad.co.il", "adsrv.co.il"
        )
    }

    var enabled: Boolean
        get() = sp.getBoolean("ad_block", false)
        set(v) {
            sp.edit().putBoolean("ad_block", v).apply()
            if (v) MapsFilter(ctx).ensureFilterActive()
        }

    /** האם host הוא שרת פרסומות (בדיקה לפי כל סיומת של השם — מהיר גם עם רשימה ארוכה). */
    fun blocks(host: String): Boolean {
        if (!enabled) return false
        var h = host.trim().lowercase().trimEnd('.')
        while (true) {
            if (h in BUILTIN) return true
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }
}
