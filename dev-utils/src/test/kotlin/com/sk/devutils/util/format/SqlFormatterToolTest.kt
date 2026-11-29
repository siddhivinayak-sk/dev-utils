package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SqlFormatterToolTest {
    private val tool = SqlFormatterTool()

    private fun request(
        sql: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(sql.toByteArray(), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun format(sql: String, options: Map<String, String> = emptyMap()): String =
        String(tool.run(request(sql, options)).output, Charsets.UTF_8)

    @Test
    fun `descriptor exposes the sql formatter with dialect, case, and indent options`() {
        val descriptor = tool.descriptor
        assertEquals("sql-format", descriptor.id)
        assertEquals(UtilityCategory.FORMATTING, descriptor.category)
        assertEquals(InputKind.TEXT, descriptor.inputKind)
        assertEquals(SyntaxStyle.SQL, descriptor.syntaxStyle)
        assertEquals(listOf("dialect", "keywordCase", "indentStyle", "indentWidth"), descriptor.options.map { it.key })
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun `formats multiple statements in their original order with uppercase keywords`() {
        val result = tool.run(request("select a, b from t1 where x = 1; select c from t2; select d from t3"))
        val output = String(result.output, Charsets.UTF_8)
        assertEquals(SyntaxStyle.SQL, result.outputSyntax)
        assertEquals("3", result.details[SqlFormatterTool.DETAIL_STATEMENTS])
        assertTrue(output.startsWith("SELECT\n  a,\n  b\nFROM\n  t1\nWHERE\n  x = 1;\n"))
        val first = output.indexOf("t1")
        val second = output.indexOf("t2")
        val third = output.indexOf("t3")
        assertTrue(first in 0 until second && second < third)
    }

    @Test
    fun `lowercase changes keywords only and leaves literals and identifiers alone`() {
        val sql = "SELECT UserName FROM Accounts WHERE Note = 'SELECT FROM' AND Kind IN (1, 2)"
        val output = format(sql, mapOf(SqlFormatterTool.OPTION_KEYWORD_CASE to "LOWER"))
        assertTrue(output.startsWith("select\n"))
        assertTrue(output.contains("from\n"))
        assertTrue(output.contains("UserName"))
        assertTrue(output.contains("Accounts"))
        assertTrue(output.contains("'SELECT FROM'"))
        assertTrue(output.contains("and Kind in (1, 2)"))
    }

    @Test
    fun `unchanged keyword case keeps the input spelling`() {
        val output = format("Select a From t", mapOf(SqlFormatterTool.OPTION_KEYWORD_CASE to "UNCHANGED"))
        assertEquals("Select\n  a\nFrom\n  t", output)
    }

    @Test
    fun `indent uses the configured width of spaces or a tab`() {
        val spaces = format("select a from t", mapOf(SqlFormatterTool.OPTION_INDENT_WIDTH to "4"))
        assertEquals("SELECT\n    a\nFROM\n    t", spaces)
        val tabs = format("select a from t", mapOf(SqlFormatterTool.OPTION_INDENT_STYLE to "TABS"))
        assertEquals("SELECT\n\ta\nFROM\n\tt", tabs)
    }

    @Test
    fun `every dialect and keyword case formats a representative query`() {
        val sql = "select id, case when x > 1 then 'a' else 'b' end as label from items where id in (select id from other)"
        for (dialect in SqlFormatterTool.SqlDialect.entries) {
            for (keywordCase in SqlFormatterTool.KeywordCase.entries) {
                val options = mapOf(
                    SqlFormatterTool.OPTION_DIALECT to dialect.name,
                    SqlFormatterTool.OPTION_KEYWORD_CASE to keywordCase.name
                )
                assertTrue(tool.validate(request(sql, options)).isEmpty())
                val output = format(sql, options)
                val expectedSelect = if (keywordCase == SqlFormatterTool.KeywordCase.UPPER) "SELECT" else "select"
                assertTrue(output.startsWith(expectedSelect), "$dialect $keywordCase: $output")
                assertTrue(output.contains("'a'") && output.contains("items") && output.contains("other"))
            }
        }
    }

    @Test
    fun `comments and empty input are preserved without counting as statements`() {
        val result = tool.run(request("select 1; -- trailing note"))
        assertEquals("SELECT\n  1;\n-- trailing note", String(result.output, Charsets.UTF_8))
        assertEquals("1", result.details[SqlFormatterTool.DETAIL_STATEMENTS])
        val empty = tool.run(request("  "))
        assertEquals("", String(empty.output, Charsets.UTF_8))
        assertEquals("0", empty.details[SqlFormatterTool.DETAIL_STATEMENTS])
    }

    @Test
    fun `unterminated literals and unbalanced parentheses are reported with a position`() {
        val cases = mapOf(
            "select 'abc from t" to TextPosition(1, 8),
            "select a\nfrom t /* open" to TextPosition(2, 8),
            "select (a from t; select 1" to TextPosition(1, 8),
            "select a) from t" to TextPosition(1, 9),
            "select (a from t" to TextPosition(1, 8)
        )
        for ((sql, position) in cases) {
            val finding = tool.validate(request(sql)).single()
            assertEquals(position, finding.position, sql)
            assertEquals(FailureKind.FORMAT, RemediationCatalog.noticeFor(SqlFormatterTool.ID, finding).kind)
            val failure = assertFailsWith<SqlFormatterFailure> { tool.run(request(sql)) }
            assertEquals(position, failure.position)
            assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
        }
    }

    @Test
    fun `dialect specific literals are recognized`() {
        val tsql = mapOf(SqlFormatterTool.OPTION_DIALECT to "TSQL")
        assertTrue(tool.validate(request("select [order] from [my table]", tsql)).isEmpty())
        assertEquals(TextPosition(1, 8), tool.validate(request("select [order from t", tsql)).single().position)
        val postgres = mapOf(SqlFormatterTool.OPTION_DIALECT to "POSTGRESQL")
        assertTrue(tool.validate(request("select \$\$a; b\$\$ from t", postgres)).isEmpty())
        assertEquals("1", tool.run(request("select \$\$a; b\$\$ from t", postgres)).details[SqlFormatterTool.DETAIL_STATEMENTS])
    }

    @Test
    fun `invalid options are reported as findings and rejected by run`() {
        val findings = tool.validate(
            request("select 1", mapOf(SqlFormatterTool.OPTION_DIALECT to "SQLITE", SqlFormatterTool.OPTION_INDENT_WIDTH to "99"))
        )
        assertEquals(listOf("dialect", "indentWidth"), findings.map { it.optionKey })
        assertFailsWith<IllegalArgumentException> {
            tool.run(request("select 1", mapOf(SqlFormatterTool.OPTION_KEYWORD_CASE to "TITLE")))
        }
    }

    @Test
    fun `cancellation stops formatting`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<SqlFormatterCancelled> { tool.run(request("select 1", cancellation = cancelled)) }
    }

    @Test
    fun `executor reports unformattable input as a validation failure and formats valid input`() {
        UtilityExecutor().use { executor ->
            val bad = executor.run(tool, request("select 'open"))
            assertIs<UtilityOutcome.ValidationFailed>(bad)
            val good = executor.run(tool, request("select 1"))
            assertEquals("SELECT\n  1", String(assertIs<UtilityOutcome.Succeeded>(good).result.output, Charsets.UTF_8))
        }
    }
}
