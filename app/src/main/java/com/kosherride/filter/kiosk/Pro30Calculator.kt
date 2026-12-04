package com.kosherride.filter.kiosk

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import java.math.BigDecimal
import java.math.MathContext

private val CALC_BG = Color(0xFFE6E6E6)
private val DISPLAY_BG = Color(0xFFF7F7F7)
private val ORANGE = Color(0xFFF29A1F)
private val ORANGE_ON = Color(0xFFC46F00)
private val GREEN = Color(0xFF43A047)
private val SOFT_BLUE = Color(0xFF3F6FA8)

/** מחשבון בסגנון הפרו 30: חצים = פעולות, אמצע = "=", ספרות מקלדת, * = נקודה. */
class Pro30CalcModel {
    var visible by mutableStateOf(false)
    private var tick by mutableIntStateOf(0)
    private var cur by mutableStateOf("0")
    private var acc: Double? = null
    private var op: Char? = null
    private var fresh = true
    private var error = false
    private var menu by mutableStateOf(false)
    private var menuSel by mutableIntStateOf(0)

    internal fun tickRead() = tick
    internal fun display(): String = if (error) "שגיאה" else cur
    internal fun pending(): String = if (acc != null && op != null) fmt(acc!!) + " " + op else ""
    internal fun activeOp(): Char? = op
    internal fun isMenu() = menu
    internal fun menuItems() = listOf("נקה הכל", "הפוך סימן", "מחק ספרה")
    internal fun menuSelected() = menuSel

    fun open() { clear(); visible = true }

    private fun fmt(r: Double): String {
        if (r.isNaN() || r.isInfinite()) return "שגיאה"
        if (r == Math.floor(r) && Math.abs(r) < 1e12) return r.toLong().toString()
        return BigDecimal(r).round(MathContext(10)).stripTrailingZeros().toPlainString()
    }

    private fun value(): Double = cur.toDoubleOrNull() ?: 0.0

    internal fun clear() { cur = "0"; acc = null; op = null; fresh = true; error = false; menu = false; tick++ }

    internal fun digit(c: Char) {
        if (error) clear()
        if (fresh) { cur = c.toString(); fresh = false }
        else if (cur == "0") cur = c.toString()
        else if (cur.length < 12) cur += c
        tick++
    }

    internal fun dot() {
        if (error) clear()
        if (fresh) { cur = "0."; fresh = false } else if ('.' !in cur) cur += "."
        tick++
    }

    private fun compute(a: Double, o: Char, b: Double): Double? = when (o) {
        '+' -> a + b; '-' -> a - b; '×' -> a * b
        '÷' -> if (b == 0.0) null else a / b
        else -> b
    }

    internal fun operator(o: Char) {
        if (error) return
        if (op != null && !fresh) {
            val r = compute(acc ?: 0.0, op!!, value())
            if (r == null) { error = true; acc = null; op = null; fresh = true; tick++; return }
            acc = r; cur = fmt(r)
        } else if (acc == null || op == null) acc = value()
        op = o; fresh = true; tick++
    }

    internal fun equals() {
        if (error) { clear(); return }
        val o = op ?: return
        val r = compute(acc ?: 0.0, o, value())
        if (r == null) { error = true } else cur = fmt(r)
        acc = null; op = null; fresh = true; tick++
    }

    internal fun backspace() {
        if (error) { clear(); return }
        if (!fresh && cur.length > 1) cur = cur.dropLast(1) else { cur = "0"; fresh = true }
        tick++
    }

    private fun negate() { if (cur != "0" && !error) cur = if (cur.startsWith("-")) cur.drop(1) else "-$cur"; tick++ }

    private fun runMenu() {
        when (menuSel) { 0 -> clear(); 1 -> negate(); 2 -> backspace() }
        menu = false; tick++
    }

    internal fun softLeft() { if (menu) runMenu() else { menuSel = 0; menu = true; tick++ } }
    internal fun tapMenu(i: Int) { menuSel = i; runMenu() }
    internal fun canErase() = !menu && (error || (!fresh && cur != "0"))
    internal fun back() { if (menu) { menu = false; tick++ } else if (canErase()) backspace() else visible = false }

    fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        val first = event.repeatCount == 0
        val uni = event.unicodeChar
        when {
            keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 && !menu -> if (first) digit('0' + (keyCode - KeyEvent.KEYCODE_0))
            keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 && !menu -> if (first) digit('0' + (keyCode - KeyEvent.KEYCODE_NUMPAD_0))
            keyCode == KeyEvent.KEYCODE_STAR || keyCode == KeyEvent.KEYCODE_NUMPAD_DOT || keyCode == KeyEvent.KEYCODE_PERIOD -> if (first && !menu) dot()
            keyCode == KeyEvent.KEYCODE_POUND -> if (first && !menu) negate()
            keyCode == KeyEvent.KEYCODE_NUMPAD_ADD -> if (first) operator('+')
            keyCode == KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> if (first) operator('-')
            keyCode == KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> if (first) operator('×')
            keyCode == KeyEvent.KEYCODE_NUMPAD_DIVIDE -> if (first) operator('÷')
            keyCode == KeyEvent.KEYCODE_DPAD_UP -> if (menu) menuSel = (menuSel - 1 + 3) % 3 else if (first) operator('+')
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> if (menu) menuSel = (menuSel + 1) % 3 else if (first) operator('-')
            keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> if (first && !menu) operator('×')
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> if (first && !menu) operator('÷')
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                keyCode == KeyEvent.KEYCODE_BUTTON_A -> if (first) { if (menu) runMenu() else equals() }
            keyCode == KeyEvent.KEYCODE_SOFT_LEFT || keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_F1 ||
                keyCode == KeyEvent.KEYCODE_BUTTON_L1 -> if (first) softLeft()
            keyCode == KeyEvent.KEYCODE_SOFT_RIGHT || keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_F2 ||
                keyCode == KeyEvent.KEYCODE_BUTTON_R1 -> if (first) back()
            keyCode == KeyEvent.KEYCODE_DEL -> if (first) { if (menu) back() else backspace() } else if (!menu) clear()
            uni != 0 && uni.toChar() in "0123456789" && !menu -> if (first) digit(uni.toChar())
            else -> {}
        }
        tick++
        return true
    }
}

@Composable
fun Pro30Calculator(model: Pro30CalcModel, modifier: Modifier = Modifier) {
    model.tickRead()
    P30Screen(modifier, null, if (model.isMenu()) "אישור" else "אפשרויות", if (model.canErase()) "מחק" else "חזרה", model::softLeft, model::back, CALC_BG, SOFT_BLUE) { d ->
        // מסך התצוגה
        d.Fill(8f, 26f, 224f, 70f, DISPLAY_BG)
        d.T(model.pending(), 12f, 28f, 216f, 18f, 12f, TextAlign.Left, PMUTED)
        val text = model.display()
        val size = if (text.length > 10) 24f else 34f
        d.T(text, 12f, 48f, 216f, 44f, size, TextAlign.Right, PTEXT)

        @Composable
        fun Btn(cx: Float, cy: Float, label: String, color: Color, on: Boolean, tap: () -> Unit) {
            val s = 46f
            Box(
                Modifier.offset(d.u(cx - s / 2), d.u(cy - s / 2)).size(d.u(s), d.u(s))
                    .clip(RoundedCornerShape(d.u(10f)))
                    .background(if (on) ORANGE_ON else color)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { tap() },
                contentAlignment = Alignment.Center
            ) {}
            d.T(label, cx - s / 2, cy - s / 2, s, s, 26f, TextAlign.Center, Color.White)
        }
        val cx = 120f; val cy = 190f; val step = 52f
        Btn(cx, cy - step, "+", ORANGE, model.activeOp() == '+') { model.operator('+') }
        Btn(cx, cy + step, "−", ORANGE, model.activeOp() == '-') { model.operator('-') }
        Btn(cx - step, cy, "×", ORANGE, model.activeOp() == '×') { model.operator('×') }
        Btn(cx + step, cy, "÷", ORANGE, model.activeOp() == '÷') { model.operator('÷') }
        Btn(cx, cy, "=", GREEN, false) { model.equals() }

        if (model.isMenu()) {
            val items = model.menuItems()
            val top = PSOFT_Y - items.size * PROW_H
            d.Fill(0f, top, PW, items.size * PROW_H, PLIST_BG)
            items.forEachIndexed { i, t ->
                val y = top + i * PROW_H
                d.RowBox(y, i == model.menuSelected()) { model.tapMenu(i) }
                d.T(t, 8f, y, 224f, PROW_H, 15f, TextAlign.Right, PTEXT)
            }
        }
    }
}
