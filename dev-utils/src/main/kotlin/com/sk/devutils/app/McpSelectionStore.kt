package com.sk.devutils.app

import com.sk.cryptoutils.persist.store.McpSelectorState
import com.sk.cryptoutils.persist.store.McpToolSelectorStore

interface McpSelectionStore {
    fun load(): McpSelectorState

    fun saveProfile(profile: String)

    fun saveToolStates(states: Map<String, Boolean>)

    fun saveFileAllowList(directories: List<String>)

    fun saveHostAllowList(patterns: List<String>)

    fun saveMaxResultBytes(bytes: Long)

    fun saveAllowPrivateAddresses(allowed: Boolean)
}

class InMemoryMcpSelectionStore(
    private var state: McpSelectorState = McpSelectorState(
        McpToolSelectorStore.DEFAULT_PROFILE,
        emptyList(),
        emptyList(),
        McpToolSelectorStore.DEFAULT_MAX_RESULT_BYTES,
        false,
        emptyMap()
    )
) : McpSelectionStore {

    @Synchronized
    override fun load(): McpSelectorState = state

    @Synchronized
    override fun saveProfile(profile: String) {
        state = state.copy(activeProfile = profile)
    }

    @Synchronized
    override fun saveToolStates(states: Map<String, Boolean>) {
        state = state.copy(toolStates = state.toolStates + states)
    }

    @Synchronized
    override fun saveFileAllowList(directories: List<String>) {
        state = state.copy(fileAllowList = directories)
    }

    @Synchronized
    override fun saveHostAllowList(patterns: List<String>) {
        state = state.copy(hostAllowList = patterns)
    }

    @Synchronized
    override fun saveMaxResultBytes(bytes: Long) {
        state = state.copy(maxResultBytes = bytes)
    }

    @Synchronized
    override fun saveAllowPrivateAddresses(allowed: Boolean) {
        state = state.copy(allowPrivateAddresses = allowed)
    }
}

class PersistentMcpSelectionStore(private val store: McpToolSelectorStore) : McpSelectionStore {

    override fun load(): McpSelectorState = store.load()

    override fun saveProfile(profile: String) = store.saveProfile(profile)

    override fun saveToolStates(states: Map<String, Boolean>) = store.saveToolStates(states)

    override fun saveFileAllowList(directories: List<String>) = store.saveFileAllowList(directories)

    override fun saveHostAllowList(patterns: List<String>) = store.saveHostAllowList(patterns)

    override fun saveMaxResultBytes(bytes: Long) = store.saveMaxResultBytes(bytes)

    override fun saveAllowPrivateAddresses(allowed: Boolean) = store.saveAllowPrivateAddresses(allowed)
}
