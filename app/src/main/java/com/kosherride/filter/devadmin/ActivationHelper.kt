package com.kosherride.filter.devadmin

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.kosherride.filter.MainActivity
import com.kosherride.filter.R

/**
 * כלי עזר להפעלת הניהול במכשירי מולטימדיה: הקודים, העתקה, פתיחת ההגדרות, והתראה עם כפתורי העתקה
 * (כדי שאפשר יהיה להעתיק את הקוד השני בלי לצאת ממסך ההגדרות).
 */
object ActivationHelper {

    /** הקוד שהמכשיר מבקש כשמדליקים "ניפוי באגים ב-USB". */
    const val DEBUG_CODE = "john@tw-desktop"

    /** קוד הכניסה לאפשרויות המפתחים: 7890 ואחריו השעה (00–23) לפי שעון המכשיר. */
    fun devOptionsCode(now: Long = System.currentTimeMillis()): String =
        "7890" + java.text.SimpleDateFormat("HH", java.util.Locale.US).format(java.util.Date(now))

    /** האם "ניפוי באגים ב-USB" דלוק. ההגדרה הזאת קריאה לכל אפליקציה. */
    fun isAdbEnabled(ctx: Context): Boolean = runCatching {
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
    }.getOrDefault(false)

    fun copy(ctx: Context, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("code", text))
    }

    /**
     * פותח את מסך אפשרויות המפתחים (שם נמצא גם המתג של ניפוי הבאגים).
     * אם המסך לא קיים במכשיר — פותח את ההגדרות הראשיות. מחזיר false אם שום מסך לא נפתח.
     */
    fun openDeveloperOptions(ctx: Context): Boolean {
        for (action in listOf(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_SETTINGS)) {
            val ok = runCatching {
                ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (ok) return true
        }
        return false
    }

    // ---------- התראה עם כפתורי העתקה ----------

    private const val CHANNEL = "activation_codes"
    private const val NOTIF_ID = 4310
    internal const val ACTION_COPY = "com.kosherride.filter.action.COPY_ACTIVATION_CODE"
    internal const val EXTRA_WHICH = "which"
    internal const val WHICH_DEV = "dev"
    internal const val WHICH_DEBUG = "debug"

    fun canNotify(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** מציג (או מעדכן) את ההתראה עם שני הקודים ושני כפתורי העתקה. */
    fun showCodesNotification(ctx: Context) {
        if (!canNotify(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "קודי הפעלה", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
        val dev = devOptionsCode()
        fun copyAction(which: String, title: String, req: Int): Notification.Action {
            val pi = PendingIntent.getBroadcast(
                ctx, req,
                Intent(ctx, CopyCodeReceiver::class.java).setAction(ACTION_COPY).putExtra(EXTRA_WHICH, which),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stat_shield), title, pi).build()
        }
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle("קודי ההפעלה")
            .setContentText("אפשרויות מפתחים: $dev  ·  ניפוי באגים: $DEBUG_CODE")
            .setStyle(
                Notification.BigTextStyle().bigText(
                    "קוד לאפשרויות מפתחים: $dev\nקוד לניפוי באגים: $DEBUG_CODE\n" +
                        "לוחצים על \"העתק\", ואז בשדה הקוד: לחיצה ארוכה ← הדבק ← אישור."
                )
            )
            .addAction(copyAction(WHICH_DEV, "העתק קוד מפתחים", 1))
            .addAction(copyAction(WHICH_DEBUG, "העתק קוד ניפוי באגים", 2))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(false)
            .setTimeoutAfter(60 * 60 * 1000L)
            .build()
        runCatching { nm.notify(NOTIF_ID, n) }
    }

    fun cancelCodesNotification(ctx: Context) {
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID) }
    }
}

/** מקבל לחיצה על "העתק" בהתראה, מעתיק את הקוד ומעדכן את ההתראה (קוד השעה עשוי להשתנות). */
class CopyCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ActivationHelper.ACTION_COPY) return
        val code = when (intent.getStringExtra(ActivationHelper.EXTRA_WHICH)) {
            ActivationHelper.WHICH_DEV -> ActivationHelper.devOptionsCode()
            ActivationHelper.WHICH_DEBUG -> ActivationHelper.DEBUG_CODE
            else -> return
        }
        ActivationHelper.copy(context, code)
        Toast.makeText(context, "הקוד $code הועתק. בשדה הקוד: לחיצה ארוכה ← הדבק", Toast.LENGTH_LONG).show()
        ActivationHelper.showCodesNotification(context)
    }
}
