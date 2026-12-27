package com.kosherride.filter.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import com.kosherride.filter.ui.fullSpan
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.kosherride.filter.ui.RoadOutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.kosherride.filter.devadmin.DeviceOwnerManager
import com.kosherride.filter.diagnostics.Diagnostics
import com.kosherride.filter.icon.IconVisibility
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.model.CapabilityStatus
import com.kosherride.filter.root.RootUtil
import com.kosherride.filter.ui.KCard
import com.kosherride.filter.ui.KeyValueRow
import com.kosherride.filter.ui.StatusChip
import com.kosherride.filter.ui.theme.NeonAmber
import com.kosherride.filter.ui.theme.NeonCyan
import com.kosherride.filter.ui.theme.NeonGreen
import com.kosherride.filter.ui.theme.NeonRed
import androidx.compose.ui.graphics.Color
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary

private val TABS = listOf("לוח בקרה", "אפליקציות", "חומת אש", "סינון", "אבחון", "הגבלות", "יומן")

@Composable
fun HomeScreen(initialTab: Int = 0) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // אתחול חד-פעמי של רשימת האפליקציות ה"ידועות" — לזיהוי חדשות בהמשך.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // בלי ניהול לא קובעים את הרשימה: מה שיותקן עד ההפעלה היה נחשב אחר כך "חדש" ונחסם
            if (!DeviceOwnerManager(ctx).isDeviceOwner()) return@withContext
            val store = com.kosherride.filter.apps.AppPolicyStore(ctx)
            store.seedKnownIfEmpty(com.kosherride.filter.apps.AppRepository(ctx).allPackageNames())
        }
    }
    // שינוי שנעשה כאן מדווח לאתר תוך כמה שניות, ולא רק בדיווח של כל 5 דקות
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val app = ctx.applicationContext
        suspend fun state() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.kosherride.filter.sync.PolicyMapper.toJson(app).toString().hashCode() }.getOrNull()
        }
        var last = state()
        while (true) {
            kotlinx.coroutines.delay(5000)
            val now = state()
            if (now != null && now != last) { last = now; runCatching { com.kosherride.filter.sync.SyncScheduler.now(app) } }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { runCatching { com.kosherride.filter.sync.SyncScheduler.now(ctx.applicationContext) } }
    }
    var tab by remember { mutableIntStateOf(initialTab) }

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        // מסך רחב לרוחב (מולטימדיה): תפריט צד וכרטיסים בשני טורים. טלפון לאורך: לשוניות למעלה וטור אחד.
        val wide = maxWidth >= 640.dp && maxWidth > maxHeight
        // רקע אפור בהיר וכרטיסים לבנים, כמו באתר
        Column(Modifier.fillMaxSize().background(com.kosherride.filter.ui.theme.RoadBg)) {
            // כותרת: פס ירוק עם הלוגו ומספר המכשיר בלוחית רישוי, וקו הפרדה צהוב
            com.kosherride.filter.ui.RoadHeader {
                com.kosherride.filter.ui.rememberDeviceNumber()?.let { com.kosherride.filter.ui.LicensePlate(it) }
            }
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    SideRail(tab) { tab = it }
                    TabContent(tab, wide = true, Modifier.weight(1f))
                }
            } else {
                TopTabs(tab) { tab = it }
                TabContent(tab, wide = false, Modifier.fillMaxSize())
            }
        }
    }
}

/** לשוניות למעלה (טלפון לאורך). */
@Composable
private fun TopTabs(tab: Int, onSelect: (Int) -> Unit) {
    ScrollableTabRow(
        selectedTabIndex = tab,
        edgePadding = 6.dp,
        containerColor = com.kosherride.filter.ui.theme.RoadInk,
        contentColor = com.kosherride.filter.ui.theme.RoadYellow,
        indicator = {},
        divider = {}
    ) {
        TABS.forEachIndexed { i, title ->
            Tab(
                selected = tab == i, onClick = { onSelect(i) },
                modifier = Modifier.padding(vertical = 4.dp, horizontal = 1.dp)
                    .background(
                        if (tab == i) Color(0xFF2A2D2B) else Color.Transparent,
                        androidx.compose.foundation.shape.RoundedCornerShape(7.dp)
                    ),
                selectedContentColor = com.kosherride.filter.ui.theme.RoadYellow,
                unselectedContentColor = Color(0xFFC9CEC8),
                text = { Text(title, fontSize = 14.sp, fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal) }
            )
        }
    }
}

