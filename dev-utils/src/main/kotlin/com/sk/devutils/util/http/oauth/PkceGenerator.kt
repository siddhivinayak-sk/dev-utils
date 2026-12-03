package com.sk.devutils.util.http.oauth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object PkceGenerator {
    const val MIN_VERIFIER_LENGTH = 43
    const val MAX_VERIFIER_LENGTH = 128
    const val DEFAULT_VERIFIER_LENGTH = 64
    const val MIN_RANDOM_BYTES = 16

    private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    fun verifier(random: SecureRandom = SecureRandom(), length: Int = DEFAULT_VERIFIER_LENGTH): String {
        require(length in MIN_VERIFIER_LENGTH..MAX_VERIFIER_LENGTH) { "code verifier length must be 43 to 128" }
        val builder = StringBuilder(length)
        repeat(length) { builder.append(UNRESERVED[random.nextInt(UNRESERVED.length)]) }
        return builder.toString()
    }

    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun randomValue(random: SecureRandom = SecureRandom(), bytes: Int = MIN_RANDOM_BYTES): String {
        require(bytes >= MIN_RANDOM_BYTES) { "state and nonce need at least 128 bits" }
        val data = ByteArray(bytes)
        random.nextBytes(data)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    }
}
