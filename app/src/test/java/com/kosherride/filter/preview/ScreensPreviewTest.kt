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

    /**
     * בסביבת הציור אין שירותי מערכת כמו ניהול מכשיר. מחזירים להם תחליף ריק (Mockito),
     * כדי שהמסכים יצוירו. זה רק לתצוגה; באפליקציה האמיתית לא משתנה כלום.
     */
    private class PreviewContext(base: android.content.Context) : android.content.ContextWrapper(base) {
        private val mocks = HashMap<String, Any>()
        private val classes = mapOf(
            android.content.Context.DEVICE_POLICY_SERVICE to android.app.admin.DevicePolicyManager::class.java,
            android.content.Context.USER_SERVICE to android.os.UserManager::class.java,
            android.content.Context.CONNECTIVITY_SERVICE to android.net.ConnectivityManager::class.java,
            android.content.Context.NOTIFICATION_SERVICE to android.app.NotificationManager::class.java,
            android.content.Context.CLIPBOARD_SERVICE to android.content.ClipboardManager::class.java,
            android.content.Context.WIFI_SERVICE to android.net.wifi.WifiManager::class.java,
            android.content.Context.TELEPHONY_SERVICE to android.telephony.TelephonyManager::class.java,
            android.content.Context.ACTIVITY_SERVICE to android.app.ActivityManager::class.java,
            android.content.Context.APP_OPS_SERVICE to android.app.AppOpsManager::class.java,
            android.content.Context.POWER_SERVICE to android.os.PowerManager::class.java,
            android.content.Context.BATTERY_SERVICE to android.os.BatteryManager::class.java,
        )
        override fun getApplicationContext(): android.content.Context = this
        override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences =
            PREFS.getOrPut(name) { MapPrefs() }
        override fun getSystemService(name: String): Any? =
            try { super.getSystemService(name) ?: mockFor(name) } catch (_: Throwable) { mockFor(name) }
        private fun mockFor(name: String): Any? =
            classes[name]?.let { c -> mocks.getOrPut(name) { org.mockito.Mockito.mock(c) } }
        override fun getPackageManager(): android.content.pm.PackageManager =
            try { super.getPackageManager() } catch (_: Throwable) { org.mockito.Mockito.mock(android.content.pm.PackageManager::class.java) }
    }

    /** הגדרות בזיכרון בלבד (בסביבת הציור ההגדרות האמיתיות לא נשמרות). */
    private class MapPrefs : android.content.SharedPreferences {
        val m = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = m
        override fun getString(k: String, d: String?) = m[k] as? String ?: d
        override fun getStringSet(k: String, d: MutableSet<String>?) = (m[k] as? MutableSet<String>) ?: d
        override fun getInt(k: String, d: Int) = m[k] as? Int ?: d
        override fun getLong(k: String, d: Long) = m[k] as? Long ?: d
        override fun getFloat(k: String, d: Float) = m[k] as? Float ?: d
        override fun getBoolean(k: String, d: Boolean) = m[k] as? Boolean ?: d
        override fun contains(k: String) = m.containsKey(k)
        override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
            override fun putString(k: String, v: String?) = apply { m[k] = v }
            override fun putStringSet(k: String, v: MutableSet<String>?) = apply { m[k] = v }
            override fun putInt(k: String, v: Int) = apply { m[k] = v }
            override fun putLong(k: String, v: Long) = apply { m[k] = v }
            override fun putFloat(k: String, v: Float) = apply { m[k] = v }
            override fun putBoolean(k: String, v: Boolean) = apply { m[k] = v }
            override fun remove(k: String) = apply { m.remove(k) }
            override fun clear() = apply { m.clear() }
            override fun commit() = true
            override fun apply() {}
        }
        override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    companion object { private val PREFS = HashMap<String, android.content.SharedPreferences>() }

    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        val ctx = androidx.compose.runtime.remember { PreviewContext(paparazzi.context) }
        KosherRideTheme {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalActivityResultRegistryOwner provides registry,
                LocalContext provides ctx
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

    @Test fun j_pin_entry() = paparazzi.snapshot {
        Frame {
            val ctx = LocalContext.current
            com.kosherride.filter.security.Prefs(ctx).apply { deviceId = "103"; deviceToken = "preview" }
            PinEntryScreen(PinManager(ctx)) {}
        }
    }

    @Test fun l_status() = paparazzi.snapshot {
        Frame {
            com.kosherride.filter.security.Prefs(LocalContext.current).apply { deviceId = "103"; deviceToken = "preview" }
            com.kosherride.filter.ui.screens.StatusScreen(onAdmin = {})
        }
    }

    @Test fun m_chat() = paparazzi.snapshot {
        Frame {
            val ctx = LocalContext.current
            com.kosherride.filter.security.Prefs(ctx).apply { deviceId = "103"; deviceToken = "preview" }
            ctx.getSharedPreferences("kosherride_chat", 0).edit().putString("msgs",
                "[{\"id\":1,\"a\":false,\"b\":\"שלום, אפשר לפתוח את האתר של הבנק?\",\"t\":\"2026-12-22T11:36:00Z\"}," +
                "{\"id\":2,\"a\":true,\"b\":\"כן, פתחתי. תנסה עכשיו\",\"t\":\"2026-12-22T11:38:00Z\"}]").apply()
            com.kosherride.filter.ui.screens.ChatScreen {}
        }
    }

    @Test fun n_status_unseen() = paparazzi.snapshot {
        Frame {
            val ctx = LocalContext.current
            com.kosherride.filter.security.Prefs(ctx).apply { deviceId = "103"; deviceToken = "preview" }
            ctx.getSharedPreferences("kosherride_chat", 0).edit().putInt("unseen", 1).apply()
            com.kosherride.filter.ui.screens.StatusScreen({}, {})
        }
    }

    @Test fun o_status_update() = paparazzi.snapshot {
        Frame {
            val ctx = LocalContext.current
            com.kosherride.filter.security.Prefs(ctx).apply { deviceId = "103"; deviceToken = "preview" }
            ctx.getSharedPreferences("kosherride_update", 0).edit().putString("available", "9.99").putLong("checked_at", System.currentTimeMillis()).apply()
            com.kosherride.filter.ui.screens.StatusScreen({}, {})
        }
    }

    @Test fun p_update_screen() = paparazzi.snapshot {
        Frame {
            val ctx = LocalContext.current
            ctx.getSharedPreferences("kosherride_update", 0).edit().putString("available", "9.99").apply()
            com.kosherride.filter.ui.screens.UpdateScreen {}
        }
    }

    @Test fun k_home_with_number() = paparazzi.snapshot {
        Frame {
            com.kosherride.filter.security.Prefs(LocalContext.current).apply { deviceId = "103"; deviceToken = "preview" }
            com.kosherride.filter.ui.screens.HomeScreen(5)
        }
    }

    private fun ads(ctx: android.content.Context, on: Boolean) = ctx.getSharedPreferences("kosherride_dns", 0).edit().putBoolean("ad_block", on).apply()
    @Composable private fun Off(tab: Int) { ads(LocalContext.current, true); com.kosherride.filter.ui.screens.HomeScreen(tab) }
    @Test fun q_off_dashboard() = paparazzi.snapshot { Frame { Off(0) } }.also { PREFS.clear() }
    @Test fun q_off_filtering() = paparazzi.snapshot { Frame { Off(3) } }.also { PREFS.clear() }
    @Test fun q_off_apps() = paparazzi.snapshot { Frame { Off(1) } }.also { PREFS.clear() }
}
