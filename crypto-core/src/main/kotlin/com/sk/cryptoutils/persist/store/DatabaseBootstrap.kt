package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.app.VersionInfo
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Properties

enum class SchemaOutcome { CREATED, CURRENT, MIGRATED, OPENED_READ_ONLY }

data class BootstrapResult(
    val connection: Connection,
    val location: DatabaseLocation,
    val outcome: SchemaOutcome,
    val schemaVersion: Int,
    val supportedVersion: Int,
    val readOnly: Boolean,
    val backupFile: Path?
)

class DatabaseBootstrap(
    private val migrator: SchemaMigrator = SchemaMigrator(),
    private val appVersion: String = VersionInfo.applicationVersion
) {

    fun open(location: DatabaseLocation = StorageDirectory.defaultLocation()): BootstrapResult {
        StorageDirectory.prepare(location.directory)
        if (!Files.exists(location.databaseFile)) {
            return createFresh(location)
        }
        val storedVersion = probeVersion(location.databaseFile)
        return when {
            storedVersion == null -> createFresh(location)
            storedVersion < SchemaMigrator.CURRENT_SCHEMA_VERSION -> migrateExisting(location, storedVersion)
            storedVersion > SchemaMigrator.CURRENT_SCHEMA_VERSION -> openReadOnly(location, storedVersion)
            else -> openCurrent(location)
        }
    }

    private fun createFresh(location: DatabaseLocation): BootstrapResult {
        val connection = connect(location.databaseFile, readOnly = false)
        migrator.applySchema(connection, appVersion)
        return result(connection, location, SchemaOutcome.CREATED, SchemaMigrator.CURRENT_SCHEMA_VERSION, false, null)
    }

    private fun migrateExisting(location: DatabaseLocation, fromVersion: Int): BootstrapResult {
        val backup = backupDatabase(location)
        val connection = connect(location.databaseFile, readOnly = false)
        migrator.migrate(connection, appVersion)
        return result(connection, location, SchemaOutcome.MIGRATED, SchemaMigrator.CURRENT_SCHEMA_VERSION, false, backup)
    }

    private fun openReadOnly(location: DatabaseLocation, storedVersion: Int): BootstrapResult {
        val connection = connect(location.databaseFile, readOnly = true)
        return result(connection, location, SchemaOutcome.OPENED_READ_ONLY, storedVersion, true, null)
    }

    private fun openCurrent(location: DatabaseLocation): BootstrapResult {
        val connection = connect(location.databaseFile, readOnly = false)
        return result(connection, location, SchemaOutcome.CURRENT, SchemaMigrator.CURRENT_SCHEMA_VERSION, false, null)
    }

    private fun probeVersion(databaseFile: Path): Int? =
        connect(databaseFile, readOnly = true).use { connection ->
            migrator.readSchemaVersion(connection)
        }

    private fun backupDatabase(location: DatabaseLocation): Path {
        val stamp = BACKUP_STAMP.format(Instant.now().atOffset(ZoneOffset.UTC))
        val name = location.databaseFile.fileName.toString() + BACKUP_SUFFIX + stamp
        val backup = location.directory.resolve(name)
        Files.copy(location.databaseFile, backup, StandardCopyOption.REPLACE_EXISTING)
        return backup
    }

    private fun connect(databaseFile: Path, readOnly: Boolean): Connection {
        val properties = Properties()
        if (readOnly) {
            properties.setProperty(READ_ONLY_PROPERTY, "true")
        }
        return DriverManager.getConnection(JDBC_PREFIX + databaseFile.toAbsolutePath(), properties)
    }

    private fun result(
        connection: Connection,
        location: DatabaseLocation,
        outcome: SchemaOutcome,
        schemaVersion: Int,
        readOnly: Boolean,
        backupFile: Path?
    ): BootstrapResult =
        BootstrapResult(
            connection = connection,
            location = location,
            outcome = outcome,
            schemaVersion = schemaVersion,
            supportedVersion = SchemaMigrator.CURRENT_SCHEMA_VERSION,
            readOnly = readOnly,
            backupFile = backupFile
        )

    companion object {
        private const val JDBC_PREFIX = "jdbc:duckdb:"
        private const val READ_ONLY_PROPERTY = "duckdb.read_only"
        private const val BACKUP_SUFFIX = ".backup-"
        private val BACKUP_STAMP: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    }
}
