package com.trackguard.app.net

import java.net.InetAddress

/**
 * Lightweight zero-copy IPv4/IPv6 packet parser and response packet builder.
 */
object IpPacket {
    const val PROTO_ICMP = 1
    const val PROTO_TCP = 6
    const val PROTO_UDP = 17
    const val PROTO_ICMPV6 = 58

    const val TCP_FIN = 0x01
    const val TCP_SYN = 0x02
    const val TCP_RST = 0x04
    const val TCP_PSH = 0x08
    const val TCP_ACK = 0x10

    const val DEFAULT_MSS = 1360
    private const val IPV6_MIN_HEADER = 40
    private const val MAX_IPV6_EXT_DEPTH = 6

    data class ParsedPacket(
        val ipVersion: Int,
        val ipHeaderLength: Int,
        val totalLength: Int,
        val protocol: Int,
        val srcIp: ByteArray,
        val dstIp: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val payloadOffset: Int,
        val payloadLength: Int,
        // TCP-only fields
        val tcpSeq: Long = 0L,
        val tcpAck: Long = 0L,
        val tcpFlags: Int = 0,
        val tcpWindow: Int = 0
    ) {
        val srcIpString: String get() = InetAddress.getByAddress(srcIp).hostAddress ?: ""
        val dstIpString: String get() = InetAddress.getByAddress(dstIp).hostAddress ?: ""
    }

    fun parse(buf: ByteArray, length: Int): ParsedPacket? {
        if (length < 20) return null
        val version = (buf[0].toInt() ushr 4) and 0x0F
        return when (version) {
            4 -> parseIpv4(buf, length)
            6 -> parseIpv6(buf, length)
            else -> null
        }
    }

