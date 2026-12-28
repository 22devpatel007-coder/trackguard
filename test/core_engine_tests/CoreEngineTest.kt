import com.trackguard.app.core.*
import com.trackguard.app.net.*
import java.io.ByteArrayOutputStream
import java.net.InetAddress

fun main() {
    var passed = 0
    fun check(name: String, cond: Boolean, detail: String = "") {
        if (!cond) throw AssertionError("FAIL: $name ${if (detail.isNotEmpty()) "-> $detail" else ""}")
        passed++
        println("PASS: $name")
    }

    // 1. SafeBypassDefaults tests
    check("GPay is Zero-Touch", "com.google.android.apps.nbu.paisa.user" in SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES)
    check("PhonePe is Zero-Touch", "com.phonepe.app" in SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES)
    check("Paytm is Zero-Touch", "net.one97.paytm" in SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES)
    check("BHIM is Zero-Touch", "in.org.npci.upiapp" in SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES)
    check("HDFC is Zero-Touch", "com.snapwork.hdfc" in SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES)
    check("Heuristic catches new bank app", SafeBypassDefaults.isLikelyPaymentOrBankingApp("com.example.mybank", "Super NetBanking"))
    check("Flipkart flagged hybrid shopping+UPI", SafeBypassDefaults.isHybridShoppingUpi("com.flipkart.android"))
    check("Flipkart NOT blindly excluded from Zero-Touch", "com.flipkart.android" !in SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES)

    // 2. RuleEngine tests
    val categories = mapOf(
        "ads_retargeting" to CategoryInfo("ads_retargeting", "Ads & Retargeting", false, listOf("Advertising ID")),
        "attribution" to CategoryInfo("attribution", "Attribution Trackers", false, listOf("Install source")),
        "analytics" to CategoryInfo("analytics", "Analytics & Telemetry", true, listOf("Device model")),
        "data_brokers" to CategoryInfo("data_brokers", "Data Brokers", false, listOf("Fingerprint"))
    )
    val rules = listOf(
        TrackerDomainRule(
            domain = "graph.facebook.com",
            category = "ads_retargeting",
            owner = "Meta",
            excludeOwners = setOf("com.instagram.android", "com.facebook.katana")
        ),
        TrackerDomainRule(domain = "appsflyer.com", category = "attribution", owner = "AppsFlyer"),
        TrackerDomainRule(domain = "demdex.net", category = "data_brokers", owner = "Adobe"),
        TrackerDomainRule(domain = "google-analytics.com", category = "analytics", owner = "Google Analytics", strictOnly = true)
    )
    val engine = RuleEngine(
        categories = categories,
        trackerRules = rules,
        safeAllowlist = setOf("fcm.googleapis.com", "mtalk.google.com"),
        dohBootstrapIps = setOf("1.1.1.1", "8.8.8.8")
    )

    // Flipkart -> graph.facebook.com MUST BE BLOCKED
    val d1 = engine.evaluate("com.flipkart.android", "graph.facebook.com.")
    check("Flipkart -> graph.facebook.com blocked", d1.action == RuleAction.BLOCK && d1.owner == "Meta", d1.toString())

    // Instagram -> graph.facebook.com MUST BE ALLOWED (excludeOwners)
    val d2 = engine.evaluate("com.instagram.android", "graph.facebook.com")
    check("Instagram -> graph.facebook.com allowed", d2.action == RuleAction.ALLOW, d2.toString())

    // Global DNS check MUST defer graph.facebook.com because it has excludeOwners
    val d3 = engine.evaluate(null, "graph.facebook.com", isGlobalDnsOnly = true)
    check("Global DNS defers domain with excludeOwners", d3.action == RuleAction.ALLOW, d3.toString())

    // Suffix match on subdomain
    val d4 = engine.evaluate("com.flipkart.android", "t.in.appsflyer.com")
    check("Subdomain suffix matches appsflyer.com", d4.action == RuleAction.BLOCK && d4.matchedDomain == "appsflyer.com")

    // CNAME cloaking catch
    val d5 = engine.evaluate("com.flipkart.android", "metrics.flipkart.com", cnameChain = listOf("flipkart.demdex.net"))
    check("CNAME cloaking caught", d5.action == RuleAction.BLOCK && d5.matchedViaCname && d5.owner == "Adobe", d5.toString())

    // Zero-Touch UPI bypass beats everything
    val d6 = engine.evaluate("com.phonepe.app", "appsflyer.com")
    check("Zero-Touch PhonePe always bypassed", d6.action == RuleAction.BYPASS_ZERO_TOUCH)

    // Safe Push allowlist
    val d7 = engine.evaluate("com.whatsapp", "fcm.googleapis.com")
    check("FCM push always allowed", d7.action == RuleAction.ALLOW)

    // Standard vs Strict mode
    val d8 = engine.evaluate("com.flipkart.android", "www.google-analytics.com")
    check("Analytics allowed in Standard mode", d8.action == RuleAction.ALLOW)
    engine.updatePolicy(
        globalMode = ProtectionMode.STRICT,
        enabledCategories = categories.keys,
        userAllowDomains = emptySet(),
        userBlockDomains = emptySet(),
        zeroTouchPackages = SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES,
        perAppModes = emptyMap(),
        pausedUntilMs = 0L
    )
    val d9 = engine.evaluate("com.flipkart.android", "www.google-analytics.com")
    check("Analytics blocked in Strict mode", d9.action == RuleAction.BLOCK)

    // User allowlist overrides tracker rule
    engine.updatePolicy(
        globalMode = ProtectionMode.STRICT,
        enabledCategories = categories.keys,
        userAllowDomains = setOf("appsflyer.com"),
        userBlockDomains = setOf("evil.example.org"),
        zeroTouchPackages = SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES,
        perAppModes = mapOf("com.noisy.game" to ProtectionMode.FIREWALL),
        pausedUntilMs = 0L
    )
    check("User allowlist overrides blocklist", engine.evaluate("com.flipkart.android", "sub.appsflyer.com").action == RuleAction.ALLOW)
    check("User custom blocklist works", engine.evaluate("com.flipkart.android", "a.evil.example.org").action == RuleAction.BLOCK)
    check("Firewall blocks even non-tracker domains", engine.evaluate("com.noisy.game", "example.com").action == RuleAction.BLOCK)

    // Pause window
    val future = System.currentTimeMillis() + 60_000L
    engine.updatePolicy(
        globalMode = ProtectionMode.STANDARD,
        enabledCategories = categories.keys,
        userAllowDomains = emptySet(),
        userBlockDomains = emptySet(),
        zeroTouchPackages = SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES,
        perAppModes = emptyMap(),
        pausedUntilMs = future
    )
    check("Pause 5m allows traffic temporarily", engine.evaluate("com.flipkart.android", "appsflyer.com").action == RuleAction.ALLOW)

    // 3. IPv4 & IPv6 packet builder + checksum verification
    val v4Src = InetAddress.getByName("10.111.222.1").address
    val v4Dst = InetAddress.getByName("142.250.190.14").address
    val tcpV4 = IpPacket.buildTcpPacket(4, v4Src, v4Dst, 54321, 443, 100L, 200L, IpPacket.TCP_SYN or IpPacket.TCP_ACK, includeMssOption = true)
    val parsedV4 = IpPacket.parse(tcpV4, tcpV4.size)!!
    check("IPv4 TCP parse roundtrip", parsedV4.ipVersion == 4 && parsedV4.srcPort == 54321 && parsedV4.dstPort == 443 && parsedV4.tcpSeq == 100L && parsedV4.tcpAck == 200L)
    check("IPv4 header checksum valid (==0)", Checksum.ipChecksum(tcpV4, 0, 20) == 0)
    check("IPv4 TCP checksum valid (==0)", Checksum.transportChecksumV4(v4Src, v4Dst, IpPacket.PROTO_TCP, tcpV4, 20, tcpV4.size - 20) == 0)

    val v6Src = InetAddress.getByName("fd11:1111:2222::1").address
    val v6Dst = InetAddress.getByName("2606:4700:4700::1111").address
    val tcpV6 = IpPacket.buildTcpPacket(6, v6Src, v6Dst, 40000, 443, 555L, 777L, IpPacket.TCP_RST or IpPacket.TCP_ACK)
    val parsedV6 = IpPacket.parse(tcpV6, tcpV6.size)!!
    check("IPv6 TCP parse roundtrip", parsedV6.ipVersion == 6 && parsedV6.dstPort == 443 && (parsedV6.tcpFlags and IpPacket.TCP_RST) != 0)
    check("IPv6 TCP checksum valid (==0)", Checksum.transportChecksumV6(v6Src, v6Dst, IpPacket.PROTO_TCP, tcpV6, 40, tcpV6.size - 40) == 0)

    // ICMPv4 & ICMPv6 Port Unreachable (QUIC fallback)
    val quicV4 = IpPacket.buildUdpPacket(4, v4Src, v4Dst, 55555, 443, ByteArray(16))
    val icmpV4 = IpPacket.buildIcmpPortUnreachable(quicV4, IpPacket.parse(quicV4, quicV4.size)!!)
    check("ICMPv4 Port Unreachable valid", icmpV4[9].toInt() == IpPacket.PROTO_ICMP && icmpV4[20].toInt() == 3 && icmpV4[21].toInt() == 3 && Checksum.ipChecksum(icmpV4, 20, icmpV4.size - 20) == 0)

    val quicV6 = IpPacket.buildUdpPacket(6, v6Src, v6Dst, 55555, 443, ByteArray(16))
    val icmpV6 = IpPacket.buildIcmpPortUnreachable(quicV6, IpPacket.parse(quicV6, quicV6.size)!!)
    check("ICMPv6 Port Unreachable valid", icmpV6[6].toInt() == IpPacket.PROTO_ICMPV6 && icmpV6[40].toInt() == 1 && icmpV6[41].toInt() == 4 && Checksum.transportChecksumV6(v6Dst, v6Src, IpPacket.PROTO_ICMPV6, icmpV6, 40, icmpV6.size - 40) == 0)

    // 4. DNS query, CNAME response, NXDOMAIN & DnsCache tests
    val dnsQuery = buildDnsQuery("metrics.flipkart.com")
    val qParsed = DnsParser.parseQuery(dnsQuery, 0, dnsQuery.size)!!
    check("DNS query QNAME parsed", qParsed.qname == "metrics.flipkart.com" && qParsed.qtype == DnsParser.TYPE_A)

    val nx = DnsParser.buildNxDomainResponse(dnsQuery, 0, dnsQuery.size, qParsed)
    check("DNS NXDOMAIN flag set", (nx[2].toInt() and 0x80) != 0 && (nx[3].toInt() and 0x0F) == 3)

    val dnsResp = buildDnsResponseWithCname("metrics.flipkart.com", "flipkart.demdex.net", byteArrayOf(104, 16, 1, 2), 120)
    val rParsed = DnsParser.parseResponse(dnsResp, 0, dnsResp.size)!!
    check("DNS response CNAME extracted", rParsed.cnameChain.contains("flipkart.demdex.net"), rParsed.toString())
    check("DNS response A record extracted", rParsed.addresses.any { it.ip == "104.16.1.2" && it.ttlSeconds == 120L }, rParsed.toString())

    val cache = DnsCache(16)
    cache.put("104.16.1.2", "metrics.flipkart.com", listOf("flipkart.demdex.net"), 60, nowMs = 1000)
    check("DnsCache entry stored non-shared", cache.get("104.16.1.2", 2000)?.isShared == false)
    cache.put("104.16.1.2", "api.otherapp.com", emptyList(), 60, nowMs = 3000)
    check("DnsCache marks shared CDN IP", cache.get("104.16.1.2", 4000)?.isShared == true)
    check("DnsCache expires after TTL", cache.get("104.16.1.2", 70_000) == null)

    // 5. TLS ClientHello SNI tests (including fragmented ML-KEM-size handshake!)
    val sniPacket = buildTlsClientHello("graph.facebook.com", padExtraBytes = 0)
    val sniRes = TlsSniParser.extractSni(sniPacket)
    check("TLS ClientHello SNI parsed", sniRes == TlsSniParser.ParseResult.Found("graph.facebook.com"), sniRes.toString())

    val mlkemPacket = buildTlsClientHello("t.appsflyer.com", padExtraBytes = 1600)
    val part1 = mlkemPacket.copyOfRange(0, 1400)
    check("Split TLS ClientHello part 1 -> NeedMoreData", TlsSniParser.extractSni(part1) is TlsSniParser.ParseResult.NeedMoreData)
    check("Reassembled ML-KEM TLS ClientHello (>1500B) -> Found", TlsSniParser.extractSni(mlkemPacket) == TlsSniParser.ParseResult.Found("t.appsflyer.com"))

    check("Non-TLS rejected cleanly", TlsSniParser.extractSni("SSH-2.0-OpenSSH\r\n".toByteArray()) is TlsSniParser.ParseResult.NotApplicable)

    val httpReq = "GET /pixel.gif HTTP/1.1\r\nHost: pixel.facebook.com\r\nConnection: close\r\n\r\n".toByteArray()
    check("Plaintext HTTP Host extracted", TlsSniParser.extractHttpHost(httpReq) == TlsSniParser.ParseResult.Found("pixel.facebook.com"))

    println("\nALL $passed CORE ENGINE TESTS PASSED!")
}

