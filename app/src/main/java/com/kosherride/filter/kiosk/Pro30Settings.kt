package com.kosherride.filter.kiosk

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.foundation.Image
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kosherride.filter.R
import com.kosherride.filter.admin.AdminReceiver
import com.kosherride.filter.security.Prefs
import java.util.Calendar

// מידות לפי ערכת הקושחה של פרו 30 (מסך 240x320)
private const val W = 240f
private const val H = 320f
private const val STATUS_H = 20f
private const val TITLE_H = 32f
private const val LIST_Y = STATUS_H + TITLE_H   // 52
private const val ROW_H = 34f
private const val SOFT_Y = 290f
private const val VISIBLE = 7

private val LIST_BG = Color(0xFFE7F3E5)
private val STATUS_BG = Color(0xFF5A595A)
private val TITLE_BG = Color(0xFF004C9C)
private val SELECT = Color(0xFF6BD2FF)
private val TEXT = Color(0xFF101010)
private val BAR_OFF = Color(0xFFB5B8B5)

/** mark: 0 ללא, 1 רדיו כבוי, 2 רדיו נבחר, 3 תיבה ריקה, 4 תיבה מסומנת */
internal data class Row(
    val title: String, val value: String? = null, val go: String? = null,
    val icon: Int? = null, val mark: Int = 0, val bar: Int = -1
)

/** מסך ההגדרות המובנה של הקיוסק, בסגנון רשימות הפרו 30. נשלט במקשים (ובמגע אם הוא מופעל). */
class Pro30SettingsModel(private val ctx: Context) {
    var visible by mutableStateOf(false)
    private var tick by mutableIntStateOf(0)
    private val stack = mutableListOf("root")
    private val sel = mutableMapOf<String, Int>()
    private var pageName by mutableStateOf("root")
    private var input by mutableStateOf<String?>(null)   // time / date
    private var buffer by mutableStateOf("")
    private var message by mutableStateOf<String?>(null)
    private var torchOn by mutableStateOf(false)

    private val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val admin = AdminReceiver.component(ctx)
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val isDo get() = dpm.isDeviceOwnerApp(ctx.packageName)

    fun open() { stack.clear(); stack.add("root"); pageName = "root"; input = null; message = null; visible = true; bump() }
    private fun close() { visible = false; input = null }
    private fun bump() { tick++ }

    private fun title(p: String) = when (p) {
        "root" -> "הגדרות"; "phone" -> "הגדרות טלפון"; "time" -> "שעה ותאריך"; "display" -> "תצוגה"
        "profiles" -> "פרופילים"; "ring" -> "סגנון צלצול"; "vol" -> "ויסות עוצמת קול"
        "link" -> "קישוריות"; else -> "אודות"
    }

    private fun bar(stream: Int): Int {
        val m = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        return (audio.getStreamVolume(stream) * 10 + m / 2) / m
    }
    private fun brightness() = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(128)
    private fun autoTime() = runCatching { Settings.Global.getInt(ctx.contentResolver, Settings.Global.AUTO_TIME) == 1 }.getOrDefault(false)
    @Suppress("DEPRECATION", "MissingPermission")
    private fun btAdapter() = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
    private fun btOn() = runCatching { btAdapter()?.isEnabled == true }.getOrDefault(false)

    internal fun rows(): List<Row> {
        tick
        return when (pageName) {
            "root" -> listOf(
                Row("הגדרות טלפון", go = "phone", icon = R.drawable.p30s_phone),
                Row("תצוגה", go = "display", icon = R.drawable.p30s_display),
                Row("פרופילים", go = "profiles", icon = R.drawable.p30s_profiles),
                Row("קישוריות", go = "link", icon = R.drawable.p30s_link),
                Row("אודות", go = "about", icon = R.drawable.p30s_about),
                Row("פנס", if (torchOn) "פועל" else "כבוי", icon = R.drawable.p30s_torch)
            )
            "phone" -> listOf(Row("שעה ותאריך", go = "time", icon = R.drawable.p30s_timedate))
            "time" -> {
                val c = Calendar.getInstance()
                listOf(
                    Row("שעה", "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))),
                    Row("תאריך", "%02d/%02d/%04d".format(c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR))),
                    Row("עדכון שעה אוטומטי", mark = if (autoTime()) 4 else 3)
                )
            }
            "display" -> listOf(Row("בהירות", bar = (brightness() * 10 + 127) / 255))
            "profiles" -> listOf(Row("סגנון צלצול", go = "ring"), Row("ויסות עוצמת קול", go = "vol"))
            "ring" -> {
                val m = audio.ringerMode
                listOf(
                    Row("כללי", mark = if (m == AudioManager.RINGER_MODE_NORMAL) 2 else 1),
                    Row("שקט", mark = if (m == AudioManager.RINGER_MODE_SILENT) 2 else 1),
                    Row("רטט", mark = if (m == AudioManager.RINGER_MODE_VIBRATE) 2 else 1)
                )
            }
            "vol" -> listOf(
                Row("עוצמת צלצול", bar = bar(AudioManager.STREAM_RING)),
                Row("עוצמת מדיה", bar = bar(AudioManager.STREAM_MUSIC))
            )
            "link" -> listOf(Row("בלוטות'", mark = if (btOn()) 4 else 3, icon = R.drawable.p30s_bt))
            else -> listOf(
                Row("גרסה", runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "-"),
                Row("מספר מכשיר", Prefs(ctx).deviceId ?: "-")
            )
        }
    }

