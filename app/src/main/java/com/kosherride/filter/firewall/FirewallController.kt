package com.kosherride.filter.firewall

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.kosherride.filter.admin.AdminReceiver
import com.kosherride.filter.apps.AppPolicyStore
import com.kosherride.filter.apps.AppRepository
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.security.Prefs

/**
 * הפעלה/כיבוי של חומת האש וניהול Always-on.
 * כל פעולה שתלויה בה קוראת אחר כך ל-ensure(), וזו מדליקה, מעבירה למצב הנכון ונועלת.
 * עם ניהול מכשיר היא מוגדרת Always-on, ואין צורך בחלון אישור.
 */
class FirewallController(ctx: Context) {

    val context: Context = ctx

    private val ctx = context
    private val prefs = Prefs(ctx)
    private val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val admin = AdminReceiver.component(ctx)

    fun isRunning(): Boolean = FirewallVpnService.running

    fun isDeviceOwner(): Boolean = dpm.isDeviceOwnerApp(ctx.packageName)

    companion object {
        /**
         * נעילות שנדלקות יחד עם חומת האש. CORE: בלעדיהן אפשר לנתק אותה או לעקוף אותה מההגדרות.
         * EXTRA: מצב בטוח לא טוען אותה, ול-VPN של משתמש אחד אין השפעה על משתמש נוסף.
         * כולן מופיעות ברשימת ההגבלות, ואפשר לכבות אותן שם. הרשימה זהה לזו שבאתר (fwLocks).
         */
        val CORE_LOCKS = listOf("vpn", "private_dns")
        val EXTRA_LOCKS = listOf("safe_boot", "add_user")
        private var downSince = 0L
        private var nextHeal = 0L
        private var healTries = 0
    }

    /**
     * נקרא אחרי כל פעולה שתלויה בחומת האש: מעביר למצב הנכון, מדליק ונועל.
     * מחזיר Intent רק כשצריך את אישור המשתמש ל-VPN (מכשיר בלי ניהול); מציגים אותו, ואחרי אישור קוראים ל-enable().
     */
    fun ensure(): Intent? {
        ensureMode()
        // אין מה לחסום → לא נוגעים בחומת האש (לא מדליקים אותה סתם)
        if (FirewallNeeds.list(ctx).isEmpty()) return null
        return startOrLock()
    }

    /**
     * המצב שמתאים למה שמוגדר: יש מה לסנן (פרסומות/מפות/אתרים/דפדפן פנימי) → "סינון אתרים" (true).
     * רק חסימת אפליקציות → "חסימה לפי אפליקציה" (false), שם האפליקציה מנותקת לגמרי. אין כלום → current.
     */
    fun modeFor(current: Boolean): Boolean {
        val needs = FirewallNeeds.list(ctx).ifEmpty { FirewallNeeds.list(ctx, pending = true) }
        return if (needs.isEmpty()) current else needs.any { it.filter }
    }

    /** מתאים את המצב למה שמוגדר עכשיו, בלי להדליק. נקרא גם אחרי ביטול של חסימה. ניתוק מלא לא נפתח. */
    fun ensureMode() {
        // ניתוק מלא שנשאר שמור מלפני שחומת האש כובתה: לא מחזירים אותו בגלל חסימה אחרת
        if (!prefs.firewallEnabled) prefs.blockWholeDevice = false
        if (prefs.blockWholeDevice && !prefs.filterMode) return
        setFilterMode(modeFor(prefs.filterMode))
    }

    private fun startOrLock(): Intent? {
        if (!prefs.firewallEnabled || !isRunning()) return turnOn()
        if (isDeviceOwner()) lock(CORE_LOCKS)
        return null
    }

    /** הותקנה אפליקציה חדשה. היא חסומה עד אישור, וזה נכון רק כשחומת האש פועלת. */
    fun onNewAppPending() {
        if (!isDeviceOwner() || prefs.firewallEnabled || prefs.firewallOffByAdmin || com.kosherride.filter.update.AppUpdater.busy(ctx)) return
        ensureMode()
        enable()
        EventLog.info(ctx, "Firewall", "חומת האש הודלקה: אפליקציה חדשה מחכה לאישור")
    }

    /** הדלקה. עם ניהול מכשיר אין צורך באישור; בלעדיו מוחזר Intent לחלון האישור של אנדרואיד. */
    fun turnOn(): Intent? {
        if (!isDeviceOwner()) VpnService.prepare(ctx)?.let { return it }
        // מכשיר שלא תומך ב-Always-on: נשארת הדרך הרגילה, עם אישור
        return if (enable() || !isDeviceOwner()) null else VpnService.prepare(ctx)
    }

    /**
     * keepOff: נעילות נוספות שהמנהל כיבה במפורש, ולא מדליקים אותן.
     * מחזיר false אם המערכת סירבה ל-Always-on.
     */
    fun enable(keepOff: Set<String> = emptySet()): Boolean {
        prefs.firewallEnabled = true
        prefs.firewallOffByAdmin = false
        healTries = 0; downSince = 0L; nextHeal = 0L
        // נועלים רק אחרי ש-Always-on הוגדר: הנעילה מונעת גם מאיתנו להפעיל VPN רגיל
        val always = isDeviceOwner() && setAlwaysOn()
        if (always) lock(CORE_LOCKS + EXTRA_LOCKS.filter { it !in keepOff })
        startService(FirewallVpnService.ACTION_START)
        return always
    }

