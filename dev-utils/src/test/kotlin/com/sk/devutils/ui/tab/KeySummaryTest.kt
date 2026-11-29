package com.sk.devutils.ui.tab

import java.util.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class KeySummaryTest {

    @Test
    fun pemShowsTheBlockTypeAndSize() {
        val pem = pem("PRIVATE KEY", 1250)
        assertEquals("PEM private key, 1.7 KB", KeySummary.describe(pem))
        assertEquals("PEM RSA private key, " + ByteSizes.human(pem("RSA PRIVATE KEY", 600).length.toLong()), KeySummary.describe(pem("RSA PRIVATE KEY", 600)))
        assertEquals("OpenSSH private key", KeySummary.pemLabel("OPENSSH PRIVATE KEY"))
        assertEquals("encrypted private key", KeySummary.pemLabel("ENCRYPTED PRIVATE KEY"))
        val chain = pem("CERTIFICATE", 300) + "\n" + pem("CERTIFICATE", 300)
        assertEquals("PEM certificate and 1 more, " + ByteSizes.human(chain.length.toLong()), KeySummary.describe(chain))
    }

    @Test
    fun jwkHexBase64AndTextAreRecognised() {
        assertEquals("JWK, RSA", KeySummary.describe("""{"kty":"RSA","n":"0vx7agoebGcQSuu","e":"AQAB","d":"X4cTteJY_gn4F"}"""))
        assertEquals("JWK, oct", KeySummary.describe("""{ "kty" : "oct", "k": "GawgguFyGrWKav7AX4VKUg" }"""))
        assertEquals("JWK set", KeySummary.describe("""{"keys":[{"kty":"EC"}]}"""))
        assertEquals("Hex, 32 bytes", KeySummary.describe("ab".repeat(32)))
        assertEquals("Hex, 4 bytes", KeySummary.describe("0xDE:AD:BE:EF"))
        assertEquals("Base64, 24 bytes", KeySummary.describe(Base64.getEncoder().encodeToString(ByteArray(24) { it.toByte() })))
        assertEquals("Base64, 16 bytes", KeySummary.describe(Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16) { (it * 17).toByte() })))
        assertEquals("Text, 11 characters", KeySummary.describe("hello world"))
        assertEquals("Text, 1 character", KeySummary.describe("x"))
        assertEquals("Hex, 1 byte", KeySummary.describe("0f"))
        assertEquals("Not set", KeySummary.describe(""))
        assertEquals("Not set", KeySummary.describe("  \n "))
    }

    @Test
    fun keyPairsAndUnarmoredDerKeysAreNamed() {
        val pair = pem("PRIVATE KEY", 1250) + "\n" + pem("PUBLIC KEY", 300)
        assertEquals("PEM private and public key, " + ByteSizes.human(pair.length.toLong()), KeySummary.describe(pair))
        val der = byteArrayOf(0x30, 0x81.toByte(), 0x04, 0x02, 0x01, 0x00, 0x05)
        assertEquals("Base64 DER key without PEM header, 7 bytes", KeySummary.describe(Base64.getEncoder().encodeToString(der)))
        val notDer = byteArrayOf(0x30, 0x81.toByte(), 0x09, 0x02, 0x01, 0x00, 0x05)
        assertEquals("Base64, 7 bytes", KeySummary.describe(Base64.getEncoder().encodeToString(notDer)))
    }

    @Test
    fun summaryNeverContainsTheSecret() {
        val random = Random(7)
        repeat(50) {
            val secret = (1..24).map { "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"[random.nextInt(56)] }.joinToString("")
            val samples = listOf(
                "-----BEGIN PRIVATE KEY-----\n$secret\n-----END PRIVATE KEY-----",
                """{"kty":"oct","k":"$secret"}""",
                secret,
                "$secret and more words"
            )
            samples.forEach { sample -> assertFalse(KeySummary.describe(sample).contains(secret), sample) }
        }
    }

    private fun pem(type: String, bytes: Int): String {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(Random(bytes).nextBytes(bytes))
        return "-----BEGIN $type-----\n$body\n-----END $type-----\n"
    }
}
