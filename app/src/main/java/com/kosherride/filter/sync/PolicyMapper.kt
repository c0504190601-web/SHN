package com.kosherride.filter.sync

import android.content.Context
import android.os.Build
import com.kosherride.filter.filter.DomainStore
import com.kosherride.filter.filter.MapsFilter
import com.kosherride.filter.firewall.FirewallController
import com.kosherride.filter.log.EventLog
import com.kosherride.filter.restrictions.RestrictionsManager
import com.kosherride.filter.security.Prefs
import org.json.JSONArray
import org.json.JSONObject

/**
 * תרגום בין מצב המכשיר לבין מבנה המדיניות (JSON) המשותף עם השרת והאתר.
 */
object PolicyMapper {

    /** בונה את מבנה המדיניות הנוכחי מהמכשיר (לדחיפה לשרת). */
    fun toJson(ctx: Context): JSONObject {
        val prefs = Prefs(ctx)
        val rm = RestrictionsManager(ctx)
        val ds = DomainStore(ctx)

        val restrictions = JSONObject()
        RestrictionsManager.all().forEach { restrictions.put(it.id, rm.isApplied(it)) }

        val firewall = JSONObject()
            .put("enabled", prefs.firewallEnabled)
            .put("blockWholeDevice", prefs.blockWholeDevice)
            .put("filterMode", prefs.filterMode)
            .put("strictApps", prefs.strictApps)
            .put("defaultAllow", com.kosherride.filter.apps.AppPolicyStore(ctx).defaultAllow)

        val domains = JSONObject()
            .put("mode", ds.listMode.name)
            .put("blocked", JSONArray(ds.blocked().toList()))
            .put("allowed", JSONArray(ds.allowed().toList()))

        val mf = MapsFilter(ctx)
        val maps = JSONObject()
            .put("enabled", mf.enabled)
            .put("extra", JSONArray(mf.extra().toList()))

        // אפליקציות: מצב לכל חבילה, בדיוק כמו בלשונית "אפליקציות"
        val apps = JSONObject()
        runCatching {
            val mgr = com.kosherride.filter.apps.AppManager(ctx)
            com.kosherride.filter.apps.AppRepository(ctx).installedApps().forEach { info ->
                val st = mgr.stateOf(info)
                apps.put(info.packageName, JSONObject()
                    .put("net", st.netAllowed)
                    .put("browser", st.inAppBrowserBlocked)
                    .put("browserAllow", JSONArray(ds.appAllowed(info.packageName).sorted()))
                    .put("learnUntil", ds.learnUntil(info.packageName))
                    .put("hidden", st.hidden)
                    .put("suspended", st.suspended)
                    .put("noUninstall", st.uninstallBlocked)
                    .put("pending", st.pendingApproval))
            }
        }

        return JSONObject()
            .put("apps", apps)
            .put("frp", JSONObject()
                .put("enabled", com.kosherride.filter.devadmin.FrpManager.enabled(ctx))
                .put("accounts", JSONArray(com.kosherride.filter.devadmin.FrpManager.accounts(ctx))))
            .put("icon", JSONObject().put("hidden", com.kosherride.filter.icon.IconVisibility.isHidden(ctx)))
            .put("restrictions", restrictions)
            .put("firewall", firewall)
            .put("domains", domains)
            .put("mapsFilter", maps)
            .put("adBlock", JSONObject().put("enabled", com.kosherride.filter.filter.AdBlocker(ctx).enabled))
            .put("watermark", JSONObject()
                .put("enabled", com.kosherride.filter.watermark.WatermarkController.enabled(ctx))
                .put("position", com.kosherride.filter.watermark.WatermarkController.position(ctx)))
    }

