package com.kosherride.filter.kiosk

import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import com.kosherride.filter.R
import kotlinx.coroutines.delay

private enum class KScreen { ROOT, ALARMS, MENU, EDIT, STOPWATCH }

/** שעון מעורר + שעון עצר בסגנון הפרו 30. */
class Pro30ClockModel(private val ctx: Context) {
    var visible by mutableStateOf(false)
    private var tick by mutableIntStateOf(0)
    private var screen by mutableStateOf(KScreen.ROOT)
    private var rootSel by mutableIntStateOf(0)
    private var alarms by mutableStateOf(emptyList<Alarm>())
    private var sel by mutableIntStateOf(0)          // 0 = הוספה
    private var menuSel by mutableIntStateOf(0)
    // עריכה
    private var editId = 0
    private var eh = 7
    private var em = 0
    private var erep = 0
    private var eon = true
    private var erow by mutableIntStateOf(0)
    private var buf = ""
    // שעון עצר
    private var running by mutableStateOf(false)
    private var startAt = 0L
    private var accum = 0L
    private var laps = mutableListOf<Long>()

    internal val rootItems = listOf("שעון מעורר", "שעון עצר")
    internal fun tickRead() = tick
    private fun bump() { tick++ }
    internal fun tickBump() { tick++ }

    internal fun isRoot() = screen == KScreen.ROOT
    internal fun isAlarms() = screen == KScreen.ALARMS
    internal fun isMenu() = screen == KScreen.MENU
    internal fun isEdit() = screen == KScreen.EDIT
    internal fun isStopwatch() = screen == KScreen.STOPWATCH
    internal fun rootSelected() = rootSel
    internal fun alarmList(): List<Alarm> { tick; return alarms }
    internal fun selected() = sel.coerceIn(0, alarms.size)
    internal fun menuItems(): List<String> {
        val a = current()
        val toneName = AlarmStore.tones(ctx).firstOrNull { it.second == (a?.tone ?: "") }?.first ?: "ברירת מחדל"
        return listOf("עריכה", if (a?.on == true) "כיבוי" else "הפעלה", "חזרה על הצלצול: ${a?.snooze ?: 5} דק'", "רינגטון: $toneName", "מחיקה")
    }
    internal fun menuSelected() = menuSel
    internal fun editRow() = erow
    internal fun editTime() = "%02d:%02d".format(eh, em)
    internal fun editRep() = AlarmStore.repNames[erep]
    internal fun editOn() = eon
    internal fun repName(a: Alarm) = AlarmStore.repNames[a.rep]
    internal fun time(a: Alarm) = "%02d:%02d".format(a.h, a.m)
    internal fun isRunning() = running
    internal fun lapList(): List<Long> = laps
    internal fun elapsed(): Long = accum + if (running) SystemClock.elapsedRealtime() - startAt else 0L
    internal fun stopwatchText(ms: Long): String = "%02d:%02d.%02d".format(ms / 60000, (ms / 1000) % 60, (ms / 10) % 100)
    private fun current(): Alarm? = if (selected() == 0) null else alarms.getOrNull(selected() - 1)

    internal fun title() = when (screen) {
        KScreen.ROOT -> "שעון"; KScreen.ALARMS -> "שעון מעורר"; KScreen.MENU -> "אפשרויות"
        KScreen.EDIT -> "עריכת שעון מעורר"; KScreen.STOPWATCH -> "שעון עצר"
    }
    internal fun softLeft() = when (screen) {
        KScreen.ALARMS -> if (selected() == 0) "הוסף" else "אפשרויות"
        KScreen.EDIT -> "שמור"
        KScreen.STOPWATCH -> if (running) "עצור" else "התחל"
        else -> "אישור"
    }
    internal fun softRight() = if (screen == KScreen.EDIT) (if (buf.isNotEmpty()) "מחק" else "ביטול") else "חזרה"

    fun open() { screen = KScreen.ROOT; rootSel = 0; alarms = AlarmStore.load(ctx); visible = true; bump() }

    private fun persist() { AlarmStore.save(ctx, alarms); alarms.forEach { AlarmStore.schedule(ctx, it) }; bump() }

    private fun startEdit(a: Alarm?) {
        if (a == null) { editId = AlarmStore.nextId(alarms); eh = 7; em = 0; erep = 0; eon = true }
        else { editId = a.id; eh = a.h; em = a.m; erep = a.rep; eon = a.on }
        erow = 0; buf = ""; screen = KScreen.EDIT; bump()
    }

    private fun saveEdit() {
        val old = alarms.find { it.id == editId }
        val a = Alarm(editId, eh, em, eon, erep, old?.snooze ?: 5, old?.tone ?: "")
        alarms = if (alarms.any { it.id == editId }) alarms.map { if (it.id == editId) a else it } else alarms + a
        persist()
        screen = KScreen.ALARMS; sel = alarms.indexOfFirst { it.id == editId } + 1
        bump()
    }

