package com.kosherride.filter.logic

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.UserManager
import com.kosherride.filter.apps.AppPolicyStore
import com.kosherride.filter.chat.ChatStore
import com.kosherride.filter.filter.DomainStore
import com.kosherride.filter.update.AppUpdater
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.*
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap

/** בדיקות לקוד שאי אפשר לנסות בלי מכשיר: עדכון עצמי, הודעות ורשימות. המערכת מדומה. */
class LogicTest {
    private class Prefs : SharedPreferences {
        val m = ConcurrentHashMap<String, Any>()
        override fun getAll(): MutableMap<String, *> = m
        override fun getString(k: String, d: String?) = m[k] as? String ?: d
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(k: String, d: MutableSet<String>?) = m[k] as? MutableSet<String> ?: d
        override fun getInt(k: String, d: Int) = m[k] as? Int ?: d
        override fun getLong(k: String, d: Long) = m[k] as? Long ?: d
        override fun getFloat(k: String, d: Float) = m[k] as? Float ?: d
        override fun getBoolean(k: String, d: Boolean) = m[k] as? Boolean ?: d
        override fun contains(k: String) = m.containsKey(k)
        override fun edit() = object : SharedPreferences.Editor {
            val ops = ArrayList<() -> Unit>()
            private fun op(f: () -> Unit): SharedPreferences.Editor { ops.add(f); return this }
            private fun put(k: String, v: Any?) = op { if (v == null) m.remove(k) else m[k] = v }
            override fun putString(k: String, v: String?) = put(k, v)
            override fun putStringSet(k: String, v: MutableSet<String>?) = put(k, v?.toMutableSet())
            override fun putInt(k: String, v: Int) = put(k, v)
            override fun putLong(k: String, v: Long) = put(k, v)
            override fun putFloat(k: String, v: Float) = put(k, v)
            override fun putBoolean(k: String, v: Boolean) = put(k, v)
            override fun remove(k: String) = op { m.remove(k) }
            override fun clear() = op { m.clear() }
            override fun commit(): Boolean { ops.forEach { it() }; return true }
            override fun apply() { commit() }
        }
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private val store = ConcurrentHashMap<String, Prefs>()
    private lateinit var ctx: Context
    private lateinit var dpm: DevicePolicyManager
    private lateinit var info: PackageInfo

    @Before fun setup() {
        fwRunning(false)
        // מצב התהליך מתאפס כאילו האפליקציה עלתה מחדש
        for ((n, v) in listOf("rebooting" to false))
            AppUpdater::class.java.getDeclaredField(n).apply { isAccessible = true }.set(AppUpdater, v)
        dpm = mock(DevicePolicyManager::class.java)
        val um = mock(UserManager::class.java)
        val pm = mock(PackageManager::class.java)
        ctx = mock(Context::class.java)
        info = PackageInfo().apply { versionName = "3.60" }
        `when`(dpm.isDeviceOwnerApp(any())).thenReturn(true)
        `when`(pm.getPackageInfo(anyString(), anyInt())).thenReturn(info)
        `when`(ctx.applicationContext).thenReturn(ctx)
        `when`(ctx.packageName).thenReturn("com.kosherride.filter")
        `when`(ctx.packageManager).thenReturn(pm)
        `when`(ctx.getSystemService(Context.DEVICE_POLICY_SERVICE)).thenReturn(dpm)
        `when`(ctx.getSystemService(Context.USER_SERVICE)).thenReturn(um)
        val dir = File(System.getProperty("java.io.tmpdir"), "kr" + System.nanoTime()).apply { mkdirs() }
        `when`(ctx.cacheDir).thenReturn(dir); `when`(ctx.filesDir).thenReturn(dir)
        `when`(ctx.getSharedPreferences(anyString(), anyInt())).thenAnswer { store.getOrPut(it.getArgument(0)) { Prefs() } }
    }

    private fun upd() = ctx.getSharedPreferences("kosherride_update", 0)
    private fun midInstall(from: String) = upd().edit().putBoolean("reboot_after", true).putString("from_version", from)
        .putBoolean("locked", true).putBoolean("play_suspended", true).putString("lifted", UserManager.DISALLOW_INSTALL_APPS ?: "no_install_apps").commit()

    @Test fun versions() {
        assertTrue(AppUpdater.newer("3.60", "3.59")); assertTrue(AppUpdater.newer("3.100", "3.99")); assertTrue(AppUpdater.newer("4.0", "3.99"))
        assertFalse(AppUpdater.newer("3.59", "3.59")); assertFalse(AppUpdater.newer("3.9", "3.10"))
    }

    @Test fun updateShownOnlyWhenAdminSentIt() {
        assertNull(AppUpdater.available(ctx))
        AppUpdater.announced(ctx, "3.61"); assertEquals("3.61", AppUpdater.available(ctx))
        AppUpdater.announced(ctx, ""); assertNull(AppUpdater.available(ctx))
        AppUpdater.announced(ctx, "3.60"); assertNull(AppUpdater.available(ctx)) // כבר מותקנת
    }

    @Test fun updateFinished_restoresInstallBlock_rebootsOnce_thenBootRestoresRest() {
        midInstall("3.59")
        assertTrue(AppUpdater.busy(ctx))
        assertTrue(AppUpdater.finishUpdate(ctx)); assertTrue(AppUpdater.finishUpdate(ctx))
        AppUpdater.recoverIfStuck(ctx, false)
        verify(dpm, times(1)).reboot(any())
        verify(dpm).addUserRestriction(any(), any())
        // עד ההפעלה מחדש: Play ושורת המצב עדיין חסומים
        verify(dpm, never()).setPackagesSuspended(any(), any(), eq(false)); verify(dpm, never()).setStatusBarDisabled(any(), anyBoolean())
        setupProcessRestart()
        AppUpdater.recoverIfStuck(ctx, true)
        verify(dpm).setPackagesSuspended(any(), any(), eq(false)); verify(dpm).setStatusBarDisabled(any(), eq(false))
        verify(dpm, times(1)).reboot(any())
        assertFalse(AppUpdater.busy(ctx)); assertFalse(AppUpdater.needsRecovery(ctx))
    }

