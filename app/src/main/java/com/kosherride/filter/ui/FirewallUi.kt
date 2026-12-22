package com.kosherride.filter.ui

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.firewall.FirewallController
import com.kosherride.filter.firewall.FirewallNeeds
import com.kosherride.filter.ui.theme.NeonAmber
import com.kosherride.filter.ui.theme.NeonRed

/** מריץ פעולה של חומת האש, ואם אנדרואיד צריך אישור VPN (מכשיר בלי ניהול) מציג אותו ומדליק אחריו. */
@Composable
private fun rememberFirewallAction(onChanged: () -> Unit): ((FirewallController) -> android.content.Intent?) -> Unit {
    val ctx = LocalContext.current
    val fw = remember { FirewallController(ctx) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) fw.enable()
        onChanged()
    }
    return { action ->
        val wasOn = fw.isRunning()
        val consent = action(fw)
        if (consent != null) launcher.launch(consent)
        else if (!wasOn && com.kosherride.filter.security.Prefs(ctx).firewallEnabled) Toast.makeText(
            ctx, if (fw.isLocked()) "חומת האש הודלקה וננעלה" else "חומת האש הודלקה", Toast.LENGTH_SHORT
        ).show()
        onChanged()
    }
}

/** נקרא אחרי שמדליקים משהו שתלוי בחומת האש: מדליק אותה, במצב הנכון, ונועל. */
@Composable
fun rememberEnsureFirewall(onChanged: () -> Unit = {}): () -> Unit {
    val run = rememberFirewallAction(onChanged)
    return { run { it.ensure() } }
}

@Composable
fun rememberTurnOnFirewall(onChanged: () -> Unit = {}): () -> Unit {
    val run = rememberFirewallAction(onChanged)
    // אם יש חסימות שצריכות מצב סינון, ההדלקה מעבירה אליו
    return { run { it.ensure() ?: if (it.isRunning() || FirewallNeeds.any(it.context)) null else it.turnOn() } }
}

@Composable
fun rememberWholeDeviceCut(onChanged: () -> Unit = {}): (Boolean) -> Unit {
    val run = rememberFirewallAction(onChanged)
    return { cut -> run { it.setWholeDeviceCut(cut) } }
}

/** החסימות שתלויות בחומת האש. מתעדכן לבד, כי משנים אותן גם בכרטיסים אחרים באותו מסך. */
@Composable
private fun rememberFirewallNeeds(): List<FirewallNeeds.Item> {
    val ctx = LocalContext.current
    var needs by remember { mutableStateOf(FirewallNeeds.list(ctx)) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(500); needs = FirewallNeeds.list(ctx) } }
    return needs
}

/** יש חסימות מוגדרות שלא פועלות, כי חומת האש כבויה או במצב הלא נכון: הסבר וכפתור אחד שמתקן. */
@Composable
fun FirewallOffNotice(filterOnly: Boolean = false, onChanged: () -> Unit = {}) {
    val ctx = LocalContext.current
    val running = rememberFirewallRunning()
    val fix = rememberEnsureFirewall(onChanged)
    val fw = remember { FirewallController(ctx) }
    val needs = rememberFirewallNeeds().filter { !filterOnly || it.filter }
    if (needs.isEmpty()) return
    val filter = fw.filterMode()
    if (running && (filter || needs.none { it.filter })) return
    if (running && fw.blockWholeDevice()) {
        Text("האינטרנט מנותק עכשיו לכל האפליקציות. הסינון יחזור לפעול כשהניתוק יכובה.",
            color = NeonAmber, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        return
    }
    Text(
        if (running) "חומת האש במצב \"חסימה לפי אפליקציה\", ולכן הסינון לא פועל." else "חומת האש כבויה, ולכן החסימה לא פועלת.",
        color = NeonAmber, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)
    )
    RoadOutlinedButton(onClick = fix, modifier = Modifier.padding(top = 4.dp)) {
        Text(if (running) "מעבר למצב סינון אתרים" else "הדלקה ונעילה")
    }
}

/** כרטיס בראש לוח הבקרה, רק כשיש חסימות מוגדרות וחומת האש כבויה. */
@Composable
fun ProtectionOffCard(onChanged: () -> Unit = {}) {
    if (rememberFirewallRunning()) return
    val needs = rememberFirewallNeeds()
    if (needs.isEmpty()) return
    KCard("חסימות שלא פועלות") {
        needs.forEach { Text("• ${it.text}", color = com.kosherride.filter.ui.theme.TextPrimary, fontSize = 13.sp) }
        FirewallOffNotice(onChanged = onChanged)
    }
}

/** אישור לפני פעולה שמפסיקה חסימות, עם רשימה של מה שיפסיק לפעול. */
@Composable
fun ConfirmStops(
    title: String, items: List<String>, confirm: String, onDismiss: () -> Unit,
    intro: String? = "יפסיק לפעול:", onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                intro?.let { Text(it) }
                items.forEach { Text(if (intro != null) "• $it" else it, modifier = Modifier.padding(top = 4.dp)) }
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm, color = NeonRed) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } }
    )
}
