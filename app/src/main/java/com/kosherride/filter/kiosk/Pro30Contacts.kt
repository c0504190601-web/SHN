package com.kosherride.filter.kiosk

import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kosherride.filter.R

// מידות וצבעים לפי ערכת הקושחה של פרו 30 (מסך 240x320)
private const val W = 240f
private const val H = 320f
private const val STATUS_H = 20f
private const val TITLE_H = 32f
private const val LIST_Y = STATUS_H + TITLE_H
private const val ROW_H = 34f
private const val SOFT_Y = 290f
private const val SEARCH_Y = SOFT_Y - ROW_H

private val LIST_BG = Color(0xFFE7F3E5)
private val STATUS_BG = Color(0xFF5A595A)
private val TITLE_BG = Color(0xFF004C9C)
private val SELECT = Color(0xFF6BD2FF)
private val TEXT = Color(0xFF101010)
private val MUTED = Color(0xFF55605A)

internal data class Contact(val id: Long, val name: String, val numbers: List<String>)

/** גישה לאנשי הקשר של הטלפון (דורש READ/WRITE_CONTACTS; ב-Device Owner ניתן אוטומטית). */
internal class ContactsRepo(private val ctx: Context) {
    private val cr get() = ctx.contentResolver

    fun load(): List<Contact> = runCatching {
        val map = linkedMapOf<Long, Pair<String, MutableList<String>>>()
        cr.query(
            Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val e = map.getOrPut(id) { (c.getString(1) ?: "") to mutableListOf() }
                val n = c.getString(2) ?: continue
                if (n !in e.second) e.second.add(n)
            }
        }
        map.map { Contact(it.key, it.value.first, it.value.second) }
            .sortedBy { it.name.lowercase().ifEmpty { "￿" } }
    }.getOrDefault(emptyList())

    fun create(name: String, number: String): Boolean = runCatching {
        val ops = arrayListOf(
            ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null).build(),
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                .withValue(StructuredName.DISPLAY_NAME, name).build(),
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                .withValue(Phone.NUMBER, number).withValue(Phone.TYPE, Phone.TYPE_MOBILE).build()
        )
        cr.applyBatch(ContactsContract.AUTHORITY, ops); true
    }.getOrDefault(false)

    fun update(id: Long, name: String, number: String): Boolean = runCatching {
        val raws = mutableListOf<Long>()
        cr.query(ContactsContract.RawContacts.CONTENT_URI, arrayOf(ContactsContract.RawContacts._ID),
            "${ContactsContract.RawContacts.CONTACT_ID}=?", arrayOf(id.toString()), null)?.use { while (it.moveToNext()) raws.add(it.getLong(0)) }
        val raw = raws.firstOrNull() ?: return false
        val ops = arrayListOf(
            ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                .withSelection("${ContactsContract.Data.RAW_CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=?", arrayOf(raw.toString(), StructuredName.CONTENT_ITEM_TYPE))
                .withValue(StructuredName.DISPLAY_NAME, name).build()
        )
        // מספר ראשון: מעדכנים אם קיים, אחרת מוסיפים
        var hasPhone = false
        cr.query(ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data._ID),
            "${ContactsContract.Data.RAW_CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=?", arrayOf(raw.toString(), Phone.CONTENT_ITEM_TYPE), null)
            ?.use { hasPhone = it.moveToFirst() }
        if (hasPhone) ops.add(
            ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                .withSelection("${ContactsContract.Data.RAW_CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=?", arrayOf(raw.toString(), Phone.CONTENT_ITEM_TYPE))
                .withValue(Phone.NUMBER, number).build()
        ) else ops.add(
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValue(ContactsContract.Data.RAW_CONTACT_ID, raw)
                .withValue(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                .withValue(Phone.NUMBER, number).withValue(Phone.TYPE, Phone.TYPE_MOBILE).build()
        )
        cr.applyBatch(ContactsContract.AUTHORITY, ops); true
    }.getOrDefault(false)

    fun delete(id: Long): Boolean = runCatching {
        val uri: Uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id)
        cr.delete(uri, null, null) > 0
    }.getOrDefault(false)
}