/** תפריט צד (מסך רחב). בימין לשמאל הוא מופיע בצד ימין. */
@Composable
private fun SideRail(tab: Int, onSelect: (Int) -> Unit) {
    Column(
        Modifier.width(150.dp).fillMaxHeight()
            .background(com.kosherride.filter.ui.theme.RoadInk)
            .verticalScroll(rememberScrollState())
            .padding(8.dp)
    ) {
        TABS.forEachIndexed { i, title ->
            val sel = tab == i
            Text(
                title,
                color = if (sel) com.kosherride.filter.ui.theme.RoadYellow else Color(0xFFC9CEC8),
                fontSize = 16.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    .background(if (sel) Color(0xFF2A2D2B) else Color.Transparent,
                        androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .clickable { onSelect(i) }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            )
        }
    }
}

@Composable
private fun TabContent(tab: Int, wide: Boolean, modifier: Modifier) {
    // לשונית האפליקציות מנהלת גלילה בעצמה (LazyColumn); השאר בגלילה רגילה.
    if (tab == 1) {
        Column(
            modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                .then(if (wide) Modifier else Modifier.widthIn(max = 720.dp))
        ) { AppsScreen() }
        return
    }
    Column(
        modifier.verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        val body: @Composable () -> Unit = {
            when (tab) {
                0 -> DashboardTab(wide)
                2 -> FirewallTab()
                3 -> FilteringTab()
                4 -> DiagnosticsTab()
                5 -> RestrictionsTab()
                else -> LogTab()
            }
        }
        // ביומן שורות ארוכות, ולכן טור אחד גם במסך רחב
        if (wide && tab != 6) com.kosherride.filter.ui.MasonryColumns(Modifier.fillMaxWidth()) { body() }
        else Column(Modifier.fillMaxWidth().then(if (wide) Modifier else Modifier.widthIn(max = 720.dp))) { body() }
    }
}

@Composable
private fun DashboardTab(wide: Boolean = false) {
    val ctx = LocalContext.current
    val owner = remember { DeviceOwnerManager(ctx) }
    val diag = remember { Diagnostics(ctx) }
    var refresh by remember { mutableStateOf(0) }
    val isDO = remember(refresh) { owner.isDeviceOwner() }
    val info = remember(refresh) { diag.deviceInfo() }

    // ניהול לא מופעל: אשף ההפעלה הוא הדבר הראשון בלוח הבקרה, על כל הרוחב
    val activation: @Composable () -> Unit = {
        KCard("הפעלת ניהול המכשיר", modifier = if (wide) Modifier.fullSpan() else Modifier) {
            ActivationPanel(onActivated = { refresh++; com.kosherride.filter.sync.SyncScheduler.now(ctx) })
        }
    }
    if (!isDO) activation()

    com.kosherride.filter.ui.ProtectionOffCard { refresh++ }

    ServerCard(refreshKey = refresh, onChanged = { refresh++ })

    WatermarkCard()

    KCard("מצב הגנה") {
        Text(
            if (isDO) "המכשיר מנוהל, וההגבלות פעילות."
            else "ניהול המכשיר לא מופעל, ולכן רוב ההגבלות לא יחולו. מפעילים אותו בכרטיס \"הפעלת ניהול המכשיר\".",
            color = if (isDO) NeonGreen else NeonAmber, fontSize = 15.sp, fontWeight = FontWeight.Medium
        )
    }

    KCard("פרטי מכשיר") { info.forEach { (k, v) -> KeyValueRow(k, v) } }

    ChangePinCard()

    ReleaseCard(onDone = { refresh++ })

}

@Composable
private fun DiagnosticsTab() {
    val ctx = LocalContext.current
    val diag = remember { Diagnostics(ctx) }
    var refresh by remember { mutableStateOf(0) }
    val reports = remember(refresh) { diag.run() }
    val iconHidden = remember(refresh) { IconVisibility.isHidden(ctx) }

    KCard("אבחון") {
        Text(
            "המצב בפועל של רכיבי ההגנה, כפי שהמערכת מדווחת. אותו מידע מוצג גם באתר הניהול.",
            color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)
        )
        reports.forEach { rep ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text(rep.title, color = TextPrimary, fontSize = 14.sp)
                    if (rep.detail.isNotBlank()) Text(rep.detail, color = TextMuted, fontSize = 12.sp)
                }
                StatusChip(rep.status)
            }
        }
        RoadOutlinedButton(onClick = { refresh++ }, modifier = Modifier.padding(top = 8.dp)) { Text("רענון") }
    }

    KCard("אייקון האפליקציה") {
        KeyValueRow("מצב", if (iconHidden) "מוסתר" else "מוצג")
        Text(
            "הסתרה והצגה של האייקון נעשות מאתר הניהול. כשהאייקון מוסתר נכנסים לאפליקציה בחייגן: *#*#5374#*#*",
            color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)
        )
    }
}