    /**
     * Always-on: המערכת מפעילה את ה-VPN לבד, בלי אישור, ואפליקציה אחרת לא יכולה להחליף אותו.
     * בלי Lockdown: במצב Lockdown אנדרואיד חוסם כל תעבורה שלא עוברת במנהרה, כולל אפליקציות מורשות
     * וכל מה שאינו DNS במצב סינון. זה ניתק את כל המכשיר.
     */
    private fun setAlwaysOn(): Boolean = try {
        val exempt = strictExempt()
        if (exempt != null && android.os.Build.VERSION.SDK_INT >= 29) dpm.setAlwaysOnVpnPackage(admin, ctx.packageName, true, exempt)
        else dpm.setAlwaysOnVpnPackage(admin, ctx.packageName, false)
        true
    } catch (e: Exception) {
        EventLog.warn(ctx, "Firewall", "setAlwaysOnVpnPackage נכשל: ${e.message}")
        false
    }

    /**
     * "ניתוק מלא של אפליקציות חסומות" בזמן סינון אתרים (ניסיוני, כבוי כברירת מחדל): Lockdown שחל רק על החסומות.
     * מחזיר את האפליקציות שפטורות ממנו (המורשות ורכיבי הליבה), או null כשהאפשרות לא בשימוש.
     */
    private fun strictExempt(): Set<String>? {
        if (!prefs.strictApps || !prefs.filterMode || android.os.Build.VERSION.SDK_INT < 29) return null
        val store = AppPolicyStore(ctx)
        val apps = runCatching { ctx.packageManager.getInstalledApplications(android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES) }
            .getOrDefault(emptyList())
        val (cut, free) = apps.filter { it.packageName != ctx.packageName }
            .partition { it.uid >= android.os.Process.FIRST_APPLICATION_UID && !store.isNetAllowed(it.packageName) }
        return if (cut.isEmpty() || free.isEmpty()) null else free.map { it.packageName }.toSet()
    }

    fun setStrictApps(on: Boolean) {
        if (prefs.strictApps == on) return
        prefs.strictApps = on
        refreshAlwaysOn()
    }

    /** הרשימה של Lockdown נקבעת מראש, ולכן מעדכנים אותה אחרי כל שינוי באפליקציות. */
    fun refreshAlwaysOn() {
        if (!isDeviceOwner() || !prefs.firewallEnabled || com.kosherride.filter.update.AppUpdater.busy(ctx)) return
        setAlwaysOn()
    }

    private fun lock(ids: List<String>) {
        // אנדרואיד 9: אין הגבלה שנועלת DNS פרטי, אבל אפשר להחזיר אותו לאוטומטי. נבדק שוב בכל חצי דקה
        fixPrivateDnsOnPie()
        // DNS פרטי במצב "שם מארח" עוקף את הסינון: מחזירים לאוטומטי ונועלים את ההגדרה
        if (android.os.Build.VERSION.SDK_INT >= 29) runCatching {
            if (dpm.getGlobalPrivateDnsMode(admin) == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME)
                dpm.setGlobalPrivateDnsModeOpportunistic(admin)
        }
        val rm = com.kosherride.filter.restrictions.RestrictionsManager(ctx)
        ids.forEach { id ->
            if (id == "private_dns" && android.os.Build.VERSION.SDK_INT < 29) return@forEach
            runCatching { rm.byId(id)?.let { if (!rm.isApplied(it)) rm.apply(it, true) } }
        }
    }

    fun fixPrivateDnsOnPie() {
        if (android.os.Build.VERSION.SDK_INT != 28 || !isDeviceOwner() || !prefs.firewallEnabled) return
        runCatching {
            if (android.provider.Settings.Global.getString(ctx.contentResolver, "private_dns_mode") == "hostname") {
                dpm.setGlobalSetting(admin, "private_dns_mode", "opportunistic")
                EventLog.info(ctx, "Firewall", "DNS פרטי הוחזר לאוטומטי, כדי שלא יעקוף את הסינון")
            }
        }.onFailure { EventLog.warn(ctx, "Firewall", "DNS פרטי מוגדר במכשיר ועלול לעקוף את הסינון: ${it.message}") }
    }

    /** דלוקה, ואי אפשר לנתק או להחליף אותה מההגדרות של המכשיר. */
    fun isLocked(): Boolean = isDeviceOwner() && com.kosherride.filter.restrictions.RestrictionsManager(ctx)
        .let { rm -> rm.byId("vpn")?.let { rm.isApplied(it) } == true }

