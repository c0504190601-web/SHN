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
}
