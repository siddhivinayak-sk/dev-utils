package com.sk.cryptoutils.crypto.symmetric

import com.sk.cryptoutils.crypto.kdf.KdfOperationProvider
import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeneratedParametersTest {

    private val symmetric = SymmetricOperationProvider()
    private val kdf = KdfOperationProvider()
    private val key = KeyMaterial.Symmetric(SecretMaterial(ByteArray(32) { it.toByte() }, KeyFormat.RAW_HEX), 256)
    private val plaintext = "hello".toByteArray()

    @Test
    fun emptyGcmNonceIsGeneratedReportedAndPrepended() {
        val encrypted = encrypt("AES/GCM", ParameterValues.EMPTY, key)
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome)
        val iv = encrypted.details.getValue("iv")
        assertEquals(24, iv.length)
        assertEquals("iv", encrypted.details["generated"])
        assertEquals("IV || ciphertext || tag", encrypted.details["layout"])
        assertEquals(iv, hex(encrypted.output.copyOfRange(0, 12)))
        assertTrue(encrypted.warnings.isEmpty())
        val decrypted = run("AES/GCM", OperationDirection.REVERSE, ParameterValues.EMPTY, key, encrypted.output)
        assertContentEquals(plaintext, decrypted.output)
        val second = encrypt("AES/GCM", ParameterValues.EMPTY, key)
        assertNotEquals(iv, second.details["iv"])
    }

    @Test
    fun separateLayoutReportsTheGeneratedIvForDecryption() {
        val separate = ParameterValues(mapOf("outputLayout" to ParameterValue.Choice("separate")))
        val encrypted = encrypt("AES/CBC", separate, key)
        val iv = encrypted.details.getValue("iv")
        assertEquals("iv", encrypted.details["generated"])
        assertTrue(encrypted.details.getValue("layout").startsWith("ciphertext; the IV is shown in Details"))
        assertEquals(16, encrypted.output.size)
        val withIv = ParameterValues(separate.values + ("iv" to bytes(unhex(iv))))
        val decrypted = run("AES/CBC", OperationDirection.REVERSE, withIv, key, encrypted.output)
        assertContentEquals(plaintext, decrypted.output)
    }

    @Test
    fun suppliedNonceIsUsedAndWarnsAboutReuse() {
        val nonce = ByteArray(12) { 9 }
        val encrypted = encrypt("ChaCha20-Poly1305", ParameterValues(mapOf("iv" to bytes(nonce))), key)
        assertEquals(Outcome.SUCCEEDED, encrypted.outcome)
        assertNull(encrypted.details["generated"])
        assertEquals(hex(nonce), encrypted.details["iv"])
        assertContentEquals(nonce, encrypted.output.copyOfRange(0, 12))
        assertTrue(encrypted.warnings.any { it.contains("nonce reuse") })
    }

    @Test
    fun passwordEncryptionGeneratesSaltAndIv() {
        val password = KeyMaterial.Password(SecretMaterial("correct horse".toByteArray(), KeyFormat.RAW_BASE64))
        val parameters = ParameterValues(mapOf("pbeIterations" to ParameterValue.Integer(1000)))
        val encrypted = encrypt("AES/GCM", parameters, password)
        val salt = encrypted.details.getValue("salt")
        assertEquals(32, salt.length)
        assertEquals("salt, iv", encrypted.details["generated"])
        assertEquals("salt || IV || ciphertext || tag", encrypted.details["layout"])
        assertEquals(salt, hex(encrypted.output.copyOfRange(0, 16)))
        val decrypted = run("AES/GCM", OperationDirection.REVERSE, parameters, password, encrypted.output)
        assertContentEquals(plaintext, decrypted.output)
    }

    @Test
    fun emptyPbkdf2SaltIsGeneratedAndReproducesTheKey() {
        val parameters = ParameterValues(mapOf("iterations" to ParameterValue.Integer(1000)))
        val derived = derive("PBKDF2-HMAC-SHA256", parameters)
        assertEquals(Outcome.SUCCEEDED, derived.outcome)
        val salt = derived.details.getValue("salt")
        assertEquals(32, salt.length)
        assertEquals("salt", derived.details["generated"])
        assertTrue(derived.details.getValue("layout").contains("salt is shown in Details"))
        assertNotEquals(salt, derive("PBKDF2-HMAC-SHA256", parameters).details["salt"])
        val again = derive("PBKDF2-HMAC-SHA256", ParameterValues(parameters.values + ("salt" to bytes(unhex(salt)))))
        assertContentEquals(derived.output, again.output)
        assertNull(again.details["generated"])
    }

    @Test
    fun hkdfKeepsTheOptionalSaltEmpty() {
        val first = derive("HKDF-SHA256", ParameterValues.EMPTY)
        val second = derive("HKDF-SHA256", ParameterValues.EMPTY)
        assertContentEquals(first.output, second.output)
        assertFalse(first.details.containsKey("salt"))
        assertFalse(first.details.containsKey("generated"))
    }

    private fun encrypt(algorithmId: String, parameters: ParameterValues, material: KeyMaterial): OperationResult =
        run(algorithmId, OperationDirection.FORWARD, parameters, material, plaintext)

    private fun run(
        algorithmId: String,
        direction: OperationDirection,
        parameters: ParameterValues,
        material: KeyMaterial,
        input: ByteArray
    ): OperationResult {
        val result = symmetric.execute(OperationRequest(algorithmId, direction, parameters, material, input))
        assertEquals(Outcome.SUCCEEDED, result.outcome, result.details.toString())
        return result
    }

    private fun derive(algorithmId: String, parameters: ParameterValues): OperationResult =
        kdf.execute(OperationRequest(algorithmId, OperationDirection.FORWARD, parameters, null, "secret".toByteArray()))

    private fun bytes(value: ByteArray) = ParameterValue.Bytes(value, DataEncoding.HEX)

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun unhex(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