    /** מחיל מדיניות שהתקבלה מהשרת על המכשיר. */
    fun apply(ctx: Context, policy: JSONObject) {
        val failed = ArrayList<String>() // מה שהמערכת סירבה להחיל. נשלח לאתר ומוצג למנהל
        val rm = RestrictionsManager(ctx)
        val fw = FirewallController(ctx)
        val ds = DomainStore(ctx)
        var rebuild = false // בנייה מחדש של המנהרה מנתקת לרגע את הרשת, ולכן היא נעשית פעם אחת בסוף

        // הגבלות
        section(ctx, "restrictions", failed) { policy.optJSONObject("restrictions")?.let { r ->
            if (rm.isDeviceOwner()) {
                r.keys().forEach { id ->
                    val def = rm.byId(id) ?: return@forEach
                    val want = r.optBoolean(id, false)
                    if (rm.isApplied(def) != want && !rm.apply(def, want).ok) failed += def.title
                }
            }
        } }

        // דומיינים
        section(ctx, "domains", failed) { policy.optJSONObject("domains")?.let { d ->
            runCatching { ds.listMode = DomainStore.ListMode.valueOf(d.optString("mode", "BLOCK")) }
            ds.setBlockedAll(toList(d.optJSONArray("blocked")))
            ds.setAllowedAll(toList(d.optJSONArray("allowed")))
        } }

        // ברירת המחדל לאינטרנט, לפני האפליקציות: מצב כל אפליקציה נבדק מולה
        section(ctx, "defaultAllow", failed) {
            val st = com.kosherride.filter.apps.AppPolicyStore(ctx)
            val f = policy.optJSONObject("firewall")
            if (f != null && f.has("defaultAllow") && st.defaultAllow != f.optBoolean("defaultAllow")) {
                st.defaultAllow = f.optBoolean("defaultAllow"); rebuild = true
            }
        }

        // אפליקציות
        section(ctx, "apps", failed) { policy.optJSONObject("apps")?.let { a ->
            val mgr = com.kosherride.filter.apps.AppManager(ctx)
            val store = com.kosherride.filter.apps.AppPolicyStore(ctx)
            var netChanged = false
            val installed = com.kosherride.filter.apps.AppRepository(ctx).allPackageNames()
            a.keys().forEach { pkg ->
                val o = a.optJSONObject(pkg) ?: return@forEach
                // "net:false + pending:true" הוא רק דיווח של המכשיר על אפליקציה שממתינה לאישור — לא החלטה של המנהל.
                // בלי הבדיקה הזו הדיווח חוזר מהשרת והופך לחסימה קבועה, שנשארת גם אחרי שהאפליקציה מאושרת.
                val reportedPending = o.optBoolean("pending", false) && !o.optBoolean("net", true)
                if (o.has("net") && !reportedPending && o.optBoolean("net") != store.isNetAllowed(pkg)) {
                    mgr.setNetAllowed(pkg, o.optBoolean("net")); netChanged = true
                }
                if (o.has("browser") && o.optBoolean("browser") != store.isInAppBrowserBlocked(pkg))
                    mgr.setInAppBrowserBlocked(pkg, o.optBoolean("browser"))
                // דפדפן פנימי: רשימת הכתובות שנלמדו + בקשת למידה מהאתר
                val ds = DomainStore(ctx)
                // הרשימה מוחלת רק כשהמנהל ערך אותה באתר (rev חדש). אחרת כתובות שנלמדו מאז הדיווח האחרון היו נמחקות.
                // בלי rev (מדיניות שעוברת למכשיר ריק) רק כשעוד אין כאן רשימה.
                o.optJSONArray("browserAllow")?.let { arr ->
                    val rev = o.optLong("browserAllowRev", 0L)
                    if (if (rev > 0L) rev != ds.lastBrowserAllowRev(pkg) else ds.appAllowed(pkg).isEmpty()) {
                        ds.setAppAllowedAll(pkg, toList(arr).toSet())
                        if (rev > 0L) ds.setLastBrowserAllowRev(pkg, rev)
                    }
                }
                val req = o.optLong("learnRequest", 0L)
                if (req > ds.lastLearnRequest(pkg)) { ds.setLastLearnRequest(pkg, req); ds.startLearning(pkg) }
                if (pkg !in installed) {
                    if (o.has("hidden") || o.has("suspended") || o.has("noUninstall"))
                        store.setDeferred(pkg, listOf("hidden", "suspended", "noUninstall").filter { o.optBoolean(it, false) }.toSet())
                    return@forEach
                }
                fun check(what: String, r: com.kosherride.filter.apps.AppManager.ActionResult) { if (!r.ok) failed += "$what: $pkg" }
                if (o.has("hidden") && o.optBoolean("hidden") != mgr.isHidden(pkg)) check("הסתרה", mgr.setHidden(pkg, o.optBoolean("hidden")))
                if (o.has("suspended") && o.optBoolean("suspended") != mgr.isSuspended(pkg)) check("השעיה", mgr.setSuspended(pkg, o.optBoolean("suspended")))
                if (o.has("noUninstall") && o.optBoolean("noUninstall") != mgr.isUninstallBlocked(pkg)) check("מניעת הסרה", mgr.setUninstallBlocked(pkg, o.optBoolean("noUninstall")))
            }
            if (netChanged) rebuild = true
        } }

        // אייקון האפליקציה (מוצג / מוסתר) — נשלט מהאתר
        section(ctx, "icon", failed) { policy.optJSONObject("icon")?.let { i ->
            val want = i.optBoolean("hidden", com.kosherride.filter.icon.IconVisibility.isHidden(ctx))
            if (want != com.kosherride.filter.icon.IconVisibility.isHidden(ctx)) com.kosherride.filter.icon.IconVisibility.setHidden(ctx, want)
        } }

        // הגנת איפוס (FRP)
        section(ctx, "frp", failed) { policy.optJSONObject("frp")?.let { f ->
            val fm = com.kosherride.filter.devadmin.FrpManager
            val on = f.optBoolean("enabled", fm.enabled(ctx))
            val ids = f.optJSONArray("accounts")?.let { toList(it) } ?: fm.accounts(ctx)
            if (on != fm.enabled(ctx) || ids != fm.accounts(ctx)) fm.set(ctx, on, ids)
        } }

        // סמל כשרות על המסך
        section(ctx, "watermark", failed) { policy.optJSONObject("watermark")?.let { w ->
            val wc = com.kosherride.filter.watermark.WatermarkController
            if (w.has("position")) wc.setPosition(ctx, w.optString("position"))
            wc.setEnabled(ctx, w.optBoolean("enabled", wc.enabled(ctx)))
        } }

        // סינון גוגל מפות
        section(ctx, "mapsFilter", failed) { policy.optJSONObject("mapsFilter")?.let { m ->
            val mf = MapsFilter(ctx)
            mf.setExtraAll(toList(m.optJSONArray("extra")))
            mf.enabled = m.optBoolean("enabled", mf.enabled)
        } }

        // חסימת פרסומות
        section(ctx, "adBlock", failed) { policy.optJSONObject("adBlock")?.let { a ->
            val ab = com.kosherride.filter.filter.AdBlocker(ctx)
            ab.enabled = a.optBoolean("enabled", ab.enabled)
        } }

        // חומת אש: אחרונה, אחרי שכל הרשימות מוכנות. האתר קובע אם היא דלוקה, וחסימת פרסומות או מפות
        // לא מדליקות אותה נגד הבחירה שלו (כשמדליקים אותן באתר, הוא מדליק גם אותה).
        section(ctx, "firewall", failed) {
            val f = policy.optJSONObject("firewall")
            if (f == null) { if (rebuild) fw.rebuild(); return@section }
            val prefs = Prefs(ctx)
            val asked = f.optBoolean("filterMode", prefs.filterMode)
            val whole = f.optBoolean("blockWholeDevice", prefs.blockWholeDevice) && !asked // ניתוק מלא קיים רק במצב חסימה
            // המצב נקבע לפי מה שמוגדר בפועל, כך שחסימת אפליקציה מהאתר לא נשארת במצב סינון בלי צורך
            val filter = if (whole) false else fw.modeFor(asked)
            if (filter != prefs.filterMode || whole != prefs.blockWholeDevice) { prefs.filterMode = filter; prefs.blockWholeDevice = whole; rebuild = true }
            val strict = f.optBoolean("strictApps", prefs.strictApps)
            if (strict != prefs.strictApps) { prefs.strictApps = strict; fw.refreshAlwaysOn() }
            val want = f.optBoolean("enabled", prefs.firewallEnabled)
            when {
                want && (!fw.isRunning() || !prefs.firewallEnabled) -> {
                    val r = policy.optJSONObject("restrictions")
                    fw.enable(keepOff = FirewallController.EXTRA_LOCKS.filter { r?.optBoolean(it, true) == false }.toSet())
                }
                !want && (fw.isRunning() || prefs.firewallEnabled) -> fw.disable()
                rebuild -> fw.rebuild()
            }
        }

        // קוד מנהל חדש מהאתר
        section(ctx, "pin", failed) { policy.optJSONObject("pin")?.let { p ->
            val prefs = Prefs(ctx); val rev = p.optLong("rev", 0L)
            if (rev > 0L && rev != prefs.lastPinRev) {
                if (com.kosherride.filter.security.PinManager(ctx).setHashed(p.optString("salt"), p.optString("hash"), p.optInt("iter"))) prefs.lastPinRev = rev
                else failed += "החלפת קוד מנהל"
            }
        } }

        ctx.getSharedPreferences("kosherride_sync", Context.MODE_PRIVATE).edit().putString("failures", JSONArray(failed).toString()).apply()
        if (failed.isEmpty()) EventLog.info(ctx, "Sync", "מדיניות מהשרת הוחלה")
        else EventLog.warn(ctx, "Sync", "מדיניות מהשרת הוחלה חלקית. לא הוחל: ${failed.joinToString(" · ")}")
    }

