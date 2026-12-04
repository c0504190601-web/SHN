package com.kosherride.filter.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.apps.AppRepository
import com.kosherride.filter.apps.IconLoader
import com.kosherride.filter.kiosk.KioskController
import com.kosherride.filter.kiosk.MenuSlot
import com.kosherride.filter.kiosk.MenuStore
import com.kosherride.filter.kiosk.Pro30Menu
import com.kosherride.filter.model.AppInfo
import com.kosherride.filter.sync.SyncScheduler
import com.kosherride.filter.ui.KCard
import com.kosherride.filter.ui.theme.NeonAmber
import com.kosherride.filter.ui.theme.NeonCyan
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** הגדרת תפריט הקיוסק: תצוגה מקדימה, ובחירת האפליקציה שנפתחת מכל אייקון. */
@Composable
fun KioskMenuCard() {
    val ctx = LocalContext.current
    val store = remember { MenuStore(ctx) }
    var refresh by remember { mutableIntStateOf(0) }
    var selected by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<MenuSlot?>(null) }

    val apps by produceState<List<AppInfo>?>(null) {
        value = withContext(Dispatchers.IO) {
            AppRepository(ctx).installedApps().filter { it.launchable && it.packageName != ctx.packageName }
        }
    }

    KCard("תפריט הקיוסק") {
        var touch by remember { mutableStateOf(store.touchEnabled) }
        var noShade by remember { mutableStateOf(store.noShade) }
        OptionRow("מגע במסך התפריט", if (touch) "פעיל — אפשר ללחוץ על האייקונים" else "כבוי — רק מקשים (בטל רק אם יש למכשיר מקשים)", touch) {
            touch = it; store.touchEnabled = it; SyncScheduler.now(ctx)
        }
        OptionRow("בלי תריס התראות", if (noShade) "חסום תמיד, גם מחוץ לקיוסק" else "התריס חוזר מחוץ לקיוסק", noShade) {
            noShade = it; store.noShade = it; KioskController(ctx).applyShade(); SyncScheduler.now(ctx)
        }
        Text("הקש על אייקון (בתמונה או ברשימה) ובחר מה ייפתח ממנו.", color = TextMuted, fontSize = 12.sp)
        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            Pro30Menu(
                selected = selected,
                onSlot = { selected = it; editing = MenuStore.SLOTS[it] },
                modifier = Modifier.width(270.dp).height(360.dp)
            )
        }
        Text("קיצורי מסך הבית: מה נפתח בלחיצה על כל חץ כשהמכשיר על מסך השעון (לפני התפריט).", color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        MenuStore.SHORTCUTS.forEach { slot ->
            val pkg = remember(refresh) { store.packageFor(slot) }
            val app = apps?.firstOrNull { it.packageName == pkg }
            Row(Modifier.fillMaxWidth().clickable { editing = slot }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(slot.title, color = TextPrimary, fontSize = 14.sp)
                    Text(
                        when { pkg == null -> "לא הוגדר"; app != null -> "פותח: ${app.label}"; apps == null -> "טוען..." else -> "האפליקציה אינה זמינה ($pkg)" },
                        color = if (pkg == null) TextMuted else NeonCyan, fontSize = 12.sp
                    )
                }
            }
        }
        MenuStore.SLOTS.forEachIndexed { i, slot ->
            val pkg = remember(refresh) { store.packageFor(slot) }
            val app = apps?.firstOrNull { it.packageName == pkg }
            Row(
                Modifier.fillMaxWidth().clickable { selected = i; editing = slot }.padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(painterResource(slot.selectedIcon), contentDescription = null, modifier = Modifier.size(40.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(slot.title, color = TextPrimary, fontSize = 14.sp)
                    val (text, color) = when {
                        pkg == null && slot.id == "settings" -> "הגדרות מובנות (בסגנון פרו 30)" to NeonCyan
                        pkg == null && slot.id == "calls" -> "יומן שיחות מובנה (בסגנון פרו 30)" to NeonCyan
                        pkg == null && slot.id == "calculator" -> "מחשבון מובנה (בסגנון פרו 30)" to NeonCyan
                        pkg == null && slot.id == "bluetooth" -> "בלוטות' מובנה (בסגנון פרו 30)" to NeonCyan
                        pkg == null && slot.id == "calendar" -> "לוח שנה מובנה (בסגנון פרו 30)" to NeonCyan
                        pkg == null && slot.id == "clock" -> "שעון מעורר מובנה (בסגנון פרו 30)" to NeonCyan
                        pkg == null && slot.id == "contacts" -> "אנשי קשר מובנים (בסגנון פרו 30)" to NeonCyan
                        pkg == null -> "לא הוגדר" to TextMuted
                        app != null -> "פותח: ${app.label}" to NeonCyan
                        apps == null -> "טוען..." to TextMuted
                        else -> "האפליקציה אינה זמינה ($pkg)" to NeonAmber
                    }
                    Text(text, color = color, fontSize = 12.sp)
                }
            }
        }
    }

    editing?.let { slot ->
        AppPickerDialog(
            title = "מה ייפתח מ'${slot.title}'?",
            apps = apps,
            onDismiss = { editing = null },
            onPick = { pkg ->
                store.assign(slot, pkg)
                KioskController(ctx).refreshLockTaskPackages()
                SyncScheduler.now(ctx) // כדי שהשינוי יופיע באתר
                editing = null
                refresh++
            }
        )
    }
}

@Composable
private fun OptionRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 14.sp)
            Text(sub, color = TextMuted, fontSize = 12.sp)
        }
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun AppPickerDialog(title: String, apps: List<AppInfo>?, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = apps.orEmpty().filter {
        query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = NeonCyan, fontSize = 18.sp) },
        text = {
            Column {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text("חיפוש") }, modifier = Modifier.fillMaxWidth()
                )
                if (apps == null) Text("טוען אפליקציות...", color = TextMuted, modifier = Modifier.padding(top = 10.dp))
                LazyColumn(Modifier.fillMaxWidth().height(320.dp).padding(top = 8.dp)) {
                    items(shown, key = { it.packageName }) { app -> PickerRow(app) { onPick(app.packageName) } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(null) }) { Text("ללא אפליקציה") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } }
    )
}

@Composable
private fun PickerRow(app: AppInfo, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, app.packageName) {
        value = withContext(Dispatchers.IO) { IconLoader.load(ctx, app.packageName, 96) }
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val bmp = icon
        if (bmp != null) Image(bmp, contentDescription = null, modifier = Modifier.size(36.dp))
        else Spacer(Modifier.size(36.dp))
        Spacer(Modifier.width(10.dp))
        Text(app.label, color = TextPrimary, fontSize = 14.sp)
    }
}
