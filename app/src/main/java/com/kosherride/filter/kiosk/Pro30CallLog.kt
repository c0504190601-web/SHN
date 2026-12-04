package com.kosherride.filter.kiosk

import android.content.Context
import android.provider.CallLog
import android.provider.ContactsContract
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kosherride.filter.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val W = 240f
private const val H = 320f
private const val STATUS_H = 20f
private const val TITLE_H = 32f
private const val LIST_Y = STATUS_H + TITLE_H
private const val ROW_H = 34f
private const val SOFT_Y = 290f

private val LIST_BG = Color(0xFFE7F3E5)
private val STATUS_BG = Color(0xFF5A595A)
private val TITLE_BG = Color(0xFF004C9C)
private val SELECT = Color(0xFF6BD2FF)
private val TEXT = Color(0xFF101010)
private val MUTED = Color(0xFF55605A)

internal data class CallEntry(val id: Long, val number: String, val name: String?, val type: Int, val date: Long, val duration: Long)

private enum class CScreen { FILTERS, LIST, DETAIL, MENU, CONFIRM }

/** יומן שיחות בסגנון הפרו 30. הטקסטים מהקושחה: רישומי שיחות, כל השיחות, שלא נענו, שהתקבלו, שחויגו, נדחו. */
class Pro30CallLogModel(private val ctx: Context, private val onCall: (String) -> Unit) {
    var visible by mutableStateOf(false)
    private var tick by mutableIntStateOf(0)
    private var all = emptyList<CallEntry>()
    private var screen by mutableStateOf(CScreen.FILTERS)
    private var filter by mutableIntStateOf(0)       // 0 כל השיחות, 1 שלא נענו, 2 שהתקבלו, 3 שחויגו, 4 נדחו
    private var filterSel by mutableIntStateOf(0)
    private var sel by mutableIntStateOf(0)
    private var menuSel by mutableIntStateOf(0)
    private var message by mutableStateOf<String?>(null)

    internal val filterNames = listOf("כל השיחות", "שלא נענו", "שיחות שהתקבלו", "שיחות שחויגו", "שיחות שנדחו")
    private val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
    private val fmtFull = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

    private fun bump() { tick++ }