    /**
     * כל חלק במדיניות מוחל בנפרד: כשל בחלק אחד (למשל שירות שהמערכת סירבה להפעיל) נרשם ביומן
     * ולא עוצר את שאר החלקים — ולא מכשיל את כל הסנכרון שוב ושוב.
     */
    private inline fun section(ctx: Context, name: String, failed: MutableList<String>, block: () -> Unit) {
        try { block() } catch (e: Exception) {
            failed += name
            EventLog.error(ctx, "Sync", "החלת '$name' נכשלה: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    fun deviceStatus(ctx: Context): JSONObject {
        val fw = FirewallController(ctx)
        val rm = RestrictionsManager(ctx)
        val diag = com.kosherride.filter.diagnostics.Diagnostics(ctx)
        val info = JSONArray()
        runCatching { diag.deviceInfo().forEach { (k, v) -> info.put(JSONArray().put(k).put(v)) } }
        val caps = JSONArray()
        runCatching {
            diag.run().forEach { r ->
                caps.put(JSONObject().put("title", r.title).put("status", r.status.name).put("detail", r.detail))
            }
        }
        val counts = runCatching { fw.counts() }.getOrNull()
        // "reported" — תמונת מצב מלאה של המכשיר, כדי שהאתר יציג בדיוק את מה שבאפליקציה
        val reported = JSONObject()
            .put("state", toJson(ctx))
            .put("info", info)
            .put("diag", caps)
            .put("log", JSONArray(EventLog.read(ctx, 150)))
            .put("allowedCount", counts?.allowed ?: 0)
            .put("blockedCount", counts?.blocked ?: 0)
            .put("upstreamDns", runCatching { DomainStore(ctx).upstreamDns }.getOrDefault(""))
            .put("overlayPermission", com.kosherride.filter.watermark.WatermarkController.hasPermission(ctx))
            .put("frpStatus", com.kosherride.filter.devadmin.FrpManager.describe(ctx))
            .put("frpSupported", com.kosherride.filter.devadmin.FrpManager.hasGms(ctx))
            .put("googleAccounts", JSONArray(com.kosherride.filter.devadmin.FrpManager.googleAccounts(ctx)))
            .put("failures", runCatching { JSONArray(ctx.getSharedPreferences("kosherride_sync", Context.MODE_PRIVATE).getString("failures", null) ?: "[]") }.getOrDefault(JSONArray()))
            .put("at", System.currentTimeMillis())
        return JSONObject()
            .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("android", Build.VERSION.RELEASE)
            .put("deviceOwner", rm.isDeviceOwner())
            .put("firewallOn", fw.isRunning())
            .put("reported", reported)
    }

    /** רשימת האפליקציות עם שמות ואייקונים — נשלחת רק כשהרשימה משתנה. */
    fun appCatalog(ctx: Context): JSONArray {
        val out = JSONArray()
        // קודם אפליקציות שמשתמש רואה (מותקנות/עם אייקון), אחר כך שאר רכיבי המערכת. החיתוך גבוה (1500)
        // כדי ש"הכל" באתר יציג באמת את כל החבילות; אייקונים נשלחים רק לאפליקציות שבמסך הבית
        com.kosherride.filter.apps.AppRepository(ctx).installedApps()
            .sortedBy { if (!it.isSystem || it.launchable) 0 else 1 }
            .take(1500).forEach { a ->
            val o = JSONObject().put("p", a.packageName).put("l", a.label).put("s", a.isSystem).put("x", a.launchable)
            // אייקונים רק לאפליקציות שאפשר לפתוח (חוסך נפח)
            if (a.launchable) com.kosherride.filter.apps.IconLoader.pngBase64(ctx, a.packageName)?.let { o.put("i", it) }
            out.put(o)
        }
        return out
    }

    private fun toList(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
    }
}
