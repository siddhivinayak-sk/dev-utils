package com.sk.cryptoutils.crypto.password

import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import java.util.stream.Stream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class PasswordHashParseTest {

    private val provider = PasswordHashOperationProvider()

    @ParameterizedTest(name = "{0} parse round-trip {index}")
    @MethodSource("encodedHashCases")
    fun parsedEncodedHashReproducesAlgorithmAndDigest(
        expectedAlgorithm: String,
        password: String,
        parameters: ParameterValues
    ) {
        val encoded = hash(expectedAlgorithm, password, parameters)

        val detected = PasswordHashAlgorithms.detect(encoded)
        assertNotNull(detected)
        assertEquals(expectedAlgorithm, detected!!.id)

        assertEquals(Outcome.SUCCEEDED, verify(encoded, password).outcome)
        assertEquals(Outcome.INTEGRITY_FAILURE, verify(encoded, password + "x").outcome)
    }

    private fun hash(algorithmId: String, password: String, parameters: ParameterValues): String {
        val request = OperationRequest(
            algorithmId = algorithmId,
            direction = OperationDirection.FORWARD,
            parameters = parameters,
            keyMaterial = null,
            input = password.toByteArray(Charsets.UTF_8)
        )
        val result = provider.execute(request)
        assertEquals(Outcome.SUCCEEDED, result.outcome)
        return String(result.output, Charsets.UTF_8)
    }

    private fun verify(encoded: String, password: String) = provider.execute(
        OperationRequest(
            algorithmId = PasswordHashAlgorithms.BCRYPT_ID,
            direction = OperationDirection.REVERSE,
            parameters = ParameterValues.EMPTY,
            keyMaterial = null,
            input = password.toByteArray(Charsets.UTF_8),
            expectedValue = encoded.toByteArray(Charsets.UTF_8)
        )
    )

    companion object {

        private fun intValue(value: Long) = ParameterValue.Integer(value)

        private fun choice(value: String) = ParameterValue.Choice(value)

        private fun params(vararg pairs: Pair<String, ParameterValue>) =
            ParameterValues(mapOf(*pairs))

        private fun bcrypt(version: String) = params(
            PasswordHashAlgorithms.PARAM_VERSION to choice(version),
            PasswordHashAlgorithms.PARAM_COST to intValue(4)
        )

        private fun scrypt() = params(
            PasswordHashAlgorithms.PARAM_SCRYPT_N to intValue(2),
            PasswordHashAlgorithms.PARAM_SCRYPT_R to intValue(1),
            PasswordHashAlgorithms.PARAM_SCRYPT_P to intValue(1),
            PasswordHashAlgorithms.PARAM_SALT_LENGTH to intValue(8),
            PasswordHashAlgorithms.PARAM_OUTPUT_LENGTH to intValue(16)
        )

        private fun argon2(type: String) = params(
            PasswordHashAlgorithms.PARAM_ARGON2_TYPE to choice(type),
            PasswordHashAlgorithms.PARAM_MEMORY to intValue(8),
            PasswordHashAlgorithms.PARAM_ITERATIONS to intValue(1),
            PasswordHashAlgorithms.PARAM_PARALLELISM to intValue(1),
            PasswordHashAlgorithms.PARAM_SALT_LENGTH to intValue(8),
            PasswordHashAlgorithms.PARAM_OUTPUT_LENGTH to intValue(16)
        )

        private fun pbkdf2(hash: String) = params(
            PasswordHashAlgorithms.PARAM_HASH to choice(hash),
            PasswordHashAlgorithms.PARAM_ITERATIONS to intValue(1),
            PasswordHashAlgorithms.PARAM_SALT_LENGTH to intValue(8),
            PasswordHashAlgorithms.PARAM_OUTPUT_LENGTH to intValue(16)
        )

        private fun shaCrypt() = params(
            PasswordHashAlgorithms.PARAM_ROUNDS to intValue(1000),
            PasswordHashAlgorithms.PARAM_SALT_LENGTH to intValue(8)
        )

        @JvmStatic
        fun encodedHashCases(): Stream<Arguments> = Stream.of(
            Arguments.of(PasswordHashAlgorithms.BCRYPT_ID, "correct horse", bcrypt("2a")),
            Arguments.of(PasswordHashAlgorithms.BCRYPT_ID, "battery staple", bcrypt("2b")),
            Arguments.of(PasswordHashAlgorithms.BCRYPT_ID, "", bcrypt("2y")),
            Arguments.of(PasswordHashAlgorithms.SCRYPT_ID, "scrypt-secret", scrypt()),
            Arguments.of(PasswordHashAlgorithms.SCRYPT_ID, "another one", scrypt()),
            Arguments.of(PasswordHashAlgorithms.SCRYPT_ID, "", scrypt()),
            Arguments.of(PasswordHashAlgorithms.ARGON2_ID, "argon2-id", argon2("id")),
            Arguments.of(PasswordHashAlgorithms.ARGON2_ID, "argon2-i", argon2("i")),
            Arguments.of(PasswordHashAlgorithms.ARGON2_ID, "argon2-d", argon2("d")),
            Arguments.of(PasswordHashAlgorithms.PBKDF2_ID, "pbkdf2-sha1", pbkdf2("SHA1")),
            Arguments.of(PasswordHashAlgorithms.PBKDF2_ID, "pbkdf2-sha256", pbkdf2("SHA256")),
            Arguments.of(PasswordHashAlgorithms.PBKDF2_ID, "pbkdf2-sha512", pbkdf2("SHA512")),
            Arguments.of(PasswordHashAlgorithms.SHA256CRYPT_ID, "sha256-secret", shaCrypt()),
            Arguments.of(PasswordHashAlgorithms.SHA256CRYPT_ID, "", shaCrypt()),
            Arguments.of(PasswordHashAlgorithms.SHA512CRYPT_ID, "sha512-secret", shaCrypt()),
            Arguments.of(PasswordHashAlgorithms.SHA512CRYPT_ID, "", shaCrypt())
        )
    }
}
