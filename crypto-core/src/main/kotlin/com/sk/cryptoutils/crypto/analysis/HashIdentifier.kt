package com.sk.cryptoutils.crypto.analysis

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import java.security.MessageDigest
import java.util.Base64

data class HashMatch(
    val name: String,
    val group: String,
    val confidence: Int,
    val matchingRule: String,
    val digestMatches: Boolean? = null
)

data class HashIdentification(
    val input: String,
    val charset: String,
    val length: Int,
    val candidates: List<HashMatch>
)

private const val GROUP_ENCODED = "Encoded format"
private const val GROUP_DIGEST = "Raw digest"
private const val GROUP_CHECKSUM = "Checksum"

private data class DigestSpec(
    val name: String,
    val group: String,
    val baseConfidence: Int,
    val jcaName: String? = null
)

private data class EncodedFormat(
    val prefix: String,
    val name: String,
    val confidence: Int
)

object HashIdentifier {

    fun identify(hash: String, plaintext: String? = null): HashIdentification {
        val trimmed = hash.trim()
        if (trimmed.isEmpty()) {
            return HashIdentification(trimmed, "empty", 0, emptyList())
        }
        val encoded = matchEncodedFormats(trimmed)
        if (encoded.isNotEmpty()) {
            return HashIdentification(trimmed, "structured", trimmed.length, encoded)
        }
        val charset = detectCharset(trimmed)
        val byteLength = payloadByteLength(trimmed, charset)
        val specs = if (byteLength != null) byteLengthTable[byteLength].orEmpty() else emptyList()
        val candidates = specs.map { spec ->
            HashMatch(
                name = spec.name,
                group = spec.group,
                confidence = spec.baseConfidence,
                matchingRule = ruleText(trimmed, charset, byteLength)
            )
        }
        val resolved = applyKnownPlaintext(trimmed, charset, candidates, plaintext)
        val ranked = resolved.sortedWith(
            compareByDescending<HashMatch> { it.digestMatches == true }
                .thenByDescending { it.confidence }
        )
        return HashIdentification(trimmed, charset, trimmed.length, ranked)
    }

    private fun matchEncodedFormats(value: String): List<HashMatch> =
        encodedFormats
            .filter { value.startsWith(it.prefix) }
            .map {
                HashMatch(
                    name = it.name,
                    group = GROUP_ENCODED,
                    confidence = it.confidence,
                    matchingRule = "Prefix '${it.prefix}'"
                )
            }

