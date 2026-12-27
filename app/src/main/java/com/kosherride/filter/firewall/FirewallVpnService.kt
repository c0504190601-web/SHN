package com.kosherride.filter.firewall

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.kosherride.filter.apps.AppPolicyStore
import com.kosherride.filter.apps.AppRepository
import com.kosherride.filter.filter.DnsFilter
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.security.Prefs
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * חומת אש לפי אפליקציה, ללא Root, מבוססת VPNService.
 *
 * עיקרון: מנהרה מקומית שאינה מעבירה תעבורה (drop). האפליקציות החסומות
 * מנותבות לתוך המנהרה — ומכיוון שאין העברה, אין להן אינטרנט.
 * האפליקציות המורשות וגם אפליקציית הניהול עצמה מוחרגות מהמנהרה (addDisallowedApplication)
 * וממשיכות לעבוד ישירות מול הרשת האמיתית.
 *
 * מצב "חסימת כל המכשיר": אף אפליקציה אינה מוחרגת (מלבד הניהול) ⇒ הכול נחסם.
 *
 * מצב "סינון אתרים": רק ה-DNS מנותב למנהרה, ו-DnsFilter מחליט על כל שאילתה
 * (אפליקציה לא מורשית, רשימות אתרים, פרסומות, גוגל מפות, דפדפן פנימי).
 */
class FirewallVpnService : VpnService() {

    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null

    companion object {
        const val ACTION_START = "com.kosherride.filter.FW_START"
        const val ACTION_STOP = "com.kosherride.filter.FW_STOP"
        @Volatile var running: Boolean = false
            private set
        /**
         * שרתי DNS ציבוריים שאפליקציות פונות אליהם ישירות. מנותבים למנהרה: DNS רגיל אליהם עובר סינון,
         * ו-DNS מוצפן (DoH/DoT) אליהם נחסם — כך אי אפשר לעקוף את הסינון בהגדרת DNS ידנית באפליקציה.
         */
        val PUBLIC_DNS = listOf(
            "8.8.8.8", "8.8.4.4",                                   // Google
            "1.1.1.1", "1.0.0.1", "1.1.1.2", "1.0.0.2", "1.1.1.3", "1.0.0.3", // Cloudflare
            "9.9.9.9", "149.112.112.112", "9.9.9.10", "149.112.112.10", "9.9.9.11", "149.112.112.11", // Quad9
            "208.67.222.222", "208.67.220.220", "208.67.222.123", "208.67.220.123", // OpenDNS
            "94.140.14.14", "94.140.15.15", "94.140.14.15", "94.140.15.16", "94.140.14.140", "94.140.14.141", // AdGuard
            "185.228.168.9", "185.228.169.9", "185.228.168.10", "185.228.169.11", "185.228.168.168", "185.228.169.168", // CleanBrowsing
            "45.90.28.0", "45.90.30.0",                             // NextDNS
            "77.88.8.8", "77.88.8.1", "77.88.8.88", "77.88.8.2",    // Yandex
            "8.26.56.26", "8.20.247.20",                            // Comodo
            "64.6.64.6", "64.6.65.6",                               // Neustar/UltraDNS
            "76.76.2.0", "76.76.10.0",                              // Control D
            "4.2.2.1", "4.2.2.2", "4.2.2.3", "4.2.2.4"              // Level3
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { teardown(); stopSelf(); return START_NOT_STICKY }
            else -> {
                establish()
                // סיום עדכון שנקטע, גם במכשירים שלא שולחים הודעת הפעלה מחדש: המערכת מעלה את השירות הזה בכל מקרה
                val app = applicationContext
                // אחרי הדלקה של המכשיר המערכת מעלה את ה-VPN גם אם הודעת ההפעלה לא הגיעה. מעירים איתו את הסנכרון מול האתר
                com.kosherride.filter.watermark.WatermarkController.sync(app)
                if (com.kosherride.filter.update.AppUpdater.needsRecovery(app)) Thread {
                    Thread.sleep(3000)
                    runCatching { com.kosherride.filter.update.AppUpdater.recoverIfStuck(app, afterBoot = false) }
                }.start()
            }
        }
        return START_STICKY
    }

    private fun establish() {
        teardown()
        val prefs = Prefs(this)
        if (prefs.filterMode) establishFilter(prefs) else establishBlock(prefs)
    }

    /** חסימה לפי אפליקציה: המנהרה קולטת הכול ולא מעבירה (drop). */
    private fun establishBlock(prefs: Prefs) {
        val store = AppPolicyStore(this)
        val builder = Builder()
            .setSession("נסיעה כשרה")
            .setMtu(1500)
            .addAddress("10.111.0.2", 32)
            .addRoute("0.0.0.0", 0)
            .addAddress("fd00:111::2", 128)
            .addRoute("::", 0)

        safeDisallow(builder, packageName) // הניהול תמיד מחובר

        // רכיבי ליבה של המערכת (UID מתחת ל-10000: מערכת, טלפון, רשת) אינם אפליקציות גלישה.
        // חסימתם משבשת את כל המכשיר (שעון, רשת סלולרית, אימות רשת), ולכן הם תמיד מחוץ למנהרה.
        coreSystemPackages().forEach { safeDisallow(builder, it) }

        if (!prefs.blockWholeDevice) {
            // אפליקציה מורשית יוצאת מהמנהרה וגולשת רגיל; כל השאר נכנסות למנהרה ונחסמות
            AppRepository(this).allPackageNames()
                .filter { it != packageName && store.isNetAllowed(it) }
                .forEach { safeDisallow(builder, it) }
        }

        // בלי זה אנדרואיד מסמן את ה-VPN כרשת בתשלום, ואפליקציות שממתינות ל"רשת חופשית" (עדכונים/גיבויים) לא פועלות ב-Wi-Fi
        if (android.os.Build.VERSION.SDK_INT >= 29) runCatching { builder.setMetered(false) }

        val fd = establishOrStop(builder, "חסימה (חסימת כל המכשיר=${prefs.blockWholeDevice})") ?: return
        startDropReader(fd)
    }

