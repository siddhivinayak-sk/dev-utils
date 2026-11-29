package com.sk.devutils.app

import com.sk.cryptoutils.mcp.McpSettings
import com.sk.cryptoutils.persist.store.McpPersistedState
import com.sk.cryptoutils.persist.store.McpSettingsStore
import java.sql.Connection

interface McpControlStore {
    fun load(): McpPersistedState

    fun save(settings: McpSettings, enabled: Boolean)
}

class InMemoryMcpControlStore(
    private var state: McpPersistedState = McpPersistedState(null, false, emptyMap())
) : McpControlStore {

    @Synchronized
    override fun load(): McpPersistedState = state

    @Synchronized
    override fun save(settings: McpSettings, enabled: Boolean) {
        state = state.copy(settings = settings, enabled = enabled)
    }
}

class PersistentMcpControlStore(private val store: McpSettingsStore) : McpControlStore {

    constructor(connection: Connection) : this(McpSettingsStore(connection))

    override fun load(): McpPersistedState = store.load()

    override fun save(settings: McpSettings, enabled: Boolean) = store.saveSettings(settings, enabled)
}
