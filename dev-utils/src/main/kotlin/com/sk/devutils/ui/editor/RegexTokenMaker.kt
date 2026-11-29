package com.sk.devutils.ui.editor

import org.fife.ui.rsyntaxtextarea.Token
import org.fife.ui.rsyntaxtextarea.TokenMakerBase
import javax.swing.text.Segment

class RegexTokenMaker : TokenMakerBase() {

    override fun getTokenList(text: Segment, initialTokenType: Int, startOffset: Int): Token {
        resetTokenList()
        val array = text.array
        val first = text.offset
        val end = text.offset + text.count
        var index = first
        while (index < end) {
            val current = array[index]
            val tokenEnd = when (current) {
                '\\' -> minOf(index + 1, end - 1)
                '[' -> classEnd(array, index, end)
                '{' -> quantifierEnd(array, index, end)
                else -> runEnd(array, index, end, tokenType(current))
            }
            addToken(array, index, tokenEnd, tokenType(current), startOffset + index - first)
            index = tokenEnd + 1
        }
        addNullToken()
        return firstToken
    }

    private fun runEnd(array: CharArray, start: Int, end: Int, type: Int): Int {
        if (type != Token.IDENTIFIER && type != Token.WHITESPACE) return start
        var index = start
        while (index + 1 < end && tokenType(array[index + 1]) == type) index++
        return index
    }

    override fun getMarkOccurrencesOfTokenType(type: Int): Boolean = false

    private fun tokenType(current: Char): Int = when (current) {
        '\\' -> Token.LITERAL_CHAR
        '[' -> Token.REGEX
        '{', '*', '+', '?' -> Token.OPERATOR
        '(', ')' -> Token.SEPARATOR
        '|', '^', '$', '.' -> Token.RESERVED_WORD
        ' ', '\t' -> Token.WHITESPACE
        else -> Token.IDENTIFIER
    }

    private fun classEnd(array: CharArray, start: Int, end: Int): Int {
        var index = start + 1
        if (index < end && array[index] == '^') index++
        if (index < end && array[index] == ']') index++
        while (index < end) {
            when (array[index]) {
                '\\' -> index++
                ']' -> return index
            }
            index++
        }
        return end - 1
    }

    private fun quantifierEnd(array: CharArray, start: Int, end: Int): Int {
        var index = start + 1
        while (index < end && (array[index].isDigit() || array[index] == ',')) index++
        return if (index < end && array[index] == '}' && index > start + 1) index else start
    }
}