    private fun load(): List<CallEntry> = runCatching {
        val out = mutableListOf<CallEntry>()
        ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
            null, null, "${CallLog.Calls.DATE} DESC"
        )?.use { c ->
            while (c.moveToNext() && out.size < 200) out.add(CallEntry(c.getLong(0), c.getString(1) ?: "", c.getString(2), c.getInt(3), c.getLong(4), c.getLong(5)))
        }
        out
    }.getOrDefault(emptyList())

    private fun nameFor(number: String): String? = runCatching {
        if (number.isEmpty()) return null
        val uri = android.net.Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number))
        ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    internal fun entries(): List<CallEntry> {
        tick
        return when (filter) {
            1 -> all.filter { it.type == CallLog.Calls.MISSED_TYPE }
            2 -> all.filter { it.type == CallLog.Calls.INCOMING_TYPE }
            3 -> all.filter { it.type == CallLog.Calls.OUTGOING_TYPE }
            4 -> all.filter { it.type == CallLog.Calls.REJECTED_TYPE }
            else -> all
        }
    }
    internal fun label(e: CallEntry): String = e.name?.takeIf { it.isNotBlank() } ?: nameFor(e.number) ?: e.number.ifEmpty { "מספר חסוי" }
    internal fun short(e: CallEntry): String = fmt.format(Date(e.date))
    internal fun full(e: CallEntry): String = fmtFull.format(Date(e.date))
    internal fun typeName(e: CallEntry) = when (e.type) {
        CallLog.Calls.MISSED_TYPE -> "שלא נענתה"; CallLog.Calls.INCOMING_TYPE -> "התקבל"
        CallLog.Calls.OUTGOING_TYPE -> "חויג"; CallLog.Calls.REJECTED_TYPE -> "נדחה"; else -> "-"
    }
    internal fun typeColor(e: CallEntry) = when (e.type) {
        CallLog.Calls.MISSED_TYPE -> Color(0xFFC62828); CallLog.Calls.INCOMING_TYPE -> Color(0xFF1B7A1B)
        CallLog.Calls.OUTGOING_TYPE -> Color(0xFF004C9C); else -> Color(0xFF777777)
    }
    internal fun duration(e: CallEntry): String = "%d:%02d".format(e.duration / 60, e.duration % 60)

    internal fun isFilters() = screen == CScreen.FILTERS
    internal fun isList() = screen == CScreen.LIST
    internal fun isDetail() = screen == CScreen.DETAIL
    internal fun isMenu() = screen == CScreen.MENU
    internal fun isConfirm() = screen == CScreen.CONFIRM
    internal fun filterSelected() = filterSel
    internal fun selected() = sel.coerceIn(0, (entries().size - 1).coerceAtLeast(0))
    internal fun current(): CallEntry? = entries().getOrNull(selected())
    internal fun menuItems() = listOf("חיוג", "מחיקה", "מחק הכל")
    internal fun menuSelected() = menuSel
    internal fun message() = message
    internal fun tickRead() = tick
    internal fun title() = when (screen) {
        CScreen.FILTERS -> "רישומי שיחות"; CScreen.LIST -> filterNames[filter]
        CScreen.DETAIL -> "פרטים"; CScreen.MENU -> "אפשרויות"; CScreen.CONFIRM -> "מחיקה"
    }
    internal fun softLeft() = when (screen) {
        CScreen.LIST, CScreen.DETAIL -> "אפשרויות"; else -> "אישור"
    }

    fun open() { all = load(); screen = CScreen.FILTERS; filterSel = 0; message = null; visible = true; bump() }

    private fun delete(ids: List<Long>?) {
        runCatching {
            if (ids == null) ctx.contentResolver.delete(CallLog.Calls.CONTENT_URI, null, null)
            else ids.forEach { ctx.contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID}=?", arrayOf(it.toString())) }
        }.onFailure { message = "לא ניתן למחוק (אין הרשאה)" }
        all = load()
    }

    internal fun back() {
        message = null
        when (screen) {
            CScreen.FILTERS -> visible = false
            CScreen.LIST -> screen = CScreen.FILTERS
            CScreen.DETAIL -> screen = CScreen.LIST
            CScreen.MENU -> screen = CScreen.LIST
            CScreen.CONFIRM -> screen = CScreen.LIST
        }
        bump()
    }

    private var confirmAll = false

    private fun runMenu() {
        when (menuSel) {
            0 -> { current()?.let { onCall(it.number) }; screen = CScreen.LIST }
            1 -> if (current() != null) { confirmAll = false; screen = CScreen.CONFIRM } else screen = CScreen.LIST
            2 -> { confirmAll = true; screen = CScreen.CONFIRM }
        }
        bump()
    }

    internal fun softLeftAction() {
        message = null
        when (screen) {
            CScreen.FILTERS -> openFilter(filterSel)
            CScreen.LIST, CScreen.DETAIL -> { menuSel = 0; screen = CScreen.MENU }
            CScreen.MENU -> runMenu()
            CScreen.CONFIRM -> {
                if (confirmAll) delete(null) else current()?.let { delete(listOf(it.id)) }
                sel = 0; screen = CScreen.LIST
            }
        }
        bump()
    }

    private fun openFilter(i: Int) { filter = i; filterSel = i; sel = 0; screen = CScreen.LIST; bump() }

    internal fun tapRow(i: Int) {
        when (screen) {
            CScreen.FILTERS -> openFilter(i)
            CScreen.LIST -> { sel = i; screen = CScreen.DETAIL }
            CScreen.MENU -> { menuSel = i; runMenu() }
            else -> {}
        }
        bump()
    }

    fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        val first = event.repeatCount == 0
        val n = when (screen) {
            CScreen.FILTERS -> filterNames.size; CScreen.LIST -> entries().size; CScreen.MENU -> menuItems().size; else -> 0
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (n > 0) when (screen) {
                CScreen.FILTERS -> filterSel = (filterSel - 1 + n) % n
                CScreen.LIST -> sel = (selected() - 1 + n) % n
                CScreen.MENU -> menuSel = (menuSel - 1 + n) % n
                else -> {}
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (n > 0) when (screen) {
                CScreen.FILTERS -> filterSel = (filterSel + 1) % n
                CScreen.LIST -> sel = (selected() + 1) % n
                CScreen.MENU -> menuSel = (menuSel + 1) % n
                else -> {}
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> if (first) when (screen) {
                CScreen.FILTERS -> openFilter(filterSel)
                CScreen.LIST -> if (current() != null) screen = CScreen.DETAIL
                CScreen.DETAIL -> current()?.let { onCall(it.number) }
                CScreen.MENU -> runMenu()
                CScreen.CONFIRM -> softLeftAction()
            }
            KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_F1, KeyEvent.KEYCODE_BUTTON_L1 -> if (first) softLeftAction()
            KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_F2, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_DEL -> if (first) back()
            KeyEvent.KEYCODE_CALL -> if (first) when (screen) {
                CScreen.LIST, CScreen.DETAIL -> current()?.let { onCall(it.number) }
                else -> {}
            }
            else -> {}
        }
        bump()
        return true
    }
}

