package com.kosherride.filter.filter

/**
 * רשימת הסיומות הציבוריות (publicsuffix.org, רישיון MPL 2.0), כולל שירותי אירוח כמו github.io ו-cloudfront.net.
 * תחת סיומת כזו כל כתובת שייכת למישהו אחר, ולכן אישור של אתר אחד לא מאשר את כל השירות.
 */
object PublicSuffix {
    private val rules: Set<String> by lazy {
        runCatching {
            PublicSuffix::class.java.getResourceAsStream("/public_suffix.txt")!!.bufferedReader().useLines { l ->
                l.map { it.trim() }.filter { it.isNotEmpty() }.toHashSet()
            }
        }.getOrDefault(hashSetOf())
    }

    /** כמה תוויות בסוף הכתובת הן הסיומת (לפי הכלל הארוך ביותר שמתאים; חריג "!" קודם לכול). */
    private fun suffixLabels(p: List<String>): Int {
        var best = 1
        for (i in p.indices) {
            val tail = p.subList(i, p.size).joinToString(".")
            val n = p.size - i
            if ("!$tail" in rules) return n - 1
            if (tail in rules) best = maxOf(best, n)
            if (i > 0 && "*.$tail" in rules) best = maxOf(best, n + 1)
        }
        return best
    }

    /** הדומיין של בעל האתר: הסיומת ועוד תווית אחת. ריק אם הכתובת היא עצמה סיומת. */
    fun baseDomain(host: String): String {
        val p = host.trim().lowercase().trimEnd('.').split('.').filter { it.isNotEmpty() }
        if (p.size < 2) return p.joinToString(".")
        val keep = suffixLabels(p) + 1
        return if (keep > p.size) "" else p.takeLast(keep).joinToString(".")
    }
}
