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
            snapshotFile().delete()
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
            // קודם מושכים ומחילים, ורק אז מדווחים: המיזוג מתבסס על הדיווח האחרון שהאתר ראה
            val before = prefs.lastAppliedVersion
            val pulledOk = pullAndApply(base, token)
            if (prefs.lastAppliedVersion == before) report(base, token) // אחרי החלה כבר נשלח דיווח
            if (!pulledOk) return false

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

            // הגנת איפוס שלא הצליחה (למשל החשבון עוד לא היה מחובר) — מנסים שוב
            runCatching { com.kosherride.filter.devadmin.FrpManager.retryIfNeeded(ctx) }
            prefs.lastSyncAt = System.currentTimeMillis()
            prefs.lastSyncError = null
            true
        } catch (e: Exception) {
            prefs.lastSyncError = describe(e)
            warnOnce(ctx, "סנכרון נכשל: ${describe(e)}")
            false
        }
    }

    private fun snapshotFile() = java.io.File(ctx.filesDir, "last_reported_state.json")

    private fun pullAndApply(base: String, token: String): Boolean {
        val applied = prefs.lastAppliedVersion
        val pulled = request("GET", "$base/api/device/sync?applied=$applied", null, token = token) ?: return false
        val version = pulled.optInt("version", applied)
        // השרת הוא המקור: כל גרסה שונה מזו שהוחלה מוחלת (גם נמוכה יותר — למשל אחרי שחזור מסד הנתונים)
        if (version == applied) return true
        val policy = pulled.optJSONObject("policy") ?: JSONObject()
        // שינוי שנעשה במכשיר אחרי הדיווח האחרון לא נמחק: מהאתר נכנס רק מה שהמנהל שינה בו
        val seen = runCatching { JSONObject(snapshotFile().readText()) }.getOrNull()
        PolicyMapper.apply(ctx, if (seen == null) policy else PolicyMerge.merge(seen, PolicyMapper.toJson(ctx), policy))
        prefs.lastAppliedVersion = version
        // דיווח המצב החדש לפני אישור הגרסה, כדי שהאתר לא יציג את המצב הקודם
        report(base, token)
        request("GET", "$base/api/device/sync?applied=$version", null, token = token)
        return true
    }

    /** דיווח מצב מלא. נשמר כבסיס למיזוג רק אם השרת קיבל אותו (stale = בינתיים נשמר שינוי באתר, ומושכים אותו קודם). */
    private fun report(base: String, token: String) {
        val body = PolicyMapper.deviceStatus(ctx).put("appliedVersion", prefs.lastAppliedVersion)
        val r = request("POST", "$base/api/device/status", body, token = token) ?: return
        if (!r.optBoolean("stale", false))
            body.optJSONObject("reported")?.optJSONObject("state")?.let { runCatching { snapshotFile().writeText(it.toString()) } }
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
        // קודם מה שממתין באתר, אחרת הוא היה נמחק
        if (!sync()) return false
        val base = prefs.serverUrl ?: return false
        val token = prefs.deviceToken ?: return false
        return try {
            // השרת דוחה אם יש באתר שינוי שעוד לא הוחל כאן, ואז מסנכרנים קודם
            val body = JSONObject().put("policy", PolicyMapper.toJson(ctx)).put("baseVersion", prefs.lastAppliedVersion)
            val r = request("PUT", "$base/api/device/policy", body, token = token) ?: return false
            prefs.lastAppliedVersion = r.optInt("version", prefs.lastAppliedVersion)
            report(base, token)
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
                    prefs.lastSyncError = RESTING
                    return null
                }
                warnOnce(ctx, "HTTP $code ל-${url.substringBefore('?')}")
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

    companion object {
        const val RESTING = "השרת במנוחה (שבת או לילה), ויחזור לבד. החסימות במכשיר ממשיכות לפעול."
        private val warned = java.util.concurrent.ConcurrentHashMap<String, Long>()

        /** אותה תקלה נרשמת לכל היותר פעם בשעה. בדיקה כל חצי דקה הייתה ממלאת את היומן ומוחקת את מה שקדם לה. */
        private fun warnOnce(ctx: Context, msg: String) {
            val now = android.os.SystemClock.elapsedRealtime()
            val last = warned[msg]
            if (last != null && now - last < 60 * 60_000L) return
            if (warned.size > 100) warned.clear()
            warned[msg] = now
            EventLog.warn(ctx, "Sync", msg)
        }
    }
}
