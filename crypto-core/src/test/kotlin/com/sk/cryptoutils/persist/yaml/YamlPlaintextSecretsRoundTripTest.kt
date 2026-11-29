package com.sk.cryptoutils.persist.yaml

import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.PublicKeyData
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.model.Configuration
import com.sk.cryptoutils.model.ConfigurationId
import java.time.Instant
import java.util.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 3: YAML round-trip with plaintext secrets (Validates: Requirements 19.4)")
class YamlPlaintextSecretsRoundTripTest {

    private val exporter = YamlExporter()
    private val importer = YamlImporter()

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun exportedWithPlaintextSecretsImportsEqual(case: PlaintextCase) {
        val original = case.configuration
        val options = ExportOptions(includeSecrets = true, encryptSecrets = false, passphrase = null)

        val yaml = exporter.export(listOf(original), options)
        val decoded = importer.decode(yaml) as DecodeOutcome.Decoded
        val imported = decoded.built.single()

        assertTrue(decoded.invalid.isEmpty())
        assertScalarFieldsMatch(original, imported)
        assertParametersMatch(original.parameters, imported.parameters)
        assertKeyMaterialMatches(original.keyMaterial, imported.keyMaterial)
        assertSecretsMarkedPlaintext(yaml)
    }

    private fun assertScalarFieldsMatch(original: Configuration, imported: Configuration) {
        assertEquals(original.name, imported.name)
        assertEquals(original.description, imported.description)
        assertEquals(original.category, imported.category)
        assertEquals(original.algorithmId, imported.algorithmId)
        assertEquals(original.keyId, imported.keyId)
        assertEquals(original.createdAt, imported.createdAt)
        assertEquals(original.modifiedAt, imported.modifiedAt)
    }

    private fun assertParametersMatch(expected: ParameterValues, actual: ParameterValues) {
        assertEquals(expected.values.keys, actual.values.keys)
        for ((name, value) in expected.values) {
            val other = actual.values.getValue(name)
            when (value) {
                is ParameterValue.Text -> assertEquals(value.value, (other as ParameterValue.Text).value)
                is ParameterValue.Integer -> assertEquals(value.value, (other as ParameterValue.Integer).value)
                is ParameterValue.Bool -> assertEquals(value.value, (other as ParameterValue.Bool).value)
                is ParameterValue.Choice -> assertEquals(value.value, (other as ParameterValue.Choice).value)
                is ParameterValue.Bytes -> {
                    val bytes = other as ParameterValue.Bytes
                    assertContentEquals(value.value, bytes.value)
                    assertEquals(value.encoding, bytes.encoding)
                }
            }
        }
    }

    private fun assertKeyMaterialMatches(expected: KeyMaterial?, actual: KeyMaterial?) {
        when (expected) {
            is KeyMaterial.Symmetric -> {
                val other = actual as KeyMaterial.Symmetric
                assertSecretMatches(expected.secret, other.secret)
                assertEquals(expected.bitLength, other.bitLength)
            }
            is KeyMaterial.PrivateOnly -> {
                val other = actual as KeyMaterial.PrivateOnly
                assertSecretMatches(expected.privateKey, other.privateKey)
            }
            is KeyMaterial.Pair -> {
                val other = actual as KeyMaterial.Pair
                assertPublicMatches(expected.publicKey, other.publicKey)
                assertSecretMatches(expected.privateKey, other.privateKey)
            }
            is KeyMaterial.Password -> {
                val other = actual as KeyMaterial.Password
                assertSecretMatches(expected.secret, other.secret)
            }
            else -> throw IllegalArgumentException("Unsupported key material $expected")
        }
    }

    private fun assertSecretMatches(expected: SecretMaterial, actual: SecretMaterial) {
        assertContentEquals(expected.bytes, actual.bytes)
        assertEquals(expected.representation, actual.representation)
    }

    private fun assertPublicMatches(expected: PublicKeyData, actual: PublicKeyData) {
        assertContentEquals(expected.encoded, actual.encoded)
        assertEquals(expected.format, actual.format)
        assertEquals(expected.fingerprintSha256, actual.fingerprintSha256)
    }

    private fun assertSecretsMarkedPlaintext(yaml: String) {
        val preview = importer.preview(yaml) as ImportPreview.Ready
        assertTrue(preview.entries.all { it.secretPresent })
        assertTrue(preview.entries.none { it.secretEncrypted })
        assertTrue(yaml.contains(ConfigurationExportMapping.PROTECTION_PLAINTEXT))
        assertTrue(!yaml.contains(ConfigurationExportMapping.PROTECTION_AESGCM))
    }

    data class PlaintextCase(val label: String, val configuration: Configuration) {
        override fun toString(): String = label
    }

