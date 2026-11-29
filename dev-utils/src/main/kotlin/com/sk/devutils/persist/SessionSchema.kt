package com.sk.devutils.persist

import java.sql.Connection

class SessionSchema(private val resourcePath: String = RESOURCE_PATH) {

    fun apply(connection: Connection) {
        val ddl = statements()
        SqlTransaction.run(connection) {
            connection.createStatement().use { statement ->
                ddl.forEach { statement.execute(it) }
            }
        }
    }

    fun statements(): List<String> =
        loadScript().split(STATEMENT_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun loadScript(): String {
        val stream = SessionSchema::class.java.getResourceAsStream(resourcePath)
            ?: throw IllegalStateException("Missing schema resource $resourcePath")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    companion object {
        const val RESOURCE_PATH: String = "/db/session-schema.sql"
        private const val STATEMENT_SEPARATOR = ";"
    }
}

internal object SqlTransaction {

    fun <T> run(connection: Connection, block: () -> T): T {
        val previousAutoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            val result = block()
            connection.commit()
            return result
        } catch (failure: Exception) {
            connection.rollback()
            throw failure
        } finally {
            connection.autoCommit = previousAutoCommit
        }
    }
}
