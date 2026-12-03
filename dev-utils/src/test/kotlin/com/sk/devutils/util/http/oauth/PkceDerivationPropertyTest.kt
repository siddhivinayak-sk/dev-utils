package com.sk.devutils.util.http.oauth

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class PkceDerivationPropertyTest {

    private val unreserved = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~".toList()

    private val verifiers: Arb<String> =
        Arb.list(Arb.element(unreserved), 43..128).map { it.joinToString("") }

    @OptIn(ExperimentalKotest::class)
    @Test
    fun `S256 challenge equals base64url no padding of SHA-256 of verifier`(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 200), verifiers) { verifier ->
            val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
            val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
            val challenge = PkceGenerator.challenge(verifier)
            assertEquals(expected, challenge)
            assertEquals(43, challenge.length)
            assertTrue(challenge.none { it == '=' || it == '+' || it == '/' })
        }
    }

    @OptIn(ExperimentalKotest::class)
    @Test
    fun `generated verifiers meet length and charset rules`(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 200), Arb.int(43..128)) { length ->
            val verifier = PkceGenerator.verifier(SecureRandom(), length)
            assertEquals(length, verifier.length)
            assertTrue(verifier.all { it in unreserved })
            assertEquals(PkceGenerator.challenge(verifier), PkceGenerator.challenge(verifier))
        }
    }
}
