package com.kosherride.filter.kiosk

import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import com.kosherride.filter.R
import com.kosherride.filter.admin.AdminReceiver

private enum class BScreen { MAIN, SPEAKER, PAIRED, SCAN, DEVMENU, DETAIL, SETTINGS, NAME, CONFIRM }

private val HEB_TAP3 = arrayOf(" 0", ".-1", "דהו2", "אבג3", "מםנן4", "יכךל5", "זחט6", "רשת7", "צץק8", "סעפף9")

internal data class BtDev(val name: String, val addr: String, val bonded: Boolean)

/** בלוטות' בסגנון הפרו 30: רמקול · התקן מצומד · הגדרות (מצב, נראות, שם). */
@SuppressLint("MissingPermission")
class Pro30BluetoothModel(private val ctx: Context) {
    var visible by mutableStateOf(false)
    private var tick by mutableIntStateOf(0)
    private var screen by mutableStateOf(BScreen.MAIN)
    private var mainSel by mutableIntStateOf(0)
    private var sel by mutableIntStateOf(0)
    private var menuSel by mutableIntStateOf(0)
    private var setSel by mutableIntStateOf(0)
    private var found = mutableListOf<BtDev>()
    private var scanning = false
    private var connected = mutableSetOf<String>()
    private var a2dp: BluetoothProfile? = null
    private var message by mutableStateOf<String?>(null)
    private var nameBuf = ""
    private var lastTapKey = -1
    private var lastTapAt = 0L
    private var tapIndex = 0
    private var confirmAll = false
    private var registered = false

    internal val mainItems = listOf("רמקול", "התקן מצומד", "הגדרות")
    private fun adapter(): BluetoothAdapter? = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull()

    internal fun tickRead() = tick
    private fun bump() { tick++ }
    internal fun message() = message
    internal fun isMain() = screen == BScreen.MAIN
    internal fun isList() = screen == BScreen.SPEAKER || screen == BScreen.PAIRED || screen == BScreen.SCAN
    internal fun isDevMenu() = screen == BScreen.DEVMENU
    internal fun isDetail() = screen == BScreen.DETAIL
    internal fun isSettings() = screen == BScreen.SETTINGS
    internal fun isName() = screen == BScreen.NAME
    internal fun isConfirm() = screen == BScreen.CONFIRM
    internal fun isPairedScreen() = screen == BScreen.PAIRED
    internal fun mainSelected() = mainSel
    internal fun menuSelected() = menuSel
    internal fun settingsSelected() = setSel
    internal fun on() = runCatching { adapter()?.isEnabled == true }.getOrDefault(false)
    internal fun visibleToOthers() = runCatching { adapter()?.scanMode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE }.getOrDefault(false)
    internal fun myName(): String = runCatching { adapter()?.name }.getOrNull() ?: "-"
    internal fun nameBuf() = nameBuf + "|"
    internal fun confirmText() = if (confirmAll) "למחוק את כל ההתקנים?" else "למחוק?"
    internal fun isScanning() = scanning

    internal fun rows(): List<BtDev> {
        tick
        return when (screen) {
            BScreen.SCAN -> found.toList()
            else -> runCatching { adapter()?.bondedDevices?.map { BtDev(it.name ?: it.address, it.address, true) } }.getOrNull().orEmpty()
        }
    }
    private fun listCount() = rows().size + if (screen == BScreen.PAIRED) 1 else 0
    internal fun hasAddRow() = screen == BScreen.PAIRED
    internal fun selected() = sel.coerceIn(0, (listCount() - 1).coerceAtLeast(0))
    internal fun isConnected(d: BtDev) = d.addr in connected
    private fun currentDev(): BtDev? {
        val i = selected() - if (screen == BScreen.PAIRED) 1 else 0
        return rows().getOrNull(i)
    }
    private var devForMenu: BtDev? = null
    internal fun devMenuItems() = listOf(if (devForMenu?.addr in connected) "ניתוק" else "חיבור", "מחיקה", "מחק הכל", "פרטי התקן")
    internal fun detailLines(): List<String> {
        val d = devForMenu ?: return emptyList()
        val bd = runCatching { adapter()?.getRemoteDevice(d.addr) }.getOrNull()
        val type = when (bd?.bluetoothClass?.majorDeviceClass) {
            android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO -> "שמע"
            android.bluetooth.BluetoothClass.Device.Major.PHONE -> "טלפון"
            android.bluetooth.BluetoothClass.Device.Major.COMPUTER -> "מחשב"
            android.bluetooth.BluetoothClass.Device.Major.PERIPHERAL -> "מקלדת/עכבר"
            else -> "אחר"
        }
        return listOf(d.name, d.addr, "סוג התקן: $type", if (d.addr in connected) "מחובר" else "לא מחובר")
    }