/** הגנת איפוס (FRP): אחרי איפוס, רק חשבון Google של המנהל יכול להפעיל את המכשיר. */
@Composable
private fun FrpCard() {
    val ctx = LocalContext.current
    val fm = com.kosherride.filter.devadmin.FrpManager
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(fm.enabled(ctx)) }
    var email by remember { mutableStateOf(fm.accounts(ctx).joinToString(", ")) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val gms = remember { fm.hasGms(ctx) }
    val deviceAccounts = remember { fm.googleAccounts(ctx) }

    // שמירה רצה ברקע (ההמרה מייל→מזהה פונה ל-Google)
    fun save(enable: Boolean) {
        busy = true; msg = "שומר…"
        scope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                fm.set(ctx, enable, email.split(","))
            }
            on = fm.enabled(ctx); msg = r.message; busy = false
        }
    }

    KCard("הגנת איפוס (FRP)") {
        Text(
            "אחרי איפוס להגדרות יצרן, גם דרך Recovery, המכשיר יבקש את חשבון Google שלך. " +
                "בלי החשבון אי אפשר להשתמש במכשיר, כך שאיפוס לא עוקף את הסינון.",
            color = TextMuted, fontSize = 12.sp
        )
        if (!gms) Text(
            "במכשיר הזה אין שירותי Google, ולכן הגנת איפוס לא נתמכת. במקומה מדליקים בהגבלות את \"איפוס להגדרות יצרן\".",
            color = NeonAmber, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("הגנת איפוס", color = TextPrimary, fontSize = 14.sp)
            androidx.compose.material3.Switch(
                checked = on, enabled = gms && !busy,
                onCheckedChange = { save(it) }
            )
        }
        com.kosherride.filter.ui.RoadTextField(
            value = email, onValueChange = { email = it },
            label = { Text("כתובת חשבון Google (Gmail)") },
            placeholder = { Text("name@gmail.com") },
            singleLine = true, enabled = gms && !busy, modifier = Modifier.fillMaxWidth()
        )
        // בחירה מהירה מהחשבונות שמחוברים במכשיר
        if (deviceAccounts.isNotEmpty()) {
            Text("חשבונות במכשיר (לוחצים כדי לבחור):", color = TextMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            deviceAccounts.forEach { acc ->
                RoadOutlinedButton(onClick = { email = acc }, modifier = Modifier.padding(top = 2.dp)) {
                    Text(acc, fontSize = 12.sp)
                }
            }
        } else if (gms) {
            Text(
                "לא נמצאו חשבונות Google במכשיר. מוסיפים חשבון בהגדרות ← חשבונות ← הוספת חשבון Google.",
                color = NeonAmber, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)
            )
        }
        RoadOutlinedButton(
            // שומר את החשבון בלי לשנות את מצב המתג — ההפעלה עצמה רק במתג
            enabled = gms && !busy, onClick = { save(on) },
            modifier = Modifier.padding(top = 6.dp)
        ) { Text("שמירת החשבון") }
        msg?.let { Text(it, color = NeonAmber, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
    }
}

/** החלפת קוד המנהל. */
@Composable
private fun ChangePinCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pm = remember { com.kosherride.filter.security.PinManager(ctx) }
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    KCard("קוד מנהל") {
        Text("החלפת הקוד שמקלידים בכניסה. אם שוכחים אותו, אפשר להחליף אותו מאתר הניהול.", color = TextMuted, fontSize = 12.sp)
        listOf(pin to "קוד חדש", again to "הקלדה חוזרת של הקוד").forEachIndexed { i, (v, label) ->
            com.kosherride.filter.ui.RoadTextField(
                value = v, onValueChange = { t -> t.filter { c -> c.isDigit() }.take(16).let { if (i == 0) pin = it else again = it } },
                label = { Text(label) }, singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
        }
        RoadOutlinedButton(enabled = !busy, modifier = Modifier.padding(top = 6.dp), onClick = {
            val min = com.kosherride.filter.security.PinManager.MIN_PIN_LEN
            when {
                pin.length < min -> msg = "הקוד צריך להיות באורך $min ספרות לפחות."
                pin != again -> msg = "שני הקודים לא זהים."
                else -> {
                    busy = true
                    scope.launch {
                        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { pm.setPin(pin) }
                        busy = false; pin = ""; again = ""
                        msg = if (ok) "הקוד הוחלף." else "שמירת הקוד נכשלה."
                    }
                }
            }
        }) { Text("החלפת הקוד") }
        msg?.let { Text(it, color = NeonAmber, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
    }
}

/** הסרת ניהול: מחזיר את המכשיר למצב רגיל ומסיר את Device Owner. */
@Composable
private fun ReleaseCard(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val isDO = remember { DeviceOwnerManager(ctx).isDeviceOwner() }
    var ask by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    if (!isDO && result == null) return

    KCard("הסרת ניהול") {
        Text(
            "מבטל את כל ההגבלות, החסימות, חומת האש וסמל הכשרות, מחזיר אפליקציות מוסתרות, " +
                "ומסיר את האפליקציה מניהול המכשיר. אחרי זה אפשר להסיר אותה כמו כל אפליקציה.",
            color = TextMuted, fontSize = 12.sp
        )
        com.kosherride.filter.ui.RoadButton(
            onClick = { ask = true },
            enabled = isDO,
            color = NeonRed,
            modifier = Modifier.padding(top = 8.dp)
        ) { Text("הסרת הניהול והחזרת המכשיר למצב רגיל") }
        result?.let { Text(it, color = NeonAmber, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
    }

    if (ask) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("להסיר את הניהול?") },
            text = { Text("כל ההגבלות יבוטלו והמכשיר יחזור למצב רגיל. כדי לנהל אותו שוב, צריך להפעיל מחדש את ניהול המכשיר.") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    ask = false
                    result = "מסיר ניהול…"
                    // עובר על כל החבילות במכשיר — ברקע, כדי שהמסך לא ייתקע (ANR)
                    scope.launch {
                        result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.kosherride.filter.devadmin.ReleaseManager.release(ctx).message
                        }
                        onDone()
                    }
                }) { Text("כן, הסר ניהול", color = NeonRed) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { ask = false }) { Text("ביטול") }
            }
        )
    }
}

