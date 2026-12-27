package com.kosherride.filter.apps

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import com.kosherride.filter.admin.AdminReceiver
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.model.AppInfo
import com.kosherride.filter.model.AppPolicyState

/**
 * פעולות מדיניות על אפליקציות.
 * פעולות המערכת (הסתרה/השעיה/מניעת הסרה) דורשות Device Owner — אחרת מוחזר כישלון ברור.
 * מצב הרשת והדפדפן נשמרים מקומית ונאכפים ע"י חומת האש בשלב 3.
 */
class AppManager(private val ctx: Context) {

    private val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val admin = AdminReceiver.component(ctx)
    private val store = AppPolicyStore(ctx)
    private val pm = ctx.packageManager

    fun isDeviceOwner() = dpm.isDeviceOwnerApp(ctx.packageName)

    data class ActionResult(val ok: Boolean, val message: String)

    private fun requireDO(): ActionResult? =
        if (isDeviceOwner()) null else ActionResult(false, "הפעולה דורשת שניהול המכשיר יהיה מופעל.")

    /**
     * חבילות שאסור להסתיר או להשעות: האפליקציה עצמה, ממשק המערכת ומסך הבית הפעיל.
     * הסתרה של מסך הבית או של ממשק המערכת משאירה את הטלפון בלי מסך בית.
     */
    private fun protectedReason(pkg: String): String? {
        if (pkg == ctx.packageName) return "אי אפשר להסתיר או להשעות את נסיעה כשרה עצמה."
        if (pkg == "com.android.systemui") return "אי אפשר להסתיר או להשעות את ממשק המערכת."
        val home = runCatching {
            pm.resolveActivity(
                android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
            )?.activityInfo?.packageName
        }.getOrNull()
        val isHome = if (home != null && home != "android") pkg == home else {
            // לא נבחר מסך בית קבוע: מגנים על כל מסכי הבית, כי אי אפשר לדעת באיזה משתמשים
            runCatching {
                pm.queryIntentActivities(
                    android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0
                ).map { it.activityInfo.packageName }.filter { it != "com.android.settings" }
            }.getOrNull().orEmpty().contains(pkg)
        }
        if (isHome) return "זו אפליקציית מסך הבית של הטלפון. הסתרה או השעיה שלה ישאירו את הטלפון בלי מסך בית."
        return null
    }

    // --- הסתרה ---
    fun isHidden(pkg: String): Boolean =
        isDeviceOwner() && runCatching { dpm.isApplicationHidden(admin, pkg) }.getOrDefault(false)

    fun setHidden(pkg: String, hidden: Boolean): ActionResult {
        requireDO()?.let { return it }
        if (hidden) protectedReason(pkg)?.let { return ActionResult(false, it) }
        return try {
            val applied = dpm.setApplicationHidden(admin, pkg, hidden)
            if (applied) {
                EventLog.info(ctx, "AppManager", "${if (hidden) "הסתרה" else "ביטול הסתרה"}: $pkg")
                ActionResult(true, if (hidden) "האפליקציה הוסתרה" else "ההסתרה בוטלה")
            } else ActionResult(false, "המערכת לא אישרה את הפעולה. ייתכן שהאפליקציה מוגנת.")
        } catch (e: Exception) {
            ActionResult(false, "שגיאה: ${e.message}")
        }
    }

    // --- השעיה ---
    fun isSuspended(pkg: String): Boolean = runCatching {
        // באנדרואיד 8–9 אפשר לשאול רק דרך מנהל המכשיר. בלי זה אפליקציה מושעית נראתה שם כפעילה, ואי אפשר היה לבטל השעיה
        if (isDeviceOwner()) dpm.isPackageSuspended(admin, pkg)
        else if (Build.VERSION.SDK_INT >= 29) pm.isPackageSuspended(pkg) else false
    }.getOrDefault(false)

    fun setSuspended(pkg: String, suspended: Boolean): ActionResult {
        requireDO()?.let { return it }
        if (suspended) protectedReason(pkg)?.let { return ActionResult(false, it) }
        return try {
            // אנדרואיד לא משעה אפליקציה מוסתרת: מציגים לרגע, משעים ומסתירים שוב
            val wasHidden = isHidden(pkg)
            if (wasHidden) dpm.setApplicationHidden(admin, pkg, false)
            val failed = try { dpm.setPackagesSuspended(admin, arrayOf(pkg), suspended) }
                finally { if (wasHidden) dpm.setApplicationHidden(admin, pkg, true) }
            if (failed.isEmpty()) {
                EventLog.info(ctx, "AppManager", "${if (suspended) "השעיה" else "ביטול השעיה"}: $pkg")
                ActionResult(true, if (suspended) "האפליקציה הושעתה" else "ההשעיה בוטלה")
            } else ActionResult(false, "המערכת לא מאפשרת להשעות את האפליקציה הזו.")
        } catch (e: Exception) {
            ActionResult(false, "שגיאה: ${e.message}")
        }
    }

    // --- מניעת הסרה ---
    fun isUninstallBlocked(pkg: String): Boolean =
        isDeviceOwner() && runCatching { dpm.isUninstallBlocked(admin, pkg) }.getOrDefault(false)

    fun setUninstallBlocked(pkg: String, blocked: Boolean): ActionResult {
        requireDO()?.let { return it }
        return try {
            dpm.setUninstallBlocked(admin, pkg, blocked)
            val now = dpm.isUninstallBlocked(admin, pkg)
            if (now == blocked) {
                EventLog.info(ctx, "AppManager", "מניעת הסרה=$blocked: $pkg")
                ActionResult(true, if (blocked) "הסרה נחסמה" else "חסימת ההסרה בוטלה")
            } else ActionResult(false, "המערכת לא החילה את השינוי.")
        } catch (e: Exception) {
            ActionResult(false, "שגיאה: ${e.message}")
        }
    }

    // --- מדיניות מקומית (נאכפת בשלב 3) ---
    fun setNetAllowed(pkg: String, allowed: Boolean) {
        store.setNetAllowed(pkg, allowed)
        store.markKnown(pkg)
        EventLog.info(ctx, "AppManager", "אינטרנט=${if (allowed) "מותר" else "חסום"}: $pkg")
    }

    fun setInAppBrowserBlocked(pkg: String, blocked: Boolean) {
        store.setInAppBrowserBlocked(pkg, blocked)
        val ds = com.kosherride.filter.filter.DomainStore(ctx)
        if (blocked && ds.appAllowed(pkg).isEmpty()) ds.startLearning(pkg) // התחלה אוטומטית של למידה
        if (!blocked) ds.stopLearning(pkg)
    }
    fun approve(pkg: String) = store.approve(pkg)

    /** בונה מצב מלא לאפליקציה — מיזוג מצב מערכת אמיתי והעדפות מקומיות. */
    fun stateOf(info: AppInfo): AppPolicyState = AppPolicyState(
        info = info,
        hidden = isHidden(info.packageName),
        suspended = isSuspended(info.packageName),
        uninstallBlocked = isUninstallBlocked(info.packageName),
        netAllowed = store.isNetAllowed(info.packageName),
        inAppBrowserBlocked = store.isInAppBrowserBlocked(info.packageName),
        pendingApproval = store.isPending(info.packageName)
    )
}
