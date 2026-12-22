package com.kosherride.filter.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.ui.LicensePlate
import com.kosherride.filter.ui.RoadHeader
import com.kosherride.filter.ui.rememberDeviceNumber
import com.kosherride.filter.ui.theme.RoadBg
import com.kosherride.filter.ui.theme.RoadGreen
import com.kosherride.filter.ui.theme.RoadInk
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * מסך הפתיחה של מכשיר מסונן: מה שרואה מי שפותח את האפליקציה.
 * מציג שהמכשיר מסונן ואת מספר המכשיר (כדי שאפשר יהיה להקריא אותו למנהל),
 * ו"כניסה כמנהל" שמבקשת את הקוד. "רענון" מושך מיד שינויים שנעשו באתר.
 */
@Composable
fun StatusScreen(onAdmin: () -> Unit, onChat: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val num = rememberDeviceNumber()
    var syncing by remember { mutableStateOf(false) }
    var syncMsg by remember { mutableStateOf<String?>(null) }
    // עדכון לאפליקציה: הבדיקה רצה ברקע; הפס מופיע רק כשיש גרסה חדשה
    val upd = com.kosherride.filter.update.AppUpdater
    var update by remember { mutableStateOf(upd.available(ctx)) }
    var updState by remember { mutableStateOf<String?>(upd.lastError(ctx)) }
    var updating by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        update = withContext(Dispatchers.IO) { runCatching { upd.check(ctx) }.getOrNull() }
    }
    fun startUpdate() {
        if (updating) return
        updating = true; updState = "מוריד את העדכון…"
        scope.launch(Dispatchers.IO) {
            upd.downloadAndInstall(ctx) { p ->
                scope.launch {
                    when (p) {
                        is com.kosherride.filter.update.AppUpdater.Progress.Downloading -> updState = "מוריד את העדכון… ${p.percent}%"
                        com.kosherride.filter.update.AppUpdater.Progress.Installing -> updState = "מתקין. האפליקציה תיסגר ותיפתח מחדש."
                        is com.kosherride.filter.update.AppUpdater.Progress.Failed -> { updState = p.message; updating = false }
                    }
                }
            }
        }
    }

    // תשובות מהמנהל שעוד לא נקראו (מתעדכן לבד)
    var unseen by remember { mutableStateOf(com.kosherride.filter.chat.ChatStore.unseen(ctx)) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) { kotlinx.coroutines.delay(3000); unseen = com.kosherride.filter.chat.ChatStore.unseen(ctx) }
    }

    fun refresh() {
        if (syncing) return
        syncing = true; syncMsg = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { com.kosherride.filter.sync.SyncClient(ctx).sync() }.getOrDefault(false)
            }
            update = withContext(Dispatchers.IO) { runCatching { upd.check(ctx, force = true) }.getOrNull() }
            syncing = false
            val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
            syncMsg = if (ok) "עודכן ב-$time" else "אין חיבור לשרת. מנסים שוב מאוחר יותר."
        }
    }

    Column(Modifier.fillMaxSize().background(RoadBg)) {
        RoadHeader {
            Row(
                Modifier.border(1.5.dp, Color.White, RoundedCornerShape(8.dp))
                    .clickable(enabled = !syncing) { refresh() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (syncing) "מרענן…" else "רענון", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
        update?.let { v ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                    .background(Color(0xFFFFF4CC), RoundedCornerShape(10.dp))
                    .border(2.dp, com.kosherride.filter.ui.theme.RoadYellow, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("גרסה חדשה זמינה: $v", color = RoadInk, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(updState ?: "הגרסה הנוכחית: ${upd.currentVersion(ctx)}", color = RoadInk, fontSize = 12.sp)
                }
                com.kosherride.filter.ui.RoadButton(onClick = { startUpdate() }, enabled = !updating, color = RoadInk) {
                    Text(if (updating) "מעדכן…" else "עדכון", fontWeight = FontWeight.Bold)
                }
            }
        }
        syncMsg?.let {
            Text(
                it, color = TextMuted, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), textAlign = TextAlign.End
            )
        }

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("המכשיר שלך מסונן באמצעות", color = TextPrimary, fontSize = 18.sp, textAlign = TextAlign.Center)
            Text("KosherRide", color = RoadGreen, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp)

            Spacer(Modifier.height(18.dp))
            Text("מספר מכשיר", color = TextMuted, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            if (num != null) LicensePlate(num, fontSize = 38.sp)
            else Text("יוקצה אחרי שהמכשיר יתחבר לאינטרנט", color = TextMuted, fontSize = 14.sp)

            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                // כניסה כמנהל: התמרור והכיתוב לחיצים יחד
                EntryCard(onClick = onAdmin, label = "כניסה כמנהל") {
                    RoadWorkSign(Modifier.size(width = 76.dp, height = 68.dp))
                }
                EntryCard(onClick = onChat, label = "הודעה למנהל", badge = unseen) {
                    Icon(
                        Icons.Outlined.Forum, contentDescription = null,
                        tint = RoadGreen, modifier = Modifier.size(62.dp)
                    )
                }
            }
        }

        Text(
            "© כל הזכויות שמורות ל-shn456456",
            color = TextMuted, fontSize = 12.sp, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp, top = 4.dp)
        )
    }
}

