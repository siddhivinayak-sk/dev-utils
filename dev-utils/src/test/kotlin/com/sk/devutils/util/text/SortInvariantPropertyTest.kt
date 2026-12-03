package com.sk.devutils.util.text

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.ascii
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SortInvariantPropertyTest {

    private val catalog = TextTransformActions.catalog()
    private val runner = TextActionRunner()

    private val sortIds = catalog.actions().map { it.id.value }.filter { it.startsWith("lines.sort.") }

    private val lineArb: Arb<String> = Arb.choice(
        Arb.string(0..12, Codepoint.alphanumeric()),
        Arb.string(0..12, Codepoint.ascii()).map { it.replace("\n", "").replace("\r", "") },
        Arb.list(Arb.string(1..3, Codepoint.alphanumeric()), 1..4).map { it.joinToString(" ") }
    )

    private val textArb: Arb<String> = Arb.list(lineArb, 1..30)
        .filter { it.last().isNotEmpty() }
        .map { it.joinToString("\n") }

    private fun sort(id: String, input: String, params: Map<String, String> = emptyMap()): String {
        val action = assertNotNull(catalog.find(id), "missing action $id")
        return assertIs<TextRunOutcome.Completed>(runner.run(action, input, null, params)).output
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 6: Sort invariant (Validates: Requirements 11.11)")
    fun sortingYieldsAnOrderedPermutationOfTheInputLines(): Unit = runBlocking {
        assertTrue(sortIds.isNotEmpty())
        checkAll(PropTestConfig(seed = 61L, iterations = 200), textArb) { text ->
            val inputLines = text.split("\n")
            val ascending = sort("lines.sort.asc", text).split("\n")
            assertEquals(inputLines.size, ascending.size)
            assertEquals(inputLines.sorted(), ascending)
            assertEquals(ascending, ascending.sorted())
            val descending = sort("lines.sort.desc", text).split("\n")
            assertEquals(inputLines.sortedDescending(), descending)
            sortIds.forEach { id ->
                val result = sort(id, text).split("\n")
                assertEquals(inputLines.size, result.size, id)
                assertEquals(inputLines.sorted(), result.sorted(), id)
            }
        }
    }
}
