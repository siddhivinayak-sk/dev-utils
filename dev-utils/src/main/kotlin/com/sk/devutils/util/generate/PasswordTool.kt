package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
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
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.ln

class PasswordTool(private val random: SecureRandom = SecureRandomFactory.shared()) : Utility {

    enum class Mode { CHARACTERS, PRONOUNCEABLE, PASSPHRASE }

    enum class Strength { VERY_WEAK, WEAK, FAIR, STRONG, VERY_STRONG }

    private data class Settings(
        val mode: Mode,
        val length: Int,
        val lowercase: Boolean,
        val uppercase: Boolean,
        val digits: Boolean,
        val symbols: Boolean,
        val symbolSet: String,
        val excludeAmbiguous: Boolean,
        val wordCount: Int,
        val separator: String,
        val capitalize: Boolean,
        val includeNumber: Boolean,
        val count: Int
    )

    private class Generated(val passwords: List<String>, val factors: List<Int>, val details: Map<String, String>)

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.password.name"),
        category = UtilityCategory.GENERATION,
        summary = Messages.text("utility.password.summary"),
        inputKind = InputKind.NONE,
        options = listOf(
            UtilityOption.Choice(OPTION_MODE, label(OPTION_MODE), MODES, Mode.CHARACTERS.name),
            UtilityOption.IntRange(OPTION_LENGTH, label(OPTION_LENGTH), MIN_LENGTH, MAX_LENGTH, DEFAULT_LENGTH, CHARACTER_MODES),
            UtilityOption.Toggle(OPTION_LOWERCASE, label(OPTION_LOWERCASE), true, CHARACTER_MODES),
            UtilityOption.Toggle(OPTION_UPPERCASE, label(OPTION_UPPERCASE), true, CHARACTER_MODES),
            UtilityOption.Toggle(OPTION_DIGITS, label(OPTION_DIGITS), true, CHARACTER_MODES),
            UtilityOption.Toggle(OPTION_SYMBOLS, label(OPTION_SYMBOLS), true, CHARACTER_MODES),
            UtilityOption.TextField(
                OPTION_SYMBOL_SET,
                label(OPTION_SYMBOL_SET),
                DEFAULT_SYMBOLS,
                false,
                visibleWhen = OptionCondition.IsTrue(OPTION_SYMBOLS)
            ),
            UtilityOption.Toggle(
                OPTION_EXCLUDE_AMBIGUOUS,
                label(OPTION_EXCLUDE_AMBIGUOUS),
                false,
                OptionCondition.Any(CHARACTER_MODES, OptionCondition.IsTrue(OPTION_INCLUDE_NUMBER))
            ),
            UtilityOption.IntRange(OPTION_WORD_COUNT, label(OPTION_WORD_COUNT), MIN_WORDS, MAX_WORDS, DEFAULT_WORDS, PASSPHRASE_MODE),
            UtilityOption.TextField(OPTION_SEPARATOR, label(OPTION_SEPARATOR), DEFAULT_SEPARATOR, false, visibleWhen = PASSPHRASE_MODE),
            UtilityOption.Toggle(OPTION_CAPITALIZE, label(OPTION_CAPITALIZE), false, PASSPHRASE_MODE),
            UtilityOption.Toggle(OPTION_INCLUDE_NUMBER, label(OPTION_INCLUDE_NUMBER), false, PASSPHRASE_MODE),
            UtilityOption.IntRange(OPTION_COUNT, label(OPTION_COUNT), MIN_COUNT, MAX_COUNT, DEFAULT_COUNT)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        return configurationFindings(settingsOf(request.options))
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val generated = when (settings.mode) {
            Mode.CHARACTERS -> characters(settings)
            Mode.PRONOUNCEABLE -> pronounceable(settings)
            Mode.PASSPHRASE -> passphrases(settings)
        }
        return result(settings, generated, request)
    }

    override fun supportsStreaming(): Boolean = false

    private fun characters(settings: Settings): Generated {
        val pools = classPools(settings)
        val union = pools.joinToString("")
        val positions = pools + List(settings.length - pools.size) { union }
        val passwords = List(settings.count) {
            val chars = CharArray(positions.size) { index -> pick(positions[index]) }
            shuffle(chars)
            String(chars)
        }
        val details = linkedMapOf(
            DETAIL_LENGTH to settings.length.toString(),
            DETAIL_CHARACTER_SET_SIZE to union.length.toString()
        )
        return Generated(passwords, List(settings.length) { union.length }, details)
    }

