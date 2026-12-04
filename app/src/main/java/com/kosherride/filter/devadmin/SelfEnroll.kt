package com.kosherride.filter.devadmin

import android.content.Context
import com.kosherride.filter.log.EventLog
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File

/**
 * הפעלה עצמית של ניהול המכשיר (Device Owner) בלי מחשב ובלי רוט.
 *
 * האפליקציה מתחברת ל-ADB המקומי של המכשיר עצמו (127.0.0.1:5555) — בדיוק כמו ש-Bugjaeger
 * עושה — ומריצה את פקודת ה-dpm. כך הכפתור מחליף את Terminal + Bugjaeger ואת ארבע הפקודות.
 *
 * תנאי: ADB ברשת כבר מאזין במכשיר (מתוך תפריט היצרן / "ניפוי באגים אלחוטי").
 * בפעם הראשונה המכשיר יציג חלון "לאפשר ניפוי באגים?" — מסמנים "אפשר תמיד" ומאשרים.
 */
object SelfEnroll {

    data class Result(val ok: Boolean, val log: String)

    private const val PKG = "com.kosherride.filter"
    private const val RECEIVER = "$PKG/.admin.AdminReceiver"
    private val HOSTS = listOf("127.0.0.1", "localhost")
    private val PORTS = listOf(5555, 5556, 5557, 37000, 4444)

    fun run(ctx: Context): Result {
        val log = StringBuilder()
        if (DeviceOwnerManager(ctx).isDeviceOwner())
            return Result(true, "המכשיר כבר מנוהל (Device Owner).")

        // ניסיון להדליק ADB ברשת מתוך האפליקציה (עובד רק במכשירים מתירניים; נכשל בשקט אחרת)
        for (c in listOf(
            arrayOf("setprop", "service.adb.tcp.port", "5555"),
            arrayOf("setprop", "ctl.restart", "adbd")
        )) runCatching { Runtime.getRuntime().exec(c).waitFor() }

        val keyPair = keyPair(ctx)
        var dadb: Dadb? = null
        var where = ""
        outer@ for (h in HOSTS) for (p in PORTS) {
            try {
                val d = Dadb.create(h, p, keyPair)
                d.shell("echo ok") // מאלץ handshake; כאן יופיע חלון האישור במכשיר
                dadb = d; where = "$h:$p"; break@outer
            } catch (_: Exception) {
                // ממשיכים לפורט/מארח הבא
            }
        }

        if (dadb == null) {
            EventLog.warn(ctx, "SelfEnroll", "לא נמצא ADB מקומי")
            return Result(
                false,
                "לא הצלחתי להתחבר ל-ADB המקומי.\n" +
                    "ודא שהדלקת 'ניפוי באגים אלחוטי' או 'ADB ברשת' מתפריט היצרן,\n" +
                    "ושאישרת את חלון 'לאפשר ניפוי באגים?' אם הופיע. ואז נסה שוב."
            )
        }

        log.append("מחובר ל-$where\n")
        try {
            dadb.use { d ->
                for (cmd in listOf(
                    "dpm set-device-owner $RECEIVER",
                    "appops set $PKG SYSTEM_ALERT_WINDOW allow"
                )) {
                    val r = d.shell(cmd)
                    val out = (r.output + "\n" + r.errorOutput).trim()
                    log.append("$ $cmd\n").append(if (out.isEmpty()) "(ללא פלט)\n" else "$out\n")
                }
            }
        } catch (e: Exception) {
            log.append("שגיאה: ${e.message}\n")
        }

        val ok = DeviceOwnerManager(ctx).isDeviceOwner()
        if (ok) {
            EventLog.info(ctx, "SelfEnroll", "Device Owner הופעל דרך ADB מקומי ($where)")
            log.append("\nהצליח! המכשיר מנוהל.")
        } else {
            log.append("\nההפעלה לא הושלמה. אם מופיע 'has already an account' — יש להסיר קודם את כל החשבונות במכשיר.")
        }
        return Result(ok, log.toString())
    }

    /** מפתח חתימה קבוע, כדי שאישור 'אפשר תמיד' יישמר בין ניסיונות. */
    private fun keyPair(ctx: Context): AdbKeyPair {
        val priv = File(ctx.filesDir, "adbkey")
        val pub = File(ctx.filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) AdbKeyPair.generate(priv, pub)
        return AdbKeyPair.read(priv, pub)
    }
}
