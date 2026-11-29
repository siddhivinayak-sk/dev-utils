package com.sk.cryptoutils.persist.secret

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.persist.store.BootstrapResult
import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.StorageDirectory
import java.nio.file.Path
import java.sql.Connection
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SecretProtectionServiceTest {

    @TempDir
    lateinit var root: Path

    @Test
    fun protectIsPassThroughWhileDisabled() {
        withConnection { connection ->
            val service = DbSecretProtectionService(connection)
            assertFalse(service.enabled)

            val secret = SecretMaterial(byteArrayOf(1, 2, 3, 4), KeyFormat.RAW_HEX)
            val stored = service.protect(secret)

            assertEquals(SecretProtection.PLAINTEXT, stored.protection)
            assertArrayEquals(secret.bytes, stored.bytes)

            val revealed = service.reveal(stored)
            assertArrayEquals(secret.bytes, revealed.bytes)
        }
    }

    @Test
    fun enableThenRevealRoundTripsSecret() {
        withConnection { connection ->
            val service = DbSecretProtectionService(connection)
            service.enable(password(MASTER))

            assertTrue(service.enabled)
            assertTrue(service.unlocked)

            val secret = SecretMaterial(byteArrayOf(5, 6, 7, 8, 9), KeyFormat.RAW_HEX)
            val stored = service.protect(secret)

            assertEquals(SecretProtection.AESGCM, stored.protection)
            assertFalse(stored.bytes.contentEquals(secret.bytes))

            val revealed = service.reveal(stored)
            assertArrayEquals(secret.bytes, revealed.bytes)
        }
    }

    @Test
    fun wrongPasswordThrowsAndAppliesBackOff() {
        withConnection { connection ->
            val delays = mutableListOf<Long>()
            val sleeper = BackOffSleeper { delays.add(it) }
            val service = DbSecretProtectionService(connection, sleeper = sleeper)
            service.enable(password(MASTER))
            service.lock()

            assertThrows(WrongMasterPasswordException::class.java) {
                service.unlock(password("totally-wrong-pass"))
            }

            assertEquals(1, delays.size)
            assertEquals(1000L, delays.first())
            assertFalse(service.unlocked)
        }
    }

    @Test
    fun changePasswordReSealsStoredSecrets() {
        withConnection { connection ->
            val id = UUID.randomUUID().toString()
            val plaintext = byteArrayOf(11, 22, 33, 44)
            insertPlaintextSecret(connection, id, "primary", plaintext)

            val service = DbSecretProtectionService(connection)
            service.enable(password(MASTER))
            assertEquals(plaintext.toList(), reveal(service, connection, id, "primary").toList())

            service.changePassword(password(MASTER), password(NEXT_MASTER))
            assertEquals(plaintext.toList(), reveal(service, connection, id, "primary").toList())

            service.lock()
            assertThrows(WrongMasterPasswordException::class.java) {
                service.unlock(password(MASTER))
            }

            service.unlock(password(NEXT_MASTER))
            assertEquals(plaintext.toList(), reveal(service, connection, id, "primary").toList())
        }
    }

    @Test
    fun disableReturnsSecretsToPlaintext() {
        withConnection { connection ->
            val id = UUID.randomUUID().toString()
            val plaintext = byteArrayOf(50, 51, 52, 53, 54)
            insertPlaintextSecret(connection, id, "primary", plaintext)

            val service = DbSecretProtectionService(connection)
            service.enable(password(MASTER))
            assertEquals(SecretProtection.AESGCM, readStored(connection, id, "primary").protection)

            service.disable(password(MASTER))
            assertFalse(service.enabled)

            val stored = readStored(connection, id, "primary")
            assertEquals(SecretProtection.PLAINTEXT, stored.protection)
            assertArrayEquals(plaintext, stored.bytes)
        }
    }

    @Test
    fun lockRequiresUnlockBeforeReveal() {
        withConnection { connection ->
            val service = DbSecretProtectionService(connection)
            service.enable(password(MASTER))

            val secret = SecretMaterial(byteArrayOf(7, 7, 7, 7), KeyFormat.RAW_HEX)
            val stored = service.protect(secret)
            service.lock()

            assertFalse(service.unlocked)
            assertThrows(MasterPasswordLockedException::class.java) {
                service.reveal(stored)
            }

            service.unlock(password(MASTER))
            assertArrayEquals(secret.bytes, service.reveal(stored).bytes)
        }
    }

    @Test
    fun secretTableRejectsNamesThatAreNotPlainIdentifiers() {
        assertEquals("configuration_secret", SecretTable.CONFIGURATION.name)
        assertEquals("utility_preset_secret", SecretTable("utility_preset_secret").name)
        listOf("", "Configuration", "1table", "configuration_secret; DROP TABLE configuration", "a-b", "a.b")
            .forEach { name -> assertThrows(IllegalArgumentException::class.java) { SecretTable(name) } }
    }

    @Test
    fun missingSecretTableFailsEnableWithoutChangingState() {
        withConnection { connection ->
            val id = UUID.randomUUID().toString()
            insertPlaintextSecret(connection, id, "primary", byteArrayOf(4, 5, 6))
            val service = DbSecretProtectionService(
                connection,
                tables = listOf(SecretTable.CONFIGURATION, SecretTable("absent_secret"))
            )

            assertThrows(MasterPasswordStateException::class.java) { service.enable(password(MASTER)) }

            assertFalse(service.enabled)
            assertFalse(DbSecretProtectionService(connection).enabled)
            assertEquals(SecretProtection.PLAINTEXT, readStored(connection, id, "primary").protection)
        }
    }

    @Test
    fun duplicateSecretTablesAreRejected() {
        withConnection { connection ->
            assertThrows(IllegalArgumentException::class.java) {
                DbSecretProtectionService(connection, tables = listOf(SecretTable.CONFIGURATION, SecretTable.CONFIGURATION))
            }
        }
    }

    private fun reveal(
        service: DbSecretProtectionService,
        connection: Connection,
        id: String,
        role: String
    ): ByteArray = service.reveal(readStored(connection, id, role)).bytes

    private fun readStored(connection: Connection, id: String, role: String): StoredSecret {
        connection.prepareStatement(SELECT_SECRET).use { statement ->
            statement.setString(1, id)
            statement.setString(2, role)
            statement.executeQuery().use { rows ->
                check(rows.next()) { "Secret row $id/$role was not found" }
                return StoredSecret(
                    protection = SecretProtection.valueOf(rows.getString("protection")),
                    format = KeyFormat.valueOf(rows.getString("secret_format")),
                    bytes = rows.getBytes("secret_bytes"),
                    salt = rows.getBytes("kdf_salt"),
                    nonce = rows.getBytes("cipher_nonce")
                )
            }
        }
    }

    private fun insertPlaintextSecret(connection: Connection, id: String, role: String, bytes: ByteArray) {
        connection.prepareStatement(INSERT_SECRET).use { statement ->
            statement.setString(1, id)
            statement.setString(2, role)
            statement.setString(3, KeyFormat.RAW_HEX.name)
            statement.setBytes(4, bytes)
            statement.executeUpdate()
        }
    }

    private fun withConnection(block: (Connection) -> Unit) {
        val location = StorageDirectory.locationIn(root.resolve("store"))
        val result: BootstrapResult = DatabaseBootstrap(appVersion = "test").open(location)
        try {
            block(result.connection)
        } finally {
            result.connection.close()
        }
    }

    private fun password(value: String): CharArray = value.toCharArray()

    companion object {
        private const val MASTER = "master-password-123"
        private const val NEXT_MASTER = "second-password-456"

        private const val SELECT_SECRET =
            "SELECT protection, secret_format, secret_bytes, kdf_salt, cipher_nonce " +
                "FROM configuration_secret " +
                "WHERE configuration_id = CAST(? AS UUID) AND secret_role = ?"

        private const val INSERT_SECRET =
            "INSERT INTO configuration_secret " +
                "(configuration_id, secret_role, protection, secret_format, secret_bytes, kdf_salt, cipher_nonce) " +
                "VALUES (CAST(? AS UUID), ?, 'PLAINTEXT', ?, ?, NULL, NULL)"
    }
}
