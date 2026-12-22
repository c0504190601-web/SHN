package com.kosherride.filter

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.kosherride.filter.devadmin.DeviceOwnerManager
import com.kosherride.filter.security.PinManager
import com.kosherride.filter.ui.screens.HomeScreen
import com.kosherride.filter.ui.screens.OnboardingScreen
import com.kosherride.filter.ui.screens.PinEntryScreen
import com.kosherride.filter.ui.screens.PinSetupScreen
import com.kosherride.filter.ui.screens.StatusScreen
import com.kosherride.filter.ui.theme.KosherRideTheme

class MainActivity : ComponentActivity() {

    private enum class Phase { ONBOARD, SETUP_PIN, STATUS, CHAT, UPDATE, ENTER_PIN, HOME }

    // המצב נשמר ברמת ה-Activity כדי שאפשר יהיה לנעול מחדש כשהאפליקציה יוצאת לרקע
    private var phase by mutableStateOf(Phase.ONBOARD)
    private var stoppedAt = 0L

    /** אזור הניהול ננעל מחדש אחרי יציאה לרקע (למשל דרך "אחרונים"), אחרת נשאר פתוח בלי קוד. */
    override fun onStop() {
        super.onStop()
        stoppedAt = android.os.SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        val away = android.os.SystemClock.elapsedRealtime() - stoppedAt
        if (stoppedAt > 0 && away > RELOCK_AFTER_MS && phase == Phase.HOME && PinManager(this).isPinSet) {
            phase = lockedPhase()
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(com.kosherride.filter.chat.ChatStore.EXTRA_OPEN_CHAT, false) &&
            (phase == Phase.STATUS || phase == Phase.ENTER_PIN)) phase = Phase.CHAT
    }

    /** מכשיר מנוהל ננעל למסך הפתיחה ("המכשיר שלך מסונן"); בלי ניהול ישר לקוד. */
    private fun lockedPhase(): Phase =
        if (DeviceOwnerManager(this).isDeviceOwner()) Phase.STATUS else Phase.ENTER_PIN

    companion object {
        /** זמן חסד קצר: חזרה ממסך הרשאה של המערכת לא תדרוש קוד שוב. */
        private const val RELOCK_AFTER_MS = 20_000L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pm = PinManager(this)
        val owner = DeviceOwnerManager(this)

        // עדכון שנקטע באמצע (נעילה או הגבלות שהורדו לרגע) — מחזירים הכול
        runCatching { com.kosherride.filter.update.AppUpdater.recoverIfStuck(applicationContext, afterBoot = false) }

        // חיבור אוטומטי לשרת (נרשם רק אחרי הפעלת Device Owner)
        com.kosherride.filter.sync.SyncScheduler.now(this)
        com.kosherride.filter.watermark.WatermarkController.sync(this)
        // אנדרואיד 13+: כמנהלת המכשיר האפליקציה מאשרת לעצמה התראות, אחרת "הודעה מהמנהל" לא הייתה מופיעה
        if (android.os.Build.VERSION.SDK_INT >= 33 && owner.isDeviceOwner()) runCatching {
            (getSystemService(DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager).setPermissionGrantState(
                com.kosherride.filter.admin.AdminReceiver.component(this), packageName,
                android.Manifest.permission.POST_NOTIFICATIONS,
                android.app.admin.DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }
        // הגבלות שהוסרו מהרשימה: מכובות פעם אחת אם היו דלוקות
        Thread { runCatching { com.kosherride.filter.restrictions.RestrictionsManager(applicationContext).clearRemovedOnce() } }.start()
        // ניקוי חד-פעמי של הגדרות הקיוסק הישן (הקיוסק הוסר)
        Thread { runCatching { com.kosherride.filter.devadmin.LegacyKioskCleanup.runOnce(applicationContext) } }.start()
        // רשימת האפליקציות ה"ידועות" נקבעת כבר בפתיחה הראשונה (ולא רק כשנכנסים ללוח הבקרה),
        // כך שאפליקציה שתותקן אחר כך תמיד תזוהה כחדשה וממתינה לאישור.
        if (owner.isDeviceOwner()) Thread {
            runCatching {
                com.kosherride.filter.apps.AppPolicyStore(applicationContext)
                    .seedKnownIfEmpty(com.kosherride.filter.apps.AppRepository(applicationContext).allPackageNames())
            }
        }.start()

        // סדר פתיחה: אם האפליקציה עדיין לא מנהלת את המכשיר — קודם מסך ההפעלה (לפני הקוד),
        // ורק אחריו הקוד (הזנה אם כבר הוגדר, אחרת הגדרה ראשונה).
        fun afterOnboard(): Phase = if (pm.isPinSet) lockedPhase() else Phase.SETUP_PIN
        fun initialPhase(): Phase = if (!owner.isDeviceOwner()) Phase.ONBOARD else afterOnboard()

        // עדכון שרץ עכשיו (המסך נוצר מחדש באמצע) — חוזרים למסך העדכון ולא מאבדים אותו
        phase = if (com.kosherride.filter.update.AppUpdater.active) Phase.UPDATE else initialPhase()
        // לחיצה על התראת "הודעה מהמנהל"
        if (phase == Phase.STATUS && intent?.getBooleanExtra(com.kosherride.filter.chat.ChatStore.EXTRA_OPEN_CHAT, false) == true) phase = Phase.CHAT
        setContent {
            KosherRideTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    // אנדרואיד 15 מצייר מתחת לשורת המצב ולמקלדת; הריווח שומר שהכותרת ושדה ההודעה יישארו גלויים
                    Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                        when (phase) {
                            Phase.ONBOARD -> OnboardingScreen(
                                onReady = {
                                    // הניהול הופעל עכשיו: רישום לשרת וקביעת רשימת האפליקציות הקיימות
                                    com.kosherride.filter.sync.SyncScheduler.now(applicationContext)
                                    Thread {
                                        runCatching {
                                            com.kosherride.filter.apps.AppPolicyStore(applicationContext)
                                                .seedKnownIfEmpty(com.kosherride.filter.apps.AppRepository(applicationContext).allPackageNames())
                                        }
                                    }.start()
                                    phase = afterOnboard()
                                },
                                onSkipLimited = { phase = afterOnboard() }
                            )
                            Phase.SETUP_PIN -> PinSetupScreen(pm) { phase = Phase.HOME }
                            Phase.STATUS -> StatusScreen(
                                onAdmin = { phase = Phase.ENTER_PIN }, onChat = { phase = Phase.CHAT },
                                onUpdate = { phase = Phase.UPDATE }
                            )
                            Phase.UPDATE -> com.kosherride.filter.ui.screens.UpdateScreen(onCancel = { phase = Phase.STATUS })
                            Phase.CHAT -> com.kosherride.filter.ui.screens.ChatScreen(onBack = { phase = lockedPhase() })
                            Phase.ENTER_PIN -> {
                                // חזרה מהקוד למסך הפתיחה (במכשיר מנוהל)
                                androidx.activity.compose.BackHandler(enabled = owner.isDeviceOwner()) { phase = Phase.STATUS }
                                PinEntryScreen(pm) { phase = Phase.HOME }
                            }
                            Phase.HOME -> HomeScreen()
                        }
                    }
                }
            }
        }
    }
}
