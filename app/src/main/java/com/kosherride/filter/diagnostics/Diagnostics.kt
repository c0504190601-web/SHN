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
            if (running) CapabilityStatus.SUPPORTED else if (prefs.firewallEnabled) CapabilityStatus.FAILED else CapabilityStatus.DISABLED,
            (if (running) "פעילה · " else if (prefs.firewallEnabled) "אמורה לפעול אבל לא רצה · " else "כבויה · ") + parts.joinToString(" · ")
        )
        // האם אנדרואיד באמת מפעיל את המנהרה, ולא רק האפליקציה חושבת כך
        if (running) runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val up = cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true }
            out += CapabilityReport("fw_tun", "מנהרת החסימה במערכת", if (up) CapabilityStatus.SUPPORTED else CapabilityStatus.FAILED,
                if (up) "אנדרואיד מדווח שהמנהרה מחוברת" else "אנדרואיד לא מדווח על מנהרה מחוברת, ולכן החסימה כנראה לא פועלת במכשיר הזה")
        }
        // אפליקציה חסומה שרצה בזהות של המערכת לא נכנסת למנהרה
        if (running) runCatching {
            val sys = store.blockedPackages().filter { p ->
                runCatching { ctx.packageManager.getApplicationInfo(p, 0).uid < android.os.Process.FIRST_APPLICATION_UID }.getOrDefault(false)
            }
            if (sys.isNotEmpty()) out += CapabilityReport("fw_sys", "אפליקציות שאי אפשר לחסום", CapabilityStatus.FAILED,
                "רצות בזהות של המערכת, ולכן ממשיכות לגלוש: ${sys.joinToString(", ")}. אפשר להסתיר או להשעות אותן.")
        }
        if (running && prefs.filterMode) {
            val yes = com.kosherride.filter.filter.DnsFilter.identified.get(); val no = com.kosherride.filter.filter.DnsFilter.unidentified.get()
            out += CapabilityReport("fw_ident", "זיהוי אפליקציות בסינון",
                when { yes > 0 -> CapabilityStatus.SUPPORTED; no > 50 -> CapabilityStatus.FAILED; else -> CapabilityStatus.UNKNOWN },
                "$yes שאילתות מאפליקציות מזוהות, $no מרכיבי מערכת או בלי זיהוי" + if (yes == 0L && no > 50) ". חסימה לפי אפליקציה לא פועלת בזמן סינון במכשיר הזה." else "")
        }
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
                if (lockdown && !prefs.strictApps) CapabilityStatus.FAILED else CapabilityStatus.SUPPORTED,
                when {
                    pkg == null -> "לא מוגדר"
                    lockdown && prefs.strictApps -> "מוגדר, עם ניתוק מלא של אפליקציות חסומות"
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