private fun writeDnsName(out: ByteArrayOutputStream, name: String) {
    for (label in name.split('.')) {
        val b = label.toByteArray(Charsets.US_ASCII)
        out.write(b.size)
        out.write(b)
    }
    out.write(0)
}

private fun buildDnsQuery(domain: String): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(byteArrayOf(0x12, 0x34)) // TxID
    out.write(byteArrayOf(0x01, 0x00)) // Standard query, RD=1
    out.write(byteArrayOf(0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
    writeDnsName(out, domain)
    out.write(byteArrayOf(0x00, 0x01, 0x00, 0x01)) // A, IN
    return out.toByteArray()
}

private fun buildDnsResponseWithCname(qname: String, cname: String, ipv4: ByteArray, ttl: Int): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(byteArrayOf(0x12, 0x34)) // TxID
    out.write(byteArrayOf(0x81.toByte(), 0x80.toByte())) // Response, NOERROR
    out.write(byteArrayOf(0x00, 0x01, 0x00, 0x02, 0x00, 0x00, 0x00, 0x00)) // 1 Q, 2 A
    writeDnsName(out, qname)
    out.write(byteArrayOf(0x00, 0x01, 0x00, 0x01)) // A, IN

    // Answer 1: CNAME using compression pointer to offset 12 (0xC00C)
    val cnameBytes = ByteArrayOutputStream().also { writeDnsName(it, cname) }.toByteArray()
    out.write(byteArrayOf(0xC0.toByte(), 0x0C))
    out.write(byteArrayOf(0x00, 0x05, 0x00, 0x01))
    out.write(byteArrayOf((ttl ushr 24).toByte(), (ttl ushr 16).toByte(), (ttl ushr 8).toByte(), ttl.toByte()))
    out.write(byteArrayOf((cnameBytes.size ushr 8).toByte(), cnameBytes.size.toByte()))
    out.write(cnameBytes)

    // Answer 2: A record
    out.write(byteArrayOf(0xC0.toByte(), 0x0C))
    out.write(byteArrayOf(0x00, 0x01, 0x00, 0x01))
    out.write(byteArrayOf((ttl ushr 24).toByte(), (ttl ushr 16).toByte(), (ttl ushr 8).toByte(), ttl.toByte()))
    out.write(byteArrayOf(0x00, 0x04))
    out.write(ipv4)
    return out.toByteArray()
}