/** הקלדה בעברית במקשי הספרות (כמו בפרו 30): לחיצות חוזרות על אותו מקש מחליפות אות. */
private val HEB_TAP = arrayOf(" 0", ".-1", "דהו2", "אבג3", "מםנן4", "יכךל5", "זחט6", "רשת7", "צץק8", "סעפף9")

private enum class Screen { LIST, DETAIL, MENU, EDIT, CONFIRM }

class Pro30ContactsModel(private val ctx: Context, private val onCall: (String) -> Unit) {
    var visible by mutableStateOf(false)
    private var tick by mutableIntStateOf(0)
    private val repo = ContactsRepo(ctx)
    private var all = emptyList<Contact>()
    private var screen by mutableStateOf(Screen.LIST)
    private var sel by mutableIntStateOf(0)
    private var search by mutableStateOf("")
    private var detailRow by mutableIntStateOf(0)
    private var menuSel by mutableIntStateOf(0)
    private var menuFromDetail = false
    private var editId: Long? = null
    private var editField by mutableIntStateOf(0)
    private var editName by mutableStateOf("")
    private var editNumber by mutableStateOf("")
    private var message by mutableStateOf<String?>(null)
    private var lastTapKey = -1
    private var lastTapAt = 0L
    private var tapIndex = 0

    private fun bump() { tick++ }
    private fun filtered(): List<Contact> {
        tick
        val q = search.trim().lowercase()
        return if (q.isEmpty()) all else all.filter { it.name.lowercase().contains(q) || it.numbers.any { n -> n.contains(q) } }
    }
    private fun current(): Contact? = filtered().getOrNull(sel.coerceIn(0, (filtered().size - 1).coerceAtLeast(0)))

    fun open() {
        all = repo.load(); search = ""; sel = 0; screen = Screen.LIST; message = null; visible = true; bump()
    }
    private fun reload() { all = repo.load(); bump() }

    // ----- מצב לתצוגה -----
    internal fun title() = when (screen) {
        Screen.LIST -> "אנשי קשר"; Screen.DETAIL -> "פרטים"; Screen.MENU -> "אפשרויות"
        Screen.EDIT -> if (editId == null) "חדש" else "עריכת איש קשר"; Screen.CONFIRM -> "מחיקה"
    }
    internal fun softLeft() = when (screen) {
        Screen.LIST, Screen.DETAIL -> "אפשרויות"; Screen.EDIT -> "שמירה"; else -> "אישור"
    }
    internal fun isList() = screen == Screen.LIST
    internal fun isDetail() = screen == Screen.DETAIL
    internal fun isMenu() = screen == Screen.MENU
    internal fun isEdit() = screen == Screen.EDIT
    internal fun isConfirm() = screen == Screen.CONFIRM
    internal fun rows(): List<Contact> = filtered()
    internal fun selected() = sel.coerceIn(0, (filtered().size - 1).coerceAtLeast(0))
    internal fun searchText() = search
    internal fun detail(): Contact? = current()
    internal fun detailRows(): List<Pair<Int, String>> {
        val c = current() ?: return emptyList()
        return listOf(R.drawable.p30c_person to c.name.ifEmpty { "-" }) + c.numbers.map { R.drawable.p30c_mobile to it }
    }
    internal fun detailSel() = detailRow
    internal fun menuItems(): List<String> = if (menuFromDetail) listOf("עריכה", "חיוג", "מחיקה") else listOf("חדש", "חיוג", "מחיקה")
    internal fun menuSelected() = menuSel
    internal fun editField() = editField
    internal fun editName() = editName
    internal fun editNumber() = editNumber
    internal fun message() = message
    internal fun confirmName() = current()?.name ?: ""
    internal fun tickRead() = tick

    // ----- פעולות -----
    private fun startEdit(c: Contact?) {
        editId = c?.id; editName = c?.name ?: ""; editNumber = c?.numbers?.firstOrNull() ?: ""
        editField = 0; screen = Screen.EDIT; message = null; lastTapKey = -1; bump()
    }

