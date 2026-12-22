package com.kosherride.filter.preview

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityOptionsCompat
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.kosherride.filter.devadmin.DeviceOwnerManager
import com.kosherride.filter.security.PinManager
import com.kosherride.filter.ui.KCard
import com.kosherride.filter.ui.RoadChip
import com.kosherride.filter.ui.RoadHeader
import com.kosherride.filter.ui.RoadButton
import com.kosherride.filter.ui.RoadOutlinedButton
import com.kosherride.filter.ui.screens.FullGuide
import com.kosherride.filter.ui.screens.OnboardingScreen
import com.kosherride.filter.ui.screens.OtherMethods
import com.kosherride.filter.ui.screens.PhoneWizard
import com.kosherride.filter.ui.screens.PinEntryScreen
import com.kosherride.filter.ui.screens.PinSetupScreen
import com.kosherride.filter.ui.theme.KosherRideTheme
import com.kosherride.filter.ui.theme.RoadBg
import org.junit.Rule
import org.junit.Test

/** תצוגה מקדימה של המסכים (לא בדיקה): מצייר תמונות כדי לבדוק עיצוב בלי טלפון. */
class ScreensPreviewTest {

    @get:Rule
    val paparazzi = Paparazzi(
        // מולטימדיה לרוחב: 1024×600 בצפיפות 160 (1dp = פיקסל אחד)
        deviceConfig = DeviceConfig.PIXEL_5.copy(
            screenWidth = 1024, screenHeight = 600, xdpi = 160, ydpi = 160,
            density = com.android.resources.Density.MEDIUM,
            orientation = com.android.resources.ScreenOrientation.LANDSCAPE,
            softButtons = false, locale = "iw"
        ),
        theme = "android:Theme.Material.Light.NoActionBar",
        maxPercentDifference = 100.0,
        useDeviceResolution = true
    )

    private val registry = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {}
        }
    }

    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        KosherRideTheme {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalActivityResultRegistryOwner provides registry
            ) { Surface(Modifier.fillMaxSize()) { content() } }
        }
    }

    @Composable
    private fun Page(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().background(RoadBg)) {
            RoadHeader(subtitle = "הפעלת ניהול המכשיר")
            Column(Modifier.padding(16.dp)) { content() }
        }
    }

    @Test fun a_onboarding() = paparazzi.snapshot { Frame { OnboardingScreen(onReady = {}, onSkipLimited = {}) } }

    @Test fun b_home_dashboard() = paparazzi.snapshot { Frame { com.kosherride.filter.ui.screens.HomeScreen(0) } }

    @Test fun c_home_firewall() = paparazzi.snapshot { Frame { com.kosherride.filter.ui.screens.HomeScreen(2) } }

    @Test fun d_home_filtering() = paparazzi.snapshot { Frame { com.kosherride.filter.ui.screens.HomeScreen(3) } }

    @Test fun e_home_restrictions() = paparazzi.snapshot { Frame { com.kosherride.filter.ui.screens.HomeScreen(5) } }

    @Test fun f_home_apps() = paparazzi.snapshot { Frame { com.kosherride.filter.ui.screens.HomeScreen(1) } }

    @Test fun g_home_diag() = paparazzi.snapshot { Frame { com.kosherride.filter.ui.screens.HomeScreen(4) } }

    @Test fun h_wizard_step3() = paparazzi.snapshot { Frame { Page { PhoneWizard({}, {}, startStep = 3, wide = true) } } }

    @Test fun i_plate() = paparazzi.snapshot { Frame { Column(Modifier.background(RoadBg).padding(16.dp)) { com.kosherride.filter.ui.LicensePlate("103", fontSize = 48.sp) } } }

    @Test fun j_pin_entry() = paparazzi.snapshot { Frame { PinEntryScreen(PinManager(LocalContext.current)) {} } }
}
