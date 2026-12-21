package com.kosherride.filter

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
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
import com.kosherride.filter.security.Prefs
import com.kosherride.filter.ui.screens.HomeScreen
import com.kosherride.filter.ui.screens.OnboardingScreen
import com.kosherride.filter.ui.screens.PinEntryScreen
import com.kosherride.filter.ui.screens.PinSetupScreen
import com.kosherride.filter.ui.theme.KosherRideTheme

class MainActivity : ComponentActivity() {

    private enum class Phase { ONBOARD, SETUP_PIN, ENTER_PIN, HOME }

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
            phase = Phase.ENTER_PIN
        }
    }

    companion object {
        /** זמן חסד קצר: חזרה ממסך הרשאה של המערכת לא תדרוש קוד שוב. */
        private const val RELOCK_AFTER_MS = 20_000L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pm = PinManager(this)
        val prefs = Prefs(this)
        val owner = DeviceOwnerManager(this)

        // חיבור אוטומטי לשרת (נרשם רק אחרי הפעלת Device Owner)
        com.kosherride.filter.sync.SyncScheduler.now(this)
        com.kosherride.filter.firewall.FirewallController(this).fixLockdown()
        com.kosherride.filter.watermark.WatermarkController.sync(this)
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
        fun afterOnboard(): Phase = if (pm.isPinSet) Phase.ENTER_PIN else Phase.SETUP_PIN
        fun initialPhase(): Phase = if (!owner.isDeviceOwner()) Phase.ONBOARD else afterOnboard()

        phase = initialPhase()
        setContent {
            KosherRideTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize()) {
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
                            Phase.SETUP_PIN -> PinSetupScreen(pm) {
                                prefs.setupDone = true
                                phase = Phase.HOME
                            }
                            Phase.ENTER_PIN -> PinEntryScreen(pm) { phase = Phase.HOME }
                            Phase.HOME -> HomeScreen()
                        }
                    }
                }
            }
        }
    }
}
