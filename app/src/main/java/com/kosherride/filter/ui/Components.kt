package com.kosherride.filter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.layout.layoutId
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.clickable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.graphics.Shape
import com.kosherride.filter.ui.theme.RoadInk
import com.kosherride.filter.ui.theme.RoadLine

@Composable
fun KCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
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
                Text(title, color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            }
            Column(Modifier.padding(top = 10.dp)) { content() }
        } else content()
    }
}

/** פינות של שלט: מעוגלות מעט, לא "גלולה". */
val RoadShape: Shape = RoundedCornerShape(8.dp)

/** כפתור ראשי (מלא). */
@Composable
fun RoadButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = RoadGreen,
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick = onClick, modifier = modifier, enabled = enabled, shape = RoadShape,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
        content = content
    )
}

/** כפתור משני: לבן עם מסגרת שחורה (כמו button.ghost באתר). */
@Composable
fun RoadOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoadShape,
    content: @Composable RowScope.() -> Unit
) {
    OutlinedButton(
        onClick = onClick, modifier = modifier, enabled = enabled, shape = shape,
        border = androidx.compose.foundation.BorderStroke(2.dp, if (enabled) RoadInk else RoadLine),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White, contentColor = RoadInk),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        content = content
    )
}

/** שדה טקסט בסגנון האתר: מסגרת אפורה, ירוקה בזמן הקלדה, פינות 8. */
@Composable
fun RoadTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
) {
    androidx.compose.material3.OutlinedTextField(
        value = value, onValueChange = onValueChange, modifier = modifier, enabled = enabled,
        label = label, placeholder = placeholder, singleLine = singleLine,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
        shape = RoadShape,
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            focusedBorderColor = RoadGreen, unfocusedBorderColor = RoadLine,
            focusedLabelColor = RoadGreen, cursorColor = RoadGreen,
            focusedContainerColor = Color.White, unfocusedContainerColor = Color.White
        )
    )
}

/** בחירה אחת מכמה (כמו fchip באתר): הנבחר בשחור מלא. */
@Composable
fun RoadChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .padding(vertical = 2.dp)
            .background(if (selected) RoadInk else Color.White, shape)
            .border(2.dp, if (selected) RoadInk else Color(0xFF9AA39B), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(label, color = if (selected) Color.White else RoadInk, fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

/** כותרת עליונה משותפת: פס ירוק עם הלוגו, ומתחתיו קו הפרדה צהוב. */
@Composable
fun RoadHeader(subtitle: String? = null, trailing: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().background(RoadGreen).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RoadShield(Modifier.width(26.dp).height(31.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("נסיעה כשרה", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                if (subtitle != null) Text(subtitle, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
            }
            trailing()
        }
        RoadStripe()
    }
}

/** פס הפרדה צהוב מקווקו — כמו קו הפרדה בכביש. */
@Composable
fun RoadStripe(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(6.dp).background(RoadGreen)) {
        val dash = 32.dp.toPx(); val gap = 24.dp.toPx() // כמו פס ההפרדה באתר
        var x = size.width
        while (x > 0f) {
            drawRect(RoadYellow, topLeft = androidx.compose.ui.geometry.Offset(maxOf(0f, x - dash), 0f),
                size = androidx.compose.ui.geometry.Size(minOf(dash, x), size.height))
            x -= dash + gap
        }
    }
}

/** לוגו 3 בגרסה לרקע ירוק: מגן לבן ובתוכו כביש עם קו הפרדה צהוב. */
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
        drawPath(shield, Color.White)
        val edges = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.36f, h * 0.86f); lineTo(w * 0.46f, h * 0.24f)
            moveTo(w * 0.64f, h * 0.86f); lineTo(w * 0.54f, h * 0.24f)
        }
        drawPath(edges, RoadGreen, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.08f))
        var y = h * 0.82f
        while (y > h * 0.28f) {
            drawLine(RoadYellow, androidx.compose.ui.geometry.Offset(w * 0.5f, y),
                androidx.compose.ui.geometry.Offset(w * 0.5f, y - h * 0.08f), strokeWidth = w * 0.07f)
            y -= h * 0.14f
        }
    }
}

fun statusColor(s: CapabilityStatus): Color = when (s) {
    CapabilityStatus.SUPPORTED -> NeonGreen
    CapabilityStatus.FAILED -> NeonRed
    CapabilityStatus.NEEDS_DEVICE_OWNER -> NeonAmber
    CapabilityStatus.NEEDS_ROOT -> NeonAmber
    CapabilityStatus.NEEDS_PERMISSION -> NeonAmber
    CapabilityStatus.DISABLED -> TextMuted
    CapabilityStatus.UNSUPPORTED -> NeonRed
    CapabilityStatus.UNKNOWN -> TextMuted
}

