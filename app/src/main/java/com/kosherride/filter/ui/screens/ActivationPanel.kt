package com.kosherride.filter.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.kosherride.filter.ui.RoadButton
import com.kosherride.filter.ui.RoadOutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.devadmin.ActivationHelper
import com.kosherride.filter.devadmin.DeviceOwnerManager
import com.kosherride.filter.devadmin.SelfEnroll
import com.kosherride.filter.root.RootUtil
import com.kosherride.filter.ui.theme.NeonGreen
import com.kosherride.filter.ui.theme.NeonRed
import com.kosherride.filter.ui.theme.RoadBg
import com.kosherride.filter.ui.theme.RoadGreen
import com.kosherride.filter.ui.theme.RoadInk
import com.kosherride.filter.ui.theme.RoadLine
import com.kosherride.filter.ui.theme.RoadYellow
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** הכתובת של דף ההפעלה מהמחשב (בשרת שאושר בנטפרי). */
const val ACTIVATE_URL = "nativ-server.onrender.com/activate"

/**
 * הפעלת ניהול המכשיר (Device Owner) — מופיע לפני הקוד כשהאפליקציה עדיין לא מנהלת את המכשיר,
 * וגם בלוח הבקרה.
 *
 * הדרך הראשית: שלושה שלבים בטלפון עצמו (מכשירי מולטימדיה), בלי מחשב ובלי רוט.
 * דרכים נוספות (מקופלות): מהמחשב בכרום, וברוט.
 *
 * המסך בודק כל 2 שניות אם הטלפון כבר מנוהל, וכשכן — ממשיך לבד (גם אחרי הפעלה מהמחשב).
 */
@Composable
fun ActivationPanel(onActivated: () -> Unit) {
    val ctx = LocalContext.current
    val owner = remember { DeviceOwnerManager(ctx) }
    var isDO by remember { mutableStateOf(owner.isDeviceOwner()) }
    var notified by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            val now = withContext(Dispatchers.IO) { owner.isDeviceOwner() }
            if (now != isDO) isDO = now
            if (now && !notified) {
                notified = true
                ActivationHelper.cancelCodesNotification(ctx)
                delay(1200)
                onActivated()
                break
            }
            delay(2000)
        }
    }

    // אנדרואיד 13 ומעלה: אישור להתראה עם כפתורי ההעתקה (אם מסרבים — הכול עובד גם בלעדיה)
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!isDO && Build.VERSION.SDK_INT >= 33 && !ActivationHelper.canNotify(ctx)) {
            runCatching { notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        // מסך רחב (מולטימדיה לרוחב): השלבים בצד, והשלב הפתוח בחלק הגדול
        val wide = maxWidth >= 600.dp
        Column(Modifier.fillMaxWidth()) {
            if (isDO || showGuide || !wide) StatusBanner(isDO)
            if (isDO) return@Column
            if (showGuide) {
                FullGuide(onClose = { showGuide = false })
            } else if (wide) {
                PhoneWizard(
                    onMarkDone = { isDO = true }, onOpenGuide = { showGuide = true }, wide = true,
                    sideTop = { StatusBanner(false) },
                    sideBottom = { OtherMethods(owner, onMarkDone = { isDO = true }) }
                )
            } else {
                PhoneWizard(onMarkDone = { isDO = true }, onOpenGuide = { showGuide = true })
                OtherMethods(owner, onMarkDone = { isDO = true })
            }
        }
    }
}

@Composable
private fun StatusBanner(isDO: Boolean) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (isDO) NeonGreen else RoadYellow, RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (isDO) "הניהול הופעל. ממשיכים…" else "הניהול עדיין לא מופעל בטלפון הזה",
            color = if (isDO) Color.White else RoadInk, fontSize = 15.sp, fontWeight = FontWeight.Bold
        )
    }
}

// ======================================================================
// האשף: שלושה שלבים בטלפון עצמו
// ======================================================================

