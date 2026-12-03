package com.kosherride.filter.kiosk

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kosherride.filter.R
import kotlinx.coroutines.delay
import java.util.Date
import kotlin.math.roundToInt

/*
 * התפריט הראשי בסגנון פרו 30. כל המידות הן בפיקסלים של המסך המקורי (240x320),
 * והמסך כולו מוגדל באותו יחס כדי לשמור על הפרופורציות בכל גודל מסך.
 */
private const val SCREEN_W = 240f
private const val SCREEN_H = 320f
private const val ICON_W = 61f
private const val ICON_H = 59f
private const val FIRST_ROW_Y = 50f
private const val ROW_STEP = 61f
private val COLUMN_X = floatArrayOf(10f, 90f, 169f)
private val EDGE_COLOR = Color(0xFF101019)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Pro30Menu(
    selected: Int,
    onSlot: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onLeftKey: () -> Unit = {},
    onRightKeyLongPress: () -> Unit = {}
) {
    val background = ImageBitmap.imageResource(R.drawable.p30_menu_bg)
    val status by rememberStatus()

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier) {
            val scale = minOf(maxWidth.value / SCREEN_W, maxHeight.value / SCREEN_H)
            fun u(v: Float): Dp = (v * scale).dp
            val left = (maxWidth - u(SCREEN_W)) / 2
            val top = (maxHeight - u(SCREEN_H)) / 2

            Canvas(Modifier.fillMaxSize()) { drawBackground(background, left.toPx(), top.toPx(), u(SCREEN_W).toPx(), u(SCREEN_H).toPx()) }

            Box(Modifier.offset(left, top).size(u(SCREEN_W), u(SCREEN_H))) {
                @Composable
                fun Sprite(res: Int, x: Float, y: Float, w: Float, h: Float) = Image(
                    painterResource(res), contentDescription = null, contentScale = ContentScale.FillBounds,
                    modifier = Modifier.offset(u(x), u(y)).size(u(w), u(h))
                )

                @Composable
                fun Label(text: String, x: Float, y: Float, w: Float, fontSize: Float, align: TextAlign) {
                    // גודל הגופן קשור לגודל המסך ולא להגדרת "גודל גופן" של המכשיר
                    val sp = with(LocalDensity.current) { u(fontSize).toSp() }
                    Box(Modifier.offset(u(x), u(y)).size(u(w), u(fontSize * 1.5f)), contentAlignment = Alignment.Center) {
                        Text(
                            text, color = Color.White, fontSize = sp, lineHeight = sp, maxLines = 1,
                            textAlign = align, modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // פס מצב
                Sprite(status.batteryIcon, 3f, 2f, 27f, 16f)
                Label("${status.batteryPercent}%", 32f, 1f, 32f, 11f, TextAlign.Left)
                var x = 66f
                status.signalIcon?.let { Sprite(it, x, 2f, 27f, 16f); x += 30f }
                if (status.bluetooth) { Sprite(R.drawable.p30_bt, x, 2f, 10f, 16f); x += 13f }
                if (status.airplane) Sprite(R.drawable.p30_airplane, x, 2f, 17f, 16f)
                Label(status.time, 187f, 1f, 50f, 12f, TextAlign.Right)

                // שם הפריט המסומן
                Label(MenuStore.SLOTS[selected].title, 0f, 27f, SCREEN_W, 15f, TextAlign.Center)

                // רשת האייקונים
                MenuStore.SLOTS.forEachIndexed { i, slot ->
                    val sx = COLUMN_X[i % MenuStore.COLUMNS]
                    val sy = FIRST_ROW_Y + ROW_STEP * (i / MenuStore.COLUMNS)
                    Image(
                        painterResource(if (i == selected) slot.selectedIcon else slot.icon),
                        contentDescription = slot.title, contentScale = ContentScale.FillBounds,
                        modifier = Modifier.offset(u(sx), u(sy)).size(u(ICON_W), u(ICON_H))
                            .combinedClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSlot(i) }
                    )
                }

                // המקשים הרכים (הציור שלהם נמצא ברקע): OK משמאל, חץ מימין
                Box(
                    Modifier.offset(u(0f), u(294f)).size(u(60f), u(26f))
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null, onClick = onLeftKey
                        )
                )
                Box(
                    Modifier.offset(u(180f), u(294f)).size(u(60f), u(26f))
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null, onLongClick = onRightKeyLongPress, onClick = {}
                        )
                )
            }
        }
    }
}

/** מצייר את הרקע, ובמסך רחב מותח את עמודות הקצה כדי שלא יהיה תפר בצדדים. */
private fun DrawScope.drawBackground(img: ImageBitmap, left: Float, top: Float, w: Float, h: Float) {
    drawRect(EDGE_COLOR)
    val l = left.roundToInt()
    val t = top.roundToInt()
    val dst = IntSize(w.roundToInt(), h.roundToInt())
    if (l > 0) {
        val side = IntSize(l + 1, dst.height)
        drawImage(img, IntOffset(0, 0), IntSize(1, img.height), IntOffset(0, t), side)
        drawImage(
            img, IntOffset(img.width - 1, 0), IntSize(1, img.height),
            IntOffset(l + dst.width - 1, t),
            IntSize((size.width - l - dst.width).roundToInt() + 2, dst.height)
        )
    }
    drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), IntOffset(l, t), dst)
}

internal data class PhoneStatus(
    val time: String,
    val batteryPercent: Int,
    val batteryIcon: Int,
    val signalIcon: Int?,
    val bluetooth: Boolean,
    val airplane: Boolean
)

@Composable
internal fun rememberStatus() = LocalContext.current.let { ctx ->
    produceState(initialValue = readStatus(ctx)) {
        while (true) {
            value = readStatus(ctx)
            delay(2000)
        }
    }
}

private val BATTERY_ICONS = intArrayOf(
    R.drawable.p30_battery1, R.drawable.p30_battery2, R.drawable.p30_battery3,
    R.drawable.p30_battery4, R.drawable.p30_battery5, R.drawable.p30_battery6
)

private fun readStatus(ctx: Context): PhoneStatus {
    val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val max = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val percent = if (level >= 0 && max > 0) level * 100 / max else 100

    // קליטה סלולרית מוצגת רק כשיש כרטיס SIM פעיל
    val signal = runCatching {
        val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        if (Build.VERSION.SDK_INT < 28 || tm.simState != TelephonyManager.SIM_STATE_READY) null
        else when (tm.signalStrength?.level ?: 0) {
            0 -> R.drawable.p30_signal1
            1 -> R.drawable.p30_signal2
            2 -> R.drawable.p30_signal3
            3 -> R.drawable.p30_signal4
            else -> R.drawable.p30_signal6
        }
    }.getOrNull()

    fun global(name: String) = Settings.Global.getInt(ctx.contentResolver, name, 0) == 1

    return PhoneStatus(
        time = DateFormat.getTimeFormat(ctx).format(Date()),
        batteryPercent = percent,
        batteryIcon = BATTERY_ICONS[(percent * 6 / 101).coerceIn(0, 5)],
        signalIcon = signal,
        bluetooth = global("bluetooth_on"),
        airplane = global(Settings.Global.AIRPLANE_MODE_ON)
    )
}
