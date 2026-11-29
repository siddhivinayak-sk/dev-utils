package com.sk.devutils.ui.tab

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

class BinaryInput(val fileName: String, val bytes: ByteArray) {
    val size: Int
        get() = bytes.size

    override fun equals(other: Any?): Boolean =
        other is BinaryInput && other.fileName == fileName && other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()
}

data class RunInput(
    val inputText: String,
    val binaryInput: BinaryInput?,
    val secondaryText: String?,
    val options: Map<String, String>,
    val charset: Charset
) {
    fun primaryBytes(): ByteArray = binaryInput?.bytes ?: encodeStrict(inputText, charset)

    fun secondaryBytes(): ByteArray? = secondaryText?.let { encodeStrict(it, charset) }

    companion object {
        fun encodeStrict(text: String, charset: Charset): ByteArray {
            if (text.isEmpty()) return ByteArray(0)
            val buffer: ByteBuffer = charset.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(text))
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            return bytes
        }
    }
}