fun statusLabel(s: CapabilityStatus): String = when (s) {
    CapabilityStatus.SUPPORTED -> "פועל"
    CapabilityStatus.FAILED -> "נכשל"
    CapabilityStatus.NEEDS_DEVICE_OWNER -> "נדרש ניהול מכשיר"
    CapabilityStatus.NEEDS_ROOT -> "נדרש רוט"
    CapabilityStatus.NEEDS_PERMISSION -> "נדרשת הרשאה"
    CapabilityStatus.DISABLED -> "כבוי"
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


// ======================================================================
// פריסה לרוחב (מסכי מולטימדיה)
// ======================================================================

/** כרטיס שתופס את שני הטורים בפריסה לרוחב (למשל אשף ההפעלה). */
fun Modifier.fullSpan(): Modifier = this.layoutId("full")

/**
 * כרטיסים בשני טורים: כל כרטיס נכנס לטור הקצר יותר (כמו באתר ובהדמיה).
 * כרטיס עם fullSpan() נפרש על כל הרוחב, מתחת לשני הטורים עד אליו.
 * בימין לשמאל הטור הראשון מימין (placeRelative).
 */
@Composable
fun MasonryColumns(
    modifier: Modifier = Modifier,
    gap: androidx.compose.ui.unit.Dp = 12.dp,
    content: @Composable () -> Unit
) {
    androidx.compose.ui.layout.Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val full = constraints.maxWidth
        val colW = ((full - gapPx) / 2).coerceAtLeast(0)
        val heights = intArrayOf(0, 0)
        data class P(val p: androidx.compose.ui.layout.Placeable, val x: Int, val y: Int)
        val placed = ArrayList<P>()
        for (m in measurables) {
            if (m.layoutId == "full") {
                val top = maxOf(heights[0], heights[1])
                val pl = m.measure(androidx.compose.ui.unit.Constraints(minWidth = full, maxWidth = full))
                placed.add(P(pl, 0, top))
                heights[0] = top + pl.height; heights[1] = heights[0]
            } else {
                val c = if (heights[1] < heights[0]) 1 else 0
                val pl = m.measure(androidx.compose.ui.unit.Constraints(minWidth = colW, maxWidth = colW))
                placed.add(P(pl, if (c == 0) 0 else colW + gapPx, heights[c]))
                heights[c] += pl.height
            }
        }
        layout(full, maxOf(heights[0], heights[1])) {
            placed.forEach { it.p.placeRelative(it.x, it.y) }
        }
    }
}

/** מספר מכשיר בעיצוב לוחית רישוי: צהוב, ספרות שחורות, ופס ירוק של נסיעה כשרה עם מגן ו-IL משמאל. */
@Composable
fun LicensePlate(number: String, modifier: Modifier = Modifier, fontSize: androidx.compose.ui.unit.TextUnit = 22.sp) {
    val plateYellow = Color(0xFFF7D117)
    val bandGreen = Color(0xFF00573F) // הפס של המותג, במקום הפס הכחול עם דגל ישראל
    // הלוחית תמיד משמאל לימין, גם בממשק עברי
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
    ) {
        Row(
            modifier
                .border(2.dp, RoadInk, RoundedCornerShape(4.dp))
                .background(plateYellow, RoundedCornerShape(4.dp))
                .height(androidx.compose.foundation.layout.IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                Modifier.background(bandGreen, RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp))
                    .fillMaxHeight()
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
            ) {
                MiniShield(Modifier.width(13.dp).height(14.dp))
                Text("IL", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, lineHeight = 9.sp)
            }
            Text(
                number, color = RoadInk, fontSize = fontSize, fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp, lineHeight = fontSize,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 1.dp)
            )
        }
    }
}


/** מגן נסיעה כשרה קטן: מגן לבן עם כביש ירוק וקו הפרדה צהוב. מחליף את דגל ישראל בלוחית. */
@Composable
private fun MiniShield(modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width; val h = size.height
        val green = Color(0xFF00573F); val yellow = Color(0xFFFFC72C)
        // צורת המגן (לבן)
        val sh = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.5f, h * 0.02f)
            lineTo(w * 0.97f, h * 0.20f)
            lineTo(w * 0.97f, h * 0.55f)
            cubicTo(w * 0.97f, h * 0.80f, w * 0.78f, h * 0.96f, w * 0.5f, h * 1.0f)
            cubicTo(w * 0.22f, h * 0.96f, w * 0.03f, h * 0.80f, w * 0.03f, h * 0.55f)
            lineTo(w * 0.03f, h * 0.20f)
            close()
        }
        drawPath(sh, Color.White)
        // כביש: שני קווים ירוקים מתכנסים
        val road = androidx.compose.ui.graphics.drawscope.Stroke(width = h * 0.05f)
        drawPath(androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.40f, h * 0.88f); lineTo(w * 0.47f, h * 0.34f)
            moveTo(w * 0.60f, h * 0.88f); lineTo(w * 0.53f, h * 0.34f)
        }, green, style = road)
        // קו הפרדה צהוב מקווקו
        val dash = androidx.compose.ui.graphics.drawscope.Stroke(
            width = h * 0.05f,
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(h * 0.07f, h * 0.06f), 0f)
        )
        drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(w * 0.5f, h * 0.84f); lineTo(w * 0.5f, h * 0.36f) }, yellow, style = dash)
    }
}

/** מספר המכשיר (100, 101...) אחרי הרישום לשרת; מתעדכן לבד כשהמספר מגיע. null עד אז. */
@Composable
fun rememberDeviceNumber(): String? {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = androidx.compose.runtime.remember { com.kosherride.filter.security.Prefs(ctx) }
    var num by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(runCatching { prefs.deviceId?.takeIf { prefs.isEnrolled } }.getOrNull()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) { // גם מספר שהוחלף (רישום מחדש) מתעדכן לבד
            kotlinx.coroutines.delay(3000)
            num = runCatching { prefs.deviceId?.takeIf { prefs.isEnrolled } }.getOrNull()
        }
    }
    return num
}

/** האם חומת האש רצה עכשיו. מתעדכן לבד: ההפעלה והכיבוי נעשים ברקע, ובדיקה מיד אחרי הלחיצה מחזירה את המצב הישן. */
@Composable
fun rememberFirewallRunning(): Boolean {
    var running by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.kosherride.filter.firewall.FirewallVpnService.running) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            running = com.kosherride.filter.firewall.FirewallVpnService.running
            kotlinx.coroutines.delay(400)
        }
    }
    return running
}
