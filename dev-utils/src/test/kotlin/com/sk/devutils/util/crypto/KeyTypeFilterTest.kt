package com.sk.devutils.util.crypto

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.devutils.util.crypto.KeyGeneratorTool.KeyType
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeyTypeFilterTest {
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 1)
    private val utilities = CryptoUtilityCatalog.utilities(registry, engine).associateBy { it.tool.category }

    @AfterTest
    fun close() {
        engine.close()
    }

    private fun algorithm(category: OperationCategory, id: String): AlgorithmDescriptor =
        registry.algorithmsFor(category).first { it.id == id }

    private fun types(category: OperationCategory, id: String): List<KeyType> =
        KeyTypeFilter.forAlgorithm(algorithm(category, id))

    @Test
    fun symmetricCiphersOfferKeysOfTheirFamilyAndSize() {
        assertEquals(listOf(KeyType.AES_128, KeyType.AES_256), types(OperationCategory.SYMMETRIC_CIPHER, "AES/GCM"))
        assertEquals(listOf(KeyType.CHACHA20), types(OperationCategory.SYMMETRIC_CIPHER, "ChaCha20-Poly1305"))
        assertEquals(KeyTypeFilter.ALL, types(OperationCategory.SYMMETRIC_CIPHER, "DES/CBC"))
    }

    @Test
    fun macsOfferHmacKeysWithTheMatchingDigestFirst() {
        assertEquals(listOf(KeyType.HMAC_SHA256, KeyType.HMAC_SHA512), types(OperationCategory.MAC, "HmacSHA256"))
        assertEquals(listOf(KeyType.HMAC_SHA512, KeyType.HMAC_SHA256), types(OperationCategory.MAC, "HmacSHA512"))
        assertEquals(listOf(KeyType.HMAC_SHA512), types(OperationCategory.JWS, "HS384"))
    }

    @Test
    fun asymmetricAlgorithmsOfferTheirKeyKind() {
        val rsa = listOf(KeyType.RSA_2048, KeyType.RSA_3072, KeyType.RSA_4096)
        val ec = listOf(KeyType.EC_P256, KeyType.EC_P384, KeyType.EC_P521)
        assertEquals(rsa, types(OperationCategory.SIGNATURE, "SHA256withRSA"))
        assertEquals(rsa, types(OperationCategory.ASYMMETRIC_CIPHER, "RSA-OAEP"))
        assertEquals(rsa, types(OperationCategory.JWS, "PS256"))
        assertEquals(ec, types(OperationCategory.SIGNATURE, "SHA256withECDSA"))
        assertEquals(listOf(KeyType.EC_P256), types(OperationCategory.JWS, "ES256"))
        assertEquals(listOf(KeyType.EC_P384), types(OperationCategory.JWS, "ES384"))
        assertEquals(listOf(KeyType.ED25519), types(OperationCategory.SIGNATURE, "Ed25519"))
        assertEquals(listOf(KeyType.ED25519, KeyType.ED448), types(OperationCategory.JWS, "EdDSA"))
        assertEquals(listOf(KeyType.X25519), types(OperationCategory.KEY_AGREEMENT, "X25519"))
        assertEquals(ec, types(OperationCategory.KEY_AGREEMENT, "ECDH"))
        assertEquals(listOf(KeyType.ML_KEM_768), types(OperationCategory.KEY_ENCAPSULATION, "ML-KEM-768"))
        assertEquals(listOf(KeyType.ML_DSA_65), types(OperationCategory.SIGNATURE, "ML-DSA-65"))
    }

    @Test
    fun unknownOrUnmatchedAlgorithmsOfferEveryType() {
        assertEquals(KeyTypeFilter.ALL, KeyTypeFilter.forAlgorithm(null))
        assertEquals(KeyTypeFilter.ALL, types(OperationCategory.KEY_ENCAPSULATION, "ML-KEM-512"))
        assertEquals(KeyTypeFilter.ALL, types(OperationCategory.SIGNATURE, "ML-DSA-44"))
    }

    @Test
    fun joseNamesMapToKeyTypes() {
        assertEquals(listOf(KeyType.RSA_2048, KeyType.RSA_3072, KeyType.RSA_4096), KeyTypeFilter.forJoseAlgorithm("RS256"))
        assertEquals(listOf(KeyType.EC_P521), KeyTypeFilter.forJoseAlgorithm("ES512"))
        assertEquals(listOf(KeyType.HMAC_SHA256, KeyType.HMAC_SHA512), KeyTypeFilter.forJoseAlgorithm("HS256"))
        assertEquals(listOf(KeyType.AES_256), KeyTypeFilter.forJoseAlgorithm("A256KW"))
        assertNull(KeyTypeFilter.forJoseAlgorithm("none"))
    }

    @Test
    fun cryptoToolsReportTheKeyHalfTheDirectionNeeds() {
        val signature = utilities.getValue(OperationCategory.SIGNATURE)
        val sign = signature.keyFieldContext(CryptoOptionKeys.KEY, mapOf(CryptoOptionKeys.ALGORITHM to "Ed25519"))
        assertEquals(KeyHalf.PRIVATE, sign.half)
        assertEquals(listOf(KeyType.ED25519), sign.keyTypes)
        assertEquals("Ed25519", sign.algorithmName)
        val verify = signature.keyFieldContext(
            CryptoOptionKeys.KEY,
            mapOf(CryptoOptionKeys.ALGORITHM to "Ed25519", CryptoOptionKeys.DIRECTION to OperationDirection.REVERSE.name)
        )
        assertEquals(KeyHalf.PUBLIC, verify.half)
        val asymmetric = utilities.getValue(OperationCategory.ASYMMETRIC_CIPHER)
        val encrypt = asymmetric.keyFieldContext(CryptoOptionKeys.KEY, mapOf(CryptoOptionKeys.ALGORITHM to "RSA-OAEP"))
        assertEquals(KeyHalf.PUBLIC, encrypt.half)
        val decrypt = asymmetric.keyFieldContext(
            CryptoOptionKeys.KEY,
            mapOf(CryptoOptionKeys.ALGORITHM to "RSA-OAEP", CryptoOptionKeys.DIRECTION to OperationDirection.REVERSE.name)
        )
        assertEquals(KeyHalf.PRIVATE, decrypt.half)
        val mac = utilities.getValue(OperationCategory.MAC).keyFieldContext(CryptoOptionKeys.KEY, emptyMap())
        assertEquals(KeyHalf.PRIVATE, mac.half)
        assertEquals("HmacSHA256", mac.algorithmName)
        assertEquals(KeyHalf.PUBLIC, KeyFieldContext.halfFor(OperationCategory.KEY_ENCAPSULATION, OperationDirection.FORWARD))
        assertEquals(KeyHalf.PRIVATE, KeyFieldContext.halfFor(OperationCategory.KEY_AGREEMENT, OperationDirection.FORWARD))
    }
}
