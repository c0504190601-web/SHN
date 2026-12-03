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
    private val typed = StringBuilder()
    private var lastKeyAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (handleExit(intent)) return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // בקיוסק פעיל כפתור "חזרה" לא סוגר את מסך הבית
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (settings.visible) settings.onKey(KeyEvent.KEYCODE_BACK)
                else if (!controller.isEnabled()) finish()
            }
        })
        setContent {
            KosherRideTheme {
                if (settings.visible) Pro30Settings(settings, Modifier.fillMaxSize())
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
        // קוד יציאה מוסתר: מקלידים #456* על מקלדת המכשיר, בלי צורך באפליקציית טלפון
        val ch = when (keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + (keyCode - KeyEvent.KEYCODE_0)
            KeyEvent.KEYCODE_STAR -> '*'
            KeyEvent.KEYCODE_POUND -> '#'
            else -> null
        }
        if (ch != null) {
            val now = System.currentTimeMillis()
            if (now - lastKeyAt > 3000) typed.clear()
            lastKeyAt = now
            typed.append(ch)
            if (typed.length > 8) typed.delete(0, typed.length - 8)
            if (typed.endsWith("#456*")) {
                typed.clear()
                EventLog.info(this, "Kiosk", "יציאה מהקיוסק דרך #456* במקלדת")
                controller.disable()
                handleExit(Intent(ACTION_EXIT).setAction(ACTION_EXIT))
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
