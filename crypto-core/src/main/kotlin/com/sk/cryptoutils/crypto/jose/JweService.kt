package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.nimbusds.jose.CompressionAlgorithm
import com.nimbusds.jose.EncryptionMethod
import com.nimbusds.jose.JOSEException
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWEAlgorithm
import com.nimbusds.jose.JWEDecrypter
import com.nimbusds.jose.JWEEncrypter
import com.nimbusds.jose.JWEHeader
import com.nimbusds.jose.JWEObject
import com.nimbusds.jose.JWEObjectJSON
import com.nimbusds.jose.Payload
import com.nimbusds.jose.crypto.AESDecrypter
import com.nimbusds.jose.crypto.AESEncrypter
import com.nimbusds.jose.crypto.DirectDecrypter
import com.nimbusds.jose.crypto.DirectEncrypter
import com.nimbusds.jose.crypto.ECDHDecrypter
import com.nimbusds.jose.crypto.ECDHEncrypter
import com.nimbusds.jose.crypto.PasswordBasedDecrypter
import com.nimbusds.jose.crypto.PasswordBasedEncrypter
import com.nimbusds.jose.crypto.RSADecrypter
import com.nimbusds.jose.crypto.RSAEncrypter
import com.nimbusds.jose.crypto.X25519Decrypter
import com.nimbusds.jose.crypto.X25519Encrypter
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.OctetKeyPair
import com.nimbusds.jose.jwk.OctetSequenceKey
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.util.JSONObjectUtils

enum class JweSerialization { COMPACT, JSON_GENERAL, JSON_FLATTENED }

data class JweHeaderOptions(
    val keyId: String? = null,
    val type: String? = null,
    val contentType: String? = null,
    val compression: String? = null,
    val custom: Map<String, Any?> = emptyMap()
)

data class JweEncryptRequest(
    val keyManagement: String,
    val contentEncryption: String,
    val serialization: JweSerialization,
    val header: JweHeaderOptions,
    val pbes2SaltLength: Int,
    val pbes2Count: Int,
    val payload: ByteArray
)

data class JweDecryptRequest(
    val keyManagement: String,
    val contentEncryption: String,
    val maxPbes2Count: Int,
    val input: String
)

data class JweDecryptResult(val protectedHeader: String, val payload: ByteArray)

class JweAlgMismatch(
    val headerAlg: String,
    val headerEnc: String,
    val expectedAlg: String,
    val expectedEnc: String
) : Exception("JWE header does not match the selected configuration")

class JwePbes2TooHigh(val count: Int) : Exception("PBES2 iteration count $count exceeds the allowed maximum")

class JweIntegrityFailure(cause: Throwable) : Exception(cause.message, cause)

class JweService(private val converter: JwkConverter = JwkConverter()) {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    fun encrypt(key: KeyMaterial, request: JweEncryptRequest): String {
        val alg = JWEAlgorithm.parse(request.keyManagement)
        val enc = EncryptionMethod.parse(request.contentEncryption)
        val header = buildHeader(alg, enc, request)
        val encrypter = encrypterFor(alg, key, request)
        return when (request.serialization) {
            JweSerialization.COMPACT -> {
                val jwe = JWEObject(header, Payload(request.payload))
                jwe.encrypt(encrypter)
                jwe.serialize()
            }
            JweSerialization.JSON_GENERAL -> {
                val jwe = JWEObjectJSON(header, Payload(request.payload))
                jwe.encrypt(encrypter)
                jwe.serializeGeneral()
            }
            JweSerialization.JSON_FLATTENED -> {
                val jwe = JWEObjectJSON(header, Payload(request.payload))
                jwe.encrypt(encrypter)
                jwe.serializeFlattened()
            }
        }
    }

    fun headerAlgorithms(input: String): Pair<String, String> {
        val trimmed = input.trim()
        val header = if (trimmed.startsWith("{")) JWEObjectJSON.parse(trimmed).header else JWEObject.parse(trimmed).header
        return header.algorithm.name to header.encryptionMethod.name
    }

    fun decrypt(key: KeyMaterial, request: JweDecryptRequest): JweDecryptResult {
        val trimmed = request.input.trim()
        return try {
            if (trimmed.startsWith("{")) decryptJson(key, request, trimmed)
            else decryptCompact(key, request, trimmed)
        } catch (error: java.text.ParseException) {
            throw IllegalArgumentException(
                "The input is not a JWE (five dot-separated compact segments or JSON serialization): ${error.message}",
                error
            )
        }
    }

    private fun decryptCompact(key: KeyMaterial, request: JweDecryptRequest, input: String): JweDecryptResult {
        val jwe = JWEObject.parse(input)
        guardHeader(jwe.header, request)
        val decrypter = decrypterFor(jwe.header.algorithm, key, jwe.header.encryptionMethod)
        runDecrypt { jwe.decrypt(decrypter) }
        return JweDecryptResult(headerJson(jwe.header), jwe.payload.toBytes())
    }

