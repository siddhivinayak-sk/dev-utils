package com.sk.devutils.util.inspect

import com.sk.devutils.util.crypto.CryptoTextEncoding
import java.util.Base64

object JwtSecretFormat {
    private const val PEM_MARKER = "-----BEGIN"
    private const val JSON_START = '{'
    private const val BITS_PER_BYTE = 8
    private const val HEX_DIGITS_PER_BYTE = 2
    private const val BASE64_BLOCK = 4
    private const val MAX_PADDING = 2
    private const val PADDING = '='

    fun detect(text: String, minimumBits: Int): CryptoTextEncoding {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return CryptoTextEncoding.RAW
        if (trimmed.contains(PEM_MARKER) || trimmed.first() == JSON_START) return CryptoTextEncoding.AUTO
        val hex = trimmed.filterNot { it.isWhitespace() }
        if (isHex(hex) && hex.length / HEX_DIGITS_PER_BYTE * BITS_PER_BYTE >= minimumBits) return CryptoTextEncoding.HEX
        val base64 = trimmed.filterNot { it == '\r' || it == '\n' }
        val decoded = base64Bytes(base64)
        if (decoded != null && decoded * BITS_PER_BYTE >= minimumBits) return CryptoTextEncoding.BASE64
        val urlDecoded = base64UrlBytes(base64)
        if (urlDecoded != null && urlDecoded * BITS_PER_BYTE >= minimumBits) return CryptoTextEncoding.BASE64URL
        return CryptoTextEncoding.RAW
    }

    private fun base64UrlBytes(text: String): Int? {
        val body = text.trimEnd(PADDING)
        if (body.isEmpty() || body.length % BASE64_BLOCK == 1 || text.length - body.length > MAX_PADDING) return null
        if (!body.any { it == '-' || it == '_' }) return null
        if (!body.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }) return null
        return try {
            Base64.getUrlDecoder().decode(body).size
        } catch (invalid: IllegalArgumentException) {
            null
        }
    }

    private fun isHex(text: String): Boolean =
        text.isNotEmpty() && text.length % HEX_DIGITS_PER_BYTE == 0 &&
            text.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    private fun base64Bytes(text: String): Int? {
        if (text.isEmpty() || text.length % BASE64_BLOCK != 0) return null
        val body = text.trimEnd(PADDING)
        if (text.length - body.length > MAX_PADDING) return null
        if (!body.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' }) return null
        return try {
            Base64.getDecoder().decode(text).size
        } catch (invalid: IllegalArgumentException) {
            null
        }
    }
}