/** סמל כשרות קבוע במרכז המסך. */
@Composable
private fun WatermarkCard() {
    val ctx = LocalContext.current
    val wc = com.kosherride.filter.watermark.WatermarkController
    var refresh by remember { mutableStateOf(0) }
    val on = remember(refresh) { wc.enabled(ctx) }
    // ההרשאה ניתנת במסך ההגדרות — בודקים שוב כשחוזרים לאפליקציה
    var perm by remember { mutableStateOf(wc.hasPermission(ctx)) }
    androidx.compose.runtime.LaunchedEffect(on) {
        while (on && !perm) {
            kotlinx.coroutines.delay(1500)
            perm = wc.hasPermission(ctx)
            if (perm) wc.sync(ctx)
        }
    }

    KCard("סמל כשרות על המסך") {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("הצג סמל קבוע על המסך", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when { !on -> "כבוי"; perm -> "מוצג"; else -> "ממתין להרשאה" },
                    color = when { !on -> TextMuted; perm -> NeonGreen; else -> NeonAmber }, fontSize = 12.sp
                )
            }
            androidx.compose.material3.Switch(
                checked = on,
                onCheckedChange = { wc.setEnabled(ctx, it); refresh++ }
            )
        }
        Text(
            "סמל מגן שקוף למחצה עם הכיתוב \"נסיעה כשרה\". הוא לא חוסם לחיצות ולא מפריע לשימוש.",
            color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
        )
        // מיקום הסמל
        var pos by remember { mutableStateOf(wc.position(ctx)) }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("מיקום:", color = TextPrimary, fontSize = 13.sp)
            Spacer(Modifier.width(8.dp))
            com.kosherride.filter.ui.RoadChip("במרכז, גדול", pos == "center") { wc.setPosition(ctx, "center"); pos = "center" }
            Spacer(Modifier.width(6.dp))
            com.kosherride.filter.ui.RoadChip("בפינה למטה, קטן", pos == "left") { wc.setPosition(ctx, "left"); pos = "left" }
        }
        if (on && !perm) {
            Text(
                "צריך לאשר פעם אחת את ההרשאה \"הצגה מעל אפליקציות אחרות\".",
                color = NeonAmber, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
            )
            Row(Modifier.padding(top = 4.dp)) {
                RoadOutlinedButton(onClick = { runCatching { ctx.startActivity(wc.permissionIntent(ctx)) } }) { Text("פתיחת ההרשאה") }
                if (RootUtil.isSuPresent()) {
                    Spacer(Modifier.width(8.dp))
                    RoadOutlinedButton(onClick = {
                        if (wc.grantViaRoot(ctx)) { perm = wc.hasPermission(ctx); wc.sync(ctx) }
                    }) { Text("אישור ברוט") }
                }
            }
        }
    }
}