    private fun parseIpv4(buf: ByteArray, length: Int): ParsedPacket? {
        val ihl = (buf[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl) return null
        val totalLen = readU16(buf, 2).coerceAtMost(length)
        if (totalLen < ihl) return null
        val proto = buf[9].toInt() and 0xFF
        val srcIp = buf.copyOfRange(12, 16)
        val dstIp = buf.copyOfRange(16, 20)
        return parseTransport(4, ihl, totalLen, proto, srcIp, dstIp, buf)
    }

    private fun parseIpv6(buf: ByteArray, length: Int): ParsedPacket? {
        if (length < IPV6_MIN_HEADER) return null
        val payloadLen = readU16(buf, 4)
        val totalLen = (IPV6_MIN_HEADER + payloadLen).coerceAtMost(length)
        val srcIp = buf.copyOfRange(8, 24)
        val dstIp = buf.copyOfRange(24, 40)

        var nextHeader = buf[6].toInt() and 0xFF
        var offset = IPV6_MIN_HEADER
        var depth = 0
        while (depth < MAX_IPV6_EXT_DEPTH && isIpv6Extension(nextHeader)) {
            if (offset + 2 > totalLen) return null
            val hdrExtNext = buf[offset].toInt() and 0xFF
            val extLen = if (nextHeader == 44) 8 else ((buf[offset + 1].toInt() and 0xFF) + 1) * 8
            if (offset + extLen > totalLen) return null
            nextHeader = hdrExtNext
            offset += extLen
            depth++
        }
        return parseTransport(6, offset, totalLen, nextHeader, srcIp, dstIp, buf)
    }

    private fun isIpv6Extension(nextHeader: Int): Boolean {
        return nextHeader == 0 || nextHeader == 43 || nextHeader == 44 || nextHeader == 60
    }

    private fun parseTransport(
        ipVersion: Int,
        ipHeaderLen: Int,
        totalLen: Int,
        proto: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
        buf: ByteArray
    ): ParsedPacket? {
        return when (proto) {
            PROTO_TCP -> {
                if (ipHeaderLen + 20 > totalLen) return null
                val srcPort = readU16(buf, ipHeaderLen)
                val dstPort = readU16(buf, ipHeaderLen + 2)
                val seq = readU32(buf, ipHeaderLen + 4)
                val ack = readU32(buf, ipHeaderLen + 8)
                val dataOff = ((buf[ipHeaderLen + 12].toInt() ushr 4) and 0x0F) * 4
                if (dataOff < 20 || ipHeaderLen + dataOff > totalLen) return null
                val flags = buf[ipHeaderLen + 13].toInt() and 0xFF
                val window = readU16(buf, ipHeaderLen + 14)
                val payloadOff = ipHeaderLen + dataOff
                ParsedPacket(
                    ipVersion = ipVersion,
                    ipHeaderLength = ipHeaderLen,
                    totalLength = totalLen,
                    protocol = proto,
                    srcIp = srcIp,
                    dstIp = dstIp,
                    srcPort = srcPort,
                    dstPort = dstPort,
                    payloadOffset = payloadOff,
                    payloadLength = totalLen - payloadOff,
                    tcpSeq = seq,
                    tcpAck = ack,
                    tcpFlags = flags,
                    tcpWindow = window
                )
            }
            PROTO_UDP -> {
                if (ipHeaderLen + 8 > totalLen) return null
                val srcPort = readU16(buf, ipHeaderLen)
                val dstPort = readU16(buf, ipHeaderLen + 2)
                val udpLen = readU16(buf, ipHeaderLen + 4)
                val payloadOff = ipHeaderLen + 8
                val maxPayload = (totalLen - payloadOff).coerceAtLeast(0)
                val payloadLen = (udpLen - 8).coerceIn(0, maxPayload)
                ParsedPacket(
                    ipVersion = ipVersion,
                    ipHeaderLength = ipHeaderLen,
                    totalLength = totalLen,
                    protocol = proto,
                    srcIp = srcIp,
                    dstIp = dstIp,
                    srcPort = srcPort,
                    dstPort = dstPort,
                    payloadOffset = payloadOff,
                    payloadLength = payloadLen
                )
            }
            else -> ParsedPacket(
                ipVersion = ipVersion,
                ipHeaderLength = ipHeaderLen,
                totalLength = totalLen,
                protocol = proto,
                srcIp = srcIp,
                dstIp = dstIp,
                srcPort = 0,
                dstPort = 0,
                payloadOffset = ipHeaderLen,
                payloadLength = (totalLen - ipHeaderLen).coerceAtLeast(0)
            )
        }
    }

    fun buildTcpPacket(
        ipVersion: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seqNum: Long,
        ackNum: Long,
        flags: Int,
        window: Int = 65535,
        payload: ByteArray? = null,
        payloadOff: Int = 0,
        payloadLen: Int = 0,
        includeMssOption: Boolean = false
    ): ByteArray {
        val optionsLen = if (includeMssOption) 4 else 0
        val tcpHeaderLen = 20 + optionsLen
        val tcpLen = tcpHeaderLen + payloadLen
        val ipHeaderLen = if (ipVersion == 4) 20 else IPV6_MIN_HEADER
        val packet = ByteArray(ipHeaderLen + tcpLen)

        writeIpHeader(packet, ipVersion, srcIp, dstIp, PROTO_TCP, tcpLen)

        val t = ipHeaderLen
        writeU16(packet, t, srcPort)
        writeU16(packet, t + 2, dstPort)
        writeU32(packet, t + 4, seqNum)
        writeU32(packet, t + 8, ackNum)
        packet[t + 12] = ((tcpHeaderLen / 4) shl 4).toByte()
        packet[t + 13] = (flags and 0xFF).toByte()
        writeU16(packet, t + 14, window.coerceIn(0, 65535))
        // checksum at t+16 filled below, urgent pointer at t+18 is 0
        if (includeMssOption) {
            packet[t + 20] = 2 // Kind: MSS
            packet[t + 21] = 4 // Length: 4
            writeU16(packet, t + 22, DEFAULT_MSS)
        }
        if (payload != null && payloadLen > 0) {
            System.arraycopy(payload, payloadOff, packet, t + tcpHeaderLen, payloadLen)
        }

        val csum = if (ipVersion == 4) {
            Checksum.transportChecksumV4(srcIp, dstIp, PROTO_TCP, packet, t, tcpLen)
        } else {
            Checksum.transportChecksumV6(srcIp, dstIp, PROTO_TCP, packet, t, tcpLen)
        }
        writeU16(packet, t + 16, csum)
        return packet
    }

    fun buildUdpPacket(
        ipVersion: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
        payloadOff: Int = 0,
        payloadLen: Int = payload.size
    ): ByteArray {
        val udpLen = 8 + payloadLen
        val ipHeaderLen = if (ipVersion == 4) 20 else IPV6_MIN_HEADER
        val packet = ByteArray(ipHeaderLen + udpLen)

        writeIpHeader(packet, ipVersion, srcIp, dstIp, PROTO_UDP, udpLen)

        val u = ipHeaderLen
        writeU16(packet, u, srcPort)
        writeU16(packet, u + 2, dstPort)
        writeU16(packet, u + 4, udpLen)
        System.arraycopy(payload, payloadOff, packet, u + 8, payloadLen)

        val csum = if (ipVersion == 4) {
            Checksum.transportChecksumV4(srcIp, dstIp, PROTO_UDP, packet, u, udpLen)
        } else {
            var v6 = Checksum.transportChecksumV6(srcIp, dstIp, PROTO_UDP, packet, u, udpLen)
            if (v6 == 0) v6 = 0xFFFF // RFC 2460: IPv6 UDP checksum of 0 must be transmitted as 0xFFFF
            v6
        }
        writeU16(packet, u + 6, csum)
        return packet
    }

    /**
     * Build ICMPv4 (Type 3, Code 3) or ICMPv6 (Type 1, Code 4) Port Unreachable.
     * Used to reject UDP 443 (QUIC) cleanly so apps instantly fall back to TCP 443 (TLS SNI).
     */
    fun buildIcmpPortUnreachable(origPacket: ByteArray, parsed: ParsedPacket): ByteArray {
        return if (parsed.ipVersion == 4) {
            val quoteLen = (parsed.ipHeaderLength + 8).coerceAtMost(parsed.totalLength)
            val icmpLen = 8 + quoteLen
            val packet = ByteArray(20 + icmpLen)
            writeIpHeader(packet, 4, parsed.dstIp, parsed.srcIp, PROTO_ICMP, icmpLen)
            packet[20] = 3 // Destination Unreachable
            packet[21] = 3 // Port Unreachable
            System.arraycopy(origPacket, 0, packet, 28, quoteLen)
            val csum = Checksum.ipChecksum(packet, 20, icmpLen)
            writeU16(packet, 22, csum)
            packet
        } else {
            val quoteLen = (parsed.ipHeaderLength + 8).coerceAtMost(parsed.totalLength).coerceAtMost(1200)
            val icmpLen = 8 + quoteLen
            val packet = ByteArray(IPV6_MIN_HEADER + icmpLen)
            writeIpHeader(packet, 6, parsed.dstIp, parsed.srcIp, PROTO_ICMPV6, icmpLen)
            packet[IPV6_MIN_HEADER] = 1 // Destination Unreachable
            packet[IPV6_MIN_HEADER + 1] = 4 // Port Unreachable
            System.arraycopy(origPacket, 0, packet, IPV6_MIN_HEADER + 8, quoteLen)
            val csum = Checksum.transportChecksumV6(
                parsed.dstIp, parsed.srcIp, PROTO_ICMPV6, packet, IPV6_MIN_HEADER, icmpLen
            )
            writeU16(packet, IPV6_MIN_HEADER + 2, csum)
            packet
        }
    }

    private fun writeIpHeader(
        packet: ByteArray,
        ipVersion: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
        protocol: Int,
        l4Length: Int
    ) {
        if (ipVersion == 4) {
            packet[0] = 0x45.toByte() // Version 4, IHL 5 (20 bytes)
            packet[1] = 0
            writeU16(packet, 2, 20 + l4Length)
            writeU16(packet, 4, 0)
            packet[6] = 0x40.toByte() // Don't Fragment
            packet[7] = 0
            packet[8] = 64 // TTL
            packet[9] = protocol.toByte()
            System.arraycopy(srcIp, 0, packet, 12, 4)
            System.arraycopy(dstIp, 0, packet, 16, 4)
            val ipCsum = Checksum.ipChecksum(packet, 0, 20)
            writeU16(packet, 10, ipCsum)
        } else {
            packet[0] = 0x60.toByte() // Version 6
            packet[1] = 0
            packet[2] = 0
            packet[3] = 0
            writeU16(packet, 4, l4Length)
            packet[6] = protocol.toByte() // Next Header
            packet[7] = 64 // Hop Limit
            System.arraycopy(srcIp, 0, packet, 8, 16)
            System.arraycopy(dstIp, 0, packet, 24, 16)
        }
    }

    fun readU16(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }

    fun readU32(buf: ByteArray, offset: Int): Long {
        return ((buf[offset].toLong() and 0xFF) shl 24) or
            ((buf[offset + 1].toLong() and 0xFF) shl 16) or
            ((buf[offset + 2].toLong() and 0xFF) shl 8) or
            (buf[offset + 3].toLong() and 0xFF)
    }

    fun writeU16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }

    fun writeU32(buf: ByteArray, offset: Int, value: Long) {
        buf[offset] = ((value ushr 24) and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 3] = (value and 0xFF).toByte()
    }
}