    private fun decryptJson(key: KeyMaterial, request: JweDecryptRequest, input: String): JweDecryptResult {
        val jwe = JWEObjectJSON.parse(input)
        guardHeader(jwe.header, request)
        val decrypter = decrypterFor(jwe.header.algorithm, key, jwe.header.encryptionMethod)
        runDecrypt { jwe.decrypt(decrypter) }
        return JweDecryptResult(headerJson(jwe.header), jwe.payload.toBytes())
    }

    private fun guardHeader(header: JWEHeader, request: JweDecryptRequest) {
        val headerAlg = header.algorithm.name
        val headerEnc = header.encryptionMethod.name
        if (headerAlg != request.keyManagement || headerEnc != request.contentEncryption) {
            throw JweAlgMismatch(headerAlg, headerEnc, request.keyManagement, request.contentEncryption)
        }
        if (headerAlg.startsWith("PBES2")) {
            val count = header.getPBES2Count()
            if (count > request.maxPbes2Count) throw JwePbes2TooHigh(count)
        }
    }

    private inline fun runDecrypt(action: () -> Unit) {
        try {
            action()
        } catch (error: JOSEException) {
            if (isIntegrityFailure(error)) throw JweIntegrityFailure(error)
            throw error
        }
    }

    private fun isIntegrityFailure(error: JOSEException): Boolean {
        val message = error.message?.lowercase() ?: return false
        return message.contains("mac") ||
            message.contains("tag") ||
            message.contains("auth") ||
            message.contains("integrity")
    }

    private fun buildHeader(alg: JWEAlgorithm, enc: EncryptionMethod, request: JweEncryptRequest): JWEHeader {
        val builder = JWEHeader.Builder(alg, enc)
        request.header.keyId?.takeIf { it.isNotBlank() }?.let { builder.keyID(it) }
        request.header.type?.takeIf { it.isNotBlank() }?.let { builder.type(JOSEObjectType(it)) }
        request.header.contentType?.takeIf { it.isNotBlank() }?.let { builder.contentType(it) }
        if (request.header.compression.equals("DEF", ignoreCase = true)) {
            builder.compressionAlgorithm(CompressionAlgorithm.DEF)
        }
        if (request.header.custom.isNotEmpty()) builder.customParams(request.header.custom)
        return builder.build()
    }

    private fun encrypterFor(alg: JWEAlgorithm, key: KeyMaterial, request: JweEncryptRequest): JWEEncrypter = when {
        isRsa(alg) -> RSAEncrypter(asRsaKey(key))
        isAesKw(alg) -> AESEncrypter(sizedOctetKey(alg, null, key))
        alg == JWEAlgorithm.DIR -> DirectEncrypter(sizedOctetKey(alg, EncryptionMethod.parse(request.contentEncryption), key))
        isPbes2(alg) -> PasswordBasedEncrypter(passwordBytes(key), request.pbes2SaltLength, request.pbes2Count)
        isEcdh(alg) -> ecdhEncrypter(key)
        else -> throw IllegalArgumentException("Unsupported key management algorithm ${alg.name}")
    }

    private fun decrypterFor(alg: JWEAlgorithm, key: KeyMaterial, enc: EncryptionMethod? = null): JWEDecrypter = when {
        isRsa(alg) -> RSADecrypter(asRsaKey(key))
        isAesKw(alg) -> AESDecrypter(sizedOctetKey(alg, null, key))
        alg == JWEAlgorithm.DIR -> DirectDecrypter(sizedOctetKey(alg, enc, key))
        isPbes2(alg) -> PasswordBasedDecrypter(passwordBytes(key))
        isEcdh(alg) -> ecdhDecrypter(key)
        else -> throw IllegalArgumentException("Unsupported key management algorithm ${alg.name}")
    }

    private fun ecdhEncrypter(key: KeyMaterial): JWEEncrypter = when (val jwk = converter.toJwk(key)) {
        is ECKey -> ECDHEncrypter(jwk)
        is OctetKeyPair -> X25519Encrypter(jwk)
        else -> throw IllegalArgumentException("ECDH requires an EC or OKP key")
    }

    private fun ecdhDecrypter(key: KeyMaterial): JWEDecrypter = when (val jwk = converter.toJwk(key)) {
        is ECKey -> ECDHDecrypter(jwk)
        is OctetKeyPair -> X25519Decrypter(jwk)
        else -> throw IllegalArgumentException("ECDH requires an EC or OKP key")
    }

