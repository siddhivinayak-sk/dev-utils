package com.sk.cryptoutils.persist.secret

import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import java.security.SecureRandom
import javax.crypto.AEADBadTagException

class WrongPassphraseException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

object PassphraseSealer {

    const val SALT_LENGTH = MasterKeyDerivation.SALT_LENGTH

    class Sealed(val nonce: ByteArray, val bytes: ByteArray)

    fun newSalt(random: SecureRandom = SecureRandomFactory.shared()): ByteArray =
        ByteArray(SALT_LENGTH).also { random.nextBytes(it) }

    fun deriveKey(passphrase: CharArray, salt: ByteArray): ByteArray =
        MasterKeyDerivation.deriveKey(
            passphrase,
            KdfParameters(
                salt = salt,
                memoryKib = MasterKeyDerivation.DEFAULT_MEMORY_KIB,
                iterations = MasterKeyDerivation.DEFAULT_ITERATIONS,
                parallelism = MasterKeyDerivation.DEFAULT_PARALLELISM
            )
        )

    fun seal(key: ByteArray, plaintext: ByteArray, random: SecureRandom = SecureRandomFactory.shared()): Sealed {
        val nonce = SecretSealer.newNonce(random)
        return Sealed(nonce, SecretSealer.seal(key, nonce, plaintext))
    }

    fun open(key: ByteArray, sealed: Sealed): ByteArray =
        try {
            SecretSealer.open(key, sealed.nonce, sealed.bytes)
        } catch (failure: AEADBadTagException) {
            throw WrongPassphraseException("Wrong passphrase or corrupted secret material", failure)
        }
}
