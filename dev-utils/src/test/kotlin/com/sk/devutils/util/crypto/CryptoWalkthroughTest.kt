package com.sk.devutils.util.crypto

import com.nimbusds.jose.jwk.Curve
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.JWK
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.key.KeyLoadHints
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.key.KeyOptionFileReader
import com.sk.devutils.ui.tab.OptionFileContent
import com.sk.devutils.ui.tab.UtilityTabSettings
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.crypto.KeyGeneratorTool.KeyType
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.HexFormat
import java.nio.file.Files
import java.nio.file.Path
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.junit.jupiter.api.io.TempDir

class CryptoWalkthroughTest {
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 2)
    private val tools = CryptoUtilityCatalog.utilities(registry, engine).associateBy { it.descriptor.id }
    private val keyGenerator = KeyGeneratorTool()
    private val executor = UtilityExecutor(workerCount = 1)

    @AfterTest
    fun closeExecutor() {
        executor.close()
    }

    @Test
    fun aesGcmEncryptsWithAGeneratedKeyAndAnEmptyIvThenDecrypts() {
        val key = generate(KeyType.AES_256).single()
        val symmetric = tool("crypto.symmetric")
        val options = mapOf(CryptoOptionKeys.ALGORITHM to "AES/GCM", CryptoOptionKeys.KEY to key)
        val encrypted = run(symmetric, MESSAGE, options)
        assertEquals("iv", encrypted.details["generated"])
        val iv = encrypted.details.getValue("iv")
        assertEquals(GCM_IV_BYTES * 2, iv.length)
        assertEquals("IV || ciphertext || tag", encrypted.details["layout"])
        assertNull(encrypted.verdict)
        val ciphertext = text(encrypted)
        val bytes = Base64.getDecoder().decode(ciphertext)
        assertEquals(GCM_IV_BYTES + MESSAGE.length + GCM_TAG_BYTES, bytes.size)
        assertEquals(iv.lowercase(), HexFormat.of().formatHex(bytes.copyOf(GCM_IV_BYTES)))
        assertEquals(MESSAGE, jcaDecrypt(HexFormat.of().parseHex(key.trim()), bytes))
        val decrypt = options + mapOf(CryptoOptionKeys.DIRECTION to "REVERSE", CryptoOptionKeys.INPUT_ENCODING to "BASE64")
        assertEquals(MESSAGE, text(run(symmetric, ciphertext, decrypt)))
    }

    @Test
    fun rsaPemKeysSignAndVerifyAndTamperedInputIsInvalidWithoutAnErrorNotice() {
        val (privateKey, publicKey) = generate(KeyType.RSA_3072, KeyGeneratorTool.AsymmetricFormat.PEM.name)
        assertTrue(privateKey.startsWith("-----BEGIN PRIVATE KEY-----"), privateKey)
        assertTrue(publicKey.startsWith("-----BEGIN PUBLIC KEY-----"), publicKey)
        val signature = tool("crypto.signature")
        val signed = run(signature, MESSAGE, mapOf(CryptoOptionKeys.ALGORITHM to RSA_ALGORITHM, CryptoOptionKeys.KEY to privateKey))
        val value = text(signed)
        assertEquals(RSA_3072_SIGNATURE_BYTES, Base64.getDecoder().decode(value).size)
        assertNull(signed.verdict)
        val verify = mapOf(
            CryptoOptionKeys.ALGORITHM to RSA_ALGORITHM,
            CryptoOptionKeys.DIRECTION to "REVERSE",
            CryptoOptionKeys.KEY to publicKey,
            CryptoOptionKeys.EXPECTED_VALUE to value
        )
        val valid = run(signature, MESSAGE, verify)
        assertEquals(Verdict.VALID, valid.verdict)
        assertEquals("true", valid.details[CryptoResultMapper.DETAIL_VERIFIED])
        val tampered = run(signature, TAMPERED, verify)
        assertEquals(false, tampered.verdict?.valid)
        assertEquals("false", tampered.details[CryptoResultMapper.DETAIL_VERIFIED])
        assertTabShowsInvalidBannerWithoutNotice(signature, TAMPERED, verify)
    }

    @Test
    fun hmacSha256GeneratesAndVerifiesAgainstAnExpectedValue() {
        val key = generate(KeyType.HMAC_SHA256).single()
        val mac = tool("crypto.mac")
        val generated = run(mac, MESSAGE, mapOf(CryptoOptionKeys.KEY to key))
        val value = text(generated)
        assertEquals("HmacSHA256", generated.details[CryptoResultMapper.DETAIL_ALGORITHM_ID])
        assertEquals(jcaHmac(HexFormat.of().parseHex(key.trim()), MESSAGE), value)
        assertNull(generated.verdict)
        val verify = mapOf(
            CryptoOptionKeys.KEY to key,
            CryptoOptionKeys.DIRECTION to "REVERSE",
            CryptoOptionKeys.EXPECTED_VALUE to value
        )
        val valid = run(mac, MESSAGE, verify)
        assertEquals(Verdict.VALID, valid.verdict)
        assertEquals("true", valid.details[CryptoResultMapper.DETAIL_VERIFIED])
        val mismatch = run(mac, TAMPERED, verify)
        assertEquals(false, mismatch.verdict?.valid)
        assertEquals("false", mismatch.details[CryptoResultMapper.DETAIL_VERIFIED])
    }

    @Test
    fun ed25519JwkKeysSignAndVerifyAJws() {
        val (privateJwk, publicJwk) = generate(KeyType.ED25519, KeyGeneratorTool.AsymmetricFormat.JWK.name)
        assertTrue(JWK.parse(privateJwk).isPrivate)
        assertFalse(JWK.parse(publicJwk).isPrivate)
        val jws = tool("crypto.jws")
        val signed = run(jws, MESSAGE, mapOf(CryptoOptionKeys.ALGORITHM to "EdDSA", CryptoOptionKeys.KEY to privateJwk))
        val token = text(signed).trim()
        val segments = token.split('.')
        assertEquals(3, segments.size, token)
        assertTrue("\"alg\":\"EdDSA\"" in String(Base64.getUrlDecoder().decode(segments[0]), Charsets.UTF_8))
        assertEquals(MESSAGE, String(Base64.getUrlDecoder().decode(segments[1]), Charsets.UTF_8))
        val verify = mapOf(
            CryptoOptionKeys.ALGORITHM to "EdDSA",
            CryptoOptionKeys.DIRECTION to "REVERSE",
            CryptoOptionKeys.KEY to publicJwk
        )
        val verified = run(jws, token, verify)
        assertEquals(Verdict.VALID, verified.verdict)
        assertEquals(MESSAGE, text(verified))
        val tamperedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(TAMPERED.toByteArray(Charsets.UTF_8))
        val tampered = run(jws, listOf(segments[0], tamperedPayload, segments[2]).joinToString("."), verify)
        assertEquals(false, tampered.verdict?.valid)
    }

    @Test
    fun ecP256PemPublicKeyConvertsToJwkAndBack() {
        val publicPem = generate(KeyType.EC_P256, KeyGeneratorTool.AsymmetricFormat.PEM.name)[1]
        val jwk = tool("crypto.jwk")
        val converted = run(jwk, "", mapOf(CryptoOptionKeys.ALGORITHM to JWK_CONVERT, CryptoOptionKeys.KEY to publicPem))
        val ecKey = assertIs<ECKey>(JWK.parse(text(converted)))
        assertEquals(Curve.P_256, ecKey.curve)
        assertNotNull(ecKey.x)
        assertNotNull(ecKey.y)
        assertFalse(ecKey.isPrivate)
        assertEquals(publicKeyOf(publicPem).w, ecKey.toECPublicKey().w)
        val back = run(
            jwk,
            "",
            mapOf(
                CryptoOptionKeys.ALGORITHM to JWK_CONVERT,
                CryptoOptionKeys.KEY to text(converted),
                CryptoOptionKeys.parameterKey("targetFormat") to "PEM"
            )
        )
        assertEquals(normalized(publicPem), normalized(text(back)))
    }

    @Test
    fun keyConversionSupportsSeparateWhitespaceOutputPassword() {
        val privateKey = generate(KeyType.ED25519, KeyGeneratorTool.AsymmetricFormat.PEM.name)[0]
        val jwk = tool("crypto.jwk")
        val encrypted = run(jwk, "", mapOf(
            CryptoOptionKeys.ALGORITHM to JWK_CONVERT,
            CryptoOptionKeys.KEY to privateKey,
            CryptoOptionKeys.parameterKey("targetFormat") to "PEM",
            CryptoOptionKeys.parameterKey("outputPassword") to "   "
        ))
        assertTrue(text(encrypted).contains("BEGIN ENCRYPTED PRIVATE KEY"))
        val loader = KeyLoader()
        assertTrue(loader.load(KeySource.Text(text(encrypted)), KeyLoadHints(password = "   ".toCharArray())).succeeded)
        val decrypted = run(jwk, "", mapOf(
            CryptoOptionKeys.ALGORITHM to JWK_CONVERT,
            CryptoOptionKeys.KEY to text(encrypted),
            CryptoOptionKeys.KEY_PASSWORD to "   ",
            CryptoOptionKeys.parameterKey("targetFormat") to "PEM"
        ))
        assertTrue(text(decrypted).contains("BEGIN PRIVATE KEY"))
    }

    @Test
    fun ecPrivateKeyConvertsBetweenPkcs8AndTraditionalPem() {
        val privateKey = generate(KeyType.EC_P256, KeyGeneratorTool.AsymmetricFormat.PEM.name)[0]
        val jwk = tool("crypto.jwk")
        val traditional = run(jwk, "", mapOf(
            CryptoOptionKeys.ALGORITHM to JWK_CONVERT,
            CryptoOptionKeys.KEY to privateKey,
            CryptoOptionKeys.parameterKey("targetFormat") to "PEM",
            CryptoOptionKeys.parameterKey("privateFormat") to "SEC1"
        ))
        assertTrue(text(traditional).contains("BEGIN EC PRIVATE KEY"))
        val standard = run(jwk, "", mapOf(
            CryptoOptionKeys.ALGORITHM to JWK_CONVERT,
            CryptoOptionKeys.KEY to text(traditional),
            CryptoOptionKeys.parameterKey("targetFormat") to "PEM"
        ))
        assertTrue(text(standard).contains("BEGIN PRIVATE KEY"))
        val loader = KeyLoader()
        val original = loader.load(KeySource.Text(privateKey))
        val restored = loader.load(KeySource.Text(text(standard)))
        assertTrue(original.succeeded)
        assertTrue(restored.succeeded)
        assertEquals(original.description!!.publicFingerprintSha256, restored.description!!.publicFingerprintSha256)
    }

    @Test
    fun rsaConsistencyCheckRunsThroughTheExistingKeyUtility() {
        val privateKey = generate(KeyType.RSA_3072, KeyGeneratorTool.AsymmetricFormat.PEM.name)[0]
        val result = run(tool("crypto.jwk"), "", mapOf(
            CryptoOptionKeys.ALGORITHM to "rsa-key-check",
            CryptoOptionKeys.KEY to privateKey
        ))
        assertTrue(text(result).contains("checks passed"))
        assertTrue(result.warnings.any { it.contains("do not prove") })
        assertEquals("3072", result.details["keyBits"])
    }

    @Test
    fun ecConsistencyCheckRunsThroughTheExistingKeyUtility() {
        val privateKey = generate(KeyType.EC_P256, KeyGeneratorTool.AsymmetricFormat.PEM.name)[0]
        val result = run(tool("crypto.jwk"), "", mapOf(
            CryptoOptionKeys.ALGORITHM to "ec-key-check",
            CryptoOptionKeys.KEY to privateKey
        ))
        assertTrue(text(result).contains("checks passed"))
        assertEquals("P-256", result.details["curve"])
        assertEquals("true", result.details["publicChecked"])
    }

    @Test
    fun dsaConsistencyCheckRunsThroughTheExistingKeyUtility() {
        val privateKey = generate(KeyType.DSA_2048, KeyGeneratorTool.AsymmetricFormat.PEM.name)[0]
        val result = run(tool("crypto.jwk"), "", mapOf(
            CryptoOptionKeys.ALGORITHM to "dsa-key-check",
            CryptoOptionKeys.KEY to privateKey
        ))
        assertTrue(text(result).contains("checks passed"))
        assertEquals("true", result.details["publicChecked"])
        assertTrue(result.warnings.any { it.contains("legacy") })
    }

    @Test
    fun traditionalDsaPrivateKeyExportRunsThroughTheExistingKeyUtility() {
        val privateKey = generate(KeyType.DSA_2048, KeyGeneratorTool.AsymmetricFormat.PEM.name)[0]
        val result = run(tool("crypto.jwk"), "", mapOf(
            CryptoOptionKeys.ALGORITHM to "jwk-convert",
            CryptoOptionKeys.KEY to privateKey,
            CryptoOptionKeys.parameterKey("targetFormat") to "PEM",
            CryptoOptionKeys.parameterKey("privateFormat") to "DSA_TRADITIONAL"
        ))
        assertTrue(text(result).contains("-----BEGIN DSA PRIVATE KEY-----"))
        assertTrue(result.warnings.any { it.contains("unencrypted") })
    }

    @Test
    fun traditionalDsaExportRejectsMismatchedOuterPublicKeyFromBinaryFile(@TempDir directory: Path) {
        val first = generate(KeyType.DSA_2048, KeyGeneratorTool.AsymmetricFormat.PEM.name)[0]
        val pair = assertIs<KeyMaterial.Pair>(KeyLoader().load(KeySource.Text(first)).material)
        val info = PrivateKeyInfo.getInstance(pair.privateKey.bytes)
        val y = ASN1Integer.getInstance(SubjectPublicKeyInfo.getInstance(pair.publicKey.encoded).parsePublicKey()).value
        val malformed = PrivateKeyInfo(info.privateKeyAlgorithm, info.parsePrivateKey(), null, ASN1Integer(y.add(java.math.BigInteger.ONE)).encoded).encoded
        val file = Files.write(directory.resolve("inconsistent-dsa.der"), malformed)
        val text = assertIs<OptionFileContent.Loaded>(KeyOptionFileReader().read(file)).text
        val request = UtilityRequest(ByteArray(0), null, mapOf(
            CryptoOptionKeys.ALGORITHM to "jwk-convert", CryptoOptionKeys.KEY to text,
            CryptoOptionKeys.parameterKey("targetFormat") to "PEM",
            CryptoOptionKeys.parameterKey("privateFormat") to "DSA_TRADITIONAL"
        ), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
        assertTrue(executor.run(tool("crypto.jwk"), request) !is UtilityOutcome.Succeeded)
    }

    @Test
    fun ecConsistencyRejectsMismatchedOuterPointFromBinaryKeyFile(@TempDir directory: Path) {
        val first = generate(KeyType.EC_P256, KeyGeneratorTool.AsymmetricFormat.PEM.name)[0]
        val second = generate(KeyType.EC_P256, KeyGeneratorTool.AsymmetricFormat.PEM.name)[1]
        val pair = assertIs<KeyMaterial.Pair>(KeyLoader().load(KeySource.Text(first)).material)
        val other = assertIs<KeyMaterial.PublicOnly>(KeyLoader().load(KeySource.Text(second)).material)
        val info = PrivateKeyInfo.getInstance(pair.privateKey.bytes)
        val point = SubjectPublicKeyInfo.getInstance(other.publicKey.encoded).publicKeyData.octets
        val malformed = PrivateKeyInfo(info.privateKeyAlgorithm, info.parsePrivateKey(), null, point).encoded
        val file = Files.write(directory.resolve("inconsistent.der"), malformed)
        val text = assertIs<OptionFileContent.Loaded>(KeyOptionFileReader().read(file)).text
        val request = UtilityRequest(ByteArray(0), null, mapOf(
            CryptoOptionKeys.ALGORITHM to "ec-key-check", CryptoOptionKeys.KEY to text
        ), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
        val outcome = executor.run(tool("crypto.jwk"), request)
        assertTrue(outcome !is UtilityOutcome.Succeeded, outcome.toString())
    }

    private fun generate(type: KeyType, format: String? = null): List<String> {
        val formatKey = if (type.symmetric) KeyGeneratorTool.OPTION_SYMMETRIC_FORMAT else KeyGeneratorTool.OPTION_FORMAT
        val options = buildMap {
            put(KeyGeneratorTool.OPTION_KEY_TYPE, type.name)
            format?.let { put(formatKey, it) }
        }
        val output = text(run(keyGenerator, "", options)).trimEnd()
        return output.split(KeyGeneratorTool.BLOCK_SEPARATOR).map { it.trim() + "\n" }
    }

    private fun run(utility: Utility, input: String, options: Map<String, String>): UtilityResult {
        val request = UtilityRequest(
            input.toByteArray(Charsets.UTF_8),
            null,
            options,
            Charsets.UTF_8,
            CancellationToken.NEVER,
            ProgressSink.IGNORED
        )
        val outcome = executor.run(utility, request)
        return assertIs<UtilityOutcome.Succeeded>(outcome, "${utility.descriptor.id} $outcome").result
    }

    private fun assertTabShowsInvalidBannerWithoutNotice(utility: Utility, input: String, options: Map<String, String>) {
        val tab = UtilityTab(1, utility, utility.descriptor.displayName, input, options, "UTF-8", LineEnding.LF)
        lateinit var view: UtilityTabView
        onEdt {
            view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
            assertTrue(view.run())
        }
        awaitIdle { !view.running }
        onEdt {
            assertTrue(view.verdictBanner.isVisible)
            assertEquals(false, view.verdictBanner.verdict?.valid)
            assertTrue(view.verdictBanner.text.startsWith("Invalid"), view.verdictBanner.text)
            assertNull(view.noticePanel.notice)
            assertFalse(view.noticePanel.isVisible)
            view.close()
        }
    }

    private fun tool(id: String): Utility = tools.getValue(id)

    private fun text(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    private fun normalized(pem: String): String = pem.replace("\r\n", "\n").trim()

    private fun publicKeyOf(pem: String): ECPublicKey {
        val body = pem.lines().filterNot { it.startsWith("-----") }.joinToString("")
        val spec = X509EncodedKeySpec(Base64.getMimeDecoder().decode(body))
        return KeyFactory.getInstance("EC").generatePublic(spec) as ECPublicKey
    }

    private fun jcaDecrypt(key: ByteArray, bytes: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BYTES * 8, bytes, 0, GCM_IV_BYTES))
        return String(cipher.doFinal(bytes, GCM_IV_BYTES, bytes.size - GCM_IV_BYTES), Charsets.UTF_8)
    }

    private fun jcaHmac(key: ByteArray, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return HexFormat.of().formatHex(mac.doFinal(message.toByteArray(Charsets.UTF_8)))
    }

    private fun awaitIdle(done: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (System.nanoTime() < deadline) {
            var finished = false
            onEdt { finished = done() }
            if (finished) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("The operation did not finish")
    }

    private fun onEdt(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }

    private companion object {
        const val MESSAGE = "hello"
        const val TAMPERED = "hello!"
        const val RSA_ALGORITHM = "SHA256withRSA"
        const val JWK_CONVERT = "jwk-convert"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BYTES = 16
        const val RSA_3072_SIGNATURE_BYTES = 384
        const val WAIT_NANOS = 30_000_000_000L
        const val POLL_MILLIS = 20L
    }
}
