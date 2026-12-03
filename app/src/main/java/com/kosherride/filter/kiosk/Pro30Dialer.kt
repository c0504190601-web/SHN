package com.kosherride.filter.kiosk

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** חייגן מובנה בסגנון הפרו 30: נפתח בהקלדת ספרה במסך התפריט. מקש שיחה / "חיוג" מתקשר. */
@Composable
fun Pro30Dialer(number: String, onCall: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val status by rememberStatus()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.background(Color(0xFF101019))) {
            val scale = minOf(maxWidth.value / 240f, maxHeight.value / 320f)
            fun u(v: Float): Dp = (v * scale).dp
            val left = (maxWidth - u(240f)) / 2
            val top = (maxHeight - u(320f)) / 2
            val density = LocalDensity.current
            Box(Modifier.offset(left, top).size(u(240f), u(320f)).background(Color(0xFF101019))) {
                @Composable
                fun T(text: String, x: Float, y: Float, w: Float, h: Float, size: Float, align: TextAlign) {
                    val sp = with(density) { u(size).toSp() }
                    Box(Modifier.offset(u(x), u(y)).size(u(w), u(h)), contentAlignment = Alignment.CenterStart) {
                        Text(text, color = Color.White, fontSize = sp, lineHeight = sp, maxLines = 1, textAlign = align, modifier = Modifier.fillMaxWidth())
                    }
                }
                Box(Modifier.size(u(240f), u(20f)).background(Color(0xFF5A595A)))
                T("${status.batteryPercent}%", 32f, 0f, 32f, 20f, 11f, TextAlign.Left)
                T(status.time, 187f, 0f, 50f, 20f, 12f, TextAlign.Right)

                // המספר (האחרון נשאר גלוי אם ארוך)
                T(number.takeLast(13), 8f, 100f, 224f, 50f, if (number.length > 11) 24f else 30f, TextAlign.Right)

                Box(Modifier.offset(u(0f), u(290f)).size(u(240f), u(30f)).background(Color(0xFF5A595A)))
                Box(
                    Modifier.offset(u(0f), u(290f)).size(u(80f), u(30f))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onCall() }
                )
                T("חיוג", 6f, 290f, 70f, 30f, 14f, TextAlign.Left)
                Box(
                    Modifier.offset(u(160f), u(290f)).size(u(80f), u(30f))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onBack() }
                )
                T(if (number.isEmpty()) "חזרה" else "מחק", 164f, 290f, 70f, 30f, 14f, TextAlign.Right)
            }
        }
    }
}
