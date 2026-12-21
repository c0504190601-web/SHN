package com.kosherride.filter.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.devadmin.DeviceOwnerManager
import com.kosherride.filter.devadmin.SelfEnroll
import com.kosherride.filter.root.RootUtil
import com.kosherride.filter.ui.theme.NeonGreen
import com.kosherride.filter.ui.theme.NeonRed
import com.kosherride.filter.ui.theme.RoadGreen
import com.kosherride.filter.ui.theme.RoadInk
import com.kosherride.filter.ui.theme.RoadYellow
import com.kosherride.filter.ui.theme.SurfaceDark
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** הכתובת של דף ההפעלה מהמחשב (בשרת שאושר בנטפרי). */
const val ACTIVATE_URL = "nativ-server.onrender.com/activate"

/**
 * כל דרכי הפעלת ניהול המכשיר (Device Owner) במקום אחד — לפני הקוד וגם בלוח הבקרה.
 *
 * 1. מהמחשב / מטלפון אחר בכבל USB, בכרום — עובד עם "ניפוי באגים ב-USB" רגיל. מומלץ.
 * 2. רוט — בלחיצה, אם יש Magisk/KernelSU.
 * 3. בלי מחשב — רק אם במכשיר דלוק ADB ברשת (למשל מתפריט היצרן).
 *
 * המסך בודק כל 2 שניות אם המכשיר כבר מנוהל, וכשכן — ממשיך לבד (גם אחרי הפעלה מהמחשב).
 */
@Composable
fun ActivationPanel(onActivated: () -> Unit) {
    val ctx = LocalContext.current
    val owner = remember { DeviceOwnerManager(ctx) }
    var isDO by remember { mutableStateOf(owner.isDeviceOwner()) }
    var notified by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            val now = withContext(Dispatchers.IO) { owner.isDeviceOwner() }
            if (now != isDO) isDO = now
            if (now && !notified) { notified = true; delay(1200); onActivated(); break }
            delay(2000)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        // מצב נוכחי
        Row(
            Modifier.fillMaxWidth()
                .background(if (isDO) NeonGreen else RoadYellow, RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (isDO) "✓ הטלפון מנוהל — ממשיכים…" else "הטלפון עדיין לא מנוהל. בחר דרך הפעלה:",
                color = if (isDO) Color.White else RoadInk, fontSize = 15.sp, fontWeight = FontWeight.Bold
            )
        }
        if (!isDO) OptionsBody(ctx, owner, onMarkDone = { isDO = true })
    }
}

