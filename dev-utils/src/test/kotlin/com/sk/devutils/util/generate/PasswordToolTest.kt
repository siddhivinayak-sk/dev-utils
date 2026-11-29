package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.log2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PasswordToolTest {
    private val tool = PasswordTool()

    private fun request(vararg options: Pair<String, String>) = UtilityRequest(
        input = ByteArray(0),
        secondaryInput = null,
        options = mapOf(*options),
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    private fun passwords(result: UtilityResult): List<String> =
        result.output.toString(Charsets.UTF_8).lines().map { it.substringBefore('\t') }

    private fun seeded(seed: Long): SecureRandom = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(seed) }

    private fun bits(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

    @Test
    fun descriptorDeclaresGenerationToolWithoutInput() {
        val descriptor = tool.descriptor
        assertEquals("password", descriptor.id)
        assertEquals(UtilityCategory.GENERATION, descriptor.category)
        assertEquals(InputKind.NONE, descriptor.inputKind)
        val keys = listOf(
            "mode", "length", "lowercase", "uppercase", "digits", "symbols", "symbolSet",
            "excludeAmbiguous", "wordCount", "separator", "capitalize", "includeNumber", "count"
        )
        assertEquals(keys, descriptor.options.map { it.key })
        assertEquals(listOf("CHARACTERS", "PRONOUNCEABLE", "PASSPHRASE"), (descriptor.options[0] as UtilityOption.Choice).values)
        val length = descriptor.options[1] as UtilityOption.IntRange
        assertEquals(Triple(4, 256, 16), Triple(length.min, length.max, length.default))
        val count = descriptor.options.last() as UtilityOption.IntRange
        assertEquals(Triple(1, 100, 1), Triple(count.min, count.max, count.default))
        assertFalse(tool.supportsStreaming())
        assertTrue(tool.validate(request()).isEmpty())
    }

    @Test
    fun defaultPasswordHasRequestedLengthEveryClassAndStrength() {
        val result = tool.run(request())
        val password = passwords(result).single()
        assertEquals(16, password.length)
        val classes = listOf(
            PasswordTool.LOWERCASE_CHARACTERS,
            PasswordTool.UPPERCASE_CHARACTERS,
            PasswordTool.DIGIT_CHARACTERS,
            PasswordTool.DEFAULT_SYMBOLS
        )
        classes.forEach { pool -> assertTrue(password.any { it in pool }) }
        assertTrue(password.all { char -> classes.any { char in it } })
        val expectedBits = bits(16 * log2(89.0))
        assertEquals("103.6", expectedBits)
        assertEquals(expectedBits, result.details[PasswordTool.DETAIL_ENTROPY_BITS])
        assertEquals("STRONG", result.details[PasswordTool.DETAIL_STRENGTH])
        assertEquals("89", result.details[PasswordTool.DETAIL_CHARACTER_SET_SIZE])
        assertEquals("89^16", result.details[PasswordTool.DETAIL_GENERATION_SPACE])
        assertEquals("$password\tStrong (103.6 bits)", result.output.toString(Charsets.UTF_8))
        val rows = (result.preview as PreviewModel.KeyValueTable).rows
        assertEquals("Mode" to "Random characters", rows.first())
        assertEquals(password to "Strong (103.6 bits)", rows.last())
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun excludeAmbiguousRemovesAmbiguousCharactersAcrossManyPasswords() {
        val result = tool.run(request(PasswordTool.OPTION_EXCLUDE_AMBIGUOUS to "true", PasswordTool.OPTION_LENGTH to "12", PasswordTool.OPTION_COUNT to "100"))
        val generated = passwords(result)
        assertEquals(100, generated.size)
        generated.forEach { password ->
            assertEquals(12, password.length)
            assertTrue(password.none { it in PasswordTool.AMBIGUOUS_CHARACTERS })
            assertTrue(password.any { it.isLowerCase() } && password.any { it.isUpperCase() } && password.any { it.isDigit() })
            assertTrue(password.any { it in PasswordTool.DEFAULT_SYMBOLS })
        }
        assertEquals("83", result.details[PasswordTool.DETAIL_CHARACTER_SET_SIZE])
        assertEquals("0Oo1lI|", result.details[PasswordTool.DETAIL_EXCLUDED])
        assertEquals("100", result.details[PasswordTool.DETAIL_COUNT])
        assertEquals(108, (result.preview as PreviewModel.KeyValueTable).rows.size)
    }

    @Test
    fun injectedRandomSourceMakesOutputDeterministic() {
        val options = arrayOf(PasswordTool.OPTION_COUNT to "5", PasswordTool.OPTION_LENGTH to "20")
        val first = PasswordTool(seeded(42)).run(request(*options))
        val second = PasswordTool(seeded(42)).run(request(*options))
        assertEquals(passwords(first), passwords(second))
        assertEquals(5, passwords(first).distinct().size)
    }

    @Test
    fun singleClassAndCustomSymbolSetAreHonoured() {
        val digits = tool.run(
            request(
                PasswordTool.OPTION_LOWERCASE to "false",
                PasswordTool.OPTION_UPPERCASE to "false",
                PasswordTool.OPTION_SYMBOLS to "false",
                PasswordTool.OPTION_LENGTH to "4"
            )
        )
        assertTrue(passwords(digits).single().all { it.isDigit() })
        assertEquals("13.3", digits.details[PasswordTool.DETAIL_ENTROPY_BITS])
        assertEquals("VERY_WEAK", digits.details[PasswordTool.DETAIL_STRENGTH])
        assertTrue(digits.warnings.single().contains("60 bits"))
        val symbols = tool.run(
            request(
                PasswordTool.OPTION_LOWERCASE to "false",
                PasswordTool.OPTION_UPPERCASE to "false",
                PasswordTool.OPTION_SYMBOL_SET to "#|#",
                PasswordTool.OPTION_COUNT to "20"
            )
        )
        passwords(symbols).forEach { password ->
            assertTrue(password.all { it.isDigit() || it == '#' || it == '|' } && password.any { !it.isDigit() })
        }
        assertEquals("12", symbols.details[PasswordTool.DETAIL_CHARACTER_SET_SIZE])
    }

    @Test
    fun unsatisfiableCharacterConfigurationsAreRejected() {
        val none = tool.validate(
            request(
                PasswordTool.OPTION_LOWERCASE to "false",
                PasswordTool.OPTION_UPPERCASE to "false",
                PasswordTool.OPTION_DIGITS to "false",
                PasswordTool.OPTION_SYMBOLS to "false"
            )
        ).single()
        assertEquals(PasswordTool.OPTION_LOWERCASE, none.optionKey)
        val notice = RemediationCatalog.noticeFor(PasswordTool.ID, none)
        assertEquals(FailureKind.VALIDATION, notice.kind)
        assertTrue(notice.remediation.contains("at least one character class"))
        val ambiguous = tool.validate(request(PasswordTool.OPTION_SYMBOL_SET to "|", PasswordTool.OPTION_EXCLUDE_AMBIGUOUS to "true")).single()
        assertEquals(PasswordTool.OPTION_SYMBOL_SET, ambiguous.optionKey)
        assertTrue(ambiguous.reason.contains("ambiguous"))
        assertTrue(tool.validate(request(PasswordTool.OPTION_SYMBOL_SET to "")).single().reason.contains("empty"))
        val letter = tool.validate(request(PasswordTool.OPTION_SYMBOL_SET to "#a")).single()
        assertTrue(letter.reason.contains("\"a\" (U+0061)"))
        assertTrue(tool.validate(request(PasswordTool.OPTION_SYMBOL_SET to "", PasswordTool.OPTION_SYMBOLS to "false")).isEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(request(PasswordTool.OPTION_SYMBOL_SET to " ")) }
    }

    @Test
    fun pronounceableModeAlternatesConsonantsAndVowelsThenDigitsAndSymbol() {
        val result = tool.run(request(PasswordTool.OPTION_MODE to "PRONOUNCEABLE", PasswordTool.OPTION_COUNT to "20"))
        val consonants = PasswordTool.CONSONANTS + PasswordTool.CONSONANTS.uppercase(Locale.ROOT)
        passwords(result).forEach { password ->
            assertEquals(16, password.length)
            assertTrue(password[0] in PasswordTool.CONSONANTS.uppercase(Locale.ROOT))
            (1 until 13).forEach { index ->
                val pool = if (index % 2 == 0) consonants else PasswordTool.VOWELS
                assertTrue(password[index] in pool)
            }
            assertTrue(password[13].isDigit() && password[14].isDigit())
            assertTrue(password[15] in PasswordTool.DEFAULT_SYMBOLS)
        }
        val expected = log2(18.0) + 6 * log2(36.0) + 6 * log2(5.0) + 2 * log2(10.0) + log2(27.0)
        assertEquals(bits(expected), result.details[PasswordTool.DETAIL_ENTROPY_BITS])
        assertEquals("18 \u00d7 5^6 \u00d7 36^6 \u00d7 10^2 \u00d7 27", result.details[PasswordTool.DETAIL_GENERATION_SPACE])
        val upper = tool.run(
            request(
                PasswordTool.OPTION_MODE to "PRONOUNCEABLE",
                PasswordTool.OPTION_LOWERCASE to "false",
                PasswordTool.OPTION_DIGITS to "false",
                PasswordTool.OPTION_SYMBOLS to "false",
                PasswordTool.OPTION_EXCLUDE_AMBIGUOUS to "true",
                PasswordTool.OPTION_LENGTH to "10",
                PasswordTool.OPTION_COUNT to "20"
            )
        )
        passwords(upper).forEach { password ->
            assertTrue(password.filterIndexed { index, _ -> index % 2 == 1 }.all { it in "AEU" })
            assertTrue(password.filterIndexed { index, _ -> index % 2 == 0 }.all { it in PasswordTool.CONSONANTS.uppercase(Locale.ROOT) })
        }
        val lower = passwords(tool.run(request(PasswordTool.OPTION_MODE to "PRONOUNCEABLE", PasswordTool.OPTION_UPPERCASE to "false"))).single()
        assertTrue(lower.take(13).all { it.isLowerCase() })
    }

    @Test
    fun pronounceableModeRejectsMissingLettersAndShortLength() {
        val letters = tool.validate(
            request(PasswordTool.OPTION_MODE to "PRONOUNCEABLE", PasswordTool.OPTION_LOWERCASE to "false", PasswordTool.OPTION_UPPERCASE to "false")
        ).single()
        assertEquals(PasswordTool.OPTION_LOWERCASE, letters.optionKey)
        val short = tool.validate(request(PasswordTool.OPTION_MODE to "PRONOUNCEABLE", PasswordTool.OPTION_LENGTH to "4")).single()
        assertEquals(PasswordTool.OPTION_LENGTH, short.optionKey)
        assertEquals(listOf("5 to 256"), short.allowedValues)
        assertTrue(tool.validate(request(PasswordTool.OPTION_MODE to "PRONOUNCEABLE", PasswordTool.OPTION_LENGTH to "5")).isEmpty())
    }

    @Test
    fun passphraseModeJoinsBundledWordsWithSeparator() {
        val words = PasswordTool.wordlist
        assertTrue(words.size >= 1024)
        assertEquals(words.size, words.toSet().size)
        assertTrue(words.all { word -> word.all { it in 'a'..'z' } })
        val result = tool.run(request(PasswordTool.OPTION_MODE to "PASSPHRASE", PasswordTool.OPTION_COUNT to "10"))
        passwords(result).forEach { phrase ->
            val parts = phrase.split('-')
            assertEquals(5, parts.size)
            assertTrue(parts.all { it in words })
        }
        assertEquals(words.size.toString(), result.details[PasswordTool.DETAIL_WORDLIST_SIZE])
        assertEquals(bits(log2(words.size.toDouble())), result.details[PasswordTool.DETAIL_BITS_PER_WORD])
        assertEquals(bits(5 * log2(words.size.toDouble())), result.details[PasswordTool.DETAIL_ENTROPY_BITS])
        assertEquals("${words.size}^5", result.details[PasswordTool.DETAIL_GENERATION_SPACE])
    }

    @Test
    fun passphraseCapitalizationNumberAndSeparatorOptions() {
        val result = tool.run(
            request(
                PasswordTool.OPTION_MODE to "PASSPHRASE",
                PasswordTool.OPTION_WORD_COUNT to "4",
                PasswordTool.OPTION_SEPARATOR to " ",
                PasswordTool.OPTION_CAPITALIZE to "true",
                PasswordTool.OPTION_INCLUDE_NUMBER to "true",
                PasswordTool.OPTION_EXCLUDE_AMBIGUOUS to "true",
                PasswordTool.OPTION_COUNT to "20"
            )
        )
        passwords(result).forEach { phrase ->
            val parts = phrase.split(' ')
            assertEquals(4, parts.size)
            assertTrue(parts.all { it.first().isUpperCase() })
            val digits = phrase.filter { it.isDigit() }
            assertEquals(1, digits.length)
            assertTrue(digits.single() !in "01")
            assertTrue(parts.single { part -> part.any { it.isDigit() } }.last().isDigit())
        }
        val size = PasswordTool.wordlist.size.toDouble()
        assertEquals(bits(4 * log2(size) + log2(4.0 * 8)), result.details[PasswordTool.DETAIL_ENTROPY_BITS])
        val tooLong = tool.validate(request(PasswordTool.OPTION_MODE to "PASSPHRASE", PasswordTool.OPTION_SEPARATOR to "123456789")).single()
        assertEquals(PasswordTool.OPTION_SEPARATOR, tooLong.optionKey)
        assertEquals(1, tool.validate(request(PasswordTool.OPTION_MODE to "PASSPHRASE", PasswordTool.OPTION_SEPARATOR to "\n")).size)
        val joined = passwords(tool.run(request(PasswordTool.OPTION_MODE to "PASSPHRASE", PasswordTool.OPTION_SEPARATOR to ""))).single()
        assertTrue(joined.all { it in 'a'..'z' })
    }

    @Test
    fun malformedOptionValuesAreReported() {
        val findings = tool.validate(
            request(
                PasswordTool.OPTION_MODE to "RANDOM",
                PasswordTool.OPTION_LENGTH to "3",
                PasswordTool.OPTION_DIGITS to "yes",
                PasswordTool.OPTION_COUNT to "101"
            )
        )
        assertEquals(listOf("mode", "length", "digits", "count"), findings.map { it.optionKey })
        assertEquals(listOf("4 to 256"), findings[1].allowedValues)
        assertEquals(listOf("true", "false"), findings[2].allowedValues)
        assertFailsWith<IllegalArgumentException> { tool.run(request(PasswordTool.OPTION_WORD_COUNT to "x")) }
    }

    @Test
    fun strengthThresholdsMapEntropyToLabels() {
        assertEquals(PasswordTool.Strength.VERY_WEAK, PasswordTool.strengthOf(27.9))
        assertEquals(PasswordTool.Strength.WEAK, PasswordTool.strengthOf(28.0))
        assertEquals(PasswordTool.Strength.FAIR, PasswordTool.strengthOf(36.0))
        assertEquals(PasswordTool.Strength.STRONG, PasswordTool.strengthOf(60.0))
        assertEquals(PasswordTool.Strength.VERY_STRONG, PasswordTool.strengthOf(128.0))
        assertTrue(PasswordTool.isSymbol('#') && !PasswordTool.isSymbol(' ') && !PasswordTool.isSymbol('7'))
        assertEquals("abc", PasswordTool.available("abc0O", true))
    }
}
