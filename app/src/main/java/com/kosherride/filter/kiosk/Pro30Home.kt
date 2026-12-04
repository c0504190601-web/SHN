package com.kosherride.filter.kiosk

import android.content.Context
import android.telephony.TelephonyManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import com.kosherride.filter.R
import java.util.Calendar

private val WALLPAPERS = intArrayOf(R.drawable.pro30_wallpaper_01, R.drawable.pro30_wallpaper_02, R.drawable.pro30_wallpaper_03, R.drawable.pro30_wallpaper_04, R.drawable.pro30_wallpaper_05, R.drawable.pro30_wallpaper_06, R.drawable.pro30_wallpaper_07, R.drawable.pro30_wallpaper_08, R.drawable.pro30_wallpaper_09, R.drawable.pro30_wallpaper_10, R.drawable.pro30_wallpaper_11, R.drawable.pro30_wallpaper_12, R.drawable.pro30_wallpaper_13, R.drawable.pro30_wallpaper_14, R.drawable.pro30_wallpaper_15, R.drawable.pro30_wallpaper_16, R.drawable.pro30_wallpaper_17, R.drawable.pro30_wallpaper_18, R.drawable.pro30_wallpaper_19, R.drawable.pro30_wallpaper_20, R.drawable.pro30_wallpaper_21, R.drawable.pro30_wallpaper_22, R.drawable.pro30_wallpaper_23)
private val DIGITS = intArrayOf(R.drawable.pro30_time_0, R.drawable.pro30_time_1, R.drawable.pro30_time_2, R.drawable.pro30_time_3, R.drawable.pro30_time_4, R.drawable.pro30_time_5, R.drawable.pro30_time_6, R.drawable.pro30_time_7, R.drawable.pro30_time_8, R.drawable.pro30_time_9)
private val DAYS = arrayOf("יום ראשון", "יום שני", "יום שלישי", "יום רביעי", "יום חמישי", "יום שישי", "יום שבת")

internal fun wallpaperCount() = WALLPAPERS.size

/** מסך הבית (idle) של הפרו 30: רקע, שעה בספרות, יום ותאריך. מיקומים מהקושחה (240x320). */
@Composable
fun Pro30Home(wallpaper: Int, onMenu: () -> Unit, onContacts: () -> Unit, modifier: Modifier = Modifier) {
    val status by rememberStatus()
    val ctx = LocalContext.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.background(Color.Black)) {
            Image(
                painterResource(WALLPAPERS[(wallpaper - 1).coerceIn(0, WALLPAPERS.size - 1)]), null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
            )
            val scale = minOf(maxWidth.value / PW, maxHeight.value / PH)
            val d = P30Draw(scale, LocalDensity.current)
            val left0 = (maxWidth - d.u(PW)) / 2
            val top0 = (maxHeight - d.u(PH)) / 2
            val cal = remember(status.time) { Calendar.getInstance() }
            val op = remember(status.time) { runCatching { (ctx.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager).networkOperatorName }.getOrNull().orEmpty() }
            Box(
                Modifier.offset(left0, top0).size(d.u(PW), d.u(PH))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onMenu() }
            ) {
                d.Fill(0f, 0f, PW, PSTATUS_H, Color(0x80000000))
                d.Img(status.batteryIcon, 3f, 2f, 27f, 16f)
                d.T("${status.batteryPercent}%", 32f, 0f, 32f, PSTATUS_H, 11f, TextAlign.Left, Color.White)
                status.signalIcon?.let { d.Img(it, 66f, 2f, 27f, 16f) }
                d.T(status.time, 187f, 0f, 50f, PSTATUS_H, 12f, TextAlign.Right, Color.White)
                if (op.isNotEmpty()) d.T(op, 33f, 28f, 197f, 22f, 16f, TextAlign.Right, Color.White)

                val h = cal.get(Calendar.HOUR_OF_DAY)
                val m = cal.get(Calendar.MINUTE)
                d.Img(DIGITS[h / 10], 104f, 85f, 27f, 35f)
                d.Img(DIGITS[h % 10], 131f, 85f, 27f, 35f)
                d.Img(R.drawable.pro30_time_colon, 158f, 85f, 9f, 35f)
                d.Img(DIGITS[m / 10], 167f, 85f, 27f, 35f)
                d.Img(DIGITS[m % 10], 194f, 85f, 27f, 35f)
                d.Img(R.drawable.pro30_time_line, 134f, 128f, 88f, 3f)
                d.T(DAYS[cal.get(Calendar.DAY_OF_WEEK) - 1], 33f, 138f, 200f, 24f, 18f, TextAlign.Right, Color.White)
                d.T("%02d.%02d.%04d".format(cal.get(Calendar.DAY_OF_MONTH), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.YEAR)), 33f, 182f, 200f, 24f, 18f, TextAlign.Right, Color.White)

                d.Img(R.drawable.pro30_softkey_menu, 5f, 299f, 16f, 16f)
                d.Img(R.drawable.pro30_softkey_contacts, 219f, 299f, 16f, 16f)
                d.Tap(0f, 270f, 70f, 50f, onMenu)
                d.Tap(170f, 270f, 70f, 50f, onContacts)
            }
        }
    }
}
