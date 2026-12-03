package com.kosherride.filter.icon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kosherride.filter.kiosk.KioskActivity
import com.kosherride.filter.kiosk.KioskController
import com.kosherride.filter.log.EventLog

/**
 * קודי חיוג רגילים:
 *   *456#  — הפעלת קיוסק (בלי קוד מנהל)
 *   #456*  — יציאה מהקיוסק וחזרה למסך הבית המקורי
 * המספר נתפס לפני שהשיחה יוצאת ומבוטל, כך שהוא לא נשלח לרשת.
 * דורש הרשאת PROCESS_OUTGOING_CALLS (ב-Device Owner ניתנת אוטומטית).
 * תלוי בחייגן של המכשיר — אם הוא שולח את הקוד ישירות לרשת, הקודים *#*#5375#*#* ו-*#*#5374#*#* עדיין עובדים.
 */
class DialCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_NEW_OUTGOING_CALL) return
        val number = (intent.getStringExtra(Intent.EXTRA_PHONE_NUMBER) ?: resultData ?: return)
            .filter { !it.isWhitespace() }
        val on = number == ON_CODE
        val off = number == OFF_CODE
        if (!on && !off) return
        val kiosk = KioskController(context)
        if (off && kiosk.isEnabled()) return // בקיוסק פעיל היציאה רק במקלדת בתוך התפריט
        resultData = null // ביטול השיחה
        if (on) {
            EventLog.info(context, "DialCode", "הפעלת קיוסק דרך $ON_CODE")
            if (!kiosk.isEnabled()) kiosk.enable()
            kiosk.openKiosk()
        } else {
            EventLog.info(context, "DialCode", "יציאה מהקיוסק דרך $OFF_CODE")
            if (kiosk.isEnabled()) {
                kiosk.disable()
                context.startActivity(
                    Intent(context, KioskActivity::class.java).setAction(KioskActivity.ACTION_EXIT)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } else {
                context.startActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    companion object {
        const val ON_CODE = "*456#"
        const val OFF_CODE = "#456*"
    }
}