    /** סינון אתרים: מנתבים רק DNS למנהרה; שאר התעבורה עוברת רגיל. */
    private fun establishFilter(prefs: Prefs) {
        val builder = Builder()
            .setSession("נסיעה כשרה DNS")
            .setMtu(1500)
            .addAddress("10.111.0.2", 32)
            .addDnsServer("10.111.0.1")
            .addRoute("10.111.0.1", 32)
        // שרתי DNS ציבוריים מנותבים גם הם למנהרה: שאילתות ישירות אליהם (בלי ה-DNS של המערכת)
        // עוברות סינון, ו-DNS מוצפן אליהם (DoH) נחסם — כך אפליקציות לא עוקפות את הסינון.
        for (ip in PUBLIC_DNS) runCatching { builder.addRoute(ip, 32) }
        // בלי זה אנדרואיד חוסם את כל תעבורת IPv6 של האפליקציות (ל-VPN אין כתובת IPv6),
        // מה שמאט או שובר גלישה ברשתות שמעדיפות IPv6. ה-DNS עצמו ממשיך לעבור דרכנו.
        runCatching { builder.allowFamily(android.system.OsConstants.AF_INET6) }
        if (android.os.Build.VERSION.SDK_INT >= 29) runCatching { builder.setMetered(false) }
        safeDisallow(builder, packageName)

        val fd = establishOrStop(builder, "סינון דומיינים") ?: return
        startFilterReader(fd)
    }

    private fun establishOrStop(builder: Builder, label: String): ParcelFileDescriptor? {
        return try {
            val fd = builder.establish()
            if (fd == null) {
                EventLog.error(this, "Firewall", "המנהרה לא נוצרה. ייתכן שחסר אישור VPN")
                running = false; stopSelf(); null
            } else {
                tun = fd; running = true
                EventLog.info(this, "Firewall", "חומת אש פעילה · מצב: $label")
                fd
            }
        } catch (e: Exception) {
            EventLog.error(this, "Firewall", "כשל הפעלת מנהרה: ${e.message}")
            running = false; stopSelf(); null
        }
    }

    /** drop: קריאה והשלכה. */
    private fun startDropReader(fd: ParcelFileDescriptor) {
        reader = Thread {
            val buf = ByteArray(32767)
            try {
                FileInputStream(fd.fileDescriptor).use { input ->
                    while (!Thread.currentThread().isInterrupted) {
                        if (input.read(buf) < 0) break
                    }
                }
            } catch (_: Exception) {
            } finally {
                // החוט הסתיים שלא בעקבות כיבוי מכוון (interrupt) → מסמנים שהחומה נפלה, כדי שההחייאה האוטומטית תדליק מחדש
                if (!Thread.currentThread().isInterrupted) running = false
            }
        }.also { it.isDaemon = true; it.start() }
    }

    /** סינון: קריאת שאילתת DNS, החלטה, וכתיבת תשובה חזרה. */
    private fun startFilterReader(fd: ParcelFileDescriptor) {
        val dns = DnsFilter(this, this)
        // כל שאילתה מטופלת במקביל: שאילתה איטית לא תוקעת את כל האינטרנט של המכשיר.
        // תור חסום (256) עם השלכת הישנות: אחרי ניתוק רשת לא מצטבר תור אינסופי של שאילתות ישנות — הלקוח ינסה שוב.
        val pool = java.util.concurrent.ThreadPoolExecutor(
            4, 16, 30, java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue(256),
            java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy()
        )
        reader = Thread {
            val buf = ByteArray(32767)
            try {
                FileInputStream(fd.fileDescriptor).use { input ->
                    FileOutputStream(fd.fileDescriptor).use { output ->
                        while (!Thread.currentThread().isInterrupted) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (n == 0) continue
                            val pkt = buf.copyOf(n)
                            try {
                                pool.execute {
                                    val reply = dns.handle(pkt, pkt.size)
                                    if (reply != null) synchronized(output) { runCatching { output.write(reply) } }
                                }
                            } catch (_: Exception) {}
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                pool.shutdownNow()
                if (!Thread.currentThread().isInterrupted) running = false
            }
        }.also { it.isDaemon = true; it.start() }
    }

    /** חבילות שה-UID שלהן הוא UID מערכת (מתחת ל-FIRST_APPLICATION_UID = 10000). */
    private fun coreSystemPackages(): List<String> = runCatching {
        packageManager.getInstalledApplications(0)
            .filter { it.uid in 1 until android.os.Process.FIRST_APPLICATION_UID }
            .map { it.packageName }
    }.getOrDefault(emptyList())

    private fun safeDisallow(builder: Builder, pkg: String) {
        try { builder.addDisallowedApplication(pkg) } catch (_: Exception) { /* חבילה לא קיימת */ }
    }

    private fun teardown() {
        running = false
        reader?.interrupt(); reader = null
        try { tun?.close() } catch (_: Exception) {}
        tun = null
    }

    override fun onRevoke() {
        // כיבוי מכוון עובר גם הוא כאן. אם זו תקלה, השירות הקבוע מדליק אותה מחדש (healIfDown)
        if (Prefs(this).firewallEnabled) EventLog.warn(this, "Firewall", "המערכת ניתקה את חומת האש (אולי VPN אחר)")
        else EventLog.info(this, "Firewall", "חומת האש כובתה")
        teardown(); stopSelf()
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }
}
