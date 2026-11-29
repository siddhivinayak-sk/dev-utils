package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OptionFormStateTest {
    private val mode = UtilityOption.Choice("mode", "Mode", listOf("encode", "decode"), "encode")
    private val wrap = UtilityOption.Toggle("wrap", "Wrap", false)
    private val width = UtilityOption.IntRange("width", "Width", 1, 120, 76)
    private val key = UtilityOption.TextField("key", "Key", "", required = true)
    private val note = UtilityOption.TextField("note", "Note", "", required = false)
    private val charset = UtilityOption.Charset("charset", "Charset", "UTF-8")
    private val options = listOf(mode, wrap, width, key, note, charset)

    @Test
    fun defaultsAndStoredValuesResolveForEveryDeclaredOption() {
        assertEquals(
            mapOf("mode" to "encode", "wrap" to "false", "width" to "76", "key" to "", "note" to "", "charset" to "UTF-8"),
            OptionValidator.defaults(options)
        )
        val resolved = OptionValidator.resolve(options, mapOf("width" to "40", "unknown" to "x"))
        assertEquals("40", resolved["width"])
        assertEquals("encode", resolved["mode"])
        assertFalse("unknown" in resolved)
    }

    @Test
    fun eachControlKindRejectsInvalidValuesWithAllowedValues() {
        val choice = assertNotNull(OptionValidator.check(mode, "compress"))
        assertEquals("mode", choice.optionKey)
        assertEquals(listOf("encode", "decode"), choice.allowedValues)
        assertNotNull(OptionValidator.check(wrap, "yes"))
        assertNotNull(OptionValidator.check(width, "0"))
        assertNotNull(OptionValidator.check(width, "121"))
        assertNotNull(OptionValidator.check(width, "abc"))
        assertEquals(1, OptionValidator.check(width, "abc")?.allowedValues?.size)
        assertNotNull(OptionValidator.check(key, "  "))
        assertNotNull(OptionValidator.check(charset, "no-such-charset"))
        assertNotNull(OptionValidator.check(charset, "bad name!"))
        assertNull(OptionValidator.check(mode, "decode"))
        assertNull(OptionValidator.check(wrap, "true"))
        assertNull(OptionValidator.check(width, "120"))
        assertNull(OptionValidator.check(key, "secret"))
        assertNull(OptionValidator.check(note, ""))
        assertNull(OptionValidator.check(charset, "ISO-8859-1"))
    }

    @Test
    fun runIsBlockedWhileAnyControlIsInvalidAndEnabledOnceCorrected() {
        val state = OptionFormState(options)
        assertTrue(state.runBlocked)
        assertEquals(listOf("key"), state.blockingFindings().map { it.optionKey })
        assertTrue(state.update("key", "secret"))
        assertFalse(state.runBlocked)
        state.update("width", "500")
        state.update("charset", "nope")
        assertTrue(state.runBlocked)
        assertEquals(listOf("width", "charset"), state.blockingFindings().map { it.optionKey })
        state.update("width", "80")
        state.update("charset", "UTF-16")
        assertFalse(state.runBlocked)
        assertNull(state.findingFor("width"))
        assertEquals("80", state.values["width"])
    }

    @Test
    fun utilityFindingsApplyOnlyToTheCurrentGeneration() {
        val state = OptionFormState(options, mapOf("key" to "secret"))
        val stale = state.beginValidation()
        val current = state.beginValidation()
        val finding = UtilityFinding("key", "The key is too short", emptyList(), null)
        assertFalse(state.applyUtilityFindings(stale, listOf(finding)))
        assertFalse(state.runBlocked)
        assertTrue(state.applyUtilityFindings(current, listOf(finding)))
        assertTrue(state.runBlocked)
        assertEquals(finding, state.findingFor("key"))
        state.update("key", "a much longer secret")
        assertFalse(state.runBlocked)
    }

    @Test
    fun findingsForUndeclaredKeysAreReportedWithoutBlocking() {
        val state = OptionFormState(options, mapOf("key" to "secret"))
        val generation = state.beginValidation()
        val other = UtilityFinding("salt", "Salt is missing", emptyList(), null)
        val input = UtilityFinding(null, "Input is empty", emptyList(), null)
        state.applyUtilityFindings(generation, listOf(other, input))
        assertFalse(state.runBlocked)
        assertEquals(listOf(other), state.generalFindings)
    }

    @Test
    fun multiChoiceAcceptsListedSubsetsAndRejectsUnknownEntries() {
        val algorithms = UtilityOption.MultiChoice("algorithms", "Algorithms", listOf("MD5", "SHA-1", "SHA-256"), listOf("SHA-256", "MD5"))
        assertEquals("MD5,SHA-256", OptionValidator.defaultValue(algorithms))
        assertNull(OptionValidator.check(algorithms, "SHA-256, md5"))
        assertNull(OptionValidator.check(algorithms, ""))
        assertNull(OptionValidator.check(algorithms, null))
        val unknown = assertNotNull(OptionValidator.check(algorithms, "SHA-256,WHIRLPOOL"))
        assertEquals("algorithms", unknown.optionKey)
        assertEquals(listOf("MD5", "SHA-1", "SHA-256"), unknown.allowedValues)
        assertTrue("WHIRLPOOL" in unknown.reason)
        assertEquals(
            "MD5,SHA-256",
            OptionValidator.resolve(listOf(algorithms), mapOf("algorithms" to " sha-256 ,MD5,,SHA-256"))["algorithms"]
        )
        assertEquals("SHA-1,BAD", OptionValidator.resolve(listOf(algorithms), mapOf("algorithms" to "SHA-1,BAD"))["algorithms"])
        val state = OptionFormState(listOf(algorithms))
        assertFalse(state.runBlocked)
        state.update("algorithms", "SHA-1,nope")
        assertEquals(listOf("algorithms"), state.blockingFindings().map { it.optionKey })
    }

    @Test
    fun hiddenControllerHidesTheOptionsItControls() {
        val state = OptionFormState(chain, mapOf("a" to "X", "b" to "true", "c" to "99", "free" to "text"))
        assertEquals(setOf("a", "b", "c"), state.visibleKeys())
        assertEquals(listOf("c"), state.blockingFindings().map { it.optionKey })
        state.update("a", "Y")
        assertEquals(setOf("a", "free"), state.visibleKeys())
        assertFalse(state.isVisible("c"))
        assertFalse(state.runBlocked)
        assertNotNull(state.findingFor("c"))
        assertEquals("true", state.value("b"))
        assertEquals("99", state.value("c"))
        assertEquals("true", state.requestValues["b"])
        assertEquals("5", state.requestValues["c"])
        state.update("a", "X")
        assertEquals(setOf("a", "b", "c"), state.visibleKeys())
        assertTrue(state.runBlocked)
        assertEquals("99", state.requestValues["c"])
    }

    @Test
    fun aNegatedReferenceToAHiddenOptionTreatsItAsUnset() {
        val state = OptionFormState(chain, mapOf("a" to "X", "b" to "true"))
        assertFalse(state.isVisible("free"))
        state.update("a", "Y")
        assertTrue(state.isVisible("free"))
        state.update("a", "X")
        state.update("b", "false")
        assertTrue(state.isVisible("free"))
    }

    @Test
    fun mutuallyReferencingOptionsResolveWithoutLooping() {
        val p = UtilityOption.Toggle("p", "P", true, OptionCondition.IsTrue("q"))
        val q = UtilityOption.Toggle("q", "Q", true, OptionCondition.IsTrue("p"))
        assertEquals(setOf("p", "q"), OptionValidator.visibleKeys(listOf(p, q), mapOf("p" to "true", "q" to "true")))
        assertEquals(emptySet<String>(), OptionValidator.visibleKeys(listOf(p, q), mapOf("p" to "false", "q" to "false")))
    }

    @Test
    fun utilityFindingsForHiddenOptionsDoNotBlock() {
        val state = OptionFormState(chain, mapOf("a" to "Y", "free" to "text"))
        val finding = UtilityFinding("b", "Not supported here", emptyList(), null)
        state.applyUtilityFindings(state.beginValidation(), listOf(finding))
        assertEquals(finding, state.findingFor("b"))
        assertFalse(state.runBlocked)
        state.update("a", "X")
        assertEquals(listOf(finding), state.blockingFindings())
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: dev-utils-polish, Property 7: Hidden options never block (Validates: Requirements 11.2, 11.3)")
    fun hiddenOptionsNeverBlockAndKeepTheirValues(): Unit = runBlocking {
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), initialValues, controllerChanges) { initial, changes ->
            val state = OptionFormState(chain, initial)
            val stored = state.values
            for ((key, value) in changes) {
                state.update(key, value)
                val visible = state.visibleKeys()
                val blocking = state.blockingFindings().map { it.optionKey }
                assertEquals(chain.filter { it.key in visible && state.findingFor(it.key) != null }.map { it.key }, blocking)
                assertEquals(blocking.isNotEmpty(), state.runBlocked)
                chain.filter { it.key !in CONTROLLERS }.forEach { assertEquals(stored[it.key], state.value(it.key), it.key) }
            }
            CONTROLLERS.forEach { state.update(it, stored.getValue(it)) }
            assertEquals(stored, state.values)
            assertEquals(OptionFormState(chain, initial).visibleKeys(), state.visibleKeys())
        }
    }

    @Test
    fun replaceAllRestoresValuesAndRevalidates() {
        val state = OptionFormState(options, mapOf("key" to "secret"))
        state.replaceAll(mapOf("mode" to "decode", "width" to "999"))
        assertEquals("decode", state.values["mode"])
        assertTrue(state.runBlocked)
        assertEquals(setOf("width", "key"), state.blockingFindings().mapNotNull { it.optionKey }.toSet())
        assertFalse(state.update("missing", "x"))
    }

    private companion object {
        const val SEED = 87L
        const val ITERATIONS = 200
        val CONTROLLERS = listOf("a", "b")

        val chain = listOf(
            UtilityOption.Choice("a", "A", listOf("X", "Y"), "Y"),
            UtilityOption.Toggle("b", "B", false, OptionCondition.Equals("a", "X")),
            UtilityOption.IntRange("c", "C", 1, 10, 5, OptionCondition.IsTrue("b")),
            UtilityOption.TextField("free", "Free", "", required = true, visibleWhen = OptionCondition.Not(OptionCondition.IsTrue("b")))
        )

        val initialValues: Arb<Map<String, String>> = Arb.bind(
            Arb.element("X", "Y", "Z"),
            Arb.element("true", "false", "maybe"),
            Arb.element("1", "5", "10", "0", "99", "x"),
            Arb.element("", "text")
        ) { a, b, c, free -> mapOf("a" to a, "b" to b, "c" to c, "free" to free) }

        val controllerChanges: Arb<List<Pair<String, String>>> = Arb.list(
            Arb.bind(Arb.element(CONTROLLERS), Arb.element("X", "Y", "true", "false")) { key, value -> key to value },
            0..8
        )
    }
}
