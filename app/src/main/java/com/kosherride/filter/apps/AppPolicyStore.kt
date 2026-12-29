package com.kosherride.filter.apps

import android.content.Context

/**
 * העדפות מדיניות מקומיות לכל אפליקציה (נשמרות, נאכפות בשלבים הבאים):
 * - netAllowed: אילו אפליקציות מורשות לאינטרנט (ברירת מחדל: חסום)
 * - inAppBrowserBlocked: חסימת דפדפן פנימי לאפליקציה
 * - known: כל החבילות שנראו בעבר — לזיהוי אפליקציות חדשות
 */
class AppPolicyStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("kosherride_apps", Context.MODE_PRIVATE)

    private companion object { val LOCK = Any() }

    private fun getSet(key: String): MutableSet<String> =
        sp.getStringSet(key, emptySet())!!.toMutableSet()

    private fun putSet(key: String, v: Set<String>) =
        sp.edit().putStringSet(key, v).apply()

    /**
     * מצב ברירת מחדל לאינטרנט:
     *  true  — הכול מותר, חוץ מאפליקציות שנחסמו במפורש (ואפליקציות חדשות שממתינות לאישור).
     *  false — הכול חסום, חוץ מאפליקציות שאושרו במפורש.
     */
    var defaultAllow: Boolean
        get() = sp.getBoolean("default_allow", true)
        set(v) = sp.edit().putBoolean("default_allow", v).apply()

    fun isNetAllowed(pkg: String): Boolean =
        if (defaultAllow) !getSet("net_blocked").contains(pkg) && !isPending(pkg)
        else getSet("net_allowed").contains(pkg)

    /** שומר את הבחירה בשתי הרשימות, כך שמעבר בין המצבים לא מאבד אותה. */
    fun setNetAllowed(pkg: String, allowed: Boolean) {
        // שתי הרשימות משתנות יחד: בלי הנעילה שינוי מהאתר ומהמסך באותו רגע היו משאירים אותן סותרות
        synchronized(LOCK) {
            toggle("net_allowed", pkg, allowed)
            toggle("net_blocked", pkg, !allowed)
        }
    }


    /** אפליקציות שהמנהל חסם לאינטרנט, ואפליקציות שהדפדפן הפנימי שלהן חסום. */
    fun blockedPackages(): Set<String> = getSet("net_blocked")
    fun browserBlockedPackages(): Set<String> = getSet("browser_blocked")

    fun isInAppBrowserBlocked(pkg: String) = getSet("browser_blocked").contains(pkg)
    fun setInAppBrowserBlocked(pkg: String, blocked: Boolean) = toggle("browser_blocked", pkg, blocked)

    /** אתחול רשימת ה"ידועות" פעם אחת, בתום ההתקנה. */
    fun seedKnownIfEmpty(all: Set<String>) {
        if (sp.getBoolean("known_seeded", false)) return
        putSet("known", all)
        sp.edit().putBoolean("known_seeded", true).apply()
    }

    /** בהסרת ניהול: ההפעלה הבאה מתחילה מהאפליקציות שיהיו אז, ולא מסמנת כחדשות את מה שהותקן בינתיים. */
    fun resetKnown() = sp.edit().remove("known").remove("known_seeded").apply()

    fun knownPackages(): Set<String> = getSet("known")
    fun markKnown(pkg: String) = toggle("known", pkg, true)

    /** אפליקציה חדשה = מותקנת ואינה ברשימת הידועות ⇒ חסומה עד אישור. */
    fun isPending(pkg: String): Boolean =
        sp.getBoolean("known_seeded", false) && !knownPackages().contains(pkg)

    /**
     * כללי מערכת (הסתרה, השעיה, מניעת הסרה) לאפליקציה שעוד לא מותקנת, למשל מפרופיל.
     * אנדרואיד לא מחיל אותם על חבילה שלא קיימת, ולכן הם נשמרים ומוחלים כשהיא מותקנת.
     */
    fun setDeferred(pkg: String, rules: Set<String>) {
        if (rules.isEmpty()) sp.edit().remove("deferred_$pkg").apply() else putSet("deferred_$pkg", rules)
    }
    fun takeDeferred(pkg: String): Set<String> = getSet("deferred_$pkg").also { if (it.isNotEmpty()) setDeferred(pkg, emptySet()) }

    /** אפליקציות ששמורים להן כללים שעוד לא הוחלו. */
    fun deferredPackages(): Set<String> = sp.all.keys.filter { it.startsWith("deferred_") }.map { it.removePrefix("deferred_") }.toSet()

    /** אישור אפליקציה ממתינה: מסמן כידועה (האישור לרשת נפרד ומפורש). */
    fun approve(pkg: String) = markKnown(pkg)

    // נעילה משותפת לכל המופעים: הסנכרון והמסך יכולים לשנות את אותה רשימה באותו רגע
    private fun toggle(key: String, pkg: String, on: Boolean) = synchronized(LOCK) {
        val s = getSet(key)
        if (on) s.add(pkg) else s.remove(pkg)
        putSet(key, s)
    }
}
