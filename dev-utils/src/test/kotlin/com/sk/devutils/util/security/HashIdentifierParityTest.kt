package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.analysis.HashIdentifier
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HashIdentifierParityTest {
    private val tool = HashIdentifierTool()

    private fun candidatesOf(input: String): List<String> {
        val result = tool.run(
            UtilityRequest(
                input.toByteArray(Charsets.UTF_8),
                null,
                emptyMap(),
                Charsets.UTF_8,
                CancellationToken.NEVER,
                ProgressSink.IGNORED
            )
        )
        return result.details.getValue("candidates").split(", ").filter { it.isNotEmpty() }
    }

    private val hexVectors = listOf(4, 8, 16, 20, 24, 28, 32, 40, 48, 64).map { size ->
        ByteArray(size) { (it * 7 + 3).toByte() }.joinToString("") { "%02x".format(it) }
    }

    private val base64Vectors = listOf(16, 20, 32, 48, 64).map { size ->
        Base64.getEncoder().encodeToString(ByteArray(size) { (it * 11 + 5).toByte() })
    }

    private val structuredVectors = listOf(
        "\$2a\$10\$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy",
        "\$2b\$12\$R9h/cIPz0gi.URNNX3kh2OPST9/PgBkqquzi.Ss7KIUgO2t0jWMUW",
        "\$argon2id\$v=19\$m=65536,t=3,p=4\$c2FsdA\$aGFzaA",
        "\$argon2i\$v=19\$m=65536,t=3,p=4\$c2FsdA\$aGFzaA",
        "\$argon2d\$v=19\$m=65536,t=3,p=4\$c2FsdA\$aGFzaA",
        "\$scrypt\$ln=16,r=8,p=1\$c2FsdA\$aGFzaA",
        "\$7\$C6..../....abc",
        "\$pbkdf2-sha256\$29000\$c2FsdA\$aGFzaA",
        "\$pbkdf2-sha512\$29000\$c2FsdA\$aGFzaA",
        "\$pbkdf2-sha1\$29000\$c2FsdA\$aGFzaA",
        "\$pbkdf2\$29000\$c2FsdA\$aGFzaA",
        "pbkdf2_sha256\$600000\$salt\$aGFzaA==",
        "pbkdf2_sha1\$600000\$salt\$aGFzaA==",
        "\$1\$salt\$hashvalue",
        "\$5\$salt\$hashvalue",
        "\$6\$salt\$hashvalue",
        "{SSHA256}abcd",
        "{SSHA512}abcd",
        "{SSHA}abcd",
        "{SHA256}abcd",
        "{SHA512}abcd",
        "{SHA}abcd",
        "{SMD5}abcd",
        "{MD5}abcd"
    )

    @Test
    fun `every algorithm the crypto core identifier detects is reported by the tool`() {
        val vectors = hexVectors + hexVectors.map { it.uppercase() } + base64Vectors + structuredVectors + "xyz"
        vectors.forEach { vector ->
            val expected = HashIdentifier.identify(vector).candidates.map { it.name }
            val actual = candidatesOf(vector)
            assertEquals(expected, actual, vector)
        }
        assertTrue(vectors.any { HashIdentifier.identify(it).candidates.size > 1 })
    }
}
