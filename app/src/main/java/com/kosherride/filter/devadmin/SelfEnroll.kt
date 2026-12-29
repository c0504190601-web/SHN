package com.kosherride.filter.devadmin

import android.content.Context
import com.kosherride.filter.log.EventLog
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.io.InterruptedIOException

/**
 * הפעלת ניהול המכשיר (Device Owner) מתוך הטלפון עצמו — בלי מחשב ובלי רוט (מכשירי מולטימדיה).
 *
 * סדר הפעולות (כמו הטרמינל + אפליקציית ה-ADB, רק בכפתור אחד):
 *  1. setprop service.adb.tcp.port 5555 + setprop ctl.restart adbd — מדליק ADB פנימי על 127.0.0.1:5555.
 *  2. מתחבר אליו עם מפתח ADB קבוע של האפליקציה (בפעם הראשונה המכשיר מבקש אישור על המסך).
 *  3. dpm set-device-owner, אימות מול המערכת, ו-appops לסמל הכשרות.
 *  4. סוגר שוב את ה-ADB הפנימי (פורט 5555), כדי שלא יישאר פתוח ברשת.
 *
 * תנאי מוקדם: "ניפוי באגים ב-USB" דלוק (את זה המשתמש עושה ידנית — אנדרואיד לא מאפשר לאפליקציה).
 * רץ בחוט רקע. כל שלב מדווח ב-log(), והתוצאה כוללת משפט אחד ברור להצגה למשתמש.
 */
object SelfEnroll {

    data class Result(val ok: Boolean, val message: String)

    private const val PKG = "com.kosherride.filter"
    private const val RECEIVER = "$PKG/.admin.AdminReceiver"
    private const val HOST = "127.0.0.1"
    private const val PORT = 5555
    /** 5555 הוא שאנחנו מדליקים; 5556–5557 הם פורטים שתפריטי יצרן מדליקים לפעמים. */
    private val PORTS = listOf(PORT, 5556, 5557)
    /** זמן לאישור החלון "לאפשר ניפוי באגים?" על המסך. */
    private const val APPROVE_TIMEOUT_MS = 45_000
    private const val WAIT_PORT_MS = 8_000L

    fun run(ctx: Context, log: (String) -> Unit): Result {
        val owner = DeviceOwnerManager(ctx)
        if (owner.isDeviceOwner()) {
            log("הטלפון כבר מנוהל.")
            return Result(true, "הטלפון כבר מנוהל.")
        }
        if (!ActivationHelper.isAdbEnabled(ctx)) {
            log("שים לב: \"ניפוי באגים ב-USB\" נראה כבוי.")
        }

        // 1. הדלקת ADB פנימי
        log("מדליק חיבור ADB פנימי…")
        val sp1 = runLocal("setprop", "service.adb.tcp.port", PORT.toString())
        val sp2 = runLocal("setprop", "ctl.restart", "adbd")
        listOf(sp1, sp2).filter { it.out.isNotBlank() }.forEach { log("  ${it.out}") }
        val setpropRefused = !sp1.ok || !sp2.ok

        // adbd עולה מחדש תוך שנייה-שתיים; מחכים שהפורט ייפתח
        log("ממתין לחיבור…")
        val port = waitForPort()
        if (port < 0) {
            // לא משאירים את ההגדרה של פורט 5555 (אחרת היא תיפתח בהפעלה מחדש הבאה של ADB).
            // מנקים אם הפקודה שהגדירה את הפורט הצליחה — גם אם הפקודה השנייה (restart) נכשלה.
            if (sp1.ok) closeInternalAdb()
            EventLog.warn(ctx, "SelfEnroll", "ADB פנימי לא נפתח (setprop נדחה=$setpropRefused)")
            val msg = when {
                !ActivationHelper.isAdbEnabled(ctx) ->
                    "ניפוי הבאגים כבוי. חזור לשלב 2, הדלק את \"ניפוי באגים ב-USB\" ונסה שוב."
                setpropRefused ->
                    "הטלפון הזה לא מאפשר לאפליקציה להדליק את חיבור ה-ADB הפנימי. השתמש בהפעלה מהמחשב או ברוט (בדרכים הנוספות למטה)."
                else ->
                    "חיבור ה-ADB הפנימי לא נפתח. כבה והדלק את \"ניפוי באגים ב-USB\" ולחץ שוב."
            }
            log(msg)
            return Result(false, msg)
        }

        // 2–3. חיבור והפעלה
        log("מתחבר. אם מופיע חלון \"לאפשר ניפוי באגים?\", סמן \"אפשר תמיד\" ולחץ אישור.")
        var dpmOut = ""
        var ok = false
        var attempt = 0
        while (true) {
            attempt++
            try {
                Dadb.create(HOST, port, keyPair(ctx), connectTimeout = 3_000, socketTimeout = APPROVE_TIMEOUT_MS).use { d ->
                    d.shell("echo ok") // לחיצת היד; כאן מופיע חלון האישור בפעם הראשונה
                    log("מחובר ✓")
                    log("מפעיל את הניהול…")
                    val r = d.shell("dpm set-device-owner $RECEIVER")
                    dpmOut = (r.output + "\n" + r.errorOutput).trim()
                    if (dpmOut.isNotEmpty()) log("  $dpmOut")
                    ok = waitForOwner(owner)
                    if (ok) runCatching { d.shell("appops set $PKG SYSTEM_ALERT_WINDOW allow") }
                }
                break
            } catch (e: InterruptedIOException) {
                // כולל SocketTimeoutException: החלון לא אושר בזמן
                closeInternalAdb()
                // כשניפוי הבאגים כבוי, חלון האישור לא מופיע בכלל — אז זו הסיבה האמיתית
                val msg = if (!ActivationHelper.isAdbEnabled(ctx))
                    "ניפוי הבאגים כבוי. חזור לשלב 2, הדלק את \"ניפוי באגים ב-USB\" ונסה שוב."
                else
                    "לא התקבל אישור לחלון \"לאפשר ניפוי באגים?\". לחץ שוב \"הפעל ניהול\" ואשר את החלון."
                EventLog.warn(ctx, "SelfEnroll", "פג הזמן לאישור ניפוי באגים")
                log(msg)
                return Result(false, msg)
            } catch (e: Exception) {
                log("  ${e.message ?: e.javaClass.simpleName}")
                // ייתכן שהתחברנו ל-adbd הישן בדיוק כשהופעל מחדש — מנסים פעם נוספת
                if (attempt < 2) {
                    log("מנסה שוב…")
                    Thread.sleep(1500)
                    continue
                }
                closeInternalAdb()
                val msg = "החיבור נסגר לפני שהושלם. אם הופיע חלון ניפוי באגים, אשר אותו ולחץ שוב \"הפעל ניהול\"."
                EventLog.warn(ctx, "SelfEnroll", "חיבור נכשל: ${e.message}")
                log(msg)
                return Result(false, msg)
            }
        }

        // 4. סגירת ה-ADB הפנימי
        closeInternalAdb()

        return if (ok) {
            EventLog.info(ctx, "SelfEnroll", "הניהול הופעל דרך ADB פנימי ($HOST:$port)")
            log("הניהול הופעל ✓")
            Result(true, "הניהול הופעל.")
        } else {
            val msg = ActivationErrors.explain(dpmOut)
            EventLog.error(ctx, "SelfEnroll", "dpm נכשל: $dpmOut")
            log(msg)
            Result(false, msg)
        }
    }

