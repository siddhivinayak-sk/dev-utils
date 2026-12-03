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
import java.util.Base64

enum class SecretFormat { TEXT, BASE64, BASE64URL, HEX }

enum class JoseKeyType { OCT, RSA, EC, OKP }

class JoseKey(val jwks: List<JWK>, val secret: ByteArray?, val fromPem: Boolean) {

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
            trimmed.contains(PEM_MARKER) -> parsePem(trimmed)
            else -> JoseKey(emptyList(), decodeSecret(text, format), false)
        }
    }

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
                SecretFormat.TEXT -> text.trimEnd('\r', '\n').toByteArray(Charsets.UTF_8)
                SecretFormat.BASE64 -> Base64.getMimeDecoder().decode(text.trim())
                SecretFormat.BASE64URL -> Base64.getUrlDecoder().decode(text.trim().filterNot { it.isWhitespace() })
                SecretFormat.HEX -> hexBytes(text)
            }
        } catch (failure: IllegalArgumentException) {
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
        private const val HEX_RADIX = 16
        private val SET_MARKER = Regex("\"keys\"\\s*:")
    }
}