    @Test fun appOpenedBeforeSystemNotice_stillReboots_alsoFromOldVersion() {
        midInstall("3.59"); upd().edit().remove("from_version").commit() // גרסה 3.59 לא שמרה from_version
        AppUpdater.recoverIfStuck(ctx, false)
        verify(dpm, times(1)).reboot(any())
    }

    @Test fun rebootRefused_everythingRestored() {
        midInstall("3.59"); doThrow(IllegalStateException("call")).`when`(dpm).reboot(any())
        assertFalse(AppUpdater.finishUpdate(ctx))
        verify(dpm).setPackagesSuspended(any(), any(), eq(false)); verify(dpm).setStatusBarDisabled(any(), eq(false))
        assertFalse(AppUpdater.needsRecovery(ctx))
    }

    @Test fun installFailed_unblocksAndLetsUserCancel_statusBarSettingKept() {
        midInstall("3.60"); ctx.getSharedPreferences("kosherride_restrict", 0).edit().putBoolean("statusbar", true).commit()
        AppUpdater.installFailed(ctx, "x")
        assertTrue(AppUpdater.ui.value is AppUpdater.Ui.Failed); assertFalse(AppUpdater.busy(ctx))
        AppUpdater.recoverIfStuck(ctx, false) // בזמן שמסך הכישלון מוצג לא משחררים את הנעילה
        verify(dpm, never()).setStatusBarDisabled(any(), anyBoolean())
        AppUpdater.cancel(null, ctx)
        verify(dpm).setStatusBarDisabled(any(), eq(true)) // המנהל חסם אותה, אז היא נשארת חסומה
        assertFalse(AppUpdater.active); verify(dpm, never()).reboot(any())
    }

    @Test fun interruptedBeforeInstall_noReboot() {
        midInstall("3.60")
        AppUpdater.recoverIfStuck(ctx, false)
        verify(dpm, never()).reboot(any()); verify(dpm).addUserRestriction(any(), any()); assertFalse(AppUpdater.needsRecovery(ctx))
    }

    @Test fun browsingBlockedDuringInstall_andReleasedAfterBoot() {
        ctx.getSharedPreferences("kosherride_prefs", 0).edit().putBoolean("fw_enabled", true).commit()
        AppUpdater::class.java.getDeclaredMethod("liftInstallBlocks", Context::class.java).apply { isAccessible = true }.invoke(AppUpdater, ctx)
        verify(dpm).setAlwaysOnVpnPackage(any(), anyString(), eq(true)); assertTrue(AppUpdater.busy(ctx))
        upd().edit().putBoolean("reboot_after", true).putString("from_version", "3.59").commit()
        assertTrue(AppUpdater.finishUpdate(ctx))
        verify(dpm, never()).setAlwaysOnVpnPackage(any(), anyString(), eq(false))
        setupProcessRestart(); AppUpdater.recoverIfStuck(ctx, true)
        verify(dpm).setAlwaysOnVpnPackage(any(), anyString(), eq(false)); assertFalse(AppUpdater.busy(ctx))
    }

    private fun setupProcessRestart() =
        AppUpdater::class.java.getDeclaredField("rebooting").apply { isAccessible = true }.set(AppUpdater, false)

    @Test fun replySentBeforeMyMessage_isNotLost_andNotDuplicated() {
        val msgs = ArrayList<Triple<Long, Boolean, String>>(); var acked = 0L
        fun js(m: Triple<Long, Boolean, String>) = """{"id":"${m.first}","from_admin":${m.second},"body":"${m.third}","created_at":"2026-12-22T10:00:00Z"}"""
        val srv = ServerSocket(0)
        Thread {
            while (true) {
                val c = try { srv.accept() } catch (_: Exception) { break }
                c.use {
                    val inp = it.getInputStream().bufferedReader()
                    val first = inp.readLine(); var len = 0
                    while (true) { val h = inp.readLine(); if (h.isNullOrEmpty()) break
                        if (h.startsWith("Content-Length", true)) len = h.substringAfter(':').trim().toInt() }
                    repeat(len) { inp.read() } // הגוף הוא ASCII
                    val out = if (first.startsWith("POST")) { msgs.add(Triple(msgs.size + 1L, false, "me")); """{"message":${js(msgs.last())}}""" }
                    else { val since = first.substringAfter("since=").substringBefore(' ').toLong(); acked = since
                        """{"messages":[${msgs.filter { m -> m.first > since }.joinToString(",") { m -> js(m) }}]}""" }
                    it.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: ${out.length}\r\nConnection: close\r\n\r\n$out".toByteArray()); flush() }
                }
            }
        }.apply { isDaemon = true }.start()
        try {
            ctx.getSharedPreferences("kosherride_prefs", 0).edit().putString("server_url", "http://127.0.0.1:${srv.localPort}").putString("device_token", "t").commit()
            msgs.add(Triple(1L, true, "reply"))
            assertTrue(ChatStore.send(ctx, "hi").ok)
            assertTrue(ChatStore.pull(ctx))
            assertEquals(listOf("reply", "me"), ChatStore.all(ctx).map { it.body }); assertEquals(1, ChatStore.unseen(ctx))
            assertTrue(ChatStore.pull(ctx)); assertEquals(2L, acked)
            assertEquals(2, ChatStore.all(ctx).size); assertEquals(1, ChatStore.unseen(ctx))
        } finally { srv.close() }
    }