@Composable
private fun ServerCard(refreshKey: Int, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { com.kosherride.filter.security.Prefs(ctx) }
    val owner = remember { DeviceOwnerManager(ctx) }
    val scope = rememberCoroutineScope()
    val num = com.kosherride.filter.ui.rememberDeviceNumber()
    val isDO = remember(refreshKey) { owner.isDeviceOwner() }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    KCard("מספר מכשיר ושליטה מרחוק") {
        when {
            num != null -> {
                Text(num, color = NeonCyan, fontSize = 48.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    "זה מספר המכשיר באתר הניהול. כדי לשנות הגדרות מרחוק, נכנסים באתר למכשיר לפי המספר הזה.",
                    color = TextMuted, fontSize = 12.sp
                )
            }
            !isDO -> Text(
                "המספר יינתן לבד מיד אחרי הפעלת ניהול המכשיר.",
                color = NeonAmber, fontSize = 13.sp
            )
            else -> {
                val online = remember(refreshKey, msg) {
                    val cm = ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                    cm.getNetworkCapabilities(cm.activeNetwork)
                        ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                }
                if (online) {
                    Text("מתחבר לשרת ומקבל מספר מכשיר…", color = NeonAmber, fontSize = 13.sp)
                    Text("השרת יכול לקחת עד דקה להתעורר.", color = TextMuted, fontSize = 12.sp)
                } else {
                    Text("ממתין לחיבור לאינטרנט", color = NeonAmber, fontSize = 13.sp)
                    Text("אין צורך לעשות דבר. בפעם הראשונה שיהיה אינטרנט, המכשיר יקבל מספר לבד.", color = TextMuted, fontSize = 12.sp)
                }
                RoadOutlinedButton(
                    onClick = { com.kosherride.filter.sync.SyncScheduler.now(ctx); msg = "מנסה שוב…" },
                    modifier = Modifier.padding(top = 6.dp)
                ) { Text("נסה שוב") }
            }
        }
        if (num != null) {
            val lastSync = if (prefs.lastSyncAt > 0)
                // תאריך כשזה לא היום: שעה לבדה נראית כמו סנכרון מלפני רגע
                java.text.SimpleDateFormat(if (android.text.format.DateUtils.isToday(prefs.lastSyncAt)) "HH:mm" else "dd/MM HH:mm", java.util.Locale.US)
                    .format(java.util.Date(prefs.lastSyncAt))
            else "—"
            KeyValueRow("סנכרון אחרון", lastSync)
            Row(Modifier.padding(top = 6.dp)) {
                RoadOutlinedButton(enabled = !busy, onClick = {
                    busy = true; msg = "מסנכרן..."
                    scope.launch {
                        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            // אותה נעילה של הסנכרון ברקע — שני סנכרונים לא רצים יחד
                            synchronized(com.kosherride.filter.sync.SyncWorker.SYNC_LOCK) {
                                com.kosherride.filter.sync.SyncClient(ctx).sync()
                            }
                        }
                        msg = if (ok) "הסנכרון הושלם" else "הסנכרון נכשל. בודקים חיבור לאינטרנט ומנסים שוב."; busy = false; onChanged()
                    }
                }) { Text("סנכרן עכשיו") }
                Spacer(Modifier.width(8.dp))
                RoadOutlinedButton(enabled = !busy, onClick = {
                    busy = true; msg = "שולח..."
                    scope.launch {
                        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            synchronized(com.kosherride.filter.sync.SyncWorker.SYNC_LOCK) {
                                com.kosherride.filter.sync.SyncClient(ctx).pushLocal()
                            }
                        }
                        msg = if (ok) "האתר עודכן לפי ההגדרות במכשיר" else "העדכון נכשל. בודקים חיבור לאינטרנט ומנסים שוב."; busy = false
                    }
                }) { Text("עדכון האתר מהמכשיר") }
            }
            Text(
                "שינויים שעושים כאן מדווחים לאתר לבד. \"עדכון האתר מהמכשיר\" שולח אותם עכשיו, אחרי שמושכים מהאתר את מה שממתין שם.",
                color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
            )
        }
        msg?.let { Text(it, color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
    }
}

