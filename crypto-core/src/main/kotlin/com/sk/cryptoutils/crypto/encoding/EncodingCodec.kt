package com.sk.cryptoutils.crypto.encoding

import java.io.ByteArrayOutputStream
import java.util.Base64

object EncodingCodec {

    private const val HEX_LOWER = "0123456789abcdef"
    private const val HEX_UPPER = "0123456789ABCDEF"
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val BASE58_ALPHABET =
        "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private const val BASE64_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val BASE64URL_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private val base64DecodeTable = buildDecodeTable(BASE64_ALPHABET)
    private val base64UrlDecodeTable = buildDecodeTable(BASE64URL_ALPHABET)
    private val base32DecodeTable = buildDecodeTable(BASE32_ALPHABET)

    fun schemes(): List<EncodingScheme> = EncodingScheme.entries

    fun encode(bytes: ByteArray, scheme: EncodingScheme): String =
        when (scheme) {
            EncodingScheme.UTF_8 -> String(bytes, Charsets.UTF_8)
            EncodingScheme.HEX -> encodeHex(bytes)
            EncodingScheme.BASE64 -> Base64.getEncoder().encodeToString(bytes)
            EncodingScheme.BASE64_MIME -> Base64.getMimeEncoder().encodeToString(bytes)
            EncodingScheme.BASE64URL -> Base64.getUrlEncoder().encodeToString(bytes)
            EncodingScheme.BASE64URL_NO_PADDING ->
                Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            EncodingScheme.BASE32 -> encodeBase32(bytes)
            EncodingScheme.BASE58 -> encodeBase58(bytes)
            EncodingScheme.URL_PERCENT -> encodePercent(bytes)
            EncodingScheme.HTML_ENTITIES -> encodeHtmlEntities(bytes)
            EncodingScheme.UNICODE_ESCAPE -> encodeUnicodeEscape(bytes)
            EncodingScheme.QUOTED_PRINTABLE -> encodeQuotedPrintable(bytes)
            EncodingScheme.BINARY_STRING -> encodeBinaryString(bytes)
        }

    fun decode(text: String, scheme: EncodingScheme): DecodeResult =
        when (scheme) {
            EncodingScheme.UTF_8 -> DecodeResult.Success(text.toByteArray(Charsets.UTF_8))
            EncodingScheme.HEX -> decodeHex(text)
            EncodingScheme.BASE64 -> decodeBase64Family(text, base64DecodeTable)
            EncodingScheme.BASE64_MIME -> decodeBase64Family(text, base64DecodeTable)
            EncodingScheme.BASE64URL -> decodeBase64Family(text, base64UrlDecodeTable)
            EncodingScheme.BASE64URL_NO_PADDING -> decodeBase64Family(text, base64UrlDecodeTable)
            EncodingScheme.BASE32 -> decodeBase32(text)
            EncodingScheme.BASE58 -> decodeBase58(text)
            EncodingScheme.URL_PERCENT -> decodePercent(text)
            EncodingScheme.HTML_ENTITIES -> decodeHtmlEntities(text)
            EncodingScheme.UNICODE_ESCAPE -> decodeUnicodeEscape(text)
            EncodingScheme.QUOTED_PRINTABLE -> decodeQuotedPrintable(text)
            EncodingScheme.BINARY_STRING -> decodeBinaryString(text)
        }

    private fun buildDecodeTable(alphabet: String): IntArray {
        val table = IntArray(128) { -1 }
        for (index in alphabet.indices) {
            table[alphabet[index].code] = index
        }
        return table
    }

    private fun hexValue(character: Char): Int =
        when (character) {
            in '0'..'9' -> character - '0'
            in 'a'..'f' -> character - 'a' + 10
            in 'A'..'F' -> character - 'A' + 10
            else -> -1
        }

