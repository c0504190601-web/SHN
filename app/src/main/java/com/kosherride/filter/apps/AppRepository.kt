package com.kosherride.filter.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.kosherride.filter.model.AppInfo

/**
 * גילוי אפליקציות מותקנות דרך PackageManager.
 */
class AppRepository(private val ctx: Context) {

    private val pm = ctx.packageManager

    fun installedApps(): List<AppInfo> {
        val launchable = launchablePackages()
        // כולל אפליקציות מוסתרות: בלי MATCH_UNINSTALLED_PACKAGES אנדרואיד לא מחזיר אותן,
        // ואז אפליקציה שהוסתרה נעלמת מהרשימה (גם מ"מנוהלות") ואי אפשר להחזיר אותה.
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA or PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .filter { (it.flags and ApplicationInfo.FLAG_INSTALLED) != 0 }
        return apps.map { ai ->
            AppInfo(
                packageName = ai.packageName,
                label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName),
                isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                launchable = launchable.contains(ai.packageName)
            )
        }.sortedBy { it.label.lowercase() }
    }

    private fun launchablePackages(): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        return pm.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.toSet()
    }

    /** כל החבילות, כולל מוסתרות (אחרת אפליקציה שהוסתרה ואז הוחזרה נחשבת "חדשה" ונחסמת). */
    fun allPackageNames(): Set<String> =
        pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .filter { (it.flags and ApplicationInfo.FLAG_INSTALLED) != 0 }
            .map { it.packageName }.toSet()
}
