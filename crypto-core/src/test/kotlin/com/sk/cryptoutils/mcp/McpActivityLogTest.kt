package com.sk.cryptoutils.mcp

import java.time.Instant
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue

class McpActivityLogTest {

    @Test
    fun recordExposesEntriesInOrder() {
        val log = McpActivityLog()
        log.record(entry("initialize"))
        log.record(entry("tools/list"))

        val entries = log.entries()
        assertEquals(2, entries.size)
        assertEquals("initialize", entries[0].method)
        assertEquals("tools/list", entries[1].method)
    }

    @Test
    fun entriesForFiltersByMethod() {
        val log = McpActivityLog()
        log.record(entry("initialize"))
        log.record(entry("tools/call", toolName = "hash"))
        log.record(entry("tools/call", toolName = "mac"))

        assertEquals(2, log.entriesFor("tools/call").size)
        assertEquals(3, log.entriesFor(null).size)
        assertEquals(3, log.entriesFor("   ").size)
    }

    @Test
    fun methodsAreDistinct() {
        val log = McpActivityLog()
        log.record(entry("initialize"))
        log.record(entry("tools/call", toolName = "hash"))
        log.record(entry("tools/call", toolName = "mac"))

        assertEquals(listOf("initialize", "tools/call"), log.methods())
    }

    @Test
    fun clearEmptiesTheLog() {
        val log = McpActivityLog()
        log.record(entry("initialize"))
        log.clear()
        assertTrue(log.entries().isEmpty())
    }

    @Test
    fun exportTextRendersOneLinePerEntry() {
        val log = McpActivityLog()
        log.record(entry("initialize"))
        log.record(entry("tools/call", toolName = "hash"))

        val lines = log.exportText().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[1].contains("tools/call"))
        assertTrue(lines[1].contains("hash"))
    }

    @Test
    fun ringBufferEvictsOldestBeyondCapacity() {
        val log = McpActivityLog(capacity = 3)
        for (index in 1..5) {
            log.record(entry("m$index"))
        }
        val methods = log.entries().map { it.method }
        assertEquals(listOf("m3", "m4", "m5"), methods)
    }

    @Test
    fun listenerReceivesRecordAndClearCallbacks() {
        val log = McpActivityLog()
        var recorded = 0
        var cleared = 0
        log.addListener(object : McpActivityListener {
            override fun onEntryRecorded(entry: McpActivityEntry) {
                recorded++
            }

            override fun onLogCleared() {
                cleared++
            }
        })

        log.record(entry("initialize"))
        log.clear()

        assertEquals(1, recorded)
        assertEquals(1, cleared)
    }

    @Test
    fun entryCarriesNoSecretMaterialFields() {
        val forbidden = listOf("input", "payload", "plaintext", "secret", "key", "password", "material")
        val fieldNames = McpActivityEntry::class.java.declaredFields.map { it.name.lowercase() }
        val offending = fieldNames.filter { name -> forbidden.any { name.contains(it) } }
        assertTrue(offending.isEmpty(), "unexpected secret-bearing fields: $offending")
    }

    @Test
    fun recordingDetailDoesNotLeakIntoFilteredExports() {
        val log = McpActivityLog()
        log.record(entry("tools/call", toolName = "hash", detail = "bytes=3"))
        val text = log.exportText("tools/call")
        assertFalse(text.contains("plaintext"))
        assertTrue(text.contains("bytes=3"))
    }

    private fun entry(
        method: String,
        toolName: String? = null,
        detail: String? = null
    ): McpActivityEntry =
        McpActivityEntry(
            timestamp = Instant.now(),
            clientAddress = "127.0.0.1:50000",
            method = method,
            toolName = toolName,
            elapsedMillis = 1,
            requestBytes = 10,
            responseBytes = 20,
            outcome = McpActivityOutcome.SUCCEEDED,
            detail = detail
        )
}
