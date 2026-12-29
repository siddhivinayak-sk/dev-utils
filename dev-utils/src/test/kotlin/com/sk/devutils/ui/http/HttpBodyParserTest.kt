package com.sk.devutils.ui.http

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument
import org.fife.ui.rsyntaxtextarea.SyntaxConstants
import org.fife.ui.rsyntaxtextarea.parser.ParserNotice

class HttpBodyParserTest {
    @Test
    fun `JSON diagnostics detect malformed and trailing input with a location`() {
        val parser = HttpBodyParser().apply { contentType = "application/problem+json; charset=utf-8" }
        assertNull(parser.diagnostic("""{"a": [1, true]}"""))
        val issue = assertNotNull(parser.diagnostic("{\n\"a\": }\n"))
        assertEquals(2, issue.line)
        assertNotNull(parser.diagnostic("{} {}"))
        assertNotNull(parser.diagnostic(""))
    }

    @Test
    fun `XML diagnostics use the existing validator and other media types stay unchanged`() {
        val parser = HttpBodyParser().apply { contentType = "text/xml" }
        assertNull(parser.diagnostic("<root><value/></root>"))
        assertEquals(2, assertNotNull(parser.diagnostic("<root>\n</wrong>")).line)
        parser.contentType = "text/plain"
        assertNull(parser.diagnostic("{not JSON"))
    }

    @Test
    fun `parser adds a warning at the invalid content without changing it`() {
        val text = "{\n\"a\": }\n"
        val document = RSyntaxDocument(SyntaxConstants.SYNTAX_STYLE_JSON)
        document.insertString(0, text, null)
        val parser = HttpBodyParser().apply { contentType = "application/json" }
        val notice = parser.parse(document, SyntaxConstants.SYNTAX_STYLE_JSON).notices.single()
        assertEquals(ParserNotice.Level.WARNING, notice.level)
        assertEquals(1, notice.line)
        assertEquals(text, document.getText(0, document.length))
    }
}
