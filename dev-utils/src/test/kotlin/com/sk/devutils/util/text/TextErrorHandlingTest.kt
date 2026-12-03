package com.sk.devutils.util.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TextErrorHandlingTest {

    private val transform = TextTransformActions.catalog()
    private val search = TextSearchActions.catalog()

    private fun action(catalog: TextActionCatalog, id: String): TextAction = assertNotNull(catalog.find(id), id)

    @Test
    fun `invalid regex reports error position and performs no replacement`() {
        val outcome = TextActionRunner().run(
            action(search, "search.replace.all"), "abc", null,
            mapOf("pattern" to "ab(c", "mode" to "regex", "replacement" to "x")
        )
        val invalid = assertIs<TextRunOutcome.InvalidRegex>(outcome)
        assertTrue(invalid.index >= 0)
        assertTrue(invalid.message.isNotBlank())
    }

    @Test
    fun `invalid hex decode input reports the first bad position`() {
        val outcome = TextActionRunner().run(action(transform, "convert.hex.text"), "41 42 4G 5Z", null, mapOf("charset" to "UTF-8"))
        val invalid = assertIs<TextRunOutcome.InvalidInput>(outcome)
        assertEquals(7, invalid.position)
    }

    @Test
    fun `invalid base64 decode input reports the first bad position`() {
        val outcome = TextActionRunner().run(action(transform, "convert.base64.text"), "QUJD*REVG*", null, mapOf("charset" to "UTF-8"))
        val invalid = assertIs<TextRunOutcome.InvalidInput>(outcome)
        assertEquals(4, invalid.position)
    }

    @Test
    fun `input over the size limit requires confirmation and runs once confirmed`() {
        val runner = TextActionRunner(sizeLimitBytes = 5L * 1024 * 1024)
        val big = "a".repeat(5 * 1024 * 1024 + 1)
        val upper = action(transform, "case.upper")
        assertTrue(runner.needsSizeConfirmation(big))
        assertFalse(runner.needsSizeConfirmation("a".repeat(5 * 1024 * 1024)))
        val pending = assertIs<TextRunOutcome.SizeConfirmationRequired>(runner.run(upper, big))
        assertEquals(5L * 1024 * 1024, pending.limitBytes)
        assertIs<TextRunOutcome.Completed>(runner.run(upper, big, sizeConfirmed = true))
    }

    @Test
    fun `delete action without a selection requires whole text confirmation`() {
        val runner = TextActionRunner()
        val delete = action(transform, "lines.delete")
        assertTrue(delete.removesContent)
        assertTrue(runner.requiresWholeTextConfirmation(delete, "a\nb", null))
        assertTrue(runner.requiresWholeTextConfirmation(delete, "a\nb", 1..<1))
        assertFalse(runner.requiresWholeTextConfirmation(delete, "a\nb", 0..<1))
    }

    @Test
    fun `catastrophic regex times out`() {
        val runner = TextActionRunner(timeoutMillis = 100)
        val outcome = runner.run(
            action(search, "search.count"), "a".repeat(40) + "!", null,
            mapOf("pattern" to "(.*a){20}\$", "mode" to "regex")
        )
        assertEquals(TextRunOutcome.TimedOut(100), outcome)
    }
}
