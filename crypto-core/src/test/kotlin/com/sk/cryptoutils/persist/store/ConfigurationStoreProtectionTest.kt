package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.model.Configuration
import com.sk.cryptoutils.model.ConfigurationId
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretProtection
import java.nio.file.Path
import java.sql.Connection
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ConfigurationStoreProtectionTest {

    @TempDir
    lateinit var root: Path

    @Test
    fun enabledProtectionSealsSecretsOnSaveAndRevealsOnLoad() {
        withConnection { connection ->
            val protection = DbSecretProtectionService(connection)
            protection.enable("master-password-123".toCharArray())
            val store = ConfigurationStore(connection, secretProtection = protection)

            val saved = store.save(symmetricConfiguration())

            assertEquals(SecretProtection.AESGCM, rawProtection(connection, saved.id))
            assertFalse(rawSecretBytes(connection, saved.id).contentEquals(SECRET_BYTES))

            val loaded = store.findById(saved.id)!!
            val material = loaded.keyMaterial as KeyMaterial.Symmetric
            assertArrayEquals(SECRET_BYTES, material.secret.bytes)
        }
    }

    @Test
    fun lockedProtectionSkipsConfigurationsWithSecrets() {
        withConnection { connection ->
            val protection = DbSecretProtectionService(connection)
            protection.enable("master-password-123".toCharArray())
            val store = ConfigurationStore(connection, secretProtection = protection)
            val saved = store.save(symmetricConfiguration())

            protection.lock()

            val load = store.loadAll()
            assertEquals(0, load.loadedCount)
            assertEquals(1, load.skipped.size)
            assertEquals(saved.name, load.skipped.first().name)
        }
    }

    private fun symmetricConfiguration(): Configuration {
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        return Configuration(
            id = ConfigurationId.random(),
            name = "protected",
            description = null,
            category = OperationCategory.SYMMETRIC_CIPHER,
            algorithmId = "AES/GCM/NoPadding",
            parameters = ParameterValues.EMPTY,
            keyId = "key-protected",
            keyMaterial = KeyMaterial.Symmetric(
                secret = SecretMaterial(SECRET_BYTES.copyOf(), KeyFormat.RAW_HEX),
                bitLength = 256
            ),
            createdAt = now,
            modifiedAt = now
        )
    }

    private fun rawProtection(connection: Connection, id: ConfigurationId): SecretProtection {
        connection.prepareStatement(SELECT_PROTECTION).use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows ->
                check(rows.next()) { "Secret row for $id was not found" }
                return SecretProtection.valueOf(rows.getString("protection"))
            }
        }
    }

    private fun rawSecretBytes(connection: Connection, id: ConfigurationId): ByteArray {
        connection.prepareStatement(SELECT_BYTES).use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows ->
                check(rows.next()) { "Secret row for $id was not found" }
                return rows.getBytes("secret_bytes")
            }
        }
    }

    private fun withConnection(block: (Connection) -> Unit) {
        val location = StorageDirectory.locationIn(root.resolve("store"))
        val result = DatabaseBootstrap(appVersion = "test").open(location)
        try {
            block(result.connection)
        } finally {
            result.connection.close()
        }
    }

    companion object {
        private val SECRET_BYTES = byteArrayOf(10, 20, 30, 40, 50, 60)

        private const val SELECT_PROTECTION =
            "SELECT protection FROM configuration_secret " +
                "WHERE configuration_id = CAST(? AS UUID)"

        private const val SELECT_BYTES =
            "SELECT secret_bytes FROM configuration_secret " +
                "WHERE configuration_id = CAST(? AS UUID)"
    }
}
