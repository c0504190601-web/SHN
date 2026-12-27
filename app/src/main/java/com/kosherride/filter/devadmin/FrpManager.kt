package com.kosherride.filter.devadmin

import android.accounts.AccountManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.kosherride.filter.admin.AdminReceiver
import com.kosherride.filter.log.EventLog

/**
 * הגנת איפוס (FRP — Factory Reset Protection).
 *
 * המנהל מזין פשוט את כתובת חשבון ה-Google שלו (name@gmail.com). האפליקציה ממירה אותה
 * לבד למזהה הפנימי שהמערכת צריכה (דרך Google Play Services) — בלי מפתחות ובלי מזהים ידניים.
 *
 * אחרי איפוס להגדרות יצרן (גם דרך Recovery), המכשיר יבקש להתחבר עם אותו חשבון בלבד.
 *
 * דורש שירותי Google במכשיר, ושחשבון ה-Google מחובר במכשיר (הגדרות ← חשבונות).
 * מכשירים בלי Google (חלק מהמולטימדיות) לא תומכים — שם ההגנה היא "מניעת איפוס" בהגבלות.
 */
object FrpManager {
    private const val GMS = "com.google.android.gms"
    private const val GMS_KEY = "factoryResetProtectionAdmin"

    private fun sp(ctx: Context) = ctx.getSharedPreferences("kosherride_prefs", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = sp(ctx).getBoolean("frp_enabled", false)

    /** כתובות המייל שהמנהל בחר (מה שמוצג בכל מקום). */
    fun accounts(ctx: Context): List<String> =
        (sp(ctx).getString("frp_emails", "") ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /** האם במכשיר יש שירותי Google (תנאי ל-FRP). */
    fun hasGms(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(GMS, 0); true }.getOrDefault(false)

    /** חשבונות ה-Google שמחוברים כרגע במכשיר (לבחירה מהירה). */
    fun googleAccounts(ctx: Context): List<String> = runCatching {
        AccountManager.get(ctx).getAccountsByType("com.google").map { it.name }
    }.getOrDefault(emptyList())

    data class Status(val ok: Boolean, val message: String)

    /** שומר את כתובות המייל ומחיל. */
    fun set(ctx: Context, on: Boolean, emails: List<String>): Status {
        val clean = emails.map { it.trim() }.filter { it.contains("@") }.distinct()
        sp(ctx).edit().putBoolean("frp_enabled", on).putString("frp_emails", clean.joinToString(",")).apply()
        return apply(ctx)
    }

    /**
     * ממיר כתובת מייל למזהה החשבון שהמערכת צריכה, דרך Google Play Services (בעזרה של reflection,
     * כדי לא להוסיף תלות כבדה). עובד רק אם החשבון מחובר במכשיר. חייב לרוץ ברקע (לא בחוט הראשי).
     */
    private fun resolveLive(ctx: Context, email: String): String? = runCatching {
        val cls = Class.forName("com.google.android.gms.auth.GoogleAuthUtil")
        val m = cls.getMethod("getAccountId", Context::class.java, String::class.java)
        (m.invoke(null, ctx, email) as? String)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    // מטמון מייל→מזהה, כדי שאפשר יהיה להסיר את החשבון אחרי ההפעלה בלי לאבד את ההגנה
    private fun idCache(ctx: Context): MutableMap<String, String> {
        val out = HashMap<String, String>()
        (sp(ctx).getString("frp_idmap", "") ?: "").split(";").forEach {
            val p = it.split("=", limit = 2)
            if (p.size == 2 && p[0].isNotBlank() && p[1].isNotBlank()) out[p[0]] = p[1]
        }
        return out
    }

    private fun saveIdCache(ctx: Context, map: Map<String, String>) {
        sp(ctx).edit().putString("frp_idmap", map.entries.joinToString(";") { "${it.key}=${it.value}" }).apply()
    }

    /** מזהה החשבון: קודם מנסה מהמכשיר החי, אחרת מהמטמון (אם החשבון כבר הוסר). */
    private fun resolveId(ctx: Context, email: String): String? {
        val live = resolveLive(ctx, email)
        if (live != null) {
            val m = idCache(ctx); m[email] = live; saveIdCache(ctx, m)
            return live
        }
        return idCache(ctx)[email]
    }

    /** חשבונות שנבחרו אך עדיין לא אומתו (לא הומרו למזהה). */
    private fun unresolvedAccounts(ctx: Context): List<String> =
        (sp(ctx).getString("frp_unresolved", "") ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /** מחיל ושומר אם זה באמת הצליח במלואו, כדי שלא יוצג "פעיל" כשחלק מהחשבונות לא הוגן. */
    @Synchronized
    fun apply(ctx: Context): Status {
        val before = sp(ctx).getString("frp_last_msg", null)
        val r = applyNow(ctx)
        val partial = unresolvedAccounts(ctx).isNotEmpty()
        sp(ctx).edit()
            .putBoolean("frp_applied", r.ok && enabled(ctx) && !partial)
            .putString("frp_error", if (!r.ok || partial) r.message else null)
            .putString("frp_last_msg", r.message)
            .putLong("frp_tried_at", System.currentTimeMillis())
            .apply()
        // ניסיון חוזר עם אותה תוצאה לא ממלא את היומן
        if (r.message != before) if (r.ok) EventLog.info(ctx, "FRP", r.message) else EventLog.warn(ctx, "FRP", r.message)
        return r
    }

    /** ההגנה לא הוחלה במלואה, או שהכיבוי שלה נכשל: מנסים שוב, לכל היותר פעם בחצי שעה. נקרא בכל סנכרון, ברקע. */
    fun retryIfNeeded(ctx: Context) {
        val s = sp(ctx)
        val need = if (enabled(ctx)) accounts(ctx).isNotEmpty() && !s.getBoolean("frp_applied", false) else s.getBoolean("frp_off_failed", false)
        val since = System.currentTimeMillis() - s.getLong("frp_tried_at", 0L)
        if (need && (since < 0 || since > 30 * 60_000L)) apply(ctx)
    }

    private fun applyNow(ctx: Context): Status {
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = AdminReceiver.component(ctx)
        if (!dpm.isDeviceOwnerApp(ctx.packageName)) return Status(false, "דורש Device Owner")
        if (!hasGms(ctx)) return Status(false, "אין במכשיר שירותי Google, ולכן הגנת איפוס לא נתמכת. במקומה מדליקים בהגבלות את \"איפוס להגדרות יצרן\".")

        val on = enabled(ctx)
        val emails = accounts(ctx)
        if (on && emails.isEmpty()) return Status(false, "לא נבחר חשבון Google")

        // מאפשרים לאפליקציה לראות את החשבונות (Device Owner מעניק לעצמו את ההרשאה)
        runCatching {
            dpm.setPermissionGrantState(admin, ctx.packageName, android.Manifest.permission.GET_ACCOUNTS,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }

        // המרה: מייל → מזהה
        val ids = ArrayList<String>()
        val unresolved = ArrayList<String>()
        if (on) for (e in emails) {
            val id = resolveId(ctx, e)
            if (id != null) ids.add(id) else unresolved.add(e)
        }
        // נשמר לפני כל חזרה מכאן, אחרת נשאר שם של חשבון שכבר הוחלף
        sp(ctx).edit().putString("frp_unresolved", if (ids.isEmpty()) "" else unresolved.joinToString(",")).apply()
        if (on && ids.isEmpty())
            return Status(false, "לא ניתן לאמת את החשבון. ודא שחשבון ה-Google מחובר במכשיר (הגדרות ← חשבונות) ושיש אינטרנט.")

        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                val policy = if (on) android.app.admin.FactoryResetProtectionPolicy.Builder()
                    .setFactoryResetProtectionAccounts(ids)
                    .setFactoryResetProtectionEnabled(true)
                    .build() else null
                dpm.setFactoryResetProtectionPolicy(admin, policy)
            } else {
                val b = Bundle()
                if (on) b.putStringArray(GMS_KEY, ids.toTypedArray())
                dpm.setApplicationRestrictions(admin, GMS, b)
            }
            ctx.sendBroadcast(
                Intent("com.google.android.gms.auth.FRP_CONFIG_CHANGED")
                    .setPackage(GMS).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            )
            sp(ctx).edit().putBoolean("frp_off_failed", false).apply()
            val msg = when {
                !on -> "הגנת איפוס כבויה"
                unresolved.isEmpty() -> "הגנת איפוס פעילה (${ids.size} חשבונות)"
                else -> "פעיל ל-${ids.size} חשבונות. לא אומתו: ${unresolved.joinToString(", ")}"
            }
            Status(true, msg)
        } catch (e: UnsupportedOperationException) {
            Status(false, "המכשיר לא תומך ב-FRP. מומלץ להפעיל 'מניעת איפוס להגדרות יצרן'.")
        } catch (e: Exception) {
            if (!on) sp(ctx).edit().putBoolean("frp_off_failed", true).apply()
            Status(false, "החלה נכשלה: ${e.message}")
        }
    }

    /** תיאור מצב לתצוגה (אפליקציה/אתר). */
    fun describe(ctx: Context): String = when {
        !hasGms(ctx) -> "לא נתמך במכשיר (אין שירותי Google)"
        !enabled(ctx) && sp(ctx).getBoolean("frp_off_failed", false) -> "הכיבוי נכשל, וההגנה אולי עדיין פעילה. ננסה שוב."
        !enabled(ctx) -> "כבוי"
        accounts(ctx).isEmpty() -> "לא נבחר חשבון"
        unresolvedAccounts(ctx).isNotEmpty() -> "פעיל חלקית. לא אומתו: ${unresolvedAccounts(ctx).joinToString(", ")} (ודא שהחשבון מחובר במכשיר)"
        !sp(ctx).getBoolean("frp_applied", false) -> "לא פעיל עדיין. " + (sp(ctx).getString("frp_error", null) ?: "יוחל בסנכרון הבא.")
        else -> "פעיל (${accounts(ctx).joinToString(", ")})"
    }

    /** בהסרת ניהול: מבטל את ההגנה. */
    fun clear(ctx: Context) {
        sp(ctx).edit().putBoolean("frp_enabled", false).apply()
        runCatching { apply(ctx) }
    }
}