    private val selIndex get() = (sel[pageName] ?: 0).coerceIn(0, (rows().size - 1).coerceAtLeast(0))

    private fun back() {
        message = null
        if (input != null) { if (buffer.isNotEmpty()) buffer = buffer.dropLast(1) else input = null; bump(); return }
        if (stack.size > 1) { stack.removeAt(stack.size - 1); pageName = stack.last() } else close()
        bump()
    }

    private fun activate() {
        message = null
        val r = rows().getOrNull(selIndex) ?: return
        if (r.go != null) { stack.add(r.go); pageName = r.go; bump(); return }
        when (pageName to selIndex) {
            "root" to 5 -> toggleTorch()
            "time" to 0 -> if (isDo) { input = "time"; buffer = "" } else message = "לא זמין"
            "time" to 1 -> if (isDo) { input = "date"; buffer = "" } else message = "לא זמין"
            "time" to 2 -> setAuto(!autoTime())
            "ring" to 0 -> ringer(AudioManager.RINGER_MODE_NORMAL)
            "ring" to 1 -> ringer(AudioManager.RINGER_MODE_SILENT)
            "ring" to 2 -> ringer(AudioManager.RINGER_MODE_VIBRATE)
            "link" to 0 -> toggleBt()
        }
        bump()
    }

    private fun ringer(mode: Int) { runCatching { audio.ringerMode = mode }.onFailure { message = "לא זמין" } }

