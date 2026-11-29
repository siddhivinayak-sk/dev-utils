package com.sk.cryptoutils.persist.store

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class StoreLockAndMigrationTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun secondOpenReturnsLockConflictNamingThePath() {
        val location = StorageDirectory.locationIn(tempDir.resolve("store"))
        val factory = ConfigurationStoreFactory(DatabaseBootstrap(appVersion = "test"))

        val first = factory.open(location)
        assertInstanceOf(OpenOutcome.Opened::class.java, first)

        (first as OpenOutcome.Opened).store.use {
            val second = factory.open(location)
            val conflict = assertInstanceOf(OpenOutcome.LockConflict::class.java, second)
            assertEquals(location.databaseFile, conflict.databaseFile)
            val fileName = location.databaseFile.fileName.toString()
            assertTrue(conflict.message.contains(fileName))
        }
    }

    @Test
    fun olderSchemaIsBackedUpMigratedAndDataPreserved() {
        val location = StorageDirectory.locationIn(tempDir.resolve("store"))
        val bootstrap = DatabaseBootstrap(appVersion = "test")

        bootstrap.open(location).use { created ->
            assertEquals(SchemaOutcome.CREATED, created.outcome)
            seedToolState(created)
            downgradeSchemaVersion(created)
        }

        bootstrap.open(location).use { migrated ->
            assertEquals(SchemaOutcome.MIGRATED, migrated.outcome)
            assertEquals(SchemaMigrator.CURRENT_SCHEMA_VERSION, migrated.schemaVersion)
            assertFalse(migrated.readOnly)

            val backup = migrated.backupFile
            assertNotNull(backup)
            assertTrue(Files.exists(backup!!))
            assertTrue(backup.fileName.toString().contains(".backup-"))

            assertEquals(SchemaMigrator.CURRENT_SCHEMA_VERSION, storedVersion(migrated))
            assertTrue(hasToolState(migrated))
        }
    }

    @Test
    fun newerSchemaOpensReadOnly() {
        val location = StorageDirectory.locationIn(tempDir.resolve("store"))
        val bootstrap = DatabaseBootstrap(appVersion = "test")

        bootstrap.open(location).use { created ->
            upgradeSchemaVersion(created, SchemaMigrator.CURRENT_SCHEMA_VERSION + 1)
        }

        bootstrap.open(location).use { reopened ->
            assertEquals(SchemaOutcome.OPENED_READ_ONLY, reopened.outcome)
            assertTrue(reopened.readOnly)
            assertEquals(SchemaMigrator.CURRENT_SCHEMA_VERSION + 1, reopened.schemaVersion)
        }
    }

    private fun seedToolState(result: BootstrapResult) {
        result.connection.createStatement().use { statement ->
            statement.execute(
                "INSERT INTO mcp_tool_state (tool_name, enabled) VALUES ('survivor', true)"
            )
        }
    }

    private fun hasToolState(result: BootstrapResult): Boolean {
        result.connection.createStatement().use { statement ->
            statement.executeQuery(
                "SELECT COUNT(*) FROM mcp_tool_state WHERE tool_name = 'survivor'"
            ).use { rows ->
                return rows.next() && rows.getInt(1) == 1
            }
        }
    }

    private fun downgradeSchemaVersion(result: BootstrapResult) {
        setSchemaVersion(result, 0)
    }

    private fun upgradeSchemaVersion(result: BootstrapResult, version: Int) {
        setSchemaVersion(result, version)
    }

    private fun setSchemaVersion(result: BootstrapResult, version: Int) {
        result.connection.createStatement().use { statement ->
            statement.execute("UPDATE schema_meta SET schema_version = $version WHERE id = 1")
        }
    }

    private fun storedVersion(result: BootstrapResult): Int {
        result.connection.createStatement().use { statement ->
            statement.executeQuery(
                "SELECT schema_version FROM schema_meta WHERE id = 1"
            ).use { rows ->
                rows.next()
                return rows.getInt(1)
            }
        }
    }

    private fun BootstrapResult.use(block: (BootstrapResult) -> Unit) {
        try {
            block(this)
        } finally {
            connection.close()
        }
    }
}
