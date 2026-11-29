package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log2
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 12: Generated password class invariants (Validates: Requirements 27.2, 27.3)")
class PasswordClassInvariantsPropertyTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("characterCases")
    fun characterPasswordsHonourSelectedClasses(case: CharacterCase) {
        val result = generate(case.seed, case.options())
        val pools = case.pools()
        val union = pools.joinToString("")
        val lines = outputLines(result)
        assertEquals(COUNT, lines.size)
        lines.forEach { (password, bits) ->
            assertEquals(case.length, password.length, password)
            assertTrue(password.all { it in union }, password)
            pools.forEach { pool -> assertTrue(password.any { it in pool }, "$password lacks $pool") }
            if (case.excludeAmbiguous) assertNoAmbiguous(password)
            assertEntropy(case.length * log2(union.length.toDouble()), bits)
        }
        assertEquals(union.length.toString(), result.details[PasswordTool.DETAIL_CHARACTER_SET_SIZE])
        assertEntropy(case.length * log2(union.length.toDouble()), result.details.getValue(PasswordTool.DETAIL_ENTROPY_BITS))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pronounceableCases")
    fun pronounceablePasswordsFollowPositionRules(case: PronounceableCase) {
        val result = generate(case.seed, case.options())
        val positions = case.positions()
        val classes = case.classes()
        val lines = outputLines(result)
        assertEquals(COUNT, lines.size)
        lines.forEach { (password, bits) ->
            assertEquals(case.length, password.length, password)
            password.forEachIndexed { index, char -> assertTrue(char in positions[index], "$password at $index") }
            assertTrue(password.all { char -> classes.any { char in it } }, password)
            classes.forEach { pool -> assertTrue(password.any { it in pool }, "$password lacks $pool") }
            if (case.excludeAmbiguous) assertNoAmbiguous(password)
            assertEntropy(positions.sumOf { log2(it.length.toDouble()) }, bits)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("passphraseCases")
    fun passphrasesJoinWordlistWordsWithSeparator(case: PassphraseCase) {
        val result = generate(case.seed, case.options())
        val words = PasswordTool.wordlist.toSet()
        val digits = ambiguityFiltered(PasswordTool.DIGIT_CHARACTERS, case.excludeAmbiguous)
        val lines = outputLines(result)
        assertEquals(COUNT, lines.size)
        lines.forEach { (phrase, bits) ->
            val parts = phrase.split(case.separator)
            assertEquals(case.wordCount, parts.size, phrase)
            val numbered = parts.filter { part -> part.any { it.isDigit() } }
            assertEquals(if (case.includeNumber) 1 else 0, numbered.size, phrase)
            numbered.forEach { part ->
                assertTrue(part.last() in digits, phrase)
                assertEquals(1, part.count { it.isDigit() }, phrase)
            }
            parts.forEach { part ->
                val word = part.trimEnd { it.isDigit() }
                if (case.capitalize) assertTrue(word.first().isUpperCase(), phrase)
                assertTrue(word.replaceFirstChar { it.lowercase(Locale.ROOT) } in words, "$phrase has $part")
            }
            assertEntropy(case.expectedBits(words.size, digits.length), bits)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unsatisfiableCases")
    fun unsatisfiableConfigurationsProduceOptionFindings(case: UnsatisfiableCase) {
        val tool = PasswordTool(seeded(1))
        val findings = tool.validate(request(case.options))
        assertTrue(findings.isNotEmpty())
        assertTrue(findings.any { it.optionKey == case.expectedKey }, findings.toString())
        assertFailsWith<IllegalArgumentException> { tool.run(request(case.options)) }
    }

    private fun generate(seed: Long, options: Map<String, String>): UtilityResult {
        val tool = PasswordTool(seeded(seed))
        val request = request(options)
        assertEquals(emptyList<UtilityFinding>(), tool.validate(request))
        return tool.run(request)
    }

    private fun outputLines(result: UtilityResult): List<Pair<String, String>> =
        result.output.toString(Charsets.UTF_8).split('\n').map { line ->
            val password = line.substringBefore('\t')
            val bits = assertNotNull(bitsPattern.find(line.substringAfter('\t'))?.groupValues?.get(1), line)
            password to bits
        }

    private fun assertNoAmbiguous(password: String) {
        assertTrue(password.none { it in PasswordTool.AMBIGUOUS_CHARACTERS || it in REQUIRED_AMBIGUOUS }, password)
    }

    private fun assertEntropy(expected: Double, reported: String) {
        val value = reported.toDouble()
        assertTrue(abs(value - expected) <= ROUNDING_EPSILON, "expected $expected bits but reported $reported")
    }

    data class CharacterCase(
        val label: String,
        val seed: Long,
        val length: Int,
        val lowercase: Boolean = true,
        val uppercase: Boolean = true,
        val digits: Boolean = true,
        val symbols: Boolean = true,
        val symbolSet: String? = null,
        val excludeAmbiguous: Boolean = false
    ) {
        fun options(): Map<String, String> = buildMap {
            put(PasswordTool.OPTION_MODE, PasswordTool.Mode.CHARACTERS.name)
            put(PasswordTool.OPTION_LENGTH, length.toString())
            put(PasswordTool.OPTION_LOWERCASE, lowercase.toString())
            put(PasswordTool.OPTION_UPPERCASE, uppercase.toString())
            put(PasswordTool.OPTION_DIGITS, digits.toString())
            put(PasswordTool.OPTION_SYMBOLS, symbols.toString())
            symbolSet?.let { put(PasswordTool.OPTION_SYMBOL_SET, it) }
            put(PasswordTool.OPTION_EXCLUDE_AMBIGUOUS, excludeAmbiguous.toString())
            put(PasswordTool.OPTION_COUNT, COUNT.toString())
        }

        fun pools(): List<String> = buildList {
            if (lowercase) add(ambiguityFiltered(PasswordTool.LOWERCASE_CHARACTERS, excludeAmbiguous))
            if (uppercase) add(ambiguityFiltered(PasswordTool.UPPERCASE_CHARACTERS, excludeAmbiguous))
            if (digits) add(ambiguityFiltered(PasswordTool.DIGIT_CHARACTERS, excludeAmbiguous))
            if (symbols) {
                val set = (symbolSet ?: PasswordTool.DEFAULT_SYMBOLS).toList().distinct().joinToString("")
                add(ambiguityFiltered(set, excludeAmbiguous))
            }
        }

        override fun toString(): String = label
    }

    data class PronounceableCase(
        val label: String,
        val seed: Long,
        val length: Int,
        val lowercase: Boolean = true,
        val uppercase: Boolean = true,
        val digits: Boolean = true,
        val symbols: Boolean = true,
        val symbolSet: String? = null,
        val excludeAmbiguous: Boolean = false
    ) {
        private val symbolPool: String
            get() = ambiguityFiltered(
                (symbolSet ?: PasswordTool.DEFAULT_SYMBOLS).toList().distinct().joinToString(""),
                excludeAmbiguous
            )

        fun options(): Map<String, String> = buildMap {
            put(PasswordTool.OPTION_MODE, PasswordTool.Mode.PRONOUNCEABLE.name)
            put(PasswordTool.OPTION_LENGTH, length.toString())
            put(PasswordTool.OPTION_LOWERCASE, lowercase.toString())
            put(PasswordTool.OPTION_UPPERCASE, uppercase.toString())
            put(PasswordTool.OPTION_DIGITS, digits.toString())
            put(PasswordTool.OPTION_SYMBOLS, symbols.toString())
            symbolSet?.let { put(PasswordTool.OPTION_SYMBOL_SET, it) }
            put(PasswordTool.OPTION_EXCLUDE_AMBIGUOUS, excludeAmbiguous.toString())
            put(PasswordTool.OPTION_COUNT, COUNT.toString())
        }

        fun positions(): List<String> {
            val lowerConsonants = ambiguityFiltered(PasswordTool.CONSONANTS, excludeAmbiguous)
            val upperConsonants = ambiguityFiltered(PasswordTool.CONSONANTS.uppercase(Locale.ROOT), excludeAmbiguous)
            val lowerVowels = ambiguityFiltered(PasswordTool.VOWELS, excludeAmbiguous)
            val upperVowels = ambiguityFiltered(PasswordTool.VOWELS.uppercase(Locale.ROOT), excludeAmbiguous)
            val digitCount = if (digits) PasswordTool.PRONOUNCEABLE_DIGITS else 0
            val letters = length - digitCount - if (symbols) 1 else 0
            val letterPools = List(letters) { index ->
                val consonant = index % 2 == 0
                when {
                    !uppercase -> if (consonant) lowerConsonants else lowerVowels
                    !lowercase -> if (consonant) upperConsonants else upperVowels
                    index == 0 -> upperConsonants
                    consonant -> lowerConsonants + upperConsonants
                    else -> lowerVowels
                }
            }
            val digitPools = List(digitCount) { ambiguityFiltered(PasswordTool.DIGIT_CHARACTERS, excludeAmbiguous) }
            return letterPools + digitPools + if (symbols) listOf(symbolPool) else emptyList()
        }

        fun classes(): List<String> = buildList {
            if (lowercase) add(ambiguityFiltered(PasswordTool.LOWERCASE_CHARACTERS, excludeAmbiguous))
            if (uppercase) add(ambiguityFiltered(PasswordTool.UPPERCASE_CHARACTERS, excludeAmbiguous))
            if (digits) add(ambiguityFiltered(PasswordTool.DIGIT_CHARACTERS, excludeAmbiguous))
            if (symbols) add(symbolPool)
        }

        override fun toString(): String = label
    }

    data class PassphraseCase(
        val label: String,
        val seed: Long,
        val wordCount: Int,
        val separator: String,
        val capitalize: Boolean = false,
        val includeNumber: Boolean = false,
        val excludeAmbiguous: Boolean = false
    ) {
        fun options(): Map<String, String> = mapOf(
            PasswordTool.OPTION_MODE to PasswordTool.Mode.PASSPHRASE.name,
            PasswordTool.OPTION_WORD_COUNT to wordCount.toString(),
            PasswordTool.OPTION_SEPARATOR to separator,
            PasswordTool.OPTION_CAPITALIZE to capitalize.toString(),
            PasswordTool.OPTION_INCLUDE_NUMBER to includeNumber.toString(),
            PasswordTool.OPTION_EXCLUDE_AMBIGUOUS to excludeAmbiguous.toString(),
            PasswordTool.OPTION_COUNT to COUNT.toString()
        )

        fun expectedBits(wordlistSize: Int, digitCount: Int): Double {
            val wordBits = wordCount * log2(wordlistSize.toDouble())
            return if (includeNumber) wordBits + log2(wordCount.toDouble()) + log2(digitCount.toDouble()) else wordBits
        }

        override fun toString(): String = label
    }

    data class UnsatisfiableCase(val label: String, val options: Map<String, String>, val expectedKey: String) {
        override fun toString(): String = label
    }

    companion object {

        private const val COUNT = 100
        private const val ROUNDING_EPSILON = 0.05 + 1e-9
        private const val REQUIRED_AMBIGUOUS = "l1IO0"
        private val bitsPattern = Regex("""\((\d+(?:\.\d+)?) bits\)""")

        private fun seeded(seed: Long): SecureRandom = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(seed) }

        private fun request(options: Map<String, String>): UtilityRequest = UtilityRequest(
            input = ByteArray(0),
            secondaryInput = null,
            options = options,
            charset = Charsets.UTF_8,
            cancellation = CancellationToken.NEVER,
            progress = ProgressSink.IGNORED
        )

        private fun ambiguityFiltered(chars: String, exclude: Boolean): String =
            if (exclude) chars.filterNot { it in PasswordTool.AMBIGUOUS_CHARACTERS } else chars

        private fun characters(vararg options: Pair<String, String>): Map<String, String> =
            mapOf(PasswordTool.OPTION_MODE to PasswordTool.Mode.CHARACTERS.name, *options)

        @JvmStatic
        fun characterCases(): List<CharacterCase> = listOf(
            CharacterCase("all four classes default length", 11, 16),
            CharacterCase("all four classes minimum length", 12, PasswordTool.MIN_LENGTH),
            CharacterCase(
                "all four classes minimum length excluding ambiguous",
                13,
                PasswordTool.MIN_LENGTH,
                excludeAmbiguous = true
            ),
            CharacterCase("all four classes maximum length", 14, PasswordTool.MAX_LENGTH),
            CharacterCase(
                "all four classes maximum length excluding ambiguous",
                15,
                PasswordTool.MAX_LENGTH,
                excludeAmbiguous = true
            ),
            CharacterCase("lowercase only", 16, 12, uppercase = false, digits = false, symbols = false),
            CharacterCase(
                "uppercase only excluding ambiguous",
                17,
                20,
                lowercase = false,
                digits = false,
                symbols = false,
                excludeAmbiguous = true
            ),
            CharacterCase("digits only", 18, 8, lowercase = false, uppercase = false, symbols = false),
            CharacterCase(
                "digits only excluding ambiguous",
                19,
                8,
                lowercase = false,
                uppercase = false,
                symbols = false,
                excludeAmbiguous = true
            ),
            CharacterCase(
                "symbols only custom set with duplicates",
                20,
                10,
                lowercase = false,
                uppercase = false,
                digits = false,
                symbolSet = "##\$\$%"
            ),
            CharacterCase("letters without digits or symbols", 21, 24, digits = false, symbols = false),
            CharacterCase(
                "digits and symbols excluding ambiguous custom set",
                22,
                6,
                lowercase = false,
                uppercase = false,
                symbolSet = "#|!",
                excludeAmbiguous = true
            ),
            CharacterCase("lowercase and single custom symbol", 23, 32, uppercase = false, digits = false, symbolSet = "@"),
            CharacterCase("all classes non-ascii symbol set", 24, 40, symbolSet = "\u00a7\u00b6\u2020")
        )

        @JvmStatic
        fun pronounceableCases(): List<PronounceableCase> = listOf(
            PronounceableCase("mixed case with digits and symbol", 31, 16),
            PronounceableCase(
                "lowercase only excluding ambiguous",
                32,
                9,
                uppercase = false,
                digits = false,
                symbols = false,
                excludeAmbiguous = true
            ),
            PronounceableCase(
                "uppercase with digits and custom symbol excluding ambiguous",
                33,
                7,
                lowercase = false,
                symbolSet = "#|",
                excludeAmbiguous = true
            ),
            PronounceableCase("mixed case maximum length", 34, PasswordTool.MAX_LENGTH)
        )

        @JvmStatic
        fun passphraseCases(): List<PassphraseCase> = listOf(
            PassphraseCase("default five words hyphen", 41, 5, "-"),
            PassphraseCase("minimum words capitalized space", 42, PasswordTool.MIN_WORDS, " ", capitalize = true),
            PassphraseCase(
                "maximum words multi-char separator with number",
                43,
                PasswordTool.MAX_WORDS,
                "::",
                includeNumber = true,
                excludeAmbiguous = true
            ),
            PassphraseCase("capitalized with number underscore", 44, 6, "_", capitalize = true, includeNumber = true)
        )

        @JvmStatic
        fun unsatisfiableCases(): List<UnsatisfiableCase> = listOf(
            UnsatisfiableCase(
                "no character class selected",
                characters(
                    PasswordTool.OPTION_LOWERCASE to "false",
                    PasswordTool.OPTION_UPPERCASE to "false",
                    PasswordTool.OPTION_DIGITS to "false",
                    PasswordTool.OPTION_SYMBOLS to "false"
                ),
                PasswordTool.OPTION_LOWERCASE
            ),
            UnsatisfiableCase(
                "symbol set fully ambiguous when excluded",
                characters(
                    PasswordTool.OPTION_LOWERCASE to "false",
                    PasswordTool.OPTION_UPPERCASE to "false",
                    PasswordTool.OPTION_DIGITS to "false",
                    PasswordTool.OPTION_SYMBOL_SET to "|",
                    PasswordTool.OPTION_EXCLUDE_AMBIGUOUS to "true"
                ),
                PasswordTool.OPTION_SYMBOL_SET
            ),
            UnsatisfiableCase(
                "symbols enabled with empty set",
                characters(PasswordTool.OPTION_SYMBOL_SET to ""),
                PasswordTool.OPTION_SYMBOL_SET
            ),
            UnsatisfiableCase(
                "symbol set containing a letter",
                characters(PasswordTool.OPTION_SYMBOL_SET to "#a"),
                PasswordTool.OPTION_SYMBOL_SET
            ),
            UnsatisfiableCase(
                "pronounceable without letters",
                mapOf(
                    PasswordTool.OPTION_MODE to PasswordTool.Mode.PRONOUNCEABLE.name,
                    PasswordTool.OPTION_LOWERCASE to "false",
                    PasswordTool.OPTION_UPPERCASE to "false"
                ),
                PasswordTool.OPTION_LOWERCASE
            ),
            UnsatisfiableCase(
                "pronounceable shorter than required positions",
                mapOf(
                    PasswordTool.OPTION_MODE to PasswordTool.Mode.PRONOUNCEABLE.name,
                    PasswordTool.OPTION_LENGTH to PasswordTool.MIN_LENGTH.toString()
                ),
                PasswordTool.OPTION_LENGTH
            ),
            UnsatisfiableCase(
                "passphrase separator too long",
                mapOf(
                    PasswordTool.OPTION_MODE to PasswordTool.Mode.PASSPHRASE.name,
                    PasswordTool.OPTION_SEPARATOR to "123456789"
                ),
                PasswordTool.OPTION_SEPARATOR
            )
        )
    }
}