    private fun encodeHex(bytes: ByteArray): String {
        val builder = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            builder.append(HEX_LOWER[value ushr 4])
            builder.append(HEX_LOWER[value and 0x0F])
        }
        return builder.toString()
    }

    private fun decodeHex(text: String): DecodeResult {
        val output = ByteArrayOutputStream()
        var index = 0
        while (index < text.length) {
            if (text[index].isWhitespace()) {
                index++
                continue
            }
            val high = hexValue(text[index])
            if (high < 0) {
                return DecodeResult.Failure(InvalidCharacter(index, "character is not a hex digit"))
            }
            var next = index + 1
            while (next < text.length && text[next].isWhitespace()) {
                next++
            }
            if (next >= text.length) {
                return DecodeResult.Failure(InvalidCharacter(index, "hex input ends on an incomplete byte"))
            }
            val low = hexValue(text[next])
            if (low < 0) {
                return DecodeResult.Failure(InvalidCharacter(next, "character is not a hex digit"))
            }
            output.write((high shl 4) or low)
            index = next + 1
        }
        return DecodeResult.Success(output.toByteArray())
    }

    private fun decodeBase64Family(text: String, table: IntArray): DecodeResult {
        val output = ByteArrayOutputStream()
        var buffer = 0
        var bitsCollected = 0
        var paddingSeen = false
        for (index in text.indices) {
            val character = text[index]
            if (character == '=') {
                paddingSeen = true
                continue
            }
            if (character.isWhitespace()) {
                continue
            }
            if (paddingSeen) {
                return DecodeResult.Failure(InvalidCharacter(index, "data character follows padding"))
            }
            val value = if (character.code < 128) table[character.code] else -1
            if (value < 0) {
                return DecodeResult.Failure(InvalidCharacter(index, "character is not in the Base64 alphabet"))
            }
            buffer = (buffer shl 6) or value
            bitsCollected += 6
            if (bitsCollected >= 8) {
                bitsCollected -= 8
                output.write((buffer ushr bitsCollected) and 0xFF)
            }
        }
        return DecodeResult.Success(output.toByteArray())
    }

    private fun encodeBase32(bytes: ByteArray): String {
        val builder = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                builder.append(BASE32_ALPHABET[(buffer ushr bits) and 0x1F])
            }
        }
        if (bits > 0) {
            builder.append(BASE32_ALPHABET[(buffer shl (5 - bits)) and 0x1F])
        }
        while (builder.length % 8 != 0) {
            builder.append('=')
        }
        return builder.toString()
    }

    private fun decodeBase32(text: String): DecodeResult {
        val output = ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        var paddingSeen = false
        for (index in text.indices) {
            val character = text[index]
            if (character == '=') {
                paddingSeen = true
                continue
            }
            if (character.isWhitespace()) {
                continue
            }
            if (paddingSeen) {
                return DecodeResult.Failure(InvalidCharacter(index, "data character follows padding"))
            }
            val upper = character.uppercaseChar()
            val value = if (upper.code < 128) base32DecodeTable[upper.code] else -1
            if (value < 0) {
                return DecodeResult.Failure(InvalidCharacter(index, "character is not in the Base32 alphabet"))
            }
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                bits -= 8
                output.write((buffer ushr bits) and 0xFF)
            }
        }
        return DecodeResult.Success(output.toByteArray())
    }

    private fun encodeBase58(bytes: ByteArray): String {
        if (bytes.isEmpty()) {
            return ""
        }
        var leadingZeros = 0
        while (leadingZeros < bytes.size && bytes[leadingZeros].toInt() == 0) {
            leadingZeros++
        }
        var number = java.math.BigInteger(1, bytes)
        val base = java.math.BigInteger.valueOf(58)
        val builder = StringBuilder()
        while (number.signum() > 0) {
            val divmod = number.divideAndRemainder(base)
            builder.append(BASE58_ALPHABET[divmod[1].toInt()])
            number = divmod[0]
        }
        repeat(leadingZeros) {
            builder.append('1')
        }
        return builder.reverse().toString()
    }

    private fun decodeBase58(text: String): DecodeResult {
        var number = java.math.BigInteger.ZERO
        val base = java.math.BigInteger.valueOf(58)
        for (index in text.indices) {
            val position = BASE58_ALPHABET.indexOf(text[index])
            if (position < 0) {
                return DecodeResult.Failure(InvalidCharacter(index, "character is not in the Base58 alphabet"))
            }
            number = number.multiply(base).add(java.math.BigInteger.valueOf(position.toLong()))
        }
        var leadingOnes = 0
        while (leadingOnes < text.length && text[leadingOnes] == '1') {
            leadingOnes++
        }
        val payload = if (number.signum() == 0) {
            ByteArray(0)
        } else {
            val encoded = number.toByteArray()
            if (encoded.size > 1 && encoded[0].toInt() == 0) {
                encoded.copyOfRange(1, encoded.size)
            } else {
                encoded
            }
        }
        return DecodeResult.Success(ByteArray(leadingOnes) + payload)
    }

    private fun isUnreserved(value: Int): Boolean =
        value in 'A'.code..'Z'.code ||
            value in 'a'.code..'z'.code ||
            value in '0'.code..'9'.code ||
            value == '-'.code ||
            value == '_'.code ||
            value == '.'.code ||
            value == '~'.code

    private fun encodePercent(bytes: ByteArray): String {
        val builder = StringBuilder()
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            if (isUnreserved(value)) {
                builder.append(value.toChar())
            } else {
                builder.append('%')
                builder.append(HEX_UPPER[value ushr 4])
                builder.append(HEX_UPPER[value and 0x0F])
            }
        }
        return builder.toString()
    }

    private fun decodePercent(text: String): DecodeResult {
        val output = ByteArrayOutputStream()
        var index = 0
        while (index < text.length) {
            val character = text[index]
            if (character == '%') {
                if (index + 2 >= text.length) {
                    return DecodeResult.Failure(InvalidCharacter(index, "incomplete percent escape"))
                }
                val high = hexValue(text[index + 1])
                if (high < 0) {
                    return DecodeResult.Failure(InvalidCharacter(index + 1, "character is not a hex digit"))
                }
                val low = hexValue(text[index + 2])
                if (low < 0) {
                    return DecodeResult.Failure(InvalidCharacter(index + 2, "character is not a hex digit"))
                }
                output.write((high shl 4) or low)
                index += 3
            } else {
                if (character.code > 0xFF) {
                    return DecodeResult.Failure(InvalidCharacter(index, "character is outside the byte range"))
                }
                output.write(character.code)
                index++
            }
        }
        return DecodeResult.Success(output.toByteArray())
    }

    private fun encodeHtmlEntities(bytes: ByteArray): String {
        val text = String(bytes, Charsets.UTF_8)
        val builder = StringBuilder()
        for (character in text) {
            when (character) {
                '&' -> builder.append("&amp;")
                '<' -> builder.append("&lt;")
                '>' -> builder.append("&gt;")
                '"' -> builder.append("&quot;")
                '\'' -> builder.append("&#39;")
                else ->
                    if (character.code in 0x20..0x7E) {
                        builder.append(character)
                    } else {
                        builder.append("&#").append(character.code).append(';')
                    }
            }
        }
        return builder.toString()
    }

    private fun decodeHtmlEntity(body: String): Char? =
        when (body) {
            "amp" -> '&'
            "lt" -> '<'
            "gt" -> '>'
            "quot" -> '"'
            "apos" -> '\''
            else -> decodeNumericEntity(body)
        }

    private fun decodeNumericEntity(body: String): Char? {
        if (!body.startsWith("#")) {
            return null
        }
        val isHex = body.length > 1 && (body[1] == 'x' || body[1] == 'X')
        val digits = if (isHex) body.substring(2) else body.substring(1)
        if (digits.isEmpty()) {
            return null
        }
        val radix = if (isHex) 16 else 10
        val code = digits.toIntOrNull(radix) ?: return null
        if (code < 0 || code > 0xFFFF) {
            return null
        }
        return code.toChar()
    }

    private fun decodeHtmlEntities(text: String): DecodeResult {
        val builder = StringBuilder()
        var index = 0
        while (index < text.length) {
            val character = text[index]
            if (character == '&') {
                val terminator = text.indexOf(';', index + 1)
                if (terminator < 0) {
                    builder.append('&')
                    index++
                    continue
                }
                val body = text.substring(index + 1, terminator)
                val decoded = decodeHtmlEntity(body)
                if (decoded != null) {
                    builder.append(decoded)
                    index = terminator + 1
                } else if (body.startsWith("#")) {
                    return DecodeResult.Failure(InvalidCharacter(index, "invalid numeric character reference"))
                } else {
                    builder.append('&')
                    index++
                }
            } else {
                builder.append(character)
                index++
            }
        }
        return DecodeResult.Success(builder.toString().toByteArray(Charsets.UTF_8))
    }

    private fun encodeUnicodeEscape(bytes: ByteArray): String {
        val text = String(bytes, Charsets.UTF_8)
        val builder = StringBuilder()
        for (character in text) {
            when {
                character == '\\' -> builder.append("\\\\")
                character.code in 0x20..0x7E -> builder.append(character)
                else -> {
                    builder.append("\\u")
                    val code = character.code
                    builder.append(HEX_UPPER[(code ushr 12) and 0x0F])
                    builder.append(HEX_UPPER[(code ushr 8) and 0x0F])
                    builder.append(HEX_UPPER[(code ushr 4) and 0x0F])
                    builder.append(HEX_UPPER[code and 0x0F])
                }
            }
        }
        return builder.toString()
    }

    private fun decodeUnicodeEscape(text: String): DecodeResult {
        val builder = StringBuilder()
        var index = 0
        while (index < text.length) {
            val character = text[index]
            if (character != '\\') {
                builder.append(character)
                index++
                continue
            }
            if (index + 1 >= text.length) {
                return DecodeResult.Failure(InvalidCharacter(index, "escape sequence is incomplete"))
            }
            val marker = text[index + 1]
            if (marker == '\\') {
                builder.append('\\')
                index += 2
                continue
            }
            if (marker != 'u' && marker != 'U') {
                return DecodeResult.Failure(InvalidCharacter(index + 1, "unsupported escape sequence"))
            }
            if (index + 6 > text.length) {
                return DecodeResult.Failure(InvalidCharacter(index, "unicode escape is incomplete"))
            }
            var code = 0
            for (offset in 0 until 4) {
                val digit = hexValue(text[index + 2 + offset])
                if (digit < 0) {
                    return DecodeResult.Failure(InvalidCharacter(index + 2 + offset, "character is not a hex digit"))
                }
                code = (code shl 4) or digit
            }
            builder.append(code.toChar())
            index += 6
        }
        return DecodeResult.Success(builder.toString().toByteArray(Charsets.UTF_8))
    }

    private fun encodeQuotedPrintable(bytes: ByteArray): String {
        val builder = StringBuilder()
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            when {
                value == '='.code -> builder.append("=3D")
                value == ' '.code -> builder.append(' ')
                value == '\t'.code -> builder.append('\t')
                value in 0x21..0x7E -> builder.append(value.toChar())
                else -> {
                    builder.append('=')
                    builder.append(HEX_UPPER[value ushr 4])
                    builder.append(HEX_UPPER[value and 0x0F])
                }
            }
        }
        return builder.toString()
    }

    private fun decodeQuotedPrintable(text: String): DecodeResult {
        val output = ByteArrayOutputStream()
        var index = 0
        while (index < text.length) {
            val character = text[index]
            if (character == '=') {
                if (index + 1 < text.length && text[index + 1] == '\n') {
                    index += 2
                    continue
                }
                if (index + 2 < text.length && text[index + 1] == '\r' && text[index + 2] == '\n') {
                    index += 3
                    continue
                }
                if (index + 2 >= text.length) {
                    return DecodeResult.Failure(InvalidCharacter(index, "incomplete quoted-printable escape"))
                }
                val high = hexValue(text[index + 1])
                if (high < 0) {
                    return DecodeResult.Failure(InvalidCharacter(index + 1, "character is not a hex digit"))
                }
                val low = hexValue(text[index + 2])
                if (low < 0) {
                    return DecodeResult.Failure(InvalidCharacter(index + 2, "character is not a hex digit"))
                }
                output.write((high shl 4) or low)
                index += 3
            } else {
                if (character.code > 0xFF) {
                    return DecodeResult.Failure(InvalidCharacter(index, "character is outside the byte range"))
                }
                output.write(character.code)
                index++
            }
        }
        return DecodeResult.Success(output.toByteArray())
    }

    private fun encodeBinaryString(bytes: ByteArray): String {
        val builder = StringBuilder(bytes.size * 8)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            for (bitIndex in 7 downTo 0) {
                builder.append(if ((value ushr bitIndex) and 1 == 1) '1' else '0')
            }
        }
        return builder.toString()
    }

    private fun decodeBinaryString(text: String): DecodeResult {
        val output = ByteArrayOutputStream()
        var current = 0
        var count = 0
        for (index in text.indices) {
            val character = text[index]
            if (character.isWhitespace()) {
                continue
            }
            if (character != '0' && character != '1') {
                return DecodeResult.Failure(InvalidCharacter(index, "character is not a binary digit"))
            }
            current = (current shl 1) or (if (character == '1') 1 else 0)
            count++
            if (count == 8) {
                output.write(current)
                current = 0
                count = 0
            }
        }
        if (count != 0) {
            return DecodeResult.Failure(InvalidCharacter(text.length, "binary length is not a multiple of eight"))
        }
        return DecodeResult.Success(output.toByteArray())
    }
}