    private fun asRsaKey(key: KeyMaterial): RSAKey = converter.toJwk(key) as? RSAKey
        ?: throw IllegalArgumentException("RSA key management requires an RSA key")

    private fun asOctetKey(key: KeyMaterial): OctetSequenceKey = converter.toJwk(key) as? OctetSequenceKey
        ?: throw IllegalArgumentException("This algorithm requires a symmetric key")

    private fun sizedOctetKey(alg: JWEAlgorithm, enc: EncryptionMethod?, key: KeyMaterial): OctetSequenceKey {
        val octet = asOctetKey(key)
        val actualBytes = octet.toByteArray().size
        val expectedBits = when {
            alg == JWEAlgorithm.DIR -> enc?.cekBitLength()
            else -> AES_KW_KEY_BITS[alg]
        } ?: return octet
        if (actualBytes * BITS_PER_BYTE != expectedBits) {
            val target = if (alg == JWEAlgorithm.DIR && enc != null) "dir with ${enc.name}" else alg.name
            throw IllegalArgumentException(
                "$target needs a ${expectedBits / BITS_PER_BYTE}-byte ($expectedBits-bit) key, but the key is " +
                    "$actualBytes bytes (${actualBytes * BITS_PER_BYTE} bits). Pick an algorithm that matches the key size or use a different key."
            )
        }
        return octet
    }

    private fun passwordBytes(key: KeyMaterial): ByteArray = when (key) {
        is KeyMaterial.Password -> key.secret.bytes
        is KeyMaterial.Symmetric -> key.secret.bytes
        is KeyMaterial.PrivateOnly -> key.privateKey.bytes
        else -> throw IllegalArgumentException("PBES2 requires a password or symmetric key")
    }

    private fun headerJson(header: JWEHeader): String = JSONObjectUtils.toJSONString(header.toJSONObject())

    private fun isRsa(alg: JWEAlgorithm): Boolean = alg in RSA_ALGS

    private fun isAesKw(alg: JWEAlgorithm): Boolean = alg in AES_KW_ALGS

    private fun isPbes2(alg: JWEAlgorithm): Boolean = alg in PBES2_ALGS

    private fun isEcdh(alg: JWEAlgorithm): Boolean = alg in ECDH_ALGS

    companion object {
        val KEY_MANAGEMENT: List<String> = listOf(
            "RSA1_5", "RSA-OAEP", "RSA-OAEP-256", "RSA-OAEP-384", "RSA-OAEP-512",
            "A128KW", "A192KW", "A256KW",
            "A128GCMKW", "A192GCMKW", "A256GCMKW",
            "dir",
            "ECDH-ES", "ECDH-ES+A128KW", "ECDH-ES+A192KW", "ECDH-ES+A256KW",
            "PBES2-HS256+A128KW", "PBES2-HS384+A192KW", "PBES2-HS512+A256KW"
        )

        val CONTENT_ENCRYPTION: List<String> = listOf(
            "A128CBC-HS256", "A192CBC-HS384", "A256CBC-HS512",
            "A128GCM", "A192GCM", "A256GCM"
        )

        const val MAX_PBES2_COUNT: Int = 1_000_000

        private val RSA_ALGS = setOf(
            JWEAlgorithm.RSA1_5,
            JWEAlgorithm.RSA_OAEP,
            JWEAlgorithm.RSA_OAEP_256,
            JWEAlgorithm.RSA_OAEP_384,
            JWEAlgorithm.RSA_OAEP_512
        )

        private val AES_KW_ALGS = setOf(
            JWEAlgorithm.A128KW,
            JWEAlgorithm.A192KW,
            JWEAlgorithm.A256KW,
            JWEAlgorithm.A128GCMKW,
            JWEAlgorithm.A192GCMKW,
            JWEAlgorithm.A256GCMKW
        )

        private const val BITS_PER_BYTE = 8

        private val AES_KW_KEY_BITS = mapOf(
            JWEAlgorithm.A128KW to 128,
            JWEAlgorithm.A192KW to 192,
            JWEAlgorithm.A256KW to 256,
            JWEAlgorithm.A128GCMKW to 128,
            JWEAlgorithm.A192GCMKW to 192,
            JWEAlgorithm.A256GCMKW to 256
        )

        private val PBES2_ALGS = setOf(
            JWEAlgorithm.PBES2_HS256_A128KW,
            JWEAlgorithm.PBES2_HS384_A192KW,
            JWEAlgorithm.PBES2_HS512_A256KW
        )

        private val ECDH_ALGS = setOf(
            JWEAlgorithm.ECDH_ES,
            JWEAlgorithm.ECDH_ES_A128KW,
            JWEAlgorithm.ECDH_ES_A192KW,
            JWEAlgorithm.ECDH_ES_A256KW
        )
    }
}
