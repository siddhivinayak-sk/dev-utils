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
import kotlin.test.assertNotNull

/**
 * **Validates: Requirements 10.15**
 */
class IdempotentTextActionsPropertyTest {

    private val catalog = TextTransformActions.catalog()

    private val texts: Arb<String> =
        Arb.list(Arb.element("a", "B", "c", "ß", "é", "1", " ", "\t", "\n", "\n", "\r\n"), 0..40).map { it.joinToString("") }

    private fun apply(id: String, input: String): String {
        val action = assertNotNull(catalog.find(id), "missing action $id")
        return action.apply(input, null, emptyMap()).output
    }

    @OptIn(ExperimentalKotest::class)
    private fun assertIdempotent(id: String) {
        runBlocking {
            checkAll(PropTestConfig(iterations = 200), texts) { input ->
                val once = apply(id, input)
                assertEquals(once, apply(id, once), "action $id on <$input>")
            }
        }
    }

    @Test
    fun `Remove Duplicate Lines is idempotent`() = assertIdempotent("lines.unique")

    @Test
    fun `Trim Trailing Whitespace is idempotent`() = assertIdempotent("blank.trim.trailing")

    @Test
    fun `UPPERCASE is idempotent`() = assertIdempotent("case.upper")
}
