package com.sk.devutils.util.crypto
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
class CryptoAutoInputEncodingTest {
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 2)
    private val utilities = CryptoUtilityCatalog.utilities(registry, engine).associateBy { it.tool.category }
    private val symmetric = utilities.getValue(OperationCategory.SYMMETRIC_CIPHER)
    private val asymmetric = utilities.getValue(OperationCategory.ASYMMETRIC_CIPHER)
    @AfterTest
    fun closeEngine() = engine.close()
    @Test
    fun `input encoding defaults to automatic for every crypto tool with an input`() {
        utilities.values.forEach { utility ->
            val option = utility.descriptor.options.firstOrNull { it.key == CryptoOptionKeys.INPUT_ENCODING } ?: return@forEach
            val choice = assertIs<UtilityOption.Choice>(option)
            assertEquals(CryptoTextEncoding.AUTO.name, choice.default, utility.descriptor.id)
            assertEquals(CryptoTextEncoding.names, choice.values, utility.descriptor.id)
        }
    }
    @Test
    fun `one set of symmetric options encrypts and decrypts`() {
        val options = mapOf(
            CryptoOptionKeys.ALGORITHM to "AES/GCM",
            CryptoOptionKeys.KEY to "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff",
            CryptoOptionKeys.KEY_ENCODING to "AUTO"
        )
        val encrypted = text(symmetric.run(request(PLAINTEXT, options + forward())).output)
        Base64.getDecoder().decode(encrypted)
        assertEquals(PLAINTEXT, text(symmetric.run(request(encrypted, options + reverse())).output))
        val hex = Base64.getDecoder().decode(encrypted).joinToString("") { "%02x".format(it) }
        assertEquals(PLAINTEXT, text(symmetric.run(request(hex, options + reverse())).output))
        val urlSafe = Base64.getUrlEncoder().withoutPadding().encodeToString(Base64.getDecoder().decode(encrypted))
        assertEquals(PLAINTEXT, text(symmetric.run(request(urlSafe, options + reverse())).output))
    }
    @Test
    fun `binary ciphertext from a file is used as raw bytes`() {
        val options = mapOf(
            CryptoOptionKeys.ALGORITHM to "AES/GCM",
            CryptoOptionKeys.KEY to "00112233445566778899aabbccddeeff",
            CryptoOptionKeys.KEY_ENCODING to "HEX",
            CryptoOptionKeys.OUTPUT_ENCODING to "RAW"
        )
        val ciphertext = symmetric.run(request(PLAINTEXT, options + forward())).output
        val decrypted = symmetric.run(UtilityRequest(ciphertext, null, options + reverse(), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED))
        assertEquals(PLAINTEXT, text(decrypted.output))
    }
    @Test
    fun `a key pair lets one set of asymmetric options encrypt and decrypt`() {
        val pair = requireNotNull(KeyGenerator().generate(RsaKeySpec(2048)).keyPair)
        val pem = pem("PRIVATE KEY", pair.private.encoded) + "\n" + pem("PUBLIC KEY", pair.public.encoded)
        val options = mapOf(CryptoOptionKeys.ALGORITHM to "RSA-OAEP", CryptoOptionKeys.KEY to pem)
        val encrypted = text(asymmetric.run(request(PLAINTEXT, options + forward())).output)
        assertEquals(PLAINTEXT, text(asymmetric.run(request(encrypted, options + reverse())).output))
    }
    @Test
    fun `automatic detection only decodes reverse cipher input`() {
        val base64 = "SGVsbG8sIHdvcmxkIQ=="
        val tool = symmetric.tool
        assertEquals(CryptoTextEncoding.RAW, CryptoInputDetection.detect(tool, OperationDirection.FORWARD, base64.toByteArray(), Charsets.UTF_8))
        assertEquals(CryptoTextEncoding.BASE64, CryptoInputDetection.detect(tool, OperationDirection.REVERSE, base64.toByteArray(), Charsets.UTF_8))
        assertEquals(CryptoTextEncoding.HEX, CryptoInputDetection.detect(tool, OperationDirection.REVERSE, "0a1b2c3d".toByteArray(), Charsets.UTF_8))
        assertEquals(CryptoTextEncoding.BASE64URL, CryptoInputDetection.detect(tool, OperationDirection.REVERSE, "SGVs-bG8_".toByteArray(), Charsets.UTF_8))
        assertEquals(CryptoTextEncoding.RAW, CryptoInputDetection.detect(tool, OperationDirection.REVERSE, "not base64!".toByteArray(), Charsets.UTF_8))
        assertEquals(CryptoTextEncoding.RAW, CryptoInputDetection.detect(tool, OperationDirection.REVERSE, ByteArray(0), Charsets.UTF_8))
        val signature = utilities.getValue(OperationCategory.SIGNATURE).tool
        assertEquals(CryptoTextEncoding.RAW, CryptoInputDetection.detect(signature, OperationDirection.REVERSE, base64.toByteArray(), Charsets.UTF_8))
    }
    private fun pem(label: String, der: ByteArray): String =
        "-----BEGIN $label-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) + "\n-----END $label-----\n"
    private fun forward() = mapOf(CryptoOptionKeys.DIRECTION to OperationDirection.FORWARD.name)
    private fun reverse() = mapOf(CryptoOptionKeys.DIRECTION to OperationDirection.REVERSE.name)
    private fun request(input: String, options: Map<String, String>) =
        UtilityRequest(input.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
    private fun text(bytes: ByteArray) = String(bytes, Charsets.UTF_8)
    private companion object {
        const val PLAINTEXT = "Decrypt me with the same preset"
    }
}
