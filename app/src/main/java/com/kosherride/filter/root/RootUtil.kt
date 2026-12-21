package com.kosherride.filter.root

import java.io.DataOutputStream

/**
 * כלי Root. משמש כאן רק להפעלת Device Owner בהתקנה (כשאין מחשב),
 * ולא לסינון רשת. בלי Root האפליקציה עדיין עובדת דרך Device Owner.
 */
object RootUtil {

    data class Shell(val exit: Int, val out: String, val err: String) {
        val ok: Boolean get() = exit == 0
    }

    /** האם קיים בינארי su בנתיב כלשהו. בדיקה זולה, לא מבקשת הרשאה. */
    fun isSuPresent(): Boolean {
        val paths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su",
            "/su/bin/su", "/system/sbin/su", "/vendor/bin/su",
            "/data/local/bin/su", "/data/local/xbin/su",
            "/debug_ramdisk/su",                      // Magisk חדש
            "/data/adb/ksu/bin/su", "/data/adb/ap/bin/su" // KernelSU, APatch
        )
        if (paths.any { runCatching { java.io.File(it).exists() }.getOrDefault(false) }) return true
        // כל תיקייה ב-PATH (חלק מפתרונות הרוט מוסיפים su רק לשם)
        return (System.getenv("PATH") ?: "").split(':').any { dir ->
            dir.isNotEmpty() && runCatching { java.io.File(dir, "su").exists() }.getOrDefault(false)
        }
    }

    /** מריץ פקודה כ-root. מחזיר תוצאה אמיתית; אם su נכשל מחזיר exit!=0. */
    fun run(cmd: String): Shell {
        return try {
            val p = Runtime.getRuntime().exec("su")
            DataOutputStream(p.outputStream).use { os ->
                os.writeBytes("$cmd\n")
                os.writeBytes("exit\n")
                os.flush()
            }
            // קוראים את שגיאות התהליך במקביל — אחרת תהליך שכותב הרבה לשגיאות עלול להיתקע
            var err = ""
            val errReader = Thread { err = runCatching { p.errorStream.bufferedReader().readText() }.getOrDefault("") }
                .apply { start() }
            val out = p.inputStream.bufferedReader().readText()
            errReader.join(10_000)
            val exit = p.waitFor()
            Shell(exit, out.trim(), err.trim())
        } catch (e: Exception) {
            Shell(-1, "", e.message ?: "su failed")
        }
    }
}
