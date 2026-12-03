package com.kosherride.filter.icon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kosherride.filter.kiosk.KioskActivity
import com.kosherride.filter.MainActivity
import com.kosherride.filter.log.EventLog

/**
 * קוד החיוג היחיד: *456456# — פותח את אפליקציית הסינון (בקשת קוד מנהל), ומשם מגדירים הכל.
 * המספר נתפס לפני שהשיחה יוצאת ומבוטל, כך שהוא לא נשלח לרשת.
 * דורש הרשאת PROCESS_OUTGOING_CALLS (ב-Device Owner ניתנת אוטומטית).
 */
class DialCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_NEW_OUTGOING_CALL) return
        val number = (intent.getStringExtra(Intent.EXTRA_PHONE_NUMBER) ?: resultData ?: return)
            .filter { !it.isWhitespace() }
        if (number != KioskActivity.ADMIN_CODE) return
        resultData = null // ביטול השיחה
        EventLog.info(context, "DialCode", "פתיחת אפליקציית הסינון דרך קוד החייגן")
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
