package com.kosherride.filter.devadmin

import android.content.Context
import com.kosherride.filter.log.EventLog
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * הפעלה עצמית של ניהול המכשיר (Device Owner) בלי מחשב ובלי רוט — מתאים למכשירי מולטימדיה.
 *
 * האפליקציה מדליקה בעצמה ADB-ברשת מקומי (setprop service.adb.tcp.port + ctl.restart adbd),
 * מתחברת ל-127.0.0.1:5555 ומריצה את פקודת ה-dpm. כך כפתור אחד מחליף את הטרמינל + אפליקציית
 * ה-ADB ואת כל הפקודות.
 *
 * תנאי מוקדם (ידני, חוק אבטחה של אנדרואיד): "ניפוי באגים ב-USB" כבר דלוק באפשרויות המפתחים.
 * בפעם הראשונה המכשיר עשוי להציג חלון "לאפשר ניפוי באגים?" — מסמנים "אפשר תמיד" ומאשרים.
 *
 * כל שלב מדווח דרך log() כדי שרואים בזמן אמת היכן זה אוחז, בלי להמתין לשווא.
 */
object SelfEnroll {

    data class Result(val ok: Boolean)

    private const val PKG = "com.kosherride.filter"
    private const val RECEIVER = "$PKG/.admin.AdminReceiver"
    private val HOSTS = listOf("127.0.0.1", "localhost")
    private val PORTS = listOf(5555, 5556, 5557, 37000, 4444, 30000)

    /** @param log מקבל שורת יומן בכל שלב (רץ בחוט רקע; הממשק אחראי להציג אותה). */
    fun run(ctx: Context, log: (String) -> Unit): Result {
        if (DeviceOwnerManager(ctx).isDeviceOwner()) {
            log("המכשיר כבר מנוהל (Device Owner).")
            return Result(true)
        }

        // מדליקים ADB-ברשת מתוך המכשיר עצמו (כמו setprop בטרמינל), בלי מחשב ובלי רוט.
        // במכשירי מולטימדיה זה מותר לאפליקציה רגילה; צריך שניפוי באגים ב-USB כבר יהיה דלוק.
        log("מדליק ADB מקומי במכשיר…")
        var lastOutput = ""
        var spDenied = false
        for (c in listOf(
            arrayOf("setprop", "service.adb.tcp.port", "5555"),
            arrayOf("setprop", "ctl.restart", "adbd")
        )) {
            val out = runLocal(c)
            if (out.isNotBlank()) {
                log("  $out")
                if (out.contains("denied", true) || out.contains("not allowed", true)) spDenied = true
            }
        }

        val keyPair = keyPair(ctx)
        log("מחכה שה-ADB יתעורר…")

        var dadb: Dadb? = null
        var where = ""
        // adbd צריך רגע להתחיל להאזין אחרי ההפעלה מחדש — סורקים כמה פעמים לפני שמוותרים.
        scan@ for (attempt in 1..3) {
            Thread.sleep(1200)
            for (h in HOSTS) for (p in PORTS) {
                if (!portOpen(h, p, 500)) continue
                log("נמצא ADB על $h:$p — מתחבר. אם יופיע חלון 'לאפשר ניפוי באגים?' סמן 'אפשר תמיד' ואשר.")
                val d = connect(h, p, keyPair, 40_000) { line -> log("  $line") }
                if (d != null) { dadb = d; where = "$h:$p"; break@scan }
            }
            if (attempt < 3) log("עדיין לא פתוח, מנסה שוב…")
        }

        if (dadb == null) {
            EventLog.warn(ctx, "SelfEnroll", "לא נמצא ADB מקומי (denied=$spDenied)")
            log("")
            if (spDenied) {
                log("המכשיר לא איפשר להדליק ADB מקומי מתוך האפליקציה.")
                log("הדלק ידנית בטרמינל: setprop service.adb.tcp.port 5555 ואז setprop ctl.restart adbd,")
                log("או השתמש בהפעלה מהמחשב. ואז לחץ שוב.")
            } else {
                log("לא נמצא ADB פתוח במכשיר.")
                log("ודא ש'ניפוי באגים ב-USB' דלוק באפשרויות המפתחים, ואז לחץ שוב.")
            }
            return Result(false)
        }

        log("מחובר ל-$where ✓")
        try {
            dadb.use { d ->
                for (cmd in listOf(
                    "dpm set-device-owner $RECEIVER",
                    "appops set $PKG SYSTEM_ALERT_WINDOW allow"
                )) {
                    log("מריץ: $cmd")
                    val r = d.shell(cmd)
                    val out = (r.output + "\n" + r.errorOutput).trim()
                    if (out.isNotEmpty()) log("  $out")
                    if (cmd.startsWith("dpm")) lastOutput = out
                }
            }
        } catch (e: Exception) {
            log("שגיאה: ${e.message}")
        }

        val ok = DeviceOwnerManager(ctx).isDeviceOwner()
        if (ok) {
            EventLog.info(ctx, "SelfEnroll", "Device Owner הופעל דרך ADB מקומי ($where)")
            log("")
            log("הצליח! המכשיר מנוהל. ✓")
        } else {
            log("")
            log(ActivationErrors.explain(lastOutput))
        }
        return Result(ok)
    }

