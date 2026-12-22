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
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenHeight = 2340 * 2, softButtons = false, locale = "iw"),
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

    @Test fun b_wizard_step2() = paparazzi.snapshot { Frame { Page { PhoneWizard({}, {}, startStep = 2) } } }

    @Test fun c_wizard_step3() = paparazzi.snapshot { Frame { Page { PhoneWizard({}, {}, startStep = 3) } } }

    @Test fun d_other_methods() = paparazzi.snapshot {
        Frame { Page { val ctx = LocalContext.current; OtherMethods(DeviceOwnerManager(ctx), {}, startOpen = true) } }
    }

    @Test fun e_guide() = paparazzi.snapshot { Frame { Page { FullGuide {} } } }

    @Test fun f_pin_setup() = paparazzi.snapshot { Frame { PinSetupScreen(PinManager(LocalContext.current)) {} } }

    @Test fun g_pin_entry() = paparazzi.snapshot { Frame { PinEntryScreen(PinManager(LocalContext.current)) {} } }

    @Test fun h_components() = paparazzi.snapshot {
        Frame {
            Column(Modifier.fillMaxSize().background(RoadBg)) {
                RoadHeader()
                Column(Modifier.padding(16.dp)) {
                    KCard("חומת אש") {
                        androidx.compose.foundation.layout.Row {
                            RoadChip("סינון אתרים (מומלץ)", true) {}
                            RoadChip("חסימה לפי אפליקציה", false) {}
                        }
                        RoadButton(onClick = {}) { androidx.compose.material3.Text("כפתור ראשי") }
                        RoadOutlinedButton(onClick = {}) { androidx.compose.material3.Text("כפתור משני") }
                        androidx.compose.material3.Switch(checked = true, onCheckedChange = {})
                    }
                }
            }
        }
    }
}
