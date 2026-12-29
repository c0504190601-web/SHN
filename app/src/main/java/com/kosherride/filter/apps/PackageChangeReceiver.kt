package com.kosherride.filter.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.kosherride.filter.log.EventLog

/**
 * התקנה והסרה של אפליקציות.
 * מאנדרואיד 8 המערכת לא שולחת את ההודעות האלה לרכיב שרשום במניפסט, ולכן הרכיב נרשם
 * מתוך השירות הקבוע (WatermarkService) שרץ כל עוד האפליקציה מנהלת את המכשיר.
 *
 * אפליקציה חדשה חסומה לאינטרנט עד אישור (AppPolicyStore.isPending) — כאן רק נרשם ביומן
 * ומדווחים לאתר מיד, כדי שהמנהל יראה אותה בלי לחכות לסנכרון הבא.
 */
class PackageChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return // עדכון גרסה, לא התקנה חדשה
        when (intent.action) {
            // אנדרואיד שולח את אותן הודעות גם בהסתרה ובביטול הסתרה. ביומן נרשמות רק התקנה והסרה אמיתיות
            Intent.ACTION_PACKAGE_ADDED ->
                if (runCatching { AppPolicyStore(context).isPending(pkg) }.getOrDefault(true))
                    EventLog.warn(context, "PackageChange", "אפליקציה חדשה ממתינה לאישור: $pkg")
            Intent.ACTION_PACKAGE_REMOVED ->
                if (runCatching { pkg !in AppRepository(context).allPackageNames() }.getOrDefault(true))
                    EventLog.info(context, "PackageChange", "אפליקציה הוסרה: $pkg")
            else -> return
        }
        // כללים שנשמרו לאפליקציה הזו לפני שהותקנה
        if (intent.action == Intent.ACTION_PACKAGE_ADDED) runCatching { applyDeferred(context, pkg) }
        // רשימת האפליקציות שמחוץ למנהרה נקבעת כשהיא עולה, ולכן בונים אותה מחדש אחרי כל התקנה
        if (intent.action == Intent.ACTION_PACKAGE_ADDED) runCatching {
            val fw = com.kosherride.filter.firewall.FirewallController(context)
            if (fw.isRunning() && (!fw.filterMode() || com.kosherride.filter.security.Prefs(context).strictApps)) fw.rebuild()
            if (AppPolicyStore(context).isPending(pkg)) fw.onNewAppPending()
        }
        runCatching { com.kosherride.filter.sync.SyncScheduler.now(context) }
    }

    companion object {
        private fun applyDeferred(ctx: Context, pkg: String) {
            val mgr = AppManager(ctx)
            val rules = AppPolicyStore(ctx).takeDeferred(pkg)
            // השעיה לפני הסתרה: אנדרואיד לא משעה אפליקציה מוסתרת
            if ("suspended" in rules) mgr.setSuspended(pkg, true)
            if ("noUninstall" in rules) mgr.setUninstallBlocked(pkg, true)
            if ("hidden" in rules) mgr.setHidden(pkg, true)
        }

        /** משלים התקנות שההודעה עליהן לא התקבלה (השירות לא רץ, או באמצע עדכון). נקרא כל כמה דקות. */
        fun catchUp(ctx: Context) {
            if (com.kosherride.filter.update.AppUpdater.busy(ctx)) return
            val store = AppPolicyStore(ctx)
            val installed = AppRepository(ctx).allPackageNames()
            store.deferredPackages().filter { it in installed }.forEach { runCatching { applyDeferred(ctx, it) } }
            if (installed.any { it != ctx.packageName && store.isPending(it) })
                com.kosherride.filter.firewall.FirewallController(ctx).onNewAppPending()
        }

        fun register(ctx: Context, receiver: PackageChangeReceiver) {
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            }
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
            else ctx.registerReceiver(receiver, f)
        }
    }
}
