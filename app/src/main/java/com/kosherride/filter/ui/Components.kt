package com.kosherride.filter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.model.CapabilityStatus
import com.kosherride.filter.ui.theme.NeonAmber
import com.kosherride.filter.ui.theme.NeonCyan
import com.kosherride.filter.ui.theme.NeonGreen
import com.kosherride.filter.ui.theme.NeonRed
import com.kosherride.filter.ui.theme.SurfaceDark
import com.kosherride.filter.ui.theme.SurfaceElevated
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary
import com.kosherride.filter.ui.theme.RoadGreen
import com.kosherride.filter.ui.theme.RoadYellow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height

@Composable
fun KCard(title: String? = null, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .background(SurfaceDark, RoundedCornerShape(12.dp))
            .padding(16.dp)
    ) {
        if (title != null) {
            // כותרת בסגנון שלט: פס צהוב קצר לפני הכותרת
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(5.dp).height(18.dp).background(RoadYellow, RoundedCornerShape(1.dp)))
                Spacer(Modifier.width(8.dp))
                Text(title, color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.padding(top = 10.dp)) { content() }
        } else content()
    }
}

/** פס הפרדה צהוב מקווקו — כמו קו הפרדה בכביש. */
@Composable
fun RoadStripe(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(6.dp).background(RoadGreen)) {
        val dash = 26.dp.toPx(); val gap = 18.dp.toPx()
        var x = size.width
        while (x > 0f) {
            drawRect(RoadYellow, topLeft = androidx.compose.ui.geometry.Offset(maxOf(0f, x - dash), 0f),
                size = androidx.compose.ui.geometry.Size(minOf(dash, x), size.height))
            x -= dash + gap
        }
    }
}

/** סמל המגן של נסיעה כשרה בסגנון שלט: מגן לבן עם וי צהוב. */
@Composable
fun RoadShield(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width; val h = size.height
        val shield = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.5f, h * 0.03f); lineTo(w * 0.97f, h * 0.17f); lineTo(w * 0.97f, h * 0.5f)
            cubicTo(w * 0.97f, h * 0.75f, w * 0.73f, h * 0.89f, w * 0.5f, h * 0.97f)
            cubicTo(w * 0.27f, h * 0.89f, w * 0.03f, h * 0.75f, w * 0.03f, h * 0.5f)
            lineTo(w * 0.03f, h * 0.17f); close()
        }
        drawPath(shield, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.08f))
        val check = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.3f, h * 0.5f); lineTo(w * 0.45f, h * 0.62f); lineTo(w * 0.7f, h * 0.36f)
        }
        drawPath(check, RoadYellow, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.1f))
    }
}

fun statusColor(s: CapabilityStatus): Color = when (s) {
    CapabilityStatus.SUPPORTED -> NeonGreen
    CapabilityStatus.FAILED -> NeonRed
    CapabilityStatus.NEEDS_DEVICE_OWNER -> NeonAmber
    CapabilityStatus.NEEDS_ROOT -> NeonAmber
    CapabilityStatus.NEEDS_PERMISSION -> NeonAmber
    CapabilityStatus.UNSUPPORTED -> NeonRed
    CapabilityStatus.UNKNOWN -> TextMuted
}

fun statusLabel(s: CapabilityStatus): String = when (s) {
    CapabilityStatus.SUPPORTED -> "פועל"
    CapabilityStatus.FAILED -> "נכשל"
    CapabilityStatus.NEEDS_DEVICE_OWNER -> "נדרש Device Owner"
    CapabilityStatus.NEEDS_ROOT -> "נדרש Root"
    CapabilityStatus.NEEDS_PERMISSION -> "נדרשת הרשאה"
    CapabilityStatus.UNSUPPORTED -> "לא נתמך"
    CapabilityStatus.UNKNOWN -> "דורש בדיקה"
}

@Composable
fun StatusChip(status: CapabilityStatus) {
    val c = statusColor(status)
    Box(
        Modifier
            .border(2.dp, c, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(statusLabel(status), color = c, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun KeyValueRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(end = 8.dp))
        Text(value, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}
