package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.model.Configuration
import com.sk.cryptoutils.model.ConfigurationId
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** The User_Data_Directory location and its compatibility between application builds (Requirements 9.1, 9.4). */
class StorageDirectoryTest {

    @Test
    fun defaultLocationResolvesUnderUserHomeIndependentOfTheWorkingDirectory() {
        val home = Path.of(System.getProperty("user.home"))
        val workingDirectory = Path.of(System.getProperty("user.dir")).toAbsolutePath()

        val location = StorageDirectory.defaultLocation()

        assertTrue(location.directory.isAbsolute, "directory must be absolute: ${location.directory}")
        assertTrue(location.directory.startsWith(home), "${location.directory} is not under $home")
        assertEquals(home.resolve(".cryptographic_utils"), location.directory)
        assertEquals(location.directory, location.databaseFile.parent)
        if (!home.startsWith(workingDirectory)) {
            assertFalse(location.directory.startsWith(workingDirectory), "${location.directory} follows user.dir")
        }
        assertEquals(location, StorageDirectory.defaultLocation())
    }

    @Test
    fun storeWrittenByOneFactoryIsReadByAnother(@TempDir root: Path) {
        val location = StorageDirectory.locationIn(root.resolve("store"))
        StorageDirectory.prepare(location.directory)
        val writer = ConfigurationStoreFactory()
        val saved = opened(writer.open(location)).use { store -> store.save(symmetricConfiguration()) }
        assertTrue(Files.exists(location.databaseFile))

        val reader = ConfigurationStoreFactory()
        assertNotSame(writer, reader)
        opened(reader.open(location)).use { store ->
            val load = store.loadAll()
            assertEquals(0, load.skipped.size)
            val restored = load.configurations.single()
            assertEquals(saved.id, restored.id)
            assertEquals(saved.name, restored.name)
            assertEquals(saved.algorithmId, restored.algorithmId)
            assertEquals(saved.parameters.values, restored.parameters.values)
            val secret = assertInstanceOf(KeyMaterial.Symmetric::class.java, restored.keyMaterial).secret
            assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), secret.bytes)
            assertEquals(KeyFormat.RAW_HEX, secret.representation)
            assertNotNull(store.findById(saved.id))
        }
    }

    private fun opened(outcome: OpenOutcome): ConfigurationStore =
        assertInstanceOf(OpenOutcome.Opened::class.java, outcome).store

    private fun symmetricConfiguration(): Configuration {
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        return Configuration(
            id = ConfigurationId.random(),
            name = "shared-store-aes",
            description = "written by the shaded JAR",
            category = OperationCategory.SYMMETRIC_CIPHER,
            algorithmId = "AES/GCM/NoPadding",
            parameters = ParameterValues(mapOf("tagBits" to ParameterValue.Integer(128))),
            keyId = "key-shared",
            keyMaterial = KeyMaterial.Symmetric(
                secret = SecretMaterial(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), KeyFormat.RAW_HEX),
                bitLength = 64
            ),
            createdAt = now,
            modifiedAt = now
        )
    }
}
