package com.sk.cryptoutils.crypto.password

import java.util.Base64

internal object PasswordHashCodec {

    private val encoder = Base64.getEncoder().withoutPadding()
    private val decoder = Base64.getDecoder()

    fun base64Encode(bytes: ByteArray): String = encoder.encodeToString(bytes)

    fun base64Decode(text: String): ByteArray = decoder.decode(text)

    fun constantTimeEquals(left: ByteArray, right: ByteArray): Boolean {
        var difference = left.size xor right.size
        val length = maxOf(left.size, right.size)
        for (index in 0 until length) {
            val leftByte = if (index < left.size) left[index].toInt() else 0
            val rightByte = if (index < right.size) right[index].toInt() else 0
            difference = difference or (leftByte xor rightByte)
        }
        return difference == 0
    }
}
