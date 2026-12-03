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
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        val kiosk = KioskActivity.current ?: return false
        if (event.action == KeyEvent.ACTION_DOWN) kiosk.injectKey(code, event)
        return true
    }
}
