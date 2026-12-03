package com.sk.devutils.util.text

import kotlin.math.abs

enum class TextActionGroup(val displayName: String) {
    CASE("Case"),
    LINES("Lines"),
    BLANK_AND_WHITESPACE("Blank and Whitespace"),
    SORT_AND_ORDER("Sort and Order"),
    ENCODE_AND_CONVERT("Encode and Convert"),
    SEARCH_AND_REPLACE("Search and Replace"),
    SELECTION_AND_EXTRACTION("Selection and Extraction"),
    COMMENT_AND_INDENT("Comment and Indent"),
    STATISTICS("Statistics")
}

data class TextActionResult(val output: String, val changedLines: Int, val changedChars: Int) {
    init {
        require(changedLines >= 0) { "The changed line count cannot be negative" }
        require(changedChars >= 0) { "The changed character count cannot be negative" }
    }

    companion object {
        fun unchanged(text: String): TextActionResult = TextActionResult(text, 0, 0)

        fun between(before: CharSequence, after: String): TextActionResult {
            val beforeLines = before.toString().split('\n')
            val afterLines = after.split('\n')
            val common = minOf(beforeLines.size, afterLines.size)
            var lines = abs(beforeLines.size - afterLines.size)
            var chars = 0
            for (index in 0 until common) {
                if (beforeLines[index] != afterLines[index]) {
                    lines++
                    chars += differingChars(beforeLines[index], afterLines[index])
                }
            }
            val longer = if (beforeLines.size > afterLines.size) beforeLines else afterLines
            for (index in common until longer.size) {
                chars += longer[index].length + 1
            }
            return TextActionResult(after, lines, chars)
        }

        private fun differingChars(a: String, b: String): Int {
            val shared = minOf(a.length, b.length)
            var differing = abs(a.length - b.length)
            for (index in 0 until shared) {
                if (a[index] != b[index]) differing++
            }
            return differing
        }
    }
}

interface TextAction {
    val id: TextActionId
    val group: TextActionGroup
    val name: String
    val description: String
    val keywords: List<String> get() = emptyList()
    val shortcut: String? get() = null
    val removesContent: Boolean get() = false
    val changesLineEndings: Boolean get() = false

    fun apply(input: CharSequence, selection: IntRange?, params: Map<String, String>): TextActionResult
}