    @Test fun rulesForMissingApp_keptOnce() {
        AppPolicyStore(ctx).setDeferred("a.b", setOf("hidden", "noUninstall"))
        assertEquals(setOf("hidden", "noUninstall"), AppPolicyStore(ctx).takeDeferred("a.b"))
        assertTrue(AppPolicyStore(ctx).takeDeferred("a.b").isEmpty())
    }

    @Test fun parallelWrites_keepEverything() {
        val ds = (1..8).map { DomainStore(ctx) }; val ap = (1..8).map { AppPolicyStore(ctx) }
        (0 until 8).map { t -> Thread { repeat(100) { ds[t].addAppAllowed("p", "h$t-$it.com"); ap[t].markKnown("a$t-$it") } }.apply { start() } }.forEach { it.join() }
        assertEquals(800, DomainStore(ctx).appAllowed("p").size); assertEquals(800, AppPolicyStore(ctx).knownPackages().size)
    }

    // ---- חומת האש נדלקת וננעלת לבד ----
    private val me = "com.kosherride.filter"
    private fun prefs() = ctx.getSharedPreferences("kosherride_prefs", 0)
    private fun fwRunning(v: Boolean) =
        com.kosherride.filter.firewall.FirewallVpnService::class.java.getDeclaredField("running").apply { isAccessible = true }.set(null, v)
    private fun fw(running: Boolean = false): com.kosherride.filter.firewall.FirewallController { fwRunning(running); return com.kosherride.filter.firewall.FirewallController(ctx) }
    private fun turnedOn(n: Int = 1) = verify(dpm, times(n)).setAlwaysOnVpnPackage(any(), eq(me), eq(false))
    private fun apply(json: String) = com.kosherride.filter.sync.PolicyMapper.apply(ctx, org.json.JSONObject(json))

    @Test fun nothingBlocked_firewallNotTouched() {
        assertNull(fw().ensure()); turnedOn(0); assertFalse(prefs().getBoolean("fw_enabled", false))
    }

    @Test fun blockingAnApp_turnsOnAndLocks() {
        AppPolicyStore(ctx).setNetAllowed("a.b", false)
        fw().ensure()
        turnedOn(); assertTrue(prefs().getBoolean("fw_enabled", false))
        for (r in listOf(UserManager.DISALLOW_CONFIG_VPN, UserManager.DISALLOW_SAFE_BOOT, UserManager.DISALLOW_ADD_USER)) verify(dpm).addUserRestriction(any(), eq(r))
        verify(ctx).startService(any())
    }

    @Test fun alwaysOnRefused_isNotLocked() {
        AppPolicyStore(ctx).setNetAllowed("a.b", false)
        doThrow(UnsupportedOperationException()).`when`(dpm).setAlwaysOnVpnPackage(any(), any(), anyBoolean())
        fw().ensure(); verify(dpm, never()).addUserRestriction(any(), any())
    }

    @Test fun eachFilterFeature_switchesToFilterMode() {
        val on = listOf<() -> Unit>(
            { com.kosherride.filter.filter.AdBlocker(ctx).enabled = true }, { com.kosherride.filter.filter.MapsFilter(ctx).enabled = true },
            { AppPolicyStore(ctx).setInAppBrowserBlocked("a.b", true) }, { DomainStore(ctx).addBlocked("x.com") },
            { DomainStore(ctx).listMode = DomainStore.ListMode.ALLOW })
        for (f in on) {
            store.clear(); prefs().edit().putBoolean("fw_filter_mode", false).commit(); f(); fw().ensure()
            assertTrue(prefs().getBoolean("fw_filter_mode", false)); assertTrue(prefs().getBoolean("fw_enabled", false))
        }
        turnedOn(on.size)
    }

    @Test fun blockedAppOnly_keepsChosenMode() {
        prefs().edit().putBoolean("fw_filter_mode", false).commit(); AppPolicyStore(ctx).setNetAllowed("a.b", false)
        fw().ensure(); assertFalse(prefs().getBoolean("fw_filter_mode", true))
    }

    @Test fun wholeDeviceCut_isNotOpenedByAFilter_andFilterReturnsAfterwards() {
        val f = fw(); f.setWholeDeviceCut(true)
        assertTrue(prefs().getBoolean("fw_enabled", false)); assertFalse(prefs().getBoolean("fw_filter_mode", true))
        fwRunning(true); com.kosherride.filter.filter.AdBlocker(ctx).enabled = true; f.ensure()
        assertFalse(prefs().getBoolean("fw_filter_mode", true)); assertTrue(f.blockWholeDevice())
        f.setWholeDeviceCut(false); assertTrue(prefs().getBoolean("fw_filter_mode", false)); assertFalse(f.blockWholeDevice())
    }

    @Test fun siteTurnsFirewallOff_adsDoNotTurnItBackOn() {
        prefs().edit().putBoolean("fw_enabled", true).commit(); fwRunning(true)
        apply("""{"firewall":{"enabled":false,"filterMode":true},"adBlock":{"enabled":true},"mapsFilter":{"enabled":true,"extra":[]}}""")
        turnedOn(0); assertFalse(prefs().getBoolean("fw_enabled", true)); assertTrue(com.kosherride.filter.filter.AdBlocker(ctx).enabled)
        assertFalse(com.kosherride.filter.firewall.FirewallController(ctx).also { fwRunning(false) }.run { healIfDown(1); healIfDown(60_000) })
    }

