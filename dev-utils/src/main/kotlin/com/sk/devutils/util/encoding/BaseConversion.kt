package com.sk.devutils.util.encoding

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.TextPosition
import java.math.BigInteger
import java.util.Locale

data class BaseConvertDigits(val negative: Boolean, val significant: String, val radix: Int) {
    fun toBigInteger(): BigInteger {
        if (significant.isEmpty()) return BigInteger.ZERO
        val magnitude = BigInteger(significant, radix)
        return if (negative) magnitude.negate() else magnitude
    }
}

object BaseConversion {
    const val MIN_RADIX = 2
    const val MAX_RADIX = 36
    val BIT_WIDTHS: List<Int> = listOf(8, 16, 32, 64)
    private const val GROUP_SIZE = 4
    private const val HEX_RADIX = 16
    private const val LETTER_DIGIT_OFFSET = 10
    private val PREFIXES: Map<Int, Char> = mapOf(2 to 'b', 8 to 'o', 16 to 'x')
    private val HIDDEN_TYPES: Set<Int> = listOf(
        Character.CONTROL,
        Character.FORMAT,
        Character.SURROGATE,
        Character.UNASSIGNED,
        Character.PRIVATE_USE,
        Character.SPACE_SEPARATOR,
        Character.LINE_SEPARATOR,
        Character.PARAGRAPH_SEPARATOR
    ).map { it.toInt() }.toSet()

    fun parse(text: String, radix: Int): BigInteger = scan(text, radix).toBigInteger()

    fun scan(text: String, radix: Int): BaseConvertDigits {
        requireRadix(radix)
        var start = 0
        var end = text.length
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        var index = start
        var negative = false
        if (index < end && (text[index] == '+' || text[index] == '-')) {
            negative = text[index] == '-'
            index++
        }
        val prefix = PREFIXES[radix]
        if (prefix != null && index + 1 < end && text[index] == '0' && text[index + 1].lowercaseChar() == prefix) {
            index += 2
        }
        val bodyStart = index
        val digits = StringBuilder()
        var seenDigit = false
        for (offset in bodyStart until end) {
            val character = text[offset]
            if (isSeparator(character)) continue
            val value = asciiDigit(character)
            if (value < 0 || value >= radix) throw invalidDigit(text, offset, radix)
            seenDigit = true
            if (digits.isNotEmpty() || value != 0) digits.append(character)
        }
        if (!seenDigit) {
            val missingAt = if (start == end) 0 else bodyStart
            val reason = Messages.text("utility.base-convert.invalid.missing", radix.toString())
            throw BaseConvertDigitException(missingAt, positionOf(text, missingAt), reason)
        }
        return BaseConvertDigits(negative && digits.isNotEmpty(), digits.toString(), radix)
    }

    fun format(value: BigInteger, radix: Int): String {
        requireRadix(radix)
        return value.toString(radix).uppercase(Locale.ROOT)
    }

    fun minimum(width: Int, signed: Boolean): BigInteger {
        requireWidth(width)
        return if (signed) BigInteger.ONE.shiftLeft(width - 1).negate() else BigInteger.ZERO
    }

    fun maximum(width: Int, signed: Boolean): BigInteger {
        requireWidth(width)
        val bits = if (signed) width - 1 else width
        return BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
    }

    fun fits(value: BigInteger, width: Int, signed: Boolean): Boolean =
        value >= minimum(width, signed) && value <= maximum(width, signed)

    fun bitPattern(value: BigInteger, width: Int): BigInteger {
        requireWidth(width)
        return value.mod(BigInteger.ONE.shiftLeft(width))
    }

    fun signedValue(value: BigInteger, width: Int): BigInteger {
        val pattern = bitPattern(value, width)
        return if (pattern.testBit(width - 1)) pattern.subtract(BigInteger.ONE.shiftLeft(width)) else pattern
    }

    fun unsignedValue(value: BigInteger, width: Int): BigInteger = bitPattern(value, width)

    fun groupedBits(value: BigInteger, width: Int): String {
        val bits = bitPattern(value, width).toString(2).padStart(width, '0')
        return bits.reversed().chunked(GROUP_SIZE).joinToString(" ").reversed()
    }

    fun hexPattern(value: BigInteger, width: Int): String {
        val digits = (width + GROUP_SIZE - 1) / GROUP_SIZE
        return bitPattern(value, width).toString(HEX_RADIX).uppercase(Locale.ROOT).padStart(digits, '0')
    }

    private fun requireRadix(radix: Int) {
        require(radix in MIN_RADIX..MAX_RADIX) { "radix must be from $MIN_RADIX to $MAX_RADIX" }
    }

    private fun requireWidth(width: Int) {
        require(width > 0) { "width must be positive" }
    }

    private fun isSeparator(character: Char): Boolean = character == '_' || character.isWhitespace()

    private fun asciiDigit(character: Char): Int = when (character) {
        in '0'..'9' -> character - '0'
        in 'a'..'z' -> character - 'a' + LETTER_DIGIT_OFFSET
        in 'A'..'Z' -> character - 'A' + LETTER_DIGIT_OFFSET
        else -> -1
    }

    private fun invalidDigit(text: String, offset: Int, radix: Int): BaseConvertDigitException {
        val reason = Messages.text("utility.base-convert.invalid.digit", display(text, offset), radix.toString())
        return BaseConvertDigitException(offset, positionOf(text, offset), reason)
    }

    private fun display(text: String, offset: Int): String {
        val codePoint = text.codePointAt(offset)
        val visible = !Character.isWhitespace(codePoint) && Character.getType(codePoint) !in HIDDEN_TYPES
        return if (visible) String(Character.toChars(codePoint)) else "U+" + codePointHex(codePoint)
    }

    private fun codePointHex(codePoint: Int): String =
        codePoint.toString(HEX_RADIX).uppercase(Locale.ROOT).padStart(GROUP_SIZE, '0')

    private fun positionOf(text: String, index: Int): TextPosition {
        val end = index.coerceIn(0, text.length)
        val line = 1 + text.take(end).count { it == '\n' }
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return TextPosition(line, end - lineStart + 1)
    }
}