    private data class Local(val ok: Boolean, val out: String)

    /** פקודה מקומית (לא דרך ADB). ok=false אם נכשלה או הודיעה על כישלון. */
    private fun runLocal(vararg cmd: String): Local = try {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        val exit = p.waitFor()
        val failed = exit != 0 || out.contains("fail", true) || out.contains("denied", true) ||
            out.contains("not allowed", true)
        Local(!failed, out)
    } catch (e: Exception) {
        Local(false, e.message ?: "")
    }

    private fun waitForPort(): Int {
        val deadline = System.currentTimeMillis() + WAIT_PORT_MS
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(700)
            PORTS.firstOrNull { portOpen(it) }?.let { return it }
        }
        return -1
    }

    private fun portOpen(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(HOST, port), 400); true }
    } catch (_: Exception) { false }

    /** המערכת מעדכנת את מצב הניהול תוך רגע; בודקים כמה פעמים לפני שקובעים שנכשל. */
    private fun waitForOwner(owner: DeviceOwnerManager): Boolean {
        repeat(4) {
            if (owner.isDeviceOwner()) return true
            Thread.sleep(400)
        }
        return owner.isDeviceOwner()
    }

    /** מחזיר את ה-ADB למצב USB בלבד (סוגר את פורט 5555). לא נוגע במתג "ניפוי באגים". */
    private fun closeInternalAdb() {
        runLocal("setprop", "service.adb.tcp.port", "0")
        runLocal("setprop", "ctl.restart", "adbd")
    }

    /**
     * מפתח ADB קבוע של האפליקציה, כך ש"אפשר תמיד" נשמר בין ניסיונות.
     * אם הקבצים פגומים — יוצרים חדשים.
     */
    private fun keyPair(ctx: Context): AdbKeyPair {
        val priv = File(ctx.filesDir, "adbkey")
        val pub = File(ctx.filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) generate(priv, pub)
        return try {
            AdbKeyPair.read(priv, pub)
        } catch (_: Exception) {
            priv.delete(); pub.delete()
            generate(priv, pub)
            AdbKeyPair.read(priv, pub)
        }
    }

    private fun generate(priv: File, pub: File) {
        AdbKeyPair.generate(priv, pub)
        // שם שמופיע במכשירים שמציגים אותו בחלון האישור
        runCatching {
            val base = pub.readText().trim().substringBefore(' ')
            pub.writeText("$base KosherRide@phone\n")
        }
    }
}
