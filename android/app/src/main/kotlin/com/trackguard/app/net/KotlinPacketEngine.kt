package com.trackguard.app.net

import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import com.trackguard.app.core.PreferencesStore
import com.trackguard.app.core.RuleAction
import com.trackguard.app.core.RuleDecision
import com.trackguard.app.core.RuleEngine
import com.trackguard.app.core.TrafficEvent
import com.trackguard.app.core.TrafficLogStore
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Modular Selector-based local TUN packet forwarding & blocking engine.
 *
 * Key engineering features:
 * - IPv4 + IPv6 parsing and valid RFC 1071 checksums
 * - DNS snooping + full CNAME chain cache (defeats netd shared-DNS trap & CNAME cloaking)
 * - Global NXDOMAIN sinkhole when no per-app exception applies
 * - Multi-packet TLS ClientHello SNI reassembly (up to 4 KB for post-quantum ML-KEM)
 * - Plaintext HTTP Host inspection
 * - CDN shared-IP safety (TLS SNI always takes precedence over reverse DNS cache)
 * - Clean instant blocking: TCP RST+ACK & ICMP/ICMPv6 Port Unreachable (zero hanging retries)
 * - UDP 443 (QUIC) fallback forcing & TCP 853 (DoT) / DoH bootstrap blocking in Strict mode
 * - Real upstream TCP/UDP socket relay with protect() to prevent VPN routing loops
 */