@Composable
internal fun PhoneWizard(
    onMarkDone: () -> Unit,
    onOpenGuide: () -> Unit,
    startStep: Int? = null,
    wide: Boolean = false,
    sideTop: @Composable () -> Unit = {},
    sideBottom: @Composable () -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var adbOn by remember { mutableStateOf(ActivationHelper.isAdbEnabled(ctx)) }
    var step by remember { mutableIntStateOf(startStep ?: if (adbOn) 3 else 1) }
    var awaitingFrom by remember { mutableIntStateOf(0) }   // השלב שממנו יצאנו להגדרות (0 = לא יצאנו)
    var stillOff by remember { mutableStateOf(false) }      // חזרו משלב 2 והמתג עדיין כבוי
    var devCode by remember { mutableStateOf(ActivationHelper.devOptionsCode()) }
    var copied by remember { mutableStateOf("") }

    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<SelfEnroll.Result?>(null) }
    val lines = remember { mutableStateListOf<String>() }

    fun activate() {
        if (busy) return
        busy = true; result = null; lines.clear()
        val onLog: (String) -> Unit = { l -> scope.launch(Dispatchers.Main) { lines.add(l) } }
        scope.launch {
            val r = withContext(Dispatchers.IO) { SelfEnroll.run(ctx, onLog) }
            busy = false
            result = r
            if (r.ok) onMarkDone()
        }
    }

    fun copyAndOpen(code: String, from: Int) {
        ActivationHelper.copy(ctx, code)
        copied = code
        ActivationHelper.showCodesNotification(ctx)
        stillOff = false
        // אם שום מסך הגדרות לא נפתח — לא מחכים לחזרה (אחרת השלב יתקדם בטעות)
        awaitingFrom = if (ActivationHelper.openDeveloperOptions(ctx)) from else 0
    }

    // הקוד תלוי בשעה, ומצב ניפוי הבאגים יכול להשתנות — מתעדכנים כל 1.5 שניות
    LaunchedEffect(Unit) {
        while (true) {
            devCode = ActivationHelper.devOptionsCode()
            adbOn = ActivationHelper.isAdbEnabled(ctx)
            delay(1500)
        }
    }

    // חזרה מההגדרות: מתקדמים לבד לשלב הנכון
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e != androidx.lifecycle.Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            adbOn = ActivationHelper.isAdbEnabled(ctx)
            devCode = ActivationHelper.devOptionsCode()
            val from = awaitingFrom
            if (from == 0) return@LifecycleEventObserver
            awaitingFrom = 0
            when {
                adbOn -> {
                    // ניפוי הבאגים דלוק — ישר לשלב 3, וההפעלה מתחילה לבד
                    step = 3
                    activate()
                }
                from == 1 -> step = 2
                from == 2 -> stillOff = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val titles = listOf("פותחים את אפשרויות המפתחים", "מדליקים ניפוי באגים", "מפעילים את הניהול")
    fun doneNote(n: Int) = when (n) { 1 -> "בוצע"; 2 -> if (adbOn) "ניפוי באגים דלוק" else "בוצע"; else -> "" }

    // התוכן של כל שלב: אותו תוכן בשתי הפריסות
    val stepContent: @Composable (Int) -> Unit = { n ->
        when (n) {
            1 -> Column {
                Instructions(
                    "לוחצים על הכפתור הירוק. הקוד מועתק לבד, ומסך אפשרויות המפתחים נפתח.",
                    "כשהטלפון מבקש קוד: לחיצה ארוכה בתוך השדה, \"הדבק\", ואישור.",
                    "חוזרים לכאן בלחצן החזרה של הטלפון."
                )
                CodeLine("הקוד לשעה זו", devCode, copied == devCode) {
                    ActivationHelper.copy(ctx, devCode); copied = devCode
                }
                PrimaryButton("העתק קוד ופתח אפשרויות מפתחים") { copyAndOpen(devCode, 1) }
                Hint("הקוד מתחלף בכל שעה עגולה. אם הוא לא מתקבל, חוזרים לכאן ולוחצים שוב.")
                TextLink("אפשרויות המפתחים כבר פתוחות? לשלב הבא") { step = 2 }
            }
            2 -> Column {
                Instructions(
                    "לוחצים על הכפתור הירוק. הקוד מועתק לבד, ומסך אפשרויות המפתחים נפתח.",
                    "מחפשים \"ניפוי באגים ב-USB\" ומדליקים את המתג.",
                    "כשהטלפון מבקש קוד: לחיצה ארוכה, \"הדבק\", ואישור. אם מופיעה אזהרה, לוחצים אישור.",
                    "חוזרים לכאן. האפליקציה מזהה לבד שהמתג דלוק."
                )
                CodeLine("קוד ניפוי באגים", ActivationHelper.DEBUG_CODE, copied == ActivationHelper.DEBUG_CODE) {
                    ActivationHelper.copy(ctx, ActivationHelper.DEBUG_CODE); copied = ActivationHelper.DEBUG_CODE
                }
                PrimaryButton("העתק קוד ופתח ניפוי באגים") { copyAndOpen(ActivationHelper.DEBUG_CODE, 2) }
                StateLine("ניפוי באגים ב-USB", if (adbOn) "דלוק" else "כבוי", adbOn)
                if (stillOff && !adbOn) {
                    Alert("ניפוי הבאגים עדיין כבוי. לוחצים שוב על הכפתור הירוק ומדליקים את המתג \"ניפוי באגים ב-USB\".")
                }
                if (ActivationHelper.canNotify(ctx)) {
                    Hint("שני הקודים מופיעים גם בהתראה בראש המסך. אפשר להעתיק משם בלי לצאת מההגדרות.")
                }
                if (adbOn) TextLink("ניפוי הבאגים דלוק. לשלב הבא") { step = 3 }
            }
            else -> Column {
                Instructions(
                    "לוחצים \"הפעל ניהול\". זה לוקח כמה שניות.",
                    "אם מופיע חלון \"לאפשר ניפוי באגים?\", מסמנים \"אפשר תמיד\" ולוחצים אישור.",
                    "אם יש בטלפון חשבון גוגל או חשבון אחר, מסירים אותו קודם (הגדרות ← חשבונות)."
                )
                if (!adbOn) Alert("ניפוי הבאגים כבוי. צריך קודם להשלים את שלב 2.")
                PrimaryButton(if (busy) "מפעיל…" else "הפעל ניהול", enabled = !busy) { activate() }
                result?.let { r ->
                    Text(
                        r.message, color = if (r.ok) NeonGreen else NeonRed, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)
                    )
                }
                if (lines.isNotEmpty()) TechLog(lines)
            }
        }
    }

    if (wide) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            // צד: מצב, רשימת השלבים, מדריך ודרכים נוספות
            Column(Modifier.weight(0.38f).padding(end = 16.dp)) {
                sideTop()
                Text(
                    "שלושה שלבים, בלי מחשב ובלי רוט.",
                    color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp)
                )
                titles.forEachIndexed { i, t ->
                    val n = i + 1
                    StepItem(n = n, title = t, current = step == n, done = step > n && n < 3,
                        doneNote = doneNote(n), onSelect = { step = n }, expand = false) {}
                }
                TextLink("מדריך מלא ופתרון בעיות") { onOpenGuide() }
                sideBottom()
            }
            // השלב הפתוח
            Column(Modifier.weight(0.62f)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    Box(Modifier.size(34.dp).background(RoadGreen, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                        Text(step.toString(), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("שלב $step: ${titles[step - 1]}", color = TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
                }
                stepContent(step)
            }
        }
        return
    }

    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Text("הפעלה בטלפון עצמו", color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
        Text(
            "שלושה שלבים, בלי מחשב ובלי רוט. מתאים למכשירי מולטימדיה.",
            color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
        )
        titles.forEachIndexed { i, t ->
            val n = i + 1
            StepItem(n = n, title = t, current = step == n, done = step > n && n < 3,
                doneNote = doneNote(n), onSelect = { step = n }) { stepContent(n) }
        }
        TextLink("מדריך מלא: כל השלבים בפירוט ופתרון בעיות") { onOpenGuide() }
    }
}

