package com.kosherride.filter.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.security.Prefs
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * עדכון האפליקציה מהשרת. השרת מעביר את ה-APK האחרון מהפרסום בגיטהאב.
 * כמנהלת המכשיר (Device Owner) האפליקציה מתקינה את העדכון בלי חלון אישור של המערכת.
 * אנדרואיד מתקין רק קובץ שחתום באותו מפתח, כך שאי אפשר להכניס כך גרסה זרה.
 */
object AppUpdater {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("kosherride_update", Context.MODE_PRIVATE)

    fun currentVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"

    /** גרסה חדשה שזמינה להתקנה (לפי הבדיקה האחרונה), או null. */
    fun available(ctx: Context): String? =
        sp(ctx).getString("available", null)?.takeIf { newer(it, currentVersion(ctx)) }

    /** הגרסה שהמנהל שלח מהאתר. ריק = לא נשלח עדכון, והפס נעלם. */
    fun announced(ctx: Context, version: String) {
        val v = version.takeIf { it.isNotBlank() }
        if (sp(ctx).getString("available", null) != v) sp(ctx).edit().putString("available", v).apply()
    }

    /** "3.59" חדשה מ-"3.58"; משווה מספר מספר. */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /**
     * שואל את השרת איזו גרסה המנהל שלח לעדכון. רץ ברקע; לא יותר מפעם בשעה אלא אם force.
     * מחזיר את הגרסה החדשה אם יש, אחרת null.
     */
    fun check(ctx: Context, force: Boolean = false): String? {
        val now = System.currentTimeMillis()
        // since שלילי = השעון הוחזר אחורה; בלי זה הבדיקה הייתה נעצרת עד שהשעה משלימה את הפער
        val since = now - sp(ctx).getLong("checked_at", 0)
        if (!force && since in 0 until 60 * 60 * 1000L) return available(ctx)
        val prefs = Prefs(ctx)
        val base = prefs.serverUrl ?: return null
        val token = prefs.deviceToken ?: return null
        return try {
            val c = (URL("$base/api/device/app/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000; readTimeout = 70000
                setRequestProperty("Authorization", "Bearer $token")
            }
            val ok = c.responseCode in 200..299
            val text = (if (ok) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            c.disconnect()
            if (!ok) return available(ctx)
            val v = JSONObject(text).optString("versionName").takeIf { it.isNotBlank() }
            sp(ctx).edit().putString("available", v).putLong("checked_at", now).apply()
            available(ctx)
        } catch (_: Exception) { available(ctx) }
    }

    /**
     * מצב העדכון. נשמר ברמת התהליך (ולא במסך), כדי שסיבוב מסך או יצירה מחדש של המסך
     * לא יאבדו אותו, וכדי שכישלון שמגיע מהמערכת יוצג ולא ישאיר את המסך נעול בלי מוצא.
     */
    sealed class Ui {
        object Idle : Ui()
        data class Downloading(val percent: Int) : Ui()
        object Ready : Ui()
        object Installing : Ui()
        data class Failed(val message: String) : Ui()
    }

    private val _ui = kotlinx.coroutines.flow.MutableStateFlow<Ui>(Ui.Idle)
    val ui: kotlinx.coroutines.flow.StateFlow<Ui> = _ui
    val active: Boolean get() = _ui.value != Ui.Idle

    /** התחלת הורדה (או ניסיון חוזר). לא עושה כלום אם כבר רצה הורדה או התקנה. */
    @Synchronized
    fun start(ctx: Context) {
        val cur = _ui.value
        if (cur is Ui.Downloading || cur == Ui.Ready || cur == Ui.Installing) return
        val app = ctx.applicationContext
        _ui.value = Ui.Downloading(0)
        Thread { _ui.value = download(app) }.start()
    }

    /** התקנה והפעלה מחדש. אפשרי רק אחרי שההורדה הסתיימה. */
    @Synchronized
    fun install(ctx: Context) {
        if (_ui.value != Ui.Ready) return
        val app = ctx.applicationContext
        _ui.value = Ui.Installing
        Thread { installNow(app) }.start()
    }

    /** ביטול אחרי כישלון: משחרר את המסך. */
    fun cancel(activity: android.app.Activity?, ctx: Context) {
        if (_ui.value !is Ui.Failed) return
        unlockScreen(ctx.applicationContext, activity)
        _ui.value = Ui.Idle
    }

    internal fun installFailed(ctx: Context, message: String) {
        sp(ctx).edit().remove("reboot_after").remove("from_version").commit()
        restoreInstallBlocks(ctx)
        EventLog.warn(ctx, "Update", message)
        _ui.value = Ui.Failed(message)
    }

    private fun apkFile(ctx: Context) = File(ctx.cacheDir, "update.apk")

    /** מוריד את העדכון לקובץ זמני. מחזיר את המצב הבא: מוכן או נכשל. */
    private fun download(ctx: Context): Ui {
        val prefs = Prefs(ctx)
        val base = prefs.serverUrl
        val token = prefs.deviceToken
        if (base == null || token == null) return Ui.Failed("המכשיר עוד לא מחובר לשרת")
        val file = apkFile(ctx)
        return try {
            val c = (URL("$base/api/device/app/apk").openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000; readTimeout = 120000
                setRequestProperty("Authorization", "Bearer $token")
            }
            val code = c.responseCode
            if (code !in 200..299) { c.disconnect(); return Ui.Failed("השרת לא החזיר את העדכון (HTTP $code)") }
            val total = c.contentLengthLong
            var done = 0L; var lastPct = -1
            c.inputStream.use { inp ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; _ui.value = Ui.Downloading(pct) }
                        }
                    }
                }
            }
            c.disconnect()
            if (done == 0L || (total > 0 && done != total)) return Ui.Failed("ההורדה נקטעה. מנסים שוב.")
            Ui.Ready
        } catch (e: Exception) {
            EventLog.warn(ctx, "Update", "הורדה נכשלה: ${e.message}")
            Ui.Failed("ההורדה נכשלה. בודקים את האינטרנט ומנסים שוב.")
        }
    }

    /**
     * מתקין את הקובץ שהורד. בהצלחה המערכת סוגרת את האפליקציה, והגרסה החדשה משלימה את העדכון (finishUpdate).
     * הדגלים נשמרים ב-commit ולא ב-apply: התהליך נהרג בהתקנה, ושמירה ברקע הייתה עלולה ללכת לאיבוד.
     */
    @Volatile private var attempt = 0

    private fun installNow(ctx: Context) {
        val mine = ++attempt
        val file = apkFile(ctx)
        if (!file.exists()) { installFailed(ctx, "קובץ העדכון חסר. מורידים שוב."); return }
        try {
            // מחכים שסנכרון שרץ עכשיו יסתיים, ומכאן ואילך סנכרון לא רץ (busy) — אחרת ההגבלות
            // שמורדות לרגע היו מדווחות לאתר ככבויות
            synchronized(com.kosherride.filter.sync.SyncWorker.SYNC_LOCK) {
                sp(ctx).edit().putBoolean("reboot_after", true).putString("from_version", currentVersion(ctx)).commit()
            }
            liftInstallBlocks(ctx)
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                .apply {
                    setAppPackageName(ctx.packageName)
                    if (android.os.Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                s.openWrite("update.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                val pi = PendingIntent.getBroadcast(
                    ctx, id, Intent(ctx, InstallResultReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                EventLog.info(ctx, "Update", "מתקין עדכון מגרסה ${currentVersion(ctx)}")
                s.commit(pi.intentSender)
            }
            // הצלחה הורגת את התהליך הזה. אם אחרי 3 דקות אנחנו עדיין כאן, המערכת לא ענתה — לא משאירים מסך נעול
            // (attempt: ניסיון ישן לא מפיל ניסיון חוזר שכבר התחיל)
            Thread.sleep(180_000)
            if (attempt == mine && _ui.value == Ui.Installing) installFailed(ctx, "המערכת לא השלימה את ההתקנה. מנסים שוב.")
        } catch (e: Exception) {
            installFailed(ctx, "ההתקנה נכשלה: ${e.message}")
        }
    }

    /** התקנה באמצע, או שעוד לא הוחזר מה שהורד בשבילה: לא מסנכרנים ולא מדווחים מצב זמני. */
    fun busy(ctx: Context): Boolean = sp(ctx).let {
        it.getBoolean("reboot_after", false) || it.contains("lifted") || it.getBoolean("lockdown", false) || it.getBoolean("play_suspended", false)
    }

    /** נשאר משהו להחזיר אחרי עדכון (כולל נעילת מסך). */
    fun needsRecovery(ctx: Context): Boolean = !active && (busy(ctx) || sp(ctx).getBoolean("locked", false))

    @Volatile private var rebooting = false

    /**
     * השלמת העדכון בגרסה החדשה. נקרא מכמה מקומות (הודעת המערכת, תוצאת ההתקנה, פתיחת האפליקציה),
     * והראשון שמגיע מבצע. מחזיר true אם המכשיר בדרך להפעלה מחדש.
     * לפני ההפעלה מחדש חוזרת רק הגבלת ההתקנות; שורת המצב, Play וחסימת הגלישה נשארות חסומות
     * עד שהמכשיר עולה (recoverIfStuck ב-BootReceiver).
     */
    @Synchronized
    fun finishUpdate(ctx: Context): Boolean {
        if (rebooting) return true
        val s = sp(ctx)
        if (s.getBoolean("reboot_after", false)) {
            s.edit().remove("reboot_after").remove("from_version").commit()
            restoreLifted(ctx)
            rebooting = true
            val ok = runCatching { dpmOf(ctx).reboot(adminOf(ctx)) }
                .onFailure { EventLog.warn(ctx, "Update", "הפעלה מחדש לא הצליחה: ${it.message}") }.isSuccess
            if (ok) return true
            rebooting = false
        }
        restoreInstallBlocks(ctx)
        if (s.getBoolean("locked", false)) unlockScreen(ctx)
        return false
    }

    // ---------------- נעילת המסך בזמן העדכון ----------------

    private const val PLAY = "com.android.vending"

    private fun dpmOf(ctx: Context) = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
    private fun adminOf(ctx: Context) = com.kosherride.filter.admin.AdminReceiver.component(ctx)

    /**
     * נועל את האפליקציה על המסך ומשבית את שורת המצב: אי אפשר לצאת עד שהעדכון נגמר.
     * נשמר מה היה לפני כן, כדי להחזיר בדיוק.
     */
    fun lockScreen(activity: android.app.Activity) {
        val ctx = activity.applicationContext
        val dpm = dpmOf(ctx)
        if (!dpm.isDeviceOwnerApp(ctx.packageName)) return
        val admin = adminOf(ctx)
        sp(ctx).edit().putBoolean("locked", true).commit()
        runCatching {
            dpm.setLockTaskPackages(admin, arrayOf(ctx.packageName))
            if (android.os.Build.VERSION.SDK_INT >= 28) dpm.setLockTaskFeatures(admin, android.app.admin.DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
            activity.startLockTask()
        }.onFailure { EventLog.warn(ctx, "Update", "נעילת מסך נכשלה: ${it.message}") }
        runCatching { dpm.setStatusBarDisabled(admin, true) }
    }

    /** ביטול הנעילה (ביטול לפני ההתקנה, או אחרי העדכון). שורת המצב חוזרת להגדרה שבהגבלות. */
    fun unlockScreen(ctx: Context, activity: android.app.Activity? = null) {
        val dpm = dpmOf(ctx)
        if (!dpm.isDeviceOwnerApp(ctx.packageName)) return
        val admin = adminOf(ctx)
        activity?.let { a -> runCatching { a.stopLockTask() } }
        runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
        val keepBarBlocked = ctx.getSharedPreferences("kosherride_restrict", Context.MODE_PRIVATE).getBoolean("statusbar", false)
        runCatching { dpm.setStatusBarDisabled(admin, keepBarBlocked) }
        sp(ctx).edit().remove("locked").apply()
    }

    // ההגבלה "התקנת אפליקציות" חוסמת גם את מנהלת המכשיר עצמה. מורידים אותה לרגע ההתקנה בלבד,
    // ומחזירים מיד אחרי (בהצלחה, בכישלון, ואחרי שהאפליקציה עולה מחדש).
    private val BLOCKS = listOf(android.os.UserManager.DISALLOW_INSTALL_APPS)

    private fun liftInstallBlocks(ctx: Context) {
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(ctx.packageName)) return
        // בזמן ההתקנה חומת האש נעצרת לכמה שניות. Lockdown חוסם בזמן הזה את כל הגלישה במקום שתהיה פתוחה.
        // נרשם בדגל ולא נבדק מול המערכת, כי באנדרואיד 8–9 אי אפשר לשאול אותה אם Lockdown פעיל. מוסר ב-restoreInstallBlocks.
        if (Prefs(ctx).firewallEnabled) runCatching {
            sp(ctx).edit().putBoolean("lockdown", true).commit()
            dpm.setAlwaysOnVpnPackage(adminOf(ctx), ctx.packageName, true)
            EventLog.info(ctx, "Update", "חסימת גלישה מלאה בזמן ההתקנה")
        }.onFailure { EventLog.warn(ctx, "Update", "חסימת הגלישה נכשלה: ${it.message}") }
        val um = ctx.getSystemService(Context.USER_SERVICE) as android.os.UserManager
        val admin = com.kosherride.filter.admin.AdminReceiver.component(ctx)
        // חנות Play מושעית בזמן ההתקנה, כדי שלא תתקין או תעדכן שום דבר אחר בשניות האלה
        runCatching {
            ctx.packageManager.getPackageInfo(PLAY, 0)
            if (!dpm.isPackageSuspended(admin, PLAY)) {
                sp(ctx).edit().putBoolean("play_suspended", true).commit()
                dpm.setPackagesSuspended(admin, arrayOf(PLAY), true)
            }
        }
        // "מקורות לא מוכרים" נשאר חסום; רק "התקנת אפליקציות" (שחוסמת גם אותנו) מורדת
        val lifted = BLOCKS.filter { runCatching { um.hasUserRestriction(it) }.getOrDefault(false) }
        if (lifted.isEmpty()) return
        sp(ctx).edit().putString("lifted", lifted.joinToString(",")).commit()
        lifted.forEach { runCatching { dpm.clearUserRestriction(admin, it) } }
    }

    /** מחזיר הגבלות התקנה שהורדו לצורך העדכון. בטוח לקרוא כמה פעמים. */
    fun restoreInstallBlocks(ctx: Context) {
        if (sp(ctx).getBoolean("lockdown", false)) {
            runCatching { dpmOf(ctx).setAlwaysOnVpnPackage(adminOf(ctx), ctx.packageName, false) }
            sp(ctx).edit().remove("lockdown").apply()
        }
        if (sp(ctx).getBoolean("play_suspended", false)) {
            runCatching { dpmOf(ctx).setPackagesSuspended(adminOf(ctx), arrayOf(PLAY), false) }
            sp(ctx).edit().remove("play_suspended").apply()
        }
        restoreLifted(ctx)
        // אחרון: רק כשהעדכון כבר לא מסומן כפעיל אפשר להחזיר את "ניתוק מלא של אפליקציות חסומות"
        runCatching { com.kosherride.filter.firewall.FirewallController(ctx).fixLockdown() }
    }

    private fun restoreLifted(ctx: Context) {
        val lifted = sp(ctx).getString("lifted", null)?.split(",")?.filter { it.isNotBlank() } ?: return
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        if (dpm.isDeviceOwnerApp(ctx.packageName)) {
            val admin = com.kosherride.filter.admin.AdminReceiver.component(ctx)
            lifted.forEach { runCatching { dpm.addUserRestriction(admin, it) } }
        }
        sp(ctx).edit().remove("lifted").commit()
    }

    /**
     * גיבוי: העדכון נקטע (קריסה, כיבוי) ונשארו נעילה או הגבלות מורדות — מחזירים הכול.
     * נקרא בפתיחת האפליקציה ואחרי הפעלה מחדש. בזמן עדכון שרץ עכשיו לא עושים כלום.
     */
    @Synchronized
    fun recoverIfStuck(ctx: Context, afterBoot: Boolean) {
        if (active || rebooting) return
        val s = sp(ctx)
        // הגרסה החדשה נפתחה לפני הודעת המערכת על העדכון: משלימים אותו כאן, כולל ההפעלה מחדש
        val from = s.getString("from_version", null)
        if (!afterBoot && s.getBoolean("reboot_after", false) && from != currentVersion(ctx)) { finishUpdate(ctx); return }
        s.edit().remove("reboot_after").remove("from_version").commit()
        // Lockdown שנשאר מהעדכון מוסר גם אם לא היו הגבלות להחזיר
        restoreInstallBlocks(ctx)
        if (s.getBoolean("locked", false)) unlockScreen(ctx)
        apkFile(ctx).delete()
    }
}

/** תוצאת ההתקנה מהמערכת. בהצלחה האפליקציה נסגרת ונפתחת מחדש, ולכן כאן מטפלים בעיקר בכישלון. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                EventLog.info(ctx, "Update", "העדכון הותקן")
                AppUpdater.finishUpdate(ctx)
            }
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // המסך נעול, ולכן חלון אישור של המערכת לא יכול להיפתח. מבטלים במקום להיתקע.
                val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                runCatching { ctx.packageManager.packageInstaller.abandonSession(id) }
                AppUpdater.installFailed(ctx, "המכשיר הזה דורש אישור ידני להתקנה. מתקינים את הגרסה החדשה ידנית.")
            }
            else -> {
                val text = when (status) {
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "העדכון לא מתאים לאפליקציה שמותקנת (חתימה שונה)"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "אין מספיק מקום במכשיר"
                    else -> "ההתקנה נכשלה" + (msg?.let { ": $it" } ?: "")
                }
                AppUpdater.installFailed(ctx, text)
            }
        }
    }
}

/** אחרי שהעדכון הותקן: מפעילים מחדש את השירותים ופותחים את האפליקציה. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        EventLog.info(ctx, "Update", "עודכן לגרסה ${AppUpdater.currentVersion(ctx)}")
        runCatching { com.kosherride.filter.restrictions.RestrictionsManager(ctx).clearRemovedOnce() }
        // העדכון נעשה מכפתור "הפעלה מחדש": המכשיר מופעל מחדש, ואין מה להמשיך כאן
        if (AppUpdater.finishUpdate(ctx)) return
        // התקנה ידנית: מחזירים את חומת האש והשירותים לפעולה
        if (Prefs(ctx).firewallEnabled) runCatching {
            ctx.startService(Intent(ctx, com.kosherride.filter.firewall.FirewallVpnService::class.java)
                .setAction(com.kosherride.filter.firewall.FirewallVpnService.ACTION_START))
        }
        runCatching { com.kosherride.filter.sync.SyncScheduler.now(ctx) }
        runCatching { com.kosherride.filter.watermark.WatermarkController.sync(ctx) }
        runCatching {
            ctx.startActivity(
                Intent(ctx, com.kosherride.filter.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
