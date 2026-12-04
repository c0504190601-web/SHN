package com.kosherride.filter.kiosk

import android.accessibilityservice.AccessibilityService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * במכשירים שבהם המקשים * ו-# ממופים בקושחה למקשי עוצמה, המערכת משנה עוצמה לפני שהאפליקציה רואה את המקש.
 * שירות נגישות עם סינון מקשים רואה את המקש לפני כן. כשמסך הקיוסק פתוח הוא בולע את מקשי העוצמה
 * ומעביר אותם לקיוסק כ-* ו-#.
 */
class KeyFilterService : AccessibilityService() {
    companion object { @Volatile var instance: KeyFilterService? = null }
    override fun onServiceConnected() { instance = this; super.onServiceConnected() }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
    fun lockScreen(): Boolean = android.os.Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val special = code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN ||
            code == KeyEvent.KEYCODE_STAR || code == KeyEvent.KEYCODE_POUND || code == KeyEvent.KEYCODE_ENDCALL
        if (!special) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            com.kosherride.filter.log.EventLog.info(this, "Key", "שירות מקשים: ${KeyEvent.keyCodeToString(code)} scan=${event.scanCode} קיוסק פתוח=${KioskActivity.current != null}")
        }
        val kiosk = KioskActivity.current ?: return false
        // גם * ו-# עצמם נבלעים כאן: בחלק מהקושחות המערכת משנה עוצמה כשהם נלחצים
        if (event.action == KeyEvent.ACTION_DOWN && !(code == KeyEvent.KEYCODE_ENDCALL && event.repeatCount > 0)) kiosk.injectKey(code, event)
        return true
    }
}
