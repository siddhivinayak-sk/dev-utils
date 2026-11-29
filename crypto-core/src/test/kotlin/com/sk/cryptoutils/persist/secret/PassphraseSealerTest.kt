package com.sk.cryptoutils.persist.secret

import java.security.SecureRandom
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class PassphraseSealerTest {

    private val random = SecureRandom()

    @Test
    fun sealThenOpenWithSamePassphraseRestoresPlaintext() {
        val salt = PassphraseSealer.newSalt(random)
        val plaintext = "bundle secret".toByteArray()

        val sealed = PassphraseSealer.seal(PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), salt), plaintext, random)

        assertFalse(sealed.bytes.contentEquals(plaintext))
        assertEquals(SecretSealer.NONCE_LENGTH, sealed.nonce.size)
        val reopened = PassphraseSealer.open(PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), salt), sealed)
        assertArrayEquals(plaintext, reopened)
    }

    @Test
    fun wrongPassphraseThrowsWrongPassphraseException() {
        val salt = PassphraseSealer.newSalt(random)
        val sealed = PassphraseSealer.seal(
            PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), salt),
            byteArrayOf(1, 2, 3, 4),
            random
        )
        val wrongKey = PassphraseSealer.deriveKey(WRONG_PASSPHRASE.toCharArray(), salt)

        assertThrows(WrongPassphraseException::class.java) { PassphraseSealer.open(wrongKey, sealed) }
    }

    @Test
    fun wrongPassphraseCanBeRetriedWithTheCorrectOne() {
        val salt = PassphraseSealer.newSalt(random)
        val plaintext = byteArrayOf(9, 8, 7)
        val sealed = PassphraseSealer.seal(PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), salt), plaintext, random)

        assertThrows(WrongPassphraseException::class.java) {
            PassphraseSealer.open(PassphraseSealer.deriveKey(WRONG_PASSPHRASE.toCharArray(), salt), sealed)
        }
        assertArrayEquals(plaintext, PassphraseSealer.open(PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), salt), sealed))
    }

    @Test
    fun tamperedNonceOrCiphertextThrowsWrongPassphraseException() {
        val key = PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), PassphraseSealer.newSalt(random))
        val sealed = PassphraseSealer.seal(key, byteArrayOf(10, 20, 30, 40), random)

        val tamperedNonce = sealed.nonce.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val tamperedBytes = sealed.bytes.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }

        assertThrows(WrongPassphraseException::class.java) {
            PassphraseSealer.open(key, PassphraseSealer.Sealed(tamperedNonce, sealed.bytes))
        }
        assertThrows(WrongPassphraseException::class.java) {
            PassphraseSealer.open(key, PassphraseSealer.Sealed(sealed.nonce, tamperedBytes))
        }
    }

    @Test
    fun differentSaltsDeriveDifferentKeys() {
        val first = PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), PassphraseSealer.newSalt(random))
        val second = PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), PassphraseSealer.newSalt(random))

        assertEquals(MasterKeyDerivation.KEY_LENGTH, first.size)
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun sameSaltAndPassphraseDeriveTheSameKey() {
        val salt = PassphraseSealer.newSalt(random)

        assertArrayEquals(
            PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), salt),
            PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), salt)
        )
    }

    @Test
    fun newSaltHasTheDeclaredLengthAndVaries() {
        val first = PassphraseSealer.newSalt(random)
        val second = PassphraseSealer.newSalt(random)

        assertEquals(PassphraseSealer.SALT_LENGTH, first.size)
        assertEquals(16, PassphraseSealer.SALT_LENGTH)
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun emptyPlaintextRoundTrips() {
        val key = PassphraseSealer.deriveKey(PASSPHRASE.toCharArray(), PassphraseSealer.newSalt(random))
        val sealed = PassphraseSealer.seal(key, ByteArray(0), random)

        assertArrayEquals(ByteArray(0), PassphraseSealer.open(key, sealed))
    }

    companion object {
        private const val PASSPHRASE = "correct horse battery staple"
        private const val WRONG_PASSPHRASE = "incorrect donkey cable clip"
    }
}