private fun buildTlsClientHello(hostname: String, padExtraBytes: Int): ByteArray {
    val hostBytes = hostname.toByteArray(Charsets.US_ASCII)
    val sniExtData = ByteArrayOutputStream().apply {
        val listLen = 3 + hostBytes.size
        write(byteArrayOf((listLen ushr 8).toByte(), listLen.toByte()))
        write(0x00) // host_name
        write(byteArrayOf((hostBytes.size ushr 8).toByte(), hostBytes.size.toByte()))
        write(hostBytes)
    }.toByteArray()

    val exts = ByteArrayOutputStream().apply {
        // Optional padding extension first (simulates big ML-KEM key_share before SNI)
        if (padExtraBytes > 0) {
            write(byteArrayOf(0x00, 0x15)) // padding extension
            write(byteArrayOf((padExtraBytes ushr 8).toByte(), padExtraBytes.toByte()))
            write(ByteArray(padExtraBytes))
        }
        write(byteArrayOf(0x00, 0x00)) // server_name
        write(byteArrayOf((sniExtData.size ushr 8).toByte(), sniExtData.size.toByte()))
        write(sniExtData)
    }.toByteArray()

    val chBody = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x03, 0x03)) // TLS 1.2 legacy
        write(ByteArray(32))           // random
        write(0x00)                    // session_id len
        write(byteArrayOf(0x00, 0x02, 0x13, 0x01)) // 1 cipher suite
        write(byteArrayOf(0x01, 0x00)) // compression null
        write(byteArrayOf((exts.size ushr 8).toByte(), exts.size.toByte()))
        write(exts)
    }.toByteArray()

    val handshake = ByteArrayOutputStream().apply {
        write(0x01) // ClientHello
        write(byteArrayOf((chBody.size ushr 16).toByte(), (chBody.size ushr 8).toByte(), chBody.size.toByte()))
        write(chBody)
    }.toByteArray()

    return ByteArrayOutputStream().apply {
        write(0x16) // Handshake record
        write(byteArrayOf(0x03, 0x01)) // TLS 1.0 record layer
        write(byteArrayOf((handshake.size ushr 8).toByte(), handshake.size.toByte()))
        write(handshake)
    }.toByteArray()
}
