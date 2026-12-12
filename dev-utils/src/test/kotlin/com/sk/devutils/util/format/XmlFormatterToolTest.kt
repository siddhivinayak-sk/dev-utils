package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.CharacterCodingException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class XmlFormatterToolTest {
    private val tool = XmlFormatterTool()

    private fun request(
        input: ByteArray,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input, null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun run(xml: String, options: Map<String, String> = emptyMap()): String =
        String(tool.run(request(xml.toByteArray(), options)).output, Charsets.UTF_8)

    @Test
    fun `descriptor exposes the xml formatter options`() {
        val descriptor = tool.descriptor
        assertEquals("xml-format", descriptor.id)
        assertEquals(UtilityCategory.FORMATTING, descriptor.category)
        assertEquals(SyntaxStyle.XML, descriptor.syntaxStyle)
        assertEquals(InputKind.TEXT, descriptor.inputKind)
        assertEquals(
            listOf("mode", "indentStyle", "indentWidth", "attributePerLine", "attributeThreshold", "xpath", "namespaces", "xpathResult"),
            descriptor.options.map { it.key }
        )
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun `pretty prints with the default indent and keeps prolog markup`() {
        val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><!DOCTYPE r><!--head--><?style href=\"a\"?>" +
            "<r><a><b>text</b><![CDATA[<raw>]]></a><c/><!-- note --><?pi?></r><!--tail-->"
        val expected = listOf(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
            "<!DOCTYPE r>",
            "<!--head-->",
            "<?style href=\"a\"?>",
            "<r>",
            "  <a><b>text</b><![CDATA[<raw>]]></a>",
            "  <c/>",
            "  <!-- note -->",
            "  <?pi?>",
            "</r>",
            "<!--tail-->"
        ).joinToString("\n")
        val result = tool.run(request(xml.toByteArray()))
        assertEquals(expected, String(result.output, Charsets.UTF_8))
        assertEquals(SyntaxStyle.XML, result.outputSyntax)
        assertEquals("FORMAT", result.details[XmlFormatterTool.DETAIL_MODE])
        assertEquals("4", result.details[XmlFormatterTool.DETAIL_ELEMENT_COUNT])
    }

    @Test
    fun `indents with the configured width or with tabs`() {
        val xml = "<r><a><b/></a></r>"
        assertEquals("<r>\n    <a>\n        <b/>\n    </a>\n</r>", run(xml, mapOf(XmlFormatterTool.OPTION_INDENT_WIDTH to "4")))
        assertEquals("<r>\n\t<a>\n\t\t<b/>\n\t</a>\n</r>", run(xml, mapOf(XmlFormatterTool.OPTION_INDENT_STYLE to "TABS")))
    }

    @Test
    fun `mixed content and preserved space gain no whitespace`() {
        val xml = "<doc><p>Hello <b>big</b> <i>world</i>!</p><pre xml:space=\"preserve\"><x/>\n <y/></pre></doc>"
        val expected = "<doc>\n  <p>Hello <b>big</b> <i>world</i>!</p>\n  <pre xml:space=\"preserve\"><x/>\n <y/></pre>\n</doc>"
        assertEquals(expected, run(xml))
    }

    @Test
    fun `keeps attributes in source order including namespace declarations`() {
        val xml = "<r b=\"2\" xmlns:p=\"urn:p\" a=\"1\" p:z=\"3\"/>"
        assertEquals(xml, run(xml))
    }

    @Test
    fun `places each attribute on its own line above the threshold`() {
        val xml = "<r><e a=\"1\" b=\"2\" c=\"3\"><k/></e><f a=\"1\" b=\"2\"/></r>"
        val options = mapOf(
            XmlFormatterTool.OPTION_ATTRIBUTE_PER_LINE to "true",
            XmlFormatterTool.OPTION_ATTRIBUTE_THRESHOLD to "2"
        )
        val expected = listOf(
            "<r>",
            "  <e",
            "    a=\"1\"",
            "    b=\"2\"",
            "    c=\"3\">",
            "    <k/>",
            "  </e>",
            "  <f a=\"1\" b=\"2\"/>",
            "</r>"
        ).joinToString("\n")
        assertEquals(expected, run(xml, options))
        assertEquals("<r>\n  <e a=\"1\" b=\"2\" c=\"3\">\n    <k/>\n  </e>\n  <f a=\"1\" b=\"2\"/>\n</r>", run(xml))
    }

    @Test
    fun `minify removes only whitespace between elements`() {
        val xml = "<?xml version=\"1.0\"?>\n<a>\n  <b> x </b>\n  <c>  </c>\n  <!-- k -->\n</a>\n"
        val options = mapOf(XmlFormatterTool.OPTION_MODE to "MINIFY")
        assertEquals("<?xml version=\"1.0\"?><a><b> x </b><c>  </c><!-- k --></a>", run(xml, options))
    }

    @Test
    fun `escapes text and attribute values so they parse back identically`() {
        val xml = "<r t=\"a&quot;b&lt;c&#10;d&#9;\">x &amp; y &lt; z &gt; w&#13;</r>"
        val expected = "<r t=\"a&quot;b&lt;c&#10;d&#9;\">x &amp; y &lt; z &gt; w&#13;</r>"
        assertEquals(expected, run(xml))
    }

    @Test
    fun `formatting is idempotent and minify inverts pretty printing`() {
        val xml = "<r a=\"1\">\n<x>  <y>t</y>\n</x><z>mixed <q/> text</z><!--c--></r>"
        val pretty = tool.format(xml)
        assertEquals(pretty, tool.format(pretty))
        val minify = XmlFormatterSettings(mode = XmlFormatterMode.MINIFY)
        assertEquals(tool.format(xml, minify), tool.format(pretty, minify))
    }

    @Test
    fun `strips a byte order mark before parsing`() {
        assertEquals("<r/>", run("\uFEFF<r></r>"))
    }

    @Test
    fun `does not resolve external entities or document type definitions`() {
        val doctype = "<!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
        assertEquals("$doctype\n<r>&x;</r>", run("$doctype<r>&x;</r>"))
        val external = "<!DOCTYPE r SYSTEM \"http://example.invalid/r.dtd\">"
        assertEquals("$external\n<r/>", run("$external<r/>"))
    }

    @Test
    fun `validate reports the line and column of the first error`() {
        val findings = tool.validate(request("<r>\n  <a></b>\n</r>".toByteArray()))
        assertEquals(1, findings.size)
        val finding = findings.single()
        assertEquals(TextPosition(2, 8), finding.position)
        assertTrue(finding.reason.isNotBlank())
        assertFalse(finding.reason.startsWith("ParseError"))
        val notice = RemediationCatalog.noticeFor(XmlFormatterTool.ID, finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertTrue(notice.remediation.contains("line 2, column 8"))
        assertTrue(tool.validate(request("<r/>".toByteArray())).isEmpty())
    }

    @Test
    fun `run rejects malformed xml with a format failure`() {
        val failure = assertFailsWith<XmlFormatterParseFailure> { run("<r a=\"1\" a=\"2\"/>") }
        assertEquals(TextPosition(1, 15), failure.position)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
        val empty = assertFailsWith<XmlFormatterParseFailure> { run("") }
        assertEquals(TextPosition(1, 1), empty.position)
    }

    @Test
    fun `invalid options are reported and rejected`() {
        val options = mapOf(
            XmlFormatterTool.OPTION_MODE to "SHRINK",
            XmlFormatterTool.OPTION_INDENT_WIDTH to "99",
            XmlFormatterTool.OPTION_ATTRIBUTE_PER_LINE to "maybe"
        )
        val findings = tool.validate(request("<r/>".toByteArray(), options))
        assertEquals(
            listOf(XmlFormatterTool.OPTION_MODE, XmlFormatterTool.OPTION_INDENT_WIDTH, XmlFormatterTool.OPTION_ATTRIBUTE_PER_LINE),
            findings.map { it.optionKey }
        )
        assertFailsWith<IllegalArgumentException> { tool.run(request("<r/>".toByteArray(), options)) }
    }

    @Test
    fun `undecodable input passes validation and fails with an encoding error`() {
        val bytes = byteArrayOf(0x3C, 0x72, 0xC3.toByte(), 0x28, 0x2F, 0x3E)
        assertTrue(tool.validate(request(bytes)).isEmpty())
        assertFailsWith<CharacterCodingException> { tool.run(request(bytes)) }
    }

    @Test
    fun `honours cancellation`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<XmlFormatterCancelled> { tool.run(request("<r><a/></r>".toByteArray(), cancellation = cancelled)) }
    }
}
