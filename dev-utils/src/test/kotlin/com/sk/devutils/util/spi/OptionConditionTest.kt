package com.sk.devutils.util.spi

import com.sk.devutils.ui.tab.OptionValidator
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OptionConditionTest {
    private val values = mapOf("mode" to "ENCODE", "wrap" to "TRUE", "lossless" to "false")

    @Test
    fun equalsMatchesAnyListedValueAndFailsForMissingKeys() {
        assertTrue(OptionCondition.Equals("mode", "ENCODE", "DECODE").evaluate(values))
        assertTrue(OptionCondition.Equals("mode", setOf("ENCODE")).evaluate(values))
        assertFalse(OptionCondition.Equals("mode", "encode").evaluate(values))
        assertFalse(OptionCondition.Equals("absent", "ENCODE").evaluate(values))
        assertFalse(OptionCondition.Equals("mode").evaluate(values))
    }

    @Test
    fun containsMatchesAnyCommaSeparatedEntryIgnoringCaseAndSpace() {
        val xof = OptionCondition.Contains("algorithms", "SHAKE128", "SHAKE256")
        assertEquals(setOf("algorithms"), xof.referencedKeys)
        assertEquals(xof, OptionCondition.Contains("algorithms", setOf("SHAKE128", "SHAKE256")))
        listOf("SHAKE128", "SHA-256,shake256", " MD5 , Shake128 ").forEach { assertTrue(xof.evaluate(mapOf("algorithms" to it)), it) }
        listOf("", "SHA-256", "SHAKE1288", "SHA-256;SHAKE128", ",").forEach { assertFalse(xof.evaluate(mapOf("algorithms" to it)), it) }
        assertFalse(xof.evaluate(emptyMap()))
        assertFalse(OptionCondition.Contains("algorithms").evaluate(mapOf("algorithms" to "SHAKE128")))
        assertTrue(OptionCondition.Not(xof).evaluate(mapOf("algorithms" to "MD5")))
    }

    @Test
    fun isTrueIgnoresCaseAndTreatsOtherValuesAsFalse() {
        assertTrue(OptionCondition.IsTrue("wrap").evaluate(values))
        assertTrue(OptionCondition.IsTrue("flag").evaluate(mapOf("flag" to " true ")))
        assertFalse(OptionCondition.IsTrue("lossless").evaluate(values))
        assertFalse(OptionCondition.IsTrue("mode").evaluate(values))
        assertFalse(OptionCondition.IsTrue("absent").evaluate(values))
    }

    @Test
    fun combinatorsComposeTheirConditions() {
        val encode = OptionCondition.Equals("mode", "ENCODE")
        val lossless = OptionCondition.IsTrue("lossless")
        assertTrue(OptionCondition.All(encode, OptionCondition.IsTrue("wrap")).evaluate(values))
        assertFalse(OptionCondition.All(encode, lossless).evaluate(values))
        assertTrue(OptionCondition.All(emptyList()).evaluate(values))
        assertTrue(OptionCondition.Any(lossless, encode).evaluate(values))
        assertFalse(OptionCondition.Any(lossless, OptionCondition.Not(encode)).evaluate(values))
        assertFalse(OptionCondition.Any(emptyList()).evaluate(values))
        assertTrue(OptionCondition.Not(lossless).evaluate(values))
        val nested = OptionCondition.All(encode, OptionCondition.Not(OptionCondition.Any(lossless)))
        assertTrue(nested.evaluate(values))
    }

    @Test
    fun deeplyNestedCombinatorsEvaluateEachBranch() {
        val encode = OptionCondition.Equals("mode", "ENCODE")
        val wrap = OptionCondition.IsTrue("wrap")
        val lossless = OptionCondition.IsTrue("lossless")
        val condition = OptionCondition.Any(
            OptionCondition.All(OptionCondition.Not(encode), wrap),
            OptionCondition.Not(OptionCondition.Any(lossless, OptionCondition.All(encode, OptionCondition.Not(wrap))))
        )
        assertTrue(condition.evaluate(values))
        assertTrue(condition.evaluate(values + ("mode" to "DECODE")))
        assertFalse(condition.evaluate(values + ("lossless" to "true")))
        assertFalse(condition.evaluate(values + ("wrap" to "false")))
        assertTrue(OptionCondition.Not(OptionCondition.Not(encode)).evaluate(values))
        assertEquals(setOf("mode", "wrap", "lossless"), condition.referencedKeys)
    }

    @Test
    fun equalsWithSeveralValuesReadsDerivedValuesAndOptionValuesWinOnClash() {
        val format = OptionCondition.Equals(OptionCondition.INPUT_FORMAT, "JPG", "PNG", "WEBP")
        val context = OptionValidator.visibilityContext(
            mapOf("mode" to "DECODE"),
            mapOf("mode" to "ENCODE", OptionCondition.INPUT_FORMAT to "PNG")
        )
        assertTrue(format.evaluate(context))
        assertFalse(format.evaluate(OptionValidator.visibilityContext(emptyMap(), mapOf(OptionCondition.INPUT_FORMAT to "GIF"))))
        assertFalse(format.evaluate(OptionValidator.visibilityContext(mapOf("mode" to "ENCODE"), emptyMap())))
        assertTrue(OptionCondition.Equals("mode", "DECODE").evaluate(context))
        assertFalse(OptionCondition.Equals("mode", "ENCODE").evaluate(context))
        assertTrue(OptionCondition.Equals("mode", "ENCODE", "DECODE", "AUTO").evaluate(context))
    }

    @Test
    fun isTrueAcceptsOnlyTrueInAnyCaseWithSurroundingSpace() {
        listOf("true", "TRUE", "True", " true ").forEach { assertTrue(OptionCondition.IsTrue("flag").evaluate(mapOf("flag" to it)), it) }
        listOf("false", "", " ", "1", "yes", "truee").forEach { assertFalse(OptionCondition.IsTrue("flag").evaluate(mapOf("flag" to it)), it) }
        assertFalse(OptionCondition.IsTrue("flag").evaluate(emptyMap()))
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun negationAndSingleConditionCombinatorsAgreeWithTheCondition(): Unit = runBlocking {
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), conditions, valueMaps) { condition, map ->
            val expected = condition.evaluate(map)
            assertEquals(!expected, OptionCondition.Not(condition).evaluate(map), condition.toString())
            assertEquals(expected, OptionCondition.All(listOf(condition)).evaluate(map), condition.toString())
            assertEquals(expected, OptionCondition.Any(listOf(condition)).evaluate(map), condition.toString())
        }
    }

    @Test
    fun aMissingConditionAlwaysHolds() {
        val absent: OptionCondition? = null
        assertTrue(absent.isSatisfiedBy(emptyMap()))
        assertFalse(OptionCondition.IsTrue("wrap").isSatisfiedBy(emptyMap()))
    }

    @Test
    fun optionsDefaultToAlwaysVisibleAndPlainTextFields() {
        val field = UtilityOption.TextField("key", "Key", "", false)
        assertNull(field.visibleWhen)
        assertFalse(field.secret)
        assertEquals(1, field.rows)
        assertEquals(FileLoad.NONE, field.fileLoad)
        val condition = OptionCondition.Equals("mode", "ENCODE")
        assertEquals(condition, UtilityOption.Toggle("wrap", "Wrap", false, condition).visibleWhen)
    }

    @Test
    fun descriptorAdditionsHaveDefaults() {
        val descriptor = UtilityDescriptor(
            "sample", "Sample", UtilityCategory.ENCODING, "summary", InputKind.TEXT,
            emptyList(), SyntaxStyle.NONE, false
        )
        assertFalse(descriptor.sensitiveInput)
        assertEquals(InputCaptions.DEFAULT, descriptor.inputCaptions)
        assertTrue(descriptor.keywords.isEmpty())
        assertTrue(descriptor.examples.isEmpty())
        assertFalse(descriptor.autoRunDefault)
        assertNull(descriptor.autoRunWhen)
        assertNull(descriptor.reverse)
        assertTrue(descriptor.listed)
    }

    private companion object {
        const val SEED = 85L
        const val ITERATIONS = 200
        val KEYS = listOf("mode", "wrap", "format", "level")
        val VALUES = listOf("ENCODE", "DECODE", "true", "TRUE", " true ", "false", "", "JPG")

        val valueMaps: Arb<Map<String, String>> = arbitrary { source ->
            KEYS.filter { source.random.nextBoolean() }.associateWith { VALUES.random(source.random) }
        }

        val conditions: Arb<OptionCondition> = arbitrary { source -> randomCondition(source.random, 3) }

        fun randomCondition(random: Random, depth: Int): OptionCondition {
            if (depth == 0 || random.nextInt(3) == 0) {
                val key = KEYS.random(random)
                return if (random.nextBoolean()) {
                    OptionCondition.IsTrue(key)
                } else {
                    OptionCondition.Equals(key, VALUES.shuffled(random).take(random.nextInt(1, 4)).toSet())
                }
            }
            val children = List(random.nextInt(0, 3)) { randomCondition(random, depth - 1) }
            return when (random.nextInt(3)) {
                0 -> OptionCondition.All(children)
                1 -> OptionCondition.Any(children)
                else -> OptionCondition.Not(randomCondition(random, depth - 1))
            }
        }
    }
}