    @Test fun siteTurnsFirewallOn_oncePerPolicy_andRespectsUnlockedExtras() {
        fwRunning(false)
        apply("""{"restrictions":{"vpn":true,"safe_boot":false},"firewall":{"enabled":true,"filterMode":true},"adBlock":{"enabled":true},"domains":{"mode":"BLOCK","blocked":["x.com"],"allowed":[]}}""")
        turnedOn(); verify(ctx, times(1)).startService(any())
        verify(dpm, never()).addUserRestriction(any(), eq(UserManager.DISALLOW_SAFE_BOOT)); verify(dpm).addUserRestriction(any(), eq(UserManager.DISALLOW_ADD_USER))
    }

    @Test fun stoppedFirewall_isRestarted_withSpacing_butNotDuringUpdate() {
        val f = fw(); f.enable(); turnedOn(1)
        assertFalse(f.healIfDown(1_000)); assertTrue(f.healIfDown(31_000)); turnedOn(2)
        assertTrue(f.healIfDown(61_000)); assertTrue(f.healIfDown(91_000)); assertTrue(f.healIfDown(121_000)); assertFalse(f.healIfDown(151_000)); assertTrue(f.healIfDown(800_000))
        fwRunning(true); assertFalse(f.healIfDown(900_000)); fwRunning(false)
        upd().edit().putBoolean("lockdown", true).commit()
        assertFalse(f.healIfDown(1_000_000)); assertFalse(f.healIfDown(1_100_000))
    }

    @Test fun turningOff_isNotUndone() {
        AppPolicyStore(ctx).setNetAllowed("a.b", false)
        val f = fw(); f.ensure(); fwRunning(true); f.disable(); fwRunning(false)
        assertFalse(f.healIfDown(1_000)); assertFalse(f.healIfDown(99_000)); turnedOn(1)
        verify(dpm).setAlwaysOnVpnPackage(any(), isNull(), eq(false))
    }

    @Test fun oldWholeCut_doesNotReturn_whenSomethingElseIsBlocked() {
        val f = fw(); f.setWholeDeviceCut(true); fwRunning(true); f.disable(); fwRunning(false)
        assertFalse(f.blockWholeDevice())
        prefs().edit().putBoolean("fw_block_all", true).putBoolean("fw_filter_mode", false).commit() // נשאר מגרסה קודמת
        com.kosherride.filter.filter.AdBlocker(ctx).enabled = true; f.ensure()
        assertFalse(f.blockWholeDevice()); assertTrue(f.filterMode()); assertTrue(prefs().getBoolean("fw_enabled", false))
    }

    @Test fun newApp_turnsFirewallOn_unlessAdminTurnedItOff() {
        val f = fw(); f.onNewAppPending(); turnedOn(1); assertTrue(prefs().getBoolean("fw_enabled", false))
        f.disable(); f.onNewAppPending(); turnedOn(1); assertFalse(prefs().getBoolean("fw_enabled", true))
        f.enable(); turnedOn(2); f.onNewAppPending(); turnedOn(2)
    }

    @Test fun siteSwitchesDefaultToBlock_approvedAppStays_restBlocked() {
        val a = AppPolicyStore(ctx)
        apply("""{"firewall":{"enabled":true,"filterMode":true,"defaultAllow":false},"apps":{"ok.app":{"net":true},"other.app":{"hidden":false}}}""")
        assertFalse(a.defaultAllow); assertTrue(a.isNetAllowed("ok.app")); assertFalse(a.isNetAllowed("other.app"))
    }

    @Test fun samePolicyTwice_doesNotRebuild() {
        val p = """{"firewall":{"enabled":true,"filterMode":true,"defaultAllow":true,"blockWholeDevice":false},"adBlock":{"enabled":true}}"""
        apply(p); fwRunning(true); apply(p); turnedOn(1); verify(ctx, times(1)).startService(any())
    }

    @Test fun modeChangedOnSite_rebuildsOnce() {
        prefs().edit().putBoolean("fw_enabled", true).commit(); fwRunning(true)
        apply("""{"firewall":{"enabled":true,"filterMode":false,"defaultAllow":false},"apps":{"a.b":{"net":true}}}""")
        turnedOn(0); verify(ctx, times(1)).startService(any())
    }

    // ---- מנוע הסינון: ההחלטה על כל כתובת, והתשובה שחוזרת לאפליקציה ----
    private val pkgOf = mapOf(10001 to "bank.app", 10002 to "blocked.app", 10003 to "new.app", 10004 to "com.google.android.apps.maps")
    private fun dns(): com.kosherride.filter.filter.DnsFilter {
        val pm = ctx.packageManager
        `when`(pm.getPackagesForUid(anyInt())).thenAnswer { pkgOf[it.getArgument<Int>(0)]?.let { p -> arrayOf(p) } }
        `when`(ctx.getSystemService(Context.CONNECTIVITY_SERVICE)).thenReturn(mock(android.net.ConnectivityManager::class.java))
        return com.kosherride.filter.filter.DnsFilter(mock(android.net.VpnService::class.java), ctx)
    }
    private fun com.kosherride.filter.filter.DnsFilter.ok(host: String, uid: Int) =
        javaClass.getDeclaredMethod("decide", String::class.java, Int::class.java).apply { isAccessible = true }.invoke(this, host, uid) as Boolean
    private fun seeded() = AppPolicyStore(ctx).also { it.seedKnownIfEmpty(setOf("bank.app", "blocked.app", "com.google.android.apps.maps")) }

    @Test fun dns_perApp_andNewApps() {
        val a = seeded(); a.setNetAllowed("blocked.app", false); val d = dns()
        assertTrue(d.ok("bank.co.il", 10001)); assertFalse(d.ok("bank.co.il", 10002)); assertFalse(d.ok("bank.co.il", 10003))
        assertTrue(d.ok("time.android.com", 1000)) // רכיב ליבה לא נחסם
        a.setNetAllowed("new.app", true); a.markKnown("new.app"); assertTrue(d.ok("x.com", 10003))
        a.defaultAllow = false
        assertFalse(d.ok("bank.co.il", 10001)); assertTrue(d.ok("x.com", 10003)); assertTrue(d.ok("time.android.com", 1000))
        a.defaultAllow = true; assertTrue(d.ok("bank.co.il", 10001)); assertFalse(d.ok("bank.co.il", 10002))
    }