    private fun pronounceable(settings: Settings): Generated {
        val positions = pronounceablePositions(settings)
        val passwords = List(settings.count) { String(CharArray(positions.size) { index -> pick(positions[index]) }) }
        val details = linkedMapOf(DETAIL_LENGTH to settings.length.toString())
        return Generated(passwords, positions.map { it.length }, details)
    }

    private fun passphrases(settings: Settings): Generated {
        val words = wordlist
        val digits = available(DIGIT_CHARACTERS, settings.excludeAmbiguous)
        val passwords = List(settings.count) { passphrase(settings, words, digits) }
        val factors = List(settings.wordCount) { words.size } +
            if (settings.includeNumber) listOf(settings.wordCount, digits.length) else emptyList()
        val details = linkedMapOf(
            DETAIL_WORD_COUNT to settings.wordCount.toString(),
            DETAIL_WORDLIST_SIZE to words.size.toString(),
            DETAIL_BITS_PER_WORD to formatBits(log2(words.size))
        )
        return Generated(passwords, factors, details)
    }

    private fun passphrase(settings: Settings, words: List<String>, digits: String): String {
        val chosen = MutableList(settings.wordCount) { words[random.nextInt(words.size)] }
        if (settings.capitalize) {
            chosen.replaceAll { word -> word.replaceFirstChar { it.titlecase(Locale.ROOT) } }
        }
        if (settings.includeNumber) {
            val index = random.nextInt(chosen.size)
            chosen[index] = chosen[index] + pick(digits)
        }
        return chosen.joinToString(settings.separator)
    }

    private fun pronounceablePositions(settings: Settings): List<String> {
        val exclude = settings.excludeAmbiguous
        val lowerConsonants = available(CONSONANTS, exclude)
        val upperConsonants = available(CONSONANTS.uppercase(Locale.ROOT), exclude)
        val lowerVowels = available(VOWELS, exclude)
        val upperVowels = available(VOWELS.uppercase(Locale.ROOT), exclude)
        val letters = settings.length - reservedLength(settings)
        val letterPositions = List(letters) { index ->
            val consonant = index % 2 == 0
            when {
                !settings.uppercase -> if (consonant) lowerConsonants else lowerVowels
                !settings.lowercase -> if (consonant) upperConsonants else upperVowels
                index == 0 -> upperConsonants
                consonant -> lowerConsonants + upperConsonants
                else -> lowerVowels
            }
        }
        val digitPositions = if (settings.digits) {
            List(PRONOUNCEABLE_DIGITS) { available(DIGIT_CHARACTERS, exclude) }
        } else {
            emptyList()
        }
        val symbolPositions = if (settings.symbols) listOf(symbolPool(settings)) else emptyList()
        return letterPositions + digitPositions + symbolPositions
    }

    private fun result(settings: Settings, generated: Generated, request: UtilityRequest): UtilityResult {
        val bits = generated.factors.sumOf { log2(it) }
        val strength = strengthOf(bits)
        val bitsText = formatBits(bits)
        val strengthName = Messages.text("utility.password.strength.${strength.name}")
        val rating = Messages.text("utility.password.rating", strengthName, bitsText)
        val lines = generated.passwords.map { Messages.text("utility.password.line", it, rating) }
        val details = linkedMapOf(DETAIL_MODE to settings.mode.name, DETAIL_COUNT to generated.passwords.size.toString())
        details.putAll(generated.details)
        if (settings.excludeAmbiguous) details[DETAIL_EXCLUDED] = AMBIGUOUS_CHARACTERS
        details[DETAIL_GENERATION_SPACE] = generationSpace(generated.factors)
        details[DETAIL_ENTROPY_BITS] = bitsText
        details[DETAIL_STRENGTH] = strength.name
        val summary = details.map { (key, value) -> Messages.text("utility.password.row.$key") to shown(key, value) }
        val rows = summary + generated.passwords.map { it to rating }
        val warnings = if (strength <= Strength.WEAK) {
            listOf(Messages.text("utility.password.warning.weak", strengthName, bitsText, STRONG_BITS.toString()))
        } else {
            emptyList()
        }
        return UtilityResult(
            output = lines.joinToString("\n").toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = warnings,
            preview = PreviewModel.KeyValueTable(rows)
        )
    }

    private fun shown(key: String, value: String): String = when (key) {
        DETAIL_MODE -> Messages.text("utility.password.mode.$value")
        DETAIL_STRENGTH -> Messages.text("utility.password.strength.$value")
        else -> value
    }

    private fun generationSpace(factors: List<Int>): String =
        factors.groupingBy { it }.eachCount().entries.joinToString(" \u00d7 ") { (base, power) ->
            if (power == 1) base.toString() else "$base^$power"
        }

