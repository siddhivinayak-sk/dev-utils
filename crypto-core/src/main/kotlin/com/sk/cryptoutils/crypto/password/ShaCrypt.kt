package com.sk.cryptoutils.crypto.password

import java.security.MessageDigest
import java.security.SecureRandom

internal object ShaCrypt {

    const val SHA256_PREFIX = "\$5\$"
    const val SHA512_PREFIX = "\$6\$"
    const val DEFAULT_ROUNDS = 5000
    const val MIN_ROUNDS = 1000
    const val MAX_ROUNDS = 999999999
    const val MAX_SALT = 16

    private const val ALPHABET =
        "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    fun randomSalt(length: Int, random: SecureRandom): ByteArray {
        val bounded = length.coerceIn(1, MAX_SALT)
        val salt = ByteArray(bounded)
        for (index in salt.indices) {
            salt[index] = ALPHABET[random.nextInt(ALPHABET.length)].code.toByte()
        }
        return salt
    }

    fun crypt(password: ByteArray, salt: ByteArray, rounds: Int, sha512: Boolean): String {
        val boundedSalt = boundSalt(salt)
        val boundedRounds = rounds.coerceIn(MIN_ROUNDS, MAX_ROUNDS)
        val prefix = if (sha512) SHA512_PREFIX else SHA256_PREFIX
        val roundsSegment = if (boundedRounds == DEFAULT_ROUNDS) "" else "rounds=$boundedRounds\$"
        val saltText = String(boundedSalt, Charsets.UTF_8)
        val tail = hashTail(password, boundedSalt, boundedRounds, sha512)
        return "$prefix$roundsSegment$saltText\$$tail"
    }

    fun verify(password: ByteArray, encoded: String): Boolean {
        val sha512 = encoded.startsWith(SHA512_PREFIX)
        val sha256 = encoded.startsWith(SHA256_PREFIX)
        if (!sha512 && !sha256) {
            return false
        }
        val parts = encoded.split("\$")
        if (parts.size < 4) {
            return false
        }
        var index = 2
        var rounds = DEFAULT_ROUNDS
        if (parts[index].startsWith("rounds=")) {
            rounds = parts[index].removePrefix("rounds=").toIntOrNull() ?: return false
            index++
        }
        if (index + 1 >= parts.size) {
            return false
        }
        val salt = boundSalt(parts[index].toByteArray(Charsets.UTF_8))
        val expected = parts[index + 1]
        val tail = hashTail(password, salt, rounds.coerceIn(MIN_ROUNDS, MAX_ROUNDS), sha512)
        return PasswordHashCodec.constantTimeEquals(
            tail.toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8)
        )
    }

    private fun boundSalt(salt: ByteArray): ByteArray =
        if (salt.size > MAX_SALT) salt.copyOf(MAX_SALT) else salt

    private fun hashTail(password: ByteArray, salt: ByteArray, rounds: Int, sha512: Boolean): String {
        val digest = computeDigest(password, salt, rounds, sha512)
        return encode(digest, sha512)
    }

    private fun computeDigest(
        password: ByteArray,
        salt: ByteArray,
        rounds: Int,
        sha512: Boolean
    ): ByteArray {
        val algorithm = if (sha512) "SHA-512" else "SHA-256"
        val length = if (sha512) 64 else 32

        val contextB = MessageDigest.getInstance(algorithm)
        contextB.update(password)
        contextB.update(salt)
        contextB.update(password)
        val digestB = contextB.digest()

        val contextA = MessageDigest.getInstance(algorithm)
        contextA.update(password)
        contextA.update(salt)
        var remaining = password.size
        while (remaining > length) {
            contextA.update(digestB, 0, length)
            remaining -= length
        }
        contextA.update(digestB, 0, remaining)
        var bits = password.size
        while (bits > 0) {
            if (bits and 1 != 0) {
                contextA.update(digestB, 0, length)
            } else {
                contextA.update(password)
            }
            bits = bits shr 1
        }
        var intermediate = contextA.digest()

        val contextDp = MessageDigest.getInstance(algorithm)
        repeat(password.size) { contextDp.update(password) }
        val sequenceP = replicate(contextDp.digest(), password.size, length)

        val contextDs = MessageDigest.getInstance(algorithm)
        val saltRepeats = 16 + (intermediate[0].toInt() and 0xff)
        repeat(saltRepeats) { contextDs.update(salt) }
        val sequenceS = replicate(contextDs.digest(), salt.size, length)

        for (round in 0 until rounds) {
            val contextC = MessageDigest.getInstance(algorithm)
            if (round and 1 != 0) contextC.update(sequenceP) else contextC.update(intermediate)
            if (round % 3 != 0) contextC.update(sequenceS)
            if (round % 7 != 0) contextC.update(sequenceP)
            if (round and 1 != 0) contextC.update(intermediate) else contextC.update(sequenceP)
            intermediate = contextC.digest()
        }
        return intermediate
    }

    private fun replicate(source: ByteArray, length: Int, blockSize: Int): ByteArray {
        val output = ByteArray(length)
        var offset = 0
        while (length - offset >= blockSize) {
            System.arraycopy(source, 0, output, offset, blockSize)
            offset += blockSize
        }
        System.arraycopy(source, 0, output, offset, length - offset)
        return output
    }

    private fun encode(buffer: ByteArray, sha512: Boolean): String {
        val builder = StringBuilder()
        if (sha512) encodeSha512(builder, buffer) else encodeSha256(builder, buffer)
        return builder.toString()
    }

    private fun encodeSha512(builder: StringBuilder, buffer: ByteArray) {
        group(builder, value(buffer, 0), value(buffer, 21), value(buffer, 42), 4)
        group(builder, value(buffer, 22), value(buffer, 43), value(buffer, 1), 4)
        group(builder, value(buffer, 44), value(buffer, 2), value(buffer, 23), 4)
        group(builder, value(buffer, 3), value(buffer, 24), value(buffer, 45), 4)
        group(builder, value(buffer, 25), value(buffer, 46), value(buffer, 4), 4)
        group(builder, value(buffer, 47), value(buffer, 5), value(buffer, 26), 4)
        group(builder, value(buffer, 6), value(buffer, 27), value(buffer, 48), 4)
        group(builder, value(buffer, 28), value(buffer, 49), value(buffer, 7), 4)
        group(builder, value(buffer, 50), value(buffer, 8), value(buffer, 29), 4)
        group(builder, value(buffer, 9), value(buffer, 30), value(buffer, 51), 4)
        group(builder, value(buffer, 31), value(buffer, 52), value(buffer, 10), 4)
        group(builder, value(buffer, 53), value(buffer, 11), value(buffer, 32), 4)
        group(builder, value(buffer, 12), value(buffer, 33), value(buffer, 54), 4)
        group(builder, value(buffer, 34), value(buffer, 55), value(buffer, 13), 4)
        group(builder, value(buffer, 56), value(buffer, 14), value(buffer, 35), 4)
        group(builder, value(buffer, 15), value(buffer, 36), value(buffer, 57), 4)
        group(builder, value(buffer, 37), value(buffer, 58), value(buffer, 16), 4)
        group(builder, value(buffer, 59), value(buffer, 17), value(buffer, 38), 4)
        group(builder, value(buffer, 18), value(buffer, 39), value(buffer, 60), 4)
        group(builder, value(buffer, 40), value(buffer, 61), value(buffer, 19), 4)
        group(builder, value(buffer, 62), value(buffer, 20), value(buffer, 41), 4)
        group(builder, 0, 0, value(buffer, 63), 2)
    }

    private fun encodeSha256(builder: StringBuilder, buffer: ByteArray) {
        group(builder, value(buffer, 0), value(buffer, 10), value(buffer, 20), 4)
        group(builder, value(buffer, 21), value(buffer, 1), value(buffer, 11), 4)
        group(builder, value(buffer, 12), value(buffer, 22), value(buffer, 2), 4)
        group(builder, value(buffer, 3), value(buffer, 13), value(buffer, 23), 4)
        group(builder, value(buffer, 24), value(buffer, 4), value(buffer, 14), 4)
        group(builder, value(buffer, 15), value(buffer, 25), value(buffer, 5), 4)
        group(builder, value(buffer, 6), value(buffer, 16), value(buffer, 26), 4)
        group(builder, value(buffer, 27), value(buffer, 7), value(buffer, 17), 4)
        group(builder, value(buffer, 18), value(buffer, 28), value(buffer, 8), 4)
        group(builder, value(buffer, 9), value(buffer, 19), value(buffer, 29), 4)
        group(builder, 0, value(buffer, 31), value(buffer, 30), 3)
    }

    private fun value(buffer: ByteArray, index: Int): Int = buffer[index].toInt() and 0xff

    private fun group(builder: StringBuilder, high: Int, middle: Int, low: Int, characters: Int) {
        var word = (high shl 16) or (middle shl 8) or low
        repeat(characters) {
            builder.append(ALPHABET[word and 0x3f])
            word = word shr 6
        }
    }
}
