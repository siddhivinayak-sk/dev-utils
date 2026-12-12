package com.sk.devutils.util.inspect

import com.sk.devutils.util.spi.UtilityRequest
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive

internal object ParameterInput {
    private const val MAX_INPUT = 16384

    fun read(
        request: UtilityRequest, tag: Byte, label: String, error: String,
        integerSequence: Boolean = false, maxDer: Int = MAX_INPUT, x942Sequence: Boolean = false
    ): ASN1Primitive {
        require(request.input.size in 1..MAX_INPUT) { error }
        val der = if (request.input[0] == tag) request.input else {
            val value = try {
                request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString()
            } catch (failure: CharacterCodingException) {
                throw IllegalArgumentException(error, failure)
            }
            val escapedLabel = Regex.escape(label)
            val armor = Regex("""\A[ \t\r\n]*-----BEGIN $escapedLabel-----[ \t\r\n]*([A-Za-z0-9+/=\r\n\t ]+?)[ \t\r\n]*-----END $escapedLabel-----[ \t\r\n]*\z""")
            val match = armor.matchEntire(value) ?: throw IllegalArgumentException(error)
            try {
                Base64.getDecoder().decode(match.groupValues[1].filterNot { it == ' ' || it == '\t' || it == '\n' || it == '\r' })
            } catch (failure: IllegalArgumentException) {
                throw IllegalArgumentException(error, failure)
            }
        }
        require(der.isNotEmpty() && der.size <= maxDer && der[0] == tag &&
            (!integerSequence || isIntegerSequence(der)) && (!x942Sequence || isX942Sequence(der))) { error }
        return try {
            val primitive = ASN1Primitive.fromByteArray(der)
            require(primitive.getEncoded(ASN1Encoding.DER).contentEquals(der)) { error }
            primitive
        } catch (failure: IOException) {
            throw IllegalArgumentException(error, failure)
        } catch (failure: IllegalArgumentException) {
            throw IllegalArgumentException(error, failure)
        }
    }

    private fun isIntegerSequence(bytes: ByteArray): Boolean {
        fun length(offset: Int): Pair<Int, Int>? {
            if (offset >= bytes.size) return null
            val first = bytes[offset].toInt() and 0xff
            if (first < 128) return first to offset + 1
            val count = first and 0x7f
            if (count !in 1..2 || offset + count >= bytes.size) return null
            var value = 0
            for (index in offset + 1..offset + count) value = (value shl 8) or (bytes[index].toInt() and 0xff)
            return value to offset + count + 1
        }
        val outer = length(1) ?: return false
        if (outer.first != bytes.size - outer.second) return false
        var index = outer.second
        var count = 0
        while (index < bytes.size) {
            if (bytes[index++] != 0x02.toByte()) return false
            val item = length(index) ?: return false
            if (item.first == 0 || item.first > bytes.size - item.second) return false
            index = item.second + item.first
            if (++count > 3) return false
        }
        return count >= 2
    }

    private fun isX942Sequence(bytes: ByteArray): Boolean {
        fun item(offset: Int, expectedTag: Int, limit: Int): Pair<Int, Int>? {
            if (offset >= limit || (bytes[offset].toInt() and 0xff) != expectedTag || offset + 1 >= limit) return null
            val first = bytes[offset + 1].toInt() and 0xff
            val count = if (first < 128) 0 else first and 0x7f
            if (first >= 128 && count !in 1..2 || offset + 2 + count > limit) return null
            var size = if (count == 0) first else 0
            for (index in offset + 2 until offset + 2 + count) size = (size shl 8) or (bytes[index].toInt() and 0xff)
            val start = offset + 2 + count
            if (size <= 0 || size > limit - start) return null
            return start to start + size
        }
        val outer = item(0, 0x30, bytes.size) ?: return false
        if (outer.second != bytes.size) return false
        var index = outer.first
        repeat(3) { index = item(index, 0x02, outer.second)?.second ?: return false }
        if (index < outer.second && bytes[index] == 0x02.toByte()) {
            index = item(index, 0x02, outer.second)?.second ?: return false
        }
        if (index < outer.second) {
            val validation = item(index, 0x30, outer.second) ?: return false
            var nested = validation.first
            nested = item(nested, 0x03, validation.second)?.second ?: return false
            nested = item(nested, 0x02, validation.second)?.second ?: return false
            if (nested != validation.second) return false
            index = validation.second
        }
        return index == outer.second
    }
}
