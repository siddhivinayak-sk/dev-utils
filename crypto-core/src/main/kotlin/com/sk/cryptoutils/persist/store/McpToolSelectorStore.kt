package com.sk.cryptoutils.persist.store

import java.sql.Connection

data class McpSelectorState(
    val activeProfile: String,
    val fileAllowList: List<String>,
    val hostAllowList: List<String>,
    val maxResultBytes: Long,
    val allowPrivateAddresses: Boolean,
    val toolStates: Map<String, Boolean>
)

class McpToolSelectorStore(private val connection: Connection) {

    private val toolStateStore = McpSettingsStore(connection)

    fun load(): McpSelectorState =
        McpSelectorState(
            activeProfile = loadProfile(),
            fileAllowList = loadList(SELECT_FILES),
            hostAllowList = loadList(SELECT_HOSTS),
            maxResultBytes = loadLimits().first,
            allowPrivateAddresses = loadLimits().second,
            toolStates = toolStateStore.load().toolStates
        )

    fun loadProfile(): String {
        connection.prepareStatement(SELECT_PROFILE).use { statement ->
            statement.executeQuery().use { rows ->
                return if (rows.next()) rows.getString(1) else DEFAULT_PROFILE
            }
        }
    }

    fun saveProfile(profile: String) {
        connection.prepareStatement(UPSERT_PROFILE).use { statement ->
            statement.setString(1, profile)
            statement.executeUpdate()
        }
    }

    fun loadFileAllowList(): List<String> = loadList(SELECT_FILES)

    fun saveFileAllowList(directories: List<String>) {
        replaceList(DELETE_FILES, INSERT_FILE, directories)
    }

    fun loadHostAllowList(): List<String> = loadList(SELECT_HOSTS)

    fun saveHostAllowList(patterns: List<String>) {
        replaceList(DELETE_HOSTS, INSERT_HOST, patterns)
    }

    fun loadMaxResultBytes(): Long = loadLimits().first

    fun loadAllowPrivateAddresses(): Boolean = loadLimits().second

    fun saveMaxResultBytes(bytes: Long) {
        val current = loadLimits().second
        saveLimits(bytes, current)
    }

    fun saveAllowPrivateAddresses(allowed: Boolean) {
        val current = loadLimits().first
        saveLimits(current, allowed)
    }

    fun loadToolStates(): Map<String, Boolean> = toolStateStore.load().toolStates

    fun saveToolState(toolName: String, enabled: Boolean) {
        toolStateStore.saveToolState(toolName, enabled)
    }

    fun saveToolStates(states: Map<String, Boolean>) {
        toolStateStore.saveToolStates(states)
    }

    private fun loadList(sql: String): List<String> {
        val values = ArrayList<String>()
        connection.prepareStatement(sql).use { statement ->
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    values.add(rows.getString(1))
                }
            }
        }
        return values
    }

    private fun replaceList(deleteSql: String, insertSql: String, values: List<String>) {
        val previousAutoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            connection.prepareStatement(deleteSql).use { it.executeUpdate() }
            connection.prepareStatement(insertSql).use { statement ->
                values.forEachIndexed { index, value ->
                    statement.setInt(1, index)
                    statement.setString(2, value)
                    statement.executeUpdate()
                }
            }
            connection.commit()
        } catch (failure: Exception) {
            connection.rollback()
            throw failure
        } finally {
            connection.autoCommit = previousAutoCommit
        }
    }

    private fun loadLimits(): Pair<Long, Boolean> {
        connection.prepareStatement(SELECT_LIMITS).use { statement ->
            statement.executeQuery().use { rows ->
                return if (rows.next()) {
                    rows.getLong(1) to rows.getBoolean(2)
                } else {
                    DEFAULT_MAX_RESULT_BYTES to false
                }
            }
        }
    }

    private fun saveLimits(bytes: Long, allowPrivate: Boolean) {
        connection.prepareStatement(UPSERT_LIMITS).use { statement ->
            statement.setLong(1, bytes)
            statement.setBoolean(2, allowPrivate)
            statement.executeUpdate()
        }
    }

    companion object {
        const val DEFAULT_PROFILE: String = "custom"
        const val DEFAULT_MAX_RESULT_BYTES: Long = 1_048_576L

        private const val SELECT_PROFILE =
            "SELECT active_profile FROM mcp_tool_selector_profile WHERE id = 1"
        private const val UPSERT_PROFILE =
            "INSERT INTO mcp_tool_selector_profile (id, active_profile) VALUES (1, ?) " +
                "ON CONFLICT (id) DO UPDATE SET active_profile = excluded.active_profile"
        private const val SELECT_FILES =
            "SELECT directory FROM mcp_file_allow_list ORDER BY ordinal"
        private const val DELETE_FILES = "DELETE FROM mcp_file_allow_list"
        private const val INSERT_FILE =
            "INSERT INTO mcp_file_allow_list (ordinal, directory) VALUES (?, ?)"
        private const val SELECT_HOSTS =
            "SELECT host_pattern FROM mcp_host_allow_list ORDER BY ordinal"
        private const val DELETE_HOSTS = "DELETE FROM mcp_host_allow_list"
        private const val INSERT_HOST =
            "INSERT INTO mcp_host_allow_list (ordinal, host_pattern) VALUES (?, ?)"
        private const val SELECT_LIMITS =
            "SELECT max_result_bytes, allow_private_addresses FROM mcp_server_limits WHERE id = 1"
        private const val UPSERT_LIMITS =
            "INSERT INTO mcp_server_limits (id, max_result_bytes, allow_private_addresses) " +
                "VALUES (1, ?, ?) ON CONFLICT (id) DO UPDATE SET " +
                "max_result_bytes = excluded.max_result_bytes, " +
                "allow_private_addresses = excluded.allow_private_addresses"
    }
}