    private fun pick(pool: String): Char = pool[random.nextInt(pool.length)]

    private fun shuffle(chars: CharArray) {
        for (index in chars.lastIndex downTo 1) {
            val other = random.nextInt(index + 1)
            val held = chars[index]
            chars[index] = chars[other]
            chars[other] = held
        }
    }

    private fun classPools(settings: Settings): List<String> = buildList {
        val exclude = settings.excludeAmbiguous
        if (settings.lowercase) add(available(LOWERCASE_CHARACTERS, exclude))
        if (settings.uppercase) add(available(UPPERCASE_CHARACTERS, exclude))
        if (settings.digits) add(available(DIGIT_CHARACTERS, exclude))
        if (settings.symbols) add(symbolPool(settings))
    }

    private fun symbolPool(settings: Settings): String =
        available(settings.symbolSet.toList().distinct().joinToString(""), settings.excludeAmbiguous)

    private fun reservedLength(settings: Settings): Int =
        (if (settings.digits) PRONOUNCEABLE_DIGITS else 0) + (if (settings.symbols) 1 else 0)

    private fun letterCases(settings: Settings): Int = listOf(settings.lowercase, settings.uppercase).count { it }

    private fun configurationFindings(settings: Settings): List<UtilityFinding> {
        if (settings.mode == Mode.PASSPHRASE) return listOfNotNull(separatorFinding(settings.separator))
        val findings = mutableListOf<UtilityFinding>()
        val letters = letterCases(settings)
        if (settings.mode == Mode.CHARACTERS && classPools(settings).isEmpty()) {
            findings += finding(OPTION_LOWERCASE, Messages.text("utility.password.invalid.noClass"))
        }
        if (settings.mode == Mode.PRONOUNCEABLE && letters == 0) {
            findings += finding(OPTION_LOWERCASE, Messages.text("utility.password.invalid.noLetters"))
        }
        if (settings.symbols) symbolFinding(settings)?.let { findings += it }
        if (findings.isNotEmpty()) return findings
        val minimum = if (settings.mode == Mode.CHARACTERS) {
            classPools(settings).size
        } else {
            letters + reservedLength(settings)
        }
        if (settings.length < minimum) findings += lengthFinding(minimum)
        return findings
    }

    private fun symbolFinding(settings: Settings): UtilityFinding? {
        val invalid = settings.symbolSet.firstOrNull { !isSymbol(it) }
        if (invalid != null) {
            val code = String.format(Locale.ROOT, "%04X", invalid.code)
            return finding(OPTION_SYMBOL_SET, Messages.text("utility.password.invalid.symbol", invalid.toString(), code))
        }
        if (symbolPool(settings).isNotEmpty()) return null
        val key = if (settings.symbolSet.isEmpty()) "symbolsEmpty" else "symbolsAmbiguous"
        return finding(OPTION_SYMBOL_SET, Messages.text("utility.password.invalid.$key"))
    }

    private fun separatorFinding(separator: String): UtilityFinding? {
        if (separator.length <= MAX_SEPARATOR_LENGTH && separator.none { it == '\n' || it == '\r' }) return null
        return finding(OPTION_SEPARATOR, Messages.text("utility.password.invalid.separator", MAX_SEPARATOR_LENGTH.toString()))
    }

    private fun lengthFinding(minimum: Int): UtilityFinding {
        val allowed = listOf(Messages.text("option.allowed.range", minimum.toString(), MAX_LENGTH.toString()))
        return UtilityFinding(OPTION_LENGTH, Messages.text("utility.password.invalid.length", minimum.toString()), allowed, null)
    }

