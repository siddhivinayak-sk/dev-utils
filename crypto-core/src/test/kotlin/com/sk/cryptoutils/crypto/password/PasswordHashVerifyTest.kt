package com.sk.cryptoutils.crypto.password

import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import java.util.stream.Stream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class PasswordHashVerifyTest {

    private val provider = PasswordHashOperationProvider()

    @ParameterizedTest(name = "{0}")
    @MethodSource("verifyCases")
    fun hashThenVerifyRoundTrip(
        label: String,
        algorithmId: String,
        parameters: ParameterValues
    ) {
        val encoded = hash(algorithmId, parameters, CORRECT_PASSWORD)
        assertEquals(Outcome.SUCCEEDED, verify(algorithmId, CORRECT_PASSWORD, encoded))
        assertEquals(Outcome.INTEGRITY_FAILURE, verify(algorithmId, WRONG_PASSWORD, encoded))
    }

    private fun hash(
        algorithmId: String,
        parameters: ParameterValues,
        password: ByteArray
    ): ByteArray {
        val request = OperationRequest(
            algorithmId = algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = null,
            input = password
        )
        val result = provider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        return result.output
    }

    private fun verify(algorithmId: String, password: ByteArray, encoded: ByteArray): Outcome {
        val request = OperationRequest(
            algorithmId = algorithmId,
            direction = OperationDirection.REVERSE,
            parameters = ParameterValues.EMPTY,
            keyMaterial = null,
            input = password,
            expectedValue = encoded
        )
        return provider.execute(request).outcome
    }

    companion object {

        private val CORRECT_PASSWORD = "correct horse battery staple".toByteArray(Charsets.UTF_8)
        private val WRONG_PASSWORD = "Tr0ub4dour&3 is wrong".toByteArray(Charsets.UTF_8)

        private fun params(vararg pairs: Pair<String, ParameterValue>): ParameterValues =
            ParameterValues(pairs.toMap())

        private fun number(value: Long): ParameterValue = ParameterValue.Integer(value)

        private fun choice(value: String): ParameterValue = ParameterValue.Choice(value)

        private fun scryptLow(): ParameterValues = params(
            PasswordHashAlgorithms.PARAM_SCRYPT_N to number(2),
            PasswordHashAlgorithms.PARAM_SCRYPT_R to number(1),
            PasswordHashAlgorithms.PARAM_SCRYPT_P to number(1),
            PasswordHashAlgorithms.PARAM_SALT_LENGTH to number(8),
            PasswordHashAlgorithms.PARAM_OUTPUT_LENGTH to number(16)
        )

        private fun argon2Low(type: String): ParameterValues = params(
            PasswordHashAlgorithms.PARAM_ARGON2_TYPE to choice(type),
            PasswordHashAlgorithms.PARAM_MEMORY to number(8),
            PasswordHashAlgorithms.PARAM_ITERATIONS to number(1),
            PasswordHashAlgorithms.PARAM_PARALLELISM to number(1),
            PasswordHashAlgorithms.PARAM_SALT_LENGTH to number(8),
            PasswordHashAlgorithms.PARAM_OUTPUT_LENGTH to number(16)
        )

        private fun pbkdf2Low(hash: String): ParameterValues = params(
            PasswordHashAlgorithms.PARAM_HASH to choice(hash),
            PasswordHashAlgorithms.PARAM_ITERATIONS to number(1000),
            PasswordHashAlgorithms.PARAM_SALT_LENGTH to number(8),
            PasswordHashAlgorithms.PARAM_OUTPUT_LENGTH to number(16)
        )

        private fun shaCryptLow(): ParameterValues = params(
            PasswordHashAlgorithms.PARAM_ROUNDS to number(1000),
            PasswordHashAlgorithms.PARAM_SALT_LENGTH to number(16)
        )

        private fun bcryptLow(version: String): ParameterValues = params(
            PasswordHashAlgorithms.PARAM_VERSION to choice(version),
            PasswordHashAlgorithms.PARAM_COST to number(4)
        )

        @JvmStatic
        fun verifyCases(): Stream<Arguments> = Stream.of(
            Arguments.of("bcrypt 2a", PasswordHashAlgorithms.BCRYPT_ID, bcryptLow("2a")),
            Arguments.of("bcrypt 2b", PasswordHashAlgorithms.BCRYPT_ID, bcryptLow("2b")),
            Arguments.of("bcrypt 2y", PasswordHashAlgorithms.BCRYPT_ID, bcryptLow("2y")),
            Arguments.of("scrypt", PasswordHashAlgorithms.SCRYPT_ID, scryptLow()),
            Arguments.of("argon2id", PasswordHashAlgorithms.ARGON2_ID, argon2Low("id")),
            Arguments.of("argon2i", PasswordHashAlgorithms.ARGON2_ID, argon2Low("i")),
            Arguments.of("argon2d", PasswordHashAlgorithms.ARGON2_ID, argon2Low("d")),
            Arguments.of("pbkdf2 sha1", PasswordHashAlgorithms.PBKDF2_ID, pbkdf2Low("SHA1")),
            Arguments.of("pbkdf2 sha256", PasswordHashAlgorithms.PBKDF2_ID, pbkdf2Low("SHA256")),
            Arguments.of("pbkdf2 sha512", PasswordHashAlgorithms.PBKDF2_ID, pbkdf2Low("SHA512")),
            Arguments.of("sha256crypt", PasswordHashAlgorithms.SHA256CRYPT_ID, shaCryptLow()),
            Arguments.of("sha512crypt", PasswordHashAlgorithms.SHA512CRYPT_ID, shaCryptLow())
        )
    }
}
