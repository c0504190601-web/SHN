package com.kosherride.filter.kiosk

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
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
    private var selected by mutableIntStateOf(0)
    private var showPin by mutableStateOf(false)
    private val typed = StringBuilder()
    private var lastKeyAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (handleExit(intent)) return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // בקיוסק פעיל כפתור "חזרה" לא סוגר את מסך הבית
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!controller.isEnabled()) finish()
            }
        })
        setContent {
            KosherRideTheme {
                Pro30Menu(
                    selected = selected,
                    onSlot = ::open,
                    onLeftKey = { open(selected) },
                    onRightKeyLongPress = { showPin = true },
                    modifier = Modifier.fillMaxSize()
                )
                if (showPin) {
                    MaintenancePinDialog(
                        onDismiss = { showPin = false },
                        onSuccess = { showPin = false; enterMaintenance() }
                    )
                }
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
        if (!store.touchEnabled && !showPin) return true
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
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SOFT_RIGHT -> event.startTracking()
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SOFT_RIGHT) {
            showPin = true
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    private fun open(index: Int) {
        selected = index
        val pkg = store.packageFor(MenuStore.SLOTS[index])
        if (pkg == null) {
            toast("לא הוגדרה אפליקציה לאייקון הזה")
            return
        }
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null || runCatching { startActivity(intent) }.isFailure) {
            toast("לא ניתן לפתוח את האפליקציה")
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun enterMaintenance() {
        maintenance = true
        runCatching { stopLockTask() }
        controller.restoreShade()
        EventLog.warn(this, "Kiosk", "כניסה למצב תחזוקה")
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun MaintenancePinDialog(onDismiss: () -> Unit, onSuccess: () -> Unit) {
    val ctx = LocalContext.current
    val pm = remember { PinManager(ctx) }
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("מצב תחזוקה", color = NeonCyan) },
        text = {
            Column {
                Text("הקלד קוד מנהל כדי לצאת זמנית מהקיוסק.", color = TextMuted, fontSize = 13.sp)
                OutlinedTextField(
                    value = pin, onValueChange = { pin = it.filter { c -> c.isDigit() } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.padding(top = 8.dp)
                )
                err?.let { Text(it, color = TextPrimary, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (pm.verify(pin)) {
                    is PinManager.Result.Success -> onSuccess()
                    is PinManager.Result.Locked -> err = "יותר מדי ניסיונות, המתן"
                    else -> { err = "קוד שגוי"; pin = "" }
                }
            }) { Text("אישור") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } }
    )
}
