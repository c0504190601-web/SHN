package com.kosherride.filter.kiosk

import android.content.Context
import androidx.annotation.DrawableRes
import com.kosherride.filter.R

/** משבצת בתפריט הקיוסק: אייקון קבוע, והאפליקציה שנפתחת ממנו נקבעת ע"י המנהל. */
data class MenuSlot(
    val id: String,
    val title: String,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int
)

/** 12 המשבצות לפי הסדר על המסך (שורה אחר שורה, משמאל לימין) והשיוך שלהן לאפליקציות. */
class MenuStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("kosherride_menu", Context.MODE_PRIVATE)

    fun packageFor(slot: MenuSlot): String? = sp.getString(slot.id, null)

    fun assign(slot: MenuSlot, pkg: String?) {
        sp.edit().apply { if (pkg == null) remove(slot.id) else putString(slot.id, pkg) }.apply()
    }

    /** מגע במסך התפריט (ברירת מחדל: פעיל). כשכבוי — רק מקשים. */
    var touchEnabled: Boolean
        get() = sp.getBoolean("opt_touch", true)
        set(v) { sp.edit().putBoolean("opt_touch", v).apply() }

    /** תריס ההתראות חסום תמיד, גם מחוץ לקיוסק (ברירת מחדל: חסום). */
    var noShade: Boolean
        get() = sp.getBoolean("opt_noShade", true)
        set(v) { sp.edit().putBoolean("opt_noShade", v).apply() }

    fun assignedPackages(): Set<String> = (SLOTS + SHORTCUTS).mapNotNull { packageFor(it) }.toSet()

    companion object {
        const val COLUMNS = 3

        /** קיצורי החצים במסך הבית (לפני התפריט): כל חץ פותח את מה שהמנהל קבע. */
        val SHORTCUTS = listOf(
            MenuSlot("home_up", "קיצור: חץ למעלה", R.drawable.p30_settings, R.drawable.p30_settings_sel),
            MenuSlot("home_down", "קיצור: חץ למטה", R.drawable.p30_settings, R.drawable.p30_settings_sel),
            MenuSlot("home_left", "קיצור: חץ שמאלה", R.drawable.p30_settings, R.drawable.p30_settings_sel),
            MenuSlot("home_right", "קיצור: חץ ימינה", R.drawable.p30_settings, R.drawable.p30_settings_sel),
        )

        val SLOTS = listOf(
            MenuSlot("contacts", "אנשי קשר", R.drawable.p30_contacts, R.drawable.p30_contacts_sel),
            MenuSlot("calls", "יומן שיחות", R.drawable.p30_calls, R.drawable.p30_calls_sel),
            MenuSlot("settings", "הגדרות", R.drawable.p30_settings, R.drawable.p30_settings_sel),
            MenuSlot("media", "נגן מוזיקה", R.drawable.p30_media, R.drawable.p30_media_sel),
            MenuSlot("clock", "שעון מעורר", R.drawable.p30_clock, R.drawable.p30_clock_sel),
            MenuSlot("calculator", "מחשבון", R.drawable.p30_calculator, R.drawable.p30_calculator_sel),
            MenuSlot("tasks", "משימות", R.drawable.p30_tasks, R.drawable.p30_tasks_sel),
            MenuSlot("recorder", "רשמקול", R.drawable.p30_recorder, R.drawable.p30_recorder_sel),
            MenuSlot("calendar", "לוח שנה", R.drawable.p30_calendar, R.drawable.p30_calendar_sel),
            MenuSlot("notes", "פנקס", R.drawable.p30_notes, R.drawable.p30_notes_sel),
            MenuSlot("bluetooth", "בלוטות", R.drawable.p30_bluetooth, R.drawable.p30_bluetooth_sel),
            MenuSlot("call_records", "הקלטות שיחה", R.drawable.p30_call_records, R.drawable.p30_call_records_sel),
        )
    }
}
