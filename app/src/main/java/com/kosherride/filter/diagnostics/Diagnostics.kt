package com.kosherride.filter.diagnostics

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import com.kosherride.filter.devadmin.DeviceOwnerManager
import com.kosherride.filter.model.CapabilityReport
import com.kosherride.filter.model.CapabilityStatus
import com.kosherride.filter.security.Prefs

/**
 * אבחון יכולות אמיתי. כל שורה משקפת מצב שנבדק מול המערכת,
 * ולא הנחה או ברירת מחדל.
 */
class Diagnostics(private val ctx: Context) {

    private val dpm =
        ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val owner = DeviceOwnerManager(ctx)

    fun deviceInfo(): List<Pair<String, String>> = listOf(
        "דגם" to "${Build.MANUFACTURER} ${Build.MODEL}",
        "גרסת Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "גרסת האפליקציה" to (runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "—"),
        "מספר מכשיר" to (Prefs(ctx).deviceId ?: "עדיין לא הוקצה")
    )

    fun run(): List<CapabilityReport> {
        val isDO = owner.isDeviceOwner()
        val reports = mutableListOf<CapabilityReport>()

        reports += CapabilityReport(
            "device_owner", "ניהול המכשיר",
            if (isDO) CapabilityStatus.SUPPORTED else CapabilityStatus.NEEDS_DEVICE_OWNER,
            if (isDO) "מופעל" else "לא מופעל. מפעילים בלשונית \"לוח בקרה\" באפליקציה."
        )

        reports += CapabilityReport(
            "pin", "קוד מנהל",
            if (Prefs(ctx).isPinSet) CapabilityStatus.SUPPORTED else CapabilityStatus.NEEDS_PERMISSION,
            if (Prefs(ctx).isPinSet) "מוגדר" else "טרם הוגדר"
        )

        reports += networkReports(isDO)

        return reports
    }

    /**
     * בדיקות רשת אמיתיות — כדי לדעת מרחוק (גם מהאתר) למה אין אינטרנט או סנכרון:
     * חומת האש ומצבה, Lockdown, רשת פעילה, הגבלות שמנתקות רשת, וסטטוס הסנכרון האחרון.
     */
    private fun networkReports(isDO: Boolean): List<CapabilityReport> {
        val out = mutableListOf<CapabilityReport>()
        val prefs = Prefs(ctx)
        val fw = com.kosherride.filter.firewall.FirewallController(ctx)
        val store = com.kosherride.filter.apps.AppPolicyStore(ctx)
        val running = fw.isRunning()

        val mode = if (prefs.filterMode) "סינון אתרים" else "חסימה לפי אפליקציה"
        val parts = mutableListOf(mode, if (store.defaultAllow) "ברירת מחדל: מותר" else "ברירת מחדל: חסום")
        if (prefs.blockWholeDevice && !prefs.filterMode) parts += "נתק אינטרנט לכל האפליקציות: פועל"
        if (com.kosherride.filter.filter.AdBlocker(ctx).enabled) parts += "חסימת פרסומות"
        if (com.kosherride.filter.filter.MapsFilter(ctx).enabled) parts += "סינון מפות"
        out += CapabilityReport(
            "fw_state", "חומת אש",
            if (running) CapabilityStatus.SUPPORTED else if (prefs.firewallEnabled) CapabilityStatus.FAILED else CapabilityStatus.UNSUPPORTED,
            (if (running) "פעילה · " else if (prefs.firewallEnabled) "אמורה לפעול אבל לא רצה · " else "כבויה · ") + parts.joinToString(" · ")
        )
        // מצב שמנתק את כל המכשיר בכוונה — מסומן כדי שלא יתבלבל עם תקלה
        if (running && !prefs.filterMode && prefs.blockWholeDevice) {
            out += CapabilityReport("fw_all", "ניתוק אינטרנט מלא", CapabilityStatus.FAILED,
                "המתג \"ניתוק האינטרנט לכל האפליקציות\" דלוק, ולכן אף אפליקציה לא גולשת (חוץ מהניהול).")
        }

        if (isDO && Build.VERSION.SDK_INT >= 29) runCatching {
            val dpm = ctx.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
            val admin = com.kosherride.filter.admin.AdminReceiver.component(ctx)
            val pkg = dpm.getAlwaysOnVpnPackage(admin)
            val lockdown = dpm.isAlwaysOnVpnLockdownEnabled(admin)
            out += CapabilityReport("always_on", "Always-on VPN",
                if (lockdown) CapabilityStatus.FAILED else CapabilityStatus.SUPPORTED,
                when {
                    pkg == null -> "לא מוגדר"
                    lockdown -> "Lockdown פעיל ומנתק גם אפליקציות מורשות ($pkg)"
                    else -> "מוגדר, בלי Lockdown"
                })
        }

        runCatching {
            val cm = ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            // הרשת הפיזית (לא ה-VPN): האם יש אינטרנט ברמת המכשיר
            val phys = cm.allNetworks.mapNotNull { n -> cm.getNetworkCapabilities(n)?.let { n to it } }
                .firstOrNull { (_, c) -> !c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) &&
                    c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) }
            val caps = phys?.second
            val kind = when {
                caps == null -> null
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "סלולרי"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "כבל"
                else -> "אחר"
            }
            val validated = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            out += CapabilityReport("net_phys", "רשת המכשיר",
                when { caps == null -> CapabilityStatus.FAILED; validated -> CapabilityStatus.SUPPORTED; else -> CapabilityStatus.UNKNOWN },
                when {
                    caps == null -> "אין רשת פעילה (Wi-Fi או סלולרי). הבעיה לא בחומת האש."
                    validated -> "$kind · מחובר לאינטרנט"
                    else -> "$kind · מחובר, אבל המערכת לא אימתה גישה לאינטרנט"
                })
        }

        // הגבלות שמנתקות רשת בלי קשר לחומת האש
        val um = ctx.getSystemService(android.content.Context.USER_SERVICE) as android.os.UserManager
        if (runCatching { um.hasUserRestriction(android.os.UserManager.DISALLOW_DATA_ROAMING) }.getOrDefault(false)) {
            val roaming = runCatching {
                (ctx.getSystemService(android.content.Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager).isNetworkRoaming
            }.getOrDefault(false)
            out += CapabilityReport("roaming", "חסימת נדידה",
                if (roaming) CapabilityStatus.FAILED else CapabilityStatus.SUPPORTED,
                if (roaming) "המכשיר בנדידה וההגבלה פעילה, ולכן הנתונים הסלולריים חסומים" else "פעילה (המכשיר לא בנדידה)")
        }

        val err = prefs.lastSyncError
        val last = prefs.lastSyncAt
        out += CapabilityReport("sync", "סנכרון עם האתר",
            when { !prefs.isEnrolled -> CapabilityStatus.UNKNOWN; err == null && last > 0 -> CapabilityStatus.SUPPORTED; else -> CapabilityStatus.FAILED },
            when {
                !prefs.isEnrolled -> "המכשיר עוד לא רשום לשרת"
                err != null -> "נכשל: $err"
                last > 0 -> "הצליח · " + java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.US).format(java.util.Date(last))
                else -> "עוד לא בוצע"
            })
        return out
    }

}
