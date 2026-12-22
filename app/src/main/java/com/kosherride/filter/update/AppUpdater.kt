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
     * שואל את השרת מה הגרסה האחרונה. רץ ברקע; לא יותר מפעם בשעה אלא אם force.
     * מחזיר את הגרסה החדשה אם יש, אחרת null.
     */
    fun check(ctx: Context, force: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!force && now - sp(ctx).getLong("checked_at", 0) < 60 * 60 * 1000L) return available(ctx)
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

    sealed class Progress {
        data class Downloading(val percent: Int) : Progress()
        object Installing : Progress()
        data class Failed(val message: String) : Progress()
    }

    private fun apkFile(ctx: Context) = File(ctx.cacheDir, "update.apk")

    /** מוריד את העדכון לקובץ זמני. רץ ברקע. מחזיר true כשהקובץ מוכן להתקנה. */
    fun download(ctx: Context, onProgress: (Progress) -> Unit): Boolean {
        val prefs = Prefs(ctx)
        val base = prefs.serverUrl
        val token = prefs.deviceToken
        if (base == null || token == null) { onProgress(Progress.Failed("המכשיר עוד לא מחובר לשרת")); return false }
        val file = apkFile(ctx)
        return try {
            val c = (URL("$base/api/device/app/apk").openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000; readTimeout = 120000
                setRequestProperty("Authorization", "Bearer $token")
            }
            if (c.responseCode !in 200..299) { c.disconnect(); onProgress(Progress.Failed("השרת לא החזיר את העדכון (HTTP ${c.responseCode})")); return false }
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
                            if (pct != lastPct) { lastPct = pct; onProgress(Progress.Downloading(pct)) }
                        }
                    }
                }
            }
            c.disconnect()
            if (total > 0 && done != total) { onProgress(Progress.Failed("ההורדה נקטעה. מנסים שוב.")); return false }
            true
        } catch (e: Exception) {
            EventLog.warn(ctx, "Update", "הורדה נכשלה: ${e.message}")
            onProgress(Progress.Failed("ההורדה נכשלה. בודקים את האינטרנט ומנסים שוב.")); false
        }
    }

    /**
     * מתקין את הקובץ שהורד. בהצלחה המערכת סוגרת את האפליקציה; הגרסה החדשה מחזירה את כל
     * ההגבלות ומפעילה מחדש את המכשיר (UpdateReceiver). רץ ברקע.
     */
    fun installAndReboot(ctx: Context, onProgress: (Progress) -> Unit) {
        val file = apkFile(ctx)
        if (!file.exists()) { onProgress(Progress.Failed("קובץ העדכון חסר. מורידים שוב.")); return }
        onProgress(Progress.Installing)
        sp(ctx).edit().putBoolean("reboot_after", true).apply()
        liftInstallBlocks(ctx)
        try {
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                .apply { setAppPackageName(ctx.packageName) }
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
        } catch (e: Exception) {
            sp(ctx).edit().remove("reboot_after").apply()
            restoreInstallBlocks(ctx)
            EventLog.warn(ctx, "Update", "התקנה נכשלה: ${e.message}")
            onProgress(Progress.Failed("ההתקנה נכשלה: ${e.message}"))
        }
    }

    /** האם אחרי ההתקנה צריך להפעיל מחדש את המכשיר (נקרא בגרסה החדשה). */
    internal fun takeRebootFlag(ctx: Context): Boolean {
        val v = sp(ctx).getBoolean("reboot_after", false)
        if (v) sp(ctx).edit().remove("reboot_after").apply()
        return v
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
        runCatching {
            dpm.setLockTaskPackages(admin, arrayOf(ctx.packageName))
            if (android.os.Build.VERSION.SDK_INT >= 28) dpm.setLockTaskFeatures(admin, android.app.admin.DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
            activity.startLockTask()
        }.onFailure { EventLog.warn(ctx, "Update", "נעילת מסך נכשלה: ${it.message}") }
        runCatching { dpm.setStatusBarDisabled(admin, true) }
        sp(ctx).edit().putBoolean("locked", true).apply()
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
        // הוא מוסר לבד כשהאפליקציה עולה מחדש (fixLockdown ב-UpdateReceiver וב-MainActivity).
        if (android.os.Build.VERSION.SDK_INT >= 29) runCatching {
            val admin0 = com.kosherride.filter.admin.AdminReceiver.component(ctx)
            if (dpm.getAlwaysOnVpnPackage(admin0) == ctx.packageName) {
                dpm.setAlwaysOnVpnPackage(admin0, ctx.packageName, true)
                EventLog.info(ctx, "Update", "חסימת גלישה מלאה בזמן ההתקנה")
            }
        }
        val um = ctx.getSystemService(Context.USER_SERVICE) as android.os.UserManager
        val admin = com.kosherride.filter.admin.AdminReceiver.component(ctx)
        // חנות Play מושעית בזמן ההתקנה, כדי שלא תתקין או תעדכן שום דבר אחר בשניות האלה
        runCatching {
            ctx.packageManager.getPackageInfo(PLAY, 0)
            if (!dpm.isPackageSuspended(admin, PLAY)) {
                dpm.setPackagesSuspended(admin, arrayOf(PLAY), true)
                sp(ctx).edit().putBoolean("play_suspended", true).apply()
            }
        }
        // "מקורות לא מוכרים" נשאר חסום; רק "התקנת אפליקציות" (שחוסמת גם אותנו) מורדת
        val lifted = BLOCKS.filter { runCatching { um.hasUserRestriction(it) }.getOrDefault(false) }
        if (lifted.isEmpty()) return
        sp(ctx).edit().putString("lifted", lifted.joinToString(",")).apply()
        lifted.forEach { runCatching { dpm.clearUserRestriction(admin, it) } }
    }

    /** מחזיר הגבלות התקנה שהורדו לצורך העדכון. בטוח לקרוא כמה פעמים. */
    fun restoreInstallBlocks(ctx: Context) {
        runCatching { com.kosherride.filter.firewall.FirewallController(ctx).fixLockdown() }
        if (sp(ctx).getBoolean("play_suspended", false)) {
            runCatching { dpmOf(ctx).setPackagesSuspended(adminOf(ctx), arrayOf(PLAY), false) }
            sp(ctx).edit().remove("play_suspended").apply()
        }
        val lifted = sp(ctx).getString("lifted", null)?.split(",")?.filter { it.isNotBlank() } ?: return
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        if (dpm.isDeviceOwnerApp(ctx.packageName)) {
            val admin = com.kosherride.filter.admin.AdminReceiver.component(ctx)
            lifted.forEach { runCatching { dpm.addUserRestriction(admin, it) } }
        }
        sp(ctx).edit().remove("lifted").apply()
    }

    /** הודעה אחרונה על כישלון התקנה (מוצגת במסך הפתיחה). */
    /**
     * גיבוי: אם האפליקציה נסגרה באמצע (קריסה, כיבוי) ונשארו נעילה או הגבלות מורדות — מחזירים הכול.
     * נקרא בפתיחת האפליקציה ואחרי הפעלה מחדש של המכשיר.
     */
    fun recoverIfStuck(ctx: Context) {
        val s = sp(ctx)
        if (s.contains("lifted") || s.getBoolean("play_suspended", false)) restoreInstallBlocks(ctx)
        if (s.getBoolean("locked", false)) unlockScreen(ctx)
        s.edit().remove("reboot_after").apply()
    }

    fun lastError(ctx: Context): String? = sp(ctx).getString("error", null)
    internal fun setError(ctx: Context, msg: String?) = sp(ctx).edit().putString("error", msg).apply()
}