    private fun detectCharset(value: String): String =
        when {
            value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } -> "hexadecimal"
            value.all { isBase64Character(it) } -> "base64"
            else -> "mixed"
        }

    private fun isBase64Character(character: Char): Boolean =
        character in 'A'..'Z' ||
            character in 'a'..'z' ||
            character in '0'..'9' ||
            character == '+' ||
            character == '/' ||
            character == '-' ||
            character == '_' ||
            character == '='

    private fun payloadByteLength(value: String, charset: String): Int? =
        when (charset) {
            "hexadecimal" -> if (value.length % 2 == 0) value.length / 2 else null
            "base64" -> decodeBase64(value)?.size
            else -> null
        }

    private fun ruleText(value: String, charset: String, byteLength: Int?): String {
        if (charset == "hexadecimal") {
            val bits = (byteLength ?: 0) * 8
            return "${value.length} hex characters ($bits-bit), hexadecimal charset"
        }
        if (charset == "base64") {
            return "${value.length} Base64 characters decoding to ${byteLength ?: 0} bytes"
        }
        return "${value.length} characters, $charset charset"
    }

    private fun applyKnownPlaintext(
        value: String,
        charset: String,
        candidates: List<HashMatch>,
        plaintext: String?
    ): List<HashMatch> {
        if (plaintext == null) {
            return candidates
        }
        val target = targetBytes(value, charset) ?: return candidates
        val data = plaintext.toByteArray(Charsets.UTF_8)
        return candidates.map { candidate ->
            val jca = jcaNameFor(candidate.name) ?: return@map candidate
            val digest = computeDigest(jca, data) ?: return@map candidate
            val matched = digest.contentEquals(target)
            candidate.copy(
                confidence = if (matched) 100 else candidate.confidence,
                digestMatches = matched
            )
        }
    }

    private fun targetBytes(value: String, charset: String): ByteArray? =
        when (charset) {
            "hexadecimal" -> decodeHex(value)
            "base64" -> decodeBase64(value)
            else -> null
        }

    private fun jcaNameFor(name: String): String? =
        byteLengthTable.values.flatten().firstOrNull { it.name == name }?.jcaName

    private fun computeDigest(jcaName: String, data: ByteArray): ByteArray? {
        val digest = messageDigest(jcaName) ?: return null
        return digest.digest(data)
    }

    private fun messageDigest(jcaName: String): MessageDigest? {
        runCatching {
            return MessageDigest.getInstance(jcaName, CryptoProviderRegistry.provider())
        }
        return runCatching { MessageDigest.getInstance(jcaName) }.getOrNull()
    }

    private fun decodeHex(value: String): ByteArray? {
        if (value.length % 2 != 0) {
            return null
        }
        val output = ByteArray(value.length / 2)
        for (index in output.indices) {
            val high = Character.digit(value[index * 2], 16)
            val low = Character.digit(value[index * 2 + 1], 16)
            if (high < 0 || low < 0) {
                return null
            }
            output[index] = ((high shl 4) or low).toByte()
        }
        return output
    }

    private fun decodeBase64(value: String): ByteArray? {
        runCatching { return Base64.getDecoder().decode(value) }
        return runCatching { Base64.getUrlDecoder().decode(value) }.getOrNull()
    }

    private val encodedFormats: List<EncodedFormat> = listOf(
        EncodedFormat("\$2a\$", "bcrypt (2a)", 95),
        EncodedFormat("\$2b\$", "bcrypt (2b)", 95),
        EncodedFormat("\$2y\$", "bcrypt (2y)", 95),
        EncodedFormat("\$2x\$", "bcrypt (2x)", 90),
        EncodedFormat("\$argon2id\$", "Argon2id", 95),
        EncodedFormat("\$argon2i\$", "Argon2i", 95),
        EncodedFormat("\$argon2d\$", "Argon2d", 95),
        EncodedFormat("\$scrypt\$", "scrypt", 90),
        EncodedFormat("\$7\$", "scrypt (crypt)", 80),
        EncodedFormat("\$pbkdf2-sha256\$", "PBKDF2-HMAC-SHA256", 90),
        EncodedFormat("\$pbkdf2-sha512\$", "PBKDF2-HMAC-SHA512", 90),
        EncodedFormat("\$pbkdf2-sha1\$", "PBKDF2-HMAC-SHA1", 90),
        EncodedFormat("\$pbkdf2\$", "PBKDF2-HMAC-SHA1", 85),
        EncodedFormat("pbkdf2_sha256\$", "PBKDF2-HMAC-SHA256 (Django)", 90),
        EncodedFormat("pbkdf2_sha1\$", "PBKDF2-HMAC-SHA1 (Django)", 85),
        EncodedFormat("\$1\$", "MD5-crypt", 90),
        EncodedFormat("\$5\$", "SHA-256-crypt", 92),
        EncodedFormat("\$6\$", "SHA-512-crypt", 92),
        EncodedFormat("{SSHA256}", "LDAP salted SHA-256", 90),
        EncodedFormat("{SSHA512}", "LDAP salted SHA-512", 90),
        EncodedFormat("{SSHA}", "LDAP salted SHA-1", 90),
        EncodedFormat("{SHA256}", "LDAP SHA-256", 88),
        EncodedFormat("{SHA512}", "LDAP SHA-512", 88),
        EncodedFormat("{SHA}", "LDAP SHA-1", 88),
        EncodedFormat("{SMD5}", "LDAP salted MD5", 85),
        EncodedFormat("{MD5}", "LDAP MD5", 85)
    )

    private val byteLengthTable: Map<Int, List<DigestSpec>> = mapOf(
        4 to listOf(
            DigestSpec("CRC-32", GROUP_CHECKSUM, 45),
            DigestSpec("CRC-32C", GROUP_CHECKSUM, 40),
            DigestSpec("Adler-32", GROUP_CHECKSUM, 40)
        ),
        8 to listOf(
            DigestSpec("CRC-64", GROUP_CHECKSUM, 40)
        ),
        16 to listOf(
            DigestSpec("MD5", GROUP_DIGEST, 90, "MD5"),
            DigestSpec("NTLM", GROUP_DIGEST, 70),
            DigestSpec("MD4", GROUP_DIGEST, 50, "MD4"),
            DigestSpec("MD2", GROUP_DIGEST, 40, "MD2"),
            DigestSpec("RIPEMD-128", GROUP_DIGEST, 40, "RIPEMD128"),
            DigestSpec("LM", GROUP_DIGEST, 30)
        ),
        20 to listOf(
            DigestSpec("SHA-1", GROUP_DIGEST, 90, "SHA-1"),
            DigestSpec("RIPEMD-160", GROUP_DIGEST, 55, "RIPEMD160")
        ),
        24 to listOf(
            DigestSpec("Tiger-192", GROUP_DIGEST, 45, "TIGER")
        ),
        28 to listOf(
            DigestSpec("SHA-224", GROUP_DIGEST, 80, "SHA-224"),
            DigestSpec("SHA3-224", GROUP_DIGEST, 55, "SHA3-224"),
            DigestSpec("SHA-512/224", GROUP_DIGEST, 40, "SHA-512/224")
        ),
        32 to listOf(
            DigestSpec("SHA-256", GROUP_DIGEST, 90, "SHA-256"),
            DigestSpec("SHA3-256", GROUP_DIGEST, 60, "SHA3-256"),
            DigestSpec("BLAKE2s-256", GROUP_DIGEST, 55, "BLAKE2S-256"),
            DigestSpec("SM3", GROUP_DIGEST, 45, "SM3"),
            DigestSpec("Keccak-256", GROUP_DIGEST, 45, "KECCAK-256"),
            DigestSpec("RIPEMD-256", GROUP_DIGEST, 40, "RIPEMD256"),
            DigestSpec("SHA-512/256", GROUP_DIGEST, 40, "SHA-512/256"),
            DigestSpec("GOST3411", GROUP_DIGEST, 35, "GOST3411")
        ),
        40 to listOf(
            DigestSpec("RIPEMD-320", GROUP_DIGEST, 45, "RIPEMD320")
        ),
        48 to listOf(
            DigestSpec("SHA-384", GROUP_DIGEST, 85, "SHA-384"),
            DigestSpec("SHA3-384", GROUP_DIGEST, 55, "SHA3-384")
        ),
        64 to listOf(
            DigestSpec("SHA-512", GROUP_DIGEST, 90, "SHA-512"),
            DigestSpec("SHA3-512", GROUP_DIGEST, 60, "SHA3-512"),
            DigestSpec("Whirlpool", GROUP_DIGEST, 55, "WHIRLPOOL"),
            DigestSpec("BLAKE2b-512", GROUP_DIGEST, 50, "BLAKE2B-512"),
            DigestSpec("Keccak-512", GROUP_DIGEST, 45, "KECCAK-512")
        )
    )
}