    fun disable() {
        // קודם ההעדפה: הסרת ה-Always-on מנתקת את השירות, והוא בודק לפיה אם זו תקלה או כיבוי מכוון
        prefs.firewallEnabled = false
        prefs.firewallOffByAdmin = true
        // הכיבוי מסיים גם ניתוק מלא. אחרת הדלקה בפעם הבאה הייתה מנתקת את כל המכשיר בלי שביקשו
        if (prefs.blockWholeDevice) { prefs.blockWholeDevice = false; prefs.filterMode = true }
        if (isDeviceOwner()) {
            try { dpm.setAlwaysOnVpnPackage(admin, null, false) } catch (_: Exception) {}
        }
        startService(FirewallVpnService.ACTION_STOP)
    }

    /**
     * חומת האש אמורה לפעול ולא פועלת (המערכת סגרה אותה, או VPN אחר): מדליק אותה מחדש.
     * נקרא כל חצי דקה מהשירות הקבוע. לא נוגע בנעילות, ולא פועל אחרי כיבוי מכוון או באמצע עדכון.
     * ניסיונות שנכשלים מתרווחים עד 10 דקות, כדי לא למלא את היומן.
     */
    fun healIfDown(now: Long = android.os.SystemClock.elapsedRealtime()): Boolean {
        if (isRunning() || !prefs.firewallEnabled || !isDeviceOwner() || com.kosherride.filter.update.AppUpdater.busy(ctx)) {
            downSince = 0L; healTries = 0; nextHeal = 0L
            return false
        }
        if (downSince == 0L) { downSince = now; return false } // אולי היא בדיוק עולה: מחכים לבדיקה הבאה
        if (now - downSince < 10_000 || now < nextHeal) return false
        healTries++
        nextHeal = now + if (healTries < 4) 25_000L else 600_000L
        EventLog.warn(ctx, "Firewall", "חומת האש נעצרה. מדליק אותה מחדש")
        setAlwaysOn()
        startService(FirewallVpnService.ACTION_START)
        return true
    }

    /** ניתוק האינטרנט לכל המכשיר עובד רק במצב "חסימה לפי אפליקציה", ולכן המצב משתנה יחד איתו. */
    fun setWholeDeviceCut(cut: Boolean): Intent? {
        if (cut) {
            prefs.blockWholeDevice = true
            prefs.filterMode = false
            rebuild()
            return startOrLock()
        }
        prefs.blockWholeDevice = false
        prefs.filterMode = modeFor(true)
        rebuild()
        return null
    }

    fun blockWholeDevice(): Boolean = prefs.blockWholeDevice

    /** האינטרנט באמת מנותק לכל המכשיר עכשיו (לא רק שמור בהגדרות). */
    fun isWholeDeviceCut(): Boolean = prefs.firewallEnabled && prefs.blockWholeDevice && !prefs.filterMode

    fun filterMode(): Boolean = prefs.filterMode
    fun setFilterMode(filter: Boolean) {
        if (prefs.filterMode == filter) return
        prefs.filterMode = filter
        prefs.blockWholeDevice = false // בחירת מצב מסיימת ניתוק מלא, ולא משאירה אותו שמור ברקע
        if (prefs.strictApps) refreshAlwaysOn()
        if (isRunning()) startService(FirewallVpnService.ACTION_START) // בנייה מחדש במצב החדש
    }

    /** מסיר Lockdown שהוגדר בגרסה קודמת (הוא ניתק את כל המכשיר). */
    fun fixLockdown() {
        if (android.os.Build.VERSION.SDK_INT < 29 || !dpm.isDeviceOwnerApp(ctx.packageName)) return
        if (strictExempt() != null) { refreshAlwaysOn(); return }
        runCatching {
            if (dpm.getAlwaysOnVpnPackage(admin) == ctx.packageName && dpm.isAlwaysOnVpnLockdownEnabled(admin)) {
                dpm.setAlwaysOnVpnPackage(admin, ctx.packageName, false)
                EventLog.info(ctx, "Firewall", "Lockdown הוסר. אפליקציות מורשות גולשות שוב")
            }
        }
    }

    /** בנייה מחדש של המנהרה (למשל אחרי שינוי באפליקציות המורשות). */
    fun rebuild() {
        if (prefs.strictApps) refreshAlwaysOn()
        if (isRunning()) startService(FirewallVpnService.ACTION_START)
    }

    data class Counts(val allowed: Int, val blocked: Int)

    fun counts(): Counts {
        val store = AppPolicyStore(ctx)
        val userApps = AppRepository(ctx).installedApps().filter { !it.isSystem }
        val allowed = userApps.count { store.isNetAllowed(it.packageName) }
        return Counts(allowed, userApps.size - allowed)
    }

    private fun startService(command: String) {
        val i = Intent(ctx, FirewallVpnService::class.java).apply { action = command }
        // מרקע (סנכרון) אנדרואיד עלול לסרב להפעלת שירות. בלי הטיפול הזה החריגה מפילה את כל הסנכרון,
        // והמדיניות מהאתר לא מוחלת לעולם. ב-Device Owner ה-Always-on מפעיל את ה-VPN לבד.
        runCatching { ctx.startService(i) }
            .onFailure { EventLog.warn(ctx, "Firewall", "הפעלת שירות חומת האש נדחתה ($command): ${it.message}") }
    }
}
