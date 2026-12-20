package com.kosherride.filter.security

import android.content.Context
import android.content.SharedPreferences

/**
 * אחסון מקומי. לא נשמר כאן קוד PIN גלוי — רק גיבוב ו-salt.
 */
class Prefs(ctx: Context) {
    companion object {
        const val DEFAULT_SERVER_URL = "https://nativ-server.onrender.com"
    }

    private val sp: SharedPreferences =
        ctx.getSharedPreferences("kosherride_prefs", Context.MODE_PRIVATE)

    // --- PIN ---
    var pinHash: String?
        get() = sp.getString("pin_hash", null)
        set(v) = sp.edit().putString("pin_hash", v).apply()

    var pinSalt: String?
        get() = sp.getString("pin_salt", null)
        set(v) = sp.edit().putString("pin_salt", v).apply()

    var pinIterations: Int
        get() = sp.getInt("pin_iter", 0)
        set(v) = sp.edit().putInt("pin_iter", v).apply()

    val isPinSet: Boolean get() = pinHash != null && pinSalt != null

    // --- נעילת ניסיונות ---
    var failedAttempts: Int
        get() = sp.getInt("pin_failed", 0)
        set(v) = sp.edit().putInt("pin_failed", v).apply()

    var lockUntil: Long
        get() = sp.getLong("pin_lock_until", 0L)
        set(v) = sp.edit().putLong("pin_lock_until", v).apply()

    // --- אשף הושלם ---
    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(v) = sp.edit().putBoolean("setup_done", v).apply()

    // --- מזהה מכשיר (מוקצה ע"י השרת בעתיד) ---
    var deviceId: String?
        get() = sp.getString("device_id", null)
        set(v) = sp.edit().putString("device_id", v).apply()

    // --- אייקון מוסתר ---
    var iconHidden: Boolean
        get() = sp.getBoolean("icon_hidden", false)
        set(v) = sp.edit().putBoolean("icon_hidden", v).apply()

    // --- חומת אש ---
    var firewallEnabled: Boolean
        get() = sp.getBoolean("fw_enabled", false)
        set(v) = sp.edit().putBoolean("fw_enabled", v).apply()

    var blockWholeDevice: Boolean
        get() = sp.getBoolean("fw_block_all", false)
        set(v) = sp.edit().putBoolean("fw_block_all", v).apply()

    /**
     * false = מצב חסימה לפי אפליקציה (3א); true = מצב סינון דומיינים (3ב).
     * ברירת מחדל: סינון דומיינים — בו עובדים יחד חסימה לפי אפליקציה, סינון גוגל מפות ודפדפן פנימי.
     */
    var filterMode: Boolean
        get() = sp.getBoolean("fw_filter_mode", true)
        set(v) = sp.edit().putBoolean("fw_filter_mode", v).apply()

    // --- קיוסק ---
    var kioskEnabled: Boolean
        get() = sp.getBoolean("kiosk_enabled", false)
        set(v) = sp.edit().putBoolean("kiosk_enabled", v).apply()

    // --- שרת וסנכרון ---
    /** כתובת השרת. ברירת מחדל: שרת הניהול של נסיעה כשרה, כך שאין צורך להזין כתובת ידנית. */
    var serverUrl: String?
        get() = sp.getString("server_url", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_SERVER_URL
        set(v) = sp.edit().putString("server_url", v).apply()

    var deviceToken: String?
        get() = sp.getString("device_token", null)
        set(v) = sp.edit().putString("device_token", v).apply()

    var linkCode: String?
        get() = sp.getString("link_code", null)
        set(v) = sp.edit().putString("link_code", v).apply()

    var lastAppliedVersion: Int
        get() = sp.getInt("applied_version", 0)
        set(v) = sp.edit().putInt("applied_version", v).apply()

    var lastSyncAt: Long
        get() = sp.getLong("last_sync_at", 0L)
        set(v) = sp.edit().putLong("last_sync_at", v).apply()

    /** שגיאת הסנכרון האחרונה (null = הסנכרון האחרון הצליח). מוצג באבחון ובאתר. */
    var lastSyncError: String?
        get() = sp.getString("last_sync_error", null)
        set(v) = sp.edit().putString("last_sync_error", v).apply()

    val isEnrolled: Boolean get() = deviceToken != null
}
