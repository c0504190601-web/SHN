package com.kosherride.filter.kiosk

import android.app.KeyguardManager
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import com.kosherride.filter.ui.theme.KosherRideTheme

/** מסך צלצול של שעון מעורר, בסגנון הפרו 30. נדנוד = 5 דקות. */
class AlarmRingActivity : ComponentActivity() {
    private var player: MediaPlayer? = null
    private var alarm: Alarm? = null
    private val handler = Handler(Looper.getMainLooper())
    private var done = false
    private var eventId = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        @Suppress("DEPRECATION")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        runCatching { (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).requestDismissKeyguard(this, null) }
        val id = intent.getIntExtra(AlarmStore.EXTRA_ID, -1)
        eventId = intent.getIntExtra(CalendarStore.EXTRA_EVENT, -1)
        alarm = if (eventId >= 0) null else AlarmStore.load(this).find { it.id == id }
        startSound()
        handler.postDelayed({ finishAlarm(false) }, 60_000)
        val a = alarm
        val time = if (a != null) "%02d:%02d".format(a.h, a.m) else intent.getStringExtra(CalendarStore.EXTRA_TIME) ?: "--:--"
        val evTitle = intent.getStringExtra(CalendarStore.EXTRA_TITLE)
        setContent {
            KosherRideTheme {
                P30Screen(Modifier.fillMaxSize(), if (evTitle != null) "לוח שנה" else "שעון מעורר", if (evTitle != null) "אישור" else "נדנוד", if (evTitle != null) "אישור" else "עצור", { finishAlarm(true) }, { finishAlarm(false) }) { d ->
                    d.T(time, 0f, 100f, PW, 70f, 54f, TextAlign.Center, PTEXT)
                    d.T(evTitle ?: "השעון המעורר מצלצל", 0f, 180f, PW, 30f, 16f, TextAlign.Center, Color(0xFF004C9C))
                }
            }
        }
    }

    private fun startSound() {
        runCatching {
            val uri = alarm?.tone?.takeIf { it.isNotEmpty() }?.let { android.net.Uri.parse(it) }
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(this@AlarmRingActivity, uri)
                isLooping = true
                prepare(); start()
            }
        }
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= 31)
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 600), 0))
        }
    }

    private fun stopSound() {
        runCatching { player?.stop(); player?.release() }
        player = null
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= 31)
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            vib.cancel()
        }
    }

    private fun finishAlarm(snooze: Boolean) {
        if (done) return
        done = true
        handler.removeCallbacksAndMessages(null)
        stopSound()
        if (eventId >= 0) CalendarStore.afterRing(this, eventId)
        val a = alarm
        if (a != null) {
            AlarmStore.afterRing(this, a.id)
            if (snooze) AlarmStore.snooze(this, a)
        }
        finish()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_F1, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> finishAlarm(true)
                else -> finishAlarm(false)
            }
        }
        return true
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopSound()
        super.onDestroy()
    }
}
