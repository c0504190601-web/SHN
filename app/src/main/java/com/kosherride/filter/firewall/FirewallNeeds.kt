package com.kosherride.filter.firewall

import android.content.Context
import com.kosherride.filter.apps.AppPolicyStore
import com.kosherride.filter.filter.AdBlocker
import com.kosherride.filter.filter.DomainStore
import com.kosherride.filter.filter.MapsFilter
import com.kosherride.filter.security.Prefs

/**
 * מה מההגדרות תלוי בחומת האש. בלעדיה המתג נראה דלוק, אבל שום דבר לא נחסם.
 * filter = עובד רק במצב "סינון אתרים". האחרים עובדים בשני המצבים.
 * הרשימה זהה לזו שבאתר (fwNeeds ב-app.js).
 */
object FirewallNeeds {
    data class Item(val text: String, val filter: Boolean)

    /** pending: לכלול אפליקציות חדשות שמחכות לאישור. דורש מעבר על כל המותקנות, ולכן רק לפני כיבוי. */
    fun list(ctx: Context, pending: Boolean = false): List<Item> {
        val apps = AppPolicyStore(ctx)
        val ds = DomainStore(ctx)
        val prefs = Prefs(ctx)
        val out = mutableListOf<Item>()
        fun count(n: Int, one: String, many: String) = if (n == 1) one else "$n $many"

        if (!apps.defaultAllow) out += Item("כל אפליקציה שלא אושרה חסומה לאינטרנט", false)
        else (apps.blockedPackages() - ctx.packageName).size.let {
            if (it > 0) out += Item(count(it, "אפליקציה אחת חסומה לאינטרנט", "אפליקציות חסומות לאינטרנט"), false)
        }
        if (pending) runCatching {
            com.kosherride.filter.apps.AppRepository(ctx).allPackageNames().count { it != ctx.packageName && apps.isPending(it) }
        }.getOrDefault(0).let { if (it > 0) out += Item(count(it, "אפליקציה חדשה אחת חסומה עד אישור", "אפליקציות חדשות חסומות עד אישור"), false) }
        if (prefs.firewallEnabled && prefs.blockWholeDevice && !prefs.filterMode) out += Item("האינטרנט מנותק לכל האפליקציות", false)
        (apps.browserBlockedPackages() - ctx.packageName).size.let {
            if (it > 0) out += Item(count(it, "דפדפן פנימי חסום באפליקציה אחת", "אפליקציות עם דפדפן פנימי חסום"), true)
        }
        if (AdBlocker(ctx).enabled) out += Item("חסימת פרסומות", true)
        if (MapsFilter(ctx).enabled) out += Item("סינון גוגל מפות", true)
        if (ds.listMode == DomainStore.ListMode.ALLOW) out += Item("רק אתרים מותרים פתוחים", true)
        else ds.blocked().size.let { if (it > 0) out += Item(count(it, "אתר אחד חסום", "אתרים חסומים"), true) }
        return out
    }

    fun any(ctx: Context) = list(ctx).isNotEmpty()
    fun needsFilter(ctx: Context) = list(ctx).any { it.filter }
}