    /** מריץ פקודה מקומית (לא דרך ADB) ומחזיר פלט+שגיאות, לזיהוי "permission denied". */
    private fun runLocal(cmd: Array<String>): String = try {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        out
    } catch (e: Exception) { e.message ?: "" }

    /** בדיקה מהירה אם הפורט פתוח, עם זמן קצוב — כדי לא להיתקע על פורט סגור. */
    private fun portOpen(host: String, port: Int, timeoutMs: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs); true }
    } catch (_: Exception) { false }

    /**
     * לחיצת יד עם זמן קצוב: ה-handshake ממתין לאישור המשתמש בחלון שעל המסך,
     * ולכן נותנים לו עד 30 שניות ואז מדלגים (במקום להיתקע).
     */
    private fun connect(host: String, port: Int, kp: AdbKeyPair, timeoutMs: Long, log: (String) -> Unit): Dadb? {
        val holder = arrayOfNulls<Dadb>(1)
        val err = arrayOfNulls<String>(1)
        val t = Thread {
            try {
                val d = Dadb.create(host, port, kp)
                d.shell("echo ok") // מאלץ handshake; כאן מופיע חלון האישור
                holder[0] = d
            } catch (e: Exception) { err[0] = e.message }
        }.apply { isDaemon = true; start() }
        t.join(timeoutMs)
        if (t.isAlive) { log("ממתין לאישור… דלג"); return null }
        if (holder[0] == null) log("נכשל: ${err[0] ?: "לא ידוע"}")
        return holder[0]
    }

    /**
     * מפתח חתימה קבוע, כדי שאישור 'אפשר תמיד' יישמר בין ניסיונות.
     * מגדירים את הזיהוי ל-john@tw-desktop כך שחלון 'לאפשר ניפוי באגים?' יראה שם מוכר.
     * אם המכשיר לא מקבל את הפורמט — חוזרים למפתח רגיל (ריפוי עצמי).
     */
    private fun keyPair(ctx: Context): AdbKeyPair {
        val priv = File(ctx.filesDir, "adbkey")
        val pub = File(ctx.filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) {
            AdbKeyPair.generate(priv, pub)
            runCatching {
                val base = pub.readText().trim().substringBefore(' ')
                pub.writeText("$base john@tw-desktop\n")
            }
        }
        return try {
            AdbKeyPair.read(priv, pub)
        } catch (_: Exception) {
            priv.delete(); pub.delete()
            AdbKeyPair.generate(priv, pub)
            AdbKeyPair.read(priv, pub)
        }
    }
}
