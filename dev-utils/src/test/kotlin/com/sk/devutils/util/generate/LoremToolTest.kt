package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Random
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoremToolTest {
    private val tool = LoremTool(Random(SEED))

    private fun request(
        options: Map<String, String>,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(ByteArray(0), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun run(vararg options: Pair<String, String>): UtilityResult = tool.run(request(mapOf(*options)))

    private fun text(result: UtilityResult): String = result.output.toString(Charsets.UTF_8)

    private fun sentencesOf(paragraph: String): List<String> =
        paragraph.split(Regex("(?<=\\.) ")).filter { it.isNotEmpty() }

    private fun wordCount(sentence: String): Int = sentence.split(" ").size

    @Test
    fun descriptorDeclaresGenerationToolWithLoremOptions() {
        val descriptor = tool.descriptor
        assertEquals("lorem", descriptor.id)
        assertEquals(UtilityCategory.GENERATION, descriptor.category)
        assertEquals(InputKind.NONE, descriptor.inputKind)
        val keys = listOf("unit", "count", "startWithLorem", "form", "minSentences", "maxSentences", "minWords", "maxWords")
        assertEquals(keys, descriptor.options.map { it.key })
        assertFalse(tool.supportsStreaming())
        assertFalse(descriptor.isSecurityTool)
    }

    @Test
    fun wordsHonourTheCountAndTheLoremOpening() {
        val result = run(LoremTool.OPTION_UNIT to "WORDS", LoremTool.OPTION_COUNT to "12")
        val words = text(result).split(" ")
        assertEquals(12, words.size)
        assertTrue(text(result).startsWith(LoremTool.OPENING))
        assertEquals("12", result.details[LoremTool.DETAIL_WORDS])
        assertEquals(SyntaxStyle.NONE, result.outputSyntax)
        assertTrue(words.drop(1).all { it in LoremTool.VOCABULARY })
    }

    @Test
    fun shortWordCountShortensTheOpeningWithAWarning() {
        val result = run(LoremTool.OPTION_UNIT to "WORDS", LoremTool.OPTION_COUNT to "3")
        assertEquals("Lorem ipsum dolor", text(result))
        assertEquals(1, result.warnings.size)
        val plain = run(LoremTool.OPTION_UNIT to "WORDS", LoremTool.OPTION_COUNT to "4", LoremTool.OPTION_START_WITH_LOREM to "false")
        assertEquals(4, text(plain).split(" ").size)
        assertTrue(plain.warnings.isEmpty())
    }

    @Test
    fun sentencesAreCapitalisedEndWithAPeriodAndRespectWordBounds() {
        val result = run(
            LoremTool.OPTION_UNIT to "SENTENCES",
            LoremTool.OPTION_COUNT to "40",
            LoremTool.OPTION_MIN_WORDS to "6",
            LoremTool.OPTION_MAX_WORDS to "9"
        )
        val sentences = sentencesOf(text(result))
        assertEquals(40, sentences.size)
        assertTrue(text(result).startsWith(LoremTool.OPENING))
        sentences.forEach {
            assertTrue(it.first().isUpperCase() && it.endsWith("."), it)
            assertTrue(wordCount(it) in 6..9, it)
        }
        assertEquals("40", result.details[LoremTool.DETAIL_SENTENCES])
    }

    @Test
    fun paragraphsRespectSentenceBoundsAndRenderAsHtml() {
        val options = arrayOf(
            LoremTool.OPTION_COUNT to "5",
            LoremTool.OPTION_MIN_SENTENCES to "2",
            LoremTool.OPTION_MAX_SENTENCES to "4",
            LoremTool.OPTION_START_WITH_LOREM to "false"
        )
        val plain = text(run(*options)).split("\n\n")
        assertEquals(5, plain.size)
        plain.forEach { assertTrue(sentencesOf(it).size in 2..4, it) }
        val html = run(*options, LoremTool.OPTION_FORM to "HTML_PARAGRAPHS")
        assertEquals(SyntaxStyle.HTML, html.outputSyntax)
        val lines = text(html).lines()
        assertEquals(5, lines.size)
        assertTrue(lines.all { it.startsWith("<p>") && it.endsWith("</p>") })
        val list = text(run(*options, LoremTool.OPTION_FORM to "HTML_ORDERED_LIST")).lines()
        assertEquals("<ol>", list.first())
        assertEquals("</ol>", list.last())
        assertEquals(5, list.count { it.trim().startsWith("<li>") && it.endsWith("</li>") })
        val bullets = text(run(LoremTool.OPTION_UNIT to "WORDS", LoremTool.OPTION_COUNT to "2", LoremTool.OPTION_FORM to "HTML_UNORDERED_LIST"))
        assertEquals("<ul>\n  <li>Lorem</li>\n  <li>ipsum</li>\n</ul>", bullets)
    }

    @Test
    fun openingSentenceIsLengthenedWhenTheWordBoundIsBelowFive() {
        val result = run(LoremTool.OPTION_UNIT to "SENTENCES", LoremTool.OPTION_COUNT to "2", LoremTool.OPTION_MAX_WORDS to "3", LoremTool.OPTION_MIN_WORDS to "2")
        val sentences = sentencesOf(text(result))
        assertTrue(sentences.first().removeSuffix(".").removeSuffix(",") == LoremTool.OPENING)
        assertTrue(wordCount(sentences[1]) in 2..3)
        assertEquals(1, result.warnings.size)
    }

    @Test
    fun invertedBoundsAndInvalidOptionsYieldFindings() {
        val inverted = tool.validate(request(mapOf(LoremTool.OPTION_MIN_WORDS to "10", LoremTool.OPTION_MAX_WORDS to "4")))
        val finding = inverted.single()
        assertEquals(LoremTool.OPTION_MAX_WORDS, finding.optionKey)
        assertEquals(FailureKind.VALIDATION, RemediationCatalog.noticeFor(LoremTool.ID, finding).kind)
        val sentences = tool.validate(request(mapOf(LoremTool.OPTION_MIN_SENTENCES to "5", LoremTool.OPTION_MAX_SENTENCES to "1")))
        assertEquals(LoremTool.OPTION_MAX_SENTENCES, sentences.single().optionKey)
        val invalid = tool.validate(request(mapOf(LoremTool.OPTION_COUNT to "0", LoremTool.OPTION_FORM to "PDF", LoremTool.OPTION_START_WITH_LOREM to "yes")))
        assertEquals(setOf(LoremTool.OPTION_COUNT, LoremTool.OPTION_FORM, LoremTool.OPTION_START_WITH_LOREM), invalid.map { it.optionKey }.toSet())
        assertFailsWith<IllegalArgumentException> { tool.run(request(mapOf(LoremTool.OPTION_COUNT to "501"))) }
    }

    @Test
    fun cancellationStopsGeneration() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request(emptyMap(), cancelled)) }
    }

    @Test
    fun seededRandomIsDeterministic() {
        val first = LoremTool(Random(SEED)).run(request(emptyMap()))
        val second = LoremTool(Random(SEED)).run(request(emptyMap()))
        assertEquals(text(first), text(second))
        assertTrue(text(first).startsWith(LoremTool.OPENING))
    }

    private companion object {
        const val SEED = 42L
    }
}