// ======================================================================
// דרכים נוספות (מקופלות)
// ======================================================================

@Composable
internal fun OtherMethods(owner: DeviceOwnerManager, onMarkDone: () -> Unit, startOpen: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(startOpen) }

    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .border(1.dp, RoadLine, RoundedCornerShape(8.dp))
                .clickable { open = !open }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("דרכים נוספות: מהמחשב או ברוט", color = TextPrimary, fontSize = 15.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (open) "סגור" else "פתח", color = RoadGreen, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        if (!open) return@Column

        // ---- מהמחשב ----
        SubSection("מהמחשב, בכרום") {
            Instructions(
                "מדליקים ניפוי באגים (שלבים 1–2 למעלה).",
                "מחברים את הטלפון בכבל USB למחשב (או לטלפון אחר בכבל OTG).",
                "במחשב, בגוגל כרום, פותחים את הכתובת שלמטה ולוחצים \"התחבר לטלפון\" ואז \"הפעל ניהול\"."
            )
            Text(
                ACTIVATE_URL, color = RoadGreen, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                fontFamily = FontFamily.Monospace,
                style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr),
                modifier = Modifier.padding(vertical = 6.dp)
                    .border(1.dp, RoadGreen, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 6.dp)
            )
            Row {
                RoadOutlinedButton(onClick = { ActivationHelper.copy(ctx, "https://$ACTIVATE_URL") }) {
                    Text("העתק כתובת", fontSize = 13.sp)
                }
                Spacer(Modifier.width(8.dp))
                RoadOutlinedButton(onClick = { share(ctx, "https://$ACTIVATE_URL") }) { Text("שלח", fontSize = 13.sp) }
            }
            Hint("המסך הזה יזהה לבד כשההפעלה מהמחשב תצליח.")
        }

        // ---- ברוט ----
        val hasRoot = remember { RootUtil.isSuPresent() }
        var rootBusy by remember { mutableStateOf(false) }
        var rootMsg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
        SubSection("ברוט") {
            Text(
                if (hasRoot) "נמצא רוט בטלפון. לוחצים, ומאשרים את בקשת הרוט שעל המסך."
                else "לא נמצא רוט בטלפון הזה. אפשר לנסות בכל זאת.",
                color = TextMuted, fontSize = 14.sp
            )
            RoadButton(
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
                modifier = Modifier.padding(top = 8.dp)
            ) { Text(if (rootBusy) "ממתין לאישור רוט…" else "הפעל ברוט") }
            rootMsg?.let { (ok, m) ->
                Text(m, color = if (ok) NeonGreen else NeonRed, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

// ======================================================================
// המדריך המלא
// ======================================================================

@Composable
internal fun FullGuide(onClose: () -> Unit) {
    val dev = ActivationHelper.devOptionsCode()
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("מדריך הפעלה מלא", color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.weight(1f))
            RoadOutlinedButton(onClick = onClose) { Text("חזרה לשלבים", fontSize = 13.sp) }
        }

        GuideSection("לפני שמתחילים") {
            Bullet("האפליקציה \"נסיעה כשרה\" מותקנת (אם אתם קוראים את זה, היא מותקנת).")
            Bullet("אין בטלפון חשבונות. בודקים בהגדרות ← חשבונות (או \"משתמשים וחשבונות\"). אם יש חשבון גוגל או כל חשבון אחר, מסירים אותו. אחרי ההפעלה אפשר להחזיר.")
            Bullet("יש בטלפון משתמש אחד בלבד: בלי משתמש אורח, בלי \"תיקייה מאובטחת\" ובלי \"אפליקציות כפולות\".")
            Bullet("אף אפליקציית ניהול אחרת לא מנהלת את הטלפון.")
        }

        GuideSection("שלב 1: פותחים את אפשרויות המפתחים") {
            Bullet("בשלבים לוחצים \"העתק קוד ופתח אפשרויות מפתחים\". הקוד מועתק, ומסך אפשרויות המפתחים נפתח.")
            Bullet("כשמופיע חלון שמבקש קוד: לחיצה ארוכה בתוך השדה, בוחרים \"הדבק\", ולוחצים אישור.")
            Bullet("הקוד הוא 7890 ואחריו השעה בשתי ספרות, לפי שעון 24 שעות. לדוגמה, בשעה 14:30 הקוד הוא 789014. עכשיו הקוד הוא $dev.")
            Bullet("הקוד מתחלף בכל שעה עגולה. אם הוא לא מתקבל סמוך לשעה עגולה, חוזרים לאפליקציה ולוחצים שוב.")
            Bullet("אם בטלפון אין בכלל \"אפשרויות מפתחים\": הגדרות ← אודות הטלפון ← לוחצים 7 פעמים ברצף על \"מספר Build\" עד שמופיעה הודעה. אחר כך חוזרים לאפליקציה.")
            Bullet("אחרי שנכנסתם, חוזרים לאפליקציה בלחצן החזרה. השלבים יעברו לבד לשלב 2.")
        }

        GuideSection("שלב 2: מדליקים ניפוי באגים") {
            Bullet("לוחצים \"העתק קוד ופתח ניפוי באגים\". הקוד ${ActivationHelper.DEBUG_CODE} מועתק, ומסך אפשרויות המפתחים נפתח.")
            Bullet("מחפשים במסך את \"ניפוי באגים ב-USB\" (באנגלית: USB debugging) ומדליקים את המתג.")
            Bullet("כשמופיע חלון שמבקש קוד: לחיצה ארוכה, \"הדבק\", ואישור. אם מופיעה אחר כך הודעת אזהרה, לוחצים אישור.")
            Bullet("אם אין לכם את הקוד בזמן שאתם במסך ההגדרות: מושכים למטה את ההתראות מראש המסך. בהתראה \"קודי ההפעלה\" יש כפתור \"העתק קוד ניפוי באגים\".")
            Bullet("בשיאומי ורדמי יש גם מתג \"ניפוי באגים ב-USB (הגדרות אבטחה)\", ומדליקים גם אותו.")
            Bullet("חוזרים לאפליקציה. היא מזהה לבד שניפוי הבאגים דלוק, עוברת לשלב 3 ומתחילה את ההפעלה.")
        }

        GuideSection("שלב 3: מפעילים את הניהול") {
            Bullet("האפליקציה מדליקה חיבור ADB פנימי בטלפון ומפעילה דרכו את הניהול. זה לוקח כמה שניות.")
            Bullet("בפעם הראשונה מופיע חלון \"לאפשר ניפוי באגים?\". מסמנים \"אפשר תמיד\" ולוחצים אישור. יש 45 שניות לאשר.")
            Bullet("בסיום מופיע \"הניהול הופעל\", והאפליקציה עוברת להגדרת קוד מנהל.")
            Bullet("אם ההפעלה לא הצליחה, מתחת לכפתור מופיע משפט שמסביר מה לתקן. אחרי התיקון לוחצים שוב \"הפעל ניהול\".")
        }

        GuideSection("אחרי ההפעלה") {
            Bullet("בוחרים קוד מנהל. רק מי שיודע אותו יוכל לשנות הגדרות באפליקציה.")
            Bullet("החיבור הפנימי שנפתח בשלב 3 נסגר לבד. את \"ניפוי באגים ב-USB\" אפשר לכבות, או לחסום מאתר הניהול (\"אפשרויות מפתח\").")
            Bullet("אם הסרתם חשבון לפני ההפעלה, אפשר להחזיר אותו עכשיו.")
        }

        GuideSection("בעיות נפוצות") {
            Problem("\"יש בטלפון חשבון\"", "מסירים את כל החשבונות בהגדרות ← חשבונות, ולוחצים שוב \"הפעל ניהול\".")
            Problem("\"יש יותר ממשתמש אחד\"", "מסירים משתמש אורח, תיקייה מאובטחת ואפליקציות כפולות, ומנסים שוב.")
            Problem("\"כבר מנוהל על ידי אפליקציה אחרת\"", "מסירים את אפליקציית הניהול האחרת. אם הטלפון עבר הגדרה מנוהלת, נדרש איפוס להגדרות יצרן.")
            Problem("\"ניפוי הבאגים כבוי\"", "חוזרים לשלב 2 ומדליקים את המתג. אם הוא כבר דלוק, מכבים ומדליקים אותו שוב.")
            Problem("\"לא התקבל אישור לחלון\"", "החלון \"לאפשר ניפוי באגים?\" לא אושר בזמן. לוחצים שוב \"הפעל ניהול\" ומאשרים מיד. אם החלון לא נראה, מושכים את ההתראות למטה ובודקים.")
            Problem("\"הטלפון לא מאפשר להדליק את החיבור הפנימי\"", "בטלפון הזה צריך דרך אחרת: מהמחשב בכרום או ברוט (\"דרכים נוספות\" במסך השלבים).")
            Problem("הקוד לא מתקבל", "השעה התחלפה. חוזרים לאפליקציה ולוחצים שוב על הכפתור, והקוד מתעדכן לבד.")
        }

        Spacer(Modifier.height(8.dp))
        RoadOutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("חזרה לשלבים") }
    }
}