    private fun typeDigit(c: Char) {
        buf = (buf + c).takeLast(4)
        val p = buf.padStart(4, '0')
        eh = p.substring(0, 2).toInt().coerceAtMost(23)
        em = p.substring(2, 4).toInt().coerceAtMost(59)
        bump()
    }

    private fun runMenu() {
        val a = current()
        when (menuSel) {
            0 -> { startEdit(a); return }
            1 -> if (a != null) { alarms = alarms.map { if (it.id == a.id) it.copy(on = !it.on) else it }; persist() }
            2 -> if (a != null) {
                val opts = listOf(5, 10, 15, 20)
                val nx = opts[(opts.indexOf(a.snooze) + 1).mod(opts.size)]
                alarms = alarms.map { if (it.id == a.id) it.copy(snooze = nx) else it }; persist(); return
            }
            3 -> if (a != null) {
                val t = AlarmStore.tones(ctx)
                val nx = t[(t.indexOfFirst { it.second == a.tone } + 1).mod(t.size)].second
                alarms = alarms.map { if (it.id == a.id) it.copy(tone = nx) else it }; persist(); return
            }
            4 -> if (a != null) { AlarmStore.cancel(ctx, a); alarms = alarms.filter { it.id != a.id }; AlarmStore.save(ctx, alarms); sel = 0 }
        }
        screen = KScreen.ALARMS; bump()
    }

    private fun toggleStopwatch() {
        if (running) { accum += SystemClock.elapsedRealtime() - startAt; running = false }
        else { startAt = SystemClock.elapsedRealtime(); running = true }
        bump()
    }

    internal fun softLeftAction() {
        when (screen) {
            KScreen.ROOT -> openRoot()
            KScreen.ALARMS -> if (selected() == 0) startEdit(null) else { menuSel = 0; screen = KScreen.MENU }
            KScreen.MENU -> runMenu()
            KScreen.EDIT -> saveEdit()
            KScreen.STOPWATCH -> toggleStopwatch()
        }
        bump()
    }

    private fun openRoot() {
        when (rootSel) {
            0 -> { alarms = AlarmStore.load(ctx); sel = 0; screen = KScreen.ALARMS }
            1 -> screen = KScreen.STOPWATCH
        }
        bump()
    }

    internal fun back() {
        when (screen) {
            KScreen.ROOT -> visible = false
            KScreen.ALARMS, KScreen.STOPWATCH -> screen = KScreen.ROOT
            KScreen.MENU -> screen = KScreen.ALARMS
            KScreen.EDIT -> if (buf.isNotEmpty()) { buf = buf.dropLast(1); val p = buf.padStart(4, '0'); eh = p.substring(0, 2).toInt(); em = p.substring(2, 4).toInt() } else screen = KScreen.ALARMS
        }
        bump()
    }

    internal fun tapRow(i: Int) {
        when (screen) {
            KScreen.ROOT -> { rootSel = i; openRoot() }
            KScreen.ALARMS -> { sel = i; if (i == 0) startEdit(null) else startEdit(alarms.getOrNull(i - 1)) }
            KScreen.MENU -> { menuSel = i; runMenu() }
            KScreen.EDIT -> erow = i
            else -> {}
        }
        bump()
    }

    private fun editChange(dir: Int) {
        when (erow) {
            1 -> erep = (erep + dir + 3) % 3
            2 -> eon = !eon
            0 -> { eh = (eh + dir + 24) % 24; buf = "" }
        }
        bump()
    }

    fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        val first = event.repeatCount == 0
        val n = when (screen) {
            KScreen.ROOT -> rootItems.size; KScreen.ALARMS -> alarms.size + 1; KScreen.MENU -> 5; KScreen.EDIT -> 3; else -> 0
        }
        val digit = when {
            keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + (keyCode - KeyEvent.KEYCODE_0)
            keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> '0' + (keyCode - KeyEvent.KEYCODE_NUMPAD_0)
            else -> null
        }
        if (digit != null) {
            if (first && screen == KScreen.EDIT) { erow = 0; typeDigit(digit) }
            bump(); return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (n > 0) when (screen) {
                KScreen.ROOT -> rootSel = (rootSel - 1 + n) % n
                KScreen.ALARMS -> sel = (selected() - 1 + n) % n
                KScreen.MENU -> menuSel = (menuSel - 1 + n) % n
                KScreen.EDIT -> erow = (erow - 1 + n) % n
                else -> {}
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (n > 0) when (screen) {
                KScreen.ROOT -> rootSel = (rootSel + 1) % n
                KScreen.ALARMS -> sel = (selected() + 1) % n
                KScreen.MENU -> menuSel = (menuSel + 1) % n
                KScreen.EDIT -> erow = (erow + 1) % n
                KScreen.STOPWATCH -> if (first && running) { laps.add(0, elapsed()); if (laps.size > 6) laps.removeAt(laps.size - 1) }
                else -> {}
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (first && screen == KScreen.EDIT) editChange(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (first && screen == KScreen.EDIT) editChange(1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> if (first) when (screen) {
                KScreen.ROOT -> openRoot()
                KScreen.ALARMS -> if (selected() == 0) startEdit(null) else startEdit(current())
                KScreen.MENU -> runMenu()
                KScreen.EDIT -> saveEdit()
                KScreen.STOPWATCH -> toggleStopwatch()
            }
            KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_F1, KeyEvent.KEYCODE_BUTTON_L1 -> if (first) softLeftAction()
            KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_F2, KeyEvent.KEYCODE_BUTTON_R1 -> if (first) back()
            KeyEvent.KEYCODE_DEL -> if (first) when (screen) {
                KScreen.EDIT -> if (buf.isNotEmpty()) { buf = buf.dropLast(1); val p = buf.padStart(4, '0'); eh = p.substring(0, 2).toInt(); em = p.substring(2, 4).toInt() } else back()
                KScreen.STOPWATCH -> if (!running) { accum = 0; laps.clear() } else back()
                else -> back()
            }
            else -> {}
        }
        bump()
        return true
    }
}

@Composable
fun Pro30Clock(model: Pro30ClockModel, modifier: Modifier = Modifier) {
    model.tickRead()
    val running = model.isRunning()
    LaunchedEffect(running, model.isStopwatch()) {
        while (running && model.isStopwatch()) { delay(50); model.tickBump() }
    }
    P30Screen(modifier, model.title(), model.softLeft(), model.softRight(), model::softLeftAction, model::back) { d ->
        when {
            model.isRoot() -> model.rootItems.forEachIndexed { i, text ->
                val y = PLIST_Y + i * PROW_H
                d.RowBox(y, i == model.rootSelected()) { model.tapRow(i) }
                d.T(text, 8f, y, 224f, PROW_H, 15f, TextAlign.Right, PTEXT)
            }
            model.isAlarms() -> {
                val rows = model.alarmList()
                val s = model.selected()
                val visible = ((PSOFT_Y - PLIST_Y) / PROW_H).toInt()
                val first = if (s < visible) 0 else s - visible + 1
                (0..rows.size).drop(first).take(visible).forEachIndexed { k, i ->
                    val y = PLIST_Y + k * PROW_H
                    d.RowBox(y, i == s) { model.tapRow(i) }
                    if (i == 0) d.T("הוסף שעון מעורר", 8f, y, 224f, PROW_H, 15f, TextAlign.Right, PTEXT)
                    else {
                        val a = rows[i - 1]
                        d.Img(if (a.on) R.drawable.p30s_check_on else R.drawable.p30s_check_off, 212f, y + 5f, 24f, 24f)
                        d.T(model.time(a), 120f, y, 86f, PROW_H, 17f, TextAlign.Right, PTEXT)
                        d.T(model.repName(a), 6f, y, 110f, PROW_H, 12f, TextAlign.Left, PMUTED)
                    }
                }
            }
            model.isMenu() -> model.menuItems().forEachIndexed { i, text ->
                val y = PLIST_Y + i * PROW_H
                d.RowBox(y, i == model.menuSelected()) { model.tapRow(i) }
                d.T(text, 8f, y, 224f, PROW_H, 15f, TextAlign.Right, PTEXT)
            }
            model.isEdit() -> {
                val labels = listOf("שעה", "חזרה", "פעיל")
                val values = listOf(model.editTime(), model.editRep(), if (model.editOn()) "כן" else "לא")
                labels.forEachIndexed { i, text ->
                    val y = PLIST_Y + i * (PROW_H + 6f)
                    d.RowBox(y, i == model.editRow()) { model.tapRow(i) }
                    d.T(text, 8f, y, 100f, PROW_H, 15f, TextAlign.Right, PTEXT)
                    d.T(values[i], 8f, y, 224f, PROW_H, if (i == 0) 20f else 15f, TextAlign.Left, PTEXT)
                }
            }
            model.isStopwatch() -> {
                d.T(model.stopwatchText(model.elapsed()), 0f, PLIST_Y + 12f, PW, 50f, 38f, TextAlign.Center, PTEXT)
                model.lapList().forEachIndexed { i, ms ->
                    d.T("${model.lapList().size - i}.  " + model.stopwatchText(ms), 0f, PLIST_Y + 74f + i * 24f, PW, 24f, 15f, TextAlign.Center, PMUTED)
                }
            }
        }
    }
}
