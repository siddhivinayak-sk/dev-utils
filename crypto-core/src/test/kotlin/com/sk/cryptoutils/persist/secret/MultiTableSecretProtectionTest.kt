package com.sk.cryptoutils.persist.secret

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.StorageDirectory
import java.nio.file.Path
import java.sql.Connection
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class MultiTableSecretProtectionTest {

    @TempDir
    lateinit var root: Path

    private val noSleep = BackOffSleeper { }

    @Test
    fun enableSealsRowsInEveryTable() {
        withConnection { connection ->
            createPresetTable(connection, guarded = false)
            val rows = seedBothTables(connection)
            val service = service(connection)

            service.enable(password(MASTER))

            val stored = rows.map { it to read(connection, it) }
            val salts = stored.map { (_, secret) -> assertNotNull(secret.salt); secret.salt!!.toList() }.toSet()
            assertEquals(1, salts.size)
            val nonces = stored.map { (_, secret) -> secret.nonce!!.toList() }.toSet()
            assertEquals(rows.size, nonces.size)
            for ((row, secret) in stored) {
                assertEquals(SecretProtection.AESGCM, secret.protection)
                assertEquals(SecretSealer.NONCE_LENGTH, secret.nonce!!.size)
                assertFalse(secret.bytes.contentEquals(row.plaintext))
                assertArrayEquals(row.plaintext, service.reveal(secret).bytes)
            }
        }
    }

    @Test
    fun changePasswordReSealsRowsInEveryTable() {
        withConnection { connection ->
            createPresetTable(connection, guarded = false)
            val rows = seedBothTables(connection)
            val service = service(connection)
            service.enable(password(MASTER))
            val before = rows.associateWith { read(connection, it) }

            service.changePassword(password(MASTER), password(NEXT_MASTER))

            for (row in rows) {
                val previous = before.getValue(row)
                val current = read(connection, row)
                assertEquals(SecretProtection.AESGCM, current.protection)
                assertFalse(current.bytes.contentEquals(previous.bytes))
                assertFalse(current.nonce!!.contentEquals(previous.nonce))
                assertFalse(current.salt!!.contentEquals(previous.salt))
                assertArrayEquals(row.plaintext, service.reveal(current).bytes)
            }

            val reloaded = service(connection)
            assertTrue(reloaded.enabled)
            assertThrows(WrongMasterPasswordException::class.java) { reloaded.unlock(password(MASTER)) }
            reloaded.unlock(password(NEXT_MASTER))
            for (row in rows) {
                assertArrayEquals(row.plaintext, reloaded.reveal(read(connection, row)).bytes)
            }
        }
    }

    @Test
    fun disableReturnsRowsInEveryTableToPlaintext() {
        withConnection { connection ->
            createPresetTable(connection, guarded = false)
            val rows = seedBothTables(connection)
            val service = service(connection)
            service.enable(password(MASTER))
            service.changePassword(password(MASTER), password(NEXT_MASTER))

            service.disable(password(NEXT_MASTER))

            assertFalse(service.enabled)
            assertFalse(service(connection).enabled)
            for (row in rows) {
                val stored = read(connection, row)
                assertEquals(SecretProtection.PLAINTEXT, stored.protection)
                assertArrayEquals(row.plaintext, stored.bytes)
                assertNull(stored.salt)
                assertNull(stored.nonce)
            }
        }
    }

    @Test
    fun enableFailingOnSecondTableRollsBackFirstTableAndMetadata() {
        withConnection { connection ->
            createPresetTable(connection, guarded = true)
            val first = insert(connection, SecretTable.CONFIGURATION, "primary", byteArrayOf(1, 2, 3, 4))
            val poisoned = insert(connection, PRESET_TABLE, POISON_ROLE, byteArrayOf(5, 6, 7, 8))
            val service = service(connection)

            assertThrows(Exception::class.java) { service.enable(password(MASTER)) }

            assertFalse(service.enabled)
            assertFalse(service.unlocked)
            assertFalse(service(connection).enabled)
            assertTrue(connection.autoCommit)
            for (row in listOf(first, poisoned)) {
                val stored = read(connection, row)
                assertEquals(SecretProtection.PLAINTEXT, stored.protection)
                assertArrayEquals(row.plaintext, stored.bytes)
                assertNull(stored.salt)
                assertNull(stored.nonce)
            }
        }
    }

    @Test
    fun changePasswordFailingOnSecondTableRollsBackFirstTableAndMetadata() {
        withConnection { connection ->
            createPresetTable(connection, guarded = false)
            val rows = seedBothTables(connection)
            val service = service(connection)
            service.enable(password(MASTER))
            val corrupted = rows.last { it.table == PRESET_TABLE }
            corruptSealedBytes(connection, corrupted)
            val before = rows.associateWith { read(connection, it) }

            assertThrows(Exception::class.java) {
                service.changePassword(password(MASTER), password(NEXT_MASTER))
            }

            assertTrue(service.enabled)
            assertTrue(service.unlocked)
            assertTrue(connection.autoCommit)
            for (row in rows) {
                val previous = before.getValue(row)
                val current = read(connection, row)
                assertEquals(SecretProtection.AESGCM, current.protection)
                assertArrayEquals(previous.bytes, current.bytes)
                assertArrayEquals(previous.nonce, current.nonce)
                assertArrayEquals(previous.salt, current.salt)
            }
            for (row in rows.filter { it != corrupted }) {
                assertArrayEquals(row.plaintext, service.reveal(read(connection, row)).bytes)
            }

            val reloaded = service(connection)
            assertThrows(WrongMasterPasswordException::class.java) { reloaded.unlock(password(NEXT_MASTER)) }
            reloaded.unlock(password(MASTER))
            assertArrayEquals(rows.first().plaintext, reloaded.reveal(read(connection, rows.first())).bytes)
        }
    }

    private fun service(connection: Connection): DbSecretProtectionService =
        DbSecretProtectionService(connection, sleeper = noSleep, tables = listOf(SecretTable.CONFIGURATION, PRESET_TABLE))

    private fun seedBothTables(connection: Connection): List<Row> = listOf(
        insert(connection, SecretTable.CONFIGURATION, "primary", byteArrayOf(11, 12, 13, 14)),
        insert(connection, SecretTable.CONFIGURATION, "secondary", byteArrayOf(15, 16, 17)),
        insert(connection, PRESET_TABLE, "hmacKey", byteArrayOf(21, 22, 23, 24, 25)),
        insert(connection, PRESET_TABLE, "privateKey", byteArrayOf(26, 27, 28, 29, 30, 31))
    )

    private fun createPresetTable(connection: Connection, guarded: Boolean) {
        val guard = if (guarded) ", CHECK (protection = 'PLAINTEXT' OR secret_role <> '$POISON_ROLE')" else ""
        connection.createStatement().use {
            it.execute(
                "CREATE TABLE ${PRESET_TABLE.name} (" +
                    "configuration_id UUID NOT NULL, " +
                    "secret_role VARCHAR NOT NULL, " +
                    "protection VARCHAR NOT NULL, " +
                    "secret_format VARCHAR NOT NULL, " +
                    "secret_bytes BLOB NOT NULL, " +
                    "kdf_salt BLOB, " +
                    "cipher_nonce BLOB, " +
                    "PRIMARY KEY (configuration_id, secret_role)$guard)"
            )
        }
    }

    private fun insert(connection: Connection, table: SecretTable, role: String, plaintext: ByteArray): Row {
        val row = Row(table, UUID.randomUUID().toString(), role, plaintext)
        connection.prepareStatement(
            "INSERT INTO ${table.name} " +
                "(configuration_id, secret_role, protection, secret_format, secret_bytes, kdf_salt, cipher_nonce) " +
                "VALUES (CAST(? AS UUID), ?, 'PLAINTEXT', ?, ?, NULL, NULL)"
        ).use { statement ->
            statement.setString(1, row.id)
            statement.setString(2, role)
            statement.setString(3, KeyFormat.RAW_HEX.name)
            statement.setBytes(4, plaintext.copyOf())
            statement.executeUpdate()
        }
        return row
    }

    private fun corruptSealedBytes(connection: Connection, row: Row) {
        val bytes = read(connection, row).bytes
        bytes[0] = (bytes[0].toInt() xor 1).toByte()
        connection.prepareStatement(
            "UPDATE ${row.table.name} SET secret_bytes = ? " +
                "WHERE configuration_id = CAST(? AS UUID) AND secret_role = ?"
        ).use { statement ->
            statement.setBytes(1, bytes)
            statement.setString(2, row.id)
            statement.setString(3, row.role)
            statement.executeUpdate()
        }
    }

    private fun read(connection: Connection, row: Row): StoredSecret {
        connection.prepareStatement(
            "SELECT protection, secret_format, secret_bytes, kdf_salt, cipher_nonce FROM ${row.table.name} " +
                "WHERE configuration_id = CAST(? AS UUID) AND secret_role = ?"
        ).use { statement ->
            statement.setString(1, row.id)
            statement.setString(2, row.role)
            statement.executeQuery().use { result ->
                check(result.next()) { "Secret row ${row.table.name}/${row.id}/${row.role} was not found" }
                return StoredSecret(
                    protection = SecretProtection.valueOf(result.getString("protection")),
                    format = KeyFormat.valueOf(result.getString("secret_format")),
                    bytes = result.getBytes("secret_bytes"),
                    salt = result.getBytes("kdf_salt"),
                    nonce = result.getBytes("cipher_nonce")
                )
            }
        }
    }

    private fun withConnection(block: (Connection) -> Unit) {
        val location = StorageDirectory.locationIn(root.resolve("store"))
        val connection = DatabaseBootstrap(appVersion = "test").open(location).connection
        try {
            block(connection)
        } finally {
            connection.close()
        }
    }

    private fun password(value: String): CharArray = value.toCharArray()

    private class Row(val table: SecretTable, val id: String, val role: String, val plaintext: ByteArray)

    companion object {
        private const val MASTER = "master-password-123"
        private const val NEXT_MASTER = "second-password-456"
        private const val POISON_ROLE = "poison"
        private val PRESET_TABLE = SecretTable("utility_preset_secret")
    }
}