    private fun adjust(dir: Int) {
        runCatching {
            when (pageName to selIndex) {
                "vol" to 0 -> vol(AudioManager.STREAM_RING, dir)
                "vol" to 1 -> vol(AudioManager.STREAM_MUSIC, dir)
                "display" to 0 -> {
                    val v = (brightness() + dir * 26).coerceIn(10, 255)
                    Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, v)
                }
                "time" to 2, "link" to 0 -> activate()
            }
        }.onFailure { message = "לא זמין" }
        bump()
    }

    private fun vol(stream: Int, dir: Int) {
        val v = (audio.getStreamVolume(stream) + dir).coerceIn(0, audio.getStreamMaxVolume(stream))
        audio.setStreamVolume(stream, v, 0)
    }

    private fun setAuto(on: Boolean) {
        if (!isDo) { message = "לא זמין"; return }
        runCatching { dpm.setGlobalSetting(admin, Settings.Global.AUTO_TIME, if (on) "1" else "0") }
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun toggleBt() {
        if (isDo) runCatching {
            dpm.setPermissionGrantState(admin, ctx.packageName, android.Manifest.permission.BLUETOOTH_CONNECT, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }
        runCatching { val a = btAdapter(); if (a.isEnabled) a.disable() else a.enable() }.onFailure { message = "לא זמין" }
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

    internal fun inputLabel(): String? = input?.let { if (it == "time") "שעה (HHMM): $buffer" else "תאריך (DDMMYYYY): $buffer" }
    internal fun msg() = message
    internal fun pageTitle() = title(pageName)
    internal fun selected() = selIndex
    internal fun select(i: Int) { sel[pageName] = i; bump() }
    internal fun tap(i: Int) { select(i); activate() }
    internal fun softLeft() { if (input != null) confirmInput() else activate() }
    internal fun softRight() = back()
    internal fun rightLabel() = if (input != null) (if (buffer.isNotEmpty()) "מחק" else "ביטול") else "חזרה"

    fun onKey(keyCode: Int): Boolean {
        if (input != null) {
            val limit = if (input == "time") 4 else 8
            when (keyCode) {
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> if (buffer.length < limit) buffer += ('0' + (keyCode - KeyEvent.KEYCODE_0))
                KeyEvent.KEYCODE_DEL -> buffer = buffer.dropLast(1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_F1 -> confirmInput()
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
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_F1 -> activate()
            KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DEL -> back()
            else -> return true
        }
        return true
    }
}

@Composable
fun Pro30Settings(model: Pro30SettingsModel, modifier: Modifier = Modifier) {
    val status by rememberStatus()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.background(Color(0xFF101019))) {
            val scale = minOf(maxWidth.value / W, maxHeight.value / H)
            fun u(v: Float): Dp = (v * scale).dp
            val left = (maxWidth - u(W)) / 2
            val top = (maxHeight - u(H)) / 2
            val density = LocalDensity.current

            Box(Modifier.offset(left, top).size(u(W), u(H)).background(LIST_BG)) {
                @Composable
                fun T(text: String, x: Float, y: Float, w: Float, h: Float, size: Float, align: TextAlign, color: Color) {
                    val sp = with(density) { u(size).toSp() }
                    Box(Modifier.offset(u(x), u(y)).size(u(w), u(h)), contentAlignment = Alignment.CenterStart) {
                        Text(text, color = color, fontSize = sp, lineHeight = sp, maxLines = 1, textAlign = align, modifier = Modifier.fillMaxWidth())
                    }
                }
                @Composable
                fun Img(res: Int, x: Float, y: Float, w: Float, h: Float) = Image(
                    painterResource(res), null, contentScale = ContentScale.FillBounds,
                    modifier = Modifier.offset(u(x), u(y)).size(u(w), u(h))
                )

                // שורת מצב
                Box(Modifier.size(u(W), u(STATUS_H)).background(STATUS_BG))
                Img(status.batteryIcon, 3f, 2f, 27f, 16f)
                T("${status.batteryPercent}%", 32f, 0f, 32f, STATUS_H, 11f, TextAlign.Left, Color.White)
                status.signalIcon?.let { Img(it, 66f, 2f, 27f, 16f) }
                T(status.time, 187f, 0f, 50f, STATUS_H, 12f, TextAlign.Right, Color.White)

                // כותרת
                Box(Modifier.offset(u(0f), u(STATUS_H)).size(u(W), u(TITLE_H)).background(TITLE_BG))
                T(model.pageTitle(), 0f, STATUS_H, W, TITLE_H, 16f, TextAlign.Center, Color.White)

                // רשימה
                val rows = model.rows()
                val s = model.selected()
                val first = if (s < VISIBLE) 0 else s - VISIBLE + 1
                rows.drop(first).take(VISIBLE).forEachIndexed { k, r ->
                    val i = first + k
                    val y = LIST_Y + k * ROW_H
                    val on = i == s
                    Box(
                        Modifier.offset(u(0f), u(y)).size(u(W), u(ROW_H))
                            .background(if (on) SELECT else Color.Transparent)
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { model.tap(i) }
                    )
                    // בעברית האייקון מצד ימין והטקסט משמאלו
                    var tx = 232f
                    r.icon?.let { Img(it, 214f, y + 9f, 16f, 16f); tx = 208f }
                    T(r.title, 40f, y, tx - 40f, ROW_H, 15f, TextAlign.Right, TEXT)
                    when {
                        r.go != null -> T("‹", 8f, y, 24f, ROW_H, 20f, TextAlign.Left, TEXT)
                        r.mark > 0 -> Img(
                            when (r.mark) { 1 -> R.drawable.p30s_radio_off; 2 -> R.drawable.p30s_radio_on; 3 -> R.drawable.p30s_check_off; else -> R.drawable.p30s_check_on },
                            8f, y + 8f, 18f, 18f
                        )
                        r.bar >= 0 -> for (b in 0 until 10) Box(
                            Modifier.offset(u(8f + b * 8f), u(y + 10f)).size(u(6f), u(14f))
                                .background(if (b < r.bar) Color(0xFF004C9C) else BAR_OFF)
                        )
                        r.value != null -> T(r.value, 8f, y, 110f, ROW_H, 13f, TextAlign.Left, TEXT)
                    }
                }

                // שורת קלט / הודעה
                val line = model.inputLabel() ?: model.msg()
                if (line != null) {
                    Box(Modifier.offset(u(0f), u(SOFT_Y - 30f)).size(u(W), u(30f)).background(Color(0xFF21394F)))
                    T(line, 8f, SOFT_Y - 30f, W - 16f, 30f, 14f, TextAlign.Center, Color.White)
                }

                // מקשים רכים
                Box(Modifier.offset(u(0f), u(SOFT_Y)).size(u(W), u(H - SOFT_Y)).background(STATUS_BG))
                Box(
                    Modifier.offset(u(0f), u(SOFT_Y)).size(u(80f), u(H - SOFT_Y))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { model.softLeft() }
                )
                T("אישור", 6f, SOFT_Y, 70f, H - SOFT_Y, 14f, TextAlign.Left, Color.White)
                Box(
                    Modifier.offset(u(160f), u(SOFT_Y)).size(u(80f), u(H - SOFT_Y))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { model.softRight() }
                )
                T(model.rightLabel(), 164f, SOFT_Y, 70f, H - SOFT_Y, 14f, TextAlign.Right, Color.White)
            }
        }
    }
}