    @Test fun dns_ads_maps_lists_andEncryptedDns() {
        seeded(); val d = dns(); val ds = DomainStore(ctx)
        assertTrue(d.ok("ads.doubleclick.net", 10001))
        com.kosherride.filter.filter.AdBlocker(ctx).enabled = true
        assertFalse(d.ok("ads.doubleclick.net", 10001)); assertFalse(d.ok("DoubleClick.net", 1000)); assertTrue(d.ok("notdoubleclick.net", 10001))
        ds.addAllowed("ads.doubleclick.net"); assertTrue(d.ok("ads.doubleclick.net", 10001)); ds.removeAllowed("ads.doubleclick.net")
        com.kosherride.filter.filter.MapsFilter(ctx).enabled = true
        assertFalse(d.ok("lh5.googleusercontent.com", 10004)); assertTrue(d.ok("lh5.googleusercontent.com", 10001)); assertTrue(d.ok("maps.googleapis.com", 10004))
        ds.addBlocked("www.Bad.com"); assertFalse(d.ok("bad.com", 10001)); assertFalse(d.ok("m.bad.com", 10001)); assertTrue(d.ok("notbad.com", 10001))
        assertFalse(d.ok("dns.google", 10001)); assertFalse(d.ok("chrome.cloudflare-dns.com", 10001))
        ds.listMode = DomainStore.ListMode.ALLOW; ds.addAllowed("good.com")
        assertTrue(d.ok("www.good.com", 10001)); assertFalse(d.ok("other.com", 10001)); assertFalse(d.ok("ads.doubleclick.net", 10001))
    }

    @Test fun dns_inAppBrowser_learnsThenBlocks() {
        seeded(); val d = dns(); val ds = DomainStore(ctx); val mgr = com.kosherride.filter.apps.AppManager(ctx)
        mgr.setInAppBrowserBlocked("bank.app", true); assertTrue(ds.isLearning("bank.app"))
        assertTrue(d.ok("api.bank.co.il", 10001)); assertTrue(d.ok("cdn.bank-static.com", 10001))
        assertEquals(setOf("bank.co.il", "bank-static.com"), ds.appAllowed("bank.app"))
        ds.stopLearning("bank.app")
        assertTrue(d.ok("www.bank.co.il", 10001)); assertFalse(d.ok("news.com", 10001)); assertTrue(d.ok("news.com", 10004))
        mgr.setInAppBrowserBlocked("bank.app", false); assertTrue(d.ok("news.com", 10001))
    }

    private fun query(host: String): ByteArray {
        val q = java.io.ByteArrayOutputStream()
        q.write(byteArrayOf(0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0)); host.split('.').forEach { q.write(it.length); q.write(it.toByteArray()) }
        q.write(byteArrayOf(0, 0, 1, 0, 1)); val dns = q.toByteArray(); val total = 28 + dns.size
        val p = ByteArray(total); p[0] = 0x45; p[2] = (total shr 8).toByte(); p[3] = total.toByte(); p[8] = 64; p[9] = 17
        byteArrayOf(10, 111, 0, 2, 10, 111, 0, 1).copyInto(p, 12); p[20] = 0x9C.toByte(); p[21] = 0x40; p[23] = 53
        p[24] = ((8 + dns.size) shr 8).toByte(); p[25] = (8 + dns.size).toByte(); dns.copyInto(p, 28); return p
    }

    @Test fun dns_blockedAnswer_isValidPacket_andBadPacketsAreDropped() {
        com.kosherride.filter.filter.AdBlocker(ctx).enabled = true; val d = dns(); val q = query("ads.doubleclick.net")
        val r = d.handle(q, q.size)!!
        assertEquals(q.size, r.size); assertArrayEquals(byteArrayOf(10, 111, 0, 1, 10, 111, 0, 2), r.copyOfRange(12, 20)) // הכתובות התהפכו
        assertEquals(53, r[21].toInt()); assertEquals(0x9C.toByte(), r[22]); assertEquals(0x40.toByte(), r[23])
        var sum = 0; for (i in 0 until 20 step 2) sum += ((r[i].toInt() and 255) shl 8) or (r[i + 1].toInt() and 255)
        while (sum ushr 16 != 0) sum = (sum and 0xFFFF) + (sum ushr 16); assertEquals(0xFFFF, sum) // checksum תקין
        assertEquals(0x12.toByte(), r[28]); assertEquals(3, r[31].toInt() and 15); assertTrue(r[30].toInt() and 0x80 != 0)
        val rnd = java.util.Random(7)
        repeat(20000) { // מנות משובשות לא מפילות את המנוע
            val b = q.copyOf(rnd.nextInt(q.size + 1)); repeat(rnd.nextInt(4)) { if (b.size > 0) b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() }
            if (b.size < 28 || b[9].toInt() != 17) assertNull(d.handle(b, b.size))
        }
    }

    @Test fun dns_cacheTimesAreZeroed() {
        val d = dns(); val q = query("a.co")
        val dnsPart = q.copyOfRange(28, q.size); dnsPart[7] = 2 // שתי תשובות
        fun rr(ttl: Int) = byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, (ttl shr 8).toByte(), ttl.toByte(), 0, 4, 1, 2, 3, 4)
        val resp = dnsPart + rr(300) + rr(60)
        val min = d.javaClass.getDeclaredMethod("zeroTtls", ByteArray::class.java).apply { isAccessible = true }.invoke(d, resp) as Long
        assertEquals(60L, min); for (o in listOf(dnsPart.size, dnsPart.size + 16)) for (k in 6..9) assertEquals(0, resp[o + k].toInt())
        assertNull(d.javaClass.getDeclaredMethod("zeroTtls", ByteArray::class.java).apply { isAccessible = true }.invoke(d, resp.copyOf(resp.size - 3)))
    }

