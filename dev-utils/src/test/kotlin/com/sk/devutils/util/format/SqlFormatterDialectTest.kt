package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class SqlFormatterDialectTest {
    private val tool = SqlFormatterTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("dialectCases")
    fun dialectSpecificTokensSurviveFormatting(case: DialectCase) {
        val options = mapOf(SqlFormatterTool.OPTION_DIALECT to case.dialect.name)
        assertEquals(emptyList(), tool.validate(request(case.sql, options)))
        val result = run(case.sql, options)
        val output = text(result)
        assertInOrder(output, case.tokens)
        assertEquals(case.dialect.name, result.details[SqlFormatterTool.DETAIL_DIALECT])
        case.statements?.let { assertEquals(it.toString(), result.details[SqlFormatterTool.DETAIL_STATEMENTS], output) }
        assertTrue(output.lines().first().isNotBlank() && output.lines().size > 1, output)
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("keywordCaseCases")
    fun keywordCaseChangesOnlyKeywords(dialect: SqlFormatterTool.SqlDialect, keywordCase: SqlFormatterTool.KeywordCase) {
        val options = mapOf(
            SqlFormatterTool.OPTION_DIALECT to dialect.name,
            SqlFormatterTool.OPTION_KEYWORD_CASE to keywordCase.name
        )
        val result = run(KEYWORD_SQL, options)
        val output = text(result)
        assertEquals(literalsOf(KEYWORD_SQL), literalsOf(output))
        val expectedWords = wordsOf(KEYWORD_SQL).map { if (it.lowercase() in KEYWORDS) recase(it, keywordCase) else it }
        assertEquals(expectedWords, wordsOf(output), output)
        assertEquals(keywordCase.name, result.details[SqlFormatterTool.DETAIL_KEYWORD_CASE])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("indentCases")
    fun indentedLinesUseTheConfiguredUnit(case: IndentCase) {
        val options = mapOf(
            SqlFormatterTool.OPTION_INDENT_STYLE to case.style.name,
            SqlFormatterTool.OPTION_INDENT_WIDTH to case.width.toString()
        )
        val result = run(INDENT_SQL, options)
        val lines = text(result).lines()
        assertEquals(INDENT_LINES, lines.map { it.trim() })
        val unit = if (case.style == SqlFormatterTool.IndentStyle.TABS) "\t" else " ".repeat(case.width)
        val leading = lines.map { line -> line.takeWhile { it == ' ' || it == '\t' } }
        assertEquals(INDENT_DEPTHS.map { unit.repeat(it) }, leading)
        assertEquals(case.style.name, result.details[SqlFormatterTool.DETAIL_INDENT_STYLE])
        assertEquals(case.width.toString(), result.details[SqlFormatterTool.DETAIL_INDENT_WIDTH])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("statementCases")
    fun statementsKeepInputOrderAndCount(case: StatementCase) {
        val options = mapOf(SqlFormatterTool.OPTION_DIALECT to case.dialect.name)
        val result = run(case.sql, options)
        val output = text(result)
        assertInOrder(output, case.markers)
        assertEquals(case.statements.toString(), result.details[SqlFormatterTool.DETAIL_STATEMENTS], output)
        assertEquals(case.statements, output.lines().count { it.trim() == "SELECT" }, output)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unformattableCases")
    fun unformattableInputIsReportedAndKept(case: UnformattableCase) {
        val options = mapOf(SqlFormatterTool.OPTION_DIALECT to case.dialect.name)
        val original = case.sql.toByteArray()
        val request = request(case.sql, options)
        val finding = tool.validate(request).single()
        assertEquals(case.position, finding.position, case.sql)
        val notice = RemediationCatalog.noticeFor(SqlFormatterTool.ID, finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertTrue(notice.remediation.isNotBlank())
        val failure = assertFailsWith<SqlFormatterFailure> { tool.run(request) }
        assertEquals(case.position, failure.position)
        assertEquals(finding.reason, failure.reason)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
        assertContentEquals(original, request.input)
    }

    private fun request(sql: String, options: Map<String, String>) =
        UtilityRequest(sql.toByteArray(), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun run(sql: String, options: Map<String, String>): UtilityResult = tool.run(request(sql, options))

    private fun text(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    private fun assertInOrder(output: String, tokens: List<String>) {
        var from = 0
        for (token in tokens) {
            val index = output.indexOf(token, from)
            assertTrue(index >= 0, "missing or out of order '$token' in:\n$output")
            from = index + token.length
        }
    }

    private fun literalsOf(sql: String): List<String> = LITERAL.findAll(sql).map { it.value }.toList()

    private fun wordsOf(sql: String): List<String> = WORD.findAll(LITERAL.replace(sql, " ")).map { it.value }.toList()

    private fun recase(word: String, keywordCase: SqlFormatterTool.KeywordCase): String = when (keywordCase) {
        SqlFormatterTool.KeywordCase.UPPER -> word.uppercase()
        SqlFormatterTool.KeywordCase.LOWER -> word.lowercase()
        SqlFormatterTool.KeywordCase.UNCHANGED -> word
    }

    class DialectCase(
        val label: String,
        val dialect: SqlFormatterTool.SqlDialect,
        val sql: String,
        val tokens: List<String>,
        val statements: Int?
    ) {
        override fun toString(): String = "$dialect $label"
    }

    class IndentCase(val style: SqlFormatterTool.IndentStyle, val width: Int) {
        override fun toString(): String = "$style width=$width"
    }

    class StatementCase(
        val label: String,
        val dialect: SqlFormatterTool.SqlDialect,
        val sql: String,
        val markers: List<String>,
        val statements: Int
    ) {
        override fun toString(): String = "$dialect $label"
    }

    class UnformattableCase(
        val label: String,
        val dialect: SqlFormatterTool.SqlDialect,
        val sql: String,
        val position: TextPosition
    ) {
        override fun toString(): String = "$dialect $label"
    }

    companion object {
        private val LITERAL = Regex("'[^']*'|\"[^\"]*\"|--[^\\n]*|/\\*[\\s\\S]*?\\*/")
        private val WORD = Regex("[A-Za-z_][A-Za-z0-9_]*")
        private val KEYWORDS = setOf("select", "case", "when", "then", "else", "end", "as", "from", "where", "and", "like")
        private const val KEYWORD_SQL = "SeLeCt Foo, CaSe WhEn baz = 1 ThEn 'Then' ElSe 'Else' EnD AS \"Where\" " +
            "fRoM bar -- Select comment\nwHeRe baz = 1 /* FROM block */ AnD Qty LiKe 'Where%'"
        private const val INDENT_SQL = "select a, b from t where x in (select y from u)"
        private val INDENT_LINES = listOf("SELECT", "a,", "b", "FROM", "t", "WHERE", "x IN (", "SELECT", "y", "FROM", "u", ")")
        private val INDENT_DEPTHS = listOf(0, 1, 1, 0, 1, 0, 1, 2, 3, 2, 3, 1)

        @JvmStatic
        fun dialectCases(): List<DialectCase> = listOf(
            DialectCase(
                "backticks and hash comment",
                SqlFormatterTool.SqlDialect.MYSQL,
                "select `order`, `my col` from `t` # note; here\nwhere a = 1",
                listOf("`order`", "`my col`", "`t`", "# note; here", "a = 1"),
                1
            ),
            DialectCase(
                "dollar string, cast, parameters",
                SqlFormatterTool.SqlDialect.POSTGRESQL,
                "select \$\$a; b\$\$, x::int, \$1 from t where y = \$2",
                listOf("\$\$a; b\$\$", "x", "::", "\$1", "y = \$2"),
                1
            ),
            DialectCase(
                "tagged dollar function body",
                SqlFormatterTool.SqlDialect.POSTGRESQL,
                "create function f() returns int as \$body\$ select 1; \$body\$ language sql;\nselect f()",
                listOf("\$body\$ select 1; \$body\$", "f()"),
                2
            ),
            DialectCase(
                "bracket identifiers and variables",
                SqlFormatterTool.SqlDialect.TSQL,
                "select [order], @v from [my table] where id = @id",
                listOf("[order]", "@v", "[my table]", "id = @id"),
                1
            ),
            DialectCase(
                "declare and set variables",
                SqlFormatterTool.SqlDialect.TSQL,
                "declare @x int; set @x = 1; select @x",
                listOf("DECLARE @x", "@x = 1;", "@x"),
                3
            ),
            DialectCase(
                "binds in select into",
                SqlFormatterTool.SqlDialect.PLSQL,
                "select qty into :out from t where id = :id",
                listOf("qty", "INTO :out", "id = :id"),
                1
            ),
            DialectCase(
                "begin end block with binds",
                SqlFormatterTool.SqlDialect.PLSQL,
                "begin update t set qty = :v where id = :id; end;",
                listOf("BEGIN", "UPDATE", "qty = :v", "id = :id;", "END;"),
                null
            ),
            DialectCase(
                "double-quoted identifiers",
                SqlFormatterTool.SqlDialect.ANSI,
                "select \"Order\", \"select\" from \"My Table\" where \"from\" = 'x'",
                listOf("\"Order\"", "\"select\"", "\"My Table\"", "\"from\" = 'x'"),
                1
            )
        )

        @JvmStatic
        fun keywordCaseCases(): List<Array<Any>> = SqlFormatterTool.SqlDialect.entries.flatMap { dialect ->
            SqlFormatterTool.KeywordCase.entries.map { arrayOf<Any>(dialect, it) }
        }

        @JvmStatic
        fun indentCases(): List<IndentCase> = listOf(0, 2, 4, 8).map { IndentCase(SqlFormatterTool.IndentStyle.SPACES, it) } +
            listOf(0, 4, 16).map { IndentCase(SqlFormatterTool.IndentStyle.TABS, it) }

        @JvmStatic
        fun statementCases(): List<StatementCase> = listOf(
            StatementCase(
                "separators inside strings and comments",
                SqlFormatterTool.SqlDialect.ANSI,
                "select 'a;b' from t1; /* c; */ select 2 from t2; -- x; y\nselect 3 from t3;",
                listOf("'a;b'", "t1;", "/* c; */", "t2;", "-- x; y", "t3;"),
                3
            ),
            StatementCase(
                "comment line between statements",
                SqlFormatterTool.SqlDialect.ANSI,
                "select 1 from t1;\n-- between\nselect 2 from t2",
                listOf("t1;", "-- between", "t2"),
                2
            ),
            StatementCase(
                "input order is not sorted",
                SqlFormatterTool.SqlDialect.ANSI,
                "select 3 from t3; select 1 from t1; select 2 from t2",
                listOf("t3;", "t1;", "t2"),
                3
            ),
            StatementCase(
                "backtick and hash comment separators",
                SqlFormatterTool.SqlDialect.MYSQL,
                "select `a;b` from t1 # c; d\n; select \"x;y\" from t2",
                listOf("`a;b`", "t1", "# c; d", "\"x;y\"", "t2"),
                2
            ),
            StatementCase(
                "dollar string separators",
                SqlFormatterTool.SqlDialect.POSTGRESQL,
                "select \$\$;\$\$ from t1; select '\$\$' from t2; select 3 from t3",
                listOf("\$\$;\$\$", "t1;", "'\$\$'", "t2;", "t3"),
                3
            ),
            StatementCase(
                "bracket identifier separators",
                SqlFormatterTool.SqlDialect.TSQL,
                "select [a;b] from t1; /* x */ select @v from t2",
                listOf("[a;b]", "t1;", "/* x */", "@v", "t2"),
                2
            ),
            StatementCase(
                "bind statements",
                SqlFormatterTool.SqlDialect.PLSQL,
                "select :a from t1; select 'q;r' from t2",
                listOf(":a", "t1;", "'q;r'", "t2"),
                2
            )
        )

        @JvmStatic
        fun unformattableCases(): List<UnformattableCase> = listOf(
            UnformattableCase("open backtick", SqlFormatterTool.SqlDialect.MYSQL, "select `a from t", TextPosition(1, 8)),
            UnformattableCase("open dollar string", SqlFormatterTool.SqlDialect.POSTGRESQL, "select \$\$a from t", TextPosition(1, 8)),
            UnformattableCase("open double quote", SqlFormatterTool.SqlDialect.ANSI, "select \"a from t", TextPosition(1, 8)),
            UnformattableCase("open bracket", SqlFormatterTool.SqlDialect.TSQL, "select 1;\nselect [a from t", TextPosition(2, 8)),
            UnformattableCase("open string", SqlFormatterTool.SqlDialect.PLSQL, "select 1 from dual;\nselect 'x from dual", TextPosition(2, 8)),
            UnformattableCase("unclosed paren", SqlFormatterTool.SqlDialect.MYSQL, "select 1 # ok\nfrom t where (a = 1", TextPosition(2, 14)),
            UnformattableCase("open block comment", SqlFormatterTool.SqlDialect.POSTGRESQL, "select 1;\n/* never closed", TextPosition(2, 1)),
            UnformattableCase("stray close paren", SqlFormatterTool.SqlDialect.ANSI, "select a from t where b = 1)", TextPosition(1, 28))
        )
    }
}
