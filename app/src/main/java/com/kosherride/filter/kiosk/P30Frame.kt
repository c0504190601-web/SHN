package com.kosherride.filter.kiosk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal const val PW = 240f
internal const val PH = 320f
internal const val PSTATUS_H = 20f
internal const val PTITLE_H = 32f
internal const val PLIST_Y = PSTATUS_H + PTITLE_H
internal const val PROW_H = 34f
internal const val PSOFT_Y = 290f

internal val PLIST_BG = Color(0xFFE7F3E5)
internal val PSTATUS_BG = Color(0xFF5A595A)
internal val PTITLE_BG = Color(0xFF004C9C)
internal val PSELECT = Color(0xFF6BD2FF)
internal val PTEXT = Color(0xFF101010)
internal val PMUTED = Color(0xFF55605A)

/** כלי ציור על מסך וירטואלי של 240x320, מוקטן להתאמה למסך האמיתי. */
internal class P30Draw(private val scale: Float, private val density: Density) {
    fun u(v: Float): Dp = (v * scale).dp

    @Composable
    fun T(text: String, x: Float, y: Float, w: Float, h: Float, size: Float, align: TextAlign, color: Color) {
        val sp = with(density) { u(size).toSp() }
        Box(Modifier.offset(u(x), u(y)).size(u(w), u(h)), contentAlignment = Alignment.CenterStart) {
            Text(text, color = color, fontSize = sp, lineHeight = sp, maxLines = 1, textAlign = align, modifier = Modifier.fillMaxWidth())
        }
    }

    @Composable
    fun Img(res: Int, x: Float, y: Float, w: Float, h: Float, tint: Color? = null) = Image(
        painterResource(res), null, contentScale = ContentScale.FillBounds,
        colorFilter = tint?.let { ColorFilter.tint(it) },
        modifier = Modifier.offset(u(x), u(y)).size(u(w), u(h))
    )

    @Composable
    fun Fill(x: Float, y: Float, w: Float, h: Float, color: Color) =
        Box(Modifier.offset(u(x), u(y)).size(u(w), u(h)).background(color))

    @Composable
    fun RowBox(y: Float, on: Boolean, onTap: () -> Unit) = Box(
        Modifier.offset(u(0f), u(y)).size(u(PW), u(PROW_H)).background(if (on) PSELECT else Color.Transparent)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTap() }
    )

    @Composable
    fun Tap(x: Float, y: Float, w: Float, h: Float, onTap: () -> Unit) = Box(
        Modifier.offset(u(x), u(y)).size(u(w), u(h))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTap() }
    )
}

@Composable
internal fun P30Screen(
    modifier: Modifier,
    title: String?,
    left: String,
    right: String,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    bg: Color = PLIST_BG,
    softBg: Color = PSTATUS_BG,
    content: @Composable BoxScope.(P30Draw) -> Unit
) {
    val status by rememberStatus()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.background(Color(0xFF101019))) {
            val scale = minOf(maxWidth.value / PW, maxHeight.value / PH)
            val d = P30Draw(scale, LocalDensity.current)
            val left0 = (maxWidth - d.u(PW)) / 2
            val top0 = (maxHeight - d.u(PH)) / 2
            Box(Modifier.offset(left0, top0).size(d.u(PW), d.u(PH)).background(bg)) {
                d.Fill(0f, 0f, PW, PSTATUS_H, PSTATUS_BG)
                d.Img(status.batteryIcon, 3f, 2f, 27f, 16f)
                d.T("${status.batteryPercent}%", 32f, 0f, 32f, PSTATUS_H, 11f, TextAlign.Left, Color.White)
                status.signalIcon?.let { d.Img(it, 66f, 2f, 27f, 16f) }
                d.T(status.time, 187f, 0f, 50f, PSTATUS_H, 12f, TextAlign.Right, Color.White)
                if (title != null) {
                    d.Fill(0f, PSTATUS_H, PW, PTITLE_H, PTITLE_BG)
                    d.T(title, 0f, PSTATUS_H, PW, PTITLE_H, 16f, TextAlign.Center, Color.White)
                }
                content(d)
                d.Fill(0f, PSOFT_Y, PW, PH - PSOFT_Y, softBg)
                d.Tap(0f, PSOFT_Y, 90f, PH - PSOFT_Y, onLeft)
                d.T(left, 6f, PSOFT_Y, 80f, PH - PSOFT_Y, 14f, TextAlign.Left, Color.White)
                d.Tap(150f, PSOFT_Y, 90f, PH - PSOFT_Y, onRight)
                d.T(right, 154f, PSOFT_Y, 80f, PH - PSOFT_Y, 14f, TextAlign.Right, Color.White)
            }
        }
    }
}
