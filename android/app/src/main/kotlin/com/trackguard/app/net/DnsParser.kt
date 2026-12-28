package com.trackguard.app.net

import java.net.InetAddress

/**
 * DNS wire-format parser & NXDOMAIN sinkhole builder.
 * Handles DNS name compression pointers safely (with cycle/depth guard)
 * and extracts full CNAME chains to defeat CNAME-cloaked trackers.
 */
object DnsParser {

    const val TYPE_A = 1
    const val TYPE_CNAME = 5
    const val TYPE_AAAA = 28

    data class DnsQuery(
        val transactionId: Int,
        val qname: String,
        val qtype: Int,
        val qclass: Int,
        val questionEndOffset: Int
    )

    data class DnsAnswerRecord(
        val ip: String,
        val ttlSeconds: Long
    )

    data class DnsResponseInfo(
        val queryDomain: String,
        val cnameChain: List<String>,
        val addresses: List<DnsAnswerRecord>
    )

    fun parseQuery(buf: ByteArray, offset: Int, length: Int): DnsQuery? {
        if (length < 12) return null
        val txId = IpPacket.readU16(buf, offset)
        val flags = IpPacket.readU16(buf, offset + 2)
        val isResponse = (flags and 0x8000) != 0
        if (isResponse) return null
        val qdCount = IpPacket.readU16(buf, offset + 4)
        if (qdCount < 1) return null

        val nameRes = readName(buf, offset, offset + length, offset + 12) ?: return null
        val next = nameRes.nextOffset
        if (next + 4 > offset + length) return null
        val qtype = IpPacket.readU16(buf, next)
        val qclass = IpPacket.readU16(buf, next + 2)
        return DnsQuery(
            transactionId = txId,
            qname = nameRes.name.lowercase(),
            qtype = qtype,
            qclass = qclass,
            questionEndOffset = next + 4
        )
    }

    /**
     * Parse DNS response extracting A, AAAA, and full CNAME chain with TTLs.
     */
    fun parseResponse(buf: ByteArray, offset: Int, length: Int): DnsResponseInfo? {
        if (length < 12) return null
        val end = offset + length
        val flags = IpPacket.readU16(buf, offset + 2)
        val isResponse = (flags and 0x8000) != 0
        if (!isResponse) return null

        val qdCount = IpPacket.readU16(buf, offset + 4)
        val anCount = IpPacket.readU16(buf, offset + 6)
        if (qdCount < 1 || anCount < 1) return null

        var cursor = offset + 12
        var queryDomain = ""
        for (i in 0 until qdCount) {
            val res = readName(buf, offset, end, cursor) ?: return null
            if (i == 0) queryDomain = res.name.lowercase()
            cursor = res.nextOffset + 4
            if (cursor > end) return null
        }

        val cnames = ArrayList<String>(4)
        val addresses = ArrayList<DnsAnswerRecord>(4)

        for (i in 0 until anCount) {
            if (cursor >= end) break
            val ownerRes = readName(buf, offset, end, cursor) ?: break
            cursor = ownerRes.nextOffset
            if (cursor + 10 > end) break

            val type = IpPacket.readU16(buf, cursor)
            val ttl = IpPacket.readU32(buf, cursor + 4).coerceIn(30L, 3600L)
            val rdLen = IpPacket.readU16(buf, cursor + 8)
            val rdataOff = cursor + 10
            if (rdataOff + rdLen > end) break

            when (type) {
                TYPE_CNAME -> {
                    val cnameRes = readName(buf, offset, end, rdataOff)
                    if (cnameRes != null && cnameRes.name.isNotEmpty()) {
                        cnames.add(cnameRes.name.lowercase())
                    }
                }
                TYPE_A -> {
                    if (rdLen == 4) {
                        val ip = InetAddress.getByAddress(buf.copyOfRange(rdataOff, rdataOff + 4)).hostAddress
                        if (ip != null) addresses.add(DnsAnswerRecord(ip, ttl))
                    }
                }
                TYPE_AAAA -> {
                    if (rdLen == 16) {
                        val ip = InetAddress.getByAddress(buf.copyOfRange(rdataOff, rdataOff + 16)).hostAddress
                        if (ip != null) addresses.add(DnsAnswerRecord(ip, ttl))
                    }
                }
            }
            cursor = rdataOff + rdLen
        }

        return if (queryDomain.isEmpty()) null else DnsResponseInfo(queryDomain, cnames, addresses)
    }

    /**
     * Build a clean NXDOMAIN DNS sinkhole response for globally blocked tracker queries.
     */
    fun buildNxDomainResponse(queryBuf: ByteArray, queryOff: Int, queryLen: Int, query: DnsQuery): ByteArray {
        val questionSectionLen = (query.questionEndOffset - (queryOff + 12)).coerceAtLeast(0)
        val out = ByteArray(12 + questionSectionLen)
        // Copy transaction ID
        out[0] = queryBuf[queryOff]
        out[1] = queryBuf[queryOff + 1]
        // Flags: QR=1 (response), RD=copied, RA=1, RCODE=3 (NXDOMAIN)
        val rd = queryBuf[queryOff + 2].toInt() and 0x01
        out[2] = (0x80 or rd).toByte()
        out[3] = 0x83.toByte()
        // QDCOUNT = 1, ANCOUNT = 0, NSCOUNT = 0, ARCOUNT = 0
        out[4] = 0
        out[5] = 1
        if (questionSectionLen > 0) {
            System.arraycopy(queryBuf, queryOff + 12, out, 12, questionSectionLen)
        }
        return out
    }

    private data class NameResult(val name: String, val nextOffset: Int)

    private fun readName(buf: ByteArray, msgStart: Int, msgEnd: Int, startOffset: Int): NameResult? {
        val sb = StringBuilder(64)
        var cursor = startOffset
        var nextOffset = -1
        var jumped = false
        var jumps = 0

        while (cursor < msgEnd && jumps < 16) {
            val len = buf[cursor].toInt() and 0xFF
            if (len == 0) {
                if (!jumped) nextOffset = cursor + 1
                return NameResult(sb.toString(), if (nextOffset >= 0) nextOffset else cursor + 1)
            }
            // Compression pointer: top 2 bits == 11
            if ((len and 0xC0) == 0xC0) {
                if (cursor + 1 >= msgEnd) return null
                val ptr = ((len and 0x3F) shl 8) or (buf[cursor + 1].toInt() and 0xFF)
                val target = msgStart + ptr
                if (target < msgStart || target >= msgEnd) return null
                if (!jumped) {
                    nextOffset = cursor + 2
                    jumped = true
                }
                cursor = target
                jumps++
                continue
            }
            if ((len and 0xC0) != 0) return null // reserved label type
            cursor++
            if (cursor + len > msgEnd) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 0 until len) {
                sb.append((buf[cursor + i].toInt() and 0xFF).toChar())
            }
            cursor += len
        }
        return null
    }
}
