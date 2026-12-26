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
        if (intent.action == Intent.ACTION_PACKAGE_ADDED) runCatching {
            val mgr = AppManager(context)
            for (rule in AppPolicyStore(context).takeDeferred(pkg)) when (rule) {
                "hidden" -> mgr.setHidden(pkg, true)
                "suspended" -> mgr.setSuspended(pkg, true)
                "noUninstall" -> mgr.setUninstallBlocked(pkg, true)
            }
        }
        // במצב "חסימה לפי אפליקציה" המנהרה מנותבת לפי ה-UID של האפליקציות, שנקבע ברגע שהיא עלתה.
        // אפליקציה שמותקנת אחר כך (או מותקנת מחדש עם UID חדש) לא נכנסת למנהרה עד שבונים אותה מחדש.
        // לפני כן בנו מחדש רק לאפליקציה חדשה *מותרת* — וכך אפליקציה חדשה שאמורה להיחסם המשיכה לגלוש.
        // עכשיו בונים מחדש בכל התקנה במצב חסימה, בין שהאפליקציה מותרת ובין שהיא חסומה, כדי שהחסימה תתפוס מיד.
        if (intent.action == Intent.ACTION_PACKAGE_ADDED) runCatching {
            val fw = com.kosherride.filter.firewall.FirewallController(context)
            if (fw.isRunning() && !fw.filterMode()) fw.rebuild()
            if (AppPolicyStore(context).isPending(pkg)) fw.onNewAppPending()
        }
        runCatching { com.kosherride.filter.sync.SyncScheduler.now(context) }
    }

    companion object {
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
