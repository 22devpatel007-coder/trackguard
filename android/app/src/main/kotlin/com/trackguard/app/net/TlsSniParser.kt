package com.trackguard.app.net

/**
 * Multi-packet TLS ClientHello SNI & plaintext HTTP Host header inspector.
 *
 * Modern Android/Chrome/OkHttp connections often use post-quantum hybrid
 * key shares (ML-KEM / X25519MLKEM768) that push ClientHello beyond 1500 bytes
 * across 2 TCP segments. Callers buffer up to MAX_INSPECT_BYTES (4096) and call
 * [extractSni] whenever new bytes arrive.
 */
object TlsSniParser {

    const val MAX_INSPECT_BYTES = 4096

    sealed class ParseResult {
        data class Found(val hostname: String) : ParseResult()
        object NeedMoreData : ParseResult()
        object NotApplicable : ParseResult()
    }

    fun extractSni(data: ByteArray, length: Int = data.size): ParseResult {
        if (length < 5) return ParseResult.NeedMoreData

        // TLS Handshake record content type = 0x16, major version = 0x03
        val contentType = data[0].toInt() and 0xFF
        val majorVersion = data[1].toInt() and 0xFF
        if (contentType != 0x16 || majorVersion != 0x03) {
            return ParseResult.NotApplicable
        }

        val recordLength = readU16(data, 3)
        if (recordLength <= 0 || recordLength > 16384) return ParseResult.NotApplicable

        val totalRecordEnd = 5 + recordLength
        if (length < totalRecordEnd) {
            return if (length >= MAX_INSPECT_BYTES) ParseResult.NotApplicable else ParseResult.NeedMoreData
        }

        var pos = 5
        // Handshake message type: ClientHello = 0x01
        if (pos + 4 > totalRecordEnd) return ParseResult.NotApplicable
        val handshakeType = data[pos].toInt() and 0xFF
        if (handshakeType != 0x01) return ParseResult.NotApplicable
        val handshakeLen = ((data[pos + 1].toInt() and 0xFF) shl 16) or
            ((data[pos + 2].toInt() and 0xFF) shl 8) or
            (data[pos + 3].toInt() and 0xFF)
        pos += 4
        val handshakeEnd = (pos + handshakeLen).coerceAtMost(totalRecordEnd)

        // Legacy version (2) + Random (32)
        pos += 34
        if (pos >= handshakeEnd) return ParseResult.NotApplicable

        // Session ID
        val sessionIdLen = data[pos].toInt() and 0xFF
        pos += 1 + sessionIdLen
        if (pos + 2 > handshakeEnd) return ParseResult.NotApplicable

        // Cipher suites
        val cipherSuitesLen = readU16(data, pos)
        pos += 2 + cipherSuitesLen
        if (pos + 1 > handshakeEnd) return ParseResult.NotApplicable

        // Compression methods
        val compressionLen = data[pos].toInt() and 0xFF
        pos += 1 + compressionLen
        if (pos + 2 > handshakeEnd) return ParseResult.NotApplicable

        // Extensions
        val extensionsLen = readU16(data, pos)
        pos += 2
        val extensionsEnd = (pos + extensionsLen).coerceAtMost(handshakeEnd)

        while (pos + 4 <= extensionsEnd) {
            val extType = readU16(data, pos)
            val extLen = readU16(data, pos + 2)
            pos += 4
            if (pos + extLen > extensionsEnd) break

            if (extType == 0x0000) { // server_name extension
                if (extLen < 2) break
                val listLen = readU16(data, pos)
                var namePos = pos + 2
                val listEnd = (namePos + listLen).coerceAtMost(pos + extLen)
                while (namePos + 3 <= listEnd) {
                    val nameType = data[namePos].toInt() and 0xFF
                    val nameLen = readU16(data, namePos + 1)
                    namePos += 3
                    if (namePos + nameLen > listEnd) break
                    if (nameType == 0x00 && nameLen > 0) { // host_name
                        val host = String(data, namePos, nameLen, Charsets.US_ASCII).lowercase()
                        return if (host.isNotBlank()) ParseResult.Found(host) else ParseResult.NotApplicable
                    }
                    namePos += nameLen
                }
            }
            pos += extLen
        }

        return ParseResult.NotApplicable
    }

    /** Extract plaintext HTTP Host header (for port 80 / cleartext requests). */
    fun extractHttpHost(data: ByteArray, length: Int = data.size): ParseResult {
        if (length < 16) return ParseResult.NeedMoreData
        val text = String(data, 0, length.coerceAtMost(MAX_INSPECT_BYTES), Charsets.ISO_8859_1)
        val firstLineEnd = text.indexOf("\r\n")
        if (firstLineEnd < 0) {
            return if (length >= 1024) ParseResult.NotApplicable else ParseResult.NeedMoreData
        }
        val firstLine = text.substring(0, firstLineEnd)
        val isHttp = firstLine.startsWith("GET ") ||
            firstLine.startsWith("POST ") ||
            firstLine.startsWith("HEAD ") ||
            firstLine.startsWith("PUT ") ||
            firstLine.startsWith("DELETE ") ||
            firstLine.startsWith("OPTIONS ") ||
            firstLine.startsWith("PATCH ")
        if (!isHttp) return ParseResult.NotApplicable

        val headerEnd = text.indexOf("\r\n\r\n")
        val lines = text.split("\r\n")
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) break
            if (line.startsWith("Host:", ignoreCase = true)) {
                val raw = line.substring(5).trim()
                val host = if (raw.startsWith("[")) raw else raw.substringBefore(':')
                return if (host.isNotBlank()) ParseResult.Found(host.lowercase()) else ParseResult.NotApplicable
            }
        }
        return if (headerEnd < 0 && length < MAX_INSPECT_BYTES) ParseResult.NeedMoreData else ParseResult.NotApplicable
    }

    private fun readU16(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }
}
