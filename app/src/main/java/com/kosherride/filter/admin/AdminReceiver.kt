package com.kosherride.filter.admin

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import com.kosherride.filter.log.EventLog

class AdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: android.content.Intent) {
        EventLog.info(context, "AdminReceiver", "מנהל מכשיר הופעל")
        // הרשאת ניהול התקבלה — נרשמים לשרת ומקבלים מספר מכשיר
        com.kosherride.filter.sync.SyncScheduler.now(context)
        // השירות הקבוע: רישום מיידי + בדיקה כל 30 שניות מול האתר
        com.kosherride.filter.watermark.WatermarkController.sync(context)
        // ההפעלה הסתיימה (גם אם נעשתה מהמחשב) — התראת קודי ההפעלה כבר לא נחוצה
        com.kosherride.filter.devadmin.ActivationHelper.cancelCodesNotification(context)
    }

    override fun onDisabled(context: Context, intent: android.content.Intent) {
        EventLog.warn(context, "AdminReceiver", "מנהל מכשיר בוטל")
    }

    companion object {
        fun component(ctx: Context): ComponentName =
            ComponentName(ctx.packageName, AdminReceiver::class.java.name)
    }
}
