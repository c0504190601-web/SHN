package com.kosherride.filter.icon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kosherride.filter.kiosk.KioskActivity
import com.kosherride.filter.MainActivity
import com.kosherride.filter.kiosk.KioskController
import com.kosherride.filter.log.EventLog

/**
 * קוד החיוג היחיד: *456456# — מכבה קיוסק אם פעיל ופותח את הגדרות אנדרואיד לבחירת מסך הבית.
 * המספר נתפס לפני שהשיחה יוצאת ומבוטל. דורש PROCESS_OUTGOING_CALLS (ב-Device Owner ניתנת אוטומטית).
 */
class DialCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_NEW_OUTGOING_CALL) return
        val number = (intent.getStringExtra(Intent.EXTRA_PHONE_NUMBER) ?: resultData ?: return)
            .filter { !it.isWhitespace() }
        if (number != KioskActivity.ADMIN_CODE) return
        resultData = null // ביטול השיחה
        val kiosk = KioskController(context)
        EventLog.info(context, "DialCode", "מעבר להגדרות בחירת מסך הבית דרך קוד החייגן")
        if (kiosk.isEnabled()) {
            // הכיבוי והנעילה משוחררים בתוך מסך הקיוסק עצמו
            context.startActivity(
                Intent(context, KioskActivity::class.java).setAction(KioskActivity.ACTION_EXIT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } else {
            context.startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
