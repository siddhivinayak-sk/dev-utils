package com.sk.cryptoutils.persist.store

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DatabaseBootstrapTest {

    private val expectedTables = setOf(
        "schema_meta",
        "configuration",
        "configuration_secret",
        "secret_protection_meta",
        "mcp_settings",
        "mcp_tool_state",
        "ui_settings",
        "note",
        "note_secret",
        "note_tag",
        "mcp_tool_selector_profile",
        "mcp_file_allow_list",
        "mcp_host_allow_list",
        "mcp_server_limits"
    )

    @Test
    fun freshOpenCreatesSchemaAndRecordsVersion() {
        val location = StorageDirectory.locationIn(tempDirectory())
        val bootstrap = DatabaseBootstrap(appVersion = "test")

        bootstrap.open(location).use { result ->
            assertEquals(SchemaOutcome.CREATED, result.outcome)
            assertEquals(SchemaMigrator.CURRENT_SCHEMA_VERSION, result.schemaVersion)
            assertFalse(result.readOnly)
            assertEquals(expectedTables, tableNames(result))
        }
    }

    @Test
    fun secondOpenReportsCurrentSchema() {
        val location = StorageDirectory.locationIn(tempDirectory())
        val bootstrap = DatabaseBootstrap(appVersion = "test")

        bootstrap.open(location).use { }
        bootstrap.open(location).use { result ->
            assertEquals(SchemaOutcome.CURRENT, result.outcome)
            assertEquals(SchemaMigrator.CURRENT_SCHEMA_VERSION, result.schemaVersion)
        }
    }

    @Test
    fun olderSchemaIsBackedUpAndMigrated() {
        val location = StorageDirectory.locationIn(tempDirectory())
        val bootstrap = DatabaseBootstrap(appVersion = "test")

        bootstrap.open(location).use { result ->
            downgradeSchemaVersion(result)
        }

        bootstrap.open(location).use { result ->
            assertEquals(SchemaOutcome.MIGRATED, result.outcome)
            assertEquals(SchemaMigrator.CURRENT_SCHEMA_VERSION, result.schemaVersion)
            assertTrue(result.backupFile != null && Files.exists(result.backupFile))
        }
    }

    private fun downgradeSchemaVersion(result: BootstrapResult) {
        result.connection.createStatement().use { statement ->
            statement.execute("UPDATE schema_meta SET schema_version = 0 WHERE id = 1")
        }
    }

    private fun tableNames(result: BootstrapResult): Set<String> {
        val names = mutableSetOf<String>()
        result.connection.createStatement().use { statement ->
            statement.executeQuery("SELECT table_name FROM information_schema.tables").use { rows ->
                while (rows.next()) {
                    names.add(rows.getString(1))
                }
            }
        }
        return names.intersect(expectedTables)
    }

    private fun tempDirectory(): Path =
        createTempDirectory("crypto-utils-db").resolve("store")

    private fun BootstrapResult.use(block: (BootstrapResult) -> Unit) {
        try {
            block(this)
        } finally {
            connection.close()
        }
    }
}
