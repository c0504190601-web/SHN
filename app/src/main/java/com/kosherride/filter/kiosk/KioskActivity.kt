package com.kosherride.filter.kiosk

import android.content.Context
import android.content.Intent
import android.os.Build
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
        /** הקוד היחיד: *456456# — יציאה מהקיוסק והעברה להגדרות אנדרואיד (בחירת מסך בית) */
        const val ADMIN_CODE = "*456456#"
        @Volatile var maintenance: Boolean = false
        /** מסך הקיוסק כשהוא בחזית (לשירות סינון המקשים). */
        @Volatile var current: KioskActivity? = null
    }

    private val controller by lazy { KioskController(this) }
    private val store by lazy { MenuStore(this) }
    private val settings by lazy { Pro30SettingsModel(this) }
    private val contacts by lazy { Pro30ContactsModel(this, ::placeCall) }
    private val callLog by lazy { Pro30CallLogModel(this, ::placeCall) }
    private val bluetooth by lazy { Pro30BluetoothModel(this) }
    private val calendar by lazy { Pro30CalendarModel(this) }
    private val calc by lazy { Pro30CalcModel() }
    private val clock by lazy { Pro30ClockModel(this) }
    private var selected by mutableIntStateOf(0)
    private var onHome by mutableStateOf(true)
    private val screenOffReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { controller.restoreScreenTimeout(); closeAll(); dial.value = ""; dialing = false; onHome = true }
    }

    /** סוגר את כל המסכים המובנים וחוזר למסך הבית. */
    private fun closeAll() {
        repeat(12) { if (settings.visible) settings.onKey(KeyEvent.KEYCODE_BACK) }
        repeat(12) { if (contacts.visible) contacts.back() }
        repeat(12) { if (callLog.visible) callLog.back() }
        repeat(12) { if (bluetooth.visible) bluetooth.back() }
        repeat(12) { if (calendar.visible) calendar.back() }
        repeat(12) { if (calc.visible) calc.back() }
        repeat(12) { if (clock.visible) clock.back() }
    }

    private fun anySub() = settings.visible || contacts.visible || callLog.visible || bluetooth.visible || calendar.visible || calc.visible || clock.visible

    /** המקש האדום: חזרה למסך הבית; בלחיצה נוספת (כבר במסך הבית) כיבוי המסך. */
    private fun endPressed() {
        if (anySub() || dialing || !onHome) {
            closeAll(); dial.value = ""; origin.setLength(0); dialing = false; onHome = true
        } else {
            // השהיה קצרה: שחרור המקש לא יעיר את המסך מיד אחרי הכיבוי
            EventLog.info(this, "Key", "מקש אדום במסך הבית: מכבה מסך")
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                EventLog.info(this, "Key", "כיבוי מסך: " + controller.lockScreen())
            }, 300)
        }
    }

    private fun openShortcut(id: String) {
        val slot = MenuStore.SHORTCUTS.firstOrNull { it.id == id } ?: return
        val pkg = store.packageFor(slot) ?: return
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return
        runCatching { startActivity(intent) }
    }

    private fun openById(id: String) {
        val i = MenuStore.SLOTS.indexOfFirst { it.id == id }
        if (i >= 0) open(i)
    }
    private val dial = mutableStateOf("")
    private var dialing by mutableStateOf(false)

    /** מוסיף תו לחייגן; הקלדת #456* מכבה את הקיוסק ויוצאת למסך הבית המקורי. */
    private fun dialAppend(c: Char, fromVolume: Boolean = false) {
        dial.value = (dial.value + c).takeLast(20)
        origin.append(if (fromVolume) 'v' else 'k')
        if (origin.length > 20) origin.delete(0, origin.length - 20)
        dialing = true
        val d = dial.value
        // הקוד היחיד: *456456# מכבה את הקיוסק וחוזר למסך הבית המקורי
        if (d.endsWith(ADMIN_CODE)) {
            dial.value = ""; origin.setLength(0); dialing = false
            EventLog.info(this, "Kiosk", "יציאה מהקיוסק לבחירת מסך הבית דרך קוד החייגן")
            handleExit(Intent(ACTION_EXIT).setAction(ACTION_EXIT))
        }
    }

    private fun call() {
        val n = dial.value
        if (n.isEmpty()) return
        dial.value = ""; origin.setLength(0); dialing = false
        placeCall(n)
    }

    private fun placeCall(n: String) {
        runCatching {
            val tm = getSystemService(TELECOM_SERVICE) as android.telecom.TelecomManager
            tm.placeCall(android.net.Uri.fromParts("tel", n, null), null)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (handleExit(intent)) return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        runCatching {
            val f = android.content.IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOffReceiver, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(screenOffReceiver, f)
        }
        // בקיוסק פעיל כפתור "חזרה" לא סוגר את מסך הבית
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (settings.visible) settings.onKey(KeyEvent.KEYCODE_BACK)
                else if (contacts.visible) contacts.back()
                else if (callLog.visible) callLog.back()
                else if (bluetooth.visible) bluetooth.back()
                else if (calendar.visible) calendar.back()
                else if (calc.visible) calc.back()
                else if (clock.visible) clock.back()
                else if (!onHome && !dialing) onHome = true
                else if (dialing) { dial.value = dial.value.dropLast(1); origin.setLength(maxOf(0, origin.length - 1)); if (dial.value.isEmpty()) dialing = false }
                // לא סוגרים לעולם: אם זה מסך הבית היחיד, סגירה משאירה מסך שחור
            }
        })
        setContent {
            KosherRideTheme {
                if (settings.visible) Pro30Settings(settings, Modifier.fillMaxSize())
                else if (contacts.visible) Pro30Contacts(contacts, Modifier.fillMaxSize())
                else if (callLog.visible) Pro30CallLog(callLog, Modifier.fillMaxSize())
                else if (bluetooth.visible) Pro30Bluetooth(bluetooth, Modifier.fillMaxSize())
                else if (calendar.visible) Pro30Calendar(calendar, Modifier.fillMaxSize())
                else if (calc.visible) Pro30Calculator(calc, Modifier.fillMaxSize())
                else if (clock.visible) Pro30Clock(clock, Modifier.fillMaxSize())
                else if (dialing) Pro30Dialer(dial.value, ::call, { if (dial.value.isEmpty()) dialing = false else { dial.value = dial.value.dropLast(1); if (dial.value.isEmpty()) dialing = false } }, Modifier.fillMaxSize())
                else if (onHome) Pro30Home(1, { onHome = false }, { openById("contacts") }, Modifier.fillMaxSize())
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
        if (!handleExit(intent) && intent.hasCategory(Intent.CATEGORY_HOME)) { closeAll(); dial.value = ""; dialing = false; onHome = true }
    }

    /** יציאה מהקיוסק (קוד חייגן): שחרור הנעילה וחזרה ל-Launcher המקורי. */
    private fun handleExit(intent: Intent?): Boolean {
        if (intent?.action != ACTION_EXIT) return false
        maintenance = false
        // מכבים קיוסק (מנקה את מסך הבית הקבוע ואת הנעילה) ואז פותחים את בחירת מסך הבית של אנדרואיד
        controller.disable()
        runCatching { stopLockTask() }
        controller.applyShade()
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK
        runCatching { startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS).addFlags(flags)) }
            .recoverCatching { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(flags)) }
            .onFailure { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(flags)) }
        finish()
        return true
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOffReceiver) }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        current = this
        controller.enableKeyService()
        if (controller.isEnabled() && controller.isDeviceOwner() && !maintenance) {
            controller.refreshLockTaskPackages()
            runCatching { startLockTask() }
        } else if (!controller.isEnabled()) {
            // הקיוסק כובה (למשל מהאתר/מהאפליקציה): משחררים את הנעילה אבל נשארים על התפריט,
            // כדי שלא יישאר מסך שחור כשהמסך הזה הוא מסך הבית היחיד במכשיר
            runCatching { stopLockTask() }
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

    override fun onPause() {
        if (current === this) current = null
        super.onPause()
    }

    /** מקש שנבלע בשירות הנגישות (מקשי עוצמה שהם בעצם * ו-#). */
    fun injectKey(code: Int, event: KeyEvent) { handleKey(code, event) }

    private val consumedUp = HashSet<Int>()
    /** מקור כל תו בחייגן: 'v' = הגיע ממקש עוצמה (במכשירים שבהם * ו-# שולחים מקשי עוצמה). */
    private val origin = StringBuilder()

    /**
     * המקשים נתפסים כאן, לפני שה-Compose מקבל אותם. אחרת Compose משתמש בחצים וב-OK לניווט פוקוס
     * פנימי ולפעמים בולע אותם, וזה מה שגרם ללחיצות שלא עובדות.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        // אבחון: רושם ביומן האפליקציה כל מקש שאינו חץ/OK/ספרה, כדי לדעת מה * ו-# שולחים בפועל
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER &&
            code !in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9
        ) {
            EventLog.info(this, "Key", "מקש ${KeyEvent.keyCodeToString(code)} scan=${event.scanCode} unicode=${event.unicodeChar} meta=${event.metaState} dev=${event.deviceId}")
        }
        if (event.action == KeyEvent.ACTION_UP) {
            if (consumedUp.remove(code)) return true
            return super.dispatchKeyEvent(event)
        }
        if (code == KeyEvent.KEYCODE_ENDCALL) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) { endPressed(); consumedUp.add(code) }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && handleKey(code, event)) {
            consumedUp.add(code)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleKey(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ENDCALL) {
            if (event.repeatCount == 0) { EventLog.info(this, "Key", "התקבל מקש אדום"); endPressed() }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) return false   // "חזרה" מטופל ב-callback
        if (bluetooth.visible) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
            return bluetooth.onKey(keyCode, event)
        }
        if (calendar.visible) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
            return calendar.onKey(keyCode, event)
        }
        if (calc.visible) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
            return calc.onKey(keyCode, event)
        }
        if (clock.visible) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
            return clock.onKey(keyCode, event)
        }
        if (callLog.visible) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
            return callLog.onKey(keyCode, event)
        }
        if (contacts.visible) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
            return contacts.onKey(keyCode, event)
        }
        if (settings.visible) {
            // במסך ההגדרות מקשי העוצמה משמשים כ-* ו-# רק להקלדה; כאן הם פשוט נבלעים
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
            return settings.onKey(keyCode)
        }
        // ספרה/‏*/‏# פותחת את החייגן המובנה, כמו בטלפון רגיל
        val uni = event.unicodeChar
        var fromVolume = false
        val ch = when {
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN -> { fromVolume = true; '*' }
            keyCode == KeyEvent.KEYCODE_VOLUME_UP -> { fromVolume = true; '#' }
            keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 && uni == 0 -> '0' + (keyCode - KeyEvent.KEYCODE_0)
            keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> '0' + (keyCode - KeyEvent.KEYCODE_NUMPAD_0)
            keyCode == KeyEvent.KEYCODE_STAR || keyCode == KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> '*'
            keyCode == KeyEvent.KEYCODE_POUND -> '#'
            uni != 0 && uni.toChar() in "0123456789*#+" -> uni.toChar()
            else -> null
        }
        if (ch != null) {
            if (event.repeatCount == 0) dialAppend(ch, fromVolume)
            return true
        }
        if (dialing) {
            if (event.repeatCount == 0) when (keyCode) {
                KeyEvent.KEYCODE_DEL -> { dial.value = dial.value.dropLast(1); origin.setLength(maxOf(0, origin.length - 1)); if (dial.value.isEmpty()) dialing = false }
                KeyEvent.KEYCODE_CALL, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_F1 -> call()
                KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_ESCAPE -> { dial.value = dial.value.dropLast(1); origin.setLength(maxOf(0, origin.length - 1)); if (dial.value.isEmpty()) dialing = false }
            }
            return true
        }
        if (onHome) {
            if (event.repeatCount == 0) EventLog.info(this, "Key", "מסך הבית: ${KeyEvent.keyCodeToString(keyCode)} scan=${event.scanCode}")
            val shortcut = when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> "home_up"; KeyEvent.KEYCODE_DPAD_DOWN -> "home_down"
                KeyEvent.KEYCODE_DPAD_LEFT -> "home_left"; KeyEvent.KEYCODE_DPAD_RIGHT -> "home_right"
                else -> null
            }
            when {
                shortcut != null -> if (event.repeatCount == 0) openShortcut(shortcut)
                keyCode == KeyEvent.KEYCODE_SOFT_RIGHT || keyCode == KeyEvent.KEYCODE_BUTTON_R1 || keyCode == KeyEvent.KEYCODE_F2 ->
                    if (event.repeatCount == 0) openById("contacts")
                keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                    keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_BUTTON_SELECT || keyCode == KeyEvent.KEYCODE_BUTTON_L1 ||
                    keyCode == KeyEvent.KEYCODE_SOFT_LEFT || keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_F1 ->
                    if (event.repeatCount == 0) onHome = false
                else -> return false
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_SOFT_RIGHT || keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_F2) {
            if (event.repeatCount == 0) onHome = true
            return true
        }
        val count = MenuStore.SLOTS.size
        val cols = MenuStore.COLUMNS
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> selected = (selected - 1 + count) % count
            KeyEvent.KEYCODE_DPAD_RIGHT -> selected = (selected + 1) % count
            KeyEvent.KEYCODE_DPAD_UP -> selected = (selected - cols + count) % count
            KeyEvent.KEYCODE_DPAD_DOWN -> selected = (selected + cols) % count
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_SOFT_LEFT,
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_F1 ->
                if (event.repeatCount == 0) open(selected)
            else -> return false
        }
        return true
    }

    private fun open(index: Int) {
        selected = index
        val pkg = store.packageFor(MenuStore.SLOTS[index])
        // בלי הודעות: שלא יהיה אפשר להבחין שזה לא מסך הבית המקורי
        if (pkg == null) {
            when (MenuStore.SLOTS[index].id) {
                "settings" -> settings.open()
                "contacts" -> contacts.open()
                "calls" -> callLog.open()
                "calculator" -> calc.open()
                "calendar" -> calendar.open()
                "bluetooth" -> bluetooth.open()
                "clock" -> clock.open()
            }
            return
        }
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return
        runCatching { startActivity(intent) }
    }
}
