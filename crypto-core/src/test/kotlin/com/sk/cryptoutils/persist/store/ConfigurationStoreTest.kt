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
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.io.path.createTempDirectory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class ConfigurationStoreTest {

    @Test
    fun savedSymmetricConfigurationRoundTrips() {
        withStore { store ->
            val original = symmetricConfiguration()
            val stored = store.save(original)

            val loaded = store.findById(stored.id)
            assertConfigurationEquals(stored, loaded!!)
        }
    }

    @Test
    fun savedKeyPairConfigurationRoundTrips() {
        withStore { store ->
            val stored = store.save(keyPairConfiguration())
            val loaded = store.findById(stored.id)
            assertConfigurationEquals(stored, loaded!!)
        }
    }

    @Test
    fun loadAllReturnsSavedConfigurationsByCategory() {
        withStore { store ->
            store.save(symmetricConfiguration("alpha"))
            store.save(keyPairConfiguration("bravo"))

            val load = store.loadAll()
            assertEquals(2, load.loadedCount)
            assertTrue(load.skipped.isEmpty())

            val symmetric = store.findByCategory(OperationCategory.SYMMETRIC_CIPHER)
            assertEquals(1, symmetric.size)
            assertEquals("alpha", symmetric.first().name)
        }
    }

    @Test
    fun updateReplacesParametersAndSecrets() {
        withStore { store ->
            val stored = store.save(symmetricConfiguration())
            val updated = stored.copy(
                algorithmId = "AES/CBC/PKCS5Padding",
                parameters = ParameterValues(mapOf("mode" to ParameterValue.Choice("CBC"))),
                modifiedAt = stored.modifiedAt.plusSeconds(5)
            )
            store.save(updated)

            val loaded = store.findById(stored.id)!!
            assertEquals("AES/CBC/PKCS5Padding", loaded.algorithmId)
            assertEquals("CBC", loaded.parameters.choiceValue("mode"))
        }
    }

    @Test
    fun deleteRemovesConfigurationAndSecrets() {
        withStore { store ->
            val stored = store.save(symmetricConfiguration())
            store.delete(stored.id)
            assertNull(store.findById(stored.id))
            assertEquals(0, store.loadAll().loadedCount)
        }
    }

    @Test
    fun undecodableConfigurationIsSkippedAndReported() {
        withStore { store ->
            val stored = store.save(symmetricConfiguration("broken"))
            corruptParameters(store, stored.id)

            val load = store.loadAll()
            assertEquals(0, load.loadedCount)
            assertEquals(1, load.skipped.size)
            assertEquals("broken", load.skipped.first().name)
        }
    }

    @Test
    fun secondOpenReportsLockConflict() {
        val location = StorageDirectory.locationIn(tempDirectory())
        val factory = ConfigurationStoreFactory(DatabaseBootstrap(appVersion = "test"))
        val first = factory.open(location)
        assertInstanceOf(OpenOutcome.Opened::class.java, first)
        (first as OpenOutcome.Opened).store.use {
            val second = factory.open(location)
            assertInstanceOf(OpenOutcome.LockConflict::class.java, second)
        }
    }

    @Test
    fun corruptDatabaseRenamesAndCreatesFresh() {
        val location = StorageDirectory.locationIn(tempDirectory())
        StorageDirectory.prepare(location.directory)
        Files.write(location.databaseFile, byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))

        val factory = ConfigurationStoreFactory(DatabaseBootstrap(appVersion = "test"))
        when (val outcome = factory.open(location)) {
            is OpenOutcome.Corrupt -> {
                val recovered = outcome.recovery.renameAndCreateFresh()
                assertInstanceOf(OpenOutcome.Opened::class.java, recovered)
                (recovered as OpenOutcome.Opened).store.use {
                    assertEquals(0, it.loadAll().loadedCount)
                }
            }
            else -> throw AssertionError("Expected corrupt outcome but was $outcome")
        }
    }

    private fun withStore(block: (ConfigurationStore) -> Unit) {
        val location = StorageDirectory.locationIn(tempDirectory())
        val bootstrap = DatabaseBootstrap(appVersion = "test")
        ConfigurationStore(bootstrap.open(location).connection).use(block)
    }

    private fun corruptParameters(store: ConfigurationStore, id: ConfigurationId) {
        val field = ConfigurationStore::class.java.getDeclaredField("connection")
        field.isAccessible = true
        val connection = field.get(store) as java.sql.Connection
        connection.prepareStatement(
            "UPDATE configuration SET parameters_json = 'not json' WHERE id = CAST(? AS UUID)"
        ).use { statement ->
            statement.setString(1, id.toString())
            statement.executeUpdate()
        }
    }

    private fun symmetricConfiguration(name: String = "symmetric"): Configuration {
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        return Configuration(
            id = ConfigurationId.random(),
            name = name,
            description = "a symmetric key",
            category = OperationCategory.SYMMETRIC_CIPHER,
            algorithmId = "AES/GCM/NoPadding",
            parameters = ParameterValues(
                mapOf(
                    "mode" to ParameterValue.Choice("GCM"),
                    "tagBits" to ParameterValue.Integer(128),
                    "aad" to ParameterValue.Bytes(byteArrayOf(9, 8, 7), DataEncoding.HEX),
                    "stream" to ParameterValue.Bool(true),
                    "label" to ParameterValue.Text("primary \"key\"\n")
                )
            ),
            keyId = "key-1",
            keyMaterial = KeyMaterial.Symmetric(
                secret = SecretMaterial(byteArrayOf(1, 2, 3, 4), KeyFormat.RAW_HEX),
                bitLength = 256
            ),
            createdAt = now,
            modifiedAt = now
        )
    }

    private fun keyPairConfiguration(name: String = "pair"): Configuration {
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        return Configuration(
            id = ConfigurationId.random(),
            name = name,
            description = null,
            category = OperationCategory.SIGNATURE,
            algorithmId = "Ed25519",
            parameters = ParameterValues.EMPTY,
            keyId = "key-2",
            keyMaterial = KeyMaterial.Pair(
                publicKey = PublicKeyData(byteArrayOf(10, 11, 12), KeyFormat.DER, "abc123"),
                privateKey = SecretMaterial(byteArrayOf(20, 21, 22), KeyFormat.PEM)
            ),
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
            is KeyMaterial.Symmetric -> {
                val other = actual as KeyMaterial.Symmetric
                assertArrayEquals(expected.secret.bytes, other.secret.bytes)
                assertEquals(expected.secret.representation, other.secret.representation)
                assertEquals(expected.bitLength, other.bitLength)
            }
            is KeyMaterial.Pair -> {
                val other = actual as KeyMaterial.Pair
                assertArrayEquals(expected.publicKey.encoded, other.publicKey.encoded)
                assertEquals(expected.publicKey.format, other.publicKey.format)
                assertEquals(expected.publicKey.fingerprintSha256, other.publicKey.fingerprintSha256)
                assertArrayEquals(expected.privateKey.bytes, other.privateKey.bytes)
                assertEquals(expected.privateKey.representation, other.privateKey.representation)
            }
            else -> assertEquals(expected, actual)
        }
    }

    private fun tempDirectory(): Path =
        createTempDirectory("crypto-utils-store").resolve("store")
}
