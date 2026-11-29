package com.sk.cryptoutils.persist.secret

import java.nio.CharBuffer
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

internal data class KdfParameters(
    val salt: ByteArray,
    val memoryKib: Int,
    val iterations: Int,
    val parallelism: Int
)

internal object MasterKeyDerivation {

    const val KDF_NAME = "argon2id"
    const val KEY_LENGTH = 32
    const val SALT_LENGTH = 16
    const val DEFAULT_MEMORY_KIB = 19456
    const val DEFAULT_ITERATIONS = 2
    const val DEFAULT_PARALLELISM = 1

    fun deriveKey(password: CharArray, parameters: KdfParameters): ByteArray {
        val passwordBytes = toUtf8(password)
        try {
            val argon = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(parameters.memoryKib)
                .withIterations(parameters.iterations)
                .withParallelism(parameters.parallelism)
                .withSalt(parameters.salt)
                .build()
            val generator = Argon2BytesGenerator()
            generator.init(argon)
            val key = ByteArray(KEY_LENGTH)
            generator.generateBytes(passwordBytes, key)
            return key
        } finally {
            passwordBytes.fill(0)
        }
    }

    private fun toUtf8(password: CharArray): ByteArray {
        val encoded = Charsets.UTF_8.encode(CharBuffer.wrap(password))
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        return bytes
    }
}
