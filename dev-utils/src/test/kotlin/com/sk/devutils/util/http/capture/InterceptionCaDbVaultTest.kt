package com.sk.devutils.util.http.capture

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.persist.DbSecretVault
import com.sk.devutils.persist.SessionSchema
import com.sk.devutils.persist.StoreTestDatabase
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import kotlin.io.path.name
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InterceptionCaDbVaultTest {

    private val directory: Path = Files.createTempDirectory("interception-ca-db")

    @AfterTest
    fun tearDown() {
        directory.toFile().deleteRecursively()
    }

    @Test
    fun lifecycleRunsEndToEndAgainstTheDatabaseVault() {
        withDatabase { connection, protection ->
            val ca = authority(connection, protection)
            assertFalse(ca.exists())

            val first = ca.generate(true)

            assertTrue(ca.exists())
            assertEquals(1, keyRows(connection))
            assertEquals(listOf(InterceptionCa.CERTIFICATE_FILE), files())
            assertNotNull(ca.leafContext("localhost"))

            val second = ca.regenerate(true)

            assertNotEquals(first.serialNumber, second.serialNumber)
            assertEquals(1, keyRows(connection))
            assertNotNull(ca.leafContext("api.example.test"))

            ca.delete(true)

            assertFalse(ca.exists())
            assertNull(ca.certificate())
            assertEquals(0, keyRows(connection))
            assertTrue(files().isEmpty())
        }
    }

    @Test
    fun keyIsRestoredFromTheDatabaseByANewInstance() {
        withDatabase { connection, protection ->
            val certificate = authority(connection, protection).also { it.generate(true) }.certificate()

            val restored = authority(connection, protection)

            assertTrue(restored.exists())
            assertEquals(certificate, restored.certificate())
            assertNotNull(restored.leafContext("localhost"))
        }
    }

    @Test
    fun noPrivateKeyIsWrittenToAFile() {
        withDatabase { connection, protection ->
            authority(connection, protection).generate(true)

            val text = Files.list(directory).use { stream -> stream.map { Files.readString(it) }.toList() }.joinToString()

            assertContains(text, "BEGIN CERTIFICATE")
            assertFalse(text.contains("PRIVATE KEY"))
        }
    }

    @Test
    fun lockedMasterPasswordRefusesGenerateAndKeepsAnExistingCaIntact() {
        withDatabase { connection, protection ->
            protection.enable(PASSWORD.toCharArray())
            val ca = authority(connection, protection)
            val certificate = ca.generate(true)
            assertEquals("AESGCM", protectionOfKey(connection))
            protection.lock()

            val fresh = authority(connection, protection)
            val existsFailure = assertFailsWith<InterceptionCaException> { fresh.exists() }
            val regenerateFailure = assertFailsWith<InterceptionCaException> { fresh.regenerate(true) }
            val leafFailure = assertFailsWith<InterceptionCaException> { fresh.leafContext("localhost") }

            listOf(existsFailure, regenerateFailure, leafFailure).forEach {
                assertContains(it.message.orEmpty(), "master password is locked")
            }
            assertEquals(certificate, fresh.certificate())
            assertEquals(listOf(InterceptionCa.CERTIFICATE_FILE), files())

            protection.unlock(PASSWORD.toCharArray())
            assertTrue(authority(connection, protection).exists())
            assertNotNull(authority(connection, protection).leafContext("localhost"))
        }
    }

    @Test
    fun lockedMasterPasswordRefusesFirstGenerationWithoutLeavingFiles() {
        withDatabase { connection, protection ->
            protection.enable(PASSWORD.toCharArray())
            protection.lock()
            val ca = authority(connection, protection)

            val failure = assertFailsWith<InterceptionCaException> { ca.generate(true) }

            assertContains(failure.message.orEmpty(), "master password is locked")
            assertNull(ca.certificate())
            assertTrue(files().isEmpty())
            assertEquals(0, keyRows(connection))
        }
    }

    @Test
    fun readOnlyDatabaseRefusesGenerateWithAClearMessage() {
        withDatabase { connection, protection ->
            val vault = DbSecretVault(connection, protection, readOnlyReason = "written by a newer version")
            val ca = InterceptionCa(directory, vault, hostName = { "box" })

            val failure = assertFailsWith<InterceptionCaException> { ca.generate(true) }

            assertContains(failure.message.orEmpty(), "read-only")
            assertTrue(files().isEmpty())
        }
    }

    @Test
    fun enablingMasterPasswordSealsAnExistingKeyAndTheCaKeepsWorking() {
        withDatabase { connection, protection ->
            val ca = authority(connection, protection)
            ca.generate(true)
            assertEquals("PLAINTEXT", protectionOfKey(connection))

            protection.enable(PASSWORD.toCharArray())

            assertEquals("AESGCM", protectionOfKey(connection))
            assertTrue(authority(connection, protection).exists())
            assertNotNull(authority(connection, protection).leafContext("localhost"))
        }
    }

    @Test
    fun proxyStartReportsALockedMasterPasswordWhenInterceptionIsRequested() {
        withDatabase { connection, protection ->
            protection.enable(PASSWORD.toCharArray())
            authority(connection, protection).generate(true)
            protection.lock()
            val config = CaptureProxyConfig(
                port = 0,
                interceptHttps = true,
                interceptionConfirmed = true,
                legalNoticeAcknowledged = true
            )
            val proxy = CaptureProxyServer(config, authority(connection, protection))

            val failure = assertFailsWith<CaptureProxyException> { proxy.start() }

            assertContains(failure.message.orEmpty(), "master password is locked")
            assertFalse(proxy.isRunning)
        }
    }

    private fun authority(connection: Connection, protection: DbSecretProtectionService): InterceptionCa =
        InterceptionCa(directory, DbSecretVault(connection, protection), hostName = { "box" })

    private fun withDatabase(block: (Connection, DbSecretProtectionService) -> Unit) {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            SessionSchema().apply(connection)
            val protection = DbSecretProtectionService(
                connection,
                sleeper = BackOffSleeper { },
                tables = listOf(SecretTable.CONFIGURATION, DbSecretVault.TABLE)
            )
            block(connection, protection)
        }
    }

    private fun files(): List<String> = Files.list(directory).use { stream -> stream.map { it.name }.toList() }

    private fun keyRows(connection: Connection): Int = query(connection, "SELECT count(*) FROM http_vault_secret").toInt()

    private fun protectionOfKey(connection: Connection): String =
        query(connection, "SELECT protection FROM http_vault_secret")

    private fun query(connection: Connection, sql: String): String =
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { result ->
                result.next()
                result.getString(1)
            }
        }

    private companion object {
        const val PASSWORD = "correct horse battery"
    }
}
