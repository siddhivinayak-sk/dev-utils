package com.sk.devutils.util.format

import com.sk.devutils.util.spi.SyntaxStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StructuredOutputTest {

    @Test
    fun detectionUsesTheSyntaxStyleOrSniffsPlainText() {
        assertEquals(StructuredFormat.JSON, StructuredOutput.detect("anything", SyntaxStyle.JSON))
        assertEquals(StructuredFormat.XML, StructuredOutput.detect("anything", SyntaxStyle.XML))
        assertEquals(StructuredFormat.YAML, StructuredOutput.detect("anything", SyntaxStyle.YAML))
        assertEquals(StructuredFormat.JSON, StructuredOutput.detect("  {\"a\":1}", SyntaxStyle.NONE))
        assertEquals(StructuredFormat.JSON, StructuredOutput.detect("\uFEFF[1,2]", SyntaxStyle.NONE))
        assertEquals(StructuredFormat.XML, StructuredOutput.detect("\n<root/>", SyntaxStyle.NONE))
        assertNull(StructuredOutput.detect("plain text", SyntaxStyle.NONE))
        assertNull(StructuredOutput.detect("", SyntaxStyle.NONE))
        assertNull(StructuredOutput.detect("<p>html</p>", SyntaxStyle.HTML))
        assertNull(StructuredOutput.detect("{\"a\":1}", SyntaxStyle.BASE64))
    }

    @Test
    fun jsonIsPrettyPrintedWithoutLosingNumberPrecisionOrKeyOrder() {
        val outcome = StructuredOutput.format("{\"z\":1.50,\"a\":[1,{\"b\":12345678901234567890.123}],\"e\":{}}", SyntaxStyle.NONE)
        val expected = """
            {
              "z": 1.50,
              "a": [
                1,
                {
                  "b": 12345678901234567890.123
                }
              ],
              "e": {}
            }
        """.trimIndent()
        assertEquals(StructuredOutcome.Formatted(StructuredFormat.JSON, expected), outcome)
    }

    @Test
    fun xmlIsIndented() {
        val outcome = StructuredOutput.format("<root><child a=\"1\">text</child><empty/></root>", SyntaxStyle.NONE)
        val formatted = (outcome as StructuredOutcome.Formatted).text
        assertEquals(StructuredFormat.XML, outcome.format)
        val lines = formatted.trim().lines()
        assertEquals("<root>", lines.first())
        assertEquals("</root>", lines.last())
        assertTrue(lines.any { it.startsWith("  <child") && it.contains("text") }, formatted)
        assertTrue(lines.any { it.startsWith("  <empty") }, formatted)
    }

    @Test
    fun yamlIsReformattedOnlyWhenItHoldsAMappingOrSequence() {
        val source = "a:   1\nb: [x,   y]\n"
        val outcome = StructuredOutput.format(source, SyntaxStyle.YAML)
        val formatted = (outcome as StructuredOutcome.Formatted).text
        assertEquals(StructuredFormat.YAML, outcome.format)
        assertNotEquals(source, formatted)
        assertEquals(JsonYamlDocuments.readYaml(source), JsonYamlDocuments.readYaml(formatted))
        assertEquals(StructuredOutcome.Invalid(StructuredFormat.YAML), StructuredOutput.format("just a sentence", SyntaxStyle.YAML))
    }

    @Test
    fun invalidContentIsReportedAndTextWithoutStructureIsIgnored() {
        assertEquals(StructuredOutcome.Invalid(StructuredFormat.JSON), StructuredOutput.format("{\"a\":", SyntaxStyle.NONE))
        assertEquals(StructuredOutcome.Invalid(StructuredFormat.XML), StructuredOutput.format("<a><b></a>", SyntaxStyle.NONE))
        assertEquals(StructuredOutcome.Invalid(StructuredFormat.JSON), StructuredOutput.format("[1] trailing", SyntaxStyle.NONE))
        assertNull(StructuredOutput.format("no structure", SyntaxStyle.NONE))
    }
}