    // ---- מהמכשיר לאתר וחזרה: אותן הגדרות בדיוק ----
    @Test fun settingsSurviveRoundTrip_toSiteAndBack() {
        val pm = ctx.packageManager
        fun ai(p: String, u: Int) = android.content.pm.ApplicationInfo().apply { packageName = p; uid = u; flags = android.content.pm.ApplicationInfo.FLAG_INSTALLED }
        `when`(pm.getInstalledApplications(anyInt())).thenReturn(listOf(ai("bank.app", 10001), ai("blocked.app", 10002), ai("hid.app", 10005), ai("new.app", 10003)))
        val hidden = HashSet<String>(); val susp = HashSet<String>(); val nou = HashSet<String>(); val restr = HashSet<String>()
        `when`(dpm.isApplicationHidden(any(), anyString())).thenAnswer { hidden.contains(it.getArgument(1)) }
        `when`(dpm.setApplicationHidden(any(), anyString(), anyBoolean())).thenAnswer { if (it.getArgument(2)) hidden.add(it.getArgument(1)) else hidden.remove(it.getArgument<String>(1)); true }
        `when`(dpm.isPackageSuspended(any(), anyString())).thenAnswer { susp.contains(it.getArgument(1)) }
        `when`(dpm.setPackagesSuspended(any(), any(), anyBoolean())).thenAnswer { val p = it.getArgument<Array<String>>(1); if (it.getArgument(2)) susp.addAll(p) else susp.removeAll(p.toSet()); emptyArray<String>() }
        `when`(dpm.isUninstallBlocked(any(), anyString())).thenAnswer { nou.contains(it.getArgument(1)) }
        doAnswer { if (it.getArgument(2)) nou.add(it.getArgument(1)) else nou.remove(it.getArgument<String>(1)); null }.`when`(dpm).setUninstallBlocked(any(), anyString(), anyBoolean())
        val um = ctx.getSystemService(Context.USER_SERVICE) as UserManager
        `when`(um.hasUserRestriction(anyString())).thenAnswer { restr.contains(it.getArgument(0)) }
        doAnswer { restr.add(it.getArgument(1)); null }.`when`(dpm).addUserRestriction(any(), anyString())
        doAnswer { restr.remove(it.getArgument<String>(1)); null }.`when`(dpm).clearUserRestriction(any(), anyString())

        val a = AppPolicyStore(ctx); a.seedKnownIfEmpty(setOf("bank.app", "blocked.app", "hid.app"))
        val mgr = com.kosherride.filter.apps.AppManager(ctx); val ds = DomainStore(ctx)
        a.setNetAllowed("blocked.app", false); a.setInAppBrowserBlocked("bank.app", true); ds.addAppAllowed("bank.app", "bank.co.il")
        assertTrue(mgr.setHidden("hid.app", true).ok); assertTrue(mgr.setSuspended("blocked.app", true).ok); assertTrue(mgr.setUninstallBlocked("bank.app", true).ok)
        ds.addBlocked("bad.com"); ds.addAllowed("ok.com"); com.kosherride.filter.filter.AdBlocker(ctx).enabled = true
        com.kosherride.filter.filter.MapsFilter(ctx).apply { enabled = true; addExtra("extra.com") }
        fw().ensure(); fwRunning(true)
        val first = com.kosherride.filter.sync.PolicyMapper.toJson(ctx)
        assertTrue(first.getJSONObject("apps").getJSONObject("new.app").getBoolean("pending")); assertTrue(first.getJSONObject("firewall").getBoolean("enabled"))

        apply(first.toString()); assertTrue(first.similar(com.kosherride.filter.sync.PolicyMapper.toJson(ctx))) // החלה של אותו מצב לא משנה כלום

        // מכשיר ריק שמקבל את אותן הגדרות מגיע לאותו מצב
        store.clear(); hidden.clear(); susp.clear(); nou.clear(); restr.clear(); fwRunning(false)
        AppPolicyStore(ctx).seedKnownIfEmpty(setOf("bank.app", "blocked.app", "hid.app"))
        apply(first.toString()); val second = com.kosherride.filter.sync.PolicyMapper.toJson(ctx)
        for (o in listOf(first, second)) o.getJSONObject("apps").let { m -> m.keySet().forEach { m.getJSONObject(it).remove("learnUntil") } }
        assertTrue("$first\n$second", first.similar(second))
    }

    // ---- תיקוני 3.68 ----
    private fun js(t: String) = org.json.JSONObject(t)
    private fun merged(b: String, m: String, t: String) = com.kosherride.filter.sync.PolicyMerge.merge(js(b), js(m), js(t))
    private fun prefsOf(n: String) = ctx.getSharedPreferences(n, 0)

    @Test fun merge_keepsLocalChange_andTakesSiteChange() {
        val r = merged("""{"apps":{"a":{"net":true},"b":{"net":true}},"adBlock":{"enabled":false},"domains":{"blocked":["x","y"]}}""",
            """{"apps":{"a":{"net":false},"b":{"net":true}},"adBlock":{"enabled":false},"domains":{"blocked":["x","y","local"]}}""",
            """{"apps":{"a":{"net":true},"b":{"net":true}},"adBlock":{"enabled":true},"domains":{"blocked":["y","site"]},"pin":{"rev":5}}""")
        assertFalse(r.getJSONObject("apps").getJSONObject("a").getBoolean("net")) // החסימה במכשיר נשארה
        assertTrue(r.getJSONObject("adBlock").getBoolean("enabled")); assertEquals(5, r.getJSONObject("pin").getInt("rev"))
        assertEquals("""["y","local","site"]""", r.getJSONObject("domains").getJSONArray("blocked").toString())
    }

