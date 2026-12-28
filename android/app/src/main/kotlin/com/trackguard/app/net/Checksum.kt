package com.trackguard.app.net

/**
 * RFC 1071 internet checksum utilities for IPv4, IPv6, TCP, UDP, ICMPv4, and ICMPv6.
 */
object Checksum {

    fun ipChecksum(buf: ByteArray, offset: Int, length: Int): Int {
        var sum = sumBytes(buf, offset, length, 0L)
        return finalize(sum)
    }

    fun transportChecksumV4(
        srcIp: ByteArray,
        dstIp: ByteArray,
        protocol: Int,
        segment: ByteArray,
        segOffset: Int,
        segLength: Int
    ): Int {
        var sum = 0L
        sum = sumBytes(srcIp, 0, 4, sum)
        sum = sumBytes(dstIp, 0, 4, sum)
        sum += (protocol and 0xFF).toLong()
        sum += (segLength and 0xFFFF).toLong()
        sum = sumBytes(segment, segOffset, segLength, sum)
        return finalize(sum)
    }

    fun transportChecksumV6(
        srcIp: ByteArray,
        dstIp: ByteArray,
        nextHeader: Int,
        segment: ByteArray,
        segOffset: Int,
        segLength: Int
    ): Int {
        var sum = 0L
        sum = sumBytes(srcIp, 0, 16, sum)
        sum = sumBytes(dstIp, 0, 16, sum)
        sum += ((segLength ushr 16) and 0xFFFF).toLong()
        sum += (segLength and 0xFFFF).toLong()
        sum += (nextHeader and 0xFF).toLong()
        sum = sumBytes(segment, segOffset, segLength, sum)
        return finalize(sum)
    }

    private fun sumBytes(buf: ByteArray, offset: Int, length: Int, initial: Long): Long {
        var sum = initial
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val word = ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
            sum += word.toLong()
            i += 2
        }
        if (i < end) {
            sum += ((buf[i].toInt() and 0xFF) shl 8).toLong()
        }
        return sum
    }

    private fun finalize(initial: Long): Int {
        var sum = initial
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }
}
