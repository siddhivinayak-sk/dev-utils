package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFailsWith
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.sec.ECPrivateKey
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 22: key format conversion round-trip (Validates: Requirements 30.7)")
class KeyFormatConversionTest {

    private val generator = KeyGenerator()
    private val writer = KeyWriter()
    private val loader = KeyLoader()

    @Test
    fun traditionalPemRejectsEncryptionAndConflictingEcParameters() {
        val pair = generator.generate(EcKeySpec("P-256")).keyMaterial as KeyMaterial.Pair
        for (format in listOf(PemBlockType.PKCS1, PemBlockType.SEC1)) {
            assertFailsWith<IllegalArgumentException> {
                writer.export(pair, KeyExportRequest(KeyFormat.PEM, pemBlock = format,
                    encryption = KeyEncryption("password".toCharArray())))
            }
        }
        val info = PrivateKeyInfo.getInstance(pair.privateKey.bytes)
        val inner = ECPrivateKey.getInstance(info.parsePrivateKey())
        val conflicting = ECPrivateKey(inner.privateKey, ASN1ObjectIdentifier("1.3.132.0.34"), inner.publicKey)
        val encoded = PrivateKeyInfo(info.privateKeyAlgorithm, conflicting).encoded
        val inconsistent = KeyMaterial.PrivateOnly(SecretMaterial(encoded, KeyFormat.DER))
        assertFailsWith<IllegalArgumentException> {
            writer.export(inconsistent, KeyExportRequest(KeyFormat.PEM, pemBlock = PemBlockType.SEC1))
        }
    }

    @ParameterizedTest(name = "{0} via {2}")
    @MethodSource("roundTripCases")
    fun formatRoundTripYieldsEquivalentKey(
        label: String,
        spec: KeyGenerationSpec,
        format: KeyFormat,
        @TempDir dir: Path
    ) {
        val generated = generator.generate(spec)
        val export = writer.export(generated.keyMaterial, KeyExportRequest(format))
        val path = dir.resolve("$label-${format.name}")
        Files.write(path, export.bytes)

        val result = loader.load(KeySource.File(path))

        assertTrue(result.succeeded)
        val material = result.material!!
        val original = generated.keyMaterial
        if (original is KeyMaterial.Symmetric) {
            val loaded = material as KeyMaterial.Symmetric
            assertArrayEquals(original.secret.bytes, loaded.secret.bytes)
        } else {
            assertEquals(generated.publicFingerprintSha256, result.description!!.publicFingerprintSha256)
        }
    }

    companion object {
        @JvmStatic
        fun roundTripCases(): List<Arguments> {
            val asymmetric = listOf(
                "RSA-2048" to RsaKeySpec(2048),
                "EC-P-256" to EcKeySpec("P-256"),
                "EC-P-384" to EcKeySpec("P-384"),
                "Ed25519" to EdwardsKeySpec(EdwardsAlgorithm.ED25519),
                "Ed448" to EdwardsKeySpec(EdwardsAlgorithm.ED448)
            )
            val formats = listOf(KeyFormat.PEM, KeyFormat.DER, KeyFormat.JWK)
            val cases = mutableListOf<Arguments>()
            for ((label, spec) in asymmetric) {
                for (format in formats) {
                    cases.add(Arguments.of(label, spec, format))
                }
            }
            cases.add(Arguments.of("oct-AES-256", SymmetricKeySpec(SymmetricAlgorithm.AES, 256), KeyFormat.JWK))
            return cases
        }
    }
}
