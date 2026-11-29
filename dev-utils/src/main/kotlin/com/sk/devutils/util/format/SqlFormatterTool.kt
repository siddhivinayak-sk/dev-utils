package com.sk.devutils.util.format

import com.github.vertical_blank.sqlformatter.core.AbstractFormatter
import com.github.vertical_blank.sqlformatter.core.FormatConfig
import com.github.vertical_blank.sqlformatter.core.Token
import com.github.vertical_blank.sqlformatter.core.TokenTypes
import com.github.vertical_blank.sqlformatter.languages.Dialect
import com.github.vertical_blank.sqlformatter.languages.MySqlFormatter
import com.github.vertical_blank.sqlformatter.languages.PlSqlFormatter
import com.github.vertical_blank.sqlformatter.languages.PostgreSqlFormatter
import com.github.vertical_blank.sqlformatter.languages.StandardSqlFormatter
import com.github.vertical_blank.sqlformatter.languages.TSqlFormatter
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.EnumSet
import java.util.Locale

class SqlFormatterTool : Utility {

    enum class SqlDialect { ANSI, MYSQL, POSTGRESQL, TSQL, PLSQL }

    enum class KeywordCase { UPPER, LOWER, UNCHANGED }

    enum class IndentStyle { SPACES, TABS }

    private data class Settings(
        val dialect: SqlDialect,
        val keywordCase: KeywordCase,
        val indentStyle: IndentStyle,
        val indentWidth: Int
    ) {
        val indentUnit: String get() = if (indentStyle == IndentStyle.TABS) TAB else SPACE.repeat(indentWidth)
    }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.sql-format.name"),
        category = UtilityCategory.FORMATTING,
        summary = Messages.text("utility.sql-format.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(
                OPTION_DIALECT,
                Messages.text("utility.sql-format.option.dialect"),
                SqlDialect.entries.map { it.name },
                SqlDialect.ANSI.name
            ),
            UtilityOption.Choice(
                OPTION_KEYWORD_CASE,
                Messages.text("utility.sql-format.option.keywordCase"),
                KeywordCase.entries.map { it.name },
                KeywordCase.UPPER.name
            ),
            UtilityOption.Choice(
                OPTION_INDENT_STYLE,
                Messages.text("utility.sql-format.option.indentStyle"),
                IndentStyle.entries.map { it.name },
                IndentStyle.SPACES.name
            ),
            UtilityOption.IntRange(
                OPTION_INDENT_WIDTH,
                Messages.text("utility.sql-format.option.indentWidth"),
                MIN_INDENT_WIDTH,
                MAX_INDENT_WIDTH,
                DEFAULT_INDENT_WIDTH,
                OptionCondition.Equals(OPTION_INDENT_STYLE, IndentStyle.SPACES.name)
            )
        ),
        syntaxStyle = SyntaxStyle.SQL,
        isSecurityTool = false,
        autoRunDefault = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        val sql = try {
            decode(request.input, request.charset)
        } catch (malformed: CharacterCodingException) {
            return emptyList()
        }
        val script = try {
            scan(sql, settings, request.cancellation)
        } catch (failure: SqlFormatterFailure) {
            return emptyList()
        }
        val issue = script.issue ?: return emptyList()
        return listOf(UtilityFinding(null, reasonOf(issue), emptyList(), positionOf(sql, issue.offset)))
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val sql = decode(request.input, request.charset)
        val script = scan(sql, settings, request.cancellation)
        script.issue?.let { throw SqlFormatterFailure(reasonOf(it), positionOf(sql, it.offset), it.offset, null) }
        val formatted = script.statements.joinToString(STATEMENT_SEPARATOR) { statement ->
            checkCancelled(request.cancellation)
            formatStatement(statement, settings)
        }
        checkCancelled(request.cancellation)
        val details = linkedMapOf(
            DETAIL_DIALECT to settings.dialect.name,
            DETAIL_KEYWORD_CASE to settings.keywordCase.name,
            DETAIL_INDENT_STYLE to settings.indentStyle.name,
            DETAIL_INDENT_WIDTH to settings.indentWidth.toString(),
            DETAIL_STATEMENTS to script.statementCount.toString(),
            DETAIL_INPUT_LENGTH to sql.length.toString(),
            DETAIL_OUTPUT_LENGTH to formatted.length.toString()
        )
        return UtilityResult(formatted.toByteArray(request.charset), SyntaxStyle.SQL, details, emptyList(), null)
    }

    override fun supportsStreaming(): Boolean = false

    private fun scan(sql: String, settings: Settings, cancellation: CancellationToken): SqlFormatterScript =
        guarded { SqlFormatterScanner(formatterFor(settings).tokenizer(), cancellation).scan(sql) }

    private fun formatStatement(statement: String, settings: Settings): String =
        guarded { formatterFor(settings).format(statement) }

    private inline fun <T> guarded(block: () -> T): T =
        try {
            block()
        } catch (failure: RuntimeException) {
            throw libraryFailure(failure)
        } catch (failure: StackOverflowError) {
            throw libraryFailure(failure)
        }

    private fun libraryFailure(cause: Throwable): SqlFormatterFailure =
        SqlFormatterFailure(Messages.text("utility.sql-format.reason.library"), null, 0, cause)

    private fun formatterFor(settings: Settings): AbstractFormatter {
        val config = FormatConfig.builder()
            .indent(settings.indentUnit)
            .uppercase(settings.keywordCase == KeywordCase.UPPER)
            .build()
        if (settings.keywordCase != KeywordCase.LOWER) return libraryDialect(settings.dialect).func.apply(config)
        return lowercaseFormatter(settings.dialect, config)
    }

    private fun lowercaseFormatter(dialect: SqlDialect, config: FormatConfig): AbstractFormatter = when (dialect) {
        SqlDialect.ANSI -> object : StandardSqlFormatter(config) {
            override fun tokenOverride(token: Token): Token = lowercaseKeyword(super.tokenOverride(token))
        }
        SqlDialect.MYSQL -> object : MySqlFormatter(config) {
            override fun tokenOverride(token: Token): Token = lowercaseKeyword(super.tokenOverride(token))
        }
        SqlDialect.POSTGRESQL -> object : PostgreSqlFormatter(config) {
            override fun tokenOverride(token: Token): Token = lowercaseKeyword(super.tokenOverride(token))
        }
        SqlDialect.TSQL -> object : TSqlFormatter(config) {
            override fun tokenOverride(token: Token): Token = lowercaseKeyword(super.tokenOverride(token))
        }
        SqlDialect.PLSQL -> object : PlSqlFormatter(config) {
            override fun tokenOverride(token: Token): Token = lowercaseKeyword(super.tokenOverride(token))
        }
    }

    private fun libraryDialect(dialect: SqlDialect): Dialect = when (dialect) {
        SqlDialect.ANSI -> Dialect.StandardSql
        SqlDialect.MYSQL -> Dialect.MySql
        SqlDialect.POSTGRESQL -> Dialect.PostgreSql
        SqlDialect.TSQL -> Dialect.TSql
        SqlDialect.PLSQL -> Dialect.PlSql
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option -> options[option.key]?.let { checkOption(option, it) } }

    private fun checkOption(option: UtilityOption, value: String): UtilityFinding? = when (option) {
        is UtilityOption.Choice ->
            if (value in option.values) null else UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
        is UtilityOption.IntRange -> widthFinding(option, value)
        else -> null
    }

    private fun widthFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
        val number = value.trim().toIntOrNull()
        if (number != null && number in option.min..option.max) return null
        val min = option.min.toString()
        val max = option.max.toString()
        val allowed = listOf(Messages.text("option.allowed.range", min, max))
        return UtilityFinding(option.key, Messages.text("option.invalid.integer", min, max), allowed, null)
    }

    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        dialect = SqlDialect.valueOf(options[OPTION_DIALECT] ?: SqlDialect.ANSI.name),
        keywordCase = KeywordCase.valueOf(options[OPTION_KEYWORD_CASE] ?: KeywordCase.UPPER.name),
        indentStyle = IndentStyle.valueOf(options[OPTION_INDENT_STYLE] ?: IndentStyle.SPACES.name),
        indentWidth = options[OPTION_INDENT_WIDTH]?.trim()?.toInt() ?: DEFAULT_INDENT_WIDTH
    )

    private fun reasonOf(issue: SqlFormatterIssue): String =
        Messages.text("utility.sql-format.reason.${issue.kind.reasonKey}")

    private fun decode(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()

    private fun positionOf(text: String, index: Int): TextPosition {
        val end = index.coerceIn(0, text.length)
        val line = 1 + text.take(end).count { it == '\n' }
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return TextPosition(line, end - lineStart + 1)
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw SqlFormatterCancelled()
    }

    companion object {
        const val ID = "sql-format"
        const val OPTION_DIALECT = "dialect"
        const val OPTION_KEYWORD_CASE = "keywordCase"
        const val OPTION_INDENT_STYLE = "indentStyle"
        const val OPTION_INDENT_WIDTH = "indentWidth"
        const val DETAIL_DIALECT = "dialect"
        const val DETAIL_KEYWORD_CASE = "keywordCase"
        const val DETAIL_INDENT_STYLE = "indentStyle"
        const val DETAIL_INDENT_WIDTH = "indentWidth"
        const val DETAIL_STATEMENTS = "statements"
        const val DETAIL_INPUT_LENGTH = "inputLength"
        const val DETAIL_OUTPUT_LENGTH = "outputLength"
        const val MIN_INDENT_WIDTH = 0
        const val MAX_INDENT_WIDTH = 16
        const val DEFAULT_INDENT_WIDTH = 2
        private const val STATEMENT_SEPARATOR = "\n"
        private const val TAB = "\t"
        private const val SPACE = " "
        private val KEYWORD_TYPES: Set<TokenTypes> = EnumSet.of(
            TokenTypes.RESERVED,
            TokenTypes.RESERVED_TOP_LEVEL,
            TokenTypes.RESERVED_TOP_LEVEL_NO_INDENT,
            TokenTypes.RESERVED_NEWLINE,
            TokenTypes.OPEN_PAREN,
            TokenTypes.CLOSE_PAREN
        )

        private fun lowercaseKeyword(token: Token): Token {
            if (token.type !in KEYWORD_TYPES) return token
            return Token(token.type, token.value.lowercase(Locale.ROOT), token.regex, token.whitespaceBefore, token.key)
        }
    }
}