    private fun dial(n: String?) { if (!n.isNullOrEmpty()) onCall(n) }

    private fun runMenu() {
        val item = menuItems().getOrNull(menuSel) ?: return
        message = null
        when (item) {
            "חדש" -> startEdit(null)
            "עריכה" -> startEdit(current())
            "חיוג" -> { dial(current()?.numbers?.getOrNull(if (menuFromDetail) (detailRow - 1).coerceAtLeast(0) else 0)); screen = if (menuFromDetail) Screen.DETAIL else Screen.LIST }
            "מחיקה" -> if (current() != null) screen = Screen.CONFIRM else screen = Screen.LIST
        }
        bump()
    }

    private fun save() {
        val name = editName.trim(); val number = editNumber.trim()
        if (name.isEmpty() || number.isEmpty()) { message = "שם או מספר נייד אינם יכולים להיות ריקים"; bump(); return }
        val id = editId
        val ok = if (id == null) repo.create(name, number) else repo.update(id, name, number)
        if (!ok) { message = "לא ניתן לשמור (אין הרשאה)"; bump(); return }
        reload(); search = ""; sel = all.indexOfFirst { it.name == name }.coerceAtLeast(0)
        screen = Screen.LIST; message = null; bump()
    }

    internal fun back() {
        message = null
        when (screen) {
            Screen.LIST -> if (search.isNotEmpty()) search = search.dropLast(1) else visible = false
            Screen.DETAIL -> screen = Screen.LIST
            Screen.MENU -> screen = if (menuFromDetail) Screen.DETAIL else Screen.LIST
            Screen.EDIT -> screen = if (editId != null) Screen.DETAIL else Screen.LIST
            Screen.CONFIRM -> screen = if (menuFromDetail) Screen.DETAIL else Screen.LIST
        }
        bump()
    }

    internal fun softLeftAction() {
        message = null
        when (screen) {
            Screen.LIST -> { menuFromDetail = false; menuSel = 0; screen = Screen.MENU }
            Screen.DETAIL -> { menuFromDetail = true; menuSel = 0; screen = Screen.MENU }
            Screen.MENU -> runMenu()
            Screen.EDIT -> save()
            Screen.CONFIRM -> {
                current()?.let { repo.delete(it.id) }
                reload(); sel = 0; screen = Screen.LIST
            }
        }
        bump()
    }

    internal fun tapRow(i: Int) {
        when (screen) {
            Screen.LIST -> { sel = i; detailRow = 0; screen = Screen.DETAIL }
            Screen.MENU -> { menuSel = i; runMenu() }
            else -> {}
        }
        bump()
    }

    private fun typeChar(ch: Char) {
        if (editField == 0) { if (editName.length < 40) editName += ch }
        else if (ch.isDigit() || ch == '+' || ch == '*' || ch == '#') { if (editNumber.length < 30) editNumber += ch }
        bump()
    }

    /** מחזיר את הטקסט אחרי לחיצה על ספרה: לחיצות חוזרות על אותו מקש מחליפות את האות האחרונה. */
    private fun tapText(cur: String, d: Int, max: Int): String {
        val set = HEB_TAP[d]
        val now = System.currentTimeMillis()
        val r = if (lastTapKey == d && now - lastTapAt < 1000 && cur.isNotEmpty()) {
            tapIndex = (tapIndex + 1) % set.length
            cur.dropLast(1) + set[tapIndex]
        } else {
            tapIndex = 0
            if (cur.length < max) cur + set[0] else cur
        }
        lastTapKey = d; lastTapAt = now
        return r
    }

    private fun multiTap(d: Int, field: Int) {
        if (field == 1) { typeChar('0' + d); return }
        editName = tapText(editName, d, 40); bump()
    }

    fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        val first = event.repeatCount == 0
        val n = when (screen) {
            Screen.LIST -> filtered().size; Screen.MENU -> menuItems().size
            Screen.DETAIL -> detailRows().size; else -> 0
        }
        val digit = when {
            keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
            keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> when (screen) {
                Screen.LIST -> if (n > 0) sel = (selected() - 1 + n) % n
                Screen.MENU -> menuSel = (menuSel - 1 + n) % n
                Screen.DETAIL -> if (n > 0) detailRow = (detailRow - 1 + n) % n
                Screen.EDIT -> editField = (editField + 1) % 2
                else -> {}
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> when (screen) {
                Screen.LIST -> if (n > 0) sel = (selected() + 1) % n
                Screen.MENU -> menuSel = (menuSel + 1) % n
                Screen.DETAIL -> if (n > 0) detailRow = (detailRow + 1) % n
                Screen.EDIT -> editField = (editField + 1) % 2
                else -> {}
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> if (first) when (screen) {
                Screen.LIST -> if (current() != null) { detailRow = 0; screen = Screen.DETAIL }
                Screen.DETAIL -> { if (detailRow > 0) dial(current()?.numbers?.getOrNull(detailRow - 1)) }
                Screen.MENU -> runMenu()
                Screen.EDIT -> editField = (editField + 1) % 2
                Screen.CONFIRM -> softLeftAction()
            }
            KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_F1, KeyEvent.KEYCODE_BUTTON_L1 -> if (first) softLeftAction()
            KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_F2, KeyEvent.KEYCODE_BUTTON_R1 -> if (first) back()
            KeyEvent.KEYCODE_CALL -> if (first) when (screen) {
                Screen.LIST -> dial(current()?.numbers?.firstOrNull())
                Screen.DETAIL -> dial(current()?.numbers?.getOrNull((detailRow - 1).coerceAtLeast(0)))
                else -> {}
            }
            KeyEvent.KEYCODE_DEL -> if (first) when (screen) {
                Screen.EDIT -> { if (editField == 0) editName = editName.dropLast(1) else editNumber = editNumber.dropLast(1) }
                else -> back()
            }
            else -> {
                if (!first) return true
                if (screen == Screen.EDIT) {
                    if (digit >= 0) multiTap(digit, editField)
                    else if (keyCode == KeyEvent.KEYCODE_STAR) typeChar('*')
                    else if (keyCode == KeyEvent.KEYCODE_POUND) typeChar('#')
                    else { val u = event.unicodeChar; if (u >= 32) typeChar(u.toChar()) }
                } else if (screen == Screen.LIST) {
                    // הקלדה ברשימה = חיפוש
                    if (digit >= 0) { search = tapText(search, digit, 30); sel = 0 }
                    else event.unicodeChar.takeIf { it >= 32 }?.toChar()?.let { search += it; sel = 0 }
                }
            }
        }
        bump()
        return true
    }
}

@Composable
fun Pro30Contacts(model: Pro30ContactsModel, modifier: Modifier = Modifier) {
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
                fun Img(res: Int, x: Float, y: Float, w: Float, h: Float) = Image(
                    painterResource(res), null, contentScale = ContentScale.FillBounds,
                    modifier = Modifier.offset(u(x), u(y)).size(u(w), u(h))
                )
                @Composable
                fun RowBox(i: Int, y: Float, on: Boolean, onTap: () -> Unit) = Box(
                    Modifier.offset(u(0f), u(y)).size(u(W), u(ROW_H)).background(if (on) SELECT else Color.Transparent)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTap() }
                )

                // שורת מצב וכותרת
                Box(Modifier.size(u(W), u(STATUS_H)).background(STATUS_BG))
                Img(status.batteryIcon, 3f, 2f, 27f, 16f)
                T("${status.batteryPercent}%", 32f, 0f, 32f, STATUS_H, 11f, TextAlign.Left, Color.White)
                status.signalIcon?.let { Img(it, 66f, 2f, 27f, 16f) }
                T(status.time, 187f, 0f, 50f, STATUS_H, 12f, TextAlign.Right, Color.White)
                Box(Modifier.offset(u(0f), u(STATUS_H)).size(u(W), u(TITLE_H)).background(TITLE_BG))
                T(model.title(), 0f, STATUS_H, W, TITLE_H, 16f, TextAlign.Center, Color.White)

