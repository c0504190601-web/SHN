package com.kosherride.filter.sync

import android.content.Context
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.security.Prefs
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * לקוח רישום וסנכרון מול שרת הניהול. משתמש ב-HttpURLConnection (ללא תלות חיצונית).
 * כל התקשורת אמורה לרוץ מעל HTTPS.
 */
class SyncClient(private val ctx: Context) {

    private val prefs = Prefs(ctx)

    data class EnrollResult(val ok: Boolean, val message: String, val deviceId: String? = null, val linkCode: String? = null)

    /** רישום ראשוני מול השרת; שומר אסימון, מזהה וקוד קישור. */
    fun enroll(serverUrl: String): EnrollResult {
        return try {
            val base = serverUrl.trimEnd('/')
            prefs.serverUrl = base
            val body = PolicyMapper.deviceStatus(ctx).put("installId", prefs.installId)
            val resp = request("POST", "$base/api/device/enroll", body, auth = false)
                ?: return EnrollResult(false, "אין תגובה מהשרת")
            val token = resp.optString("token", "")
            val id = resp.optInt("deviceId", 0)
            val link = resp.optString("linkCode", "")
            if (token.isBlank()) return EnrollResult(false, "השרת לא החזיר אסימון")
            prefs.deviceToken = token
            prefs.deviceId = id.toString()
            prefs.linkCode = link
            prefs.lastAppliedVersion = 0
            // מספר חדש = רשומה ריקה בשרת: שולחים שוב את רשימת האפליקציות, והשיחה מתחילה מחדש
            ctx.getSharedPreferences("kosherride_sync", android.content.Context.MODE_PRIVATE).edit().remove("apps_hash").apply()
            com.kosherride.filter.chat.ChatStore.reset(ctx)
            EventLog.info(ctx, "Sync", "המכשיר נרשם לשרת (#$id)")
            EnrollResult(true, "נרשם בהצלחה", id.toString(), link)
        } catch (e: Exception) {
            EventLog.error(ctx, "Sync", "כשל רישום: ${e.message}")
            EnrollResult(false, "שגיאה: ${e.message}")
        }
    }

    /**
     * בדיקה קלה (כל חצי דקה): מעדכנת "נראה לאחרונה" ומחזירה את גרסת המדיניות בשרת.
     * null = אין חיבור / לא רשום.
     */
    fun ping(): Int? {
        val base = prefs.serverUrl ?: return null
        val token = prefs.deviceToken ?: return null
        val resp = runCatching { request("GET", "$base/api/device/ping", null, token = token) }.getOrNull() ?: return null
        // תשובה חדשה מהמנהל: מושכים אותה מיד (התראה במכשיר)
        if (resp.optInt("unread", 0) > 0) runCatching { com.kosherride.filter.chat.ChatStore.pull(ctx) }
        // המנהל שלח עדכון מהאתר (או ביטל אותו): הפס במסך הפתיחה מתעדכן תוך חצי דקה
        if (resp.has("update")) com.kosherride.filter.update.AppUpdater.announced(ctx, resp.optString("update"))
        return resp.optInt("version", -1).takeIf { it >= 0 }
    }

