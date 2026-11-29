package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.generate.LoremTool.Form
import com.sk.devutils.util.generate.LoremTool.TextUnit
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Locale
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

class LoremCasesTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("countCases")
    fun eachUnitProducesExactlyTheRequestedCount(case: CountCase) {
        for (seed in SEEDS) {
            for (lorem in TOGGLES) {
                val result = generate(seed, unitOptions(case.unit, case.count) + (START to lorem))
                val output = text(result)
                val label = "seed $seed, start $lorem"
                assertEquals(case.count, unitsIn(case.unit, output), label)
                assertEquals(wordsOf(output).size.toString(), result.details[LoremTool.DETAIL_WORDS], label)
                when (case.unit) {
                    TextUnit.WORDS -> assertEquals(0, periodsIn(output), label)
                    TextUnit.SENTENCES ->
                        assertEquals(case.count.toString(), result.details[LoremTool.DETAIL_SENTENCES], label)
                    TextUnit.PARAGRAPHS -> {
                        assertEquals(periodsIn(output).toString(), result.details[LoremTool.DETAIL_SENTENCES], label)
                        assertEquals(case.count.toString(), result.details[LoremTool.DETAIL_PARAGRAPHS], label)
                    }
                }
            }
        }
    }

    @ParameterizedTest(name = "count {0}")
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 12, 500])
    fun startWithLoremOpensTheWordListAndShortensItForSmallCounts(count: Int) {
        val expected = if (count < OPENING_SIZE) {
            listOf(Messages.text("utility.lorem.warning.openingShortened", count.toString(), OPENING_SIZE.toString()))
        } else {
            emptyList()
        }
        for (seed in SEEDS) {
            val result = generate(seed, unitOptions(TextUnit.WORDS, count) + (START to "true"))
            val output = text(result)
            assertEquals(expected, result.warnings, "seed $seed")
            assertEquals(count, wordsOf(output).size, output)
            if (count <= OPENING_SIZE) {
                assertEquals(OPENING_WORDS.take(count).joinToString(" "), output)
            } else {
                assertTrue(output.startsWith(LoremTool.OPENING + " "), output)
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("openingCases")
    fun startWithLoremOpensSentencesAndParagraphsInEveryForm(case: OpeningCase) {
        val lengthened = case.maxWords < OPENING_SIZE
        val expected = if (lengthened) {
            listOf(Messages.text("utility.lorem.warning.openingLengthened", OPENING_SIZE.toString(), case.maxWords.toString()))
        } else {
            emptyList()
        }
        for (seed in SEEDS) {
            val options = unitOptions(case.unit, 3) + mapOf(
                START to "true",
                FORM to case.form.name,
                MIN_WORDS to case.minWords.toString(),
                MAX_WORDS to case.maxWords.toString()
            )
            val result = generate(seed, options)
            val first = sentencesOf(contentOf(text(result))).first()
            assertTrue(first.startsWith(LoremTool.OPENING), first)
            assertEquals(expected, result.warnings, "seed $seed")
            if (lengthened) {
                assertEquals(LoremTool.OPENING + ".", first)
            } else {
                assertTrue(wordCount(first) in case.minWords..case.maxWords, first)
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("offCases")
    fun startWithLoremOffNeverOpensWithTheClassicPhrase(case: OffCase) {
        for (seed in SEEDS) {
            val options = unitOptions(case.unit, case.count) + mapOf(
                START to "false",
                FORM to case.form.name,
                MIN_WORDS to case.minWords.toString(),
                MAX_WORDS to case.maxWords.toString()
            )
            val result = generate(seed, options)
            val content = contentOf(text(result)).replace(",", "").lowercase(Locale.ROOT)
            assertFalse(content.startsWith(LoremTool.OPENING.lowercase(Locale.ROOT)), "seed $seed: $content")
            assertEquals(emptyList(), result.warnings, "seed $seed")
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("formCases")
    fun eachOutputFormHasTheExpectedStructure(case: FormCase) {
        val syntax = if (case.form == Form.PLAIN_TEXT) SyntaxStyle.NONE else SyntaxStyle.HTML
        for (seed in SEEDS) {
            val result = generate(seed, unitOptions(case.unit, case.count) + (FORM to case.form.name))
            val output = text(result)
            assertEquals(syntax, result.outputSyntax)
            assertEquals(case.form.name, result.details[LoremTool.DETAIL_FORM])
            val items = when (case.form) {
                Form.PLAIN_TEXT -> plainItems(case.unit, output)
                Form.HTML_UNORDERED_LIST -> listItems("ul", output)
                Form.HTML_ORDERED_LIST -> listItems("ol", output)
                Form.HTML_PARAGRAPHS -> paragraphItems(case.unit, output)
            }
            assertEquals(case.count, items.size, output)
            items.forEach { assertItemShape(case.unit, it) }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("boundsCases")
    fun everyParagraphAndSentenceStaysWithinTheConfiguredBounds(case: BoundsCase) {
        val bounds = mapOf(
            START to case.lorem.toString(),
            MIN_SENTENCES to case.minSentences.toString(),
            MAX_SENTENCES to case.maxSentences.toString(),
            MIN_WORDS to case.minWords.toString(),
            MAX_WORDS to case.maxWords.toString()
        )
        val sentenceRange = case.minSentences..case.maxSentences
        val wordRange = case.minWords..case.maxWords
        for (seed in SEEDS) {
            val paragraphs = text(generate(seed, unitOptions(TextUnit.PARAGRAPHS, 40) + bounds)).split("\n\n")
            assertEquals(40, paragraphs.size)
            paragraphs.forEach { paragraph ->
                val sentences = sentencesOf(paragraph)
                assertEquals(periodsIn(paragraph), sentences.size, paragraph)
                assertTrue(sentences.size in sentenceRange, "seed $seed: $paragraph")
                sentences.forEach { assertTrue(wordCount(it) in wordRange, "seed $seed: $it") }
            }
            val sentences = sentencesOf(text(generate(seed, unitOptions(TextUnit.SENTENCES, 100) + bounds)))
            assertEquals(100, sentences.size)
            sentences.forEach { assertTrue(wordCount(it) in wordRange, "seed $seed: $it") }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("vocabularyCases")
    fun everyWordComesFromTheVocabularyWithoutImmediateRepeats(case: VocabularyCase) {
        for (seed in SEEDS) {
            val options = unitOptions(case.unit, case.count) + mapOf(
                START to case.lorem.toString(),
                FORM to case.form.name,
                MIN_WORDS to "1",
                MAX_WORDS to "40"
            )
            val content = contentOf(text(generate(seed, options)))
            wordsOf(content).forEach {
                assertTrue(TOKEN.matches(it), it)
                assertTrue(bare(it) in VOCABULARY, it)
            }
            val runs = if (case.unit == TextUnit.WORDS) listOf(content) else sentencesOf(content)
            runs.forEach { run ->
                run.split(" ").map(::bare).zipWithNext().forEach { (left, right) ->
                    assertTrue(left != right, "seed $seed: $run")
                }
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invertedCases")
    fun minimumAboveMaximumIsReportedOnTheMaximumOption(case: InvertedCase) {
        val tool = LoremTool(Random(SEEDS.first()))
        val findings = tool.validate(request(case.options))
        assertEquals(case.keys.size, findings.size, findings.toString())
        assertEquals(case.keys, findings.map { it.optionKey }.toSet())
        findings.forEach { assertTrue(it.reason.isNotBlank() && it.allowedValues.isNotEmpty(), it.toString()) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(case.options)) }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidCases")
    fun outOfRangeOrUnknownOptionValuesAreRejected(case: InvalidCase) {
        val tool = LoremTool(Random(SEEDS.first()))
        val options = mapOf(case.key to case.value)
        val finding = tool.validate(request(options)).single()
        assertEquals(case.key, finding.optionKey)
        assertTrue(finding.allowedValues.isNotEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(request(options)) }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("acceptedCases")
    fun boundaryOptionValuesAreAccepted(case: AcceptedCase) {
        val tool = LoremTool(Random(SEEDS.first()))
        assertEquals(emptyList(), tool.validate(request(case.options)))
        assertTrue(tool.run(request(case.options)).output.isNotEmpty())
    }

    private fun plainItems(unit: TextUnit, output: String): List<String> {
        assertFalse(output.contains('<'), output)
        assertEquals(output.trim(), output)
        if (unit == TextUnit.PARAGRAPHS) {
            val paragraphs = output.split("\n\n")
            paragraphs.forEach { assertTrue(it.isNotBlank() && '\n' !in it && it.trim() == it, output) }
            return paragraphs
        }
        assertFalse(output.contains('\n'), output)
        assertFalse(output.contains("  "), output)
        return inlineItems(unit, output)
    }

    private fun listItems(tag: String, output: String): List<String> {
        val lines = output.lines()
        assertEquals("<$tag>", lines.first())
        assertEquals("</$tag>", lines.last())
        val body = lines.subList(1, lines.size - 1)
        assertEquals(body.size, Regex("<li>").findAll(output).count())
        return body.map { assertNotNull(LIST_ITEM.matchEntire(it), it).groupValues[1] }
    }

    private fun paragraphItems(unit: TextUnit, output: String): List<String> {
        val lines = output.lines()
        val bodies = lines.map { assertNotNull(PARAGRAPH.matchEntire(it), it).groupValues[1] }
        assertEquals(lines.size, Regex("<p>").findAll(output).count())
        if (unit == TextUnit.PARAGRAPHS) return bodies
        assertEquals(1, bodies.size, output)
        return inlineItems(unit, bodies.single())
    }

    private fun inlineItems(unit: TextUnit, text: String): List<String> =
        if (unit == TextUnit.WORDS) text.split(" ") else sentencesOf(text)

    private fun assertItemShape(unit: TextUnit, item: String) {
        when (unit) {
            TextUnit.WORDS -> assertTrue(WORD.matches(item), item)
            TextUnit.SENTENCES ->
                assertTrue(item.first().isUpperCase() && item.endsWith(".") && periodsIn(item) == 1, item)
            TextUnit.PARAGRAPHS ->
                assertTrue(item.first().isUpperCase() && item.endsWith(".") && '\n' !in item, item)
        }
    }

    private fun unitsIn(unit: TextUnit, output: String): Int = when (unit) {
        TextUnit.WORDS -> wordsOf(output).size
        TextUnit.SENTENCES -> periodsIn(output)
        TextUnit.PARAGRAPHS -> output.split("\n\n").size
    }

    private fun generate(seed: Long, options: Map<String, String>): UtilityResult =
        LoremTool(Random(seed)).run(request(options))

    private fun request(options: Map<String, String>) =
        UtilityRequest(ByteArray(0), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun unitOptions(unit: TextUnit, count: Int): Map<String, String> =
        mapOf(UNIT to unit.name, COUNT to count.toString())

    private fun text(result: UtilityResult): String = result.output.toString(Charsets.UTF_8)

    private fun contentOf(text: String): String = text.replace(TAG, " ").trim().replace(WHITESPACE, " ")

    private fun wordsOf(text: String): List<String> = text.trim().split(WHITESPACE).filter { it.isNotEmpty() }

    private fun sentencesOf(text: String): List<String> = text.trim().split(SENTENCE_BREAK).filter { it.isNotEmpty() }

    private fun periodsIn(text: String): Int = text.count { it == '.' }

    private fun wordCount(sentence: String): Int = sentence.split(" ").size

    private fun bare(word: String): String = word.trim(',', '.').lowercase(Locale.ROOT)

    data class CountCase(val label: String, val unit: TextUnit, val count: Int) {
        override fun toString(): String = label
    }

    data class OpeningCase(val label: String, val unit: TextUnit, val form: Form, val minWords: Int, val maxWords: Int) {
        override fun toString(): String = label
    }

    data class OffCase(
        val label: String,
        val unit: TextUnit,
        val form: Form,
        val count: Int,
        val minWords: Int,
        val maxWords: Int
    ) {
        override fun toString(): String = label
    }

    data class FormCase(val label: String, val unit: TextUnit, val form: Form, val count: Int) {
        override fun toString(): String = label
    }

    data class BoundsCase(
        val label: String,
        val minSentences: Int,
        val maxSentences: Int,
        val minWords: Int,
        val maxWords: Int,
        val lorem: Boolean
    ) {
        override fun toString(): String = label
    }

    data class VocabularyCase(val label: String, val unit: TextUnit, val form: Form, val count: Int, val lorem: Boolean) {
        override fun toString(): String = label
    }

    data class InvertedCase(val label: String, val options: Map<String, String>, val keys: Set<String>) {
        override fun toString(): String = label
    }

    data class InvalidCase(val label: String, val key: String, val value: String) {
        override fun toString(): String = label
    }

    data class AcceptedCase(val label: String, val options: Map<String, String>) {
        override fun toString(): String = label
    }

    companion object {
        private const val UNIT = LoremTool.OPTION_UNIT
        private const val COUNT = LoremTool.OPTION_COUNT
        private const val START = LoremTool.OPTION_START_WITH_LOREM
        private const val FORM = LoremTool.OPTION_FORM
        private const val MIN_SENTENCES = LoremTool.OPTION_MIN_SENTENCES
        private const val MAX_SENTENCES = LoremTool.OPTION_MAX_SENTENCES
        private const val MIN_WORDS = LoremTool.OPTION_MIN_WORDS
        private const val MAX_WORDS = LoremTool.OPTION_MAX_WORDS
        private val SEEDS = listOf(1L, 7L, 42L, 2024L, -99L)
        private val TOGGLES = listOf("true", "false")
        private val OPENING_WORDS = LoremTool.OPENING.split(" ")
        private val OPENING_SIZE = OPENING_WORDS.size
        private val VOCABULARY = LoremTool.VOCABULARY.toSet()
        private val TAG = Regex("<[^>]+>")
        private val WHITESPACE = Regex("\\s+")
        private val SENTENCE_BREAK = Regex("(?<=\\.)\\s+")
        private val TOKEN = Regex("[A-Za-z]+[,.]?")
        private val WORD = Regex("[A-Za-z]+")
        private val LIST_ITEM = Regex(" {2}<li>([^<>\\n]+)</li>")
        private val PARAGRAPH = Regex("<p>([^<>\\n]+)</p>")
        private val PLAIN = Form.PLAIN_TEXT
        private val BULLETS = Form.HTML_UNORDERED_LIST
        private val NUMBERED = Form.HTML_ORDERED_LIST
        private val HTML_P = Form.HTML_PARAGRAPHS

        @JvmStatic
        fun countCases(): List<CountCase> = listOf(1, 2, 5, 500).flatMap { count ->
            TextUnit.entries.map { CountCase("${it.name} x $count", it, count) }
        }

        @JvmStatic
        fun openingCases(): List<OpeningCase> = listOf(
            OpeningCase("sentences plain 1..1", TextUnit.SENTENCES, PLAIN, 1, 1),
            OpeningCase("sentences bullets 2..3", TextUnit.SENTENCES, BULLETS, 2, 3),
            OpeningCase("sentences numbered 4..4", TextUnit.SENTENCES, NUMBERED, 4, 4),
            OpeningCase("paragraphs plain 1..4", TextUnit.PARAGRAPHS, PLAIN, 1, 4),
            OpeningCase("paragraphs html 3..3", TextUnit.PARAGRAPHS, HTML_P, 3, 3),
            OpeningCase("paragraphs bullets 5..5", TextUnit.PARAGRAPHS, BULLETS, 5, 5),
            OpeningCase("sentences html 5..15", TextUnit.SENTENCES, HTML_P, 5, 15),
            OpeningCase("paragraphs numbered 1..40", TextUnit.PARAGRAPHS, NUMBERED, 1, 40),
            OpeningCase("sentences plain 40..40", TextUnit.SENTENCES, PLAIN, 40, 40),
            OpeningCase("paragraphs plain 6..9", TextUnit.PARAGRAPHS, PLAIN, 6, 9)
        )

        @JvmStatic
        fun offCases(): List<OffCase> = listOf(
            OffCase("words plain 2", TextUnit.WORDS, PLAIN, 2, 5, 15),
            OffCase("words plain 5", TextUnit.WORDS, PLAIN, 5, 5, 15),
            OffCase("words bullets 500", TextUnit.WORDS, BULLETS, 500, 5, 15),
            OffCase("sentences plain 1 with max 3 words", TextUnit.SENTENCES, PLAIN, 1, 1, 3),
            OffCase("sentences numbered 50", TextUnit.SENTENCES, NUMBERED, 50, 5, 15),
            OffCase("paragraphs plain 1", TextUnit.PARAGRAPHS, PLAIN, 1, 5, 15),
            OffCase("paragraphs html 20 with max 4 words", TextUnit.PARAGRAPHS, HTML_P, 20, 1, 4)
        )

        @JvmStatic
        fun formCases(): List<FormCase> = listOf(
            FormCase("words plain", TextUnit.WORDS, PLAIN, 9),
            FormCase("words bullets", TextUnit.WORDS, BULLETS, 1),
            FormCase("words numbered", TextUnit.WORDS, NUMBERED, 7),
            FormCase("words html", TextUnit.WORDS, HTML_P, 4),
            FormCase("sentences plain", TextUnit.SENTENCES, PLAIN, 6),
            FormCase("sentences bullets", TextUnit.SENTENCES, BULLETS, 3),
            FormCase("sentences numbered", TextUnit.SENTENCES, NUMBERED, 1),
            FormCase("sentences html", TextUnit.SENTENCES, HTML_P, 8),
            FormCase("paragraphs plain", TextUnit.PARAGRAPHS, PLAIN, 5),
            FormCase("paragraphs bullets", TextUnit.PARAGRAPHS, BULLETS, 4),
            FormCase("paragraphs numbered", TextUnit.PARAGRAPHS, NUMBERED, 2),
            FormCase("paragraphs html", TextUnit.PARAGRAPHS, HTML_P, 1)
        )

        @JvmStatic
        fun boundsCases(): List<BoundsCase> = listOf(
            BoundsCase("defaults", 3, 7, 5, 15, true),
            BoundsCase("minimum 1/1 and 1/1", 1, 1, 1, 1, false),
            BoundsCase("maximum 20/20 and 40/40", 20, 20, 40, 40, true),
            BoundsCase("full ranges", 1, 20, 1, 40, false),
            BoundsCase("full ranges with opening", 1, 20, 1, 40, true),
            BoundsCase("equal 4/4 and 9/9", 4, 4, 9, 9, true),
            BoundsCase("equal 2/2 and opening length 5/5", 2, 2, 5, 5, true),
            BoundsCase("many sentences of one word", 20, 20, 1, 1, false),
            BoundsCase("one sentence of forty words", 1, 1, 40, 40, true),
            BoundsCase("narrow 6..11 and 3..8", 6, 11, 3, 8, true),
            BoundsCase("narrow 10..12 and 20..25", 10, 12, 20, 25, false)
        )

        @JvmStatic
        fun vocabularyCases(): List<VocabularyCase> = listOf(
            VocabularyCase("words plain with opening", TextUnit.WORDS, PLAIN, 500, true),
            VocabularyCase("words plain without opening", TextUnit.WORDS, PLAIN, 500, false),
            VocabularyCase("words bullets with opening", TextUnit.WORDS, BULLETS, 50, true),
            VocabularyCase("sentences plain with opening", TextUnit.SENTENCES, PLAIN, 300, true),
            VocabularyCase("sentences plain without opening", TextUnit.SENTENCES, PLAIN, 300, false),
            VocabularyCase("sentences numbered without opening", TextUnit.SENTENCES, NUMBERED, 40, false),
            VocabularyCase("paragraphs plain with opening", TextUnit.PARAGRAPHS, PLAIN, 40, true),
            VocabularyCase("paragraphs plain without opening", TextUnit.PARAGRAPHS, PLAIN, 40, false),
            VocabularyCase("paragraphs html with opening", TextUnit.PARAGRAPHS, HTML_P, 20, true)
        )

        @JvmStatic
        fun invertedCases(): List<InvertedCase> = listOf(
            InvertedCase("sentences 5 over 4", mapOf(MIN_SENTENCES to "5", MAX_SENTENCES to "4"), setOf(MAX_SENTENCES)),
            InvertedCase("sentences 20 over 1", mapOf(MIN_SENTENCES to "20", MAX_SENTENCES to "1"), setOf(MAX_SENTENCES)),
            InvertedCase("words 6 over 5", mapOf(MIN_WORDS to "6", MAX_WORDS to "5"), setOf(MAX_WORDS)),
            InvertedCase("words 40 over 1", mapOf(MIN_WORDS to "40", MAX_WORDS to "1"), setOf(MAX_WORDS)),
            InvertedCase(
                "both inverted",
                mapOf(MIN_SENTENCES to "9", MAX_SENTENCES to "2", MIN_WORDS to "30", MAX_WORDS to "10"),
                setOf(MAX_SENTENCES, MAX_WORDS)
            ),
            InvertedCase("max sentences below default min", mapOf(MAX_SENTENCES to "2"), setOf(MAX_SENTENCES)),
            InvertedCase("min sentences above default max", mapOf(MIN_SENTENCES to "8"), setOf(MAX_SENTENCES)),
            InvertedCase("max words below default min", mapOf(MAX_WORDS to "4"), setOf(MAX_WORDS)),
            InvertedCase("min words above default max", mapOf(MIN_WORDS to "16"), setOf(MAX_WORDS)),
            InvertedCase(
                "inverted words with sentence unit",
                mapOf(UNIT to "SENTENCES", MIN_SENTENCES to "9", MAX_SENTENCES to "3", MIN_WORDS to "9", MAX_WORDS to "3"),
                setOf(MAX_WORDS)
            )
        )

        @JvmStatic
        fun invalidCases(): List<InvalidCase> = listOf(
            InvalidCase("count 0", COUNT, "0"),
            InvalidCase("count 501", COUNT, "501"),
            InvalidCase("count negative", COUNT, "-5"),
            InvalidCase("count not a number", COUNT, "ten"),
            InvalidCase("count empty", COUNT, ""),
            InvalidCase("count decimal", COUNT, "2.5"),
            InvalidCase("unknown unit", UNIT, "LINES"),
            InvalidCase("unknown form", FORM, "HTML_TABLE"),
            InvalidCase("toggle not boolean", START, "yes"),
            InvalidCase("min sentences 0", MIN_SENTENCES, "0"),
            InvalidCase("min sentences 21", MIN_SENTENCES, "21"),
            InvalidCase("max sentences 0", MAX_SENTENCES, "0"),
            InvalidCase("max sentences 21", MAX_SENTENCES, "21"),
            InvalidCase("min words 0", MIN_WORDS, "0"),
            InvalidCase("min words 41", MIN_WORDS, "41"),
            InvalidCase("max words 0", MAX_WORDS, "0"),
            InvalidCase("max words 41", MAX_WORDS, "41")
        )

        @JvmStatic
        fun acceptedCases(): List<AcceptedCase> = listOf(
            AcceptedCase("count 1", mapOf(COUNT to "1")),
            AcceptedCase("count 500", mapOf(COUNT to "500")),
            AcceptedCase("count padded", mapOf(COUNT to " 7 ")),
            AcceptedCase("sentences 1..1", mapOf(MIN_SENTENCES to "1", MAX_SENTENCES to "1")),
            AcceptedCase("sentences 20..20", mapOf(MIN_SENTENCES to "20", MAX_SENTENCES to "20")),
            AcceptedCase("words 1..1", mapOf(MIN_WORDS to "1", MAX_WORDS to "1")),
            AcceptedCase("words 40..40", mapOf(MIN_WORDS to "40", MAX_WORDS to "40")),
            AcceptedCase(
                "all maxima",
                mapOf(COUNT to "10", MIN_SENTENCES to "20", MAX_SENTENCES to "20", MIN_WORDS to "40", MAX_WORDS to "40")
            ),
            AcceptedCase("words numbered without opening", mapOf(UNIT to "WORDS", FORM to "HTML_ORDERED_LIST", START to "false")),
            AcceptedCase(
                "inverted bounds ignored with word unit",
                mapOf(UNIT to "WORDS", MIN_SENTENCES to "9", MAX_SENTENCES to "3", MIN_WORDS to "9", MAX_WORDS to "3")
            )
        )
    }
}
