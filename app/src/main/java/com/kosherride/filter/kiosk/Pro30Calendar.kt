package com.kosherride.filter.kiosk

import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlin.math.PI
import kotlin.math.cos

private enum class CalScreen { ROOT, MONTH, DAY, MENU, FORM, GOTO, CONFIRM, MOON }

private val HEB_TAP2 = arrayOf(" 0", ".-1", "דהו2", "אבג3", "מםנן4", "יכךל5", "זחט6", "רשת7", "צץק8", "סעפף9")
private val MONTHS = listOf("ינואר", "פברואר", "מרץ", "אפריל", "מאי", "יוני", "יולי", "אוגוסט", "ספטמבר", "אוקטובר", "נובמבר", "דצמבר")
private val DAY_LETTERS = listOf("א", "ב", "ג", "ד", "ה", "ו", "ש")
private val CELL_GREEN = Color(0xFF5ABE19)
private val CELL_ORANGE = Color(0xFFEF6100)
private val MARK = Color(0xFFFF8200)
private val GRID_LINE = Color(0xFFAEB8C2)

/** לוח שנה בסגנון הפרו 30: לוח רגיל ולוח עברי, משימות עם תזכורת, פרטי ירח ומעבר לתאריך. */
class Pro30CalendarModel(private val ctx: Context) {
    var visible by mutableStateOf(false)
    private var tick by mutableIntStateOf(0)
    private var screen by mutableStateOf(CalScreen.ROOT)
    private var rootSel by mutableIntStateOf(0)
    private var hebrew = false
    private var cursor by mutableStateOf(LocalDate.now())
    private var events by mutableStateOf(emptyList<CalEvent>())
    private var daySel by mutableIntStateOf(0)
    private var menuSel by mutableIntStateOf(0)
    private var menuFromDay = false
    private var message by mutableStateOf<String?>(null)
    // טופס
    private var fId = 0
    private var fTitle = ""
    private var fDate = LocalDate.now()
    private var fH = 9
    private var fM = 0
    private var fRep = 0
    private var fRow by mutableIntStateOf(0)
    private var dateBuf = ""
    private var timeBuf = ""
    private var gotoBuf = ""
    private var confirmAll = false
    private var lastTapKey = -1
    private var lastTapAt = 0L
    private var tapIndex = 0

    internal val rootItems = listOf("לוח שנה רגיל", "לוח השנה העברי")
    internal val menuItems = listOf("הצגה", "עריכה", "הוספת משימה", "מחיקה", "מחק הכל", "פרטי ירח", "מעבר לתאריך")
    private val zone = ZoneId.systemDefault()
    private val hebLocale = android.icu.util.ULocale("he_IL@calendar=hebrew;numbers=hebr")
    private val hebMonthFmt = android.icu.text.SimpleDateFormat("MMMM y", hebLocale)
    private val hebDayFmt = android.icu.text.SimpleDateFormat("d", hebLocale)
    private val hebFullFmt = android.icu.text.SimpleDateFormat("d MMMM y", hebLocale)

    internal fun tickRead() = tick
    private fun bump() { tick++ }
    private fun toDate(d: LocalDate) = Date.from(d.atStartOfDay(zone).toInstant())

    internal fun isRoot() = screen == CalScreen.ROOT
    internal fun isMonth() = screen == CalScreen.MONTH
    internal fun isDay() = screen == CalScreen.DAY
    internal fun isMenu() = screen == CalScreen.MENU
    internal fun isForm() = screen == CalScreen.FORM
    internal fun isGoto() = screen == CalScreen.GOTO
    internal fun isConfirm() = screen == CalScreen.CONFIRM
    internal fun isMoon() = screen == CalScreen.MOON
    internal fun rootSelected() = rootSel
    internal fun menuSelected() = menuSel
    internal fun message() = message
    internal fun formRow() = fRow
    internal fun confirmText() = if (confirmAll) "למחוק את כל המשימות?" else "למחוק את המשימה?"

    fun open() { events = CalendarStore.load(ctx); cursor = LocalDate.now(); screen = CalScreen.ROOT; rootSel = 0; message = null; visible = true; bump() }