    internal fun title() = when (screen) {
        BScreen.MAIN -> "בלוטות"; BScreen.SPEAKER -> "רמקול"; BScreen.PAIRED -> "התקן מצומד"
        BScreen.SCAN -> if (scanning) "מחפש..." else "התקן התגלה"
        BScreen.DEVMENU -> "פרטי התקן"; BScreen.DETAIL -> "פרטי התקן"
        BScreen.SETTINGS -> "הגדרות"; BScreen.NAME -> "שם הבלוטות' שלי"; BScreen.CONFIRM -> "מחיקה"
    }
    internal fun softLeft() = when (screen) {
        BScreen.PAIRED, BScreen.SPEAKER -> if (selected() == 0 && screen == BScreen.PAIRED) "אישור" else "אפשרויות"
        BScreen.NAME -> "שמירה"
        else -> "אישור"
    }

    // ---- חיי המסך ----
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val d = if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            else @Suppress("DEPRECATION") i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (d != null && found.none { it.addr == d.address }) found.add(BtDev(runCatching { d.name }.getOrNull() ?: d.address, d.address, d.bondState == BluetoothDevice.BOND_BONDED))
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> scanning = false
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED, BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val d = if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            else @Suppress("DEPRECATION") i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (d != null) {
                        if (i.action == BluetoothDevice.ACTION_ACL_CONNECTED) connected.add(d.address)
                        if (i.action == BluetoothDevice.ACTION_ACL_DISCONNECTED) connected.remove(d.address)
                        if (i.action == BluetoothDevice.ACTION_BOND_STATE_CHANGED) {
                            when (i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)) {
                                BluetoothDevice.BOND_BONDED -> message = "צימוד הושלם"
                                BluetoothDevice.BOND_NONE -> if (screen == BScreen.SCAN) message = "צימוד נכשל"
                            }
                        }
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {}
            }
            bump()
        }
    }

    private fun grant() {
        runCatching {
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = AdminReceiver.component(ctx)
            if (dpm.isDeviceOwnerApp(ctx.packageName)) for (p in listOf(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.BLUETOOTH_SCAN))
                dpm.setPermissionGrantState(admin, ctx.packageName, p, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }
    }

    fun open() {
        grant()
        screen = BScreen.MAIN; mainSel = 0; message = null; visible = true
        if (!registered) {
            val f = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND); addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED); addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            }
            runCatching { ctx.registerReceiver(receiver, f); registered = true }
        }
        runCatching {
            adapter()?.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    a2dp = proxy
                    connected.addAll(proxy.connectedDevices.map { it.address }); bump()
                }
                override fun onServiceDisconnected(profile: Int) { a2dp = null }
            }, BluetoothProfile.A2DP)
        }
        bump()
    }

    private fun close() {
        stopScan()
        if (registered) { runCatching { ctx.unregisterReceiver(receiver) }; registered = false }
        runCatching { a2dp?.let { adapter()?.closeProfileProxy(BluetoothProfile.A2DP, it) } }
        a2dp = null
        visible = false
    }

    private fun startScan() {
        if (!on()) { message = "בלוטות' במצב כבוי"; return }
        found.clear(); scanning = runCatching { adapter()?.startDiscovery() == true }.getOrDefault(false)
        screen = BScreen.SCAN; sel = 0
        if (!scanning) message = "לא ניתן למצוא התקן בלוטות'"
    }
    private fun stopScan() { runCatching { if (scanning) adapter()?.cancelDiscovery() }; scanning = false }

    // ---- פעולות ----
    private fun toggleOn() {
        grant()
        runCatching { val a = adapter(); if (a!!.isEnabled) a.disable() else a.enable() }.onFailure { message = "לא זמין" }
    }

    private fun toggleVisible() {
        val want = if (visibleToOthers()) BluetoothAdapter.SCAN_MODE_CONNECTABLE else BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE
        val ok = runCatching { adapter()!!.javaClass.getMethod("setScanMode", Int::class.javaPrimitiveType).invoke(adapter(), want); true }.getOrDefault(false)
        if (!ok) message = "לא זמין במכשיר זה"
    }

    private fun connectOrDisconnect(d: BtDev) {
        val bd = runCatching { adapter()?.getRemoteDevice(d.addr) }.getOrNull()
        val proxy = a2dp
        if (bd == null || proxy == null) { message = "החיבור נכשל"; return }
        val connect = d.addr !in connected
        val ok = runCatching { proxy.javaClass.getMethod(if (connect) "connect" else "disconnect", BluetoothDevice::class.java).invoke(proxy, bd); true }.getOrDefault(false)
        message = if (ok) (if (connect) "מתחבר..." else "מתנתק...") else "החיבור נכשל, יש לחבר מההתקן עצמו"
    }

    private fun removeBond(d: BtDev) {
        runCatching { val bd = adapter()!!.getRemoteDevice(d.addr); bd.javaClass.getMethod("removeBond").invoke(bd) }
            .onFailure { message = "לא ניתן למחוק" }
    }

    private fun pair(d: BtDev) {
        if (d.bonded) { message = "ההתקן כבר מצומד"; return }
        stopScan()
        val ok = runCatching { adapter()!!.getRemoteDevice(d.addr).createBond() }.getOrDefault(false)
        message = if (ok) "צימוד..." else "צימוד נכשל"
    }

    private fun tapName(d: Int) {
        val set = HEB_TAP3[d]
        val now = System.currentTimeMillis()
        if (lastTapKey == d && now - lastTapAt < 1000 && nameBuf.isNotEmpty()) { tapIndex = (tapIndex + 1) % set.length; nameBuf = nameBuf.dropLast(1) + set[tapIndex] }
        else { tapIndex = 0; if (nameBuf.length < 20) nameBuf += set[0] }
        lastTapKey = d; lastTapAt = now
    }

    private fun runDevMenu() {
        val d = devForMenu ?: return
        when (menuSel) {
            0 -> { connectOrDisconnect(d); screen = BScreen.PAIRED }
            1 -> { confirmAll = false; screen = BScreen.CONFIRM }
            2 -> { confirmAll = true; screen = BScreen.CONFIRM }
            3 -> screen = BScreen.DETAIL
        }
    }

    private fun openMain(i: Int) {
        sel = 0
        when (i) {
            0 -> screen = BScreen.SPEAKER
            1 -> screen = BScreen.PAIRED
            2 -> { setSel = 0; screen = BScreen.SETTINGS }
        }
    }

    private fun activateSettings(i: Int) {
        when (i) {
            0 -> toggleOn()
            1 -> toggleVisible()
            2 -> { nameBuf = myName().takeIf { it != "-" } ?: ""; screen = BScreen.NAME }
        }
    }

    internal fun softLeftAction() {
        message = null
        when (screen) {
            BScreen.MAIN -> openMain(mainSel)
            BScreen.SPEAKER -> currentDev()?.let { connectOrDisconnect(it) }
            BScreen.PAIRED -> if (selected() == 0) startScan() else currentDev()?.let { devForMenu = it; menuSel = 0; screen = BScreen.DEVMENU }
            BScreen.SCAN -> currentDev()?.let { pair(it) }
            BScreen.DEVMENU -> runDevMenu()
            BScreen.DETAIL -> screen = BScreen.PAIRED
            BScreen.SETTINGS -> activateSettings(setSel)
            BScreen.NAME -> {
                if (nameBuf.isNotBlank()) { grant(); runCatching { adapter()?.name = nameBuf.trim() }.onFailure { message = "לא זמין" }.onSuccess { message = "השם שונה" } }
                screen = BScreen.SETTINGS
            }
            BScreen.CONFIRM -> {
                if (confirmAll) rows().forEach { removeBond(it) } else devForMenu?.let { removeBond(it) }
                screen = BScreen.PAIRED; sel = 0
            }
        }
        bump()
    }

    internal fun softRight() = if (screen == BScreen.NAME && nameBuf.isNotEmpty()) "מחק" else "חזרה"

    internal fun back() {
        message = null
        if (screen == BScreen.NAME && nameBuf.isNotEmpty()) { nameBuf = nameBuf.dropLast(1); bump(); return }
        when (screen) {
            BScreen.MAIN -> close()
            BScreen.SPEAKER, BScreen.PAIRED, BScreen.SETTINGS -> screen = BScreen.MAIN
            BScreen.SCAN -> { stopScan(); screen = BScreen.PAIRED }
            BScreen.DEVMENU, BScreen.DETAIL, BScreen.CONFIRM -> screen = BScreen.PAIRED
            BScreen.NAME -> screen = BScreen.SETTINGS
        }
        bump()
    }

    internal fun tapMain(i: Int) { mainSel = i; openMain(i); bump() }
    internal fun tapList(i: Int) { sel = i; softLeftAction() }
    internal fun tapMenu(i: Int) { menuSel = i; runDevMenu(); bump() }
    internal fun tapSetting(i: Int) { setSel = i; activateSettings(i); bump() }

    fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        val first = event.repeatCount == 0
        val n = when (screen) {
            BScreen.MAIN -> 3; BScreen.SETTINGS -> 3; BScreen.DEVMENU -> 4
            BScreen.SPEAKER, BScreen.PAIRED, BScreen.SCAN -> listCount(); else -> 0
        }
        val digit = when {
            keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
            keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (digit >= 0) { if (first && screen == BScreen.NAME) tapName(digit); bump(); return true }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (n > 0) when (screen) {
                BScreen.MAIN -> mainSel = (mainSel - 1 + n) % n
                BScreen.SETTINGS -> setSel = (setSel - 1 + n) % n
                BScreen.DEVMENU -> menuSel = (menuSel - 1 + n) % n
                BScreen.SPEAKER, BScreen.PAIRED, BScreen.SCAN -> sel = (selected() - 1 + n) % n
                else -> {}
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (n > 0) when (screen) {
                BScreen.MAIN -> mainSel = (mainSel + 1) % n
                BScreen.SETTINGS -> setSel = (setSel + 1) % n
                BScreen.DEVMENU -> menuSel = (menuSel + 1) % n
                BScreen.SPEAKER, BScreen.PAIRED, BScreen.SCAN -> sel = (selected() + 1) % n
                else -> {}
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (first && screen == BScreen.SETTINGS && setSel < 2) activateSettings(setSel)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> if (first) when (screen) {
                BScreen.PAIRED -> if (selected() == 0) startScan() else currentDev()?.let { connectOrDisconnect(it) }
                else -> softLeftAction()
            }
            KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_F1, KeyEvent.KEYCODE_BUTTON_L1 -> if (first) softLeftAction()
            KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_F2, KeyEvent.KEYCODE_BUTTON_R1 -> if (first) back()
            KeyEvent.KEYCODE_DEL -> if (first) { if (screen == BScreen.NAME && nameBuf.isNotEmpty()) nameBuf = nameBuf.dropLast(1) else back() }
            else -> {}
        }
        bump()
        return true
    }
}

