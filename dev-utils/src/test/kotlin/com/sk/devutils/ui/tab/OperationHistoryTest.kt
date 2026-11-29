package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class OperationHistoryTest {
    private fun input(text: String) = RunInput(text, null, null, mapOf("mode" to "encode"), Charsets.UTF_8)

    private fun result(text: String) =
        UtilityResult(text.toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)

    @Test
    fun entriesAreNewestFirstAndCappedByDiscardingTheOldest() {
        val history = OperationHistory(capacity = 3)
        (1..5).forEach { history.record(input("in$it"), result("out$it"), it.toLong()) }
        assertEquals(3, history.size)
        assertEquals(listOf("in5", "in4", "in3"), history.entries().map { it.input.inputText })
        assertNull(history.find(1))
        val newest = history.entries().first()
        assertSame(newest, history.find(newest.sequence))
        assertEquals("out5", String(newest.result.output))
    }

    @Test
    fun loweringTheCapacityTrimsAndNotifies() {
        val history = OperationHistory(capacity = 5)
        var changes = 0
        history.addChangeListener { changes++ }
        (1..4).forEach { history.record(input("in$it"), result("out$it"), 0) }
        history.capacity = 2
        assertEquals(listOf("in4", "in3"), history.entries().map { it.input.inputText })
        assertEquals(5, changes)
        history.clear()
        assertEquals(0, history.size)
        assertEquals(6, changes)
        assertFailsWith<IllegalArgumentException> { history.capacity = 0 }
        assertFailsWith<IllegalArgumentException> { OperationHistory(capacity = 0) }
    }
}