@Composable
fun Pro30CallLog(model: Pro30CallLogModel, modifier: Modifier = Modifier) {
    val status by rememberStatus()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.background(Color(0xFF101019))) {
            val scale = minOf(maxWidth.value / W, maxHeight.value / H)
            fun u(v: Float): Dp = (v * scale).dp
            val left = (maxWidth - u(W)) / 2
            val top = (maxHeight - u(H)) / 2
            val density = LocalDensity.current
            model.tickRead()

            Box(Modifier.offset(left, top).size(u(W), u(H)).background(LIST_BG)) {
                @Composable
                fun T(text: String, x: Float, y: Float, w: Float, h: Float, size: Float, align: TextAlign, color: Color) {
                    val sp = with(density) { u(size).toSp() }
                    Box(Modifier.offset(u(x), u(y)).size(u(w), u(h)), contentAlignment = Alignment.CenterStart) {
                        Text(text, color = color, fontSize = sp, lineHeight = sp, maxLines = 1, textAlign = align, modifier = Modifier.fillMaxWidth())
                    }
                }
                @Composable
                fun Img(res: Int, x: Float, y: Float, w: Float, h: Float, tint: Color? = null) = Image(
                    painterResource(res), null, contentScale = ContentScale.FillBounds,
                    colorFilter = tint?.let { ColorFilter.tint(it) },
                    modifier = Modifier.offset(u(x), u(y)).size(u(w), u(h))
                )
                @Composable
                fun RowBox(y: Float, on: Boolean, onTap: () -> Unit) = Box(
                    Modifier.offset(u(0f), u(y)).size(u(W), u(ROW_H)).background(if (on) SELECT else Color.Transparent)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTap() }
                )

                Box(Modifier.size(u(W), u(STATUS_H)).background(STATUS_BG))
                Img(status.batteryIcon, 3f, 2f, 27f, 16f)
                T("${status.batteryPercent}%", 32f, 0f, 32f, STATUS_H, 11f, TextAlign.Left, Color.White)
                status.signalIcon?.let { Img(it, 66f, 2f, 27f, 16f) }
                T(status.time, 187f, 0f, 50f, STATUS_H, 12f, TextAlign.Right, Color.White)
                Box(Modifier.offset(u(0f), u(STATUS_H)).size(u(W), u(TITLE_H)).background(TITLE_BG))
                T(model.title(), 0f, STATUS_H, W, TITLE_H, 16f, TextAlign.Center, Color.White)

                when {
                    model.isFilters() -> model.filterNames.forEachIndexed { i, text ->
                        val y = LIST_Y + i * ROW_H
                        RowBox(y, i == model.filterSelected()) { model.tapRow(i) }
                        T(text, 8f, y, 224f, ROW_H, 15f, TextAlign.Right, TEXT)
                    }
                    model.isList() -> {
                        val rows = model.entries()
                        val s = model.selected()
                        val visible = ((SOFT_Y - LIST_Y) / ROW_H).toInt()
                        val first = if (s < visible) 0 else s - visible + 1
                        if (rows.isEmpty()) T("הרשימה ריקה", 0f, LIST_Y, W, ROW_H * 2, 15f, TextAlign.Center, MUTED)
                        rows.drop(first).take(visible).forEachIndexed { k, e ->
                            val i = first + k
                            val y = LIST_Y + k * ROW_H
                            RowBox(y, i == s) { model.tapRow(i) }
                            Img(R.drawable.p30c_phone, 212f, y + 5f, 24f, 24f, model.typeColor(e))
                            T(model.label(e), 70f, y, 136f, ROW_H, 14f, TextAlign.Right, TEXT)
                            T(model.short(e), 6f, y, 66f, ROW_H, 10f, TextAlign.Left, MUTED)
                        }
                    }
                    model.isDetail() -> model.current()?.let { e ->
                        val lines = listOf(
                            model.label(e), e.number, model.typeName(e), model.full(e), "משך השיחה: " + model.duration(e)
                        )
                        lines.forEachIndexed { i, text ->
                            val y = LIST_Y + i * ROW_H
                            if (i == 0) Img(R.drawable.p30c_person, 212f, y + 5f, 24f, 24f)
                            if (i == 1) Img(R.drawable.p30c_mobile, 214f, y + 7f, 20f, 20f)
                            if (i == 2) Img(R.drawable.p30c_phone, 212f, y + 5f, 24f, 24f, model.typeColor(e))
                            T(text, 8f, y, 198f, ROW_H, 15f, TextAlign.Right, TEXT)
                        }
                    }
                    model.isMenu() -> model.menuItems().forEachIndexed { i, text ->
                        val y = LIST_Y + i * ROW_H
                        RowBox(y, i == model.menuSelected()) { model.tapRow(i) }
                        T(text, 8f, y, 224f, ROW_H, 15f, TextAlign.Right, TEXT)
                    }
                    model.isConfirm() -> {
                        T("למחוק?", 0f, LIST_Y + 50f, W, 40f, 18f, TextAlign.Center, TEXT)
                    }
                }

                model.message()?.let {
                    Box(Modifier.offset(u(0f), u(SOFT_Y - 36f)).size(u(W), u(36f)).background(Color(0xFF21394F)))
                    T(it, 6f, SOFT_Y - 36f, W - 12f, 36f, 12f, TextAlign.Center, Color.White)
                }

                Box(Modifier.offset(u(0f), u(SOFT_Y)).size(u(W), u(H - SOFT_Y)).background(STATUS_BG))
                Box(
                    Modifier.offset(u(0f), u(SOFT_Y)).size(u(90f), u(H - SOFT_Y))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { model.softLeftAction() }
                )
                T(model.softLeft(), 6f, SOFT_Y, 80f, H - SOFT_Y, 14f, TextAlign.Left, Color.White)
                Box(
                    Modifier.offset(u(150f), u(SOFT_Y)).size(u(90f), u(H - SOFT_Y))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { model.back() }
                )
                T("חזרה", 154f, SOFT_Y, 80f, H - SOFT_Y, 14f, TextAlign.Right, Color.White)
            }
        }
    }
}
