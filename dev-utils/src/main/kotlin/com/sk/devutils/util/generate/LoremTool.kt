package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Locale
import java.util.Random
import java.util.concurrent.CancellationException

class LoremTool(private val random: Random = SecureRandomFactory.shared()) : Utility {

    enum class TextUnit { WORDS, SENTENCES, PARAGRAPHS }

    enum class Form { PLAIN_TEXT, HTML_UNORDERED_LIST, HTML_ORDERED_LIST, HTML_PARAGRAPHS }

    private data class Settings(
        val unit: TextUnit,
        val count: Int,
        val startWithLorem: Boolean,
        val form: Form,
        val minSentences: Int,
        val maxSentences: Int,
        val minWords: Int,
        val maxWords: Int
    )

    private class Draft(val items: List<String>, val words: Int, val sentences: Int)

    private class Tally {
        var words = 0
        var sentences = 0
    }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.lorem.name"),
        category = UtilityCategory.GENERATION,
        summary = Messages.text("utility.lorem.summary"),
        inputKind = InputKind.NONE,
        options = listOf(
            UtilityOption.Choice(OPTION_UNIT, label(OPTION_UNIT), UNITS, TextUnit.PARAGRAPHS.name),
            UtilityOption.IntRange(OPTION_COUNT, label(OPTION_COUNT), MIN_COUNT, MAX_COUNT, DEFAULT_COUNT),
            UtilityOption.Toggle(OPTION_START_WITH_LOREM, label(OPTION_START_WITH_LOREM), true),
            UtilityOption.Choice(OPTION_FORM, label(OPTION_FORM), FORMS, Form.PLAIN_TEXT.name),
            sentenceBound(OPTION_MIN_SENTENCES, DEFAULT_MIN_SENTENCES),
            sentenceBound(OPTION_MAX_SENTENCES, DEFAULT_MAX_SENTENCES),
            wordBound(OPTION_MIN_WORDS, DEFAULT_MIN_WORDS),
            wordBound(OPTION_MAX_WORDS, DEFAULT_MAX_WORDS)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        return listOfNotNull(
            if (settings.unit == TextUnit.PARAGRAPHS) {
                boundFinding(OPTION_MAX_SENTENCES, settings.minSentences, settings.maxSentences, MAX_SENTENCES)
            } else {
                null
            },
            if (settings.unit != TextUnit.WORDS) {
                boundFinding(OPTION_MAX_WORDS, settings.minWords, settings.maxWords, MAX_WORDS)
            } else {
                null
            }
        )
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val draft = when (settings.unit) {
            TextUnit.WORDS -> words(settings)
            TextUnit.SENTENCES -> sentences(settings, request.cancellation)
            TextUnit.PARAGRAPHS -> paragraphs(settings, request.cancellation)
        }
        val html = settings.form != Form.PLAIN_TEXT
        val details = linkedMapOf(
            DETAIL_UNIT to settings.unit.name,
            DETAIL_COUNT to settings.count.toString(),
            DETAIL_FORM to settings.form.name,
            DETAIL_WORDS to draft.words.toString()
        )
        if (settings.unit != TextUnit.WORDS) details[DETAIL_SENTENCES] = draft.sentences.toString()
        if (settings.unit == TextUnit.PARAGRAPHS) details[DETAIL_PARAGRAPHS] = draft.items.size.toString()
        val rows = details.map { (key, value) -> Messages.text("utility.lorem.row.$key") to shown(key, value) }
        return UtilityResult(
            output = render(settings, draft.items).toByteArray(request.charset),
            outputSyntax = if (html) SyntaxStyle.HTML else SyntaxStyle.NONE,
            details = details,
            warnings = warningsFor(settings),
            preview = PreviewModel.KeyValueTable(rows)
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun words(settings: Settings): Draft {
        val opening = if (settings.startWithLorem) OPENING_WORDS.take(settings.count) else emptyList()
        val chosen = opening + draw(settings.count - opening.size, opening.lastOrNull())
        val words = if (opening.isEmpty()) chosen else listOf(capitalized(chosen.first())) + chosen.drop(1)
        return Draft(words, words.size, 0)
    }

    private fun sentences(settings: Settings, cancellation: CancellationToken): Draft {
        val tally = Tally()
        val items = List(settings.count) { index ->
            checkCancelled(cancellation)
            sentence(settings, settings.startWithLorem && index == 0, tally)
        }
        return Draft(items, tally.words, tally.sentences)
    }

    private fun paragraphs(settings: Settings, cancellation: CancellationToken): Draft {
        val tally = Tally()
        val items = List(settings.count) { index ->
            val size = between(settings.minSentences, settings.maxSentences)
            List(size) { position ->
                checkCancelled(cancellation)
                sentence(settings, settings.startWithLorem && index == 0 && position == 0, tally)
            }.joinToString(" ")
        }
        return Draft(items, tally.words, tally.sentences)
    }

    private fun sentence(settings: Settings, opening: Boolean, tally: Tally): String {
        val drawn = between(settings.minWords, settings.maxWords)
        val words = if (opening) {
            val size = maxOf(drawn, OPENING_WORDS.size)
            (OPENING_WORDS + draw(size - OPENING_WORDS.size, OPENING_WORDS.last())).toMutableList()
        } else {
            draw(drawn, null).toMutableList()
        }
        addComma(words, if (opening) OPENING_WORDS.lastIndex else COMMA_FIRST_INDEX)
        tally.words += words.size
        tally.sentences++
        words[0] = capitalized(words[0])
        return words.joinToString(" ") + "."
    }

    private fun addComma(words: MutableList<String>, firstIndex: Int) {
        val lastIndex = words.size - COMMA_TAIL_WORDS
        if (words.size < COMMA_MIN_WORDS || lastIndex < firstIndex || !random.nextBoolean()) return
        val index = firstIndex + random.nextInt(lastIndex - firstIndex + 1)
        words[index] = words[index] + ","
    }

    private fun draw(size: Int, previous: String?): List<String> {
        var last = previous
        return List(size) {
            var word = VOCABULARY[random.nextInt(VOCABULARY.size)]
            if (word == last) word = VOCABULARY[(VOCABULARY.indexOf(word) + 1) % VOCABULARY.size]
            last = word
            word
        }
    }

    private fun between(min: Int, max: Int): Int = min + random.nextInt(max - min + 1)

    private fun render(settings: Settings, items: List<String>): String = when (settings.form) {
        Form.PLAIN_TEXT -> items.joinToString(plainSeparator(settings.unit))
        Form.HTML_UNORDERED_LIST -> htmlList("ul", items)
        Form.HTML_ORDERED_LIST -> htmlList("ol", items)
        Form.HTML_PARAGRAPHS ->
            if (settings.unit == TextUnit.PARAGRAPHS) {
                items.joinToString("\n") { "<p>$it</p>" }
            } else {
                "<p>" + items.joinToString(" ") + "</p>"
            }
    }

    private fun htmlList(tag: String, items: List<String>): String =
        (listOf("<$tag>") + items.map { "$LIST_INDENT<li>$it</li>" } + listOf("</$tag>")).joinToString("\n")

    private fun plainSeparator(unit: TextUnit): String = if (unit == TextUnit.PARAGRAPHS) "\n\n" else " "

    private fun warningsFor(settings: Settings): List<String> {
        if (!settings.startWithLorem) return emptyList()
        val openingSize = OPENING_WORDS.size.toString()
        return when {
            settings.unit == TextUnit.WORDS && settings.count < OPENING_WORDS.size ->
                listOf(Messages.text("utility.lorem.warning.openingShortened", settings.count.toString(), openingSize))
            settings.unit != TextUnit.WORDS && settings.maxWords < OPENING_WORDS.size ->
                listOf(Messages.text("utility.lorem.warning.openingLengthened", openingSize, settings.maxWords.toString()))
            else -> emptyList()
        }
    }

    private fun shown(key: String, value: String): String = when (key) {
        DETAIL_UNIT -> Messages.text("utility.lorem.unit.$value")
        DETAIL_FORM -> Messages.text("utility.lorem.form.$value")
        else -> value
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ID)
    }

    private fun boundFinding(key: String, min: Int, max: Int, upper: Int): UtilityFinding? {
        if (min <= max) return null
        val allowed = listOf(Messages.text("option.allowed.range", min.toString(), upper.toString()))
        return UtilityFinding(key, Messages.text("utility.lorem.invalid.bounds", max.toString(), min.toString()), allowed, null)
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option -> options[option.key]?.let { checkOption(option, it) } }

    private fun checkOption(option: UtilityOption, value: String): UtilityFinding? = when (option) {
        is UtilityOption.Choice ->
            if (value.trim() in option.values) {
                null
            } else {
                UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
            }
        is UtilityOption.Toggle ->
            if (value.trim() == TRUE_VALUE || value.trim() == FALSE_VALUE) {
                null
            } else {
                UtilityFinding(option.key, Messages.text("option.invalid.toggle"), listOf(TRUE_VALUE, FALSE_VALUE), null)
            }
        is UtilityOption.IntRange -> rangeFinding(option, value)
        is UtilityOption.TextField, is UtilityOption.Charset, is UtilityOption.MultiChoice -> null
    }

    private fun rangeFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
        val number = value.trim().toIntOrNull()
        if (number != null && number in option.min..option.max) return null
        val min = option.min.toString()
        val max = option.max.toString()
        val allowed = listOf(Messages.text("option.allowed.range", min, max))
        return UtilityFinding(option.key, Messages.text("option.invalid.integer", min, max), allowed, null)
    }

    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        unit = TextUnit.valueOf(options[OPTION_UNIT]?.trim() ?: TextUnit.PARAGRAPHS.name),
        count = number(options, OPTION_COUNT, DEFAULT_COUNT),
        startWithLorem = options[OPTION_START_WITH_LOREM]?.trim()?.let { it == TRUE_VALUE } ?: true,
        form = Form.valueOf(options[OPTION_FORM]?.trim() ?: Form.PLAIN_TEXT.name),
        minSentences = number(options, OPTION_MIN_SENTENCES, DEFAULT_MIN_SENTENCES),
        maxSentences = number(options, OPTION_MAX_SENTENCES, DEFAULT_MAX_SENTENCES),
        minWords = number(options, OPTION_MIN_WORDS, DEFAULT_MIN_WORDS),
        maxWords = number(options, OPTION_MAX_WORDS, DEFAULT_MAX_WORDS)
    )

    private fun number(options: Map<String, String>, key: String, default: Int): Int =
        options[key]?.trim()?.toInt() ?: default

    private fun sentenceBound(key: String, default: Int): UtilityOption.IntRange =
        UtilityOption.IntRange(key, label(key), MIN_SENTENCES, MAX_SENTENCES, default, PARAGRAPH_UNITS)

    private fun wordBound(key: String, default: Int): UtilityOption.IntRange =
        UtilityOption.IntRange(key, label(key), MIN_WORDS, MAX_WORDS, default, SENTENCE_UNITS)

    private fun label(key: String): String = Messages.text("utility.lorem.option.$key")

    companion object {
        const val ID = "lorem"
        const val OPTION_UNIT = "unit"
        const val OPTION_COUNT = "count"
        const val OPTION_START_WITH_LOREM = "startWithLorem"
        const val OPTION_FORM = "form"
        const val OPTION_MIN_SENTENCES = "minSentences"
        const val OPTION_MAX_SENTENCES = "maxSentences"
        const val OPTION_MIN_WORDS = "minWords"
        const val OPTION_MAX_WORDS = "maxWords"
        const val DETAIL_UNIT = "unit"
        const val DETAIL_COUNT = "count"
        const val DETAIL_FORM = "form"
        const val DETAIL_WORDS = "words"
        const val DETAIL_SENTENCES = "sentences"
        const val DETAIL_PARAGRAPHS = "paragraphs"
        const val OPENING = "Lorem ipsum dolor sit amet"
        const val MIN_COUNT = 1
        const val MAX_COUNT = 500
        const val DEFAULT_COUNT = 3
        const val MIN_SENTENCES = 1
        const val MAX_SENTENCES = 20
        const val DEFAULT_MIN_SENTENCES = 3
        const val DEFAULT_MAX_SENTENCES = 7
        const val MIN_WORDS = 1
        const val MAX_WORDS = 40
        const val DEFAULT_MIN_WORDS = 5
        const val DEFAULT_MAX_WORDS = 15
        private const val COMMA_MIN_WORDS = 8
        private const val COMMA_FIRST_INDEX = 2
        private const val COMMA_TAIL_WORDS = 3
        private const val LIST_INDENT = "  "
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        val UNITS: List<String> = TextUnit.entries.map { it.name }
        val FORMS: List<String> = Form.entries.map { it.name }
        private val PARAGRAPH_UNITS: OptionCondition = OptionCondition.Equals(OPTION_UNIT, TextUnit.PARAGRAPHS.name)
        private val SENTENCE_UNITS: OptionCondition =
            OptionCondition.Equals(OPTION_UNIT, TextUnit.SENTENCES.name, TextUnit.PARAGRAPHS.name)
        val OPENING_WORDS: List<String> = OPENING.lowercase(Locale.ROOT).split(" ")
        val VOCABULARY: List<String> = (
            "lorem ipsum dolor sit amet consectetur adipiscing elit sed do eiusmod tempor incididunt ut labore " +
                "et dolore magna aliqua enim ad minim veniam quis nostrud exercitation ullamco laboris nisi " +
                "aliquip ex ea commodo consequat duis aute irure in reprehenderit voluptate velit esse cillum " +
                "eu fugiat nulla pariatur excepteur sint occaecat cupidatat non proident sunt culpa qui officia " +
                "deserunt mollit anim id est laborum"
            ).split(" ").distinct()

        private fun capitalized(word: String): String = word.replaceFirstChar { it.titlecase(Locale.ROOT) }
    }
}
