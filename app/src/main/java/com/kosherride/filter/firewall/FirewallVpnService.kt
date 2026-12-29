package com.kosherride.filter.firewall

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.kosherride.filter.apps.AppPolicyStore
import com.kosherride.filter.apps.AppRepository
import com.kosherride.filter.filter.DnsFilter
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.security.Prefs
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd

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

    private var loop: TunLoop? = null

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
        /** אותם שירותים ב-IPv6. מנותבים למנהרה ונזרקים, ואז האפליקציה חוזרת ל-DNS של המערכת, שעובר סינון. */
        val PUBLIC_DNS_V6 = listOf(
            "2001:4860:4860::8888", "2001:4860:4860::8844",
            "2606:4700:4700::1111", "2606:4700:4700::1001", "2606:4700:4700::1112", "2606:4700:4700::1002",
            "2606:4700:4700::1113", "2606:4700:4700::1003",
            "2620:fe::fe", "2620:fe::9", "2620:fe::10", "2620:fe::fe:10", "2620:fe::11", "2620:fe::fe:11",
            "2620:119:35::35", "2620:119:53::53", "2620:119:35::123", "2620:119:53::123",
            "2a10:50c0::ad1:ff", "2a10:50c0::ad2:ff", "2a10:50c0::bad1:ff", "2a10:50c0::bad2:ff", "2a10:50c0::1:ff", "2a10:50c0::2:ff",
            "2a07:a8c0::", "2a07:a8c1::", "2606:1a40::", "2606:1a40:1::",
            "2a02:6b8::feed:ff", "2a02:6b8:0:1::feed:ff"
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

    /** מקים את המנהרה החדשה, ורק אחרי שהיא עומדת סוגר את הקודמת. כך אין רגע שבו הגלישה פתוחה. */
    private fun establish() {
        val prefs = Prefs(this)
        val filter = prefs.filterMode
        val old = loop
        var fd = if (filter) establishFilter() else establishBlock(prefs)
        if (fd == null && old != null && old.isAlive) {
            // יש מכשירים שלא מקימים מנהרה חדשה לצד הקודמת. סוגרים את הקודמת ומנסים שוב, אחרת היא הייתה נשארת עם הכללים הישנים
            old.finish()
            runCatching { old.join(1500) }
            fd = if (filter) establishFilter() else establishBlock(prefs)
        }
        if (fd == null) {
            // לא עלתה: healIfDown ינסה שוב
            running = false; loop = null; stopSelf()
            return
        }
        val next = TunLoop(fd, if (filter) DnsFilter(this, this) else null)
        loop = next; running = true
        next.start()
        old?.finish()
        EventLog.info(this, "Firewall", "חומת אש פעילה · מצב: " +
            if (filter) "סינון דומיינים" else "חסימה (חסימת כל המכשיר=${prefs.blockWholeDevice})")
    }

    /** חסימה לפי אפליקציה: המנהרה קולטת הכול ולא מעבירה (drop). */
    private fun establishBlock(prefs: Prefs): ParcelFileDescriptor? {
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

        return tryEstablish(builder)
    }

    /** סינון אתרים: מנתבים רק DNS למנהרה; שאר התעבורה עוברת רגיל. */
    private fun establishFilter(): ParcelFileDescriptor? =
        // מכשיר שלא מאפשר IPv6 במנהרה: מקימים בלי הניתוב הזה, כדי שהסינון עצמו יפעל
        filterBuilder(v6 = true)?.let { tryEstablish(it) } ?: filterBuilder(v6 = false)?.let { tryEstablish(it) }

    private fun filterBuilder(v6: Boolean): Builder? = runCatching {
        val builder = Builder()
            .setSession("נסיעה כשרה DNS")
            .setMtu(1500)
            .addAddress("10.111.0.2", 32)
            .addDnsServer("10.111.0.1")
            .addRoute("10.111.0.1", 32)
        // שרתי DNS ציבוריים מנותבים גם הם למנהרה: שאילתות ישירות אליהם (בלי ה-DNS של המערכת)
        // עוברות סינון, ו-DNS מוצפן אליהם (DoH) נחסם — כך אפליקציות לא עוקפות את הסינון.
        for (ip in PUBLIC_DNS) runCatching { builder.addRoute(ip, 32) }
        if (v6) {
            builder.addAddress("fd00:111::2", 128)
            for (ip in PUBLIC_DNS_V6) runCatching { builder.addRoute(ip, 128) }
        }
        // בלי זה אנדרואיד חוסם את כל תעבורת IPv6 של האפליקציות כשל-VPN אין כתובת IPv6
        runCatching { builder.allowFamily(OsConstants.AF_INET6) }
        if (android.os.Build.VERSION.SDK_INT >= 29) runCatching { builder.setMetered(false) }
        safeDisallow(builder, packageName)
        builder
    }.getOrNull()

    private fun tryEstablish(builder: Builder): ParcelFileDescriptor? = try {
        builder.establish().also { if (it == null) EventLog.error(this, "Firewall", "המנהרה לא נוצרה. ייתכן שחסר אישור VPN") }
    } catch (e: Exception) {
        EventLog.error(this, "Firewall", "כשל הפעלת מנהרה: ${e.message}"); null
    }

    /**
     * קורא מהמנהרה. בלי dns: זורק כל מנה (חסימה). עם dns: עונה על שאילתות (סינון).
     * המנהרה מאנדרואיד לא ממתינה לנתונים, ולכן ממתינים ב-poll; בלי זה הלולאה תפסה ליבת מעבד שלמה.
     * הצינור (wake) מעיר את ההמתנה כשסוגרים. רק החוט הזה סוגר את המנהרה, אחרי שהפסיק לקרוא ממנה.
     */
    private inner class TunLoop(private val fd: ParcelFileDescriptor, private val dns: DnsFilter?) : Thread("kosherride-tun") {
        private val wake = Os.pipe()
        @Volatile private var finished = false
        init { isDaemon = true }

        fun finish() {
            finished = true
            runCatching { Os.write(wake[1], byteArrayOf(1), 0, 1) }
        }

        override fun run() {
            // 16 שאילתות במקביל, כדי ששרת DNS איטי לא יתקע את כל המכשיר. התור מוגבל: אחרי ניתוק
            // רשת שאילתות ישנות נזרקות במקום להצטבר, והאפליקציה שואלת שוב
            val pool = dns?.let {
                java.util.concurrent.ThreadPoolExecutor(
                    16, 16, 30, java.util.concurrent.TimeUnit.SECONDS,
                    java.util.concurrent.LinkedBlockingQueue(256), java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy()
                ).apply { allowCoreThreadTimeOut(true) }
            }
            val tun = fd.fileDescriptor
            val buf = ByteArray(32767)
            try {
                val polls = arrayOf(
                    StructPollfd().apply { this.fd = tun; events = OsConstants.POLLIN.toShort() },
                    StructPollfd().apply { this.fd = wake[0]; events = OsConstants.POLLIN.toShort() })
                while (!finished) {
                    polls.forEach { it.revents = 0 }
                    try { Os.poll(polls, -1) } catch (e: android.system.ErrnoException) { if (e.errno == OsConstants.EINTR) continue; throw e }
                    if (finished) break
                    val ev = polls[0].revents.toInt()
                    if (ev and OsConstants.POLLIN == 0) { if (ev != 0) break; continue } // המערכת סגרה את המנהרה
                    val n = try { Os.read(tun, buf, 0, buf.size) } catch (e: android.system.ErrnoException) {
                        if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) continue; throw e
                    }
                    if (n <= 0 || dns == null || pool == null) continue
                    val pkt = buf.copyOf(n)
                    pool.execute {
                        val reply = dns.handle(pkt, pkt.size)
                        if (reply != null) synchronized(this) { if (!finished) runCatching { Os.write(tun, reply, 0, reply.size) } }
                    }
                }
            } catch (e: Exception) {
                if (!finished) EventLog.warn(this@FirewallVpnService, "Firewall", "קריאה מהמנהרה נעצרה: ${e.message}")
            } finally {
                val unexpected = !finished
                synchronized(this) { finished = true } // מכאן אף תשובה לא נכתבת למנהרה שנסגרת
                pool?.shutdownNow()
                runCatching { fd.close() }
                wake.forEach { runCatching { Os.close(it) } }
                // נפלה לבד: ההחייאה האוטומטית (healIfDown) מדליקה אותה שוב
                if (unexpected && loop === this) running = false
            }
        }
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
        loop?.finish(); loop = null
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