/** כרטיס כניסה לחיץ: ציור או סמל, כיתוב, ומונה הודעות אם יש. */
@Composable
private fun EntryCard(onClick: () -> Unit, label: String, badge: Int = 0, art: @Composable () -> Unit) {
    Box {
        Column(
            Modifier.width(170.dp)
                .background(Color.White, RoundedCornerShape(12.dp))
                .border(2.dp, RoadInk, RoundedCornerShape(12.dp))
                .clickable { onClick() }
                .padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.height(68.dp), contentAlignment = Alignment.Center) { art() }
            Spacer(Modifier.height(8.dp))
            Text(label, color = RoadInk, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
        }
        if (badge > 0) Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp)
                .background(com.kosherride.filter.ui.theme.RoadYellow, RoundedCornerShape(11.dp))
                .border(1.5.dp, RoadInk, RoundedCornerShape(11.dp))
                .padding(horizontal = 8.dp, vertical = 1.dp)
        ) { Text(badge.toString(), color = RoadInk, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) }
    }
}

/** תמרור "עבודות בדרך": משולש לבן עם מסגרת אדומה, ועובד עם את חפירה ליד ערימה. */
@Composable
private fun RoadWorkSign(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val red = Color(0xFFD32F2F)
        val tri = Path().apply {
            moveTo(w / 2, h * 0.04f); lineTo(w * 0.97f, h * 0.95f); lineTo(w * 0.03f, h * 0.95f); close()
        }
        drawPath(tri, Color.White)
        drawPath(tri, red, style = Stroke(width = w * 0.09f, join = StrokeJoin.Round))

        val ink = RoadInk
        val line = Stroke(width = w * 0.045f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        // ערימת עפר
        val mound = Path().apply {
            moveTo(w * 0.56f, h * 0.84f)
            quadraticBezierTo(w * 0.68f, h * 0.66f, w * 0.80f, h * 0.84f)
            close()
        }
        drawPath(mound, ink)
        // ראש
        drawCircle(ink, radius = w * 0.055f, center = Offset(w * 0.40f, h * 0.43f))
        // גוף רכון
        drawLine(ink, Offset(w * 0.39f, h * 0.50f), Offset(w * 0.33f, h * 0.68f), strokeWidth = line.width, cap = StrokeCap.Round)
        // רגליים
        drawLine(ink, Offset(w * 0.33f, h * 0.68f), Offset(w * 0.27f, h * 0.84f), strokeWidth = line.width, cap = StrokeCap.Round)
        drawLine(ink, Offset(w * 0.33f, h * 0.68f), Offset(w * 0.40f, h * 0.84f), strokeWidth = line.width, cap = StrokeCap.Round)
        // ידיים אל ידית האת
        drawLine(ink, Offset(w * 0.38f, h * 0.54f), Offset(w * 0.50f, h * 0.62f), strokeWidth = line.width, cap = StrokeCap.Round)
        // האת: ידית ולהב
        drawLine(ink, Offset(w * 0.46f, h * 0.55f), Offset(w * 0.60f, h * 0.76f), strokeWidth = line.width * 0.8f, cap = StrokeCap.Round)
        val blade = Path().apply {
            moveTo(w * 0.57f, h * 0.74f); lineTo(w * 0.65f, h * 0.73f); lineTo(w * 0.64f, h * 0.82f); close()
        }
        drawPath(blade, ink)
    }
}
