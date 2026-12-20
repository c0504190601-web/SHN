package com.kosherride.filter.sync

import android.content.Context
import android.os.Build
import com.kosherride.filter.filter.DomainStore
import com.kosherride.filter.filter.MapsFilter
import com.kosherride.filter.firewall.FirewallController
import com.kosherride.filter.kiosk.KioskController
import com.kosherride.filter.kiosk.MenuStore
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
            .put("defaultAllow", com.kosherride.filter.apps.AppPolicyStore(ctx).defaultAllow)

        // תפריט הקיוסק: כל המשבצות, מחרוזת ריקה = לא הוגדרה אפליקציה
        val menuStore = MenuStore(ctx)
        val menu = JSONObject()
        (MenuStore.SLOTS + MenuStore.SHORTCUTS).forEach { menu.put(it.id, menuStore.packageFor(it).orEmpty()) }
        val kiosk = JSONObject().put("enabled", prefs.kioskEnabled).put("menu", menu)
            .put("touch", menuStore.touchEnabled).put("noShade", menuStore.noShade)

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
                    .put("browserAllow", JSONArray(DomainStore(ctx).appAllowed(info.packageName).sorted()))
                    .put("learnUntil", DomainStore(ctx).learnUntil(info.packageName))
                    .put("home", st.onHome)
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
            .put("kiosk", kiosk)
            .put("domains", domains)
            .put("mapsFilter", maps)
            .put("watermark", JSONObject()
                .put("enabled", com.kosherride.filter.watermark.WatermarkController.enabled(ctx))
                .put("position", com.kosherride.filter.watermark.WatermarkController.position(ctx)))
    }

    /** מחיל מדיניות שהתקבלה מהשרת על המכשיר. */
    fun apply(ctx: Context, policy: JSONObject) {
        val rm = RestrictionsManager(ctx)
        val fw = FirewallController(ctx)
        val kiosk = KioskController(ctx)
        val ds = DomainStore(ctx)

        // הגבלות
        section(ctx, "restrictions") { policy.optJSONObject("restrictions")?.let { r ->
            if (rm.isDeviceOwner()) {
                r.keys().forEach { id ->
                    val def = rm.byId(id) ?: return@forEach
                    val want = r.optBoolean(id, false)
                    if (rm.isApplied(def) != want) rm.apply(def, want)
                }
            }
        } }

        // חומת אש
        section(ctx, "firewall") { policy.optJSONObject("firewall")?.let { f ->
            fw.setFilterMode(f.optBoolean("filterMode", fw.filterMode()))
            fw.setBlockWholeDevice(f.optBoolean("blockWholeDevice", fw.blockWholeDevice()))
            if (f.has("defaultAllow")) {
                val st = com.kosherride.filter.apps.AppPolicyStore(ctx)
                if (st.defaultAllow != f.optBoolean("defaultAllow")) { st.defaultAllow = f.optBoolean("defaultAllow"); fw.rebuild() }
            }
            val wantOn = f.optBoolean("enabled", fw.isRunning())
            if (wantOn && !fw.isRunning()) fw.enable()
            else if (!wantOn && fw.isRunning()) fw.disable()
        } }

        // קיוסק
        section(ctx, "kiosk") { policy.optJSONObject("kiosk")?.let { k ->
            // קודם שיוך האייקונים, כדי שהפעלת הקיוסק תכלול את האפליקציות החדשות
            val opts = MenuStore(ctx)
            var shadeChanged = false
            if (k.has("touch")) opts.touchEnabled = k.optBoolean("touch", true)
            if (k.has("noShade") && k.optBoolean("noShade", true) != opts.noShade) {
                opts.noShade = k.optBoolean("noShade", true); shadeChanged = true
            }
            if (shadeChanged) kiosk.applyShade()
            k.optJSONObject("menu")?.let { menu ->
                val store = MenuStore(ctx)
                var menuChanged = false
                (MenuStore.SLOTS + MenuStore.SHORTCUTS).filter { menu.has(it.id) }.forEach { slot ->
                    val pkg = menu.optString(slot.id).ifBlank { null }
                    if (pkg != store.packageFor(slot)) { store.assign(slot, pkg); menuChanged = true }
                }
                if (menuChanged) kiosk.refreshLockTaskPackages()
            }
            val want = k.optBoolean("enabled", kiosk.isEnabled())
            if (want && !kiosk.isEnabled()) kiosk.enable()
            else if (!want && kiosk.isEnabled()) kiosk.disable()
        } }

        // דומיינים
        section(ctx, "domains") { policy.optJSONObject("domains")?.let { d ->
            runCatching { ds.listMode = DomainStore.ListMode.valueOf(d.optString("mode", "BLOCK")) }
            ds.setBlockedAll(toList(d.optJSONArray("blocked")))
            ds.setAllowedAll(toList(d.optJSONArray("allowed")))
        } }

        // אפליקציות
        section(ctx, "apps") { policy.optJSONObject("apps")?.let { a ->
            val mgr = com.kosherride.filter.apps.AppManager(ctx)
            val store = com.kosherride.filter.apps.AppPolicyStore(ctx)
            var netChanged = false
            var homeChanged = false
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
                o.optJSONArray("browserAllow")?.let { arr -> ds.setAppAllowedAll(pkg, toList(arr)) }
                val req = o.optLong("learnRequest", 0L)
                if (req > ds.lastLearnRequest(pkg)) { ds.setLastLearnRequest(pkg, req); ds.startLearning(pkg) }
                if (o.has("home") && o.optBoolean("home") != store.isOnHome(pkg)) {
                    mgr.setOnHome(pkg, o.optBoolean("home")); homeChanged = true
                }
                if (o.has("hidden") && o.optBoolean("hidden") != mgr.isHidden(pkg)) mgr.setHidden(pkg, o.optBoolean("hidden"))
                if (o.has("suspended") && o.optBoolean("suspended") != mgr.isSuspended(pkg)) mgr.setSuspended(pkg, o.optBoolean("suspended"))
                if (o.has("noUninstall") && o.optBoolean("noUninstall") != mgr.isUninstallBlocked(pkg)) mgr.setUninstallBlocked(pkg, o.optBoolean("noUninstall"))
            }
            if (netChanged) fw.rebuild()
            if (homeChanged && kiosk.isEnabled()) runCatching { kiosk.refreshLockTaskPackages() }
        } }

        // אייקון האפליקציה (מוצג / מוסתר) — נשלט מהאתר
        section(ctx, "icon") { policy.optJSONObject("icon")?.let { i ->
            val want = i.optBoolean("hidden", com.kosherride.filter.icon.IconVisibility.isHidden(ctx))
            if (want != com.kosherride.filter.icon.IconVisibility.isHidden(ctx)) com.kosherride.filter.icon.IconVisibility.setHidden(ctx, want)
        } }

        // הגנת איפוס (FRP)
        section(ctx, "frp") { policy.optJSONObject("frp")?.let { f ->
            val fm = com.kosherride.filter.devadmin.FrpManager
            val on = f.optBoolean("enabled", fm.enabled(ctx))
            val ids = f.optJSONArray("accounts")?.let { toList(it) } ?: fm.accounts(ctx)
            if (on != fm.enabled(ctx) || ids != fm.accounts(ctx)) fm.set(ctx, on, ids)
        } }

        // סמל כשרות על המסך
        section(ctx, "watermark") { policy.optJSONObject("watermark")?.let { w ->
            val wc = com.kosherride.filter.watermark.WatermarkController
            if (w.has("position")) wc.setPosition(ctx, w.optString("position"))
            wc.setEnabled(ctx, w.optBoolean("enabled", wc.enabled(ctx)))
        } }

        // סינון גוגל מפות
        section(ctx, "mapsFilter") { policy.optJSONObject("mapsFilter")?.let { m ->
            val mf = MapsFilter(ctx)
            mf.enabled = m.optBoolean("enabled", mf.enabled)
            mf.setExtraAll(toList(m.optJSONArray("extra")))
        } }

        EventLog.info(ctx, "Sync", "מדיניות מהשרת הוחלה")
    }

    /**
     * כל חלק במדיניות מוחל בנפרד: כשל בחלק אחד (למשל שירות שהמערכת סירבה להפעיל) נרשם ביומן
     * ולא עוצר את שאר החלקים — ולא מכשיל את כל הסנכרון שוב ושוב.
     */
    private inline fun section(ctx: Context, name: String, block: () -> Unit) {
        try { block() } catch (e: Exception) {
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
        com.kosherride.filter.apps.AppRepository(ctx).installedApps().take(400).forEach { a ->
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