    /** מחזור סנכרון: דיווח סטטוס, משיכת מדיניות והחלתה, דיווח הגרסה שהוחלה. */
    fun sync(): Boolean {
        // באמצע התקנת עדכון חלק מההגבלות מורדות לרגע; לא מדווחים את זה לאתר
        if (com.kosherride.filter.update.AppUpdater.busy(ctx)) return false
        val base = prefs.serverUrl ?: return false
        val token = prefs.deviceToken ?: return false
        return try {
            request("POST", "$base/api/device/status", PolicyMapper.deviceStatus(ctx), token = token)

            // רשימת האפליקציות (שמות + אייקונים) — רק כשהיא השתנתה מאז השליחה הקודמת
            runCatching {
                val sp = ctx.getSharedPreferences("kosherride_sync", android.content.Context.MODE_PRIVATE)
                val hash = com.kosherride.filter.apps.AppRepository(ctx).installedApps()
                    .joinToString("|") { it.packageName + ":" + it.label }.hashCode().toString()
                if (sp.getString("apps_hash", null) != hash) {
                    val body = JSONObject().put("apps", PolicyMapper.appCatalog(ctx))
                    if (request("POST", "$base/api/device/apps", body, token = token) != null)
                        sp.edit().putString("apps_hash", hash).apply()
                }
            }.onFailure { EventLog.warn(ctx, "Sync", "שליחת רשימת אפליקציות נכשלה: ${it.message}") }

            val applied = prefs.lastAppliedVersion
            val pulled = request("GET", "$base/api/device/sync?applied=$applied", null, token = token)
                ?: return false
            val version = pulled.optInt("version", applied)
            // השרת הוא המקור: כל גרסה שונה מזו שהוחלה מוחלת (גם נמוכה יותר — למשל אחרי שחזור מסד הנתונים)
            if (version != applied) {
                val policy = pulled.optJSONObject("policy") ?: JSONObject()
                PolicyMapper.apply(ctx, policy)
                prefs.lastAppliedVersion = version
                // דיווח המצב החדש לפני אישור הגרסה, כדי שהאתר לא יציג את המצב הקודם
                request("POST", "$base/api/device/status", PolicyMapper.deviceStatus(ctx), token = token)
                // דיווח הגרסה שהוחלה
                request("GET", "$base/api/device/sync?applied=$version", null, token = token)
            }
            // הגנת איפוס שלא הצליחה (למשל החשבון עוד לא היה מחובר) — מנסים שוב
            runCatching { com.kosherride.filter.devadmin.FrpManager.retryIfNeeded(ctx) }
            prefs.lastSyncAt = System.currentTimeMillis()
            prefs.lastSyncError = null
            true
        } catch (e: Exception) {
            prefs.lastSyncError = describe(e)
            EventLog.warn(ctx, "Sync", "סנכרון נכשל: ${describe(e)}")
            false
        }
    }

    /** תיאור שגיאה קריא — בעיקר כדי לזהות חסימת תעודה (נטפרי) לעומת אין רשת. */
    private fun describe(e: Exception): String = when (e) {
        is javax.net.ssl.SSLException -> "שגיאת אבטחת חיבור (TLS). ייתכן שסינון ברשת מחליף את התעודה: ${e.message}"
        is java.net.UnknownHostException -> "אין תרגום כתובת לשרת (DNS): אין אינטרנט, או שה-DNS חסום"
        is java.net.SocketTimeoutException -> "השרת לא ענה בזמן"
        is java.net.ConnectException -> "אין חיבור לשרת: ${e.message}"
        else -> "${e.javaClass.simpleName}: ${e.message}"
    }

    /** דחיפת המצב המקומי הנוכחי כמדיניות חדשה לשרת. */
    fun pushLocal(): Boolean {
        val base = prefs.serverUrl ?: return false
        val token = prefs.deviceToken ?: return false
        return try {
            val body = JSONObject().put("policy", PolicyMapper.toJson(ctx))
            val r = request("PUT", "$base/api/device/policy", body, token = token) ?: return false
            prefs.lastAppliedVersion = r.optInt("version", prefs.lastAppliedVersion)
            EventLog.info(ctx, "Sync", "המצב המקומי נדחף לשרת")
            true
        } catch (e: Exception) {
            EventLog.warn(ctx, "Sync", "דחיפה נכשלה: ${e.message}")
            false
        }
    }

    private fun request(method: String, url: String, body: JSONObject?, token: String? = null, auth: Boolean = true): JSONObject? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            // השרת החינמי "נרדם" ומתעורר תוך עד דקה — לכן זמני המתנה ארוכים
            connectTimeout = 30000
            readTimeout = 70000
            if (auth && token != null) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        return try {
            if (body != null) conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                // מצב מנוחה של השרת (שבת/לילה): 503 עם "resting" — לא מרעישים את היומן כל 30 שניות, ולא מוחקים היסטוריה
                val resting = code == 503 && text.contains("resting")
                if (resting) {
                    prefs.lastSyncError = "השרת במנוחה (שבת/לילה)"
                    return null
                }
                EventLog.warn(ctx, "Sync", "HTTP $code ל-$url")
                prefs.lastSyncError = "HTTP $code"
                // 401 על נתיב מכשיר = השרת לא מכיר את האסימון (מכשיר נמחק / מסד הנתונים הוחלף).
                // בלי זה המכשיר נשאר תקוע לתמיד. מוחקים את האסימון — הרישום הבא ייתן מספר מכשיר חדש.
                if (code == 401 && auth && token != null && token == prefs.deviceToken) {
                    EventLog.error(ctx, "Sync", "השרת לא מכיר את המכשיר (401). נרשם מחדש לשרת")
                    prefs.deviceToken = null
                    prefs.lastAppliedVersion = 0
                }
                return null
            }
            if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }
}
