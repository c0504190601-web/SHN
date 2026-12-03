package com.kosherride.filter.kiosk

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.kosherride.filter.MainActivity
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.security.PinManager
import com.kosherride.filter.ui.theme.KosherRideTheme
import com.kosherride.filter.ui.theme.NeonCyan
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary

/**
 * מסך הבית של הקיוסק: חלון יחיד עם תפריט 12 האייקונים. כל אייקון פותח את האפליקציה שהמנהל שייך לו.
 * נעול ב-Lock Task; יציאה בלחיצה ארוכה על המקש הרך הימני (החץ) + קוד מנהל.
 */
class KioskActivity : ComponentActivity() {

    companion object {
        /** נשלח מקוד החייגן: יוצא מהקיוסק וחוזר למסך הבית המקורי. */
        const val ACTION_EXIT = "com.kosherride.filter.EXIT_KIOSK"
        @Volatile var maintenance: Boolean = false
    }

    private val controller by lazy { KioskController(this) }
    private val store by lazy { MenuStore(this) }
    private val settings by lazy { Pro30SettingsModel(this) }
    private var selected by mutableIntStateOf(0)
    private val dial = mutableStateOf("")
    private var dialing by mutableStateOf(false)

    /** מוסיף תו לחייגן; הקלדת #456* מכבה את הקיוסק ויוצאת למסך הבית המקורי. */
    private fun dialAppend(c: Char) {
        dial.value = (dial.value + c).takeLast(20)
        dialing = true
        if (dial.value.endsWith("#456*")) {
            dial.value = ""; dialing = false
            EventLog.info(this, "Kiosk", "יציאה מהקיוסק דרך #456* בחייגן")
            controller.disable()
            handleExit(Intent(ACTION_EXIT).setAction(ACTION_EXIT))
        } else if (dial.value.endsWith("*456#")) {
            dial.value = ""; dialing = false
        }
    }

    private fun call() {
        val n = dial.value
        if (n.isEmpty()) return
        dial.value = ""; dialing = false
        runCatching {
            val tm = getSystemService(TELECOM_SERVICE) as android.telecom.TelecomManager
            tm.placeCall(android.net.Uri.fromParts("tel", n, null), null)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (handleExit(intent)) return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // בקיוסק פעיל כפתור "חזרה" לא סוגר את מסך הבית
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (settings.visible) settings.onKey(KeyEvent.KEYCODE_BACK)
                else if (dialing) { dial.value = ""; dialing = false }
                else if (!controller.isEnabled()) finish()
            }
        })
        setContent {
            KosherRideTheme {
                if (settings.visible) Pro30Settings(settings, Modifier.fillMaxSize())
                else if (dialing) Pro30Dialer(dial.value, ::call, { if (dial.value.isEmpty()) dialing = false else { dial.value = dial.value.dropLast(1); if (dial.value.isEmpty()) dialing = false } }, Modifier.fillMaxSize())
                else Pro30Menu(
                    selected = selected,
                    onSlot = ::open,
                    onLeftKey = { open(selected) },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleExit(intent)
    }

    /** יציאה מהקיוסק (קוד חייגן): שחרור הנעילה וחזרה ל-Launcher המקורי. */
    private fun handleExit(intent: Intent?): Boolean {
        if (intent?.action != ACTION_EXIT) return false
        maintenance = false
        runCatching { stopLockTask() }
        controller.applyShade()
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
        return true
    }

    override fun onResume() {
        super.onResume()
        if (controller.isEnabled() && controller.isDeviceOwner() && !maintenance) {
            controller.refreshLockTaskPackages()
            runCatching { startLockTask() }
        } else if (!controller.isEnabled()) {
            // הקיוסק כובה (למשל מהאתר) בזמן שהמסך פתוח
            runCatching { stopLockTask() }
            finish()
        }
    }

    /** כשהמגע כבוי במסך התפריט, נגיעות נבלעות (חוץ מחלון הקוד). */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!store.touchEnabled) return true
        return super.dispatchTouchEvent(ev)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // מסך מלא: רואים רק את פס המצב של התפריט
        if (hasFocus) WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** שליטה במקשים (חיצים, OK, מקשים רכים) למכשירים עם מקלדת או שלט. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (settings.visible) return settings.onKey(keyCode)
        // ספרה/‏*/‏# (גם ממקלדת מלאה) פותחת את החייגן המובנה, בדיוק כמו בטלפון רגיל
        val uni = event.unicodeChar
        val ch = when {
            keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 && uni == 0 -> '0' + (keyCode - KeyEvent.KEYCODE_0)
            keyCode == KeyEvent.KEYCODE_STAR -> '*'
            keyCode == KeyEvent.KEYCODE_POUND -> '#'
            uni != 0 && uni.toChar() in "0123456789*#+" -> uni.toChar()
            else -> null
        }
        if (ch != null) { dialAppend(ch); return true }
        if (dialing) {
            when (keyCode) {
                KeyEvent.KEYCODE_DEL -> { dial.value = dial.value.dropLast(1); if (dial.value.isEmpty()) dialing = false }
                KeyEvent.KEYCODE_CALL, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SOFT_LEFT -> call()
                KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> { dial.value = ""; dialing = false }
            }
            return true
        }
        val count = MenuStore.SLOTS.size
        val cols = MenuStore.COLUMNS
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> selected = (selected - 1 + count) % count
            KeyEvent.KEYCODE_DPAD_RIGHT -> selected = (selected + 1) % count
            KeyEvent.KEYCODE_DPAD_UP -> selected = (selected - cols + count) % count
            KeyEvent.KEYCODE_DPAD_DOWN -> selected = (selected + cols) % count
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SOFT_LEFT ->
                if (event.repeatCount == 0) open(selected)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    private fun open(index: Int) {
        selected = index
        val pkg = store.packageFor(MenuStore.SLOTS[index])
        // בלי הודעות: שלא יהיה אפשר להבחין שזה לא מסך הבית המקורי
        if (pkg == null) {
            if (MenuStore.SLOTS[index].id == "settings") settings.open()
            return
        }
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return
        runCatching { startActivity(intent) }
    }
}
