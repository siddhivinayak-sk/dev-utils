package com.sk.devutils.util.text

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

// **Validates: Requirements 12.12**
class ReplaceIdenticalTermPropertyTest {

    private val action = assertNotNull(TextSearchActions.catalog().find("search.replace.all"))
    private val runner = TextActionRunner()

    private val texts: Arb<String> =
        Arb.list(Arb.element("a", "b", "A", "ab", "1", ".", "*", " ", "\n", "é", "(", "\\"), 0..40).map { it.joinToString("") }

    private val literalTerms: Arb<String> =
        Arb.list(Arb.element("a", "b", "A", "1", ".", "*", "(", " ", "é"), 1..4).map { it.joinToString("") }

    private val regexSafeTerms: Arb<String> =
        Arb.list(Arb.element("a", "b", "A", "1", "é"), 1..4).map { it.joinToString("") }

    private fun replace(input: String, term: String, mode: String): String {
        val params = mapOf("pattern" to term, "replacement" to term, "mode" to mode)
        return assertIs<TextRunOutcome.Completed>(runner.run(action, input, null, params)).output
    }

    @OptIn(ExperimentalKotest::class)
    @Test
    fun `replacing a literal term with itself leaves text unchanged in normal mode`() {
        runBlocking {
            checkAll(PropTestConfig(iterations = 200), texts, literalTerms) { input, term ->
                assertEquals(input, replace(input, term, "normal"))
            }
        }
    }

    @OptIn(ExperimentalKotest::class)
    @Test
    fun `replacing a regex-safe term with itself leaves text unchanged in regex mode`() {
        runBlocking {
            checkAll(PropTestConfig(iterations = 200), texts, regexSafeTerms) { input, term ->
                assertEquals(input, replace(input, term, "regex"))
            }
        }
    }
}
