package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.mcp.McpSettings
import java.sql.Connection

data class McpPersistedState(
    val settings: McpSettings?,
    val enabled: Boolean,
    val toolStates: Map<String, Boolean>
)

class McpSettingsStore(private val connection: Connection) {

    fun load(): McpPersistedState {
        val settings = loadSettings()
        return McpPersistedState(settings?.first, settings?.second ?: false, loadToolStates())
    }

    fun saveSettings(settings: McpSettings, enabled: Boolean) {
        val updated = updateSettings(settings, enabled)
        if (updated == 0) {
            insertSettings(settings, enabled)
        }
    }

    fun saveToolState(toolName: String, enabled: Boolean) {
        val updated = updateToolState(toolName, enabled)
        if (updated == 0) {
            insertToolState(toolName, enabled)
        }
    }

    fun saveToolStates(states: Map<String, Boolean>) {
        val previousAutoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            for ((name, enabled) in states) {
                saveToolState(name, enabled)
            }
            connection.commit()
        } catch (failure: Exception) {
            connection.rollback()
            throw failure
        } finally {
            connection.autoCommit = previousAutoCommit
        }
    }

    private fun loadSettings(): Pair<McpSettings, Boolean>? {
        connection.prepareStatement(SELECT_SETTINGS).use { statement ->
            statement.executeQuery().use { rows ->
                if (!rows.next()) return null
                val settings = McpSettings(
                    bindAddress = rows.getString("bind_address"),
                    port = rows.getInt("port"),
                    endpointPath = rows.getString("endpoint_path")
                )
                return settings to rows.getBoolean("enabled")
            }
        }
    }

    private fun loadToolStates(): Map<String, Boolean> {
        val states = LinkedHashMap<String, Boolean>()
        connection.prepareStatement(SELECT_TOOL_STATES).use { statement ->
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    states[rows.getString("tool_name")] = rows.getBoolean("enabled")
                }
            }
        }
        return states
    }

    private fun updateSettings(settings: McpSettings, enabled: Boolean): Int {
        connection.prepareStatement(UPDATE_SETTINGS).use { statement ->
            statement.setBoolean(1, enabled)
            statement.setString(2, settings.bindAddress)
            statement.setInt(3, settings.port)
            statement.setString(4, settings.endpointPath)
            return statement.executeUpdate()
        }
    }

    private fun insertSettings(settings: McpSettings, enabled: Boolean) {
        connection.prepareStatement(INSERT_SETTINGS).use { statement ->
            statement.setBoolean(1, enabled)
            statement.setString(2, settings.bindAddress)
            statement.setInt(3, settings.port)
            statement.setString(4, settings.endpointPath)
            statement.executeUpdate()
        }
    }

    private fun updateToolState(toolName: String, enabled: Boolean): Int {
        connection.prepareStatement(UPDATE_TOOL_STATE).use { statement ->
            statement.setBoolean(1, enabled)
            statement.setString(2, toolName)
            return statement.executeUpdate()
        }
    }

    private fun insertToolState(toolName: String, enabled: Boolean) {
        connection.prepareStatement(INSERT_TOOL_STATE).use { statement ->
            statement.setString(1, toolName)
            statement.setBoolean(2, enabled)
            statement.executeUpdate()
        }
    }

    companion object {
        private const val SELECT_SETTINGS =
            "SELECT enabled, bind_address, port, endpoint_path FROM mcp_settings WHERE id = 1"
        private const val UPDATE_SETTINGS =
            "UPDATE mcp_settings SET enabled = ?, bind_address = ?, port = ?, " +
                "endpoint_path = ? WHERE id = 1"
        private const val INSERT_SETTINGS =
            "INSERT INTO mcp_settings (id, enabled, bind_address, port, endpoint_path) " +
                "VALUES (1, ?, ?, ?, ?)"
        private const val SELECT_TOOL_STATES =
            "SELECT tool_name, enabled FROM mcp_tool_state ORDER BY tool_name"
        private const val UPDATE_TOOL_STATE =
            "UPDATE mcp_tool_state SET enabled = ? WHERE tool_name = ?"
        private const val INSERT_TOOL_STATE =
            "INSERT INTO mcp_tool_state (tool_name, enabled) VALUES (?, ?)"
    }
}