    @Test fun merge_siteDeletedField_isNotSentBack() {
        val r = merged("""{"a":{"net":true,"h":1}}""", """{"a":{"net":true,"h":2}}""", """{"a":{"h":1}}""")
        assertFalse(r.getJSONObject("a").has("net")); assertEquals(2, r.getJSONObject("a").getInt("h"))
    }

    @Test fun sync_localBlockSurvivesUnrelatedSiteChange() {
        var version = 1; var policy = "{}"; var reported: org.json.JSONObject? = null
        val srv = ServerSocket(0)
        Thread {
            while (true) {
                val c = try { srv.accept() } catch (_: Exception) { break }
                c.use {
                    val inp = it.getInputStream(); fun line(): String { val b = java.io.ByteArrayOutputStream(); while (true) { val x = inp.read(); if (x < 0 || x == 10) break; if (x != 13) b.write(x) }; return b.toString("UTF-8") }
                    val first = line(); var len = 0
                    while (true) { val h = line(); if (h.isEmpty()) break; if (h.startsWith("Content-Length", true)) len = h.substringAfter(':').trim().toInt() }
                    val body = String(inp.readNBytes(len), Charsets.UTF_8)
                    val out = when {
                        first.contains("/status") -> { val j = js(body); val stale = j.getInt("appliedVersion") != version
                            if (!stale) reported = j.getJSONObject("reported").getJSONObject("state"); """{"ok":true,"stale":$stale}""" }
                        first.contains("/sync") -> """{"version":$version,"policy":$policy}"""
                        else -> "{}"
                    }.toByteArray()
                    it.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
                }
            }
        }.apply { isDaemon = true }.start()
        try {
            prefs().edit().putString("server_url", "http://127.0.0.1:${srv.localPort}").putString("device_token", "t").commit()
            val ai = android.content.pm.ApplicationInfo().apply { packageName = "a.b"; uid = 10050; flags = android.content.pm.ApplicationInfo.FLAG_INSTALLED }
            `when`(ctx.packageManager.getInstalledApplications(anyInt())).thenReturn(listOf(ai))
            val c = com.kosherride.filter.sync.SyncClient(ctx)
            assertTrue(c.sync()); assertTrue(reported!!.getJSONObject("apps").getJSONObject("a.b").getBoolean("net"))
            // האתר משנה פרסומות לפי הדיווח הישן; באותו זמן המנהל חוסם אפליקציה במכשיר, והדיווח עוד לא יצא
            policy = js(reported.toString()).apply { put("adBlock", js("""{"enabled":true}""")) }.toString(); version = 2
            AppPolicyStore(ctx).setNetAllowed("a.b", false)
            assertTrue(c.sync())
            assertFalse(AppPolicyStore(ctx).isNetAllowed("a.b")); assertTrue(com.kosherride.filter.filter.AdBlocker(ctx).enabled)
            assertFalse(reported!!.getJSONObject("apps").getJSONObject("a.b").getBoolean("net"))
        } finally { srv.close() }
    }

    @Test fun siteBlocksOnlyAnApp_deviceUsesFullBlockMode_evenIfSiteAskedForFilter() {
        prefs().edit().putBoolean("fw_enabled", true).putBoolean("fw_filter_mode", true).commit(); fwRunning(true)
        apply("""{"firewall":{"enabled":true,"filterMode":true},"apps":{"a.b":{"net":false}}}""")
        assertFalse(prefs().getBoolean("fw_filter_mode", true)); verify(ctx, times(1)).startService(any())
        apply("""{"firewall":{"enabled":true,"filterMode":false},"adBlock":{"enabled":true},"apps":{"a.b":{"net":false}}}""")
        assertTrue(prefs().getBoolean("fw_filter_mode", false))
    }

    @Test fun staleWholeCut_inFilterMode_doesNotCutDevice() {
        prefs().edit().putBoolean("fw_enabled", true).commit(); fwRunning(true)
        apply("""{"firewall":{"enabled":true,"filterMode":true,"blockWholeDevice":true},"apps":{"a.b":{"net":false}}}""")
        assertFalse(prefs().getBoolean("fw_block_all", true))
        apply("""{"firewall":{"enabled":true,"filterMode":false,"blockWholeDevice":true},"adBlock":{"enabled":true}}""")
        assertTrue(prefs().getBoolean("fw_block_all", false)); assertFalse(prefs().getBoolean("fw_filter_mode", true))
    }

    @Test fun removingLastFilter_returnsToFullBlock() {
        com.kosherride.filter.filter.AdBlocker(ctx).enabled = true; AppPolicyStore(ctx).setNetAllowed("a.b", false)
        val f = fw(); f.ensure(); assertTrue(f.filterMode())
        com.kosherride.filter.filter.AdBlocker(ctx).enabled = false; f.ensureMode(); assertFalse(f.filterMode())
    }

    @Test fun strictApps_exemptsAllowedOnly_andOnlyInFilterMode() {
        fun ai(p: String, u: Int) = android.content.pm.ApplicationInfo().apply { packageName = p; uid = u; flags = android.content.pm.ApplicationInfo.FLAG_INSTALLED }
        `when`(ctx.packageManager.getInstalledApplications(anyInt())).thenReturn(listOf(ai("ok.app", 10001), ai("bad.app", 10002), ai("android", 1000), ai(me, 10009)))
        AppPolicyStore(ctx).setNetAllowed("bad.app", false)
        val m = com.kosherride.filter.firewall.FirewallController::class.java.getDeclaredMethod("strictExempt").apply { isAccessible = true }
        prefs().edit().putBoolean("fw_strict_apps", true).putBoolean("fw_filter_mode", true).commit()
        // SDK_INT הוא 0 בבדיקות, ולכן כאן רק מוודאים שבגרסה ישנה האפשרות לא מופעלת
        assertNull(m.invoke(fw()))
    }

