package com.sk.cryptoutils.persist.store

import java.sql.Connection
import java.sql.SQLException
import java.sql.Timestamp
import java.time.Instant

class SchemaMigrator {

    fun readSchemaVersion(connection: Connection): Int? =
        try {
            connection.prepareStatement(SELECT_VERSION).use { statement ->
                statement.executeQuery().use { rows ->
                    if (rows.next()) rows.getInt(1) else null
                }
            }
        } catch (ignored: SQLException) {
            null
        }

    fun applySchema(connection: Connection, appVersion: String) {
        runInTransaction(connection) {
            connection.createStatement().use { statement ->
                for (ddl in statements()) {
                    statement.execute(ddl)
                }
            }
            recordVersion(connection, appVersion)
        }
    }

    fun migrate(connection: Connection, appVersion: String) {
        applySchema(connection, appVersion)
    }

    private fun runInTransaction(connection: Connection, block: () -> Unit) {
        val previousAutoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            block()
            connection.commit()
        } catch (failure: SQLException) {
            connection.rollback()
            throw failure
        } finally {
            connection.autoCommit = previousAutoCommit
        }
    }

    private fun recordVersion(connection: Connection, appVersion: String) {
        connection.prepareStatement(UPSERT_VERSION).use { statement ->
            statement.setInt(1, CURRENT_SCHEMA_VERSION)
            statement.setString(2, appVersion)
            statement.setTimestamp(3, Timestamp.from(Instant.now()))
            statement.executeUpdate()
        }
    }

    private fun statements(): List<String> =
        loadScript().split(STATEMENT_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun loadScript(): String {
        val stream = SchemaMigrator::class.java.getResourceAsStream(SCHEMA_RESOURCE_PATH)
            ?: throw IllegalStateException("Missing schema resource $SCHEMA_RESOURCE_PATH")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 3

        private const val SCHEMA_RESOURCE_PATH = "/db/schema.sql"
        private const val STATEMENT_SEPARATOR = ";"
        private const val SELECT_VERSION =
            "SELECT schema_version FROM schema_meta WHERE id = 1"
        private const val UPSERT_VERSION =
            "INSERT INTO schema_meta (id, schema_version, app_version, created_at) " +
                "VALUES (1, ?, ?, ?) " +
                "ON CONFLICT (id) DO UPDATE SET " +
                "schema_version = excluded.schema_version, app_version = excluded.app_version"
    }
}