    private fun finding(key: String, reason: String): UtilityFinding = UtilityFinding(key, reason, emptyList(), null)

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
        else -> null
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
        mode = Mode.valueOf(options[OPTION_MODE]?.trim() ?: Mode.CHARACTERS.name),
        length = number(options, OPTION_LENGTH, DEFAULT_LENGTH),
        lowercase = flag(options, OPTION_LOWERCASE, true),
        uppercase = flag(options, OPTION_UPPERCASE, true),
        digits = flag(options, OPTION_DIGITS, true),
        symbols = flag(options, OPTION_SYMBOLS, true),
        symbolSet = options[OPTION_SYMBOL_SET] ?: DEFAULT_SYMBOLS,
        excludeAmbiguous = flag(options, OPTION_EXCLUDE_AMBIGUOUS, false),
        wordCount = number(options, OPTION_WORD_COUNT, DEFAULT_WORDS),
        separator = options[OPTION_SEPARATOR] ?: DEFAULT_SEPARATOR,
        capitalize = flag(options, OPTION_CAPITALIZE, false),
        includeNumber = flag(options, OPTION_INCLUDE_NUMBER, false),
        count = number(options, OPTION_COUNT, DEFAULT_COUNT)
    )

    private fun number(options: Map<String, String>, key: String, default: Int): Int =
        options[key]?.trim()?.toInt() ?: default

    private fun flag(options: Map<String, String>, key: String, default: Boolean): Boolean =
        options[key]?.trim()?.let { it == TRUE_VALUE } ?: default

    private fun label(key: String): String = Messages.text("utility.password.option.$key")

    companion object {
        const val ID = "password"
        const val OPTION_MODE = "mode"
        const val OPTION_LENGTH = "length"
        const val OPTION_LOWERCASE = "lowercase"
        const val OPTION_UPPERCASE = "uppercase"
        const val OPTION_DIGITS = "digits"
        const val OPTION_SYMBOLS = "symbols"
        const val OPTION_SYMBOL_SET = "symbolSet"
        const val OPTION_EXCLUDE_AMBIGUOUS = "excludeAmbiguous"
        const val OPTION_WORD_COUNT = "wordCount"
        const val OPTION_SEPARATOR = "separator"
        const val OPTION_CAPITALIZE = "capitalize"
        const val OPTION_INCLUDE_NUMBER = "includeNumber"
        const val OPTION_COUNT = "count"
        const val DETAIL_MODE = "mode"
        const val DETAIL_COUNT = "count"
        const val DETAIL_LENGTH = "length"
        const val DETAIL_CHARACTER_SET_SIZE = "characterSetSize"
        const val DETAIL_WORD_COUNT = "wordCount"
        const val DETAIL_WORDLIST_SIZE = "wordlistSize"
        const val DETAIL_BITS_PER_WORD = "bitsPerWord"
        const val DETAIL_EXCLUDED = "excludedCharacters"
        const val DETAIL_GENERATION_SPACE = "generationSpace"
        const val DETAIL_ENTROPY_BITS = "entropyBits"
        const val DETAIL_STRENGTH = "strength"
        const val LOWERCASE_CHARACTERS = "abcdefghijklmnopqrstuvwxyz"
        const val UPPERCASE_CHARACTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        const val DIGIT_CHARACTERS = "0123456789"
        const val DEFAULT_SYMBOLS = "!@#$%^&*()-_=+[]{};:,.<>?/~"
        const val AMBIGUOUS_CHARACTERS = "0Oo1lI|"
        const val CONSONANTS = "bcdfghjklmnprstvwz"
        const val VOWELS = "aeiou"
        const val PRONOUNCEABLE_DIGITS = 2
        const val MIN_LENGTH = 4
        const val MAX_LENGTH = 256
        const val DEFAULT_LENGTH = 16
        const val MIN_WORDS = 3
        const val MAX_WORDS = 24
        const val DEFAULT_WORDS = 5
        const val DEFAULT_SEPARATOR = "-"
        const val MAX_SEPARATOR_LENGTH = 8
        const val MIN_COUNT = 1
        const val MAX_COUNT = 100
        const val DEFAULT_COUNT = 1
        const val WEAK_BITS = 28
        const val FAIR_BITS = 36
        const val STRONG_BITS = 60
        const val VERY_STRONG_BITS = 128
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        val MODES: List<String> = Mode.entries.map { it.name }
        private val CHARACTER_MODES: OptionCondition =
            OptionCondition.Equals(OPTION_MODE, Mode.CHARACTERS.name, Mode.PRONOUNCEABLE.name)
        private val PASSPHRASE_MODE: OptionCondition = OptionCondition.Equals(OPTION_MODE, Mode.PASSPHRASE.name)

        val wordlist: List<String>
            get() = PasswordWordlist.words

        fun strengthOf(bits: Double): Strength = when {
            bits < WEAK_BITS -> Strength.VERY_WEAK
            bits < FAIR_BITS -> Strength.WEAK
            bits < STRONG_BITS -> Strength.FAIR
            bits < VERY_STRONG_BITS -> Strength.STRONG
            else -> Strength.VERY_STRONG
        }

        fun isSymbol(char: Char): Boolean =
            !char.isLetterOrDigit() && !char.isWhitespace() && !char.isISOControl() && !char.isSurrogate()

        fun available(chars: String, excludeAmbiguous: Boolean): String =
            if (excludeAmbiguous) chars.filterNot { it in AMBIGUOUS_CHARACTERS } else chars

        private fun log2(value: Int): Double = ln(value.toDouble()) / ln(2.0)

        private fun formatBits(bits: Double): String = String.format(Locale.ROOT, "%.1f", bits)
    }
}
