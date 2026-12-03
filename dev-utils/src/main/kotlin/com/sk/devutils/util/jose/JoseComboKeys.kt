package com.sk.devutils.util.jose

import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.JWK
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.OctetKeyPair
import com.nimbusds.jose.jwk.OctetSequenceKey
import com.nimbusds.jose.jwk.RSAKey
import com.sk.cryptoutils.crypto.jose.JwkConverter
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.devutils.util.crypto.CryptoTextEncoding
import com.sk.devutils.util.crypto.KeyTextReadings
import java.util.Base64

enum class SecretFormat { AUTO, TEXT, BASE64, BASE64URL, HEX, BASE32 }

enum class JoseKeyType { OCT, RSA, EC, OKP }

class JoseKey(
    val jwks: List<JWK>,
    val secret: ByteArray?,
    val fromPem: Boolean,
    private val readings: List<ByteArray> = listOfNotNull(secret),
    private val textReading: ByteArray? = null,
    val sourceText: String? = null
) {

    fun readingsFor(kid: String?): List<ByteArray> = readings.ifEmpty { listOf(secretBytes(kid)) }

    fun variants(): List<JoseKey> =
        if (readings.size <= 1) listOf(this)
        else readings.map { JoseKey(jwks, it, fromPem, listOf(it), textReading, sourceText) }

    fun hmacCandidates(kid: String?, minimumBytes: Int): List<ByteArray> {
        val all = readingsFor(kid)
        return all.filter { it.size >= minimumBytes }.ifEmpty { listOf(all.first()) }
    }

    fun secretBytes(kid: String?, exactLength: Int?): ByteArray {
        val preferred = secretBytes(kid)
        if (exactLength == null || preferred.size == exactLength) return preferred
        return readings.firstOrNull { it.size == exactLength } ?: preferred
    }

    fun passwordBytes(kid: String?): ByteArray = textReading ?: secretBytes(kid)

    fun select(kid: String?): JWK? {
        if (jwks.isEmpty()) return null
        if (kid.isNullOrEmpty()) return jwks.first()
        jwks.firstOrNull { it.keyID == kid }?.let { return it }
        if (jwks.size == 1 && jwks.first().keyID == null) return jwks.first()
        throw JoseStageFailure(
            JoseComboFindings.STAGE_KEY,
            JoseComboFindings.text("error.kidNotFound", kid)
        )
    }

    fun typeFor(kid: String?): JoseKeyType = typeOf(secret, if (secret == null) select(kid) else null)

    fun secretBytes(kid: String?): ByteArray {
        secret?.let { return it }
        val jwk = select(kid)
        if (jwk is OctetSequenceKey) return jwk.toByteArray()
        throw JoseStageFailure(
            JoseComboFindings.STAGE_KEY,
            JoseComboFindings.text("error.keyNotSymmetric", typeFor(kid).name)
        )
    }

    companion object {
        fun typeOf(secret: ByteArray?, jwk: JWK?): JoseKeyType = when {
            secret != null -> JoseKeyType.OCT
            jwk is RSAKey -> JoseKeyType.RSA
            jwk is ECKey -> JoseKeyType.EC
            jwk is OctetKeyPair -> JoseKeyType.OKP
            else -> JoseKeyType.OCT
        }
    }
}

