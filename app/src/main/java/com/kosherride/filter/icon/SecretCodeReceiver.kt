package com.kosherride.filter.icon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kosherride.filter.MainActivity
import com.kosherride.filter.kiosk.KioskActivity
import com.kosherride.filter.kiosk.KioskController
import com.kosherride.filter.log.EventLog

/**
 * קוד חייגן סודי: *#*#5374#*#* (יציאה/כניסה), *#*#5375#*#* (הפעלת קיוסק בלי קוד מנהל)
 * - כשהקיוסק פעיל: מכבה אותו וחוזר למסך הבית המקורי.
 * - כשהקיוסק כבוי: פותח את האפליקציה (עדיין נדרש קוד מנהל). שימושי כשהאייקון מוסתר.
 * הערה: חלק מהמכשירים/גרסאות מגבילים שידור SECRET_CODE — יש לבדוק לפי דגם.
 */
class SecretCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "android.provider.Telephony.SECRET_CODE") {
            val kiosk = KioskController(context)
            if (intent.data?.host == "5375") {
                // הפעלת קיוסק בלי קוד מנהל
                EventLog.info(context, "SecretCode", "הפעלת קיוסק דרך קוד חייגן")
                if (!kiosk.isEnabled()) kiosk.enable()
                kiosk.openKiosk()
            } else if (kiosk.isEnabled()) {
                // קיוסק פעיל: הקוד מכבה אותו וחוזר למסך הבית המקורי. משם פותחים את אפליקציית החסימה (קוד מנהל).
                EventLog.info(context, "SecretCode", "יציאה מהקיוסק דרך קוד חייגן")
                kiosk.disable()
                context.startActivity(
                    Intent(context, KioskActivity::class.java).setAction(KioskActivity.ACTION_EXIT)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } else {
                EventLog.info(context, "SecretCode", "כניסה דרך קוד חייגן")
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}
