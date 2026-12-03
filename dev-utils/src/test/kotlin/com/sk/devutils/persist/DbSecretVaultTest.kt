package com.sk.devutils.persist

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.util.http.oauth.VaultUnavailableException
import java.sql.Connection
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DbSecretVaultTest {

    @Test
    fun valueRoundTripsAndOverwritesInPlace() {
        withVault { connection, _, vault ->
            vault.write(KEY, SECRET)
            vault.write(KEY, "second")

            assertEquals("second", vault.read(KEY))
            assertEquals(1, rows(connection).size)
            assertNull(vault.read("other"))
        }
    }

    @Test
    fun deleteRemovesTheRow() {
        withVault { connection, _, vault ->
            vault.write(KEY, SECRET)

            vault.delete(KEY)

            assertNull(vault.read(KEY))
            assertTrue(rows(connection).isEmpty())
        }
    }

    @Test
    fun valueIsSealedWhenMasterPasswordProtectionIsOnAndFollowsLockAndUnlock() {
        withVault { connection, protection, vault ->
            protection.enable(PASSWORD.toCharArray())

            vault.write(KEY, SECRET)

            val row = rows(connection).single()
            assertEquals("AESGCM", row.protection)
            assertFalse(String(row.bytes, Charsets.ISO_8859_1).contains(SECRET))
            assertEquals(SECRET, vault.read(KEY))

            protection.lock()
            val readFailure = assertFailsWith<VaultUnavailableException> { vault.read(KEY) }
            assertContains(readFailure.message.orEmpty(), "master password is locked")
            val writeFailure = assertFailsWith<VaultUnavailableException> { vault.write(KEY, "replacement") }
            assertContains(writeFailure.message.orEmpty(), "master password is locked")
            assertEquals("AESGCM", rows(connection).single().protection)

            protection.unlock(PASSWORD.toCharArray())
            assertEquals(SECRET, vault.read(KEY))
        }
    }

    @Test
    fun deleteWorksWhileLockedWithoutRevealingTheValue() {
        withVault { connection, protection, vault ->
            protection.enable(PASSWORD.toCharArray())
            vault.write(KEY, SECRET)
            protection.lock()

            vault.delete(KEY)

            assertTrue(rows(connection).isEmpty())
        }
    }

    @Test
    fun existingValueIsResealedWhenProtectionIsEnabledChangedAndDisabled() {
        withVault { connection, protection, vault ->
            vault.write(KEY, SECRET)
            assertEquals("PLAINTEXT", rows(connection).single().protection)

            protection.enable(PASSWORD.toCharArray())
            assertEquals("AESGCM", rows(connection).single().protection)
            assertEquals(SECRET, vault.read(KEY))

            val before = rows(connection).single().bytes.toList()
            protection.changePassword(PASSWORD.toCharArray(), OTHER_PASSWORD.toCharArray())
            assertTrue(rows(connection).single().bytes.toList() != before)
            assertEquals(SECRET, vault.read(KEY))

            protection.disable(OTHER_PASSWORD.toCharArray())
            assertEquals("PLAINTEXT", rows(connection).single().protection)
            assertEquals(SECRET, vault.read(KEY))
        }
    }

    @Test
    fun readOnlyDatabaseRefusesChangesWithAClearMessageAndStillReads() {
        withVault { connection, protection, writable ->
            writable.write(KEY, SECRET)
            val readOnly = DbSecretVault(connection, protection, readOnlyReason = "written by a newer version")

            val write = assertFailsWith<VaultUnavailableException> { readOnly.write(KEY, "replacement") }
            val delete = assertFailsWith<VaultUnavailableException> { readOnly.delete(KEY) }

            assertContains(write.message.orEmpty(), "read-only")
            assertContains(delete.message.orEmpty(), "written by a newer version")
            assertEquals(SECRET, readOnly.read(KEY))
        }
    }

    @Test
    fun closedConnectionReportsTheDatabaseAsUnavailable() {
        withVault { connection, _, vault ->
            connection.close()

            val failure = assertFailsWith<VaultUnavailableException> { vault.read(KEY) }

            assertContains(failure.message.orEmpty(), "database")
        }
    }

    private fun withVault(block: (Connection, DbSecretProtectionService, DbSecretVault) -> Unit) {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            SessionSchema().apply(connection)
            val protection = DbSecretProtectionService(
                connection,
                sleeper = BackOffSleeper { },
                tables = listOf(SecretTable.CONFIGURATION, DbSecretVault.TABLE)
            )
            block(connection, protection, DbSecretVault(connection, protection))
        }
    }

    private fun rows(connection: Connection): List<Row> =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT secret_role, protection, secret_bytes FROM http_vault_secret").use { result ->
                val values = ArrayList<Row>()
                while (result.next()) values.add(Row(result.getString(1), result.getString(2), result.getBytes(3)))
                values
            }
        }

    private class Row(val role: String, val protection: String, val bytes: ByteArray)

    private companion object {
        const val KEY = "interception-ca-key"
        const val SECRET = "MIIEvQIBADANBgkqhkiG9w0BAQEFAASC-private-key-material"
        const val PASSWORD = "correct horse battery"
        const val OTHER_PASSWORD = "another long passphrase"
    }
}