    // ---- חישובי לוח ----
    internal data class Grid(val first: LocalDate, val len: Int, val startCol: Int)

    internal fun grid(): Grid {
        tick
        if (!hebrew) {
            val f = cursor.withDayOfMonth(1)
            return Grid(f, cursor.lengthOfMonth(), f.dayOfWeek.value % 7)
        }
        val cal = android.icu.util.Calendar.getInstance(hebLocale)
        cal.time = toDate(cursor)
        val dom = cal.get(android.icu.util.Calendar.DAY_OF_MONTH)
        val f = cursor.minusDays((dom - 1).toLong())
        return Grid(f, cal.getActualMaximum(android.icu.util.Calendar.DAY_OF_MONTH), f.dayOfWeek.value % 7)
    }
    internal fun cellLabel(d: LocalDate): String = if (hebrew) hebDayFmt.format(toDate(d)) else d.dayOfMonth.toString()
    internal fun dayLetters() = DAY_LETTERS
    internal fun today(): LocalDate = LocalDate.now()
    internal fun cursorDate(): LocalDate = cursor
    internal fun hasEvents(d: LocalDate) = CalendarStore.eventsOn(events, d).isNotEmpty()
    internal fun dayEvents(): List<CalEvent> { tick; return CalendarStore.eventsOn(events, cursor) }
    internal fun selectedEvent(): CalEvent? = dayEvents().getOrNull(daySel.coerceIn(0, (dayEvents().size - 1).coerceAtLeast(0)))
    internal fun daySelected() = daySel.coerceIn(0, (dayEvents().size - 1).coerceAtLeast(0))
    internal fun fmtDate(d: LocalDate) = "%02d/%02d/%04d".format(d.dayOfMonth, d.monthValue, d.year)
    internal fun timeText(e: CalEvent) = "%02d:%02d".format(e.h, e.m)

    internal fun title(): String = when (screen) {
        CalScreen.ROOT -> "לוח שנה"
        CalScreen.MONTH -> if (hebrew) hebMonthFmt.format(toDate(cursor)) else MONTHS[cursor.monthValue - 1] + " " + cursor.year
        CalScreen.DAY -> if (hebrew) hebFullFmt.format(toDate(cursor)) else fmtDate(cursor)
        CalScreen.MENU -> "אפשרויות"
        CalScreen.FORM -> "לוח שנה"
        CalScreen.GOTO -> "מעבר לתאריך"
        CalScreen.CONFIRM -> "מחיקה"
        CalScreen.MOON -> "פרטי ירח"
    }
    internal fun softLeft() = when (screen) {
        CalScreen.MONTH, CalScreen.DAY -> "אפשרויות"
        CalScreen.FORM -> "שמירה"
        else -> "אישור"
    }
    private fun canErase() = (screen == CalScreen.FORM && when (fRow) { 0 -> fTitle.isNotEmpty(); 1 -> dateBuf.isNotEmpty(); 2 -> timeBuf.isNotEmpty(); else -> false }) ||
        (screen == CalScreen.GOTO && gotoBuf.isNotEmpty())
    internal fun softRight() = if (canErase()) "מחק" else "חזרה"

    internal fun subtitleDate(): String = if (hebrew) fmtDate(cursor) else hebFullFmt.format(toDate(cursor))

    // טופס
    internal fun formValue(i: Int): String = when (i) {
        0 -> fTitle + "|"
        1 -> fmtDate(fDate)
        2 -> "%02d:%02d".format(fH, fM)
        else -> CalendarStore.repNames[fRep]
    }
    internal fun gotoText(): String = if (gotoBuf.isEmpty()) fmtDate(cursor) else gotoBuf.padStart(8, '0').let { "${it.substring(0, 2)}/${it.substring(2, 4)}/${it.substring(4, 8)}" }

