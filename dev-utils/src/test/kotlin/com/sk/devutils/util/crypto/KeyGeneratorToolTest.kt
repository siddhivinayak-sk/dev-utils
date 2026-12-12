package com.sk.devutils.util.crypto

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.DsaKeySpec
import com.sk.cryptoutils.crypto.key.KeyLoadHints
import com.sk.cryptoutils.crypto.key.KeyLoadResult
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.key.PostQuantumFamily
import com.sk.cryptoutils.crypto.key.PostQuantumKeySpec
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.key.SymmetricAlgorithm
import com.sk.cryptoutils.crypto.key.SymmetricKeySpec
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.tab.OptionLabels
import com.sk.devutils.ui.tab.OptionValidator
import com.sk.devutils.util.crypto.KeyGeneratorTool.AsymmetricFormat
import com.sk.devutils.util.crypto.KeyGeneratorTool.KeyType
import com.sk.devutils.util.crypto.KeyGeneratorTool.SymmetricFormat
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.HexFormat
import java.util.Locale
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.DSAPublicKey
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.DSAParameter
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.bouncycastle.util.io.pem.PemReader
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KeyGeneratorToolTest {
    private val tool = KeyGeneratorTool()
    private val loader = KeyLoader()

    @TempDir
    lateinit var temp: Path

    @Test
    fun descriptorIsACryptoGeneratorWithoutInput() {
        val descriptor = tool.descriptor
        assertEquals("crypto.keygen", descriptor.id)
        assertEquals(UtilityCategory.CRYPTO, descriptor.category)
        assertEquals(InputKind.NONE, descriptor.inputKind)
        val password = descriptor.options.filterIsInstance<UtilityOption.TextField>()
            .single { it.key == KeyGeneratorTool.OPTION_PRIVATE_KEY_PASSWORD }
        assertTrue(password.secret)
        assertEquals("Key Generator", Messages.text(Locale.ROOT, "utility.crypto.keygen.name"))
    }

    @Test
    fun specOfMapsEveryKeyTypeToItsGenerationSpec() {
        assertEquals(SymmetricKeySpec(SymmetricAlgorithm.AES, 128), KeyGeneratorTool.specOf("AES_128"))
        assertEquals(SymmetricKeySpec(SymmetricAlgorithm.HMAC, 512), KeyGeneratorTool.specOf("HMAC_SHA512"))
        assertEquals(RsaKeySpec(3072), KeyGeneratorTool.specOf("RSA_3072"))
        assertEquals(EcKeySpec("P-384"), KeyGeneratorTool.specOf("EC_P384"))
        assertEquals(PostQuantumKeySpec(PostQuantumFamily.ML_KEM, "ML-KEM-768"), KeyGeneratorTool.specOf("ML_KEM_768"))
        assertEquals(PostQuantumKeySpec(PostQuantumFamily.ML_DSA, "ML-DSA-65"), KeyGeneratorTool.specOf("ML_DSA_65"))
        assertEquals(DsaKeySpec(2048), KeyGeneratorTool.specOf("DSA_2048"))
        assertEquals(18, KeyType.entries.size)
        assertFailsWith<IllegalArgumentException> { KeyGeneratorTool.specOf("RSA_1024") }
    }

    @Test
    fun dsaGenerationWarnsAndRejectsUnsupportedOutputs() {
        val options = mapOf(
            KeyGeneratorTool.OPTION_KEY_TYPE to KeyType.DSA_2048.name,
            KeyGeneratorTool.OPTION_PRIVATE_KEY_PASSWORD to "test password"
        )
        val result = run(options)
        assertTrue(result.warnings.any { it.contains("legacy") })
        val blocks = text(result).trim().split(KeyGeneratorTool.BLOCK_SEPARATOR)
        assertTrue(blocks.first().startsWith("-----BEGIN ENCRYPTED PRIVATE KEY-----"))
        val loaded = loader.load(KeySource.Text(blocks.first()), KeyLoadHints(password = "test password".toCharArray()))
        assertTrue(loaded.succeeded)
        assertEquals(result.details[KeyGeneratorTool.DETAIL_PUBLIC_FINGERPRINT], loaded.description?.publicFingerprintSha256)
        val jwk = options + (KeyGeneratorTool.OPTION_FORMAT to AsymmetricFormat.JWK.name)
        assertTrue(tool.validate(request(jwk)).isNotEmpty())
        val csr = options + mapOf(
            KeyGeneratorTool.OPTION_DOCUMENT to KeyGeneratorTool.Document.CSR.name,
            KeyGeneratorTool.OPTION_SUBJECT to "CN=example.test"
        )
        assertTrue(tool.validate(request(csr)).isEmpty())
        assertEquals(KeyGeneratorTool.OPTION_DOCUMENT,
            tool.validate(request(csr + (KeyGeneratorTool.OPTION_FORMAT to AsymmetricFormat.DER_BASE64.name))).single().optionKey)
    }

    @Test
    fun dsaParameterExportMatchesTheGeneratedPublicKey() {
        val options = mapOf(
            KeyGeneratorTool.OPTION_KEY_TYPE to KeyType.DSA_2048.name,
            KeyGeneratorTool.OPTION_DSA_PARAMETERS to "true"
        )
        val result = run(options)
        val blocks = text(result).trim().split(KeyGeneratorTool.BLOCK_SEPARATOR)
        assertEquals(3, blocks.size)
        val publicInfo = PEMParser(StringReader(blocks[1])).use { it.readObject() as SubjectPublicKeyInfo }
        val publicKey = JcaPEMKeyConverter().getPublicKey(publicInfo) as DSAPublicKey
        val pem = PemReader(StringReader(blocks[2])).use { it.readPemObject() }
        assertEquals("DSA PARAMETERS", pem.type)
        val parameters = DSAParameter.getInstance(pem.content)
        assertEquals(publicKey.params.p, parameters.p)
        assertEquals(publicKey.params.q, parameters.q)
        assertEquals(publicKey.params.g, parameters.g)
        assertTrue(result.warnings.any { it.contains("private key") })
        assertEquals(KeyGeneratorTool.OPTION_DSA_PARAMETERS,
            tool.validate(request(options + (KeyGeneratorTool.OPTION_DSA_PARAMETERS to "invalid"))).single().optionKey)
    }

    @Test
    fun everySymmetricTypeGeneratesAndLoadsInEveryFormat() {
        KeyType.entries.filter { it.symmetric }.forEach { type ->
            val bits = (type.spec as SymmetricKeySpec).bitLength
            SymmetricFormat.entries.forEach { format ->
                val options = mapOf(
                    KeyGeneratorTool.OPTION_KEY_TYPE to type.name,
                    KeyGeneratorTool.OPTION_SYMMETRIC_FORMAT to format.name
                )
                val result = run(options)
                val loaded = loader.load(KeySource.Text(text(result)))
                val material = assertIs<KeyMaterial.Symmetric>(loaded.material, "$type $format")
                assertEquals(bits, material.bitLength, "$type $format")
                assertEquals(bits.toString(), result.details[KeyGeneratorTool.DETAIL_BIT_LENGTH])
                assertFalse(KeyGeneratorTool.DETAIL_PUBLIC_FINGERPRINT in result.details)
                assertNoKeyMaterialInDetails(result)
            }
        }
    }

    @Test
    fun everyAsymmetricTypeGeneratesAndLoadsInEveryAllowedFormat() {
        KeyType.entries.filterNot { it.symmetric }.forEach { type ->
            AsymmetricFormat.entries.filter { it != AsymmetricFormat.JWK || type.jwkSupported }.forEach { format ->
                val options = mapOf(KeyGeneratorTool.OPTION_KEY_TYPE to type.name, KeyGeneratorTool.OPTION_FORMAT to format.name)
                val result = run(options)
                val blocks = text(result).trim().split(KeyGeneratorTool.BLOCK_SEPARATOR)
                assertEquals(2, blocks.size, "$type $format")
                val (privateBlock, publicBlock) = blocks.map { load(it, format) }
                assertTrue(privateBlock.succeeded, "$type $format private")
                assertTrue(publicBlock.succeeded, "$type $format public")
                assertIs<KeyMaterial.PublicOnly>(publicBlock.material, "$type $format")
                val fingerprint = assertNotNull(result.details[KeyGeneratorTool.DETAIL_PUBLIC_FINGERPRINT])
                assertEquals(fingerprint, publicBlock.description?.publicFingerprintSha256, "$type $format")
                assertNoKeyMaterialInDetails(result)
            }
        }
    }

    @Test
    fun symmetricKeySizesMatchTheTypeInHexAndBase64() {
        val expected = mapOf(
            KeyType.AES_128 to 128,
            KeyType.AES_256 to 256,
            KeyType.CHACHA20 to 256,
            KeyType.HMAC_SHA256 to 256,
            KeyType.HMAC_SHA512 to 512
        )
        assertEquals(KeyType.entries.filter { it.symmetric }.toSet(), expected.keys)
        expected.forEach { (type, bits) ->
            val hex = run(mapOf(KeyGeneratorTool.OPTION_KEY_TYPE to type.name))
            val hexText = text(hex)
            assertSingleTrailingLf(hexText)
            assertTrue(hexText.trimEnd().matches(HEX_TEXT), hexText)
            assertEquals(bits / Byte.SIZE_BITS, HexFormat.of().parseHex(hexText.trimEnd()).size, type.name)
            assertEquals(bits.toString(), hex.details[KeyGeneratorTool.DETAIL_BIT_LENGTH], type.name)
            val base64 = run(
                mapOf(
                    KeyGeneratorTool.OPTION_KEY_TYPE to type.name,
                    KeyGeneratorTool.OPTION_SYMMETRIC_FORMAT to SymmetricFormat.BASE64.name
                )
            )
            assertEquals(bits / Byte.SIZE_BITS, Base64.getDecoder().decode(text(base64).trim()).size, type.name)
        }
    }

    @Test
    fun asymmetricOutputIsThePrivateBlockABlankLineAndThePublicBlockWithLfEndings() {
        listOf(KeyType.RSA_2048, KeyType.EC_P256, KeyType.ED25519).forEach { type ->
            AsymmetricFormat.entries.forEach { format ->
                val output = text(run(mapOf(KeyGeneratorTool.OPTION_KEY_TYPE to type.name, KeyGeneratorTool.OPTION_FORMAT to format.name)))
                assertFalse('\r' in output, "$type $format")
                assertSingleTrailingLf(output)
                val blocks = output.trimEnd('\n').split(KeyGeneratorTool.BLOCK_SEPARATOR)
                assertEquals(2, blocks.size, "$type $format")
                blocks.forEach { block ->
                    assertEquals(block.trim(), block, "$type $format")
                    assertFalse(block.lines().any { it.isBlank() }, "$type $format")
                }
                val (privateBlock, publicBlock) = blocks
                when (format) {
                    AsymmetricFormat.PEM -> {
                        assertTrue(privateBlock.startsWith("-----BEGIN PRIVATE KEY-----"), "$type")
                        assertTrue(privateBlock.endsWith("-----END PRIVATE KEY-----"), "$type")
                        assertTrue(publicBlock.startsWith("-----BEGIN PUBLIC KEY-----"), "$type")
                        assertTrue(publicBlock.endsWith("-----END PUBLIC KEY-----"), "$type")
                    }
                    AsymmetricFormat.JWK -> {
                        assertTrue("\"d\"" in privateBlock, "$type")
                        assertFalse("\"d\"" in publicBlock, "$type")
                    }
                    AsymmetricFormat.DER_BASE64 -> blocks.forEach { block ->
                        assertEquals(1, block.lines().size, "$type")
                        assertTrue(Base64.getDecoder().decode(block).isNotEmpty(), "$type")
                    }
                }
            }
        }
    }

    @Test
    fun pemWithAPasswordWritesAnEncryptedPkcs8BlockThatLoadsWithThePassword() {
        val password = "correct horse"
        val options = mapOf(
            KeyGeneratorTool.OPTION_KEY_TYPE to KeyType.EC_P256.name,
            KeyGeneratorTool.OPTION_FORMAT to AsymmetricFormat.PEM.name,
            KeyGeneratorTool.OPTION_PRIVATE_KEY_PASSWORD to password
        )
        val result = run(options)
        val privateBlock = text(result).split(KeyGeneratorTool.BLOCK_SEPARATOR).first()
        assertTrue(privateBlock.startsWith("-----BEGIN ENCRYPTED PRIVATE KEY-----"), privateBlock)
        assertTrue(text(result).contains("-----BEGIN PUBLIC KEY-----"))
        assertFalse(loader.load(KeySource.Text(privateBlock)).succeeded)
        val loaded = loader.load(KeySource.Text(privateBlock), KeyLoadHints(password = password.toCharArray()))
        assertIs<KeyMaterial.Pair>(loaded.material)
        assertEquals("true", result.details[KeyGeneratorTool.DETAIL_PRIVATE_KEY_ENCRYPTED])
        assertTrue(result.details.values.none { password in it })
    }

    @Test
    fun pemWithoutAPasswordWritesAPlainPkcs8Block() {
        val result = run(mapOf(KeyGeneratorTool.OPTION_KEY_TYPE to KeyType.ED25519.name))
        assertTrue(text(result).startsWith("-----BEGIN PRIVATE KEY-----"))
        assertEquals("false", result.details[KeyGeneratorTool.DETAIL_PRIVATE_KEY_ENCRYPTED])
        assertEquals("Ed25519", result.details[KeyGeneratorTool.DETAIL_CURVE])
    }

    @Test
    fun jwkOutputCarriesTheKid() {
        val asymmetric = run(
            mapOf(
                KeyGeneratorTool.OPTION_KEY_TYPE to KeyType.EC_P256.name,
                KeyGeneratorTool.OPTION_FORMAT to AsymmetricFormat.JWK.name,
                KeyGeneratorTool.OPTION_KID to "signing-1"
            )
        )
        val blocks = text(asymmetric).trim().split(KeyGeneratorTool.BLOCK_SEPARATOR)
        assertTrue(blocks.all { "\"kid\":\"signing-1\"" in it }, blocks.toString())
        assertTrue("\"d\"" in blocks[0])
        assertFalse("\"d\"" in blocks[1])
        assertEquals("P-256", asymmetric.details[KeyGeneratorTool.DETAIL_CURVE])
        val symmetric = run(
            mapOf(
                KeyGeneratorTool.OPTION_KEY_TYPE to KeyType.HMAC_SHA256.name,
                KeyGeneratorTool.OPTION_SYMMETRIC_FORMAT to SymmetricFormat.JWK.name,
                KeyGeneratorTool.OPTION_KID to "mac-1"
            )
        )
        assertTrue("\"kid\":\"mac-1\"" in text(symmetric))
        assertTrue("\"kty\":\"oct\"" in text(symmetric))
    }

    @Test
    fun hiddenKidAndPasswordAreIgnored() {
        val result = run(
            mapOf(
                KeyGeneratorTool.OPTION_KEY_TYPE to KeyType.EC_P256.name,
                KeyGeneratorTool.OPTION_FORMAT to AsymmetricFormat.DER_BASE64.name,
                KeyGeneratorTool.OPTION_PRIVATE_KEY_PASSWORD to "secret",
                KeyGeneratorTool.OPTION_KID to "ignored"
            )
        )
        assertEquals("false", result.details[KeyGeneratorTool.DETAIL_PRIVATE_KEY_ENCRYPTED])
        assertFalse(KeyGeneratorTool.DETAIL_KID in result.details)
        val privateKey = Base64.getDecoder().decode(text(result).split(KeyGeneratorTool.BLOCK_SEPARATOR).first().trim())
        assertTrue(loadFile(privateKey).succeeded)
    }

    @Test
    fun jwkIsRejectedForPostQuantumKeys() {
        listOf(KeyType.ML_KEM_768, KeyType.ML_DSA_65).forEach { type ->
            val findings = tool.validate(
                request(mapOf(KeyGeneratorTool.OPTION_KEY_TYPE to type.name, KeyGeneratorTool.OPTION_FORMAT to AsymmetricFormat.JWK.name))
            )
            val finding = findings.single()
            assertEquals(KeyGeneratorTool.OPTION_FORMAT, finding.optionKey)
            assertEquals(listOf("PEM", "DER_BASE64"), finding.allowedValues)
        }
        val unknown = tool.validate(request(mapOf(KeyGeneratorTool.OPTION_KEY_TYPE to "RSA_1024")))
        assertEquals(KeyGeneratorTool.OPTION_KEY_TYPE, unknown.single().optionKey)
    }

    @Test
    fun createsMatchingSignedRequestsAndCertificatesForSigningKeys() {
        val now = Instant.parse("2025-01-02T03:04:05Z")
        val fixedTool = KeyGeneratorTool(clock = Clock.fixed(now, ZoneOffset.UTC))
        for (type in listOf(KeyType.RSA_2048, KeyType.DSA_2048, KeyType.EC_P256, KeyType.ED25519, KeyType.ED448)) {
            for (document in listOf("CSR", "SELF_SIGNED")) {
                val options = mapOf(
                    KeyGeneratorTool.OPTION_KEY_TYPE to type.name,
                    KeyGeneratorTool.OPTION_DOCUMENT to document,
                    KeyGeneratorTool.OPTION_SUBJECT to "CN=example.test,O=Example",
                    KeyGeneratorTool.OPTION_VALIDITY_DAYS to "30",
                    KeyGeneratorTool.OPTION_PRIVATE_KEY_PASSWORD to "correct horse"
                )
                val result = fixedTool.run(request(options))
                val blocks = text(result).trim().split(KeyGeneratorTool.BLOCK_SEPARATOR)
                assertEquals(3, blocks.size)
                assertTrue(blocks[0].startsWith("-----BEGIN ENCRYPTED PRIVATE KEY-----"))
                val publicInfo = PEMParser(StringReader(blocks[1])).use { it.readObject() as SubjectPublicKeyInfo }
                val publicKey = JcaPEMKeyConverter().getPublicKey(publicInfo)
                if (document == "CSR") {
                    val csr = PEMParser(StringReader(blocks[2])).use { it.readObject() as PKCS10CertificationRequest }
                    assertTrue(csr.isSignatureValid(JcaContentVerifierProviderBuilder().build(publicKey)))
                    assertEquals(publicInfo, csr.subjectPublicKeyInfo)
                    assertTrue(csr.subject.toString().contains("CN=example.test"))
                } else {
                    val certificate = CertificateFactory.getInstance("X.509")
                        .generateCertificate(ByteArrayInputStream(blocks[2].toByteArray())) as X509Certificate
                    certificate.verify(publicKey)
                    assertTrue(certificate.publicKey.encoded.contentEquals(publicKey.encoded))
                    assertEquals(certificate.subjectX500Principal, certificate.issuerX500Principal)
                    assertEquals(now, certificate.notBefore.toInstant())
                    assertEquals(now.plusSeconds(30 * 86400L), certificate.notAfter.toInstant())
                }
                assertTrue(result.warnings.any { it.contains("private key") })
                if (type == KeyType.DSA_2048) assertTrue(result.warnings.any { it.contains("legacy") })
            }
        }
    }

    @Test
    fun rejectsInvalidCertificateGenerationOptionsAndHonorsCancellation() {
        val base = mapOf(
            KeyGeneratorTool.OPTION_KEY_TYPE to "ED25519",
            KeyGeneratorTool.OPTION_DOCUMENT to "SELF_SIGNED",
            KeyGeneratorTool.OPTION_SUBJECT to "CN=example.test"
        )
        for (options in listOf(
            base + (KeyGeneratorTool.OPTION_KEY_TYPE to "X25519"),
            base + (KeyGeneratorTool.OPTION_KEY_TYPE to "AES_256"),
            base + (KeyGeneratorTool.OPTION_FORMAT to "JWK")
        )) assertEquals(KeyGeneratorTool.OPTION_DOCUMENT, tool.validate(request(options)).single().optionKey)
        for (subject in listOf("", "not-a-name", "CN=", "CN=bad\nname")) {
            assertEquals(KeyGeneratorTool.OPTION_SUBJECT,
                tool.validate(request(base + (KeyGeneratorTool.OPTION_SUBJECT to subject))).single().optionKey)
        }
        for (days in listOf("0", "36501", "oops")) {
            assertEquals(KeyGeneratorTool.OPTION_VALIDITY_DAYS,
                tool.validate(request(base + (KeyGeneratorTool.OPTION_VALIDITY_DAYS to days))).single().optionKey)
        }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(base).copy(cancellation = cancelled)) }
    }

    @Test
    fun visibilityFollowsTheKeyTypeAndFormat() {
        val type = KeyGeneratorTool.OPTION_KEY_TYPE
        val format = KeyGeneratorTool.OPTION_FORMAT
        val symmetricFormat = KeyGeneratorTool.OPTION_SYMMETRIC_FORMAT
        val password = KeyGeneratorTool.OPTION_PRIVATE_KEY_PASSWORD
        val kid = KeyGeneratorTool.OPTION_KID
        val document = KeyGeneratorTool.OPTION_DOCUMENT
        assertEquals(setOf(type, symmetricFormat, document), visible())
        assertEquals(setOf(type, symmetricFormat, document), visible(format to "JWK"))
        assertEquals(setOf(type, symmetricFormat, kid, document), visible(symmetricFormat to "JWK"))
        assertEquals(setOf(type, format, password, document), visible(type to "RSA_2048"))
        assertEquals(setOf(type, format, password, document, KeyGeneratorTool.OPTION_DSA_PARAMETERS), visible(type to "DSA_2048"))
        assertEquals(setOf(type, format, document), visible(type to "DSA_2048", format to "DER_BASE64"))
        assertEquals(setOf(type, format, password, document), visible(type to "ML_DSA_65", symmetricFormat to "JWK"))
        assertEquals(setOf(type, format, kid, document), visible(type to "ED25519", format to "JWK"))
        assertEquals(setOf(type, format, document), visible(type to "X448", format to "DER_BASE64"))
        assertEquals(setOf(type, format, password, document, KeyGeneratorTool.OPTION_SUBJECT),
            visible(type to "ED25519", document to "CSR"))
        assertEquals(setOf(type, format, password, document, KeyGeneratorTool.OPTION_SUBJECT, KeyGeneratorTool.OPTION_VALIDITY_DAYS),
            visible(type to "ED25519", document to "SELF_SIGNED"))
    }

    @Test
    fun everyOptionHasHelpAndEveryChoiceHasALabel() {
        tool.descriptor.options.forEach { option ->
            assertNotNull(OptionLabels.help(KeyGeneratorTool.ID, option, Locale.ROOT), option.key)
            assertTrue(Messages.contains(Locale.ROOT, "utility.crypto.keygen.option.${option.key}"), option.key)
        }
        tool.descriptor.options.filterIsInstance<UtilityOption.Choice>().forEach { option ->
            option.values.forEach { value ->
                assertTrue(Messages.contains(Locale.ROOT, OptionLabels.valueKey(KeyGeneratorTool.ID, option.key, value)), value)
            }
        }
        val keyType = tool.descriptor.options.single { it.key == KeyGeneratorTool.OPTION_KEY_TYPE }
        assertEquals("EC P-256", OptionLabels.choice(KeyGeneratorTool.ID, keyType, "EC_P256", Locale.ROOT))
    }

    private fun load(block: String, format: AsymmetricFormat): KeyLoadResult = when (format) {
        AsymmetricFormat.DER_BASE64 -> loadFile(Base64.getDecoder().decode(block.trim()))
        else -> loader.load(KeySource.Text(block))
    }

    private fun loadFile(bytes: ByteArray): KeyLoadResult {
        val file = Files.createTempFile(temp, "key", ".der")
        Files.write(file, bytes)
        return loader.load(KeySource.File(file))
    }

    private fun assertNoKeyMaterialInDetails(result: UtilityResult) {
        val blocks = text(result).trim().split(KeyGeneratorTool.BLOCK_SEPARATOR).map { it.trim() }
        val values = result.details.values + (result.details.keys)
        blocks.forEach { block ->
            val body = block.lines().filterNot { it.startsWith("-----") }.joinToString("").take(32)
            assertTrue(values.none { body in it || it.length > 16 && it in block }, "details leak key material")
        }
    }

    private fun visible(vararg values: Pair<String, String>): Set<String> {
        val options = tool.descriptor.options
        return OptionValidator.visibleKeys(options, OptionValidator.resolve(options, mapOf(*values)))
    }

    private fun run(options: Map<String, String>): UtilityResult {
        val request = request(options)
        assertEquals(emptyList(), tool.validate(request), options.toString())
        return tool.run(request)
    }

    private fun text(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    private fun assertSingleTrailingLf(output: String) {
        assertTrue(output.endsWith("\n"), output)
        assertFalse(output.endsWith("\n\n"), output)
    }

    private fun request(options: Map<String, String>): UtilityRequest =
        UtilityRequest(ByteArray(0), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private companion object {
        val HEX_TEXT = Regex("[0-9a-fA-F]+")
    }
}
