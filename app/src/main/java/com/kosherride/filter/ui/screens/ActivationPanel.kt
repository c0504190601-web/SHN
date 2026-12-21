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

        val hour = java.text.SimpleDateFormat("HH", java.util.Locale.US).format(java.util.Date())

        // ---- 1. מכשיר מולטימדיה — בלי מחשב, בלי רוט (הדרך הראשית) ----
        var mmBusy by remember { mutableStateOf(false) }
        val mmLines = remember { mutableStateListOf<String>() }
        Option(
            n = "1", title = "מכשיר מולטימדיה — בלי מחשב",
            sub = "בלי מחשב ובלי רוט. צריך להדליק פעם אחת \"ניפוי באגים ב-USB\"."
        ) {
            Step("א", "פתח את אפשרויות המפתחים. אם מבקש קוד — הקלד:")
            CodeBox("7890$hour")
            Row(Modifier.padding(start = 30.dp, bottom = 6.dp)) {
                OutlinedButton(onClick = { openDevOptions(ctx) }) { Text("פתח אפשרויות מפתחים", fontSize = 13.sp) }
            }
            Step("ב", "הדלק \"ניפוי באגים ב-USB\". אם מבקש קוד — הקלד:")
            CodeBox("john@tw-desktop")
            Step("ג", "חזור לכאן ולחץ. אם יקפוץ חלון \"לאפשר ניפוי באגים?\" — סמן \"אפשר תמיד\" ואשר.")
            Button(
                enabled = !mmBusy,
                onClick = {
                    mmBusy = true; mmLines.clear(); mmLines.add("מתחיל…")
                    val onLog: (String) -> Unit = { l -> scope.launch(Dispatchers.Main) { mmLines.add(l) } }
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { SelfEnroll.run(ctx, onLog) }
                        mmBusy = false
                        if (r.ok) onMarkDone()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = RoadGreen),
                modifier = Modifier.padding(top = 8.dp)
            ) { Text(if (mmBusy) "פועל… עקוב אחרי היומן" else "הפעל ניהול", color = Color.White) }
            if (mmLines.isNotEmpty()) {
                val sc = rememberScrollState()
                LaunchedEffect(mmLines.size) { sc.animateScrollTo(sc.maxValue) }
                Column(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(max = 200.dp).verticalScroll(sc)) {
                    mmLines.forEach { Text(it, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                }
            }
        }

        // ---- 2. מהמחשב ----
        Option(
            n = "2", title = "מהמחשב או מטלפון אחר",
            sub = "אם יש מחשב עם כבל. בלי התקנות ובלי פקודות."
        ) {
            Step("א", "הדלק \"ניפוי באגים ב-USB\" (קוד הכניסה לאפשרויות המפתחים מופיע למעלה).")
            Step("ב", "חבר את הטלפון בכבל USB למחשב (או לטלפון אחר בכבל OTG).")
            Step("ג", "במחשב, בגוגל כרום, פתח את הכתובת:")
            Text(
                ACTIVATE_URL, color = RoadGreen, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(start = 30.dp, top = 2.dp, bottom = 4.dp)
                    .border(2.dp, RoadGreen, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp)
            )
            Row(Modifier.padding(start = 30.dp, bottom = 6.dp)) {
                OutlinedButton(onClick = { copyText(ctx, "https://$ACTIVATE_URL") }) { Text("העתק", fontSize = 13.sp) }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { share(ctx, "https://$ACTIVATE_URL") }) { Text("שלח למחשב", fontSize = 13.sp) }
            }
            Step("ד", "לחץ שם \"התחבר לטלפון\", אשר בטלפון, ואז \"הפעל ניהול\". המסך הזה יזהה לבד כשיצליח.")
        }

        // ---- 3. רוט ----
        val hasRoot = remember { RootUtil.isSuPresent() }
        var rootBusy by remember { mutableStateOf(false) }
        var rootMsg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
        Option(n = "3", title = "עם רוט — בלחיצה", sub = if (hasRoot) "זוהה רוט במכשיר." else "לא זוהה רוט (אפשר לנסות בכל זאת).") {
            Button(
                enabled = !rootBusy,
                onClick = {
                    rootBusy = true; rootMsg = null
                    scope.launch {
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
    }
}

@Composable
private fun CodeBox(code: String) {
    Text(
        code, color = RoadGreen, fontSize = 18.sp, fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(start = 30.dp, top = 2.dp, bottom = 6.dp)
            .border(2.dp, RoadGreen, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp)
    )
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