    // ירח
    internal fun moonAge(): Double {
        val ms = cursor.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val days = (ms - 947182440000L) / 86400000.0
        return ((days % 29.530588853) + 29.530588853) % 29.530588853
    }
    internal fun moonLines(): List<String> {
        val a = moonAge()
        val name = when {
            a < 1.85 -> "מולד"; a < 5.54 -> "סהר מתמלא"; a < 9.23 -> "רבע ראשון"; a < 12.92 -> "ירח מתמלא"
            a < 16.61 -> "ירח מלא"; a < 20.30 -> "ירח מתמעט"; a < 23.99 -> "רבע אחרון"; a < 27.68 -> "סהר מתמעט"; else -> "מולד"
        }
        val ill = ((1 - cos(2 * PI * a / 29.530588853)) / 2 * 100).toInt()
        return listOf(name, "גיל הירח: %.1f ימים".format(a), "הארה: $ill%")
    }

    // ---- פעולות ----
    private fun persist() { CalendarStore.save(ctx, events); events.forEach { CalendarStore.schedule(ctx, it) } }

    private fun startForm(e: CalEvent?) {
        if (e == null) { fId = CalendarStore.nextId(events); fTitle = ""; fDate = cursor; fH = 9; fM = 0; fRep = 0 }
        else { fId = e.id; fTitle = e.title; fDate = e.date; fH = e.h; fM = e.m; fRep = e.rep }
        fRow = 0; dateBuf = ""; timeBuf = ""; screen = CalScreen.FORM; bump()
    }

    private fun saveForm() {
        val e = CalEvent(fId, fTitle.trim().ifEmpty { "ללא נושא" }, fDate, fH, fM, fRep)
        events = if (events.any { it.id == fId }) events.map { if (it.id == fId) e else it } else events + e
        persist(); cursor = fDate; screen = CalScreen.DAY; daySel = 0; bump()
    }

    private fun clampDate(buf: String): LocalDate {
        val p = buf.padStart(8, '0')
        val y = p.substring(4, 8).toInt().coerceIn(1970, 2100)
        val m = p.substring(2, 4).toInt().coerceIn(1, 12)
        val base = LocalDate.of(y, m, 1)
        return base.withDayOfMonth(p.substring(0, 2).toInt().coerceIn(1, base.lengthOfMonth()))
    }

    private fun tapText(d: Int) {
        val set = HEB_TAP2[d]
        val now = System.currentTimeMillis()
        if (lastTapKey == d && now - lastTapAt < 1000 && fTitle.isNotEmpty()) {
            tapIndex = (tapIndex + 1) % set.length
            fTitle = fTitle.dropLast(1) + set[tapIndex]
        } else { tapIndex = 0; if (fTitle.length < 40) fTitle += set[0] }
        lastTapKey = d; lastTapAt = now
    }

    private fun typeDigit(d: Int) {
        when (fRow) {
            0 -> tapText(d)
            1 -> { dateBuf = (dateBuf + d).takeLast(8); fDate = clampDate(dateBuf) }
            2 -> {
                timeBuf = (timeBuf + d).takeLast(4); val p = timeBuf.padStart(4, '0')
                fH = p.substring(0, 2).toInt().coerceAtMost(23); fM = p.substring(2, 4).toInt().coerceAtMost(59)
            }
        }
        bump()
    }

    private fun formChange(dir: Int) {
        when (fRow) {
            1 -> { fDate = fDate.plusDays(dir.toLong()); dateBuf = "" }
            2 -> { val t = (fH * 60 + fM + dir * 5 + 1440) % 1440; fH = t / 60; fM = t % 60; timeBuf = "" }
            3 -> fRep = (fRep + dir + 6) % 6
        }
        bump()
    }

    private fun move(days: Long) { cursor = cursor.plusDays(days); daySel = 0; bump() }

    private fun runMenu() {
        message = null
        when (menuSel) {
            0 -> { screen = CalScreen.DAY; if (!menuFromDay) daySel = 0 }
            1 -> {
                val list = dayEvents()
                when {
                    list.isEmpty() -> { message = "אין רשומות"; screen = if (menuFromDay) CalScreen.DAY else CalScreen.MONTH }
                    menuFromDay || list.size == 1 -> startForm(if (menuFromDay) selectedEvent() else list.first())
                    else -> { screen = CalScreen.DAY; daySel = 0 }
                }
            }
            2 -> startForm(null)
            3 -> if (selectedEvent() != null || dayEvents().size == 1) { confirmAll = false; screen = CalScreen.CONFIRM }
                 else { message = "אין רשומות"; screen = if (menuFromDay) CalScreen.DAY else CalScreen.MONTH }
            4 -> { confirmAll = true; screen = CalScreen.CONFIRM }
            5 -> screen = CalScreen.MOON
            6 -> { gotoBuf = ""; screen = CalScreen.GOTO }
        }
        bump()
    }