// ======================================================================
// רכיבים
// ======================================================================

@Composable
private fun StepItem(
    n: Int, title: String, current: Boolean, done: Boolean, doneNote: String,
    onSelect: () -> Unit, expand: Boolean = true, content: @Composable () -> Unit
) {
    val borderColor = if (current) RoadGreen else RoadLine
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp)
            .background(Color.White, RoundedCornerShape(10.dp))
            .border(if (current) 2.dp else 1.dp, borderColor, RoundedCornerShape(10.dp))
            .then(if (current) Modifier else Modifier.clickable { onSelect() })
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).background(
                    when { current -> RoadGreen; done -> RoadGreen; else -> RoadLine },
                    RoundedCornerShape(6.dp)
                ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (done) "✓" else n.toString(),
                    color = if (current || done) Color.White else TextMuted,
                    fontSize = 16.sp, fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    color = if (current || done) TextPrimary else TextMuted
                )
                if (done && doneNote.isNotEmpty()) Text(doneNote, color = NeonGreen, fontSize = 13.sp)
            }
        }
        if (current && expand) Column(Modifier.padding(top = 10.dp)) { content() }
    }
}

@Composable
private fun Instructions(vararg lines: String) {
    Column(Modifier.padding(bottom = 6.dp)) {
        lines.forEachIndexed { i, l ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Text("${i + 1}.", color = RoadGreen, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(22.dp))
                Text(l, color = TextPrimary, fontSize = 15.sp, lineHeight = 22.sp)
            }
        }
    }
}

