package com.kosherride.filter.devadmin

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
 * אחרי איפוס להגדרות יצרן (גם דרך מצב Recovery), המכשיר יבקש להתחבר עם חשבון Google
 * של המנהל בלבד — כך אי אפשר לאפס ולהשתמש במכשיר בלי סינון.
 *
 * אנדרואיד 11+: FactoryResetProtectionPolicy (API רשמי של Device Owner).
 * אנדרואיד 8–10: הגבלות אפליקציה ל-Google Play Services (המנגנון הישן של Google).
 * דורש שבמכשיר יהיו שירותי Google ותמיכה ב-FRP. מכשירים בלי Google (חלק מהמולטימדיות ברכב)
 * לא תומכים — שם ההגנה היא "מניעת איפוס להגדרות יצרן" מתוך ההגדרות.
 */
object FrpManager {
    private const val GMS = "com.google.android.gms"
    private const val GMS_KEY = "factoryResetProtectionAdmin"

    private fun sp(ctx: Context) = ctx.getSharedPreferences("kosherride_prefs", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = sp(ctx).getBoolean("frp_enabled", false)
    fun accounts(ctx: Context): List<String> =
        (sp(ctx).getString("frp_accounts", "") ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /** האם במכשיר יש שירותי Google (תנאי ל-FRP). */
    fun hasGms(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(GMS, 0); true }.getOrDefault(false)

    data class Status(val ok: Boolean, val message: String)

    /** שומר ומחיל. accounts = מזהי חשבון Google (מספרים). */
    fun set(ctx: Context, on: Boolean, accounts: List<String>): Status {
        val ids = accounts.map { it.trim() }.filter { it.matches(Regex("\\d{5,30}")) }.distinct()
        sp(ctx).edit().putBoolean("frp_enabled", on).putString("frp_accounts", ids.joinToString(",")).apply()
        return apply(ctx)
    }

    fun apply(ctx: Context): Status {
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = AdminReceiver.component(ctx)
        if (!dpm.isDeviceOwnerApp(ctx.packageName)) return Status(false, "דורש Device Owner")
        val on = enabled(ctx)
        val ids = accounts(ctx)
        if (on && ids.isEmpty()) return Status(false, "לא הוזן מזהה חשבון Google")
        if (!hasGms(ctx)) return Status(false, "אין במכשיר שירותי Google — FRP לא נתמך. מומלץ להפעיל 'מניעת איפוס להגדרות יצרן'.")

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
            // מודיעים ל-Google Play Services שההגדרה השתנתה
            ctx.sendBroadcast(
                Intent("com.google.android.gms.auth.FRP_CONFIG_CHANGED")
                    .setPackage(GMS).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            )
            val msg = if (on) "הגנת איפוס פעילה (${ids.size} חשבונות)" else "הגנת איפוס כבויה"
            EventLog.info(ctx, "FRP", msg)
            Status(true, msg)
        } catch (e: UnsupportedOperationException) {
            Status(false, "המכשיר לא תומך ב-FRP. מומלץ להפעיל 'מניעת איפוס להגדרות יצרן'.")
        } catch (e: Exception) {
            EventLog.warn(ctx, "FRP", "החלה נכשלה: ${e.message}")
            Status(false, "החלה נכשלה: ${e.message}")
        }
    }

    /** תיאור מצב לתצוגה (אפליקציה/אתר). */
    fun describe(ctx: Context): String = when {
        !hasGms(ctx) -> "לא נתמך במכשיר (אין שירותי Google)"
        !enabled(ctx) -> "כבוי"
        accounts(ctx).isEmpty() -> "חסר מזהה חשבון"
        else -> "פעיל"
    }

    /** בהסרת ניהול: מבטל את ההגנה. */
    fun clear(ctx: Context) {
        sp(ctx).edit().putBoolean("frp_enabled", false).apply()
        runCatching { apply(ctx) }
    }
}
