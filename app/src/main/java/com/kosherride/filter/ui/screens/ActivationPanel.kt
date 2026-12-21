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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.kosherride.filter.ui.theme.RoadLine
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

        // ---- 1. מכשיר מולטימדיה — אשף שלב-אחר-שלב (הדרך הראשית) ----
        Option(
            n = "1", title = "מכשיר מולטימדיה — בלי מחשב",
            sub = "אשף פשוט, שלב אחרי שלב. בלי מחשב ובלי רוט."
        ) {
            MultimediaWizard(ctx, scope, onMarkDone)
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
private fun MultimediaWizard(ctx: Context, scope: kotlinx.coroutines.CoroutineScope, onMarkDone: () -> Unit) {
    var step by remember { mutableStateOf(1) }
    var awaiting by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf("") }

    // כשחוזרים מההגדרות אל האפליקציה — עוברים לבד לשלב הבא (זה מה שנותן תחושת "חזר אוטומטית").
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && awaiting) {
                awaiting = false
                if (step < 3) step++
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun code1() = "7890" + java.text.SimpleDateFormat("HH", java.util.Locale.US).format(java.util.Date())
    val code2 = "john@tw-desktop"

    Column(Modifier.fillMaxWidth()) {
        // נקודות התקדמות
        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in 1..3) {
                Text(
                    i.toString(), color = if (i == step) Color.White else RoadInk,
                    fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.size(28.dp)
                        .background(if (i == step) RoadGreen else RoadLine, androidx.compose.foundation.shape.CircleShape)
                        .wrapContentSize(Alignment.Center)
                )
                if (i < 3) Text("—", color = RoadLine, modifier = Modifier.padding(horizontal = 2.dp))
            }
        }

        when (step) {
            1 -> {
                BigTitle("שלב 1 — פותחים אפשרויות מפתחים")
                BigText("1. לוחצים \"העתק קוד\".\n2. לוחצים \"פתח אפשרויות מפתחים\".\n3. אם מבקשים קוד — מדביקים ולוחצים אישור.\n4. חוזרים לכאן (לחיצה על \"חזור\").")
                CodeCopyRow(code1(), copied == "1") { copyText(ctx, code1()); copied = "1" }
                BigButton("פתח אפשרויות מפתחים") { awaiting = true; openDevOptions(ctx) }
                TextButton(onClick = { if (step < 3) step++ }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text("כבר פתחתי — המשך ←", color = TextMuted, fontSize = 15.sp)
                }
            }
            2 -> {
                BigTitle("שלב 2 — מדליקים ניפוי באגים")
                BigText("1. לוחצים \"העתק קוד\".\n2. לוחצים \"פתח ניפוי באגים\".\n3. מדליקים את \"ניפוי באגים ב-USB\".\n4. אם מבקשים קוד — מדביקים ולוחצים אישור.\n5. חוזרים לכאן.")
                CodeCopyRow(code2, copied == "2") { copyText(ctx, code2); copied = "2" }
                BigButton("פתח ניפוי באגים") { awaiting = true; openDevOptions(ctx) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { step = 1 }) { Text("→ חזרה", color = TextMuted, fontSize = 15.sp) }
                    TextButton(onClick = { step = 3 }) { Text("כבר הדלקתי — המשך ←", color = TextMuted, fontSize = 15.sp) }
                }
            }
            else -> {
                BigTitle("שלב 3 — מפעילים!")
                BigText("לוחצים על הכפתור הירוק.\nאם יקפוץ חלון ששואל \"לאפשר ניפוי באגים?\" — מסמנים \"אפשר תמיד\" ולוחצים אישור.\nוזהו — סיימת!")
                var busy by remember { mutableStateOf(false) }
                val lines = remember { mutableStateListOf<String>() }
                BigButton(if (busy) "מפעיל… רגע" else "הפעל ניהול", enabled = !busy) {
                    busy = true; lines.clear(); lines.add("מתחיל…")
                    val onLog: (String) -> Unit = { l -> scope.launch(Dispatchers.Main) { lines.add(l) } }
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { SelfEnroll.run(ctx, onLog) }
                        busy = false
                        if (r.ok) onMarkDone()
                    }
                }
                TextButton(onClick = { step = 2 }) { Text("→ חזרה", color = TextMuted, fontSize = 15.sp) }
                if (lines.isNotEmpty()) {
                    val sc = rememberScrollState()
                    LaunchedEffect(lines.size) { sc.animateScrollTo(sc.maxValue) }
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(max = 200.dp).verticalScroll(sc)) {
                        lines.forEach { Text(it, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BigTitle(t: String) {
    Text(t, color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun BigText(t: String) {
    Text(t, color = TextPrimary, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.padding(bottom = 10.dp))
}

@Composable
private fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = RoadGreen),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(52.dp)
    ) { Text(text, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun CodeCopyRow(code: String, copied: Boolean, onCopy: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            code, color = RoadGreen, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f).border(2.dp, RoadGreen, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp)
        )
        Spacer(Modifier.width(8.dp))
        Button(onClick = onCopy, colors = ButtonDefaults.buttonColors(containerColor = RoadYellow)) {
            Text(if (copied) "הועתק ✓" else "העתק קוד", color = RoadInk, fontWeight = FontWeight.Bold)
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
