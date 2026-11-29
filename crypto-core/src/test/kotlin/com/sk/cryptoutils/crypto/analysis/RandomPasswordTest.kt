package com.sk.cryptoutils.crypto.analysis

import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import java.security.SecureRandom
import java.util.stream.Stream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class RandomPasswordTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("passwordCases")
    fun generatedPasswordsHonourClassInvariants(
        label: String,
        length: Int,
        selected: Set<String>
    ) {
        val provider = RandomGeneratorProvider(seededRandom())
        val passwords = generate(provider, length, selected, VALUES_PER_CASE)
        assertEquals(VALUES_PER_CASE, passwords.size, "value count for $label")
        val allowed = allowedCharacters(selected)
        for (password in passwords) {
            assertEquals(length, password.length, "length for $label")
            for (character in password) {
                assertTrue(allowed.contains(character), "character '$character' outside selected classes for $label")
            }
            for (className in selected) {
                val alphabet = ALPHABETS.getValue(className)
                assertTrue(password.any { alphabet.contains(it) }, "class $className missing for $label")
            }
        }
    }

    private fun generate(
        provider: RandomGeneratorProvider,
        length: Int,
        selected: Set<String>,
        count: Int
    ): List<String> {
        val parameters = passwordParameters(length, selected, count)
        val request = OperationRequest(
            algorithmId = PASSWORD_ID,
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = null,
            input = ByteArray(0)
        )
        val result = provider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        return String(result.output, Charsets.UTF_8).split("\n")
    }

    private fun passwordParameters(length: Int, selected: Set<String>, count: Int): ParameterValues {
        val values = mutableMapOf<String, ParameterValue>(
            LENGTH_PARAMETER to ParameterValue.Integer(length.toLong()),
            COUNT_PARAMETER to ParameterValue.Integer(count.toLong())
        )
        for (className in CLASS_NAMES) {
            values[className] = ParameterValue.Bool(selected.contains(className))
        }
        return ParameterValues(values)
    }

    private fun allowedCharacters(selected: Set<String>): Set<Char> =
        selected.flatMap { ALPHABETS.getValue(it).toList() }.toSet()

    private fun seededRandom(): SecureRandom =
        SecureRandom.getInstance("SHA1PRNG").apply { setSeed(SEED) }

    companion object {

        private const val VALUES_PER_CASE = 5
        private val SEED = byteArrayOf(7, 13, 29, 42, 99)

        private val ALPHABETS = mapOf(
            LOWERCASE_PARAMETER to "abcdefghijklmnopqrstuvwxyz",
            UPPERCASE_PARAMETER to "ABCDEFGHIJKLMNOPQRSTUVWXYZ",
            DIGITS_PARAMETER to "0123456789",
            SYMBOLS_PARAMETER to "!@#\$%^&*()-_=+[]{};:,.?/"
        )

        private val CLASS_NAMES = listOf(
            LOWERCASE_PARAMETER,
            UPPERCASE_PARAMETER,
            DIGITS_PARAMETER,
            SYMBOLS_PARAMETER
        )

        private fun case(length: Int, vararg classes: String): Arguments =
            Arguments.of(classes.joinToString("+") + "@" + length, length, classes.toSet())

        @JvmStatic
        fun passwordCases(): Stream<Arguments> = Stream.of(
            case(8, LOWERCASE_PARAMETER),
            case(10, UPPERCASE_PARAMETER),
            case(12, DIGITS_PARAMETER),
            case(14, SYMBOLS_PARAMETER),
            case(8, LOWERCASE_PARAMETER, UPPERCASE_PARAMETER),
            case(16, LOWERCASE_PARAMETER, DIGITS_PARAMETER),
            case(20, LOWERCASE_PARAMETER, SYMBOLS_PARAMETER),
            case(12, UPPERCASE_PARAMETER, DIGITS_PARAMETER),
            case(24, UPPERCASE_PARAMETER, SYMBOLS_PARAMETER),
            case(18, DIGITS_PARAMETER, SYMBOLS_PARAMETER),
            case(16, LOWERCASE_PARAMETER, UPPERCASE_PARAMETER, DIGITS_PARAMETER),
            case(32, LOWERCASE_PARAMETER, UPPERCASE_PARAMETER, SYMBOLS_PARAMETER),
            case(24, LOWERCASE_PARAMETER, DIGITS_PARAMETER, SYMBOLS_PARAMETER),
            case(28, UPPERCASE_PARAMETER, DIGITS_PARAMETER, SYMBOLS_PARAMETER),
            case(64, LOWERCASE_PARAMETER, UPPERCASE_PARAMETER, DIGITS_PARAMETER, SYMBOLS_PARAMETER)
        )
    }
}
