package com.kosherride.filter.kiosk

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** rep: 0 לא להזכיר, 1 פעם אחת, 2 יומית, 3 פעם בשבוע, 4 לפי חודש, 5 שנתי */
data class CalEvent(val id: Int, val title: String, val date: LocalDate, val h: Int, val m: Int, val rep: Int)

object CalendarStore {
    private const val PREFS = "kiosk_calendar"
    const val EXTRA_EVENT = "cal_event_id"
    const val EXTRA_TITLE = "cal_event_title"
    const val EXTRA_TIME = "cal_event_time"
    val repNames = listOf("לא להזכיר", "פעם אחת", "יומית", "פעם בשבוע", "לפי חודש", "שנתי")

    fun load(ctx: Context): List<CalEvent> = runCatching {
        val arr = JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            CalEvent(o.getInt("id"), o.getString("t"), LocalDate.of(o.getInt("y"), o.getInt("mo"), o.getInt("d")), o.getInt("h"), o.getInt("mi"), o.getInt("rep"))
        }
    }.getOrDefault(emptyList())

    fun save(ctx: Context, list: List<CalEvent>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("t", it.title).put("y", it.date.year).put("mo", it.date.monthValue)
                .put("d", it.date.dayOfMonth).put("h", it.h).put("mi", it.m).put("rep", it.rep))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("list", arr.toString()).apply()
    }

    fun nextId(list: List<CalEvent>) = (list.maxOfOrNull { it.id } ?: 0) + 1

    fun occursOn(e: CalEvent, d: LocalDate): Boolean = when (e.rep) {
        2 -> !d.isBefore(e.date)
        3 -> !d.isBefore(e.date) && d.dayOfWeek == e.date.dayOfWeek
        4 -> !d.isBefore(e.date) && d.dayOfMonth == e.date.dayOfMonth
        5 -> !d.isBefore(e.date) && d.dayOfMonth == e.date.dayOfMonth && d.month == e.date.month
        else -> d == e.date
    }

    fun eventsOn(list: List<CalEvent>, d: LocalDate) = list.filter { occursOn(it, d) }.sortedWith(compareBy({ it.h }, { it.m }))

    private fun nextTrigger(e: CalEvent, after: LocalDateTime): LocalDateTime? {
        if (e.rep == 0) return null
        var d = maxOf(e.date, after.toLocalDate())
        repeat(800) {
            if (occursOn(e, d)) {
                val t = d.atTime(e.h, e.m)
                if (t.isAfter(after)) return t
            }
            if (e.rep == 1 && d.isAfter(e.date)) return null
            d = d.plusDays(1)
        }
        return null
    }

    private fun pi(ctx: Context, e: CalEvent): PendingIntent = PendingIntent.getActivity(
        ctx, 200000 + e.id,
        Intent(ctx, AlarmRingActivity::class.java).putExtra(EXTRA_EVENT, e.id).putExtra(EXTRA_TITLE, e.title.ifBlank { "תזכורת" })
            .putExtra(EXTRA_TIME, "%02d:%02d".format(e.h, e.m)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun schedule(ctx: Context, e: CalEvent, after: LocalDateTime = LocalDateTime.now()) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val t = nextTrigger(e, after) ?: run { cancel(ctx, e); return }
        val ms = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val show = PendingIntent.getActivity(ctx, 0, Intent(ctx, KioskActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        runCatching { am.setAlarmClock(AlarmManager.AlarmClockInfo(ms, show), pi(ctx, e)) }
    }

    fun cancel(ctx: Context, e: CalEvent) {
        runCatching { (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pi(ctx, e)) }
    }

    fun rescheduleAll(ctx: Context) = load(ctx).forEach { schedule(ctx, it) }

    fun afterRing(ctx: Context, id: Int) {
        load(ctx).find { it.id == id }?.let { schedule(ctx, it, LocalDateTime.now().plus(1, ChronoUnit.MINUTES)) }
    }
}