    private fun doDelete() {
        if (confirmAll) { events.forEach { CalendarStore.cancel(ctx, it) }; events = emptyList() }
        else selectedEvent()?.let { e -> CalendarStore.cancel(ctx, e); events = events.filter { it.id != e.id } }
        CalendarStore.save(ctx, events)
        daySel = 0; screen = if (menuFromDay) CalScreen.DAY else CalScreen.MONTH
    }

    private fun openMenu() { menuFromDay = screen == CalScreen.DAY; menuSel = 0; screen = CalScreen.MENU; bump() }

    private fun openRoot() {
        hebrew = rootSel == 1; cursor = LocalDate.now(); screen = CalScreen.MONTH; bump()
    }

    internal fun softLeftAction() {
        message = null
        when (screen) {
            CalScreen.ROOT -> openRoot()
            CalScreen.MONTH, CalScreen.DAY -> openMenu()
            CalScreen.MENU -> runMenu()
            CalScreen.FORM -> saveForm()
            CalScreen.GOTO -> { if (gotoBuf.isNotEmpty()) cursor = clampDate(gotoBuf); screen = CalScreen.MONTH }
            CalScreen.CONFIRM -> doDelete()
            CalScreen.MOON -> screen = CalScreen.MONTH
        }
        bump()
    }

    internal fun back() {
        message = null
        if (canErase()) { erase(); bump(); return }
        when (screen) {
            CalScreen.ROOT -> visible = false
            CalScreen.MONTH -> screen = CalScreen.ROOT
            CalScreen.DAY -> screen = CalScreen.MONTH
            CalScreen.MENU -> screen = if (menuFromDay) CalScreen.DAY else CalScreen.MONTH
            CalScreen.FORM -> screen = if (menuFromDay) CalScreen.DAY else CalScreen.MONTH
            CalScreen.GOTO, CalScreen.MOON -> screen = CalScreen.MONTH
            CalScreen.CONFIRM -> screen = if (menuFromDay) CalScreen.DAY else CalScreen.MONTH
        }
        bump()
    }

    private fun erase() {
        when (screen) {
            CalScreen.FORM -> when (fRow) {
                0 -> fTitle = fTitle.dropLast(1)
                1 -> { dateBuf = dateBuf.dropLast(1); fDate = clampDate(dateBuf) }
                2 -> { timeBuf = timeBuf.dropLast(1); val p = timeBuf.padStart(4, '0'); fH = p.substring(0, 2).toInt(); fM = p.substring(2, 4).toInt() }
            }
            CalScreen.GOTO -> gotoBuf = gotoBuf.dropLast(1)
            else -> {}
        }
    }

    internal fun tapRoot(i: Int) { rootSel = i; openRoot() }
    internal fun tapMenu(i: Int) { menuSel = i; runMenu() }
    internal fun tapCell(d: LocalDate) { if (d == cursor) { screen = CalScreen.DAY; daySel = 0 } else cursor = d; bump() }
    internal fun tapEvent(i: Int) { daySel = i; startForm(dayEvents().getOrNull(i)) }
    internal fun tapForm(i: Int) { fRow = i; bump() }
    internal fun addNew() { menuFromDay = true; startForm(null) }

    fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        val first = event.repeatCount == 0
        val digit = when {
            keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
            keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (digit >= 0) {
            if (first) when (screen) {
                CalScreen.FORM -> typeDigit(digit)
                CalScreen.GOTO -> gotoBuf = (gotoBuf + digit).takeLast(8)
                else -> {}
            }
            bump(); return true
        }
        val up = keyCode == KeyEvent.KEYCODE_DPAD_UP
        val down = keyCode == KeyEvent.KEYCODE_DPAD_DOWN
        val left = keyCode == KeyEvent.KEYCODE_DPAD_LEFT
        val right = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        when {
            up || down || left || right -> when (screen) {
                CalScreen.ROOT -> if (up || down) rootSel = (rootSel + (if (up) 1 else -1) + rootItems.size) % rootItems.size
                CalScreen.MONTH -> move(if (up) -7L else if (down) 7L else if (left) 1L else -1L)
                CalScreen.DAY -> {
                    val n = dayEvents().size
                    if (n > 0) { if (up) daySel = (daySelected() - 1 + n) % n else if (down) daySel = (daySelected() + 1) % n }
                    if (left && first) move(1) else if (right && first) move(-1)
                }
                CalScreen.MENU -> if (up || down) menuSel = (menuSel + (if (up) -1 else 1) + menuItems.size) % menuItems.size
                CalScreen.FORM -> if (up) fRow = (fRow + 3) % 4 else if (down) fRow = (fRow + 1) % 4 else formChange(if (left) -1 else 1)
                else -> {}
            }
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                keyCode == KeyEvent.KEYCODE_BUTTON_A -> if (first) when (screen) {
                CalScreen.ROOT -> openRoot()
                CalScreen.MONTH -> { screen = CalScreen.DAY; daySel = 0 }
                CalScreen.DAY -> if (dayEvents().isEmpty()) addNew() else { menuFromDay = true; startForm(selectedEvent()) }
                else -> softLeftAction()
            }
            keyCode == KeyEvent.KEYCODE_SOFT_LEFT || keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_F1 ||
                keyCode == KeyEvent.KEYCODE_BUTTON_L1 -> if (first) softLeftAction()
            keyCode == KeyEvent.KEYCODE_SOFT_RIGHT || keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_F2 ||
                keyCode == KeyEvent.KEYCODE_BUTTON_R1 -> if (first) back()
            keyCode == KeyEvent.KEYCODE_DEL -> if (first) when (screen) {
                CalScreen.FORM -> when (fRow) {
                    0 -> if (fTitle.isNotEmpty()) fTitle = fTitle.dropLast(1) else back()
                    1 -> if (dateBuf.isNotEmpty()) { dateBuf = dateBuf.dropLast(1); fDate = clampDate(dateBuf) } else back()
                    2 -> if (timeBuf.isNotEmpty()) { timeBuf = timeBuf.dropLast(1); val p = timeBuf.padStart(4, '0'); fH = p.substring(0, 2).toInt(); fM = p.substring(2, 4).toInt() } else back()
                    else -> back()
                }
                CalScreen.GOTO -> if (gotoBuf.isNotEmpty()) gotoBuf = gotoBuf.dropLast(1) else back()
                else -> back()
            }
            keyCode == KeyEvent.KEYCODE_POUND -> if (first && screen == CalScreen.MONTH) { cursor = LocalDate.now() }
            else -> {}
        }
        bump()
        return true
    }
}

