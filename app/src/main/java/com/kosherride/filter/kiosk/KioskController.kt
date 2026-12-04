package com.kosherride.filter.kiosk

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.kosherride.filter.admin.AdminReceiver
import com.kosherride.filter.apps.AppPolicyStore
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.restrictions.RestrictionsManager
import com.kosherride.filter.security.Prefs

/**
 * ניהול מצב קיוסק:
 * - הגדרת KioskActivity כמסך הבית (Launcher) דרך Device Owner, בלי שאלה למשתמש.
 * - הגדרת רשימת אפליקציות מותרות ל-Lock Task.
 * - הדלקה/כיבוי שמורים ומוחלים גם לאחר אתחול.
 */
class KioskController(private val ctx: Context) {

    private val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val admin = AdminReceiver.component(ctx)
    private val prefs = Prefs(ctx)
    private val store = AppPolicyStore(ctx)

    /** כיבוי המסך (נעילה) — מורשה ל-Device Owner. */
    /** מכבה את המסך. מחזיר תיאור מה נעשה (ליומן). */
    fun lockScreen(): String {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val err = runCatching { dpm.lockNow(); null }.getOrElse { it.javaClass.simpleName + ": " + it.message }
        if (err == null) {
            // אם המסך עדיין דלוק אחרי רגע — גיבוי: תפוגת מסך של שנייה אחת עד שהוא נכבה
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (pm.isInteractive) {
                    runCatching { dpm.setMaximumTimeToLock(admin, 1000L) }
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ restoreScreenTimeout() }, 8000)
                }
            }, 700)
            return "lockNow נשלח"
        }
        if (KeyFilterService.instance?.lockScreen() == true) return "נכבה דרך נגישות (lockNow נכשל: $err)"
        runCatching { dpm.setMaximumTimeToLock(admin, 1000L) }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ restoreScreenTimeout() }, 8000)
        return "גיבוי תפוגת מסך (lockNow נכשל: $err)"
    }

    fun restoreScreenTimeout() { runCatching { dpm.setMaximumTimeToLock(admin, 0L) } }

    fun isDeviceOwner() = dpm.isDeviceOwnerApp(ctx.packageName)
    fun isEnabled() = prefs.kioskEnabled

    /** אפליקציית הניהול + האפליקציות שבתפריט + אפליקציות שסומנו כמותרות בקיוסק. */
    fun lockTaskPackages(): Array<String> =
        (setOf(ctx.packageName) + MenuStore(ctx).assignedPackages() + store.homePackages() + phonePackages()).toTypedArray()

    /** חבילות הטלפון (מסך שיחה נכנסת/יוצאת) חייבות להיות מותרות ב-Lock Task, אחרת השיחה לא תוצג. */
    private fun phonePackages(): Set<String> = runCatching {
        val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager
        setOfNotNull(tm.defaultDialerPackage, tm.systemDialerPackage)
    }.getOrDefault(emptySet())

    fun refreshLockTaskPackages() {
        if (isDeviceOwner() && isEnabled()) {
            runCatching { dpm.setLockTaskPackages(admin, lockTaskPackages()) }
            if (!KioskActivity.maintenance) blockShade()
        }
    }

    /**
     * ביטול תריס ההתראות בזמן קיוסק:
     * - ב-Lock Task (Android 9+) מאפשרים רק כפתור בית, תפריט כיבוי ושעון/סוללה — בלי התראות.
     * - מחוץ ל-Lock Task שורת המצב מנוטרלת, כך שאי אפשר למשוך את התריס.
     */
    fun blockShade() {
        if (!isDeviceOwner()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                dpm.setLockTaskFeatures(
                    admin,
                    DevicePolicyManager.LOCK_TASK_FEATURE_HOME or
                        DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or
                        DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO
                )
            }.onFailure { EventLog.warn(ctx, "Kiosk", "הגדרת מצב נעילה נכשלה: ${it.message}") }
        }
        runCatching { dpm.setStatusBarDisabled(admin, true) }
            .onFailure { EventLog.warn(ctx, "Kiosk", "חסימת התריס נכשלה: ${it.message}") }
    }

    /** מחזיר את שורת המצב לפי ההגבלה 'שורת מצב והתראות' שהמנהל בחר. */
    fun restoreShade() {
        if (!isDeviceOwner()) return
        val rm = RestrictionsManager(ctx)
        val keepBlocked = MenuStore(ctx).noShade || (rm.byId("statusbar")?.let { rm.isApplied(it) } ?: false)
        runCatching { dpm.setStatusBarDisabled(admin, keepBlocked) }
    }

    /** נותן בשקט את הרשאת קודי החיוג (*456# / #456*). דורש Device Owner. */
    fun grantDialCodePermission() {
        syncHomeComponent()
        if (!isDeviceOwner()) return
        enableKeyService()
        runCatching {
            dpm.setPermissionGrantState(
                admin, ctx.packageName, android.Manifest.permission.PROCESS_OUTGOING_CALLS,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
            )
            dpm.setPermissionGrantState(
                admin, ctx.packageName, android.Manifest.permission.CALL_PHONE,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
            )
            for (perm in listOf(android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.WRITE_CONTACTS,
                android.Manifest.permission.READ_CALL_LOG, android.Manifest.permission.WRITE_CALL_LOG,
                android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.BLUETOOTH_SCAN)) {
                dpm.setPermissionGrantState(admin, ctx.packageName, perm, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            }
        }
    }

    /**
     * מפעיל את שירות סינון המקשים (נגישות) בלי מגע משתמש. דורש WRITE_SECURE_SETTINGS:
     * ניתן להעניק אותה פעם אחת ב-adb:  pm grant com.kosherride.filter android.permission.WRITE_SECURE_SETTINGS
     */
    fun enableKeyService() {
        runCatching {
            if (isDeviceOwner()) runCatching {
                dpm.setPermissionGrantState(admin, ctx.packageName, android.Manifest.permission.WRITE_SECURE_SETTINGS, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            }
            val me = ComponentName(ctx, KeyFilterService::class.java).flattenToString()
            val cr = ctx.contentResolver
            val cur = android.provider.Settings.Secure.getString(cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            if (!cur.split(':').contains(me)) {
                android.provider.Settings.Secure.putString(cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, if (cur.isEmpty()) me else "$cur:$me")
            }
            android.provider.Settings.Secure.putInt(cr, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }.onFailure { EventLog.warn(ctx, "Kiosk", "הפעלת שירות המקשים נכשלה: ${it.message}") }
    }

    /** מחיל את מצב התריס הנכון לפי המצב הנוכחי (קיוסק פעיל / רגיל). */
    fun applyShade() {
        if (isEnabled() && !KioskActivity.maintenance) blockShade() else restoreShade()
    }

    /**
     * מסך הקיוסק מוצע כ"מסך בית" רק כשהקיוסק פעיל. כשהוא כבוי הרכיב מושבת, כך שהמערכת חוזרת למסך הבית המקורי
     * (ובלי לשאול איזה מסך בית לבחור).
     */
    fun syncHomeComponent() {
        runCatching {
            ctx.packageManager.setComponentEnabledSetting(
                ComponentName(ctx, KioskActivity::class.java),
                if (isEnabled()) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                android.content.pm.PackageManager.DONT_KILL_APP
            )
        }
    }

    fun enable(): String {
        prefs.kioskEnabled = true
        syncHomeComponent()
        if (!isDeviceOwner()) {
            EventLog.warn(ctx, "Kiosk", "קיוסק הופעל ללא Device Owner — נעילה חלקית בלבד")
            return "קיוסק הופעל, אך ללא Device Owner הנעילה חלקית"
        }
        return try {
            dpm.setLockTaskPackages(admin, lockTaskPackages())
            val f = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addPersistentPreferredActivity(
                admin, f, ComponentName(ctx, KioskActivity::class.java)
            )
            blockShade()
            EventLog.info(ctx, "Kiosk", "קיוסק הופעל והוגדר כמסך הבית")
            "קיוסק פעיל — המכשיר ייפתח למסך הקיוסק"
        } catch (e: Exception) {
            EventLog.error(ctx, "Kiosk", "כשל הפעלת קיוסק: ${e.message}")
            "שגיאה בהפעלת קיוסק: ${e.message}"
        }
    }

    fun disable(): String {
        prefs.kioskEnabled = false
        if (isDeviceOwner()) {
            runCatching { dpm.clearPackagePersistentPreferredActivities(admin, ctx.packageName) }
            runCatching { dpm.setLockTaskPackages(admin, arrayOf(ctx.packageName)) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching {
                    dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS)
                }
            }
            restoreShade()
        }
        syncHomeComponent()
        EventLog.info(ctx, "Kiosk", "קיוסק כובה")
        return "קיוסק כובה — מסך הבית הרגיל חוזר"
    }

    fun openKiosk() {
        ctx.startActivity(
            Intent(ctx, KioskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
