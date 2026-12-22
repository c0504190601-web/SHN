package com.kosherride.filter.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.repeatOnLifecycle
import com.kosherride.filter.chat.ChatStore
import com.kosherride.filter.ui.RoadButton
import com.kosherride.filter.ui.RoadHeader
import com.kosherride.filter.ui.RoadTextField
import com.kosherride.filter.ui.theme.NeonRed
import com.kosherride.filter.ui.theme.RoadBg
import com.kosherride.filter.ui.theme.RoadGreen
import com.kosherride.filter.ui.theme.RoadLine
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** הודעות עם המנהל: טקסט בלבד. נפתח מ"הודעה למנהל" במסך הפתיחה, בלי קוד. */
@Composable
fun ChatScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msgs by remember { mutableStateOf(ChatStore.all(ctx)) }
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()

    BackHandler { onBack() }

    // כל עוד המסך פתוח: משיכה כל 5 שניות, והתשובות נחשבות כנראו
    // (רק כשהמסך באמת גלוי: ברקע תשובה חדשה צריכה להופיע כהתראה)
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            ChatStore.visible = true
            try {
                while (true) {
                    ChatStore.markSeen(ctx)
                    withContext(Dispatchers.IO) { runCatching { ChatStore.pull(ctx) } }
                    msgs = ChatStore.all(ctx)
                    delay(5000)
                }
            } finally { ChatStore.visible = false }
        }
    }
    LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) list.animateScrollToItem(msgs.size + 1) }

    fun send() {
        if (sending) return
        if (text.isBlank()) { error = "כותבים הודעה לפני השליחה"; return }
        sending = true; error = null
        val t = text
        scope.launch {
            val r = withContext(Dispatchers.IO) { ChatStore.send(ctx, t) }
            sending = false
            if (r.ok) { text = ""; msgs = ChatStore.all(ctx) } else error = r.error
        }
    }

    Column(Modifier.fillMaxSize().background(RoadBg)) {
        RoadHeader(subtitle = "הודעה למנהל") {
            Text(
                "חזרה", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.border(1.5.dp, Color.White, RoundedCornerShape(8.dp))
                    .clickable { onBack() }.padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            if (msgs.isEmpty()) {
                Text(
                    "כותבים כאן הודעה, והיא מגיעה למנהל יחד עם מספר המכשיר. התשובה תופיע כאן.",
                    color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(24.dp).widthIn(max = 520.dp)
                )
            }
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize().widthIn(max = 820.dp).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item { Spacer(Modifier.padding(top = 4.dp)) }
                items(msgs, key = { it.id }) { m -> Bubble(m) }
                item { Spacer(Modifier.padding(bottom = 4.dp)) }
            }
        }
        error?.let { Text(it, color = NeonRed, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp)) }
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RoadTextField(
                value = text, onValueChange = { text = it.take(1000); error = null },
                placeholder = { Text("כתיבת הודעה") },
                modifier = Modifier.weight(1f).heightIn(max = 120.dp)
            )
            Spacer(Modifier.width(8.dp))
            RoadButton(onClick = { send() }, enabled = !sending, modifier = Modifier.heightIn(min = 52.dp)) {
                Text(if (sending) "שולח…" else "שליחה", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** בועת הודעה: שלי בצד ימין בירוק, של המנהל בצד שמאל בלבן. */
@Composable
private fun Bubble(m: ChatStore.Msg) {
    val mine = !m.fromAdmin
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterStart else Alignment.CenterEnd) {
        Column(
            Modifier.widthIn(max = 520.dp)
                .background(if (mine) RoadGreen else Color.White, RoundedCornerShape(10.dp))
                .then(if (mine) Modifier else Modifier.border(1.dp, RoadLine, RoundedCornerShape(10.dp)))
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(m.body, color = if (mine) Color.White else TextPrimary, fontSize = 15.sp, lineHeight = 21.sp)
            Text(
                (if (mine) "אני" else "המנהל") + " · " + timeOf(m.at),
                color = if (mine) Color.White.copy(alpha = 0.8f) else TextMuted, fontSize = 11.sp
            )
        }
    }
}

private fun timeOf(iso: String): String = runCatching {
    val t = java.time.Instant.parse(iso).atZone(java.time.ZoneId.systemDefault())
    val today = t.toLocalDate() == java.time.LocalDate.now()
    t.format(java.time.format.DateTimeFormatter.ofPattern(if (today) "HH:mm" else "d.M HH:mm"))
}.getOrDefault("")
