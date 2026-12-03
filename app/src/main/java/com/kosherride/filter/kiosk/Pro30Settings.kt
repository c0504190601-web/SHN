package com.kosherride.filter.kiosk

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import com.kosherride.filter.admin.AdminReceiver
import com.kosherride.filter.security.PinManager
import com.kosherride.filter.security.Prefs
import java.util.Calendar

private const val W = 240f
private const val H = 320f
private const val TITLE_H = 32f
private const val ROW_H = 34f
private const val SOFT_Y = 290f
private const val VISIBLE = 7

private val BG = Color(0xFF101019)
private val TITLE = Color(0xFF004C9C)
private val SELECT = Color(0xFF6BD2FF)
private val SOFT = Color(0xFF5A595A)

internal data class Row(val title: String, val value: String? = null, val go: String? = null)

/** מסך ההגדרות המובנה של הקיוסק, בסגנון רשימות הפרו 30 (נשלט במקשים ובמגע). */
class Pro30SettingsModel(private val ctx: Context) {
    var visible by mutableStateOf(false)
    private var tick by mutableIntStateOf(0)
    private val stack = mutableListOf("root")
    private val sel = mutableMapOf<String, Int>()
    private var pageName by mutableStateOf("root")
    private var input by mutableStateOf<String?>(null)   // time / date / pin
    private var buffer by mutableStateOf("")
    private var message by mutableStateOf<String?>(null)
    private var shadeUnlocked = false

    private val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val admin = AdminReceiver.component(ctx)
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val menu = MenuStore(ctx)
    private val isDo get() = dpm.isDeviceOwnerApp(ctx.packageName)

    fun open() { stack.clear(); stack.add("root"); pageName = "root"; input = null; message = null; visible = true; bump() }
    private fun close() { visible = false; input = null }
    private fun bump() { tick++ }

    private fun title(p: String) = when (p) {
        "root" -> "הגדרות"; "time" -> "תאריך ושעה"; "sound" -> "צלילים"
        "display" -> "תצוגה"; "conn" -> "חיבורים"; else -> "אודות"
    }

    private fun ringName() = when (audio.ringerMode) {
        AudioManager.RINGER_MODE_NORMAL -> "רגיל"
        AudioManager.RINGER_MODE_VIBRATE -> "רטט"
        else -> "שקט"
    }

    private fun pct(stream: Int): String {
        val m = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        return "${audio.getStreamVolume(stream) * 100 / m}%"
    }

    private fun brightness() = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(128)

    private fun autoTime() = runCatching { Settings.Global.getInt(ctx.contentResolver, Settings.Global.AUTO_TIME) == 1 }.getOrDefault(false)

    internal fun rows(): List<Row> {
        tick // תלות לרענון
        return when (pageName) {
            "root" -> listOf(
                Row("תאריך ושעה", go = "time"), Row("צלילים", go = "sound"), Row("תצוגה", go = "display"),
                Row("חיבורים", go = "conn"), Row("אודות", go = "about")
            )
            "time" -> {
                val c = Calendar.getInstance()
                listOf(
                    Row("שעה אוטומטית", if (autoTime()) "פועל" else "כבוי"),
                    Row("שעה", "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))),
                    Row("תאריך", "%02d/%02d/%04d".format(c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR)))
                )
            }
            "sound" -> listOf(
                Row("מצב צלצול", ringName()),
                Row("עוצמת צלצול", pct(AudioManager.STREAM_RING)),
                Row("עוצמת מדיה", pct(AudioManager.STREAM_MUSIC))
            )
            "display" -> listOf(Row("בהירות", "${brightness() * 100 / 255}%"))
            "conn" -> listOf(
                Row("בלוטות'", if (btOn()) "פועל" else "כבוי"),
                Row("פנס", if (torchOn) "פועל" else "כבוי")
            )
            else -> listOf(
                Row("גרסה", runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "-"),
                Row("מספר מכשיר", Prefs(ctx).deviceId ?: "-")
            )
        }
    }

    private val selIndex get() = (sel[pageName] ?: 0).coerceIn(0, (rows().size - 1).coerceAtLeast(0))

    private fun back() {
        message = null
        if (input != null) { input = null; bump(); return }
        if (stack.size > 1) {
            stack.removeAt(stack.size - 1); pageName = stack.last()
        } else close()
        bump()
    }

