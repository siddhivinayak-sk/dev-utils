package com.sk.cryptoutils.persist.store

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
import java.nio.file.Path
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConfigurationStoreRoundTripTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("configurationExamples")
    fun savedConfigurationRoundTrips(
        label: String,
        original: Configuration,
        @TempDir directory: Path
    ) {
        val location = StorageDirectory.locationIn(directory.resolve("store"))
        val factory = ConfigurationStoreFactory(DatabaseBootstrap(appVersion = "test"))
        val outcome = factory.open(location)
        assertInstanceOf(OpenOutcome.Opened::class.java, outcome)
        (outcome as OpenOutcome.Opened).store.use { store ->
            val stored = store.save(original)

            val byId = store.findById(stored.id)
            assertNotNull(byId)
            assertConfigurationEquals(stored, byId!!)

            val fromLoadAll = store.loadAll()
            assertEquals(1, fromLoadAll.loadedCount)
            assertEquals(0, fromLoadAll.skipped.size)
            assertConfigurationEquals(stored, fromLoadAll.configurations.first())
        }
    }

    private fun configurationExamples(): List<Arguments> =
        listOf(
            arguments("symmetric-aes-gcm", symmetricConfiguration()),
            arguments("symmetric-hmac-mac", hmacConfiguration()),
            arguments("public-only-rsa", publicOnlyConfiguration()),
            arguments("private-only-ec", privateOnlyConfiguration()),
            arguments("pair-ed25519", pairConfiguration()),
            arguments("password-pbkdf2", passwordConfiguration()),
            arguments("certificate-with-key", certificateWithKeyConfiguration()),
            arguments("certificate-without-key", certificateWithoutKeyConfiguration()),
            arguments("none-hash-sha256", keylessHashConfiguration()),
            arguments("none-kdf-hkdf", keylessKdfConfiguration())
        )

    private fun arguments(label: String, configuration: Configuration): Arguments =
        Arguments.of(label, configuration)

    private fun symmetricConfiguration(): Configuration =
        baseConfiguration(
            name = "symmetric-aes-gcm",
            description = "primary symmetric key",
            category = OperationCategory.SYMMETRIC_CIPHER,
            algorithmId = "AES/GCM/NoPadding",
            parameters = richParameters(),
            keyId = "key-sym",
            keyMaterial = KeyMaterial.Symmetric(
                secret = SecretMaterial(byteArrayOf(1, 2, 3, 4, 5, 6), KeyFormat.RAW_HEX),
                bitLength = 256
            )
        )

    private fun hmacConfiguration(): Configuration =
        baseConfiguration(
            name = "symmetric-hmac-mac",
            description = null,
            category = OperationCategory.MAC,
            algorithmId = "HmacSHA256",
            parameters = ParameterValues(
                mapOf(
                    "truncateBits" to ParameterValue.Integer(128),
                    "seed" to ParameterValue.Bytes(byteArrayOf(-1, 0, 42), DataEncoding.BASE64)
                )
            ),
            keyId = "key-hmac",
            keyMaterial = KeyMaterial.Symmetric(
                secret = SecretMaterial(byteArrayOf(7, 7, 7, 7), KeyFormat.RAW_BASE64),
                bitLength = 128
            )
        )

    private fun publicOnlyConfiguration(): Configuration =
        baseConfiguration(
            name = "public-only-rsa",
            description = "verification only",
            category = OperationCategory.ASYMMETRIC_CIPHER,
            algorithmId = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding",
            parameters = ParameterValues(mapOf("hash" to ParameterValue.Choice("SHA-256"))),
            keyId = "key-pub",
            keyMaterial = KeyMaterial.PublicOnly(
                publicKey = PublicKeyData(byteArrayOf(30, 31, 32, 33), KeyFormat.DER, "fp-rsa")
            )
        )

    private fun privateOnlyConfiguration(): Configuration =
        baseConfiguration(
            name = "private-only-ec",
            description = null,
            category = OperationCategory.SIGNATURE,
            algorithmId = "SHA256withECDSA",
            parameters = ParameterValues(mapOf("curve" to ParameterValue.Choice("secp256r1"))),
            keyId = "key-priv",
            keyMaterial = KeyMaterial.PrivateOnly(
                privateKey = SecretMaterial(byteArrayOf(40, 41, 42), KeyFormat.PEM)
            )
        )

    private fun pairConfiguration(): Configuration =
        baseConfiguration(
            name = "pair-ed25519",
            description = "signing pair",
            category = OperationCategory.SIGNATURE,
            algorithmId = "Ed25519",
            parameters = ParameterValues.EMPTY,
            keyId = "key-pair",
            keyMaterial = KeyMaterial.Pair(
                publicKey = PublicKeyData(byteArrayOf(50, 51, 52), KeyFormat.DER, "fp-ed"),
                privateKey = SecretMaterial(byteArrayOf(60, 61, 62), KeyFormat.PEM)
            )
        )

    private fun passwordConfiguration(): Configuration =
        baseConfiguration(
            name = "password-pbkdf2",
            description = "stored passphrase",
            category = OperationCategory.PASSWORD_HASH,
            algorithmId = "PBKDF2WithHmacSHA256",
            parameters = ParameterValues(
                mapOf(
                    "iterations" to ParameterValue.Integer(600000),
                    "saltBits" to ParameterValue.Integer(128)
                )
            ),
            keyId = "key-pass",
            keyMaterial = KeyMaterial.Password(
                secret = SecretMaterial("s3cr3t \"pass\"".toByteArray(), KeyFormat.RAW_HEX)
            )
        )

    private fun certificateWithKeyConfiguration(): Configuration =
        baseConfiguration(
            name = "certificate-with-key",
            description = "chain with private key",
            category = OperationCategory.CERTIFICATE,
            algorithmId = "X.509",
            parameters = ParameterValues.EMPTY,
            keyId = "key-cert-a",
            keyMaterial = KeyMaterial.Certificate(
                chain = listOf(byteArrayOf(70, 71), byteArrayOf(72, 73, 74)),
                privateKey = SecretMaterial(byteArrayOf(80, 81, 82), KeyFormat.PEM)
            )
        )

    private fun certificateWithoutKeyConfiguration(): Configuration =
        baseConfiguration(
            name = "certificate-without-key",
            description = null,
            category = OperationCategory.CERTIFICATE,
            algorithmId = "X.509",
            parameters = ParameterValues.EMPTY,
            keyId = "key-cert-b",
            keyMaterial = KeyMaterial.Certificate(
                chain = listOf(byteArrayOf(90, 91, 92)),
                privateKey = null
            )
        )

    private fun keylessHashConfiguration(): Configuration =
        baseConfiguration(
            name = "none-hash-sha256",
            description = "digest preset",
            category = OperationCategory.HASH,
            algorithmId = "SHA-256",
            parameters = ParameterValues(mapOf("upper" to ParameterValue.Bool(false))),
            keyId = null,
            keyMaterial = null
        )

    private fun keylessKdfConfiguration(): Configuration =
        baseConfiguration(
            name = "none-kdf-hkdf",
            description = null,
            category = OperationCategory.KDF,
            algorithmId = "HKDF-SHA256",
            parameters = ParameterValues(
                mapOf(
                    "length" to ParameterValue.Integer(32),
                    "info" to ParameterValue.Text("context"),
                    "salt" to ParameterValue.Bytes(byteArrayOf(5, 6, 7), DataEncoding.BASE64URL)
                )
            ),
            keyId = null,
            keyMaterial = null
        )

    private fun richParameters(): ParameterValues =
        ParameterValues(
            mapOf(
                "mode" to ParameterValue.Choice("GCM"),
                "tagBits" to ParameterValue.Integer(128),
                "aad" to ParameterValue.Bytes(byteArrayOf(9, 8, 7), DataEncoding.HEX),
                "stream" to ParameterValue.Bool(true),
                "label" to ParameterValue.Text("primary \"key\"\n")
            )
        )

    private fun baseConfiguration(
        name: String,
        description: String?,
        category: OperationCategory,
        algorithmId: String,
        parameters: ParameterValues,
        keyId: String?,
        keyMaterial: KeyMaterial?
    ): Configuration {
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        return Configuration(
            id = ConfigurationId.random(),
            name = name,
            description = description,
            category = category,
            algorithmId = algorithmId,
            parameters = parameters,
            keyId = keyId,
            keyMaterial = keyMaterial,
            createdAt = now,
            modifiedAt = now
        )
    }

    private fun assertConfigurationEquals(expected: Configuration, actual: Configuration) {
        assertEquals(expected.id, actual.id)
        assertEquals(expected.name, actual.name)
        assertEquals(expected.description, actual.description)
        assertEquals(expected.category, actual.category)
        assertEquals(expected.algorithmId, actual.algorithmId)
        assertEquals(expected.keyId, actual.keyId)
        assertEquals(expected.createdAt, actual.createdAt)
        assertEquals(expected.modifiedAt, actual.modifiedAt)
        assertParametersEqual(expected.parameters, actual.parameters)
        assertKeyMaterialEqual(expected.keyMaterial, actual.keyMaterial)
    }

    private fun assertParametersEqual(expected: ParameterValues, actual: ParameterValues) {
        assertEquals(expected.values.keys, actual.values.keys)
        for ((name, value) in expected.values) {
            val other = actual.values.getValue(name)
            if (value is ParameterValue.Bytes && other is ParameterValue.Bytes) {
                assertArrayEquals(value.value, other.value)
                assertEquals(value.encoding, other.encoding)
            } else {
                assertEquals(value, other)
            }
        }
    }

    private fun assertKeyMaterialEqual(expected: KeyMaterial?, actual: KeyMaterial?) {
        when (expected) {
            null -> assertEquals(null, actual)
            is KeyMaterial.Symmetric -> {
                val other = assertInstanceOf(KeyMaterial.Symmetric::class.java, actual)
                assertSecretEqual(expected.secret, other.secret)
                assertEquals(expected.bitLength, other.bitLength)
            }
            is KeyMaterial.PublicOnly -> {
                val other = assertInstanceOf(KeyMaterial.PublicOnly::class.java, actual)
                assertPublicKeyEqual(expected.publicKey, other.publicKey)
            }
            is KeyMaterial.PrivateOnly -> {
                val other = assertInstanceOf(KeyMaterial.PrivateOnly::class.java, actual)
                assertSecretEqual(expected.privateKey, other.privateKey)
            }
            is KeyMaterial.Pair -> {
                val other = assertInstanceOf(KeyMaterial.Pair::class.java, actual)
                assertPublicKeyEqual(expected.publicKey, other.publicKey)
                assertSecretEqual(expected.privateKey, other.privateKey)
            }
            is KeyMaterial.Certificate -> {
                val other = assertInstanceOf(KeyMaterial.Certificate::class.java, actual)
                assertEquals(expected.chain.size, other.chain.size)
                for (index in expected.chain.indices) {
                    assertArrayEquals(expected.chain[index], other.chain[index])
                }
                assertNullableSecretEqual(expected.privateKey, other.privateKey)
            }
            is KeyMaterial.Password -> {
                val other = assertInstanceOf(KeyMaterial.Password::class.java, actual)
                assertSecretEqual(expected.secret, other.secret)
            }
        }
    }

    private fun assertPublicKeyEqual(expected: PublicKeyData, actual: PublicKeyData) {
        assertArrayEquals(expected.encoded, actual.encoded)
        assertEquals(expected.format, actual.format)
        assertEquals(expected.fingerprintSha256, actual.fingerprintSha256)
    }

    private fun assertSecretEqual(expected: SecretMaterial, actual: SecretMaterial) {
        assertArrayEquals(expected.bytes, actual.bytes)
        assertEquals(expected.representation, actual.representation)
    }

    private fun assertNullableSecretEqual(expected: SecretMaterial?, actual: SecretMaterial?) {
        if (expected == null) {
            assertEquals(null, actual)
            return
        }
        assertNotNull(actual)
        assertSecretEqual(expected, actual!!)
    }
}