    companion object {

        private val created = Instant.parse("2026-03-04T05:06:07Z")
        private val modified = Instant.parse("2026-04-05T06:07:08Z")

        private fun secret(format: KeyFormat, vararg bytes: Byte): SecretMaterial =
            SecretMaterial(bytes, format)

        private fun publicKey(vararg bytes: Byte): PublicKeyData =
            PublicKeyData(bytes, KeyFormat.DER, "fingerprint-" + bytes.size)

        private fun symmetric(bytes: ByteArray, format: KeyFormat): KeyMaterial.Symmetric =
            KeyMaterial.Symmetric(SecretMaterial(bytes, format), bytes.size * 8)

        private fun configuration(
            label: String,
            name: String,
            description: String?,
            category: OperationCategory,
            algorithmId: String,
            keyId: String?,
            parameters: ParameterValues,
            keyMaterial: KeyMaterial
        ): PlaintextCase =
            PlaintextCase(
                label,
                Configuration(
                    id = ConfigurationId.random(),
                    name = name,
                    description = description,
                    category = category,
                    algorithmId = algorithmId,
                    parameters = parameters,
                    keyId = keyId,
                    keyMaterial = keyMaterial,
                    createdAt = created,
                    modifiedAt = modified
                )
            )

        @JvmStatic
        fun cases(): List<PlaintextCase> = listOf(
            configuration(
                "MAC HmacSHA256 symmetric secret",
                "mac-hmac",
                "request signing",
                OperationCategory.MAC,
                "HmacSHA256",
                "hmac-2026",
                ParameterValues(
                    mapOf(
                        "outputEncoding" to ParameterValue.Choice("Base64"),
                        "salt" to ParameterValue.Bytes(byteArrayOf(10, 20, 30), DataEncoding.HEX)
                    )
                ),
                symmetric(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), KeyFormat.RAW_BASE64)
            ),
            configuration(
                "Symmetric AES GCM secret",
                "aes-gcm",
                "payload cipher",
                OperationCategory.SYMMETRIC_CIPHER,
                "AES/GCM/NoPadding",
                "aes-key",
                ParameterValues(
                    mapOf(
                        "iv" to ParameterValue.Bytes(byteArrayOf(11, 12, 13, 14), DataEncoding.BASE64),
                        "tagBits" to ParameterValue.Integer(128),
                        "randomIv" to ParameterValue.Bool(true)
                    )
                ),
                symmetric(byteArrayOf(21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32), KeyFormat.RAW_HEX)
            ),
            configuration(
                "Password Argon2id secret",
                "argon2",
                null,
                OperationCategory.PASSWORD_HASH,
                "argon2id",
                null,
                ParameterValues(
                    mapOf(
                        "memoryKib" to ParameterValue.Integer(65536),
                        "iterations" to ParameterValue.Integer(3)
                    )
                ),
                KeyMaterial.Password(secret(KeyFormat.RAW_BASE64, 31, 32, 33, 34, 35))
            ),
            configuration(
                "KDF HKDF SHA256 symmetric secret",
                "hkdf",
                "key derivation",
                OperationCategory.KDF,
                "HKDF-SHA256",
                "hkdf-key",
                ParameterValues(
                    mapOf(
                        "info" to ParameterValue.Text("session"),
                        "outputLength" to ParameterValue.Integer(32)
                    )
                ),
                symmetric(byteArrayOf(41, 42, 43, 44, 45, 46), KeyFormat.RAW_BASE64)
            ),
            configuration(
                "Signature Ed25519 pair secret",
                "ed25519",
                "document signer",
                OperationCategory.SIGNATURE,
                "Ed25519",
                "ed-key",
                ParameterValues(mapOf("prehash" to ParameterValue.Bool(false))),
                KeyMaterial.Pair(
                    publicKey(51, 52, 53, 54),
                    secret(KeyFormat.DER, 55, 56, 57, 58, 59, 60)
                )
            ),
            configuration(
                "Asymmetric RSA OAEP pair secret",
                "rsa-oaep",
                null,
                OperationCategory.ASYMMETRIC_CIPHER,
                "RSA-OAEP",
                "rsa-key",
                ParameterValues(mapOf("hash" to ParameterValue.Choice("SHA-256"))),
                KeyMaterial.Pair(
                    publicKey(61, 62, 63, 64, 65),
                    secret(KeyFormat.PKCS12, 71, 72, 73, 74)
                )
            ),
            configuration(
                "Signature ECDSA private only secret",
                "ecdsa",
                "ecdsa signer",
                OperationCategory.SIGNATURE,
                "SHA256withECDSA",
                null,
                ParameterValues(mapOf("encoding" to ParameterValue.Choice("DER"))),
                KeyMaterial.PrivateOnly(secret(KeyFormat.PEM, 81, 82, 83, 84, 85, 86, 87))
            ),
            configuration(
                "JWS HS256 symmetric secret",
                "jws-hs256",
                null,
                OperationCategory.JWS,
                "HS256",
                null,
                ParameterValues(mapOf("serialization" to ParameterValue.Choice("COMPACT"))),
                symmetric(byteArrayOf(121, 122, 123, 124, 125, 126, 127), KeyFormat.RAW_BASE64)
            ),
            configuration(
                "Password PBKDF2 secret",
                "pbkdf2",
                "legacy password",
                OperationCategory.PASSWORD_HASH,
                "PBKDF2WithHmacSHA256",
                null,
                ParameterValues(mapOf("iterations" to ParameterValue.Integer(600000))),
                KeyMaterial.Password(secret(KeyFormat.RAW_HEX, 91, 92, 93, 94))
            ),
            configuration(
                "Signature Ed448 private only secret",
                "ed448",
                "ed448 signer",
                OperationCategory.SIGNATURE,
                "Ed448",
                "ed448-key",
                ParameterValues.EMPTY,
                KeyMaterial.PrivateOnly(secret(KeyFormat.JWK, 100, 101, 102, 103, 104))
            )
        )
    }
}
