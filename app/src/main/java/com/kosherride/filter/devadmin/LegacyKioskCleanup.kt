package com.kosherride.filter.devadmin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.kosherride.filter.admin.AdminReceiver
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.restrictions.RestrictionsManager

/**
 * הקיוסק הוסר מהאפליקציה (3.49). במכשירים שכבר היה בהם קיוסק נשארו הגדרות מערכת שלו:
 * מסך בית קבוע שמצביע על מסך שכבר לא קיים, רשימת Lock Task, ושירות נגישות למקשים.
 * כאן מנקים אותן פעם אחת. מצב התריס (חסום/פתוח) נשמר כפי שהיה, ועובר להגבלה "שורת מצב והתראות".
 */
object LegacyKioskCleanup {
    private const val FLAG = "kiosk_cleanup_v1"

    fun runOnce(ctx: Context) {
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences("kosherride_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean(FLAG, false)) return
        val dpm = app.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(app.packageName)) {
            // בלי Device Owner אין הגדרות מערכת לנקות; רק מסמנים שהניקוי בוצע
            clearLocalData(app)
            prefs.edit().putBoolean(FLAG, true).apply()
            return
        }
        val admin = AdminReceiver.component(app)
        fun step(name: String, block: () -> Unit) =
            runCatching(block).onFailure { EventLog.warn(app, "Cleanup", "$name: ${it.message}") }

        // מסך הבית חוזר להיות מסך הבית המקורי של המכשיר
        step("מסך בית") { dpm.clearPackagePersistentPreferredActivities(admin, app.packageName) }
        step("Lock Task") { dpm.setLockTaskPackages(admin, emptyArray()) }

        // התריס: "בלי תריס התראות" היה פעיל כברירת מחדל גם מחוץ לקיוסק — שומרים על אותו מצב
        val menu = app.getSharedPreferences("kosherride_menu", Context.MODE_PRIVATE)
        val wasNoShade = menu.getBoolean("opt_noShade", true)
        val rm = RestrictionsManager(app)
        // התקנה חדשה (שלא עודכנה מגרסה עם קיוסק): אין מה לשמר, ואסור לחסום את שורת המצב בלי שהמנהל ביקש
        val fresh = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime } }.getOrDefault(false)
        if (!fresh) rm.byId("statusbar")?.let { def ->
            val want = wasNoShade || rm.isApplied(def)
            step("שורת מצב") { rm.apply(def, want) }
        }

        // שירות המקשים של הקיוסק כבר לא קיים — מוציאים אותו מרשימת הנגישות
        step("נגישות") {
            val me = ComponentName(app.packageName, "com.kosherride.filter.kiosk.KeyFilterService").flattenToString()
            val cur = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            if (cur.split(':').contains(me)) {
                Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    cur.split(':').filter { it.isNotEmpty() && it != me }.joinToString(":"))
            }
        }

        clearLocalData(app)
        prefs.edit().putBoolean(FLAG, true).apply()
        EventLog.info(app, "Cleanup", "הגדרות הקיוסק הישן נוקו")
    }

    private fun clearLocalData(app: Context) {
        for (name in listOf("kosherride_menu", "kiosk_alarms", "kiosk_calendar")) {
            runCatching { app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().apply() }
        }
        runCatching {
            app.getSharedPreferences("kosherride_prefs", Context.MODE_PRIVATE).edit().remove("kiosk_enabled").apply()
            app.getSharedPreferences("kosherride_apps", Context.MODE_PRIVATE).edit().remove("on_home").apply()
        }
    }
}