@Composable
fun Pro30Calendar(model: Pro30CalendarModel, modifier: Modifier = Modifier) {
    model.tickRead()
    P30Screen(modifier, model.title(), model.softLeft(), model.softRight(), model::softLeftAction, model::back) { d ->
        when {
            model.isRoot() -> model.rootItems.forEachIndexed { i, text ->
                val y = PLIST_Y + i * PROW_H
                d.RowBox(y, i == model.rootSelected()) { model.tapRoot(i) }
                d.T(text, 8f, y, 224f, PROW_H, 15f, TextAlign.Right, PTEXT)
            }
            model.isMonth() -> {
                val g = model.grid()
                val rows = (g.startCol + g.len + 6) / 7
                val x0 = 4.5f; val y0 = 72f; val cw = 33f; val ch = 36f
                DAY_HEAD.forEachIndexed { c, _ ->
                    d.T(model.dayLetters()[6 - c], x0 + c * cw, 54f, cw, 16f, 12f, TextAlign.Center, Color(0xFF004C9C))
                }
                d.Fill(x0 - 0.5f, y0 - 0.5f, cw * 7 + 1f, rows * ch + 1f, GRID_LINE)
                for (i in 0 until g.len) {
                    val date = g.first.plusDays(i.toLong())
                    val idx = g.startCol + i
                    val col = 6 - idx % 7
                    val row = idx / 7
                    val x = x0 + col * cw; val y = y0 + row * ch
                    val sel = date == model.cursorDate()
                    val tod = date == model.today()
                    val bg = if (sel) CELL_GREEN else if (tod) CELL_ORANGE else Color.White
                    d.Fill(x + 0.5f, y + 0.5f, cw - 1f, ch - 1f, bg)
                    if (model.hasEvents(date)) d.Fill(x + cw - 9f, y + 1f, 8f, 8f, MARK)
                    d.Tap(x, y, cw, ch) { model.tapCell(date) }
                    d.T(model.cellLabel(date), x, y, cw, ch, 14f, TextAlign.Center, if (sel || tod) Color.White else PTEXT)
                }
            }
            model.isDay() -> {
                d.T(model.subtitleDate(), 0f, PLIST_Y, PW, 22f, 11f, TextAlign.Center, PMUTED)
                val list = model.dayEvents()
                if (list.isEmpty()) {
                    d.T("אין רשומות", 0f, PLIST_Y + 50f, PW, 30f, 16f, TextAlign.Center, PTEXT)
                    d.T("לחץ כדי ליצור לוח זמנים חדש", 0f, PLIST_Y + 80f, PW, 30f, 12f, TextAlign.Center, PMUTED)
                } else {
                    val s = model.daySelected()
                    val vis = ((PSOFT_Y - PLIST_Y - 22f) / PROW_H).toInt()
                    val first = if (s < vis) 0 else s - vis + 1
                    list.drop(first).take(vis).forEachIndexed { k, e ->
                        val i = first + k
                        val y = PLIST_Y + 22f + k * PROW_H
                        d.RowBox(y, i == s) { model.tapEvent(i) }
                        d.T(model.timeText(e), 170f, y, 66f, PROW_H, 15f, TextAlign.Right, PTEXT)
                        d.T(e.title, 6f, y, 160f, PROW_H, 14f, TextAlign.Right, PTEXT)
                    }
                }
            }
            model.isMenu() -> {
                val vis = ((PSOFT_Y - PLIST_Y) / PROW_H).toInt()
                val s = model.menuSelected()
                val first = if (s < vis) 0 else s - vis + 1
                model.menuItems.drop(first).take(vis).forEachIndexed { k, text ->
                    val y = PLIST_Y + k * PROW_H
                    d.RowBox(y, first + k == s) { model.tapMenu(first + k) }
                    d.T(text, 8f, y, 224f, PROW_H, 15f, TextAlign.Right, PTEXT)
                }
            }
            model.isForm() -> {
                val labels = listOf("נושא", "תאריך", "שעה", "חזרה")
                labels.forEachIndexed { i, text ->
                    val y = PLIST_Y + i * 40f
                    d.RowBox(y, i == model.formRow()) { model.tapForm(i) }
                    d.T(text, 170f, y, 66f, 40f, 14f, TextAlign.Right, PTEXT)
                    d.T(model.formValue(i), 6f, y, 160f, 40f, 14f, TextAlign.Left, PTEXT)
                }
            }
            model.isGoto() -> {
                d.T("הקלד תאריך", 0f, PLIST_Y + 20f, PW, 30f, 14f, TextAlign.Center, PMUTED)
                d.T(model.gotoText(), 0f, PLIST_Y + 60f, PW, 44f, 28f, TextAlign.Center, PTEXT)
            }
            model.isConfirm() -> d.T(model.confirmText(), 0f, PLIST_Y + 50f, PW, 40f, 16f, TextAlign.Center, PTEXT)
            model.isMoon() -> model.moonLines().forEachIndexed { i, text ->
                d.T(text, 8f, PLIST_Y + 10f + i * PROW_H, 224f, PROW_H, 16f, TextAlign.Center, PTEXT)
            }
        }
        model.message()?.let {
            d.Fill(0f, PSOFT_Y - 36f, PW, 36f, Color(0xFF21394F))
            d.T(it, 6f, PSOFT_Y - 36f, PW - 12f, 36f, 12f, TextAlign.Center, Color.White)
        }
    }
}

private val DAY_HEAD = List(7) { it }
