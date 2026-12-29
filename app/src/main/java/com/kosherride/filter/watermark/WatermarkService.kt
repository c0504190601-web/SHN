package com.kosherride.filter.watermark

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import com.kosherride.filter.R
import com.kosherride.filter.log.EventLog

/**
 * השירות הקבוע של נסיעה כשרה (שירות קדמה, כדי שהמערכת לא תסגור אותו):
 * 1. מציג את סמל הכשרות (אם הופעל) — חלון שקוף ללחיצות, לא מפריע לשימוש.
 * 2. בודק מול השרת כל 30 שניות אם יש שינוי מהאתר, ומחיל אותו מיד (במקום עד 15 דקות).
 *    הבדיקה גם שומרת את השרת ער.
 */
class WatermarkService : Service() {

    private var wm: WindowManager? = null
    private var view: WatermarkView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private var pkgReceiver: com.kosherride.filter.apps.PackageChangeReceiver? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        // התקנות והסרות של אפליקציות (הרכיב שבמניפסט לא מקבל אותן מאנדרואיד 8)
        runCatching {
            val r = com.kosherride.filter.apps.PackageChangeReceiver()
            com.kosherride.filter.apps.PackageChangeReceiver.register(this, r)
            pkgReceiver = r
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val owner = isDeviceOwner()
        if (WatermarkController.enabled(this) && Settings.canDrawOverlays(this)) show() else hide()
        // בלי Device Owner וגם בלי סמל — אין סיבה לרוץ
        if (!owner && view == null) { stopSelf(); return START_NOT_STICKY }
        if (owner) startPolling()
        return START_STICKY
    }

    private fun isDeviceOwner(): Boolean = runCatching {
        (getSystemService(DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager).isDeviceOwnerApp(packageName)
    }.getOrDefault(false)

    // ---- בדיקה מהירה מול השרת ----
    @Volatile private var poller: Thread? = null

    private fun startPolling() {
        if (poller?.isAlive == true) return
        poller = Thread {
            val ctx = applicationContext
            val prefs = com.kosherride.filter.security.Prefs(ctx)
            val client = com.kosherride.filter.sync.SyncClient(ctx)
            var lastFull = -FULL_EVERY_MS // לפי שעון שלא תלוי בתאריך
            while (!Thread.currentThread().isInterrupted) {
                try {
                    if (com.kosherride.filter.update.AppUpdater.needsRecovery(ctx))
                        com.kosherride.filter.update.AppUpdater.recoverIfStuck(ctx, afterBoot = false)
                    // לפני הפנייה לאתר: היא יכולה להימשך יותר מדקה כשאין רשת
                    runCatching { com.kosherride.filter.firewall.FirewallController(ctx).run { healIfDown(); fixPrivateDnsOnPie() } }
                    // המתנה של קוד שגוי שנגמרה נמחקת, כדי שלא תחזור אחרי הפעלה מחדש
                    runCatching { com.kosherride.filter.security.PinManager(ctx).lockRemainingMs() }
                    val now = android.os.SystemClock.elapsedRealtime()
                    val full = now - lastFull > FULL_EVERY_MS
                    if (full) {
                        lastFull = now
                        runCatching { com.kosherride.filter.apps.PackageChangeReceiver.catchUp(ctx) }
                    }
                    if (!prefs.isEnrolled) {
                        com.kosherride.filter.sync.SyncWorker.ensureEnrolled(ctx)
                    }
                    if (prefs.isEnrolled) {
                        // בדיקת עדכון לאפליקציה (בפועל לכל היותר פעם בשעה)
                        runCatching { com.kosherride.filter.update.AppUpdater.check(ctx) }
                        val v = client.ping()
                        // שינוי מהאתר — מחילים מיד; ובנוסף דיווח מצב מלא כל 5 דקות
                        if ((v != null && v != prefs.lastAppliedVersion) || full) {
                            synchronized(com.kosherride.filter.sync.SyncWorker.SYNC_LOCK) { client.sync() }
                        }
                    }
                } catch (_: InterruptedException) { break
                } catch (e: Exception) {
                    EventLog.warn(ctx, "Sync", "בדיקה מהירה נכשלה: ${e.message}")
                }
                try { Thread.sleep(30_000) } catch (_: InterruptedException) { break }
            }
        }.also { it.isDaemon = true; it.name = "kosherride-poll"; it.start() }
    }

    private fun hide() {
        view?.let { v -> runCatching { wm?.removeView(v) } }
        view = null
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "נסיעה כשרה", NotificationManager.IMPORTANCE_MIN)
                    .apply { setShowBadge(false) }
            )
        }
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle("נסיעה כשרה")
            .setContentText("ההגנה פעילה")
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Exception) {
            EventLog.warn(this, "Watermark", "שירות קדמה נכשל: ${e.message}")
        }
    }

    /** גודל ומיקום לפי ההגדרה: במרכז (גדול) או בצד שמאל (קטן). */
    private fun layoutParams(): WindowManager.LayoutParams {
        val dm = resources.displayMetrics
        val left = WatermarkController.position(this) == "left"
        val frac = if (left) 0.18f else 0.42f
        val size = (minOf(dm.widthPixels, dm.heightPixels) * frac).toInt()
        return WindowManager.LayoutParams(
            size, (size * 178f / 132f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            // הסמל הקטן בפינה התחתונה-שמאלית, כמו הסמל של נטפרי. Gravity.LEFT (ולא START) — שמאל גם בעברית.
            gravity = if (left) Gravity.LEFT or Gravity.BOTTOM else Gravity.CENTER
            x = if (left) (12 * dm.density).toInt() else 0
            y = if (left) (12 * dm.density).toInt() else 0
            alpha = 0.8f // מגבלת המערכת לחלונות שקופים ללחיצות; השקיפות העיקרית בתוך הציור
        }
    }

    private fun show() {
        val existing = view
        if (existing != null) {
            // כבר מוצג — רק מעדכנים מיקום/גודל אם ההגדרה השתנתה
            runCatching { wm?.updateViewLayout(existing, layoutParams()) }
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            EventLog.warn(this, "Watermark", "אין הרשאת \"הצגה מעל אפליקציות\", ולכן הסמל לא מוצג")
            return
        }
        val w = getSystemService(WINDOW_SERVICE) as WindowManager
        val v = WatermarkView(this).apply { alpha = 0.22f } // שקוף יותר
        try {
            w.addView(v, layoutParams())
            wm = w; view = v
            EventLog.info(this, "Watermark", "סמל הכשרות מוצג")
        } catch (e: Exception) {
            EventLog.error(this, "Watermark", "הצגת הסמל נכשלה: ${e.message}")
        }
    }

    override fun onDestroy() {
        pkgReceiver?.let { r -> runCatching { unregisterReceiver(r) } }; pkgReceiver = null
        poller?.interrupt(); poller = null
        hide()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.kosherride.filter.WATERMARK_STOP"
        private const val CHANNEL = "kosherride_watermark"
        private const val NOTIF_ID = 4201
        private const val FULL_EVERY_MS = 5 * 60_000L
    }
}