@Composable
private fun FirewallTab() {
    val ctx = LocalContext.current
    val fw = remember { com.kosherride.filter.firewall.FirewallController(ctx) }
    var refresh by remember { mutableStateOf(0) }
    val running = com.kosherride.filter.ui.rememberFirewallRunning()
    val blockAll = remember(refresh, running) { fw.isWholeDeviceCut() }
    val cut = com.kosherride.filter.ui.rememberWholeDeviceCut { refresh++ }
    val counts = remember(refresh) { fw.counts() }
    val locked = remember(refresh, running) { fw.isLocked() }

    val ensureFw = com.kosherride.filter.ui.rememberEnsureFirewall { refresh++ }
    val turnOn = com.kosherride.filter.ui.rememberTurnOnFirewall { refresh++ }
    // כיבוי שמפסיק חסימות פעילות: קודם מראים מה יפסיק לפעול
    var askOff by remember { mutableStateOf(false) }
    if (askOff) com.kosherride.filter.ui.ConfirmStops(
        "לכבות את חומת האש?", remember { com.kosherride.filter.firewall.FirewallNeeds.list(ctx, pending = true) }.map { it.text },
        "כיבוי", { askOff = false }) { fw.disable(); refresh++ }

    KCard("חומת אש") {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("הגנת רשת", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        !running -> "כבויה"
                        locked -> "פעילה ונעולה. אי אפשר לנתק או להחליף אותה מהגדרות המכשיר."
                        else -> "פעילה, אבל לא נעולה"
                    },
                    color = when { !running -> TextMuted; locked -> NeonGreen; else -> NeonAmber }, fontSize = 12.sp
                )
            }
            androidx.compose.material3.Switch(
                checked = running,
                onCheckedChange = { on ->
                    if (on) turnOn()
                    else if (com.kosherride.filter.firewall.FirewallNeeds.list(ctx, pending = true).isNotEmpty()) askOff = true
                    else { fw.disable(); refresh++ }
                }
            )
        }
        Text(
            "נדלקת וננעלת לבד כשחוסמים אפליקציה, אתר, פרסומות או דפדפן פנימי. אין צורך להדליק אותה מראש.",
            color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
        )
    }

    KCard("מצב פעולה") {
        val filter = remember(refresh, running) { fw.filterMode() }
        Text(if (filter) "סינון אתרים" else "חסימה לפי אפליקציה", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(
            if (filter) "מסנן אתרים, פרסומות, גוגל מפות ודפדפן פנימי. אפליקציה חסומה לא מקבלת כתובות של אתרים, " +
                "אבל אם היא מתחברת ישירות לכתובת מספרית היא עדיין יכולה לגלוש."
            else "אפליקציה חסומה מנותקת לגמרי מהאינטרנט. אין כרגע סינון אתרים, פרסומות או מפות.",
            color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)
        )
        Text(
            "המצב נבחר לבד: \"סינון אתרים\" כשמוגדר משהו לסנן, ואחרת \"חסימה לפי אפליקציה\".",
            color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
        )
        if (filter && android.os.Build.VERSION.SDK_INT >= 29) {
            val prefs = remember { com.kosherride.filter.security.Prefs(ctx) }
            var strict by remember { mutableStateOf(prefs.strictApps) }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("ניתוק מלא של אפליקציות חסומות (ניסיוני)", color = TextPrimary, fontSize = 14.sp)
                    Text("חוסם אותן גם בזמן סינון אתרים. אחרי ההדלקה בודקים שאפליקציות מורשות ממשיכות לגלוש.",
                        color = TextMuted, fontSize = 12.sp)
                }
                androidx.compose.material3.Switch(checked = strict, onCheckedChange = { fw.setStrictApps(it); strict = it; refresh++ })
            }
        }
    }

    KCard("ברירת מחדל לאפליקציות") {
        val store = remember { com.kosherride.filter.apps.AppPolicyStore(ctx) }
        var defAllow by remember { mutableStateOf(store.defaultAllow) }
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (defAllow) "הכול מותר, חוץ ממה שחסמתי" else "הכול חסום, חוץ ממה שאישרתי",
                    color = TextPrimary, fontSize = 14.sp
                )
                Text(
                    if (defAllow) "חוסמים אפליקציה בלשונית \"אפליקציות\". אפליקציה חדשה חסומה עד שמאשרים אותה."
                    else "גולשות רק אפליקציות שהודלק להן \"אינטרנט\" בלשונית \"אפליקציות\".",
                    color = TextMuted, fontSize = 12.sp
                )
            }
            androidx.compose.material3.Switch(
                checked = defAllow,
                onCheckedChange = {
                    store.defaultAllow = it; defAllow = it
                    fw.rebuild(); if (!it) ensureFw() else fw.ensureMode(); refresh++
                }
            )
        }
    }

    KCard("חסימת אינטרנט לכל המכשיר") {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("ניתוק האינטרנט לכל האפליקציות", color = TextPrimary, fontSize = 14.sp)
                Text("האפליקציה הזו נשארת מחוברת לאתר הניהול. כשמכבים, החסימות האחרות חוזרות לפעול.", color = TextMuted, fontSize = 12.sp)
            }
            androidx.compose.material3.Switch(
                checked = blockAll,
                onCheckedChange = { on -> cut(on) }
            )
        }
    }

    KCard("סיכום") {
        KeyValueRow("מורשות לאינטרנט", counts.allowed.toString())
        KeyValueRow("חסומות", counts.blocked.toString())
        Text(
            "אנדרואיד מריץ VPN אחד בכל רגע, ולכן אפליקציית VPN אחרת לא תפעל כשחומת האש דלוקה.",
            color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
        )
        RoadOutlinedButton(onClick = { refresh++ }, modifier = Modifier.padding(top = 6.dp)) { Text("רענון") }
    }
}

