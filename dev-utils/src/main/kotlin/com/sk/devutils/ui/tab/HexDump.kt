package com.sk.devutils.ui.tab

object HexDump {
    const val DEFAULT_BYTES_PER_LINE: Int = 16
    const val MAX_BYTES: Int = 1024 * 1024

    private const val HEX_DIGITS = "0123456789abcdef"
    private const val OFFSET_DIGITS = 8
    private const val NIBBLE_BITS = 4
    private const val NIBBLE_MASK = 0xF
    private const val BYTE_MASK = 0xFF
    private const val FIRST_PRINTABLE = 0x20
    private const val LAST_PRINTABLE = 0x7E
    private const val SECTION_GAP = "  "
    private const val CHARS_PER_BYTE = 4
    private const val LINE_OVERHEAD = 16

    fun format(bytes: ByteArray, bytesPerLine: Int = DEFAULT_BYTES_PER_LINE, limit: Int = MAX_BYTES): String {
        require(bytesPerLine > 0) { "The line width must be positive" }
        require(limit >= 0) { "The limit cannot be negative" }
        val count = minOf(bytes.size, limit)
        if (count == 0) return ""
        val lines = (count + bytesPerLine - 1) / bytesPerLine
        val builder = StringBuilder(lines * (bytesPerLine * CHARS_PER_BYTE + LINE_OVERHEAD))
        var offset = 0
        while (offset < count) {
            val end = minOf(offset + bytesPerLine, count)
            if (offset > 0) builder.append('\n')
            appendLine(builder, bytes, offset, end, bytesPerLine)
            offset = end
        }
        return builder.toString()
    }

    fun isTruncated(size: Int, limit: Int = MAX_BYTES): Boolean = size > limit

    private fun appendLine(builder: StringBuilder, bytes: ByteArray, start: Int, end: Int, bytesPerLine: Int) {
        appendHex(builder, start.toLong(), OFFSET_DIGITS)
        builder.append(SECTION_GAP)
        for (slot in 0 until bytesPerLine) {
            val index = start + slot
            if (index < end) appendHex(builder, (bytes[index].toInt() and BYTE_MASK).toLong(), 2) else builder.append("  ")
            if (slot < bytesPerLine - 1) builder.append(' ')
        }
        builder.append(SECTION_GAP).append('|')
        for (index in start until end) {
            val value = bytes[index].toInt() and BYTE_MASK
            builder.append(if (value in FIRST_PRINTABLE..LAST_PRINTABLE) value.toChar() else '.')
        }
        builder.append('|')
    }

    private fun appendHex(builder: StringBuilder, value: Long, digits: Int) {
        for (position in digits - 1 downTo 0) {
            val nibble = ((value shr (position * NIBBLE_BITS)) and NIBBLE_MASK.toLong()).toInt()
            builder.append(HEX_DIGITS[nibble])
        }
    }
}