@Composable
private fun CodeLine(label: String, code: String, isCopied: Boolean, onCopy: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, color = TextMuted, fontSize = 13.sp)
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp)
                .background(RoadBg, RoundedCornerShape(8.dp))
                .border(1.dp, RoadLine, RoundedCornerShape(8.dp))
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // הקוד נכתב משמאל לימין, אבל מוצמד לצד ימין של התיבה (כמו שאר הטקסט במסך)
            Text(
                code, color = RoadInk, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                style = androidx.compose.ui.text.TextStyle(
                    textDirection = TextDirection.Ltr,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Right
                ),
                modifier = Modifier.weight(1f).padding(end = 10.dp)
            )
            RoadOutlinedButton(onClick = onCopy) {
                Text(if (isCopied) "הועתק" else "העתק", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    RoadButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 52.dp)
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun TextLink(text: String, onClick: () -> Unit) {
    Text(
        text, color = RoadGreen, fontSize = 14.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 12.dp)
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, color = TextMuted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun Alert(text: String) {
    Text(
        text, color = RoadInk, fontSize = 14.sp, lineHeight = 20.sp,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            .background(Color(0xFFFFF4D1), RoundedCornerShape(6.dp))
            .padding(10.dp)
    )
}

@Composable
private fun StateLine(label: String, value: String, on: Boolean) {
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(if (on) NeonGreen else NeonRed, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text("$label: ", color = TextMuted, fontSize = 14.sp)
        Text(value, color = if (on) NeonGreen else NeonRed, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TechLog(lines: List<String>) {
    var open by remember { mutableStateOf(false) }
    Text(
        if (open) "הסתר פרטים טכניים" else "פרטים טכניים",
        color = TextMuted, fontSize = 13.sp,
        modifier = Modifier.clickable { open = !open }.padding(vertical = 8.dp)
    )
    if (open) {
        val sc = rememberScrollState()
        LaunchedEffect(lines.size) { sc.animateScrollTo(sc.maxValue) }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 200.dp)
                .background(RoadBg, RoundedCornerShape(6.dp)).padding(8.dp).verticalScroll(sc)
        ) {
            lines.forEach { Text(it, color = TextMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
        }
    }
}

@Composable
private fun SubSection(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp)
            .background(Color.White, RoundedCornerShape(10.dp))
            .border(1.dp, RoadLine, RoundedCornerShape(10.dp))
            .padding(12.dp)
    ) {
        Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 6.dp))
        content()
    }
}

@Composable
private fun GuideSection(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 10.dp)
            .background(Color.White, RoundedCornerShape(10.dp))
            .border(1.dp, RoadLine, RoundedCornerShape(10.dp))
            .padding(14.dp)
    ) {
        Text(title, color = RoadGreen, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(bottom = 6.dp))
        content()
    }
}

@Composable
private fun Bullet(text: String) {
    Row(Modifier.padding(vertical = 4.dp)) {
        Box(Modifier.padding(top = 8.dp).size(6.dp).background(RoadGreen, RoundedCornerShape(1.dp)))
        Spacer(Modifier.width(10.dp))
        Text(text, color = TextPrimary, fontSize = 15.sp, lineHeight = 22.sp)
    }
}

@Composable
private fun Problem(title: String, fix: String) {
    Column(Modifier.padding(vertical = 5.dp)) {
        Text(title, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(fix, color = TextMuted, fontSize = 14.sp, lineHeight = 21.sp)
    }
}

private fun share(ctx: Context, text: String) {
    runCatching {
        ctx.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "שליחת הכתובת"
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
