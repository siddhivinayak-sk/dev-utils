package com.sk.devutils.util.format

import com.github.vertical_blank.sqlformatter.core.Token
import com.github.vertical_blank.sqlformatter.core.TokenTypes
import com.github.vertical_blank.sqlformatter.core.Tokenizer
import com.sk.cryptoutils.crypto.spi.CancellationToken

internal enum class SqlFormatterIssueKind(val reasonKey: String) {
    UNTERMINATED_STRING("unterminatedString"),
    UNTERMINATED_COMMENT("unterminatedComment"),
    UNCLOSED_PARENTHESIS("unclosedParenthesis"),
    UNEXPECTED_PARENTHESIS("unexpectedParenthesis")
}

internal data class SqlFormatterIssue(val kind: SqlFormatterIssueKind, val offset: Int)

internal data class SqlFormatterScript(
    val statements: List<String>,
    val statementCount: Int,
    val issue: SqlFormatterIssue?
)

internal class SqlFormatterScanner(
    private val tokenizer: Tokenizer,
    private val cancellation: CancellationToken
) {
    private val statements = mutableListOf<String>()
    private val current = StringBuilder()
    private val openParens = ArrayDeque<Int>()
    private var hasContent = false
    private var statementCount = 0

    fun scan(sql: String): SqlFormatterScript {
        checkCancelled()
        val tokens = tokenizer.tokenize(sql + SENTINEL_SEPARATOR + SENTINEL).toList()
        checkCancelled()
        var offset = 0
        for ((index, token) in tokens.withIndex()) {
            if (index % CANCEL_INTERVAL == 0) checkCancelled()
            val start = offset + token.whitespaceBefore.length
            offset = start + token.value.length
            val issue = if (index == tokens.lastIndex) sentinelIssue(token, start) else accept(token, start)
            if (issue != null) return SqlFormatterScript(emptyList(), 0, issue)
        }
        openParens.firstOrNull()?.let {
            return SqlFormatterScript(emptyList(), 0, SqlFormatterIssue(SqlFormatterIssueKind.UNCLOSED_PARENTHESIS, it))
        }
        flush()
        return SqlFormatterScript(statements.toList(), statementCount, null)
    }

    private fun sentinelIssue(token: Token, start: Int): SqlFormatterIssue? {
        if (token.type == TokenTypes.WORD && token.value == SENTINEL) return null
        val kind = if (token.type == TokenTypes.BLOCK_COMMENT) {
            SqlFormatterIssueKind.UNTERMINATED_COMMENT
        } else {
            SqlFormatterIssueKind.UNTERMINATED_STRING
        }
        return SqlFormatterIssue(kind, start)
    }

    private fun accept(token: Token, start: Int): SqlFormatterIssue? {
        if (token.type == TokenTypes.OPEN_PAREN && token.value == OPEN) {
            openParens.addLast(start)
        } else if (token.type == TokenTypes.CLOSE_PAREN && token.value == CLOSE) {
            if (openParens.isEmpty()) return SqlFormatterIssue(SqlFormatterIssueKind.UNEXPECTED_PARENTHESIS, start)
            openParens.removeLast()
        }
        if (current.isNotEmpty()) current.append(token.whitespaceBefore)
        current.append(token.value)
        val separator = token.type == TokenTypes.OPERATOR && token.value == SEPARATOR
        if (!separator && token.type != TokenTypes.LINE_COMMENT && token.type != TokenTypes.BLOCK_COMMENT) {
            hasContent = true
        }
        if (separator) {
            openParens.firstOrNull()?.let { return SqlFormatterIssue(SqlFormatterIssueKind.UNCLOSED_PARENTHESIS, it) }
            flush()
        }
        return null
    }

    private fun flush() {
        if (current.isEmpty()) return
        statements += current.toString()
        if (hasContent) statementCount++
        current.setLength(0)
        hasContent = false
    }

    private fun checkCancelled() {
        if (cancellation.cancelled) throw SqlFormatterCancelled()
    }

    private companion object {
        const val SENTINEL_SEPARATOR = "\n"
        const val SENTINEL = "zqsqlformatterscanend"
        const val SEPARATOR = ";"
        const val OPEN = "("
        const val CLOSE = ")"
        const val CANCEL_INTERVAL = 1024
    }
}
