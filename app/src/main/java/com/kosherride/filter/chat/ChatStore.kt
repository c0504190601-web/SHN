package com.kosherride.filter.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.kosherride.filter.MainActivity
import com.kosherride.filter.R
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.security.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * הודעות בין המכשיר למנהל (טקסט בלבד). ההודעות נשמרות במכשיר, ונמשכות מהשרת
 * כשהבדיקה של כל חצי דקה מדווחת שיש תשובה חדשה, וכל כמה שניות כשמסך ההודעות פתוח.
 */
object ChatStore {
    data class Msg(val id: Long, val fromAdmin: Boolean, val body: String, val at: String)

    const val EXTRA_OPEN_CHAT = "open_chat"
    private const val CHANNEL = "admin_messages"
    private const val NOTIF_ID = 4320
    private const val MAX_KEEP = 300

    private fun sp(ctx: Context) = ctx.getSharedPreferences("kosherride_chat", Context.MODE_PRIVATE)
    private val lock = Any()

    /** מסך ההודעות גלוי עכשיו: תשובה חדשה נחשבת כנראתה, ואין צורך בהתראה. */
    @Volatile var visible = false

    /** מספר מכשיר חדש: השיחה הישנה לא קיימת בשרת. */
    fun reset(ctx: Context) = synchronized(lock) { sp(ctx).edit().clear().apply() }

    fun all(ctx: Context): List<Msg> = synchronized(lock) {
        val arr = runCatching { JSONArray(sp(ctx).getString("msgs", "[]")) }.getOrDefault(JSONArray())
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { Msg(it.optLong("id"), it.optBoolean("a"), it.optString("b"), it.optString("t")) }
        }
    }

    /** תשובות מהמנהל שעוד לא נראו במסך ההודעות. */
    fun unseen(ctx: Context): Int = sp(ctx).getInt("unseen", 0)

    fun markSeen(ctx: Context) {
        sp(ctx).edit().putInt("unseen", 0).apply()
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID) }
    }

    private fun merge(ctx: Context, incoming: List<Msg>): List<Msg> = synchronized(lock) {
        val cur = all(ctx)
        val known = cur.map { it.id }.toHashSet()
        val fresh = incoming.filter { it.id !in known }
        if (fresh.isEmpty()) return emptyList()
        val list = (cur + fresh).sortedBy { it.id }.takeLast(MAX_KEEP)
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("a", it.fromAdmin).put("b", it.body).put("t", it.at)) }
        sp(ctx).edit().putString("msgs", arr.toString()).apply()
        fresh
    }

    private fun parse(o: JSONObject) = Msg(o.optLong("id"), o.optBoolean("from_admin"), o.optString("body"), o.optString("created_at"))

    /**
     * מושך הודעות חדשות מהשרת. תשובה חדשה מהמנהל מעלה את המונה ומציגה התראה
     * (אלא אם מסך ההודעות גלוי עכשיו). חייב לרוץ ברקע. מחזיר false אם אין חיבור.
     */
    fun pull(ctx: Context): Boolean = synchronized(pullLock) {
        val prefs = Prefs(ctx)
        val base = prefs.serverUrl ?: return false
        val token = prefs.deviceToken ?: return false
        // הסמן מתקדם רק לפי מה שנמשך מהשרת. אסור לקחת את המזהה הגבוה ביותר במכשיר: הודעה שנשלחה מכאן
        // אחרי תשובה שעוד לא נמשכה הייתה מקפיצה אותו מעליה, והתשובה הייתה נעלמת
        val since = sp(ctx).getLong("cursor", 0L)
        val resp = request("GET", "$base/api/device/messages?since=$since", null, token) ?: return false
        val arr = resp.optJSONArray("messages") ?: JSONArray()
        val got = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parse) }
        val fresh = merge(ctx, got)
        got.maxOfOrNull { it.id }?.let { sp(ctx).edit().putLong("cursor", maxOf(it, since)).apply() }
        val replies = fresh.count { it.fromAdmin }
        if (replies > 0 && !visible) {
            sp(ctx).edit().putInt("unseen", unseen(ctx) + replies).apply()
            notify(ctx, fresh.last { it.fromAdmin }.body)
        }
        return true
    }

    private val pullLock = Any()

    data class SendResult(val ok: Boolean, val error: String? = null)

    /** שולח הודעה למנהל. חייב לרוץ ברקע. */
    fun send(ctx: Context, text: String): SendResult {
        val body = text.trim().take(1000)
        if (body.isEmpty()) return SendResult(false, "כותבים הודעה לפני השליחה")
        val prefs = Prefs(ctx)
        val base = prefs.serverUrl ?: return SendResult(false, "המכשיר עוד לא מחובר לשרת")
        val token = prefs.deviceToken ?: return SendResult(false, "המכשיר עוד לא מחובר לשרת")
        return try {
            val conn = open("POST", "$base/api/device/messages", token)
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(JSONObject().put("body", body).toString().toByteArray()) }
            val code = conn.responseCode
            val text2 = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()
            val json = runCatching { JSONObject(text2) }.getOrDefault(JSONObject())
            if (code !in 200..299) return SendResult(false, json.optString("error").ifBlank { "השליחה נכשלה (HTTP $code)" })
            json.optJSONObject("message")?.let { merge(ctx, listOf(parse(it))) }
            SendResult(true)
        } catch (e: Exception) {
            EventLog.warn(ctx, "Chat", "שליחת הודעה נכשלה: ${e.message}")
            SendResult(false, "אין חיבור לשרת. בודקים את האינטרנט ושולחים שוב.")
        }
    }

    private fun open(method: String, url: String, token: String) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 30000; readTimeout = 70000
            setRequestProperty("Authorization", "Bearer $token")
        }

    private fun request(method: String, url: String, body: JSONObject?, token: String): JSONObject? = try {
        val conn = open(method, url, token)
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
        conn.disconnect()
        if (code in 200..299) runCatching { JSONObject(text) }.getOrDefault(JSONObject()) else null
    } catch (_: Exception) { null }

    private fun notify(ctx: Context, text: String) {
        if (!com.kosherride.filter.devadmin.ActivationHelper.canNotify(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "הודעות מהמנהל", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(
            ctx, 7,
            Intent(ctx, MainActivity::class.java).putExtra(EXTRA_OPEN_CHAT, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle("הודעה מהמנהל")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIF_ID, n) }
    }
}
