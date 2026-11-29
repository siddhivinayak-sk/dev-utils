package com.sk.devutils.util.crypto
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.Verdict
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
class CryptoOperationUtilityTest {
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 2)
    private val utilities = CryptoUtilityCatalog.utilities(registry, engine).associateBy { it.tool.category }
    private val hash = utilities.getValue(OperationCategory.HASH)
    private val mac = utilities.getValue(OperationCategory.MAC)
    private fun request(
        input: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)
    private fun text(bytes: ByteArray) = String(bytes, Charsets.UTF_8)
    @Test
    fun `hash round trip through the engine renders the digest as hex`() {
        val result = hash.run(request("abc"))
        assertEquals(SHA256_ABC, text(result.output))
        assertEquals(SyntaxStyle.PLAIN_HEX, result.outputSyntax)
        assertEquals("SHA-256", result.details[CryptoResultMapper.DETAIL_ALGORITHM_ID])
        assertEquals("HEX", result.details[CryptoResultMapper.DETAIL_OUTPUT_ENCODING])
    }
    @Test
    fun `hash decodes hex input and encodes base64 output`() {
        val options = mapOf(
            CryptoOptionKeys.INPUT_ENCODING to "HEX",
            CryptoOptionKeys.OUTPUT_ENCODING to "BASE64"
        )
        val result = hash.run(request("616263", options))
        assertEquals("ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=", text(result.output))
        assertEquals(SyntaxStyle.BASE64, result.outputSyntax)
    }
    @Test
    fun `extendable output length parameter is mapped from the option form`() {
        val options = mapOf(
            CryptoOptionKeys.ALGORITHM to "SHAKE256",
            CryptoOptionKeys.parameterKey("outputLength") to "16"
        )
        assertTrue(hash.validate(request("abc", options)).isEmpty())
        assertEquals(32, hash.run(request("abc", options)).output.size)
        val invalid = options + (CryptoOptionKeys.parameterKey("outputLength") to "many")
        val finding = hash.validate(request("abc", invalid)).single()
        assertEquals(CryptoOptionKeys.parameterKey("outputLength"), finding.optionKey)
    }
    @Test
    fun `hash runs through the utility executor`() {
        UtilityExecutor(workerCount = 1).use { executor ->
            val outcome = executor.run(hash, request("abc"))
            val succeeded = assertIs<UtilityOutcome.Succeeded>(outcome)
            assertEquals(SHA256_ABC, text(succeeded.result.output))
        }
    }
    @Test
    fun `unknown algorithm and invalid encodings produce findings`() {
        val unknown = hash.validate(request("abc", mapOf(CryptoOptionKeys.ALGORITHM to "NOPE"))).single()
        assertEquals(CryptoOptionKeys.ALGORITHM, unknown.optionKey)
        assertTrue("SHA-256" in unknown.allowedValues)
        val badInput = hash.validate(request("zz", mapOf(CryptoOptionKeys.INPUT_ENCODING to "HEX"))).single()
        assertNull(badInput.optionKey)
        val badEncoding = hash.validate(request("abc", mapOf(CryptoOptionKeys.OUTPUT_ENCODING to "ROT13"))).single()
        assertEquals(CryptoOptionKeys.OUTPUT_ENCODING, badEncoding.optionKey)
        assertFailsWith<IllegalArgumentException> { hash.run(request("zz", mapOf(CryptoOptionKeys.INPUT_ENCODING to "HEX"))) }
    }
    @Test
    fun `mac generates and verifies the RFC 4231 vector`() {
        val options = mapOf(CryptoOptionKeys.KEY to "Jefe", CryptoOptionKeys.KEY_ENCODING to "RAW")
        val generated = mac.run(request(RFC4231_DATA, options))
        assertEquals(RFC4231_MAC, text(generated.output))
        val verify = options + mapOf(
            CryptoOptionKeys.DIRECTION to "REVERSE",
            CryptoOptionKeys.EXPECTED_VALUE to RFC4231_MAC
        )
        assertEquals(RFC4231_MAC, text(mac.run(request(RFC4231_DATA, verify)).output))
    }
    @Test
    fun `mac verify mismatch is a successful run with an invalid verdict`() {
        val options = mapOf(
            CryptoOptionKeys.KEY to "Jefe",
            CryptoOptionKeys.KEY_ENCODING to "RAW",
            CryptoOptionKeys.DIRECTION to "REVERSE",
            CryptoOptionKeys.EXPECTED_VALUE to "00".repeat(32)
        )
        val invalid = mac.run(request(RFC4231_DATA, options))
        assertEquals(Verdict.invalid(Messages.text("crypto.verdict.reason.mac")), invalid.verdict)
        assertEquals("false", invalid.details[CryptoResultMapper.DETAIL_VERIFIED])
        assertEquals(RFC4231_MAC, text(invalid.output))
        val valid = mac.run(request(RFC4231_DATA, options + (CryptoOptionKeys.EXPECTED_VALUE to RFC4231_MAC)))
        assertEquals(Verdict.VALID, valid.verdict)
        assertEquals("true", valid.details[CryptoResultMapper.DETAIL_VERIFIED])
        UtilityExecutor(workerCount = 1).use { executor ->
            val outcome = assertIs<UtilityOutcome.Succeeded>(executor.run(mac, request(RFC4231_DATA, options)))
            assertEquals(false, outcome.result.verdict?.valid)
        }
    }
    @Test
    fun `symmetric decrypt integrity failure still surfaces as an integrity error`() {
        val symmetric = utilities.getValue(OperationCategory.SYMMETRIC_CIPHER)
        val key = "00".repeat(32)
        val options = mapOf(
            CryptoOptionKeys.ALGORITHM to "AES/GCM",
            CryptoOptionKeys.KEY to key,
            CryptoOptionKeys.KEY_ENCODING to "HEX"
        )
        val encrypted = symmetric.run(request("hello", options))
        assertEquals("iv", encrypted.details["generated"])
        assertEquals(24, encrypted.details.getValue("iv").length)
        assertEquals("IV || ciphertext || tag", encrypted.details["layout"])
        assertNull(encrypted.verdict)
        val decrypt = options + mapOf(
            CryptoOptionKeys.DIRECTION to "REVERSE",
            CryptoOptionKeys.INPUT_ENCODING to "BASE64"
        )
        assertEquals("hello", text(symmetric.run(request(text(encrypted.output), decrypt)).output))
        val tampered = Base64.getDecoder().decode(text(encrypted.output)).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        val failure = assertFailsWith<CryptoIntegrityFailure> {
            symmetric.run(request(Base64.getEncoder().encodeToString(tampered), decrypt))
        }
        assertEquals(FailureKind.INTEGRITY, RemediationCatalog.kindOf(failure))
    }
    @Test
    fun `mac without a key is rejected by validation`() {
        val finding = mac.validate(request(RFC4231_DATA)).single()
        assertEquals(CryptoOptionKeys.KEY, finding.optionKey)
    }
    @Test
    fun `cancelled request maps to a cancellation exception`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        val failure = assertFailsWith<CryptoOperationCancelled> { hash.run(request("abc", cancellation = cancelled)) }
        assertIs<InterruptedException>(failure)
    }
    @Test
    fun `provider failure maps to an operation failure`() {
        val passwordHash = utilities.getValue(OperationCategory.PASSWORD_HASH)
        val options = mapOf(
            CryptoOptionKeys.DIRECTION to "REVERSE",
            CryptoOptionKeys.EXPECTED_VALUE to "not-an-encoded-hash"
        )
        val failure = assertFailsWith<CryptoOperationFailure> { passwordHash.run(request("secret", options)) }
        assertTrue(failure.reason.isNotBlank())
        UtilityExecutor(workerCount = 1).use { executor ->
            assertIs<UtilityOutcome.Failed>(executor.run(passwordHash, request("secret", options)))
        }
    }
    @Test
    fun `random generator runs without input`() {
        val random = utilities.getValue(OperationCategory.RANDOM)
        assertEquals(InputKind.NONE, random.descriptor.inputKind)
        assertTrue(random.validate(request("")).isEmpty())
        assertTrue(random.run(request("")).output.isNotEmpty())
        val result = random.run(request(""))
        assertEquals(OutputKind.TEXT, result.outputKind)
        assertNull(result.fileExtension)
        assertNull(result.mediaType)
    }
    @Test
    fun `raw digest output is a binary result and encoded digests stay text`() {
        val raw = hash.run(request("abc", mapOf(CryptoOptionKeys.OUTPUT_ENCODING to "RAW")))
        assertEquals(OutputKind.BINARY, raw.outputKind)
        assertEquals("bin" to "application/octet-stream", raw.fileExtension to raw.mediaType)
        assertEquals(SyntaxStyle.NONE, raw.outputSyntax)
        assertEquals(32, raw.output.size)
        assertEquals(OutputKind.TEXT, hash.run(request("abc")).outputKind)
    }
    @Test
    fun `descriptor options are generated from the algorithm schema`() {
        val hashOptions = hash.descriptor.options.associateBy { it.key }
        val algorithm = assertIs<UtilityOption.Choice>(hashOptions.getValue(CryptoOptionKeys.ALGORITHM))
        assertEquals("SHA-256", algorithm.default)
        assertEquals(registry.algorithmsFor(OperationCategory.HASH).map { it.id }, algorithm.values)
        assertFalse(CryptoOptionKeys.KEY in hashOptions)
        assertTrue(CryptoOptionKeys.parameterKey("outputLength") in hashOptions)
        assertEquals(UtilityCategory.CRYPTO, hash.descriptor.category)
        assertTrue(hash.supportsStreaming())
        val macKeys = mac.descriptor.options.map { it.key }
        assertTrue(macKeys.containsAll(listOf(CryptoOptionKeys.KEY, CryptoOptionKeys.DIRECTION, CryptoOptionKeys.EXPECTED_VALUE)))
        val signatureKeys = utilities.getValue(OperationCategory.SIGNATURE).descriptor.options.map { it.key }
        assertTrue(CryptoOptionKeys.KEY_PASSWORD in signatureKeys)
    }
    @Test
    fun `unloadable asymmetric key is reported against the key option`() {
        val signature = utilities.getValue(OperationCategory.SIGNATURE)
        val findings = signature.validate(request("message", mapOf(CryptoOptionKeys.KEY to MALFORMED_PEM)))
        assertTrue(findings.any { it.optionKey == CryptoOptionKeys.KEY }, findings.toString())
    }
    private companion object {
        const val SHA256_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        const val RFC4231_DATA = "what do ya want for nothing?"
        const val RFC4231_MAC = "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
        const val MALFORMED_PEM = "-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----\n"
    }
}
