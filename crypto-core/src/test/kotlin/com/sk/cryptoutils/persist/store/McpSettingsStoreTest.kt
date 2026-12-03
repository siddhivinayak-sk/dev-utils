package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.mcp.McpSettings
import java.nio.file.Path
import java.sql.Connection
import kotlin.io.path.createTempDirectory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class McpSettingsStoreTest {

    @Test
    fun loadReturnsEmptyStateWhenNothingPersisted() {
        withConnection { connection ->
            val state = McpSettingsStore(connection).load()
            assertNull(state.settings)
            assertFalse(state.enabled)
            assertTrue(state.toolStates.isEmpty())
        }
    }

    @Test
    fun savedSettingsAndEnabledStateRoundTrip() {
        withConnection { connection ->
            val store = McpSettingsStore(connection)
            val settings = McpSettings(bindAddress = "0.0.0.0", port = 4100, endpointPath = "/bridge")
            store.saveSettings(settings, enabled = true)

            val state = store.load()
            assertEquals("0.0.0.0", state.settings?.bindAddress)
            assertEquals(4100, state.settings?.port)
            assertEquals("/bridge", state.settings?.endpointPath)
            assertTrue(state.enabled)
        }
    }

    @Test
    fun savingSettingsAgainReplacesSingleRow() {
        withConnection { connection ->
            val store = McpSettingsStore(connection)
            store.saveSettings(McpSettings(port = 3001), enabled = true)
            store.saveSettings(McpSettings(port = 3002), enabled = false)

            val state = store.load()
            assertEquals(3002, state.settings?.port)
            assertFalse(state.enabled)
        }
    }

    @Test
    fun toolStatesRoundTripAndUpdate() {
        withConnection { connection ->
            val store = McpSettingsStore(connection)
            store.saveToolStates(mapOf("hash" to true, "encode" to false))
            store.saveToolState("hash", false)

            val states = store.load().toolStates
            assertEquals(false, states["hash"])
            assertEquals(false, states["encode"])
            assertEquals(2, states.size)
        }
    }

    @Test
    fun savingManyToolStatesCommitsOnceAndKeepsAutoCommit() {
        withConnection { connection ->
            val store = McpSettingsStore(connection)
            val states = (1..TOOL_COUNT).associate { "tool_$it" to (it % 2 == 0) }
            store.saveToolStates(states)
            assertTrue(connection.autoCommit)
            assertEquals(states, store.load().toolStates)
            store.saveToolStates(states.mapValues { !it.value })
            assertEquals(states.mapValues { !it.value }, store.load().toolStates)
        }
    }

    private fun withConnection(block: (Connection) -> Unit) {
        val location = StorageDirectory.locationIn(tempDirectory())
        val bootstrap = DatabaseBootstrap(appVersion = "test")
        bootstrap.open(location).connection.use(block)
    }

    private fun tempDirectory(): Path =
        createTempDirectory("crypto-utils-mcp-store").resolve("store")

    private companion object {
        const val TOOL_COUNT = 73
    }
}