    private fun activate() {
        message = null
        val r = rows().getOrNull(selIndex) ?: return
        if (r.go != null) {
            stack.add(r.go); pageName = r.go; bump(); return
        }
        when (pageName to selIndex) {
            "time" to 0 -> setAuto(!autoTime())
            "time" to 1 -> if (isDo) { input = "time"; buffer = "" } else message = "לא זמין"
            "time" to 2 -> if (isDo) { input = "date"; buffer = "" } else message = "לא זמין"
            "sound" to 0 -> adjust(1)
            "conn" to 0 -> toggleBt()
            "conn" to 1 -> toggleTorch()
        }
        bump()
    }

    private fun adjust(dir: Int) {
        runCatching {
            when (pageName to selIndex) {
                "sound" to 0 -> {
                    val modes = intArrayOf(AudioManager.RINGER_MODE_NORMAL, AudioManager.RINGER_MODE_VIBRATE, AudioManager.RINGER_MODE_SILENT)
                    val i = modes.indexOf(audio.ringerMode).coerceAtLeast(0)
                    audio.ringerMode = modes[(i + dir + modes.size) % modes.size]
                }
                "sound" to 1 -> vol(AudioManager.STREAM_RING, dir)
                "sound" to 2 -> vol(AudioManager.STREAM_MUSIC, dir)
                "display" to 0 -> {
                    val v = (brightness() + dir * 25).coerceIn(10, 255)
                    Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, v)
                }
                "time" to 0 -> if (dir != 0) setAuto(!autoTime())
                "conn" to 0 -> toggleBt()
                "conn" to 1 -> toggleTorch()
            }
        }
        bump()
    }

    private fun vol(stream: Int, dir: Int) {
        val max = audio.getStreamMaxVolume(stream)
        val v = (audio.getStreamVolume(stream) + dir).coerceIn(0, max)
        audio.setStreamVolume(stream, v, 0)
    }

    private fun setAuto(on: Boolean) {
        if (!isDo) { message = "לא זמין"; return }
        runCatching { dpm.setGlobalSetting(admin, Settings.Global.AUTO_TIME, if (on) "1" else "0") }
    }

    private var torchOn by mutableStateOf(false)

    @Suppress("DEPRECATION", "MissingPermission")
    private fun btAdapter() = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
    private fun btOn() = runCatching { btAdapter()?.isEnabled == true }.getOrDefault(false)

    @Suppress("DEPRECATION", "MissingPermission")
    private fun toggleBt() {
        if (isDo) runCatching {
            dpm.setPermissionGrantState(admin, ctx.packageName, android.Manifest.permission.BLUETOOTH_CONNECT, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }
        runCatching { val a = btAdapter(); if (a.isEnabled) a.disable() else a.enable() }
            .onFailure { message = "לא זמין" }
    }

    private fun toggleTorch() {
        runCatching {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
            val id = cm.cameraIdList.first {
                cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cm.setTorchMode(id, !torchOn); torchOn = !torchOn
        }.onFailure { message = "לא זמין" }
    }

    private fun confirmInput() {
        val b = buffer
        when (input) {
            "pin" -> {
                if (PinManager(ctx).verify(b) is PinManager.Result.Success) {
                    shadeUnlocked = true; input = null
                } else { message = "קוד שגוי"; buffer = "" }
            }
            "time" -> {
                val h = b.take(2).toIntOrNull(); val m = b.drop(2).toIntOrNull()
                if (b.length == 4 && h != null && m != null && h < 24 && m < 60) {
                    val c = Calendar.getInstance()
                    c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, m); c.set(Calendar.SECOND, 0)
                    runCatching { dpm.setTime(admin, c.timeInMillis) }
                    input = null
                } else message = "שעה לא תקינה"
            }
            "date" -> {
                val d = b.take(2).toIntOrNull(); val mo = b.drop(2).take(2).toIntOrNull(); val y = b.drop(4).toIntOrNull()
                if (b.length == 8 && d != null && mo != null && y != null && mo in 1..12 && d in 1..31 && y in 2000..2100) {
                    val c = Calendar.getInstance()
                    c.set(y, mo - 1, d)
                    runCatching { dpm.setTime(admin, c.timeInMillis) }
                    input = null
                } else message = "תאריך לא תקין"
            }
        }
        bump()
    }

    internal fun inputLabel(): String? = input?.let {
        when (it) {
            "pin" -> "קוד מנהל: " + "*".repeat(buffer.length)
            "time" -> "שעה (HHMM): $buffer"
            else -> "תאריך (DDMMYYYY): $buffer"
        }
    }
    internal fun msg() = message
    internal fun pageTitle() = title(pageName)
    internal fun selected() = selIndex
    internal fun select(i: Int) { sel[pageName] = i; bump() }
    internal fun tap(i: Int) { select(i); activate() }
    internal fun softLeft() { if (input != null) confirmInput() else activate() }
    internal fun softRight() = back()

    fun onKey(keyCode: Int): Boolean {
        if (input != null) {
            val limit = when (input) { "time" -> 4; "date" -> 8; else -> 12 }
            when (keyCode) {
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> if (buffer.length < limit) buffer += ('0' + (keyCode - KeyEvent.KEYCODE_0))
                KeyEvent.KEYCODE_DEL -> buffer = buffer.dropLast(1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SOFT_LEFT -> confirmInput()
                KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_BACK -> back()
            }
            bump(); return true
        }
        val n = rows().size
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> select((selIndex - 1 + n) % n)
            KeyEvent.KEYCODE_DPAD_DOWN -> select((selIndex + 1) % n)
            KeyEvent.KEYCODE_DPAD_LEFT -> adjust(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> adjust(1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SOFT_LEFT -> activate()
            KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DEL -> back()
            else -> return true
        }
        return true
    }
}

@Composable
fun Pro30Settings(model: Pro30SettingsModel, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.background(BG)) {
            val scale = minOf(maxWidth.value / W, maxHeight.value / H)
            fun u(v: Float): Dp = (v * scale).dp
            val left = (maxWidth - u(W)) / 2
            val top = (maxHeight - u(H)) / 2
            val density = LocalDensity.current

            Box(Modifier.offset(left, top).size(u(W), u(H)).background(BG)) {
                @Composable
                fun T(text: String, x: Float, y: Float, w: Float, h: Float, size: Float, align: TextAlign, color: Color = Color.White) {
                    val sp = with(density) { u(size).toSp() }
                    Box(Modifier.offset(u(x), u(y)).size(u(w), u(h)), contentAlignment = Alignment.CenterStart) {
                        Text(text, color = color, fontSize = sp, lineHeight = sp, maxLines = 1, textAlign = align, modifier = Modifier.fillMaxWidth())
                    }
                }

                // כותרת
                Box(Modifier.size(u(W), u(TITLE_H)).background(TITLE))
                T(model.pageTitle(), 0f, 0f, W, TITLE_H, 16f, TextAlign.Center)

                val rows = model.rows()
                val s = model.selected()
                val first = (s - VISIBLE + 1).coerceAtLeast(0).let { if (s < VISIBLE) 0 else it }
                rows.drop(first).take(VISIBLE).forEachIndexed { k, r ->
                    val i = first + k
                    val y = TITLE_H + k * ROW_H
                    val on = i == s
                    val fg = if (on) Color(0xFF00203A) else Color.White
                    Box(
                        Modifier.offset(u(0f), u(y)).size(u(W), u(ROW_H))
                            .background(if (on) SELECT else Color.Transparent)
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { model.tap(i) }
                    )
                    T(r.title, 8f, y, 140f, ROW_H, 15f, TextAlign.Right, fg)
                    val v = r.value ?: if (r.go != null) "›" else null
                    if (v != null) T(v, 152f, y, 80f, ROW_H, 13f, TextAlign.Left, fg)
                }

                // שורת קלט / הודעה
                val line = model.inputLabel() ?: model.msg()
                if (line != null) {
                    Box(Modifier.offset(u(0f), u(SOFT_Y - 30f)).size(u(W), u(30f)).background(Color(0xFF21394F)))
                    T(line, 8f, SOFT_Y - 30f, W - 16f, 30f, 14f, TextAlign.Center)
                }

                // שורת מקשים רכים
                Box(Modifier.offset(u(0f), u(SOFT_Y)).size(u(W), u(H - SOFT_Y)).background(SOFT))
                Box(
                    Modifier.offset(u(0f), u(SOFT_Y)).size(u(80f), u(H - SOFT_Y))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { model.softLeft() }
                )
                T("בחר", 6f, SOFT_Y, 70f, H - SOFT_Y, 14f, TextAlign.Left)
                Box(
                    Modifier.offset(u(160f), u(SOFT_Y)).size(u(80f), u(H - SOFT_Y))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { model.softRight() }
                )
                T("חזור", 164f, SOFT_Y, 70f, H - SOFT_Y, 14f, TextAlign.Right)
            }
        }
    }
}
