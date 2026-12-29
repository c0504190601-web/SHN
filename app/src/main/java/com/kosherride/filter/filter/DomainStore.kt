package com.kosherride.filter.filter

import android.content.Context

/**
 * רשימות סינון דומיינים.
 * listMode = BLOCK: הכול מותר חוץ מהרשימה השחורה.
 * listMode = ALLOW: הכול חסום חוץ מהרשימה הלבנה (סינון קשיח).
 * בנוסף רשימת דומיינים מותרים לכל אפליקציה (לחסימת דפדפן פנימי לפי דומיין).
 */
class DomainStore(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences("kosherride_dns", Context.MODE_PRIVATE)

    enum class ListMode { BLOCK, ALLOW }

    var listMode: ListMode
        get() = if (sp.getString("mode", "BLOCK") == "ALLOW") ListMode.ALLOW else ListMode.BLOCK
        set(v) = sp.edit().putString("mode", v.name).apply()

    var upstreamDns: String
        get() = sp.getString("upstream", "auto")!! // auto = שרתי ה-DNS של הרשת
        set(v) = sp.edit().putString("upstream", v).apply()

    fun blocked(): Set<String> = sp.getStringSet("blocked", emptySet())!!
    fun allowed(): Set<String> = sp.getStringSet("allowed", emptySet())!!

    fun setBlockedAll(items: Collection<String>) =
        sp.edit().putStringSet("blocked", items.map { norm(it) }.filter { it.isNotEmpty() }.toSet()).apply()
    fun setAllowedAll(items: Collection<String>) =
        sp.edit().putStringSet("allowed", items.map { norm(it) }.filter { it.isNotEmpty() }.toSet()).apply()

    fun addBlocked(d: String) = add("blocked", d)
    fun removeBlocked(d: String) = remove("blocked", d)
    fun addAllowed(d: String) = add("allowed", d)
    fun removeAllowed(d: String) = remove("allowed", d)

    /** רשימת דומיינים מותרים לאפליקציה מסוימת (אם ריקה — אין הגבלת דומיין ייעודית). */
    fun appAllowed(pkg: String): Set<String> = sp.getStringSet("app_$pkg", emptySet())!!
    fun addAppAllowed(pkg: String, d: String) = add("app_$pkg", d)
    fun removeAppAllowed(pkg: String, d: String) = remove("app_$pkg", d)

    fun setAppAllowedAll(pkg: String, items: Collection<String>) =
        sp.edit().putStringSet("app_$pkg", items.map { norm(it) }.filter { it.isNotEmpty() }.toSet()).apply()
    /** גרסת העריכה האחרונה של רשימת הדפדפן הפנימי שהמנהל ערך באתר (כדי שמחיקה לא "תיבלע"). */
    fun lastBrowserAllowRev(pkg: String): Long = sp.getLong("browserrev_$pkg", 0L)
    fun setLastBrowserAllowRev(pkg: String, v: Long) = sp.edit().putLong("browserrev_$pkg", v).apply()
    fun clearAppAllowed(pkg: String) = sp.edit().remove("app_$pkg").apply()

    // ---- מצב למידה לדפדפן פנימי ----
    // נמדד בשעון שלא תלוי בתאריך (elapsedRealtime), יחד עם מספר ההפעלה של המכשיר: הפעלה מחדש מסיימת את הלמידה,
    // ולכן שום שינוי של התאריך לא פותח אותה שוב.
    /** עד מתי האפליקציה במצב למידה, לתצוגה בלבד. 0 = לא לומדת. */
    fun learnUntil(pkg: String): Long = if (isLearning(pkg)) sp.getLong("learn_$pkg", 0L) else 0L
    fun isLearning(pkg: String): Boolean {
        val end = sp.getLong("learnmono_$pkg", 0L)
        if (end == 0L) return false
        val left = end - android.os.SystemClock.elapsedRealtime()
        val active = left > 0 && left <= LEARN_MAX_MS && sp.getInt("learnboot_$pkg", -2) == bootCount(ctx)
        if (!active) stopLearning(pkg)
        return active
    }
    fun startLearning(pkg: String, minutes: Int = LEARN_MINUTES) =
        sp.edit()
            .putLong("learn_$pkg", System.currentTimeMillis() + minutes * 60_000L)
            .putLong("learnmono_$pkg", android.os.SystemClock.elapsedRealtime() + minutes * 60_000L)
            .putInt("learnboot_$pkg", bootCount(ctx))
            .apply()
    fun stopLearning(pkg: String) = sp.edit().remove("learn_$pkg").remove("learnmono_$pkg").remove("learnboot_$pkg").apply()
    /** מזהה הבקשה האחרונה מהאתר שכבר טופלה (כדי לא להתחיל למידה פעמיים). */
    fun lastLearnRequest(pkg: String): Long = sp.getLong("learnreq_$pkg", 0L)
    fun setLastLearnRequest(pkg: String, id: Long) = sp.edit().putLong("learnreq_$pkg", id).apply()

    companion object {
        const val LEARN_MINUTES = 5
        private const val LEARN_MAX_MS = 60 * 60_000L

        /** כמה פעמים המכשיר הופעל. משתנה בכל הפעלה מחדש. */
        fun bootCount(ctx: Context): Int = runCatching {
            android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
        private val LOCK = Any()

        /** הדומיין הבסיסי: m.facebook.com → facebook.com, www.ynet.co.il → ynet.co.il, user.github.io → user.github.io */
        fun baseDomain(host: String): String = PublicSuffix.baseDomain(host)

        /** כתובת כמו שהיא מגיעה בשאילתת DNS: אותיות קטנות, ועברית בצורת xn--. */
        fun ascii(d: String): String = d.trim().lowercase().let { s ->
            if (s.all { it.code < 128 }) s else runCatching { java.net.IDN.toASCII(s) }.getOrDefault(s)
        }

        /** מנקה כתובת שהוקלדה: בלי http://, נתיב, פורט, *. ו-www. ריק = לא כתובת תקינה. */
        fun cleanInput(input: String): String {
            var s = input.trim().lowercase().removePrefix("http://").removePrefix("https://")
                .substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
            while (s.startsWith("*.") || s.startsWith(".")) s = s.removePrefix("*").removePrefix(".")
            s = ascii(s.removePrefix("www.").trim('.'))
            return s.takeIf { it.contains('.') && it.all { c -> c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '-' } } ?: ""
        }
    }

    private fun norm(d: String) = ascii(d).removePrefix("www.")

    // קריאה-שינוי-כתיבה בנעילה משותפת: בזמן למידה כמה שאילתות נכתבות במקביל, ובלי הנעילה חלק מהכתובות אבדו
    private fun add(key: String, d: String) = synchronized(LOCK) {
        val s = sp.getStringSet(key, emptySet())!!.toMutableSet()
        s.add(norm(d)); sp.edit().putStringSet(key, s).apply()
    }

    private fun remove(key: String, d: String) = synchronized(LOCK) {
        val s = sp.getStringSet(key, emptySet())!!.toMutableSet()
        s.remove(norm(d)); sp.edit().putStringSet(key, s).apply()
    }

    /** האם host תואם ערך ברשימה (התאמה מדויקת או תת-דומיין). */
    fun matches(host: String, list: Set<String>): Boolean {
        val h = norm(host)
        return list.any { d -> h == d || h.endsWith(".$d") }
    }
}