@Composable
private fun FilteringTab() {
    val ctx = LocalContext.current
    val store = remember { com.kosherride.filter.filter.DomainStore(ctx) }
    var refresh by remember { mutableStateOf(0) }
    val mode = remember(refresh) { store.listMode }
    val fw = remember { com.kosherride.filter.firewall.FirewallController(ctx) }
    val ensureFw = com.kosherride.filter.ui.rememberEnsureFirewall { refresh++ }

    KCard("מצב סינון") {
        Text(
            "חומת האש נדלקת וננעלת לבד כשיש מה לסנן.",
            color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp)
        )
        Row {
            com.kosherride.filter.ui.RoadChip("הכול פתוח חוץ מהחסומים", mode == com.kosherride.filter.filter.DomainStore.ListMode.BLOCK) {
                store.listMode = com.kosherride.filter.filter.DomainStore.ListMode.BLOCK; fw.ensureMode(); refresh++
            }
            Spacer(Modifier.width(6.dp))
            com.kosherride.filter.ui.RoadChip("הכול חסום חוץ מהמותרים", mode == com.kosherride.filter.filter.DomainStore.ListMode.ALLOW) {
                store.listMode = com.kosherride.filter.filter.DomainStore.ListMode.ALLOW; ensureFw(); refresh++
            }
        }
        com.kosherride.filter.ui.FirewallOffNotice(filterOnly = true) { refresh++ }
    }

    AdBlockCard()
    MapsFilterCard()

    DomainEditor(
        title = "אתרים חסומים",
        items = remember(refresh) { store.blocked().toList() },
        onAdd = { store.addBlocked(it); ensureFw(); refresh++ },
        onRemove = { store.removeBlocked(it); fw.ensureMode(); refresh++ }
    )
    DomainEditor(
        title = "אתרים מותרים",
        items = remember(refresh) { store.allowed().toList() },
        onAdd = { store.addAllowed(it); refresh++ },
        onRemove = { store.removeAllowed(it); refresh++ }
    )

    KCard {
        Text(
            "סינון האתרים לא תופס אפליקציה שמתחברת ישירות לכתובת מספרית. כשסינון האתרים פועל, גם אפליקציה חסומה כזו יכולה לגלוש. " +
                "כדי לנתק אותה לגמרי מדליקים בלשונית \"חומת אש\" את \"ניתוק מלא של אפליקציות חסומות\", או משעים אותה.",
            color = TextMuted, fontSize = 12.sp
        )
    }
}

/** חסימת פרסומות בתוך אפליקציות (דרך מנוע ה-DNS). */
@Composable
private fun AdBlockCard() {
    val ctx = LocalContext.current
    val ads = remember { com.kosherride.filter.filter.AdBlocker(ctx) }
    val fw = remember { com.kosherride.filter.firewall.FirewallController(ctx) }
    var refresh by remember { mutableStateOf(0) }
    val on = remember(refresh) { ads.enabled }
    val ensureFw = com.kosherride.filter.ui.rememberEnsureFirewall { refresh++ }
    val running = com.kosherride.filter.ui.rememberFirewallRunning()
    val ready = running && remember(refresh, running) { fw.filterMode() }

    KCard("חסימת פרסומות") {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("חסימת פרסומות בתוך אפליקציות", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        !on -> "כבוי"
                        ready -> "פעיל: ${com.kosherride.filter.filter.AdBlocker.BUILTIN.size} שרתי פרסום חסומים"
                        else -> "מופעל, אבל עוד לא פועל"
                    },
                    color = when { !on -> TextMuted; ready -> NeonGreen; else -> NeonAmber }, fontSize = 12.sp
                )
            }
            androidx.compose.material3.Switch(
                checked = on,
                onCheckedChange = {
                    ads.enabled = it
                    if (it) ensureFw() else fw.ensureMode()
                    EventLog.info(ctx, "Ads", if (it) "חסימת פרסומות הופעלה" else "חסימת פרסומות כובתה")
                    refresh++
                }
            )
        }
        Text(
            "חל על כל האפליקציות. מקום הפרסומת יכול להישאר ריק. אם אפליקציה מפסיקה לעבוד, " +
                "מוסיפים את הכתובת שלה ל\"אתרים מותרים\". פרסומות בתוך סרטונים לא נחסמות.",
            color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
        )
        if (on) com.kosherride.filter.ui.FirewallOffNotice(filterOnly = true) { refresh++ }
    }
}

@Composable
private fun MapsFilterCard() {
    val ctx = LocalContext.current
    val maps = remember { com.kosherride.filter.filter.MapsFilter(ctx) }
    val fw = remember { com.kosherride.filter.firewall.FirewallController(ctx) }
    var refresh by remember { mutableStateOf(0) }
    val on = remember(refresh) { maps.enabled }
    val ensureFw = com.kosherride.filter.ui.rememberEnsureFirewall { refresh++ }
    val running = com.kosherride.filter.ui.rememberFirewallRunning()
    val ready = running && remember(refresh, running) { fw.filterMode() }
    val installed = remember {
        com.kosherride.filter.filter.MapsFilter.PACKAGES.any {
            runCatching { ctx.packageManager.getApplicationInfo(it, 0) }.isSuccess
        }
    }

    KCard("סינון גוגל מפות") {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("חסימת תמונות וסרטונים", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        !on -> "כבוי"
                        ready -> "פעיל: תמונות, סרטונים ו-Street View חסומים"
                        else -> "מופעל, אבל עוד לא פועל"
                    },
                    color = when { !on -> TextMuted; ready -> NeonGreen; else -> NeonAmber }, fontSize = 12.sp
                )
            }
            androidx.compose.material3.Switch(
                checked = on,
                onCheckedChange = {
                    maps.enabled = it
                    if (it) ensureFw() else fw.ensureMode()
                    EventLog.info(ctx, "Maps", if (it) "סינון גוגל מפות הופעל" else "סינון גוגל מפות כובה")
                    refresh++
                }
            )
        }
        Text(
            "המפה, החיפוש והניווט ממשיכים לעבוד. " +
                (if (android.os.Build.VERSION.SDK_INT >= 29) "חל על גוגל מפות בלבד."
                 else "באנדרואיד מתחת ל-10 החסימה חלה על כל המכשיר (גם תמונות Google באפליקציות אחרות)."),
            color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
        )
        if (!installed) Text("גוגל מפות לא מותקנת במכשיר.", color = NeonAmber, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        if (on) com.kosherride.filter.ui.FirewallOffNotice(filterOnly = true) { refresh++ }
        if (on) Text(
            "אחרי ההפעלה: עוצרים את גוגל מפות ומנקים את המטמון שלה, כדי שתמונות שכבר נשמרו לא יוצגו.",
            color = TextMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
        )
    }

    DomainEditor(
        title = "גוגל מפות: כתובות נוספות לחסימה",
        items = remember(refresh) { maps.extra().toList() },
        onAdd = { maps.addExtra(it); refresh++ },
        onRemove = { maps.removeExtra(it); refresh++ }
    )
}

