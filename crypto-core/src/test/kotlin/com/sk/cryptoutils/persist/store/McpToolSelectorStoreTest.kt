package com.sk.cryptoutils.persist.store

import kotlin.io.path.createTempDirectory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class McpToolSelectorStoreTest {

    private fun withStore(block: (McpToolSelectorStore) -> Unit) {
        val location = StorageDirectory.locationIn(createTempDirectory("selector-db").resolve("store"))
        val result = DatabaseBootstrap(appVersion = "test").open(location)
        try {
            block(McpToolSelectorStore(result.connection))
        } finally {
            result.connection.close()
        }
    }

    @Test
    fun defaultsWhenNothingSaved() {
        withStore { store ->
            val state = store.load()
            assertEquals("custom", state.activeProfile)
            assertTrue(state.fileAllowList.isEmpty())
            assertTrue(state.hostAllowList.isEmpty())
            assertEquals(1_048_576L, state.maxResultBytes)
            assertFalse(state.allowPrivateAddresses)
        }
    }

    @Test
    fun savedValuesRoundTripAndListsAreReplaced() {
        withStore { store ->
            store.saveProfile("pdf")
            store.saveFileAllowList(listOf("C:/a", "C:/b"))
            store.saveFileAllowList(listOf("C:/c"))
            store.saveHostAllowList(listOf("*.example.com", "api.test"))
            store.saveMaxResultBytes(2048L)
            store.saveAllowPrivateAddresses(true)
            store.saveToolState("some_tool", true)

            val state = store.load()
            assertEquals("pdf", state.activeProfile)
            assertEquals(listOf("C:/c"), state.fileAllowList)
            assertEquals(listOf("*.example.com", "api.test"), state.hostAllowList)
            assertEquals(2048L, state.maxResultBytes)
            assertTrue(state.allowPrivateAddresses)
            assertEquals(true, state.toolStates["some_tool"])
        }
    }
}
