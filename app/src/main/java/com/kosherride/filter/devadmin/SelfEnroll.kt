package com.kosherride.filter.devadmin

import android.content.Context
import com.kosherride.filter.log.EventLog
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * הפעלה עצמית של ניהול המכשיר (Device Owner) בלי מחשב ובלי רוט.
 *
 * האפליקציה מתחברת ל-ADB המקומי של המכשיר עצמו (127.0.0.1:5555) — בדיוק כמו ש-Bugjaeger
 * עושה — ומריצה את פקודת ה-dpm. כך כפתור אחד מחליף את Terminal + Bugjaeger ואת ארבע הפקודות.
 *
 * תנאי: ADB ברשת כבר מאזין במכשיר (מתוך תפריט היצרן / "ניפוי באגים אלחוטי").
 * בפעם הראשונה המכשיר יציג חלון "לאפשר ניפוי באגים?" — מסמנים "אפשר תמיד" ומאשרים.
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

        log("מנסה להדליק ADB ברשת מתוך האפליקציה…")
        var sawAccounts = false
        for (c in listOf(
            arrayOf("setprop", "service.adb.tcp.port", "5555"),
            arrayOf("setprop", "ctl.restart", "adbd")
        )) runCatching { Runtime.getRuntime().exec(c).waitFor() }
            .onFailure { log("  (אין הרשאה להדליק לבד — זה תקין; הדלק מתפריט היצרן)") }

        val keyPair = keyPair(ctx)
        log("מחפש ADB מקומי פתוח…")

        var dadb: Dadb? = null
        var where = ""
        outer@ for (h in HOSTS) for (p in PORTS) {
            log("בודק $h:$p…")
            if (!portOpen(h, p, 700)) continue
            log("  פתוח — מתחבר. אם מופיע חלון 'לאפשר ניפוי באגים?' סמן 'אפשר תמיד' ואשר.")
            val d = connect(h, p, keyPair, 30_000) { line -> log("  $line") }
            if (d != null) { dadb = d; where = "$h:$p"; break@outer }
        }

        if (dadb == null) {
            EventLog.warn(ctx, "SelfEnroll", "לא נמצא ADB מקומי")
            log("")
            log("לא הצלחתי להתחבר ל-ADB המקומי.")
            log("ודא שהדלקת 'ניפוי באגים אלחוטי' / 'ADB ברשת' מתפריט היצרן,")
            log("ושאישרת את חלון 'לאפשר ניפוי באגים?' אם הופיע. ואז לחץ שוב.")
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
                    if (out.isNotEmpty()) {
                        log("  $out")
                        if (out.contains("already", true) || out.contains("account", true)) sawAccounts = true
                    }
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
            if (sawAccounts)
                log("יש להסיר קודם את כל החשבונות במכשיר (הגדרות ← חשבונות), ואז לנסות שוב.")
            else
                log("ההפעלה לא הושלמה. ודא שאין חשבונות במכשיר ונסה שוב.")
        }
        return Result(ok)
    }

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
