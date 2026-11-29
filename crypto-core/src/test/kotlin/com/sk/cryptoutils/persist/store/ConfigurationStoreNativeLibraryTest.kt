package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.model.Configuration
import com.sk.cryptoutils.model.ConfigurationId
import java.nio.file.Path
import java.sql.SQLException
import java.time.Instant
import kotlin.io.path.createTempDirectory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConfigurationStoreNativeLibraryTest {

    private val location = StorageDirectory.locationIn(tempDirectory())

    @Test
    fun unsatisfiedLinkErrorReportsNativeLibraryUnavailable() {
        val failure = UnsatisfiedLinkError("no duckdb_java in java.library.path")
        val outcome = ConfigurationStoreFactory { throw failure }.open(location)
        val unavailable = assertInstanceOf(OpenOutcome.NativeLibraryUnavailable::class.java, outcome)
        assertSame(failure, unavailable.cause)
    }

    @Test
    fun noClassDefFoundErrorReportsNativeLibraryUnavailable() {
        val failure = NoClassDefFoundError("Could not initialize class org.duckdb.DuckDBNative")
        val outcome = ConfigurationStoreFactory { throw failure }.open(location)
        val unavailable = assertInstanceOf(OpenOutcome.NativeLibraryUnavailable::class.java, outcome)
        assertSame(failure, unavailable.cause)
    }

    @Test
    fun sqlExceptionCausedByLinkageErrorReportsNativeLibraryUnavailable() {
        val linkage = UnsatisfiedLinkError("libduckdb_java.so_linux_amd64: cannot open shared object file")
        val wrapped = SQLException("Failed to open database", RuntimeException("driver init", linkage))
        val outcome = ConfigurationStoreFactory { throw wrapped }.open(location)
        val unavailable = assertInstanceOf(OpenOutcome.NativeLibraryUnavailable::class.java, outcome)
        assertSame(linkage, unavailable.cause)
    }

    @Test
    fun sqlExceptionsWithoutLinkageCauseKeepTheirExistingOutcomes() {
        val locked = ConfigurationStoreFactory { throw SQLException("Could not set lock on file") }.open(location)
        val conflict = assertInstanceOf(OpenOutcome.LockConflict::class.java, locked)
        assertEquals(location.databaseFile, conflict.databaseFile)

        val corrupt = ConfigurationStoreFactory { throw SQLException("The file is not a valid DuckDB database file") }
            .open(location)
        assertEquals(location.databaseFile, assertInstanceOf(OpenOutcome.Corrupt::class.java, corrupt).databaseFile)

        val io = SQLException("disk I/O error", IllegalStateException("not a linkage error"))
        val failed = ConfigurationStoreFactory { throw io }.open(location)
        assertSame(io, assertInstanceOf(OpenOutcome.Failed::class.java, failed).cause)
    }

    @Test
    fun unavailableStoreReturnsEmptyReadsAndRejectsWrites() {
        val cause = UnsatisfiedLinkError("no duckdb")
        val store = UnavailableConfigurationStore(cause)
        assertEquals(SchemaMigrator.CURRENT_SCHEMA_VERSION, store.schemaVersion())
        assertEquals(0, store.loadAll().loadedCount)
        assertTrue(store.loadAll().skipped.isEmpty())
        assertNull(store.findById(ConfigurationId.random()))
        assertTrue(store.findByCategory(OperationCategory.SYMMETRIC_CIPHER).isEmpty())

        val save = assertThrows(IllegalStateException::class.java) { store.save(configuration()) }
        assertEquals(UnavailableConfigurationStore.UNAVAILABLE_MESSAGE, save.message)
        assertSame(cause, save.cause)
        val delete = assertThrows(IllegalStateException::class.java) { store.delete(ConfigurationId.random()) }
        assertSame(cause, delete.cause)

        store.close()
        store.close()
    }

    private fun configuration(): Configuration {
        val now = Instant.now()
        return Configuration(
            id = ConfigurationId.random(),
            name = "unsaved",
            description = null,
            category = OperationCategory.HASH,
            algorithmId = "SHA-256",
            parameters = ParameterValues.EMPTY,
            keyId = null,
            keyMaterial = null,
            createdAt = now,
            modifiedAt = now
        )
    }

    private fun tempDirectory(): Path =
        createTempDirectory("crypto-utils-native").resolve("store")
}