@Composable
private fun OptionsBody(ctx: Context, owner: DeviceOwnerManager, onMarkDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth()) {

        // ---- 1. מהמחשב ----
        Option(
            n = "1", title = "מהמחשב או מטלפון אחר — מומלץ",
            sub = "עובד עם \"ניפוי באגים ב-USB\" רגיל. בלי התקנות ובלי פקודות."
        ) {
            Step("א", "הסר את כל החשבונות בטלפון (הגדרות ← חשבונות). אפשר להחזיר אחרי ההפעלה.")
            Step("ב", "הדלק \"ניפוי באגים ב-USB\" באפשרויות המפתחים. אם אין אפשרויות מפתחים: הגדרות ← אודות ← 7 לחיצות על \"מספר Build\".")
            Row(Modifier.padding(start = 30.dp, bottom = 6.dp)) {
                OutlinedButton(onClick = { openDevOptions(ctx) }) { Text("פתח אפשרויות מפתחים", fontSize = 13.sp) }
            }
            Step("ג", "חבר את הטלפון בכבל USB למחשב (או לטלפון אחר בכבל OTG).")
            Step("ד", "במחשב, בגוגל כרום, פתח את הכתובת:")
            Text(
                ACTIVATE_URL, color = RoadGreen, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(start = 30.dp, top = 2.dp, bottom = 4.dp)
                    .border(2.dp, RoadGreen, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp)
            )
            Row(Modifier.padding(start = 30.dp, bottom = 6.dp)) {
                OutlinedButton(onClick = { copyText(ctx, "https://$ACTIVATE_URL") }) { Text("העתק", fontSize = 13.sp) }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { share(ctx, "https://$ACTIVATE_URL") }) { Text("שלח לטלפון/מחשב אחר", fontSize = 13.sp) }
            }
            Step("ה", "לחץ שם \"התחבר לטלפון\", אשר בטלפון את חלון ניפוי הבאגים (\"אפשר תמיד\"), ואז \"הפעל ניהול\". המסך הזה יזהה לבד כשזה הצליח.")
        }

        // ---- 2. רוט ----
        val hasRoot = remember { RootUtil.isSuPresent() }
        var rootBusy by remember { mutableStateOf(false) }
        var rootMsg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
        Option(n = "2", title = "עם רוט — בלחיצה", sub = if (hasRoot) "זוהה רוט במכשיר." else "לא זוהה רוט במכשיר (אפשר לנסות בכל זאת).") {
            Button(
                enabled = !rootBusy,
                onClick = {
                    rootBusy = true; rootMsg = null
                    scope.launch {
                        // רץ ברקע: חלון האישור של Magisk/KernelSU חוסם עד שמאשרים
                        val r = withContext(Dispatchers.IO) { owner.activateViaRoot() }
                        rootMsg = r.ok to r.message
                        rootBusy = false
                        if (r.ok) onMarkDone()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = RoadGreen),
                modifier = Modifier.padding(top = 4.dp)
            ) { Text(if (rootBusy) "ממתין לאישור רוט…" else "הפעל עם רוט", color = Color.White) }
            rootMsg?.let { (ok, m) ->
                Text(m, color = if (ok) NeonGreen else NeonRed, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }

        // ---- 3. בלי מחשב (מתקדם) ----
        var showLocal by remember { mutableStateOf(false) }
        Text(
            (if (showLocal) "▾ " else "▸ ") + "3. בלי מחשב (רק כש-ADB ברשת דלוק במכשיר)",
            color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth().clickable { showLocal = !showLocal }.padding(vertical = 10.dp)
        )
        if (showLocal) {
            var busy by remember { mutableStateOf(false) }
            val lines = remember { mutableStateListOf<String>() }
            Text(
                "מתאים רק למכשירים שבהם אפשר להדליק \"ADB ברשת\" (למשל מתפריט היצרן). עם \"ניפוי באגים ב-USB\" רגיל " +
                    "אנדרואיד לא מאפשר לאפליקציה להתחבר לעצמה — במקרה כזה השתמש באפשרות 1.",
                color = TextMuted, fontSize = 12.sp
            )
            val hour = java.text.SimpleDateFormat("HH", java.util.Locale.US).format(java.util.Date())
            Text("קוד תפריט המפתחים במכשירי היצרן: 7890$hour (7890 ואחריו שעת היום)", color = TextMuted, fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp))
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    busy = true; lines.clear(); lines.add("מתחיל…")
                    val log: (String) -> Unit = { l -> scope.launch(Dispatchers.Main) { lines.add(l) } }
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { SelfEnroll.run(ctx, log) }
                        busy = false
                        if (r.ok) onMarkDone()
                    }
                },
                modifier = Modifier.padding(top = 6.dp)
            ) { Text(if (busy) "פועל…" else "נסה הפעלה בלי מחשב") }
            if (lines.isNotEmpty()) {
                val sc = rememberScrollState()
                LaunchedEffect(lines.size) { sc.animateScrollTo(sc.maxValue) }
                Column(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(max = 180.dp).verticalScroll(sc)) {
                    lines.forEach { Text(it, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
}

@Composable
private fun Option(n: String, title: String, sub: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp)
            .border(2.dp, com.kosherride.filter.ui.theme.RoadLine, RoundedCornerShape(12.dp))
            .background(SurfaceDark, RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                n, color = RoadYellow, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.background(RoadInk, RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 2.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(sub, color = TextMuted, fontSize = 12.sp)
            }
        }
        Column(Modifier.padding(top = 8.dp)) { content() }
    }
}

@Composable
private fun Step(letter: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.Start) {
        Text(letter, color = RoadGreen, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = TextPrimary, fontSize = 14.sp)
    }
}

private fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("activate", text))
}

private fun share(ctx: Context, text: String) {
    runCatching {
        ctx.startActivity(
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "שלח כתובת")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