/** תוצאת ההתקנה מהמערכת. בהצלחה האפליקציה נסגרת ונפתחת מחדש, ולכן כאן מטפלים בעיקר בכישלון. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdater.restoreInstallBlocks(ctx)
                AppUpdater.setError(ctx, null); EventLog.info(ctx, "Update", "העדכון הותקן")
            }
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // מכשיר בלי ניהול: המערכת מבקשת אישור. פותחים את חלון האישור.
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.let { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }
            else -> {
                AppUpdater.restoreInstallBlocks(ctx)
                val text = when (status) {
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "העדכון לא מתאים לאפליקציה שמותקנת (חתימה שונה)"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "אין מספיק מקום במכשיר"
                    else -> "ההתקנה נכשלה" + (msg?.let { ": $it" } ?: "")
                }
                AppUpdater.setError(ctx, text)
                EventLog.warn(ctx, "Update", text)
            }
        }
    }
}

/** אחרי שהעדכון הותקן: מפעילים מחדש את השירותים ופותחים את האפליקציה. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        AppUpdater.restoreInstallBlocks(ctx)
        AppUpdater.unlockScreen(ctx)
        runCatching { com.kosherride.filter.restrictions.RestrictionsManager(ctx).clearRemovedOnce() }
        EventLog.info(ctx, "Update", "עודכן לגרסה ${AppUpdater.currentVersion(ctx)}")
        // העדכון נעשה מכפתור "הפעלה מחדש": מפעילים מחדש את המכשיר (כל ההגבלות כבר הוחזרו)
        if (AppUpdater.takeRebootFlag(ctx)) {
            val ok = runCatching {
                (ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager)
                    .reboot(com.kosherride.filter.admin.AdminReceiver.component(ctx))
            }.isSuccess
            if (ok) return
            EventLog.warn(ctx, "Update", "הפעלה מחדש לא הצליחה; פותחים את האפליקציה")
        }
        runCatching { com.kosherride.filter.sync.SyncScheduler.now(ctx) }
        runCatching { com.kosherride.filter.firewall.FirewallController(ctx).fixLockdown() }
        runCatching { com.kosherride.filter.watermark.WatermarkController.sync(ctx) }
        runCatching {
            ctx.startActivity(
                Intent(ctx, com.kosherride.filter.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