@Composable
fun Pro30Bluetooth(model: Pro30BluetoothModel, modifier: Modifier = Modifier) {
    model.tickRead()
    P30Screen(modifier, model.title(), model.softLeft(), model.softRight(), model::softLeftAction, model::back) { d ->
        when {
            model.isMain() -> model.mainItems.forEachIndexed { i, text ->
                val y = PLIST_Y + i * PROW_H
                d.RowBox(y, i == model.mainSelected()) { model.tapMain(i) }
                d.T(text, 8f, y, 224f, PROW_H, 15f, TextAlign.Right, PTEXT)
            }
            model.isList() -> {
                val devs = model.rows()
                val add = model.hasAddRow()
                val total = devs.size + if (add) 1 else 0
                val s = model.selected()
                val vis = ((PSOFT_Y - PLIST_Y) / PROW_H).toInt()
                val first = if (s < vis) 0 else s - vis + 1
                if (total == 0) d.T(if (model.isScanning()) "אנא המתן..." else "לא התגלה כל התקן בלוטות'!", 0f, PLIST_Y + 40f, PW, 60f, 14f, TextAlign.Center, PMUTED)
                (0 until total).drop(first).take(vis).forEachIndexed { k, i ->
                    val y = PLIST_Y + k * PROW_H
                    d.RowBox(y, i == s) { model.tapList(i) }
                    if (add && i == 0) d.T("הוספת התקן חדש", 8f, y, 224f, PROW_H, 15f, TextAlign.Right, PTEXT)
                    else {
                        val dev = devs[i - if (add) 1 else 0]
                        d.Img(R.drawable.p30s_bt, 212f, y + 5f, 24f, 24f)
                        d.T(dev.name, 40f, y, 168f, PROW_H, 14f, TextAlign.Right, PTEXT)
                        if (model.isConnected(dev)) d.T("מחובר", 4f, y, 40f, PROW_H, 10f, TextAlign.Left, Color(0xFF1B7A1B))
                    }
                }
            }
            model.isDevMenu() -> model.devMenuItems().forEachIndexed { i, text ->
                val y = PLIST_Y + i * PROW_H
                d.RowBox(y, i == model.menuSelected()) { model.tapMenu(i) }
                d.T(text, 8f, y, 224f, PROW_H, 15f, TextAlign.Right, PTEXT)
            }
            model.isDetail() -> model.detailLines().forEachIndexed { i, text ->
                d.T(text, 8f, PLIST_Y + i * PROW_H, 224f, PROW_H, 14f, TextAlign.Right, PTEXT)
            }
            model.isSettings() -> {
                val labels = listOf("מצב בלוטות'", "נראות בלוטות'", "שם הבלוטות' שלי")
                val values = listOf(if (model.on()) "פעיל" else "כבוי", if (model.visibleToOthers()) "הצגה" else "הסתרה", model.myName())
                labels.forEachIndexed { i, text ->
                    val y = PLIST_Y + i * PROW_H
                    d.RowBox(y, i == model.settingsSelected()) { model.tapSetting(i) }
                    d.T(text, 110f, y, 126f, PROW_H, 14f, TextAlign.Right, PTEXT)
                    d.T(values[i], 6f, y, 100f, PROW_H, 12f, TextAlign.Left, PMUTED)
                }
            }
            model.isName() -> d.T(model.nameBuf(), 8f, PLIST_Y + 30f, 224f, 40f, 20f, TextAlign.Center, PTEXT)
            model.isConfirm() -> d.T(model.confirmText(), 0f, PLIST_Y + 50f, PW, 40f, 16f, TextAlign.Center, PTEXT)
        }
        model.message()?.let {
            d.Fill(0f, PSOFT_Y - 36f, PW, 36f, Color(0xFF21394F))
            d.T(it, 6f, PSOFT_Y - 36f, PW - 12f, 36f, 12f, TextAlign.Center, Color.White)
        }
    }
}
