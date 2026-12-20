package com.kosherride.filter.kiosk

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** rep: 0 פעם אחת, 1 כל יום, 2 ימים א'-ה' */
data class Alarm(val id: Int, val h: Int, val m: Int, val on: Boolean, val rep: Int, val snooze: Int = 5, val tone: String = "")

object AlarmStore {
    private const val PREFS = "kiosk_alarms"
    private const val KEY = "list"
    const val EXTRA_ID = "alarm_id"
    val repNames = listOf("פעם אחת", "כל יום", "א'-ה'")

    fun load(ctx: Context): List<Alarm> = runCatching {
        val arr = JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Alarm(o.getInt("id"), o.getInt("h"), o.getInt("m"), o.getBoolean("on"), o.getInt("rep"), o.optInt("snooze", 5), o.optString("tone", ""))
        }
    }.getOrDefault(emptyList())

    fun save(ctx: Context, list: List<Alarm>) {
        val arr = JSONArray()
        // נשמרים גם הנדנוד והרינגטון — אחרת כל שמירה (גם כיבוי אחרי צלצול) מחזירה אותם לברירת המחדל
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("h", it.h).put("m", it.m).put("on", it.on).put("rep", it.rep)
                .put("snooze", it.snooze).put("tone", it.tone))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun nextId(list: List<Alarm>) = (list.maxOfOrNull { it.id } ?: 0) + 1

    fun nextTime(a: Alarm, after: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = after
        c.set(Calendar.HOUR_OF_DAY, a.h); c.set(Calendar.MINUTE, a.m); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        var guard = 0
        while ((c.timeInMillis <= after || (a.rep == 2 && c.get(Calendar.DAY_OF_WEEK) in listOf(Calendar.FRIDAY, Calendar.SATURDAY))) && guard++ < 10) {
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return c.timeInMillis
    }

    private fun pi(ctx: Context, a: Alarm, base: Int = 0): PendingIntent = PendingIntent.getActivity(
        ctx, base + a.id,
        Intent(ctx, AlarmRingActivity::class.java).putExtra(EXTRA_ID, a.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun schedule(ctx: Context, a: Alarm, after: Long = System.currentTimeMillis()) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (!a.on) { cancel(ctx, a); return }
        val whenMs = nextTime(a, after)
        val show = PendingIntent.getActivity(ctx, 0, Intent(ctx, KioskActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        runCatching { am.setAlarmClock(AlarmManager.AlarmClockInfo(whenMs, show), pi(ctx, a)) }
    }

    fun cancel(ctx: Context, a: Alarm) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        runCatching { am.cancel(pi(ctx, a)) }
    }

    fun rescheduleAll(ctx: Context) { load(ctx).forEach { schedule(ctx, it) }; CalendarStore.rescheduleAll(ctx) }

    /** רינגטונים של מערכת: זוגות (שם, כתובת). הראשון הוא ברירת המחדל. */
    fun tones(ctx: Context): List<Pair<String, String>> {
        val out = mutableListOf("ברירת מחדל" to "")
        runCatching {
            val rm = android.media.RingtoneManager(ctx); rm.setType(android.media.RingtoneManager.TYPE_ALARM)
            rm.cursor.use { c -> var i = 0; while (c.moveToNext() && i < 12) { out.add(c.getString(android.media.RingtoneManager.TITLE_COLUMN_INDEX) to rm.getRingtoneUri(i).toString()); i++ } }
        }
        return out
    }

    /** אחרי צלצול: חוזרים לתזמן את המשך הסדרה, או מכבים אזעקה חד-פעמית. */
    fun afterRing(ctx: Context, id: Int) {
        val list = load(ctx)
        val a = list.find { it.id == id } ?: return
        if (a.rep == 0) save(ctx, list.map { if (it.id == id) it.copy(on = false) else it })
        else schedule(ctx, a, System.currentTimeMillis() + 60_000)
    }

    fun snooze(ctx: Context, a: Alarm, minutes: Int = a.snooze) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val whenMs = System.currentTimeMillis() + minutes * 60_000L
        val show = PendingIntent.getActivity(ctx, 0, Intent(ctx, KioskActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        runCatching { am.setAlarmClock(AlarmManager.AlarmClockInfo(whenMs, show), pi(ctx, a, 100000)) }
    }
}