    @Test fun learning_endsAfterReboot_whateverTheDateIs() {
        val ds = DomainStore(ctx); ds.startLearning("p"); assertTrue(ds.isLearning("p"))
        prefsOf("kosherride_dns").edit().putInt("learnboot_p", 77).putLong("learn_p", Long.MAX_VALUE).commit()
        assertFalse(ds.isLearning("p")); assertEquals(0L, ds.learnUntil("p"))
        assertFalse(prefsOf("kosherride_dns").contains("learnmono_p"))
    }

    @Test fun pinWait_thatEnded_isErased() {
        val clock = mockStatic(android.os.SystemClock::class.java)
        try {
            clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenReturn(100_000L)
            val pm = com.kosherride.filter.security.PinManager(ctx)
            prefs().edit().putInt("pin_failed", 5).putLong("pin_lock_until", 130_000L).commit()
            assertEquals(30_000L, pm.lockRemainingMs())
            clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenReturn(131_000L)
            assertEquals(0L, pm.lockRemainingMs())
            clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenReturn(5_000L) // הפעלה מחדש
            assertEquals(0L, pm.lockRemainingMs())
        } finally { clock.close() }
    }

    @Test fun baseDomain_usesPublicSuffixList() {
        fun b(h: String) = DomainStore.baseDomain(h)
        assertEquals("facebook.com", b("m.facebook.com")); assertEquals("ynet.co.il", b("www.ynet.co.il")); assertEquals("a.co", b("a.co"))
        assertEquals("user.github.io", b("x.user.github.io")); assertEquals("user.blogspot.co.il", b("user.blogspot.co.il"))
        assertEquals("bucket.s3.amazonaws.com", b("bucket.s3.amazonaws.com")); assertEquals("d1.cloudfront.net", b("d1.cloudfront.net"))
        assertEquals("me.onrender.com", b("me.onrender.com")); assertEquals("me.workers.dev", b("a.me.workers.dev")); assertEquals("", b("github.io"))
    }

    @Test fun typedAddress_isCleaned_hebrewBecomesPunycode() {
        assertEquals("example.com", DomainStore.cleanInput(" https://www.Example.com:80/a?b ")); assertEquals("example.com", DomainStore.cleanInput("*.example.com"))
        assertEquals("", DomainStore.cleanInput("hello")); assertEquals("", DomainStore.cleanInput("a b.com"))
        val he = DomainStore.cleanInput("\u05D3\u05D5\u05D2\u05DE\u05D4.com"); assertTrue(he, he.startsWith("xn--") && he.endsWith(".com"))
        DomainStore(ctx).addBlocked("\u05D3\u05D5\u05D2\u05DE\u05D4.com"); seeded(); assertFalse(dns().ok(he, 10001))
    }

    @Test fun allowListMode_keepsConnectivityCheckAndClock() {
        seeded(); val d = dns(); DomainStore(ctx).listMode = DomainStore.ListMode.ALLOW
        assertTrue(d.ok("connectivitycheck.gstatic.com", 1073)); assertTrue(d.ok("2.android.pool.ntp.org", 1000)); assertFalse(d.ok("www.google.com", 10001))
    }

    @Test fun missedInstall_isCompletedLater() {
        val a = AppPolicyStore(ctx); a.seedKnownIfEmpty(setOf("old.app")); a.setDeferred("new.app", setOf("hidden"))
        val ai = android.content.pm.ApplicationInfo().apply { packageName = "new.app"; uid = 10007; flags = android.content.pm.ApplicationInfo.FLAG_INSTALLED }
        `when`(ctx.packageManager.getInstalledApplications(anyInt())).thenReturn(listOf(ai))
        `when`(dpm.setApplicationHidden(any(), anyString(), anyBoolean())).thenReturn(true)
        fwRunning(false); com.kosherride.filter.apps.PackageChangeReceiver.catchUp(ctx)
        verify(dpm).setApplicationHidden(any(), eq("new.app"), eq(true)); turnedOn(1); assertTrue(a.takeDeferred("new.app").isEmpty())
    }

    @Test fun siteClearsLearnedList_onlyWhenAdminEdited() {
        val ds = DomainStore(ctx); ds.addAppAllowed("p", "a.com")
        apply("""{"apps":{"p":{"browserAllow":[]}}}"""); assertEquals(setOf("a.com"), ds.appAllowed("p"))
        apply("""{"apps":{"p":{"browserAllow":[],"browserAllowRev":9}}}"""); assertTrue(ds.appAllowed("p").isEmpty())
        ds.addAppAllowed("p", "b.com"); apply("""{"apps":{"p":{"browserAllow":[],"browserAllowRev":9}}}"""); assertEquals(setOf("b.com"), ds.appAllowed("p"))
    }

    @Test fun refusedRestriction_isReportedToSite() {
        `when`(dpm.setStatusBarDisabled(any(), anyBoolean())).thenReturn(false)
        apply("""{"restrictions":{"statusbar":true}}""")
        assertTrue(prefsOf("kosherride_sync").getString("failures", "")!!.contains("\u05E9\u05D5\u05E8\u05EA"))
        apply("""{"restrictions":{"statusbar":false}}"""); assertEquals("[]", prefsOf("kosherride_sync").getString("failures", ""))
    }
}
