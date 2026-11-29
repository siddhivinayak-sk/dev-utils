package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import java.util.Base64
import java.util.Locale

object KeySummary {
    private val PEM_HEADER = Regex("-----BEGIN ([A-Z0-9 ]{1,64})-----")
    private val JWK_TYPE = Regex("\"kty\"\\s*:\\s*\"([A-Za-z0-9-]{1,16})\"")
    private val JWK_KEY = Regex("\"kty\"\\s*:")
    private val JWK_SET = Regex("\"keys\"\\s*:\\s*\\[")
    private val HEX = Regex("[0-9A-Fa-f]+")
    private val BASE64 = Regex("[A-Za-z0-9+/_-]+={0,2}")
    private const val MIN_BASE64_LENGTH = 8
    private const val HEX_PREFIX = "0x"
    private val SPECIAL_WORDS = mapOf("OPENSSH" to "OpenSSH", "X509" to "X.509")
    private val ACRONYMS = setOf("RSA", "EC", "DSA", "DH", "PGP", "SSH2", "CRL", "CMS", "PKCS7", "ED25519", "ED448", "X25519", "X448")

    fun describe(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Messages.text("key.summary.empty")
        pem(trimmed, text)?.let { return it }
        jwk(trimmed)?.let { return it }
        val compact = trimmed.filterNot { it.isWhitespace() }
        hexBytes(compact)?.let { return Messages.text("key.summary.hex", bytes(it)) }
        base64Bytes(trimmed.filterNot { it == '\r' || it == '\n' })?.let { return Messages.text("key.summary.base64", bytes(it)) }
        return Messages.text("key.summary.text", characters(text.codePointCount(0, text.length)))
    }

    fun pemLabel(blockType: String): String =
        blockType.trim().split(' ').filter { it.isNotEmpty() }.joinToString(" ") { word ->
            SPECIAL_WORDS[word] ?: if (word in ACRONYMS) word else word.lowercase(Locale.ROOT)
        }

    private fun pem(trimmed: String, text: String): String? {
        val blocks = PEM_HEADER.findAll(trimmed).map { it.groupValues[1] }.toList()
        if (blocks.isEmpty()) return null
        val size = ByteSizes.human(text.toByteArray(Charsets.UTF_8).size.toLong())
        val first = pemLabel(blocks.first())
        return if (blocks.size == 1) {
            Messages.text("key.summary.pem", first, size)
        } else {
            Messages.text("key.summary.pem.more", first, (blocks.size - 1).toString(), size)
        }
    }

    private fun jwk(trimmed: String): String? {
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        if (JWK_SET.containsMatchIn(trimmed)) return Messages.text("key.summary.jwks")
        val type = JWK_TYPE.find(trimmed)?.groupValues?.get(1)
        if (type != null) return Messages.text("key.summary.jwk.type", type)
        return if (JWK_KEY.containsMatchIn(trimmed)) Messages.text("key.summary.jwk") else null
    }

    private fun hexBytes(compact: String): Int? {
        val digits = compact.removePrefix(HEX_PREFIX).replace(":", "")
        if (digits.isEmpty() || digits.length % 2 != 0 || !HEX.matches(digits)) return null
        return digits.length / 2
    }

    private fun base64Bytes(compact: String): Int? {
        if (compact.length < MIN_BASE64_LENGTH || !BASE64.matches(compact)) return null
        val urlSafe = compact.any { it == '-' || it == '_' }
        val decoder = if (urlSafe) Base64.getUrlDecoder() else Base64.getDecoder()
        return try {
            decoder.decode(compact).size
        } catch (invalid: IllegalArgumentException) {
            null
        }
    }

    private fun bytes(count: Int): String =
        if (count == 1) Messages.text("key.summary.bytes.one") else Messages.text("key.summary.bytes", ByteSizes.grouped(count.toLong()))

    private fun characters(count: Int): String =
        if (count == 1) {
            Messages.text("key.summary.characters.one")
        } else {
            Messages.text("key.summary.characters", ByteSizes.grouped(count.toLong()))
        }
}
