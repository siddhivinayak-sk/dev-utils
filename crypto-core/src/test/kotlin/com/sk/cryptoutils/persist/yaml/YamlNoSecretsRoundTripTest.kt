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

@DisplayName("Property 2: YAML round-trip without secrets (Validates: Requirements 19.3)")
class YamlNoSecretsRoundTripTest {

    private val exporter = YamlExporter()
    private val importer = YamlImporter()

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun exportedWithoutSecretsImportsWithoutSecrets(case: NoSecretsCase) {
        val original = case.configuration
        val options = ExportOptions(includeSecrets = false, encryptSecrets = false, passphrase = null)

        val yaml = exporter.export(listOf(original), options)
        val decoded = importer.decode(yaml) as DecodeOutcome.Decoded
        val imported = decoded.built.single()

        assertTrue(decoded.invalid.isEmpty())
        assertScalarFieldsMatch(original, imported)
        assertParametersMatch(original.parameters, imported.parameters)
        assertPublicMaterialRetained(original.keyMaterial, imported.keyMaterial)
        assertNoSecretMaterial(imported.keyMaterial)
        assertNoSecretBytesInText(original.keyMaterial, yaml)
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

    private fun assertPublicMaterialRetained(original: KeyMaterial?, imported: KeyMaterial?) {
        val expected = publicEncodedOf(original)
        val actual = publicEncodedOf(imported)
        if (expected == null) {
            assertEquals(null, actual)
        } else {
            assertContentEquals(expected, actual)
        }
    }

    private fun assertNoSecretMaterial(imported: KeyMaterial?) {
        assertTrue(secretBytesOf(imported).isEmpty())
    }

    private fun assertNoSecretBytesInText(original: KeyMaterial?, yaml: String) {
        val encoder = Base64.getEncoder()
        for (secret in secretBytesOf(original)) {
            assertTrue(!yaml.contains(encoder.encodeToString(secret)))
        }
    }

    private fun publicEncodedOf(material: KeyMaterial?): ByteArray? =
        when (material) {
            is KeyMaterial.PublicOnly -> material.publicKey.encoded
            is KeyMaterial.Pair -> material.publicKey.encoded
            is KeyMaterial.Certificate -> material.chain.firstOrNull()
            else -> null
        }

    private fun secretBytesOf(material: KeyMaterial?): List<ByteArray> =
        when (material) {
            is KeyMaterial.Symmetric -> listOf(material.secret.bytes)
            is KeyMaterial.PrivateOnly -> listOf(material.privateKey.bytes)
            is KeyMaterial.Pair -> listOf(material.privateKey.bytes)
            is KeyMaterial.Password -> listOf(material.secret.bytes)
            is KeyMaterial.Certificate -> material.privateKey?.let { listOf(it.bytes) } ?: emptyList()
            else -> emptyList()
        }

    data class NoSecretsCase(val label: String, val configuration: Configuration) {
        override fun toString(): String = label
    }

    companion object {

        private val created = Instant.parse("2026-01-02T03:04:05Z")
        private val modified = Instant.parse("2026-02-03T04:05:06Z")

        private fun secret(vararg bytes: Byte): SecretMaterial =
            SecretMaterial(bytes, KeyFormat.RAW_BASE64)

        private fun publicKey(vararg bytes: Byte): PublicKeyData =
            PublicKeyData(bytes, KeyFormat.DER, "fingerprint-" + bytes.size)

        private fun configuration(
            label: String,
            name: String,
            description: String?,
            category: OperationCategory,
            algorithmId: String,
            keyId: String?,
            parameters: ParameterValues,
            keyMaterial: KeyMaterial?
        ): NoSecretsCase =
            NoSecretsCase(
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
        fun cases(): List<NoSecretsCase> = listOf(
            configuration(
                "MAC HmacSHA256 symmetric",
                "mac-hmac",
                "request signing",
                OperationCategory.MAC,
                "HmacSHA256",
                "hmac-2026",
                ParameterValues(
                    mapOf(
                        "outputEncoding" to ParameterValue.Choice("Base64"),
                        "truncateBits" to ParameterValue.Integer(256),
                        "salt" to ParameterValue.Bytes(byteArrayOf(10, 20, 30), DataEncoding.HEX)
                    )
                ),
                KeyMaterial.Symmetric(secret(1, 2, 3, 4, 5, 6, 7, 8), 64)
            ),
            configuration(
                "Symmetric AES GCM",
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
                KeyMaterial.Symmetric(secret(21, 22, 23, 24, 25, 26, 27, 28), 128)
            ),
            configuration(
                "Password Argon2id",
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
                KeyMaterial.Password(secret(31, 32, 33, 34, 35))
            ),
            configuration(
                "KDF HKDF SHA256 symmetric",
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
                KeyMaterial.Symmetric(secret(41, 42, 43, 44, 45, 46), 48)
            ),
            configuration(
                "Signature Ed25519 pair",
                "ed25519",
                "document signer",
                OperationCategory.SIGNATURE,
                "Ed25519",
                "ed-key",
                ParameterValues(mapOf("prehash" to ParameterValue.Bool(false))),
                KeyMaterial.Pair(publicKey(51, 52, 53, 54), secret(55, 56, 57, 58, 59, 60))
            ),
            configuration(
                "Asymmetric RSA OAEP pair",
                "rsa-oaep",
                null,
                OperationCategory.ASYMMETRIC_CIPHER,
                "RSA-OAEP",
                "rsa-key",
                ParameterValues(mapOf("hash" to ParameterValue.Choice("SHA-256"))),
                KeyMaterial.Pair(publicKey(61, 62, 63, 64, 65), secret(71, 72, 73, 74))
            ),
            configuration(
                "Signature ECDSA private only",
                "ecdsa",
                "ecdsa signer",
                OperationCategory.SIGNATURE,
                "SHA256withECDSA",
                null,
                ParameterValues(mapOf("encoding" to ParameterValue.Choice("DER"))),
                KeyMaterial.PrivateOnly(secret(81, 82, 83, 84, 85, 86, 87))
            ),
            configuration(
                "Certificate chain with private key",
                "cert",
                "leaf certificate",
                OperationCategory.CERTIFICATE,
                "X.509",
                "cert-key",
                ParameterValues.EMPTY,
                KeyMaterial.Certificate(
                    chain = listOf(byteArrayOf(91, 92, 93, 94)),
                    privateKey = secret(101, 102, 103, 104, 105)
                )
            ),
            configuration(
                "Key agreement X25519 public only",
                "x25519",
                "peer public key",
                OperationCategory.KEY_AGREEMENT,
                "X25519",
                "peer-key",
                ParameterValues.EMPTY,
                KeyMaterial.PublicOnly(publicKey(111, 112, 113, 114, 115))
            ),
            configuration(
                "JWS HS256 symmetric",
                "jws-hs256",
                null,
                OperationCategory.JWS,
                "HS256",
                null,
                ParameterValues(mapOf("serialization" to ParameterValue.Choice("COMPACT"))),
                KeyMaterial.Symmetric(secret(121, 122, 123, 124, 125, 126, 127), 56)
            )
        )
    }
}
