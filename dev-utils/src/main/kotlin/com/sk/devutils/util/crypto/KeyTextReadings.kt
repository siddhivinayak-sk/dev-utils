package com.sk.devutils.util.crypto

import java.nio.charset.Charset

object KeyTextReadings {
    class Reading(val encoding: CryptoTextEncoding, val bytes: ByteArray)

    val DECODED: List<CryptoTextEncoding> = listOf(
        CryptoTextEncoding.HEX,
        CryptoTextEncoding.BASE64URL,
        CryptoTextEncoding.BASE64,
        CryptoTextEncoding.BASE32
    )

    private val STANDARD_KEY_BYTES = setOf(16, 24, 32, 48, 64)

    fun of(text: String, charset: Charset = Charsets.UTF_8): List<Reading> {
        val line = text.trimEnd('\r', '\n')
        if (line.isBlank()) return emptyList()
        val raw = Reading(CryptoTextEncoding.RAW, line.toByteArray(charset))
        val compact = line.trim()
        val decoded = DECODED.mapNotNull { encoding ->
            runCatching { encoding.decode(compact, charset) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { Reading(encoding, it) }
        }
        val standard = decoded.filter { it.bytes.size in STANDARD_KEY_BYTES }
        return (standard + raw + decoded.filterNot { it in standard }).distinctBy { it.bytes.toList() }
    }

    fun derCandidates(text: String, charset: Charset = Charsets.UTF_8): List<ByteArray> {
        val trimmed = text.trim()
        if (trimmed.contains(PEM_MARKER)) {
            val body = trimmed.lineSequence().filterNot { it.startsWith("-----") }.joinToString("")
            return listOfNotNull(CryptoTextEncoding.BASE64.decode(body, charset))
        }
        val decoded = DECODED.mapNotNull { runCatching { it.decode(trimmed, charset) }.getOrNull()?.takeIf { bytes -> bytes.isNotEmpty() } }
        return (decoded.filter { it[0] == DER_SEQUENCE } + decoded.filterNot { it[0] == DER_SEQUENCE }).distinctBy { it.toList() }
    }

    private const val PEM_MARKER = "-----BEGIN"
    private const val DER_SEQUENCE: Byte = 0x30
}
