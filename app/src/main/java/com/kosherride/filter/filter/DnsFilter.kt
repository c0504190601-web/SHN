package com.kosherride.filter.filter

import android.content.Context
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import com.kosherride.filter.apps.AppPolicyStore
import com.kosherride.filter.log.EventLog
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * מנוע סינון DNS ברמת IPv4/UDP פורט 53.
 * - מפענח את שם המארח מתוך שאילתת ה-DNS.
 * - מחליט לפי מצב הרשימות, רשימת האפליקציה, ומצב החסימה של האפליקציה.
 * - חסימה: מחזיר תשובת NXDOMAIN. אישור: מעביר ל-upstream דרך שקע מוגן ומחזיר את התשובה.
 *
 * הערה: סינון DNS אינו עמיד בפני DoH/DoT או כתובות IP קשיחות; לחסימה קשיחה
 * יש להשתמש במצב החסימה לפי אפליקציה (3א). יש לבדוק על מכשיר אמיתי.
 */
class DnsFilter(
    private val service: VpnService,
    private val ctx: Context
) {
    companion object {
        /** כמה שאילתות הגיעו עם זיהוי של האפליקציה ששאלה, וכמה בלי. מוצג באבחון: בלי זיהוי אי אפשר לחסום לפי אפליקציה במצב סינון. */
        val identified = java.util.concurrent.atomic.AtomicLong()
        val unidentified = java.util.concurrent.atomic.AtomicLong()

        /** כתובות שאנדרואיד צריך כדי לדעת שיש אינטרנט ומה השעה. פתוחות גם במצב "הכול חסום חוץ מהמותרים". */
        private val ESSENTIAL = setOf(
            "connectivitycheck.gstatic.com", "connectivitycheck.android.com",
            "time.android.com", "time1.android.com", "time2.android.com", "time3.android.com", "time4.android.com",
            "time.google.com", "pool.ntp.org"
        )

        val ENCRYPTED_DNS = setOf(
            "use-application-dns.net",               // Firefox: NXDOMAIN כאן = כיבוי DoH אוטומטי
            "dns.google", "dns.google.com", "8888.google",
            "cloudflare-dns.com", "one.one.one.one", "1dot1dot1dot1.cloudflare-dns.com",
            "mozilla.cloudflare-dns.com", "chrome.cloudflare-dns.com",
            "dns.quad9.net", "dns9.quad9.net", "dns10.quad9.net", "dns11.quad9.net",
            "doh.opendns.com", "dns.opendns.com", "doh.familyshield.opendns.com",
            "dns.adguard.com", "dns.adguard-dns.com", "family.adguard-dns.com", "unfiltered.adguard-dns.com",
            "dns.nextdns.io", "doh.cleanbrowsing.org", "doh.dns.sb", "dns.sb",
            "doh.mullvad.net", "dns.mullvad.net", "dns.controld.com", "freedns.controld.com",
            "doh.libredns.gr", "dns.alidns.com", "doh.pub", "dns.twnic.tw"
        )
    }

    private val store = DomainStore(ctx)
    private val appStore = AppPolicyStore(ctx)
    private val maps = MapsFilter(ctx)
    private val ads = AdBlocker(ctx)
    private val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /** מקבל מנת IPv4 גולמית; מחזיר מנת תשובה לכתיבה חזרה למנהרה, או null (drop). */
    fun handle(packet: ByteArray, len: Int): ByteArray? {
        try {
            if (len < 28) return null
            if ((packet[0].toInt() ushr 4 and 0xF) != 4) return null // IPv4 בלבד
            val ihl = (packet[0].toInt() and 0x0F) * 4
            if (packet[9].toInt() and 0xFF != 17) return null // UDP בלבד
            val udp = ihl
            val srcPort = ((packet[udp].toInt() and 0xFF) shl 8) or (packet[udp + 1].toInt() and 0xFF)
            val dstPort = ((packet[udp + 2].toInt() and 0xFF) shl 8) or (packet[udp + 3].toInt() and 0xFF)
            if (dstPort != 53) return null
            val dnsStart = udp + 8
            if (dnsStart >= len) return null

            val qname = parseQName(packet, dnsStart, len) ?: return null
            val uid = ownerUid(packet, ihl, srcPort, dstPort)
            (if (uid >= android.os.Process.FIRST_APPLICATION_UID) identified else unidentified).incrementAndGet()
            val decision = decide(qname, uid)

            return if (decision) {
                val resp = cachedOrForward(packet, dnsStart, len) ?: return null
                buildReply(packet, ihl, srcPort, dstPort, resp)
            } else {
                logBlocked(qname)
                buildReply(packet, ihl, srcPort, dstPort, nxdomain(packet, dnsStart, len))
            }
        } catch (e: Exception) {
            return null // drop בשקט; הלקוח ינסה שוב
        }
    }

    @Volatile private var lastBlocked = ""
    @Volatile private var lastBlockedAt = 0L
    private fun logBlocked(host: String) {
        val now = System.currentTimeMillis()
        if (host == lastBlocked && now - lastBlockedAt < 60_000) return // בלי הצפה של היומן
        lastBlocked = host; lastBlockedAt = now
        EventLog.info(ctx, "DNS", "נחסם: $host")
    }

    /** true = מותר, false = חסום. */
    private fun decide(host: String, uid: Int): Boolean {
        // DNS מוצפן (DoH/DoT) עוקף את הסינון: חוסמים את שמות השרתים שלו, כך שהדפדפן חוזר ל-DNS הרגיל (המסונן).
        if (isEncryptedDnsHost(host)) return false
        // חסימת פרסומות (לכל האפליקציות). כתובת ברשימת "דומיינים מותרים" משוחררת — חריג למקרה שאפליקציה נשברת.
        if (ads.blocks(host) && !store.matches(host, store.allowed())) return false
        // רכיבי ליבה של המערכת (UID < 10000) אינם אפליקציות גלישה — לא נחסמים לפי אפליקציה,
        // אחרת במצב "הכול חסום חוץ ממה שאישרתי" כל המכשיר מאבד רשת. רשימות הדומיינים עדיין חלות עליהם.
        val appUid = uid >= android.os.Process.FIRST_APPLICATION_UID
        // מיפוי אפליקציה (אם זמין): אפליקציה חסומה לרשת ⇒ אין רזולוציה.
        val pkgs = if (appUid) runCatching { ctx.packageManager.getPackagesForUid(uid) }.getOrNull() else null
        // סינון גוגל מפות: לפי אפליקציה כשהזיהוי זמין (Android 10+), אחרת לכל המכשיר.
        val unknownApp = uid <= 0 || (appUid && pkgs.isNullOrEmpty())
        if (maps.blocks(host) && (unknownApp || maps.isMapsApp(pkgs))) return false
        if (pkgs != null && pkgs.isNotEmpty()) {
            val anyAllowed = pkgs.any { appStore.isNetAllowed(it) }
            if (!anyAllowed) return false
            // חסימת דפדפן פנימי: האפליקציה מגיעה רק לכתובות שנלמדו עבורה.
            for (p in pkgs) {
                if (!appStore.isInAppBrowserBlocked(p)) continue
                if (store.isLearning(p)) {
                    // מצב למידה: כל כתובת שהאפליקציה פונה אליה נרשמת כמותרת
                    val base = DomainStore.baseDomain(host)
                    if (base.isNotEmpty() && !store.appAllowed(p).contains(base)) {
                        store.addAppAllowed(p, base)
                        EventLog.info(ctx, "DNS", "נלמד עבור $p: $base")
                    }
                    break
                }
                val appList = store.appAllowed(p)
                // עדיין לא נלמדו כתובות — לא חוסמים (אחרת האפליקציה כולה תפסיק לעבוד)
                if (appList.isNotEmpty() && !store.matches(host, appList)) return false
            }
        }
        return when (store.listMode) {
            DomainStore.ListMode.BLOCK -> !store.matches(host, store.blocked())
            DomainStore.ListMode.ALLOW -> store.matches(host, store.allowed()) || store.matches(host, ESSENTIAL)
        }
    }

    /** שרתי DNS מוצפן מוכרים, ושם ה-"canary" שגורם ל-Firefox לכבות DoH מעצמו. */
    private fun isEncryptedDnsHost(host: String): Boolean {
        val h = host.trim().lowercase().trimEnd('.')
        return ENCRYPTED_DNS.any { h == it || h.endsWith(".$it") }
    }

    private fun ownerUid(packet: ByteArray, ihl: Int, srcPort: Int, dstPort: Int): Int {
        if (Build.VERSION.SDK_INT < 29) return procUid(srcPort)
        return try {
            val src = InetAddress.getByAddress(packet.copyOfRange(12, 16))
            val dst = InetAddress.getByAddress(packet.copyOfRange(16, 20))
            cm.getConnectionOwnerUid(17, InetSocketAddress(src, srcPort), InetSocketAddress(dst, dstPort))
        } catch (_: Exception) { -1 }
    }

    /**
     * Android 8–9: אין getConnectionOwnerUid, אבל /proc/net/udp(6) קריא לאפליקציות —
     * מוצאים את בעל השקע לפי הפורט המקומי. כך חסימה לפי אפליקציה וסינון מפות עובדים גם שם.
     */
    private fun procUid(localPort: Int): Int {
        val hex = String.format("%04X", localPort)
        for (f in listOf("/proc/net/udp", "/proc/net/udp6")) {
            try {
                java.io.File(f).forEachLine { line ->
                    val cols = line.trim().split(Regex("\\s+"))
                    if (cols.size > 7) {
                        val local = cols[1]
                        if (local.endsWith(":$hex")) {
                            val uid = cols[7].toIntOrNull()
                            if (uid != null && uid > 0) throw FoundUid(uid)
                        }
                    }
                }
            } catch (f: FoundUid) { return f.uid } catch (_: Exception) {}
        }
        return -1
    }
    private class FoundUid(val uid: Int) : RuntimeException(null, null, false, false)

    private fun parseQName(p: ByteArray, dnsStart: Int, len: Int): String? {
        var i = dnsStart + 12 // אחרי כותרת DNS (12 בייט)
        val sb = StringBuilder()
        while (i < len) {
            val l = p[i].toInt() and 0xFF
            if (l == 0) break
            if (l and 0xC0 != 0) return null // מצביע/דחיסה — לא בשאילתה רגילה
            i++
            if (i + l > len) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (j in 0 until l) sb.append((p[i + j].toInt() and 0xFF).toChar())
            i += l
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    /**
     * שרתי DNS לשליחת השאילתה: ברירת מחדל — שרתי ה-DNS של הרשת עצמה (כך נשמר גם סינון
     * שקיים ברשת, כמו נטפרי). שרת ציבורי רק כשלרשת אין שרת DNS משלה.
     */
    @Volatile private var upCache: List<InetAddress> = emptyList()
    @Volatile private var upCacheAt = 0L

    /** רשימת השרתים נשמרת ל-10 שניות — במקום לשאול את מערכת הרשת על כל שאילתה. */
    private fun upstreams(): List<InetAddress> {
        val now = android.os.SystemClock.elapsedRealtime()
        if (upCache.isNotEmpty() && now - upCacheAt < 10_000) return upCache
        return computeUpstreams().also { upCache = it; upCacheAt = now }
    }

    private fun computeUpstreams(): List<InetAddress> {
        val out = ArrayList<InetAddress>()
        val custom = store.upstreamDns.trim()
        if (custom.isNotEmpty() && custom != "auto") runCatching { out.add(InetAddress.getByName(custom)) }
        runCatching {
            val nets = buildList { cm.activeNetwork?.let { add(it) }; addAll(cm.allNetworks) }
            for (n in nets) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                val dns = cm.getLinkProperties(n)?.dnsServers.orEmpty()
                    .filter { it.hostAddress != "10.111.0.1" }
                if (dns.isNotEmpty()) { out.addAll(dns); break }
            }
        }
        // שרת ציבורי רק כשהרשת לא נתנה שום שרת. אחרת איטיות רגעית הייתה עוקפת סינון של הרשת עצמה (כמו נטפרי)
        if (out.isEmpty()) for (f in listOf("1.1.1.1", "8.8.8.8")) runCatching { out.add(InetAddress.getByName(f)) }
        return out.distinct()
    }

    private fun forwardUpstream(p: ByteArray, dnsStart: Int, len: Int): ByteArray? {
        val payload = p.copyOfRange(dnsStart, len)
        for (upstream in upstreams()) {
            try {
                DatagramSocket().use { sock ->
                    service.protect(sock)
                    sock.soTimeout = 3000
                    // חיבור לשרת היעד: הקרנל מקבל תשובות רק ממנו, כך שגורם זדוני ברשת לא יזריק תשובת DNS מזויפת
                    sock.connect(InetSocketAddress(upstream, 53))
                    sock.send(DatagramPacket(payload, payload.size))
                    val buf = ByteArray(4096)
                    val resp = DatagramPacket(buf, buf.size)
                    sock.receive(resp)
                    // מוודאים שהתשובה שייכת לשאילתה (אותו מזהה)
                    if (resp.length >= 12 && buf[0] == payload[0] && buf[1] == payload[1]) {
                        // תשובה קטועה (TC): הלקוח היה מנסה שוב ב-TCP אלינו — ואנחנו לא מקבלים TCP.
                        // לכן שואלים כאן את אותו שרת ב-TCP ומחזירים את התשובה המלאה.
                        val truncated = (buf[2].toInt() and 0x02) != 0
                        if (truncated) forwardTcp(payload, upstream)?.let { return it }
                        return buf.copyOfRange(0, resp.length)
                    }
                }
            } catch (_: Exception) { /* מנסים את השרת הבא */ }
        }
        return null
    }

    private fun forwardTcp(payload: ByteArray, upstream: InetAddress): ByteArray? = try {
        java.net.Socket().use { s ->
            // Socket רגיל לא מוגן אוטומטית — מגנים עליו כדי שלא ייכנס למנהרה של עצמנו
            service.protect(s)
            s.connect(InetSocketAddress(upstream, 53), 3000)
            s.soTimeout = 3000
            val out = s.getOutputStream()
            out.write(byteArrayOf((payload.size ushr 8).toByte(), (payload.size and 0xFF).toByte()))
            out.write(payload); out.flush()
            val inp = java.io.DataInputStream(s.getInputStream())
            val n = inp.readUnsignedShort()
            val r = ByteArray(n); inp.readFully(r)
            if (n >= 12 && r[0] == payload[0] && r[1] == payload[1]) r else null
        }
    } catch (_: Exception) { null }

    // ---- מטמון פנימי + TTL אפס ----
    // אנדרואיד שומר מטמון DNS אחד לכל הרשת — משותף לכל האפליקציות. בלי טיפול, כתובת שאפליקציה מורשית
    // תרגמה (למשל googleusercontent.com של Play) מוגשת מהמטמון גם לאפליקציה חסומה או לגוגל מפות,
    // בלי לעבור כאן בכלל — ואז החסימה לפי אפליקציה וסינון המפות לא עובדים.
    // לכן כל תשובה חוזרת עם TTL=0 (המערכת לא שומרת אותה), וכל שאילתה מגיעה לכאן עם ה-UID הנכון.
    // כדי לא להעמיס על שרת ה-DNS, התשובות נשמרות כאן במטמון פנימי לפי זמן התפוגה המקורי.
    private class Cached(val resp: ByteArray, val expires: Long)
    private val cache = object : java.util.LinkedHashMap<String, Cached>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?) = size > 1024
    }

    private fun cachedOrForward(p: ByteArray, dnsStart: Int, len: Int): ByteArray? {
        val key = questionKey(p, dnsStart, len)
        val now = android.os.SystemClock.elapsedRealtime()
        if (key != null) {
            val hit = synchronized(cache) { cache[key] }
            if (hit != null && hit.expires > now) {
                val out = hit.resp.copyOf()
                out[0] = p[dnsStart]; out[1] = p[dnsStart + 1] // מזהה השאילתה הנוכחית
                return out
            }
        }
        val resp = forwardUpstream(p, dnsStart, len) ?: return null
        val minTtl = zeroTtls(resp)
        if (key != null && minTtl != null) {
            val rcode = resp[3].toInt() and 0x0F
            if (rcode == 0 || rcode == 3) {
                val secs = minTtl.coerceIn(5L, 300L)
                synchronized(cache) { cache[key] = Cached(resp.copyOf(), now + secs * 1000) }
            }
        }
        return resp
    }

    /** מפתח המטמון: השם (באותיות קטנות), סוג הרשומה והמחלקה. */
    private fun questionKey(p: ByteArray, dnsStart: Int, len: Int): String? {
        var i = dnsStart + 12
        val sb = StringBuilder()
        while (i < len) {
            val l = p[i].toInt() and 0xFF
            if (l == 0) { i++; break }
            if (l and 0xC0 != 0) return null
            if (i + 1 + l > len) return null
            for (j in 1..l) sb.append(Character.toLowerCase((p[i + j].toInt() and 0xFF).toChar()))
            sb.append('.')
            i += l + 1
        }
        if (i + 4 > len) return null
        val qtype = ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
        val qclass = ((p[i + 2].toInt() and 0xFF) shl 8) or (p[i + 3].toInt() and 0xFF)
        return "$sb/$qtype/$qclass"
    }

    /**
     * מאפס את ה-TTL בכל הרשומות של התשובה (חוץ מרשומת OPT, ששם השדה הזה אינו TTL).
     * מחזיר את ה-TTL המקורי הנמוך ביותר (שניות), או null אם התשובה לא פוענחה — ואז היא מוחזרת כמו שהיא.
     */
    private fun zeroTtls(d: ByteArray): Long? {
        try {
            if (d.size < 12) return null
            fun u16(o: Int) = ((d[o].toInt() and 0xFF) shl 8) or (d[o + 1].toInt() and 0xFF)
            val qd = u16(4); val rrs = u16(6) + u16(8) + u16(10)
            var i = 12
            fun skipName(): Boolean {
                while (i < d.size) {
                    val l = d[i].toInt() and 0xFF
                    if (l == 0) { i += 1; return true }
                    if (l and 0xC0 == 0xC0) { i += 2; return true }
                    if (l and 0xC0 != 0) return false
                    i += l + 1
                }
                return false
            }
            repeat(qd) { if (!skipName() || i + 4 > d.size) return null; i += 4 }
            var minTtl = Long.MAX_VALUE
            repeat(rrs) {
                if (!skipName() || i + 10 > d.size) return null
                val type = u16(i)
                val rdlen = u16(i + 8)
                if (type != 41) {
                    val ttl = ((d[i + 4].toLong() and 0xFF) shl 24) or ((d[i + 5].toLong() and 0xFF) shl 16) or
                        ((d[i + 6].toLong() and 0xFF) shl 8) or (d[i + 7].toLong() and 0xFF)
                    if (ttl < minTtl) minTtl = ttl
                    d[i + 4] = 0; d[i + 5] = 0; d[i + 6] = 0; d[i + 7] = 0
                }
                i += 10 + rdlen
                if (i > d.size) return null
            }
            return if (minTtl == Long.MAX_VALUE) 30L else minTtl
        } catch (_: Exception) { return null }
    }

    /** הופך את השאילתה לתשובת NXDOMAIN (QR=1, RCODE=3). */
    private fun nxdomain(p: ByteArray, dnsStart: Int, len: Int): ByteArray {
        val dns = p.copyOfRange(dnsStart, len)
        dns[2] = (dns[2].toInt() or 0x80).toByte() // QR=1
        dns[3] = ((dns[3].toInt() and 0xF0) or 0x03).toByte() // RCODE=3 (NXDOMAIN)
        return dns
    }

    /** בונה מנת IPv4/UDP תשובה: היפוך כתובות ופורטים, checksum של IP, UDP checksum=0. */
    private fun buildReply(req: ByteArray, ihl: Int, srcPort: Int, dstPort: Int, dnsResp: ByteArray): ByteArray {
        val udpLen = 8 + dnsResp.size
        val total = ihl + udpLen
        val out = ByteArray(total)
        // כותרת IP מהבקשה
        System.arraycopy(req, 0, out, 0, ihl)
        // אורך כולל
        out[2] = (total ushr 8).toByte(); out[3] = (total and 0xFF).toByte()
        out[8] = 64 // TTL
        // היפוך כתובות מקור/יעד
        for (k in 0 until 4) { val t = out[12 + k]; out[12 + k] = out[16 + k]; out[16 + k] = t }
        // checksum של כותרת IP
        out[10] = 0; out[11] = 0
        val ipck = checksum(out, 0, ihl)
        out[10] = (ipck ushr 8).toByte(); out[11] = (ipck and 0xFF).toByte()
        // UDP: היפוך פורטים
        out[ihl] = (dstPort ushr 8).toByte(); out[ihl + 1] = (dstPort and 0xFF).toByte()
        out[ihl + 2] = (srcPort ushr 8).toByte(); out[ihl + 3] = (srcPort and 0xFF).toByte()
        out[ihl + 4] = (udpLen ushr 8).toByte(); out[ihl + 5] = (udpLen and 0xFF).toByte()
        out[ihl + 6] = 0; out[ihl + 7] = 0 // UDP checksum=0 (אופציונלי ב-IPv4)
        System.arraycopy(dnsResp, 0, out, ihl + 8, dnsResp.size)
        return out
    }

    private fun checksum(b: ByteArray, off: Int, length: Int): Int {
        var sum = 0; var i = off
        while (i < off + length - 1) {
            sum += ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (length % 2 == 1) sum += (b[off + length - 1].toInt() and 0xFF) shl 8
        while (sum ushr 16 != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        return sum.inv() and 0xFFFF
    }
}
