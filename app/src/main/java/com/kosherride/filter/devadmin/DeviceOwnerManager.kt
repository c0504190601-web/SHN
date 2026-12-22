package com.kosherride.filter.devadmin

import android.app.admin.DevicePolicyManager
import android.content.Context
import com.kosherride.filter.admin.AdminReceiver
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.root.RootUtil

/**
 * בדיקת מצב Device Owner והפעלתו דרך Root.
 * המצב נבדק מול ה-API האמיתי בכל פעם — בלי "הצלחה מדומה".
 */
class DeviceOwnerManager(private val ctx: Context) {

    // as? — אם השירות לא זמין (למשל בתצוגה מקדימה של המסכים) מתנהגים כמו "לא מנוהל" במקום לקרוס
    private val dpm: DevicePolicyManager? =
        runCatching { ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager }.getOrNull()

    fun isDeviceOwner(): Boolean = dpm?.isDeviceOwnerApp(ctx.packageName) == true

    fun isAdminActive(): Boolean = dpm?.isAdminActive(AdminReceiver.component(ctx)) == true

    data class ActivationResult(val ok: Boolean, val message: String)

    /**
     * ניסיון הפיכה ל-Device Owner דרך Root.
     * מריץ dpm set-device-owner כ-root ואז מאמת מול ה-API.
     * מחזיר תוצאה אמיתית — לא מבטיח הצלחה אם ה-API לא אישר.
     */
    fun activateViaRoot(): ActivationResult {
        if (isDeviceOwner()) return ActivationResult(true, "הטלפון כבר מנוהל.")
        // מנסים גם אם su לא נמצא בנתיבים המוכרים (יש פתרונות רוט שמסתירים אותו)
        val suSeen = RootUtil.isSuPresent()
        val sh = RootUtil.run("dpm set-device-owner com.kosherride.filter/.admin.AdminReceiver")
        // אימות מצב בפועל, לא לפי פלט הפקודה בלבד (המערכת מעדכנת תוך רגע)
        var now = isDeviceOwner()
        if (!now) { Thread.sleep(800); now = isDeviceOwner() }
        return if (now) {
            RootUtil.run("appops set com.kosherride.filter SYSTEM_ALERT_WINDOW allow")
            EventLog.info(ctx, "DeviceOwner", "הופעל דרך Root")
            ActivationResult(true, "הניהול הופעל.")
        } else {
            val raw = (sh.err + "\n" + sh.out).trim()
            if (sh.exit == -1 && !suSeen) {
                EventLog.warn(ctx, "DeviceOwner", "אין רוט: $raw")
                return ActivationResult(false, "לא נמצא רוט בטלפון הזה. השתמש בהפעלה בטלפון עצמו או מהמחשב.")
            }
            EventLog.error(ctx, "DeviceOwner", "כשל הפעלה דרך Root: $raw")
            ActivationResult(false, ActivationErrors.explain(raw))
        }
    }
}
