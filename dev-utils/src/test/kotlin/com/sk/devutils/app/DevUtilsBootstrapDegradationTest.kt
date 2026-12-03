package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.persist.store.ConfigurationStoreFactory
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.cryptoutils.persist.store.UnavailableConfigurationStore
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.RestoreOutcome
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.encoding.Base64Tool
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.file.Files
import java.sql.SQLException
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeAll

class DevUtilsBootstrapDegradationTest {

    @AfterTest
    fun releaseLog() {
        AppLogger.shutdown()
    }

    @Test
    fun `native library failure builds a context whose non-store utilities run`() {
        val location = newLocation()
        val failure = UnsatisfiedLinkError("no duckdb_java in java.library.path")
        degraded(location, failure).assemble().use { context ->
            assertNull(context.database)
            assertIs<UnavailableConfigurationStore>(context.configurationStore)
            assertFalse(context.configurationStoreAvailable)
            assertSame(failure, context.configurationStoreFailure)
            assertNull(context.interceptionCa)
            assertFalse(context.readOnly)
            assertFalse(context.mcpController.enabled)
            assertFalse(Files.exists(location.databaseFile))
            assertEquals(RestoreOutcome.FRESH, context.session.outcome)
            assertEquals(SessionPolicy().emptySession(), context.session.state)
            assertEquals(27 + 5 + 14 + CryptoUtilityCatalog.tools.size + CryptoUtilityCatalog.standaloneIds.size, context.registry.size)

            val restore = context.restoreTabs()
            assertEquals(listOf(SessionPolicy.DEFAULT_EMPTY_TAB_UTILITY_ID), restore.tabs.map { it.utilityId })

            val outcome = context.executor.run(context.registry.get(Base64Tool.ID), request("hello world"))
            val succeeded = assertIs<UtilityOutcome.Succeeded>(outcome)
            assertEquals("aGVsbG8gd29ybGQ=", String(succeeded.result.output, Charsets.UTF_8))
        }
    }

    @Test
    fun `native library failure raises the configuration store error notice`() {
        val location = newLocation()
        degraded(location, UnsatisfiedLinkError("no duckdb")).assemble().use { context ->
            val logs = location.directory.resolve(DevUtilsBootstrap.LOGS_DIRECTORY).toAbsolutePath().toString()
            val notice = context.startupErrorNotices().single()
            assertEquals(FailureKind.RESOURCE, notice.kind)
            assertNull(notice.position)
            assertEquals(Messages.text("error.resource.store.unavailable.message", logs), notice.message)
            assertEquals(Messages.text("error.resource.store.unavailable.remediation", logs), notice.remediation)
            assertContains(notice.remediation, logs)
        }
    }

    @Test
    fun `sql failure caused by a linkage error also degrades`() {
        val linkage = NoClassDefFoundError("Could not initialize class org.duckdb.DuckDBNative")
        val factory = ConfigurationStoreFactory { throw SQLException("driver failed", linkage) }
        DevUtilsBootstrap(newLocation(), storeFactory = factory).assemble().use { context ->
            assertSame(linkage, context.configurationStoreFailure)
            assertEquals(1, context.startupErrorNotices().size)
        }
    }

    @Test
    fun `native library failure is written to the user data log`() {
        val location = newLocation()
        AppLogger.shutdown()
        val bootstrap = degraded(location, UnsatisfiedLinkError("no duckdb_java"))
        bootstrap.prepareStorage()
        bootstrap.assemble().use { }
        AppLogger.shutdown()
        val log = Files.readString(location.directory.resolve(DevUtilsBootstrap.LOGS_DIRECTORY).resolve("crypto-utils.0.log"))
        assertContains(log, "outcome=native-library-unavailable")
        assertContains(log, "error=java.lang.UnsatisfiedLinkError")
        assertContains(log, "fallback=in-memory-session")
        assertContains(log, "schema=UNAVAILABLE")
    }

    @Test
    fun `opened store raises no error notice`() {
        DevUtilsBootstrap(newLocation()).assemble().use { context ->
            assertTrue(context.configurationStoreAvailable)
            assertNull(context.configurationStoreFailure)
            assertEquals(emptyList(), context.startupErrorNotices())
        }
    }

    @Test
    fun `locked database still fails start-up with the locked failure`() {
        val location = newLocation()
        DevUtilsBootstrap(location).assemble().use {
            val failure = assertFailsWith<StartupFailure> { DevUtilsBootstrap(location).assemble() }
            assertEquals(StartupFailureKind.DATABASE_LOCKED, failure.kind)
            assertEquals(3, failure.exitCode)
            val file = location.databaseFile.toAbsolutePath().toString()
            assertEquals(Messages.text("startup.error.locked", file), failure.userMessage)
        }
    }

    @Test
    fun `corrupt database still fails start-up with the corrupt failure`() {
        val location = newLocation()
        StorageDirectory.prepare(location.directory)
        Files.write(location.databaseFile, byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        val failure = assertFailsWith<StartupFailure> { DevUtilsBootstrap(location).assemble() }
        assertEquals(StartupFailureKind.DATABASE_CORRUPT, failure.kind)
        assertEquals(4, failure.exitCode)
        val file = location.databaseFile.toAbsolutePath().toString()
        assertEquals(Messages.text("startup.error.corrupt", file), failure.userMessage)
    }

    @Test
    fun `other database failures still fail start-up with the database failure`() {
        val location = newLocation()
        val io = SQLException("disk I/O error")
        val failure = assertFailsWith<StartupFailure> {
            DevUtilsBootstrap(location, storeFactory = ConfigurationStoreFactory { throw io }).assemble()
        }
        assertEquals(StartupFailureKind.DATABASE_FAILED, failure.kind)
        assertSame(io, failure.cause)
    }

    private fun degraded(location: DatabaseLocation, failure: Throwable): DevUtilsBootstrap =
        DevUtilsBootstrap(location, storeFactory = ConfigurationStoreFactory { throw failure })

    private fun request(text: String) = UtilityRequest(
        text.toByteArray(Charsets.UTF_8),
        null,
        emptyMap(),
        Charsets.UTF_8,
        CancellationToken.NEVER,
        ProgressSink.IGNORED
    )

    private fun newLocation(): DatabaseLocation =
        StorageDirectory.locationIn(createTempDirectory("dev-utils-degradation").resolve("store"))

    companion object {
        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