@Composable
private fun DomainEditor(title: String, items: List<String>, onAdd: (String) -> Unit, onRemove: (String) -> Unit) {
    var input by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    KCard(title) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            com.kosherride.filter.ui.RoadTextField(
                value = input, onValueChange = { input = it },
                label = { Text("כתובת, למשל example.com") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            RoadOutlinedButton(onClick = {
                val d = com.kosherride.filter.filter.DomainStore.cleanInput(input)
                bad = d.isEmpty()
                if (!bad) { onAdd(d); input = "" }
            }) { Text("הוספה") }
        }
        if (bad) Text("זו לא כתובת תקינה. כותבים למשל example.com", color = NeonAmber, fontSize = 12.sp)
        if (items.isEmpty()) {
            Text("הרשימה ריקה.", color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        } else {
            items.forEach { d ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(d, color = TextPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    RoadOutlinedButton(onClick = { onRemove(d) }) { Text("הסרה") }
                }
            }
        }
    }
}

@Composable
private fun RestrictionsTab() {
    val ctx = LocalContext.current
    val mgr = remember { com.kosherride.filter.restrictions.RestrictionsManager(ctx) }
    var refresh by remember { mutableStateOf(0) }
    val isDO = remember(refresh) { mgr.isDeviceOwner() }
    val groups = remember { com.kosherride.filter.restrictions.RestrictionsManager.all().groupBy { it.group } }

    val msgs = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    val fwOn = com.kosherride.filter.ui.rememberFirewallRunning()
    var askUnlock by remember { mutableStateOf<String?>(null) }
    KCard {
        Text(
            if (isDO) "מתג דלוק = הפעולה חסומה במכשיר."
            else "ההגבלות פועלות רק כשניהול המכשיר מופעל (בלשונית \"לוח בקרה\"). עד אז המתגים נעולים.",
            color = if (isDO) TextMuted else NeonAmber, fontSize = 13.sp
        )
    }

    askUnlock?.let { id ->
        com.kosherride.filter.ui.ConfirmStops(
            "לבטל את הנעילה של חומת האש?", listOf("בלי ההגבלה הזו אפשר לנתק או לעקוף את הסינון מהגדרות המכשיר."),
            "ביטול הנעילה", { askUnlock = null }, intro = null
        ) { mgr.byId(id)?.let { mgr.apply(it, false) }; refresh++ }
    }

    groups.forEach { (group, defs) ->
        KCard(group) {
            defs.forEach { def ->
                val applied = remember(refresh) { mgr.isApplied(def) }
                // לחיצה על כל השורה מחליפה את המתג. הודעת שגיאה נשמרת לפי הגבלה (לא נמחקת ברענון).
                val toggle: (Boolean) -> Unit = toggle@{ on ->
                    if (!on && def.id in com.kosherride.filter.firewall.FirewallController.CORE_LOCKS && fwOn) { askUnlock = def.id; return@toggle }
                    val r = mgr.apply(def, on)
                    if (r.ok) msgs.remove(def.id) else msgs[def.id] = r.message
                    refresh++
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = isDO) { toggle(!applied) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(def.title, color = TextPrimary, fontSize = 14.sp)
                        msgs[def.id]?.let { Text(it, color = NeonAmber, fontSize = 12.sp) }
                    }
                    androidx.compose.material3.Switch(
                        checked = applied,
                        enabled = isDO,
                        onCheckedChange = { on -> toggle(on) }
                    )
                }
            }
        }
    }


    FrpCard()

}

@Composable
private fun LogTab() {
    val ctx = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    val lines = remember(refresh) { EventLog.read(ctx, 100) }
    KCard("יומן אירועים ושגיאות") {
        if (lines.isEmpty()) Text("אין רשומות עדיין.", color = TextMuted, fontSize = 13.sp)
        else lines.forEach {
            Text(it, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(vertical = 1.dp))
        }
        RoadOutlinedButton(onClick = { refresh++ }, modifier = Modifier.padding(top = 8.dp)) { Text("רענון") }
    }
}