class KotlinPacketEngine(
    private val ruleEngine: RuleEngine,
    private val prefs: PreferencesStore,
    private val logStore: TrafficLogStore,
    private val connectivityManager: ConnectivityManager,
    private val packageManager: PackageManager,
    private val protectSocket: (Socket) -> Boolean,
    private val protectDatagram: (java.net.DatagramSocket) -> Boolean
) : PacketEngine {

    private val running = AtomicBoolean(false)
    override val isRunning: Boolean get() = running.get()

    @Volatile
    private var upstreamDnsList: List<InetAddress> = listOf(
        InetAddress.getByName("1.1.1.1"),
        InetAddress.getByName("8.8.8.8")
    )

    private val dnsCache = DnsCache(2048)
    private val appLabelCache = ConcurrentHashMap<String, String>()
    private val tcpSessions = ConcurrentHashMap<FlowKey, TcpSession>()
    private val udpSessions = ConcurrentHashMap<FlowKey, UdpSession>()
    private val pendingDns = ConcurrentHashMap<SelectionKey, PendingDnsQuery>()
    private val pendingRegistrations = ConcurrentLinkedQueue<() -> Unit>()
    private val writeQueue = ConcurrentLinkedQueue<ByteArray>()
    private val seqSeed = AtomicLong(0x10203040L)

    @Volatile
    private var selector: Selector? = null
    private var tunIn: FileInputStream? = null
    private var tunOut: FileOutputStream? = null
    private var readerThread: Thread? = null
    private var writerThread: Thread? = null
    private var selectorThread: Thread? = null
    private var lastSweepMs = 0L

    private data class FlowKey(
        val protocol: Int,
        val srcIp: String,
        val srcPort: Int,
        val dstIp: String,
        val dstPort: Int
    )

    private enum class TcpState {
        AWAITING_INSPECTION,
        CONNECTING,
        ESTABLISHED,
        CLOSING,
        CLOSED
    }

    private data class PendingDnsQuery(
        val clientIp: ByteArray,
        val clientPort: Int,
        val serverIp: ByteArray,
        val serverPort: Int,
        val ipVersion: Int,
        val domain: String,
        val createdAtMs: Long,
        val channel: DatagramChannel
    )

    private class UdpSession(
        val key: FlowKey,
        val ipVersion: Int,
        val clientIp: ByteArray,
        val clientPort: Int,
        val serverIp: ByteArray,
        val serverPort: Int,
        val packageName: String?,
        val channel: DatagramChannel,
        @Volatile var lastActiveMs: Long
    )

    private class TcpSession(
        val key: FlowKey,
        val ipVersion: Int,
        val clientIp: ByteArray,
        val clientPort: Int,
        val serverIp: ByteArray,
        val serverPort: Int,
        val packageName: String?,
        @Volatile var clientNextSeq: Long,
        @Volatile var serverSeq: Long,
        @Volatile var state: TcpState,
        @Volatile var lastActiveMs: Long,
        val inspectStartedAtMs: Long,
        val inspectBuffer: ByteArrayOutputStream = ByteArrayOutputStream(1024),
        @Volatile var channel: SocketChannel? = null,
        @Volatile var pendingUpstreamBytes: ByteArray? = null,
        @Volatile var clientFinReceived: Boolean = false,
        @Volatile var serverFinSent: Boolean = false,
        @Volatile var resolvedDomain: String = "",
        @Volatile var cachedCnames: List<String> = emptyList(),
        @Volatile var cachedSharedIp: Boolean = false,
        @Volatile var clientWindow: Int = 65535
    )

    override fun start(tunFd: FileDescriptor, upstreamDns: List<InetAddress>) {
        if (!running.compareAndSet(false, true)) return
        updateUpstreamDns(upstreamDns)

        val sel = Selector.open()
        selector = sel
        tunIn = FileInputStream(tunFd)
        tunOut = FileOutputStream(tunFd)

        readerThread = Thread({ runTunReader() }, "tg-tun-read").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY - 1
            start()
        }
        writerThread = Thread({ runTunWriter() }, "tg-tun-write").apply {
            isDaemon = true
            start()
        }
        selectorThread = Thread({ runSelectorLoop(sel) }, "tg-nio-loop").apply {
            isDaemon = true
            start()
        }
    }

    override fun updateUpstreamDns(upstreamDns: List<InetAddress>) {
        if (upstreamDns.isNotEmpty()) {
            upstreamDnsList = upstreamDns.toList()
        }
    }

    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        try {
            selector?.wakeup()
        } catch (_: Exception) {
        }
        try {
            tunIn?.close()
        } catch (_: Exception) {
        }
        try {
            tunOut?.close()
        } catch (_: Exception) {
        }
        closeAllSessions()
        try {
            selector?.close()
        } catch (_: Exception) {
        }
        readerThread?.interrupt()
        writerThread?.interrupt()
        selectorThread?.interrupt()
        readerThread = null
        writerThread = null
        selectorThread = null
        selector = null
        tunIn = null
        tunOut = null
        writeQueue.clear()
        dnsCache.clear()
    }

    private fun runTunReader() {
        val stream = tunIn ?: return
        val buf = ByteArray(32_768)
        while (running.get()) {
            try {
                val n = stream.read(buf)
                if (n <= 0) {
                    if (n < 0) break
                    continue
                }
                val pkt = IpPacket.parse(buf, n) ?: continue
                when (pkt.protocol) {
                    IpPacket.PROTO_UDP -> handleUdpPacket(buf, pkt)
                    IpPacket.PROTO_TCP -> handleTcpPacket(pkt, buf)
                    else -> {
                        // ICMP / unknown safely ignored without crashing tunnel.
                    }
                }
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun runTunWriter() {
        val stream = tunOut ?: return
        while (running.get()) {
            try {
                val pkt = writeQueue.poll()
                if (pkt != null) {
                    stream.write(pkt)
                } else {
                    Thread.sleep(1)
                }
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun enqueueToTun(packet: ByteArray) {
        if (!running.get()) return
        if (writeQueue.size > 4096) return // Backpressure guard
        writeQueue.offer(packet)
    }

    private fun enqueueRegistration(sel: Selector, block: () -> Unit) {
        pendingRegistrations.offer(block)
        sel.wakeup()
    }

    private fun runSelectorLoop(sel: Selector) {
        val ioBuf = ByteBuffer.allocate(16_384)
        while (running.get()) {
            try {
                while (true) {
                    val reg = pendingRegistrations.poll() ?: break
                    try {
                        reg()
                    } catch (_: Exception) {
                    }
                }
                sel.select(250L)
                while (true) {
                    val reg = pendingRegistrations.poll() ?: break
                    try {
                        reg()
                    } catch (_: Exception) {
                    }
                }
                val now = System.currentTimeMillis()
                val it = sel.selectedKeys().iterator()
                while (it.hasNext()) {
                    val key = it.next()
                    it.remove()
                    if (!key.isValid) continue

                    val attachment = key.attachment()
                    when (attachment) {
                        is PendingDnsQuery -> handleDnsResponseReady(key, attachment, ioBuf)
                        is UdpSession -> handleUdpUpstreamReady(key, attachment, ioBuf, now)
                        is TcpSession -> {
                            if (key.isConnectable) handleTcpConnectable(key, attachment)
                            if (key.isValid && key.isWritable) handleTcpWritable(key, attachment)
                            if (key.isValid && key.isReadable) handleTcpReadable(key, attachment, ioBuf, now)
                        }
                    }
                }
                if (now - lastSweepMs > 1000L) {
                    lastSweepMs = now
                    sweepTimeouts(now)
                }
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    // -------------------------------------------------------------------------
    // UDP & DNS Handling
    // -------------------------------------------------------------------------

    private fun handleUdpPacket(rawBuf: ByteArray, pkt: IpPacket.ParsedPacket) {
        val now = System.currentTimeMillis()
        // 1. DNS query (UDP port 53)
        if (pkt.dstPort == 53 && pkt.payloadLength >= 12) {
            handleDnsQuery(rawBuf, pkt, now)
            return
        }

        val srcIpStr = pkt.srcIpString
        val dstIpStr = pkt.dstIpString
        val key = FlowKey(IpPacket.PROTO_UDP, srcIpStr, pkt.srcPort, dstIpStr, pkt.dstPort)
        val existing = udpSessions[key]

        val pkg = existing?.packageName ?: resolveOwnerPackage(IpPacket.PROTO_UDP, pkt)

        // 2. QUIC (UDP 443): reject cleanly with ICMP Port Unreachable so app falls back to TCP 443 SNI.
        if (pkt.dstPort == 443 && prefs.blockQuic && ruleEngine.shouldBlockQuic(pkg, now)) {
            enqueueToTun(IpPacket.buildIcmpPortUnreachable(rawBuf, pkt))
            return
        }

        // 3. Per-app Firewall or DNS-cached tracker rule check
        if (existing == null) {
            val cached = dnsCache.get(dstIpStr, now)
            val decision = ruleEngine.evaluate(
                packageName = pkg,
                primaryDomain = cached?.domain,
                cnameChain = cached?.cnameChain ?: emptyList(),
                isGlobalDnsOnly = false,
                nowMs = now
            )
            if (decision.action == RuleAction.BLOCK) {
                logDecision(pkg, cached?.domain ?: dstIpStr, dstIpStr, pkt.dstPort, "UDP", decision, now)
                enqueueToTun(IpPacket.buildIcmpPortUnreachable(rawBuf, pkt))
                return
            }
        }

        val session = existing ?: createUdpSession(key, pkt, pkg, now) ?: return
        session.lastActiveMs = now
        if (pkt.payloadLength > 0) {
            try {
                val payload = ByteBuffer.wrap(rawBuf, pkt.payloadOffset, pkt.payloadLength)
                session.channel.write(payload)
            } catch (_: Exception) {
                closeUdpSession(session)
            }
        }
    }

    private fun handleDnsQuery(rawBuf: ByteArray, pkt: IpPacket.ParsedPacket, now: Long) {
        val query = DnsParser.parseQuery(rawBuf, pkt.payloadOffset, pkt.payloadLength) ?: return

        // Global DNS-only check: returns NXDOMAIN immediately ONLY when safe across all apps.
        val decision = ruleEngine.evaluate(
            packageName = null,
            primaryDomain = query.qname,
            isGlobalDnsOnly = true,
            nowMs = now
        )
        if (decision.action == RuleAction.BLOCK) {
            val nx = DnsParser.buildNxDomainResponse(rawBuf, pkt.payloadOffset, pkt.payloadLength, query)
            enqueueToTun(
                IpPacket.buildUdpPacket(
                    ipVersion = pkt.ipVersion,
                    srcIp = pkt.dstIp,
                    dstIp = pkt.srcIp,
                    srcPort = pkt.dstPort,
                    dstPort = pkt.srcPort,
                    payload = nx
                )
            )
            logDecision("system.dns", query.qname, pkt.dstIpString, 53, "DNS", decision, now)
            return
        }

        // Otherwise forward via protected UDP socket to upstream DNS & snoop A/AAAA/CNAME records.
        val sel = selector ?: return
        if (pendingDns.size > 256) return
        val upstream = pickUpstreamDns(pkt.ipVersion) ?: return

        try {
            val ch = DatagramChannel.open()
            ch.configureBlocking(false)
            if (!protectDatagram(ch.socket())) {
                ch.close()
                return
            }
            ch.connect(InetSocketAddress(upstream, 53))
            ch.write(ByteBuffer.wrap(rawBuf, pkt.payloadOffset, pkt.payloadLength))
            val pending = PendingDnsQuery(
                clientIp = pkt.srcIp,
                clientPort = pkt.srcPort,
                serverIp = pkt.dstIp,
                serverPort = pkt.dstPort,
                ipVersion = pkt.ipVersion,
                domain = query.qname,
                createdAtMs = now,
                channel = ch
            )
            enqueueRegistration(sel) {
                if (running.get() && ch.isOpen) {
                    val key = ch.register(sel, SelectionKey.OP_READ, pending)
                    pendingDns[key] = pending
                } else {
                    try { ch.close() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun handleDnsResponseReady(key: SelectionKey, pending: PendingDnsQuery, buf: ByteBuffer) {
        try {
            buf.clear()
            val n = pending.channel.read(buf)
            if (n > 0) {
                val respBytes = ByteArray(n)
                buf.flip()
                buf.get(respBytes, 0, n)

                // Populate DNS + full CNAME reverse cache
                val parsed = DnsParser.parseResponse(respBytes, 0, n)
                if (parsed != null) {
                    for (addr in parsed.addresses) {
                        dnsCache.put(addr.ip, parsed.queryDomain, parsed.cnameChain, addr.ttlSeconds)
                    }
                }

                enqueueToTun(
                    IpPacket.buildUdpPacket(
                        ipVersion = pending.ipVersion,
                        srcIp = pending.serverIp,
                        dstIp = pending.clientIp,
                        srcPort = pending.serverPort,
                        dstPort = pending.clientPort,
                        payload = respBytes
                    )
                )
            }
        } catch (_: Exception) {
        } finally {
            pendingDns.remove(key)
            try {
                key.cancel()
                pending.channel.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun createUdpSession(
        key: FlowKey,
        pkt: IpPacket.ParsedPacket,
        pkg: String?,
        now: Long
    ): UdpSession? {
        val sel = selector ?: return null
        if (udpSessions.size > 256) return null
        return try {
            val ch = DatagramChannel.open()
            ch.configureBlocking(false)
            if (!protectDatagram(ch.socket())) {
                ch.close()
                return null
            }
            val dst = InetAddress.getByAddress(pkt.dstIp)
            ch.connect(InetSocketAddress(dst, pkt.dstPort))
            val session = UdpSession(
                key = key,
                ipVersion = pkt.ipVersion,
                clientIp = pkt.srcIp,
                clientPort = pkt.srcPort,
                serverIp = pkt.dstIp,
                serverPort = pkt.dstPort,
                packageName = pkg,
                channel = ch,
                lastActiveMs = now
            )
            udpSessions[key] = session
            enqueueRegistration(sel) {
                if (running.get() && ch.isOpen) {
                    ch.register(sel, SelectionKey.OP_READ, session)
                } else {
                    closeUdpSession(session)
                }
            }
            session
        } catch (_: Exception) {
            null
        }
    }

    private fun handleUdpUpstreamReady(key: SelectionKey, session: UdpSession, buf: ByteBuffer, now: Long) {
        try {
            buf.clear()
            val n = session.channel.read(buf)
            if (n > 0) {
                session.lastActiveMs = now
                val payload = ByteArray(n)
                buf.flip()
                buf.get(payload, 0, n)
                enqueueToTun(
                    IpPacket.buildUdpPacket(
                        ipVersion = session.ipVersion,
                        srcIp = session.serverIp,
                        dstIp = session.clientIp,
                        srcPort = session.serverPort,
                        dstPort = session.clientPort,
                        payload = payload
                    )
                )
            }
        } catch (_: Exception) {
            closeUdpSession(session)
            try {
                key.cancel()
            } catch (_: Exception) {
            }
        }
    }

    private fun closeUdpSession(session: UdpSession) {
        udpSessions.remove(session.key)
        try {
            session.channel.close()
        } catch (_: Exception) {
        }
    }

    // -------------------------------------------------------------------------
    // TCP State Machine + Multi-Packet TLS ClientHello SNI Inspection
    // -------------------------------------------------------------------------

    private fun handleTcpPacket(pkt: IpPacket.ParsedPacket, @Suppress("UNUSED_PARAMETER") rawBuf: ByteArray) {
        val now = System.currentTimeMillis()
        val srcIpStr = pkt.srcIpString
        val dstIpStr = pkt.dstIpString
        val key = FlowKey(IpPacket.PROTO_TCP, srcIpStr, pkt.srcPort, dstIpStr, pkt.dstPort)
        val isSyn = (pkt.tcpFlags and IpPacket.TCP_SYN) != 0 && (pkt.tcpFlags and IpPacket.TCP_ACK) == 0
        val isRst = (pkt.tcpFlags and IpPacket.TCP_RST) != 0
        val isFin = (pkt.tcpFlags and IpPacket.TCP_FIN) != 0

        if (isRst) {
            tcpSessions[key]?.let { closeTcpSession(it, sendRst = false) }
            return
        }

        if (isSyn) {
            tcpSessions[key]?.let { closeTcpSession(it, sendRst = false) }
            onTcpSyn(key, pkt, srcIpStr, dstIpStr, now)
            return
        }

        val session = tcpSessions[key] ?: return
        session.lastActiveMs = now
        if (pkt.tcpWindow > 0) session.clientWindow = pkt.tcpWindow

        if (pkt.payloadLength > 0) {
            // Simple in-order check: ignore retransmissions already acknowledged.
            val seqDiff = seqDiff(pkt.tcpSeq, session.clientNextSeq)
            if (seqDiff < 0) {
                sendTcpAck(session)
                return
            }
            if (seqDiff > 0) {
                // Out-of-order segment: re-ACK what we expect next so client retransmits cleanly.
                sendTcpAck(session)
                return
            }

            session.clientNextSeq = addSeq(session.clientNextSeq, pkt.payloadLength)
            sendTcpAck(session)

            when (session.state) {
                TcpState.AWAITING_INSPECTION -> {
                    val remaining = TlsSniParser.MAX_INSPECT_BYTES - session.inspectBuffer.size()
                    if (remaining > 0) {
                        session.inspectBuffer.write(
                            rawBuf,
                            pkt.payloadOffset,
                            pkt.payloadLength.coerceAtMost(remaining)
                        )
                    }
                    tryInspectAndDecide(session, now, forceFallback = session.inspectBuffer.size() >= TlsSniParser.MAX_INSPECT_BYTES)
                }
                TcpState.CONNECTING -> {
                    // Append any extra bytes received while connecting upstream.
                    val existing = session.pendingUpstreamBytes ?: ByteArray(0)
                    val combined = ByteArray(existing.size + pkt.payloadLength)
                    System.arraycopy(existing, 0, combined, 0, existing.size)
                    System.arraycopy(rawBuf, pkt.payloadOffset, combined, existing.size, pkt.payloadLength)
                    session.pendingUpstreamBytes = combined
                }
                TcpState.ESTABLISHED -> {
                    forwardClientBytesToUpstream(session, rawBuf, pkt.payloadOffset, pkt.payloadLength)
                }
                else -> {}
            }
        }

        if (isFin && !session.clientFinReceived) {
            session.clientFinReceived = true
            session.clientNextSeq = addSeq(session.clientNextSeq, 1)
            sendTcpAck(session)
            if (session.state == TcpState.AWAITING_INSPECTION) {
                closeTcpSession(session, sendRst = false)
            } else {
                try {
                    session.channel?.shutdownOutput()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun onTcpSyn(
        key: FlowKey,
        pkt: IpPacket.ParsedPacket,
        srcIpStr: String,
        dstIpStr: String,
        now: Long
    ) {
        if (tcpSessions.size > 512) return

        val pkg = resolveOwnerPackage(IpPacket.PROTO_TCP, pkt)
        val cached = dnsCache.get(dstIpStr, now)

        // 1. Immediate Firewall block (no handshake needed)
        val firewallDecision = ruleEngine.evaluate(
            packageName = pkg,
            primaryDomain = cached?.domain,
            cnameChain = cached?.cnameChain ?: emptyList(),
            isGlobalDnsOnly = false,
            nowMs = now
        )
        if (firewallDecision.category == "firewall") {
            sendStatelessRst(pkt)
            logDecision(pkg, cached?.domain ?: dstIpStr, dstIpStr, pkt.dstPort, "TCP", firewallDecision, now)
            return
        }

        // 2. DoT (port 853) & known DoH bootstrap IPs in Strict mode
        if (prefs.blockDotDoh && ruleEngine.shouldBlockDot(pkg, now)) {
            if (pkt.dstPort == 853 || (pkt.dstPort == 443 && ruleEngine.isDohBootstrapIp(dstIpStr))) {
                val reason = if (pkt.dstPort == 853) "Private DNS (DoT port 853) blocked in Strict mode"
                else "Direct DoH bootstrap IP blocked in Strict mode"
                val decision = RuleDecision(
                    action = RuleAction.BLOCK,
                    reason = reason,
                    matchedDomain = dstIpStr,
                    category = "doh_bypass",
                    categoryLabel = "Private DNS Bypass",
                    owner = "DNS Guard",
                    dataCollected = listOf("Encrypted DNS bypass attempt")
                )
                sendStatelessRst(pkt)
                logDecision(pkg, dstIpStr, dstIpStr, pkt.dstPort, "TCP", decision, now)
                return
            }
        }

        // 3. Non-shared non-443 ports can be decided immediately via reverse DNS cache.
        val needsContentInspection = (pkt.dstPort == 443 || pkt.dstPort == 80) &&
            ruleEngine.effectiveMode(pkg) != com.trackguard.app.core.ProtectionMode.BYPASS &&
            !ruleEngine.isPaused(now)

        if (!needsContentInspection && firewallDecision.action == RuleAction.BLOCK && cached?.isShared != true) {
            sendStatelessRst(pkt)
            logDecision(pkg, cached?.domain ?: dstIpStr, dstIpStr, pkt.dstPort, "TCP", firewallDecision, now)
            return
        }

        val initialServerSeq = seqSeed.addAndGet(0x010000L) and 0xFFFFFFFFL
        val session = TcpSession(
            key = key,
            ipVersion = pkt.ipVersion,
            clientIp = pkt.srcIp,
            clientPort = pkt.srcPort,
            serverIp = pkt.dstIp,
            serverPort = pkt.dstPort,
            packageName = pkg,
            clientNextSeq = addSeq(pkt.tcpSeq, 1),
            serverSeq = initialServerSeq,
            state = if (needsContentInspection) TcpState.AWAITING_INSPECTION else TcpState.CONNECTING,
            lastActiveMs = now,
            inspectStartedAtMs = now,
            resolvedDomain = cached?.domain ?: "",
            cachedCnames = cached?.cnameChain ?: emptyList(),
            cachedSharedIp = cached?.isShared ?: false,
            clientWindow = if (pkt.tcpWindow > 0) pkt.tcpWindow else 65535
        )
        tcpSessions[key] = session

        // Respond SYN+ACK with MSS=1360
        val synAck = IpPacket.buildTcpPacket(
            ipVersion = session.ipVersion,
            srcIp = session.serverIp,
            dstIp = session.clientIp,
            srcPort = session.serverPort,
            dstPort = session.clientPort,
            seqNum = session.serverSeq,
            ackNum = session.clientNextSeq,
            flags = IpPacket.TCP_SYN or IpPacket.TCP_ACK,
            includeMssOption = true
        )
        session.serverSeq = addSeq(session.serverSeq, 1)
        enqueueToTun(synAck)

        if (!needsContentInspection) {
            openUpstreamTcp(session, initialData = null, decision = firewallDecision, now = now)
        }
    }

    private fun tryInspectAndDecide(session: TcpSession, now: Long, forceFallback: Boolean) {
        val bytes = session.inspectBuffer.toByteArray()
        val inspectedDomain: String? = if (!forceFallback) {
            val sniRes = TlsSniParser.extractSni(bytes, bytes.size)
            when (sniRes) {
                is TlsSniParser.ParseResult.Found -> sniRes.hostname
                TlsSniParser.ParseResult.NeedMoreData -> return // Wait for next TCP segment (e.g. ML-KEM ClientHello)
                TlsSniParser.ParseResult.NotApplicable -> {
                    val httpRes = TlsSniParser.extractHttpHost(bytes, bytes.size)
                    when (httpRes) {
                        is TlsSniParser.ParseResult.Found -> httpRes.hostname
                        TlsSniParser.ParseResult.NeedMoreData -> return
                        TlsSniParser.ParseResult.NotApplicable -> null
                    }
                }
            }
        } else null

        // Domain priority: TLS SNI / HTTP Host ALWAYS beats reverse DNS cache (CDN safety!)
        val effectiveDomain = when {
            !inspectedDomain.isNullOrBlank() -> inspectedDomain
            !session.cachedSharedIp && session.resolvedDomain.isNotBlank() -> session.resolvedDomain
            else -> ""
        }
        val cnamesToCheck = if (inspectedDomain.isNullOrBlank() || inspectedDomain.equals(session.resolvedDomain, true)) {
            session.cachedCnames
        } else {
            emptyList()
        }

        session.resolvedDomain = effectiveDomain
        val decision = ruleEngine.evaluate(
            packageName = session.packageName,
            primaryDomain = effectiveDomain.ifEmpty { null },
            cnameChain = cnamesToCheck,
            isGlobalDnsOnly = false,
            nowMs = now
        )

        if (decision.action == RuleAction.BLOCK) {
            logDecision(
                session.packageName,
                effectiveDomain.ifEmpty { session.key.dstIp },
                session.key.dstIp,
                session.serverPort,
                "TCP",
                decision,
                now
            )
            // Instant TCP RST+ACK — tracker SDK fails in ~1 ms with zero hang or battery spin!
            closeTcpSession(session, sendRst = true)
            return
        }

        // Allowed: connect upstream and flush buffered ClientHello/HTTP request.
        session.state = TcpState.CONNECTING
        openUpstreamTcp(session, initialData = bytes, decision = decision, now = now)
    }

    private fun openUpstreamTcp(
        session: TcpSession,
        initialData: ByteArray?,
        decision: RuleDecision,
        now: Long
    ) {
        val sel = selector ?: run {
            closeTcpSession(session, sendRst = true)
            return
        }
        try {
            val ch = SocketChannel.open()
            ch.configureBlocking(false)
            if (!protectSocket(ch.socket())) {
                ch.close()
                closeTcpSession(session, sendRst = true)
                return
            }
            ch.socket().tcpNoDelay = true
            session.channel = ch
            session.pendingUpstreamBytes = initialData

            val target = InetSocketAddress(InetAddress.getByAddress(session.serverIp), session.serverPort)
            val connected = ch.connect(target)
            if (connected) {
                session.state = TcpState.ESTABLISHED
            }
            val ops = if (connected) SelectionKey.OP_READ or SelectionKey.OP_WRITE else SelectionKey.OP_CONNECT
            enqueueRegistration(sel) {
                if (running.get() && ch.isOpen && session.state != TcpState.CLOSED) {
                    ch.register(sel, ops, session)
                } else {
                    closeTcpSession(session, sendRst = false)
                }
            }

            // Log allowed connections for domains only (keeps SQLite clean & informative).
            if (session.resolvedDomain.isNotEmpty() && decision.action == RuleAction.ALLOW) {
                val info = ruleEngine.lookupDomainInfo(session.resolvedDomain)
                if (info != null || session.serverPort == 443 || session.serverPort == 80) {
                    logDecision(
                        session.packageName,
                        session.resolvedDomain,
                        session.key.dstIp,
                        session.serverPort,
                        "TCP",
                        decision.copy(
                            category = info?.category ?: "general",
                            owner = info?.owner ?: ""
                        ),
                        now
                    )
                }
            }
        } catch (_: Exception) {
            closeTcpSession(session, sendRst = true)
        }
    }

    private fun handleTcpConnectable(key: SelectionKey, session: TcpSession) {
        val ch = session.channel ?: return
        try {
            if (ch.finishConnect()) {
                session.state = TcpState.ESTABLISHED
                val ops = if (session.pendingUpstreamBytes?.isNotEmpty() == true) {
                    SelectionKey.OP_READ or SelectionKey.OP_WRITE
                } else {
                    SelectionKey.OP_READ
                }
                key.interestOps(ops)
            }
        } catch (_: Exception) {
            closeTcpSession(session, sendRst = true)
            try {
                key.cancel()
            } catch (_: Exception) {
            }
        }
    }

    private fun handleTcpWritable(key: SelectionKey, session: TcpSession) {
        val ch = session.channel ?: return
        val pending = session.pendingUpstreamBytes
        if (pending == null || pending.isEmpty()) {
            key.interestOps(SelectionKey.OP_READ)
            return
        }
        try {
            val bb = ByteBuffer.wrap(pending)
            ch.write(bb)
            if (bb.hasRemaining()) {
                val left = ByteArray(bb.remaining())
                bb.get(left)
                session.pendingUpstreamBytes = left
            } else {
                session.pendingUpstreamBytes = null
                key.interestOps(SelectionKey.OP_READ)
            }
        } catch (_: Exception) {
            closeTcpSession(session, sendRst = true)
            try {
                key.cancel()
            } catch (_: Exception) {
            }
        }
    }

    private fun handleTcpReadable(key: SelectionKey, session: TcpSession, buf: ByteBuffer, now: Long) {
        val ch = session.channel ?: return
        try {
            buf.clear()
            buf.limit(IpPacket.DEFAULT_MSS.coerceAtMost(buf.capacity()))
            val n = ch.read(buf)
            if (n > 0) {
                session.lastActiveMs = now
                val chunk = ByteArray(n)
                buf.flip()
                buf.get(chunk, 0, n)

                val dataPkt = IpPacket.buildTcpPacket(
                    ipVersion = session.ipVersion,
                    srcIp = session.serverIp,
                    dstIp = session.clientIp,
                    srcPort = session.serverPort,
                    dstPort = session.clientPort,
                    seqNum = session.serverSeq,
                    ackNum = session.clientNextSeq,
                    flags = IpPacket.TCP_PSH or IpPacket.TCP_ACK,
                    payload = chunk,
                    payloadOff = 0,
                    payloadLen = n
                )
                session.serverSeq = addSeq(session.serverSeq, n)
                enqueueToTun(dataPkt)
            } else if (n < 0) {
                if (!session.serverFinSent) {
                    session.serverFinSent = true
                    val finPkt = IpPacket.buildTcpPacket(
                        ipVersion = session.ipVersion,
                        srcIp = session.serverIp,
                        dstIp = session.clientIp,
                        srcPort = session.serverPort,
                        dstPort = session.clientPort,
                        seqNum = session.serverSeq,
                        ackNum = session.clientNextSeq,
                        flags = IpPacket.TCP_FIN or IpPacket.TCP_ACK
                    )
                    session.serverSeq = addSeq(session.serverSeq, 1)
                    enqueueToTun(finPkt)
                }
                closeTcpSession(session, sendRst = false)
                try {
                    key.cancel()
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
            closeTcpSession(session, sendRst = true)
            try {
                key.cancel()
            } catch (_: Exception) {
            }
        }
    }

    private fun forwardClientBytesToUpstream(session: TcpSession, rawBuf: ByteArray, off: Int, len: Int) {
        val ch = session.channel ?: return
        try {
            val existing = session.pendingUpstreamBytes
            if (existing != null && existing.isNotEmpty()) {
                val combined = ByteArray(existing.size + len)
                System.arraycopy(existing, 0, combined, 0, existing.size)
                System.arraycopy(rawBuf, off, combined, existing.size, len)
                session.pendingUpstreamBytes = combined
                ch.keyFor(selector)?.interestOps(SelectionKey.OP_READ or SelectionKey.OP_WRITE)
                return
            }
            val bb = ByteBuffer.wrap(rawBuf, off, len)
            ch.write(bb)
            if (bb.hasRemaining()) {
                val left = ByteArray(bb.remaining())
                bb.get(left)
                session.pendingUpstreamBytes = left
                ch.keyFor(selector)?.interestOps(SelectionKey.OP_READ or SelectionKey.OP_WRITE)
            }
        } catch (_: Exception) {
            closeTcpSession(session, sendRst = true)
        }
    }

    private fun sendTcpAck(session: TcpSession) {
        val ack = IpPacket.buildTcpPacket(
            ipVersion = session.ipVersion,
            srcIp = session.serverIp,
            dstIp = session.clientIp,
            srcPort = session.serverPort,
            dstPort = session.clientPort,
            seqNum = session.serverSeq,
            ackNum = session.clientNextSeq,
            flags = IpPacket.TCP_ACK
        )
        enqueueToTun(ack)
    }

    private fun sendStatelessRst(pkt: IpPacket.ParsedPacket) {
        val rst = IpPacket.buildTcpPacket(
            ipVersion = pkt.ipVersion,
            srcIp = pkt.dstIp,
            dstIp = pkt.srcIp,
            srcPort = pkt.dstPort,
            dstPort = pkt.srcPort,
            seqNum = 0L,
            ackNum = addSeq(pkt.tcpSeq, 1),
            flags = IpPacket.TCP_RST or IpPacket.TCP_ACK,
            window = 0
        )
        enqueueToTun(rst)
    }

    private fun closeTcpSession(session: TcpSession, sendRst: Boolean) {
        if (session.state == TcpState.CLOSED) return
        session.state = TcpState.CLOSED
        tcpSessions.remove(session.key)
        if (sendRst) {
            val rst = IpPacket.buildTcpPacket(
                ipVersion = session.ipVersion,
                srcIp = session.serverIp,
                dstIp = session.clientIp,
                srcPort = session.serverPort,
                dstPort = session.clientPort,
                seqNum = session.serverSeq,
                ackNum = session.clientNextSeq,
                flags = IpPacket.TCP_RST or IpPacket.TCP_ACK,
                window = 0
            )
            enqueueToTun(rst)
        }
        try {
            session.channel?.close()
        } catch (_: Exception) {
        }
    }

    // -------------------------------------------------------------------------
    // Attribution, Logging, Maintenance
    // -------------------------------------------------------------------------

    private fun resolveOwnerPackage(protocol: Int, pkt: IpPacket.ParsedPacket): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val local = InetSocketAddress(InetAddress.getByAddress(pkt.srcIp), pkt.srcPort)
            val remote = InetSocketAddress(InetAddress.getByAddress(pkt.dstIp), pkt.dstPort)
            val uid = connectivityManager.getConnectionOwnerUid(protocol, local, remote)
            if (uid == Process.INVALID_UID || uid < 0) return null
            packageManager.getPackagesForUid(uid)?.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        appLabelCache[pkg]?.let { return it }
        val label = if (pkg == "system.dns") {
            "System DNS"
        } else {
            try {
                val ai = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(ai).toString()
            } catch (_: Exception) {
                pkg
            }
        }
        appLabelCache[pkg] = label
        return label
    }

    private fun logDecision(
        pkg: String?,
        domain: String,
        remoteIp: String,
        remotePort: Int,
        protocol: String,
        decision: RuleDecision,
        now: Long
    ) {
        val safePkg = pkg ?: "unknown.app"
        logStore.enqueue(
            TrafficEvent(
                timestampMs = now,
                packageName = safePkg,
                appLabel = resolveAppLabel(safePkg),
                domain = domain,
                remoteIp = remoteIp,
                remotePort = remotePort,
                protocol = protocol,
                action = decision.action.wireValue,
                category = decision.category,
                owner = decision.owner,
                reason = decision.reason,
                dataCollected = decision.dataCollected.joinToString(", "),
                viaCname = decision.matchedViaCname
            )
        )
    }

    private fun pickUpstreamDns(ipVersion: Int): InetAddress? {
        val wantedSize = if (ipVersion == 4) 4 else 16
        return upstreamDnsList.firstOrNull { it.address.size == wantedSize }
            ?: upstreamDnsList.firstOrNull()
    }

    private fun sweepTimeouts(now: Long) {
        for ((k, dns) in pendingDns) {
            if (now - dns.createdAtMs > 5_000L) {
                pendingDns.remove(k)
                try {
                    k.cancel()
                    dns.channel.close()
                } catch (_: Exception) {
                }
            }
        }
        for (udp in udpSessions.values) {
            if (now - udp.lastActiveMs > 45_000L) closeUdpSession(udp)
        }
        for (tcp in tcpSessions.values) {
            if (tcp.state == TcpState.AWAITING_INSPECTION && now - tcp.inspectStartedAtMs > 1_500L) {
                tryInspectAndDecide(tcp, now, forceFallback = true)
            } else if (now - tcp.lastActiveMs > 120_000L) {
                closeTcpSession(tcp, sendRst = false)
            }
        }
    }

    private fun closeAllSessions() {
        for ((k, dns) in pendingDns) {
            pendingDns.remove(k)
            try {
                k.cancel()
                dns.channel.close()
            } catch (_: Exception) {
            }
        }
        for (u in udpSessions.values.toList()) closeUdpSession(u)
        for (t in tcpSessions.values.toList()) closeTcpSession(t, sendRst = false)
    }

    private fun addSeq(seq: Long, delta: Int): Long = (seq + delta.toLong()) and 0xFFFFFFFFL

    private fun seqDiff(a: Long, b: Long): Int = ((a - b) and 0xFFFFFFFFL).toInt()
}
