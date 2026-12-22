package com.kosherride.filter.sync

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.kosherride.filter.security.Prefs

/**
 * סנכרון תקופתי עם השרת דרך WorkManager.
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val prefs = Prefs(applicationContext)
        val client = SyncClient(applicationContext)
        // שומר שהשירות הקבוע (בדיקה כל 30 שניות מול האתר) חי — מחייה אותו אם המערכת כיבתה אותו
        runCatching { com.kosherride.filter.watermark.WatermarkController.sync(applicationContext) }
        // עדיין לא רשום: נרשם אוטומטית — רק כשהאפליקציה כבר Device Owner
        if (!prefs.isEnrolled) {
            val dpm = applicationContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
            if (!dpm.isDeviceOwnerApp(applicationContext.packageName)) return Result.success()
            if (!ensureEnrolled(applicationContext)) return Result.retry()
        }
        val ok = synchronized(SYNC_LOCK) { client.sync() }
        return if (ok) Result.success() else Result.retry()
    }

    companion object {
        const val NAME = "kosherride_sync"
        private val ENROLL_LOCK = Any()

        /** רישום לשרת (פעם אחת). נעילה: כמה תהליכים במקביל לא יקבלו שני מספרים. */
        fun ensureEnrolled(ctx: Context): Boolean {
            // בלי ניהול לא נרשמים: מכשיר כזה נמחק מהאתר אחרי יממה, והיה נרשם שוב ושוב
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
            if (!dpm.isDeviceOwnerApp(ctx.packageName)) return false
            val prefs = Prefs(ctx)
            return synchronized(ENROLL_LOCK) {
                prefs.isEnrolled || SyncClient(ctx).enroll(prefs.serverUrl ?: Prefs.DEFAULT_SERVER_URL).ok
            }
        }

        /** סנכרון מלא אחד בכל פעם (המשימה התקופתית והבדיקה המהירה לא רצות יחד). */
        val SYNC_LOCK = Any()
    }
}
