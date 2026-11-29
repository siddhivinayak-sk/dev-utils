package com.sk.cryptoutils.persist.store

internal object Json {

    fun write(value: Any?): String {
        val builder = StringBuilder()
        writeValue(builder, value)
        return builder.toString()
    }

    fun parse(text: String): Any? {
        val parser = Parser(text)
        parser.skipWhitespace()
        val value = parser.readValue()
        parser.skipWhitespace()
        require(parser.atEnd()) { "Trailing content at position ${parser.position()}" }
        return value
    }

    private fun writeValue(builder: StringBuilder, value: Any?) {
        when (value) {
            null -> builder.append("null")
            is Boolean -> builder.append(value.toString())
            is Int -> builder.append(value.toString())
            is Long -> builder.append(value.toString())
            is Double -> builder.append(value.toString())
            is String -> writeString(builder, value)
            is Map<*, *> -> writeObject(builder, value)
            is List<*> -> writeArray(builder, value)
            else -> throw IllegalArgumentException("Unsupported value type ${value::class}")
        }
    }

    private fun writeObject(builder: StringBuilder, value: Map<*, *>) {
        builder.append('{')
        var first = true
        for ((key, entry) in value) {
            if (!first) builder.append(',')
            first = false
            writeString(builder, key.toString())
            builder.append(':')
            writeValue(builder, entry)
        }
        builder.append('}')
    }

    private fun writeArray(builder: StringBuilder, value: List<*>) {
        builder.append('[')
        var first = true
        for (entry in value) {
            if (!first) builder.append(',')
            first = false
            writeValue(builder, entry)
        }
        builder.append(']')
    }

    private fun writeString(builder: StringBuilder, value: String) {
        builder.append('"')
        for (character in value) {
            when (character) {
                '"' -> builder.append("\\\"")
                '\\' -> builder.append("\\\\")
                '\b' -> builder.append("\\b")
                '\u000C' -> builder.append("\\f")
                '\n' -> builder.append("\\n")
                '\r' -> builder.append("\\r")
                '\t' -> builder.append("\\t")
                else ->
                    if (character < '\u0020') {
                        builder.append("\\u")
                        builder.append(character.code.toString(16).padStart(4, '0'))
                    } else {
                        builder.append(character)
                    }
            }
        }
        builder.append('"')
    }

    private class Parser(private val text: String) {

        private var index = 0

        fun position(): Int = index

        fun atEnd(): Boolean = index >= text.length

        fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) {
                index++
            }
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (atEnd()) throw IllegalArgumentException("Unexpected end of input")
            return when (text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> readNull()
                else -> readNumber()
            }
        }

        private fun readObject(): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                index++
                return result
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                result[key] = readValue()
                skipWhitespace()
                val separator = next()
                if (separator == '}') return result
                require(separator == ',') { "Expected ',' or '}' at position $index" }
            }
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                index++
                return result
            }
            while (true) {
                result.add(readValue())
                skipWhitespace()
                val separator = next()
                if (separator == ']') return result
                require(separator == ',') { "Expected ',' or ']' at position $index" }
            }
        }

        private fun readString(): String {
            expect('"')
            val builder = StringBuilder()
            while (true) {
                val character = next()
                when (character) {
                    '"' -> return builder.toString()
                    '\\' -> builder.append(readEscape())
                    else -> builder.append(character)
                }
            }
        }

        private fun readEscape(): Char {
            val marker = next()
            return when (marker) {
                '"' -> '"'
                '\\' -> '\\'
                '/' -> '/'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> readUnicodeEscape()
                else -> throw IllegalArgumentException("Invalid escape '\\$marker' at position $index")
            }
        }

        private fun readUnicodeEscape(): Char {
            require(index + 4 <= text.length) { "Truncated unicode escape at position $index" }
            val hex = text.substring(index, index + 4)
            index += 4
            return hex.toInt(16).toChar()
        }

        private fun readBoolean(): Boolean {
            if (text.startsWith("true", index)) {
                index += 4
                return true
            }
            if (text.startsWith("false", index)) {
                index += 5
                return false
            }
            throw IllegalArgumentException("Invalid literal at position $index")
        }

        private fun readNull(): Any? {
            require(text.startsWith("null", index)) { "Invalid literal at position $index" }
            index += 4
            return null
        }

        private fun readNumber(): Any {
            val start = index
            while (index < text.length && text[index] in NUMBER_CHARACTERS) {
                index++
            }
            val literal = text.substring(start, index)
            require(literal.isNotEmpty()) { "Invalid number at position $start" }
            return if (literal.any { it == '.' || it == 'e' || it == 'E' }) {
                literal.toDouble()
            } else {
                literal.toLong()
            }
        }

        private fun peek(): Char {
            require(index < text.length) { "Unexpected end of input" }
            return text[index]
        }

        private fun next(): Char {
            require(index < text.length) { "Unexpected end of input" }
            return text[index++]
        }

        private fun expect(expected: Char) {
            val actual = next()
            require(actual == expected) { "Expected '$expected' but found '$actual' at position $index" }
        }
    }

    private const val NUMBER_CHARACTERS = "0123456789+-.eE"
}