                when {
                    model.isList() -> {
                        val rows = model.rows()
                        val s = model.selected()
                        val visible = ((SEARCH_Y - LIST_Y) / ROW_H).toInt()
                        val first = if (s < visible) 0 else s - visible + 1
                        if (rows.isEmpty()) T("אין אנשי קשר", 0f, LIST_Y, W, ROW_H * 2, 15f, TextAlign.Center, MUTED)
                        rows.drop(first).take(visible).forEachIndexed { k, c ->
                            val i = first + k
                            val y = LIST_Y + k * ROW_H
                            RowBox(i, y, i == s) { model.tapRow(i) }
                            Img(R.drawable.p30c_phone, 212f, y + 5f, 24f, 24f)
                            T(c.name.ifEmpty { c.numbers.firstOrNull() ?: "-" }, 8f, y, 198f, ROW_H, 15f, TextAlign.Right, TEXT)
                        }
                        // שורת חיפוש
                        Box(Modifier.offset(u(0f), u(SEARCH_Y)).size(u(W), u(ROW_H)).background(Color.White))
                        Img(R.drawable.p30c_search, 214f, SEARCH_Y + 7f, 20f, 20f)
                        val q = model.searchText()
                        T(if (q.isEmpty()) "הזן תו לחיפוש" else q, 8f, SEARCH_Y, 200f, ROW_H, 14f, TextAlign.Right, if (q.isEmpty()) MUTED else TEXT)
                    }
                    model.isDetail() -> {
                        val rows = model.detailRows()
                        val s = model.detailSel()
                        rows.forEachIndexed { i, (icon, text) ->
                            val y = LIST_Y + i * ROW_H
                            if (y + ROW_H > SOFT_Y) return@forEachIndexed
                            RowBox(i, y, i == s) {}
                            Img(icon, 212f, y + 5f, 24f, 24f)
                            T(text, 8f, y, 198f, ROW_H, 15f, TextAlign.Right, TEXT)
                        }
                    }
                    model.isMenu() -> {
                        val items = model.menuItems()
                        val s = model.menuSelected()
                        items.forEachIndexed { i, text ->
                            val y = LIST_Y + i * ROW_H
                            RowBox(i, y, i == s) { model.tapRow(i) }
                            T(text, 8f, y, 224f, ROW_H, 15f, TextAlign.Right, TEXT)
                        }
                    }
                    model.isEdit() -> {
                        val f = model.editField()
                        @Composable
                        fun Field(i: Int, label: String, value: String, icon: Int) {
                            val y = LIST_Y + 6f + i * 66f
                            Img(icon, 212f, y, 24f, 24f)
                            T(label, 8f, y, 198f, 24f, 13f, TextAlign.Right, MUTED)
                            Box(
                                Modifier.offset(u(8f), u(y + 26f)).size(u(224f), u(32f))
                                    .background(if (f == i) Color.White else Color(0xFFD6E4D4))
                            )
                            T(value + if (f == i) "|" else "", 12f, y + 26f, 216f, 32f, 15f, TextAlign.Right, TEXT)
                            if (f == i) Box(Modifier.offset(u(8f), u(y + 56f)).size(u(224f), u(2f)).background(SELECT))
                        }
                        Field(0, "שם", model.editName(), R.drawable.p30c_person)
                        Field(1, "נייד", model.editNumber(), R.drawable.p30c_mobile)
                    }
                    model.isConfirm() -> {
                        T("למחוק את", 0f, LIST_Y + 40f, W, 30f, 15f, TextAlign.Center, TEXT)
                        T(model.confirmName() + " ?", 0f, LIST_Y + 72f, W, 30f, 16f, TextAlign.Center, TEXT)
                    }
                }

                // הודעה
                model.message()?.let {
                    Box(Modifier.offset(u(0f), u(SOFT_Y - 36f)).size(u(W), u(36f)).background(Color(0xFF21394F)))
                    T(it, 6f, SOFT_Y - 36f, W - 12f, 36f, 12f, TextAlign.Center, Color.White)
                }

                // מקשים רכים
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