class JoseKeyParser(
    private val keyLoader: KeyLoader = KeyLoader(),
    private val converter: JwkConverter = JwkConverter()
) {

    fun parse(text: String, format: SecretFormat): JoseKey? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("{") -> parseJwk(trimmed)
            trimmed.contains(PEM_MARKER) || trimmed.contains(SSH2_MARKER) -> parsePem(trimmed)
            else -> unarmoredKey(trimmed) ?: secretKey(text, format)
        }
    }

    private fun unarmoredKey(text: String): JoseKey? {
        if (text.length < MIN_ASYMMETRIC_TEXT) return null
        val loaded = runCatching { keyLoader.load(KeySource.Text(text)) }.getOrNull() ?: return null
        if (loaded.requiredInteraction != null) {
            throw JoseStageFailure(JoseComboFindings.STAGE_KEY, JoseComboFindings.text("error.keyPemProtected"))
        }
        val material = loaded.material ?: return null
        if (material is com.sk.cryptoutils.crypto.spi.KeyMaterial.Symmetric || material is com.sk.cryptoutils.crypto.spi.KeyMaterial.Password) return null
        return runCatching { JoseKey(listOf(converter.toJwk(material)), null, true) }.getOrNull()
    }

    private fun secretKey(text: String, format: SecretFormat): JoseKey {
        val chosen = if (format == SecretFormat.AUTO) null else runCatching { decodeSecret(text, format) }.getOrNull()
        val readings = (listOfNotNull(chosen) + autoReadings(text)).distinctBy { it.toList() }
        if (readings.isEmpty()) decodeSecret(text, format)
        return JoseKey(emptyList(), readings.first(), false, readings, decodeSecret(text, SecretFormat.TEXT), text)
    }

    private fun autoReadings(text: String): List<ByteArray> = KeyTextReadings.of(text).map { it.bytes }

    fun formatHint(key: JoseKey, fits: (Int) -> Boolean): String {
        val text = key.sourceText ?: return ""
        val match = KeyTextReadings.of(text).firstOrNull { fits(it.bytes.size) } ?: return ""
        return " " + JoseComboFindings.text("error.secretFormatHint", match.bytes.size, label(formatOf(match.encoding)))
    }

    private fun formatOf(encoding: CryptoTextEncoding): SecretFormat = when (encoding) {
        CryptoTextEncoding.HEX -> SecretFormat.HEX
        CryptoTextEncoding.BASE64 -> SecretFormat.BASE64
        CryptoTextEncoding.BASE64URL -> SecretFormat.BASE64URL
        CryptoTextEncoding.BASE32 -> SecretFormat.BASE32
        else -> SecretFormat.TEXT
    }

    private fun label(format: SecretFormat): String = JoseComboFindings.text("option.keyFormat.value.${format.name}")

    private fun parseJwk(text: String): JoseKey {
        try {
            val keys = if (SET_MARKER.containsMatchIn(text)) JWKSet.parse(text).keys else listOf(JWK.parse(text))
            if (keys.isEmpty()) throw IllegalArgumentException("empty")
            return JoseKey(keys, null, false)
        } catch (failure: Exception) {
            throw JoseStageFailure(
                JoseComboFindings.STAGE_KEY,
                JoseComboFindings.text("error.keyJwkInvalid", reasonOf(failure)),
                cause = failure
            )
        }
    }

    private fun parsePem(text: String): JoseKey {
        val loaded = keyLoader.load(KeySource.Text(text))
        val material = loaded.material
        if (material == null) {
            val reason = if (loaded.requiredInteraction != null) {
                JoseComboFindings.text("error.keyPemProtected")
            } else {
                loaded.attemptsOnFailure.firstOrNull()?.reason ?: JoseComboFindings.text("error.keyUnreadable")
            }
            throw JoseStageFailure(JoseComboFindings.STAGE_KEY, JoseComboFindings.text("error.keyPemInvalid", reason))
        }
        try {
            return JoseKey(listOf(converter.toJwk(material)), null, true)
        } catch (failure: Exception) {
            throw JoseStageFailure(
                JoseComboFindings.STAGE_KEY,
                JoseComboFindings.text("error.keyPemInvalid", reasonOf(failure)),
                cause = failure
            )
        }
    }

    private fun decodeSecret(text: String, format: SecretFormat): ByteArray {
        try {
            return when (format) {
                SecretFormat.TEXT, SecretFormat.AUTO -> text.trimEnd('\r', '\n').toByteArray(Charsets.UTF_8)
                SecretFormat.BASE64 -> Base64.getMimeDecoder().decode(text.trim())
                SecretFormat.BASE64URL -> Base64.getUrlDecoder().decode(text.trim().filterNot { it.isWhitespace() })
                SecretFormat.HEX -> hexBytes(text)
                SecretFormat.BASE32 -> requireNotNull(CryptoTextEncoding.BASE32.decode(text.trim(), Charsets.UTF_8))
            }
        } catch (failure: RuntimeException) {
            throw JoseStageFailure(
                JoseComboFindings.STAGE_KEY,
                JoseComboFindings.text("error.secretFormat", format.name),
                cause = failure
            )
        }
    }

    private fun hexBytes(text: String): ByteArray {
        val digits = text.filterNot { it.isWhitespace() }.removePrefix("0x")
        require(digits.length % 2 == 0 && digits.all { Character.digit(it, HEX_RADIX) >= 0 })
        return ByteArray(digits.length / 2) {
            ((Character.digit(digits[it * 2], HEX_RADIX) shl 4) or Character.digit(digits[it * 2 + 1], HEX_RADIX)).toByte()
        }
    }

    private fun reasonOf(failure: Exception): String = failure.message ?: failure.javaClass.simpleName

    companion object {
        private const val PEM_MARKER = "-----BEGIN"
        private const val SSH2_MARKER = "---- BEGIN SSH2"
        private const val MIN_ASYMMETRIC_TEXT = 40
        private const val HEX_RADIX = 16
        private val SET_MARKER = Regex("\"keys\"\\s*:")
    }
}
