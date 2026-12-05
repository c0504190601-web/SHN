package com.kosherride.filter.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.apps.AppManager
import com.kosherride.filter.apps.AppRepository
import com.kosherride.filter.apps.IconLoader
import com.kosherride.filter.model.AppPolicyState
import com.kosherride.filter.ui.theme.NeonAmber
import com.kosherride.filter.ui.theme.NeonCyan
import com.kosherride.filter.ui.theme.NeonGreen
import com.kosherride.filter.ui.theme.NeonRed
import com.kosherride.filter.ui.theme.SurfaceDark
import com.kosherride.filter.ui.theme.SurfaceElevated
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Filter(val label: String) {
    ALL("הכל"), MANAGED("מנוהלות"), ON_SCREEN("על המסך"), KIOSK("קיוסק"), PENDING("ממתינות לאישור")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppsScreen() {
    val ctx = LocalContext.current
    val repo = remember { AppRepository(ctx) }
    val mgr = remember { AppManager(ctx) }

    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(Filter.ALL) }
    var includeSystem by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }

    // טעינת רשימה ברקע
    val apps by produceState(initialValue = emptyList<AppPolicyState>(), reload) {
        value = withContext(Dispatchers.IO) {
            repo.installedApps().map { mgr.stateOf(it) }
        }
    }

    val filtered = apps.filter { st ->
        // "על המסך", "קיוסק" וממתינות — מציגים גם אפליקציות מערכת (למשל טלפון/מצלמה)
        val showSystem = includeSystem || filter == Filter.ON_SCREEN || filter == Filter.KIOSK || filter == Filter.PENDING
        (showSystem || !st.info.isSystem) &&
            (query.isBlank() ||
                st.info.label.contains(query, true) ||
                st.info.packageName.contains(query, true)) &&
            when (filter) {
                Filter.ALL -> true
                Filter.MANAGED -> st.hidden || st.suspended || st.uninstallBlocked || !st.netAllowed || st.inAppBrowserBlocked
                // כל האפליקציות שמופיעות על מסך המכשיר (יש להן אייקון פתיחה), מערכת ומותקנות כאחד
                Filter.ON_SCREEN -> st.info.launchable
                Filter.KIOSK -> st.onHome
                Filter.PENDING -> st.pendingApproval
            }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            label = { Text("חיפוש לפי שם או חבילה") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Filter.entries.forEach { f ->
                Chip(f.label, filter == f) { filter = f }
            }
            Chip(if (includeSystem) "כולל מערכת ✓" else "אפליקציות מערכת", includeSystem) {
                includeSystem = !includeSystem
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "${filtered.size} אפליקציות · הקש על שורה לפעולות",
            color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp)
        )

        if (!mgr.isDeviceOwner()) {
            Text(
                "שים לב: ללא Device Owner פעיל, פעולות הסתרה/השעיה/מניעת הסרה לא יחולו.",
                color = NeonAmber, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp)
            )
        }

        if (filter == Filter.KIOSK && filtered.isEmpty() && query.isBlank()) {
            Text(
                "עוד לא סומנו אפליקציות למסך הבית של הקיוסק. כדי להוסיף: לחץ על אפליקציה והפעל 'מותר להפעלה בקיוסק'.",
                color = NeonAmber, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)
            )
        }

        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(filtered, key = { it.info.packageName }) { st ->
                AppRow(st, mgr) { reload++ }
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = if (selected) NeonCyan else TextMuted
    Box(
        Modifier
            .padding(vertical = 2.dp)
            .background(
                if (selected) NeonCyan.copy(alpha = 0.15f) else Color.Transparent,
                RoundedCornerShape(20.dp)
            )
            .border(1.dp, c.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) { Text(label, color = c, fontSize = 12.sp) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppRow(st: AppPolicyState, mgr: AppManager, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, st.info.packageName) {
        value = withContext(Dispatchers.IO) { IconLoader.load(ctx, st.info.packageName) }
    }

    // שורת מצב קצרה (כשהשורה מכווצת) — כדי לראות הרבה אפליקציות במסך קטן
    val statusParts = buildList {
        if (st.pendingApproval) add("ממתינה")
        if (st.hidden) add("מוסתרת")
        if (st.suspended) add("מושעית")
        if (st.uninstallBlocked) add("נעולה")
        if (st.inAppBrowserBlocked) add("דפדפן חסום")
        if (st.onHome) add("קיוסק")
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(SurfaceDark, RoundedCornerShape(12.dp))
            .border(1.dp, SurfaceElevated, RoundedCornerShape(12.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Image(bitmap = icon!!, contentDescription = null, modifier = Modifier.size(30.dp))
            } else {
                Box(Modifier.size(30.dp).background(SurfaceElevated, RoundedCornerShape(8.dp)))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    st.info.label, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                if (expanded) {
                    Text(
                        st.info.packageName, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                } else if (statusParts.isNotEmpty()) {
                    Text(
                        statusParts.joinToString(" · "), color = TextMuted, fontSize = 11.sp,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            }
            // נקודת מצב רשת: ירוק = מותר, אדום = חסום
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(10.dp).background(if (st.netAllowed) NeonGreen else NeonRed, RoundedCornerShape(5.dp)))
        }

        if (expanded) {
            // שבבי מצב מלאים
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (st.pendingApproval) MiniChip("ממתינה לאישור", NeonAmber)
                MiniChip(if (st.netAllowed) "רשת: מותר" else "רשת: חסום", if (st.netAllowed) NeonGreen else NeonRed)
                if (st.hidden) MiniChip("מוסתרת", NeonAmber)
                if (st.suspended) MiniChip("מושעית", NeonAmber)
                if (st.uninstallBlocked) MiniChip("חסומה להסרה", NeonCyan)
                if (st.inAppBrowserBlocked) MiniChip("דפדפן פנימי חסום", NeonPurpleSafe)
                if (st.onHome) MiniChip("במסך הבית", NeonCyan)
            }

            Spacer(Modifier.height(6.dp))
            ToggleRow("אפשר אינטרנט", st.netAllowed) {
                mgr.setNetAllowed(st.info.packageName, it)
                com.kosherride.filter.firewall.FirewallController(ctx).rebuild() // השינוי חל מיד
                onChanged()
            }
            ToggleRow("חסום דפדפן פנימי", st.inAppBrowserBlocked) { mgr.setInAppBrowserBlocked(st.info.packageName, it); onChanged() }
            if (st.inAppBrowserBlocked) BrowserLearnBox(st.info.packageName)
            ToggleRow("מותר להפעלה בקיוסק", st.onHome) { mgr.setOnHome(st.info.packageName, it); onChanged() }
            ToggleRow("הסתר אפליקציה", st.hidden) { msg = mgr.setHidden(st.info.packageName, it).message; onChanged() }
            ToggleRow("השעה אפליקציה", st.suspended) { msg = mgr.setSuspended(st.info.packageName, it).message; onChanged() }
            ToggleRow("מנע הסרה", st.uninstallBlocked) { msg = mgr.setUninstallBlocked(st.info.packageName, it).message; onChanged() }
            if (st.pendingApproval) {
                Text(
                    "אפליקציה חדשה — חסומה לרשת עד אישור. הפעלת 'אפשר אינטרנט' מאשרת אותה.",
                    color = NeonAmber, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)
                )
            }
            msg?.let { Text(it, color = TextMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

/** מצב למידה לדפדפן פנימי: רישום הכתובות שהאפליקציה צריכה, וחסימת כל השאר. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrowserLearnBox(pkg: String) {
    val ctx = LocalContext.current
    val ds = remember { com.kosherride.filter.filter.DomainStore(ctx) }
    var tick by remember { mutableStateOf(0) }
    val learning = remember(tick) { ds.isLearning(pkg) }
    val list = remember(tick) { ds.appAllowed(pkg).sorted() }
    val minsLeft = remember(tick) { ((ds.learnUntil(pkg) - System.currentTimeMillis()) / 60_000L + 1).coerceAtLeast(0) }
    val fwReady = remember { com.kosherride.filter.firewall.FirewallController(ctx).let { it.isRunning() && it.filterMode() } }
    androidx.compose.runtime.LaunchedEffect(learning) {
        while (learning) { kotlinx.coroutines.delay(2000); tick++ }
    }

    Column(
        Modifier.fillMaxWidth().padding(start = 8.dp, top = 2.dp, bottom = 6.dp)
            .border(1.dp, NeonPurpleSafe.copy(alpha = 0.35f), RoundedCornerShape(10.dp)).padding(10.dp)
    ) {
        if (learning) {
            Text("מצב למידה פעיל — נותרו כ-$minsLeft דקות", color = NeonAmber, fontSize = 13.sp)
            Text(
                "השתמש עכשיו באפליקציה כרגיל (בלי לפתוח קישורים חיצוניים). כל כתובת שהיא צריכה נרשמת כמותרת.",
                color = TextMuted, fontSize = 11.sp
            )
        } else if (list.isEmpty()) {
            Text("עוד לא נלמדו כתובות — הדפדפן הפנימי עדיין לא חסום.", color = NeonAmber, fontSize = 12.sp)
        } else {
            Text("נלמדו ${list.size} כתובות. כל אתר אחר שייפתח מתוך האפליקציה ייחסם.", color = TextPrimary, fontSize = 12.sp)
        }
        if (!fwReady) Text(
            "פועל רק כשחומת האש פעילה במצב 'סינון דומיינים' (Android 10 ומעלה).",
            color = NeonAmber, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)
        )
        if (list.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 6.dp)) {
                list.forEach { d ->
                    Box(
                        Modifier.padding(vertical = 2.dp)
                            .border(1.dp, TextMuted.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                            .clickable { ds.removeAppAllowed(pkg, d); tick++ }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) { Text("✕ $d", color = TextMuted, fontSize = 10.sp) }
                }
            }
        }
        Row(Modifier.padding(top = 6.dp)) {
            if (learning) {
                OutlinedButton(onClick = { ds.stopLearning(pkg); tick++ }) { Text("סיים למידה", fontSize = 12.sp) }
            } else {
                OutlinedButton(onClick = { ds.startLearning(pkg); tick++ }) {
                    Text(if (list.isEmpty()) "התחל למידה (5 דקות)" else "למד עוד (5 דקות)", fontSize = 12.sp)
                }
                if (list.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(onClick = { ds.clearAppAllowed(pkg); ds.startLearning(pkg); tick++ }) {
                        Text("נקה ולמד מחדש", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private val NeonPurpleSafe = com.kosherride.filter.ui.theme.NeonPurple

@Composable
private fun MiniChip(text: String, c: Color) {
    Box(
        Modifier
            .background(c.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
            .border(1.dp, c.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) { Text(text, color = c, fontSize = 10.sp) }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onToggle(!checked) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = TextPrimary, fontSize = 13.sp)
        Switch(checked = checked, onCheckedChange = onToggle)
    }
}
