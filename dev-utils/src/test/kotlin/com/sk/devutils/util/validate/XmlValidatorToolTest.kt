package com.sk.devutils.util.validate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class XmlValidatorToolTest {
    private val tool = XmlValidatorTool()

    @TempDir
    lateinit var folder: Path

    private val schema = """
        <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:t" xmlns="urn:t"
            elementFormDefault="qualified">
          <xs:element name="r">
            <xs:complexType>
              <xs:sequence>
                <xs:element name="a" type="xs:int" maxOccurs="unbounded"/>
              </xs:sequence>
            </xs:complexType>
          </xs:element>
        </xs:schema>
    """.trimIndent()

    private fun request(
        xml: String,
        options: Map<String, String> = emptyMap(),
        secondary: String? = null,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(
        xml.toByteArray(),
        secondary?.toByteArray(),
        options,
        Charsets.UTF_8,
        cancellation,
        ProgressSink.IGNORED
    )

    private fun mode(value: String) = mapOf(XmlValidatorTool.OPTION_MODE to value)

    private fun report(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    @Test
    fun `descriptor exposes the xml validator options`() {
        val descriptor = tool.descriptor
        assertEquals("xml-validate", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.DUAL_TEXT, descriptor.inputKind)
        assertEquals(listOf("mode"), descriptor.options.map { it.key })
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun `reports well-formed input with its declared namespaces`() {
        val xml = "\uFEFF<r xmlns=\"urn:a\" xmlns:p=\"urn:p\">\n  <p:c xmlns:q=\"urn:q\"/>\n</r>"
        assertTrue(tool.validate(request(xml)).isEmpty())
        val result = tool.run(request(xml))
        assertEquals(SyntaxStyle.NONE, result.outputSyntax)
        assertEquals("true", result.details[XmlValidatorTool.DETAIL_WELL_FORMED])
        assertEquals("true", result.details[XmlValidatorTool.DETAIL_VALID])
        assertEquals("0", result.details[XmlValidatorTool.DETAIL_ERROR_COUNT])
        assertEquals("3", result.details[XmlValidatorTool.DETAIL_NAMESPACE_COUNT])
        val text = report(result)
        assertTrue(text.contains("(default) = urn:a (declared on <r> at line 1"), text)
        assertTrue(text.contains("q = urn:q (declared on <p:c> at line 2"), text)
        val preview = assertIs<PreviewModel.GroupedLists>(result.preview)
        assertEquals(3, preview.groups.getValue("Namespaces").size)
    }

    @Test
    fun `not well-formed input yields a positioned finding and a parse failure`() {
        val xml = "<r>\n  <a></r>"
        val finding = tool.validate(request(xml)).single()
        assertEquals(2, finding.position?.line)
        val notice = RemediationCatalog.noticeFor(XmlValidatorTool.ID, finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        val failure = assertFailsWith<XmlValidatorParseFailure> { tool.run(request(xml)) }
        assertEquals(finding.position, failure.position)
        assertTrue(tool.validate(request("<r>", mode("bogus"))).single().allowedValues.contains("XSD"))
    }

    @Test
    fun `xsd validation lists each error with its line and column`() {
        val valid = "<r xmlns=\"urn:t\"><a>1</a><a>2</a></r>"
        assertTrue(tool.validate(request(valid, mode("XSD"), schema)).isEmpty())
        assertEquals("true", tool.run(request(valid, mode("XSD"), schema)).details[XmlValidatorTool.DETAIL_VALID])
        val invalid = "<r xmlns=\"urn:t\">\n  <a>x</a>\n  <b/>\n</r>"
        val options = mode("XSD")
        val finding = tool.validate(request(invalid, options, schema)).single()
        assertEquals(2, finding.position?.line)
        assertTrue(finding.reason.contains("line 3"), finding.reason)
        val result = tool.run(request(invalid, options, schema))
        assertEquals("false", result.details[XmlValidatorTool.DETAIL_VALID])
        assertEquals("3", result.details[XmlValidatorTool.DETAIL_ERROR_COUNT])
        assertTrue(report(result).contains("line 3, column"), report(result))
    }

    @Test
    fun `xsd mode reports a missing or invalid schema as a schema finding`() {
        val missing = tool.validate(request("<r/>", mode("XSD"))).single()
        assertEquals(XmlValidatorTool.FINDING_SCHEMA, missing.optionKey)
        val broken = tool.validate(request("<r/>", mode("XSD"), "<xs:schema")).single()
        assertEquals(XmlValidatorTool.FINDING_SCHEMA, broken.optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(request("<r/>", mode("XSD"))) }
    }

    @Test
    fun `xsd include of a local file is blocked`() {
        val included = folder.resolve("types.xsd")
        Files.writeString(
            included,
            "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\"><xs:simpleType name=\"T\">" +
                "<xs:restriction base=\"xs:string\"/></xs:simpleType></xs:schema>"
        )
        val including = "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\">" +
            "<xs:include schemaLocation=\"${included.toUri()}\"/><xs:element name=\"r\" type=\"T\"/></xs:schema>"
        val finding = tool.validate(request("<r>v</r>", mode("XSD"), including)).single()
        assertEquals(XmlValidatorTool.FINDING_SCHEMA, finding.optionKey)
        assertTrue(finding.reason.contains("types.xsd"), finding.reason)
    }

    @Test
    fun `dtd validation uses the internal subset or a supplied dtd`() {
        val internal = "<!DOCTYPE r [<!ELEMENT r (a)><!ELEMENT a (#PCDATA)>]>\n<r><a>1</a></r>"
        assertEquals("true", tool.run(request(internal, mode("DTD"))).details[XmlValidatorTool.DETAIL_VALID])
        val wrong = "<!DOCTYPE r [<!ELEMENT r (a)><!ELEMENT a (#PCDATA)>]>\n<r><b/></r>"
        val finding = tool.validate(request(wrong, mode("DTD"))).single()
        assertEquals(2, finding.position?.line)
        val dtd = "<!ELEMENT r (a)><!ELEMENT a (#PCDATA)>"
        val external = "<!DOCTYPE r SYSTEM \"http://example.invalid/r.dtd\"><r><a>1</a></r>"
        val supplied = tool.validate(request(external, mode("DTD"), dtd))
        assertTrue(supplied.isEmpty(), supplied.toString())
        val undeclared = tool.run(request("<r><a>1</a></r>", mode("DTD"), dtd))
        assertEquals("false", undeclared.details[XmlValidatorTool.DETAIL_VALID])
        assertTrue(undeclared.warnings.any { it.contains("no DOCTYPE with") }, undeclared.warnings.toString())
        val brokenDtd = "<!ELEMENT r (a)>\n<!ELEMENT a #PCDATA>"
        val broken = tool.validate(request(external, mode("DTD"), brokenDtd)).single()
        assertEquals(XmlValidatorTool.FINDING_SCHEMA, broken.optionKey, broken.toString())
        assertTrue(broken.reason.contains("supplied DTD line 2"), broken.reason)
        assertEquals(XmlValidatorTool.FINDING_SCHEMA, tool.validate(request(external, mode("DTD"), "<!ELEMENT r")).single().optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(request(external, mode("DTD"), brokenDtd)) }
        val unloaded = tool.run(request(external, mode("DTD")))
        assertEquals("false", unloaded.details[XmlValidatorTool.DETAIL_VALID])
        assertTrue(unloaded.warnings.any { it.contains("http://example.invalid/r.dtd") }, unloaded.warnings.toString())
    }

    @Test
    fun `external entities are never expanded`() {
        val secret = folder.resolve("secret.txt")
        Files.writeString(secret, "TOP-SECRET-CONTENT")
        val xml = "<!DOCTYPE r [<!ELEMENT r (#PCDATA)><!ENTITY x SYSTEM \"${secret.toUri()}\">]><r>&x;</r>"
        for (value in XmlValidatorTool.MODES.filter { it != "XSD" }) {
            val result = tool.run(request(xml, mode(value)))
            val text = report(result)
            assertFalse(text.contains("TOP-SECRET-CONTENT"), text)
            assertTrue(result.warnings.any { it.contains("\"x\"") }, result.warnings.toString())
        }
    }

    @Test
    fun `billion laughs is rejected as not well-formed`() {
        val levels = (1..9).joinToString("") { level ->
            val previous = "&l${level - 1};".repeat(10)
            "<!ENTITY l$level \"$previous\">"
        }
        val xml = "<!DOCTYPE r [<!ENTITY l0 \"ha\">$levels]><r>&l9;</r>"
        for (value in XmlValidatorTool.MODES.filter { it != "XSD" }) {
            val finding = tool.validate(request(xml, mode(value))).single()
            assertNotNull(finding.position)
            assertFailsWith<XmlValidatorParseFailure> { tool.run(request(xml, mode(value))) }
        }
    }

    @Test
    fun `cancellation stops the validation`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request("<r/>", cancellation = cancelled)) }
        val analysis = tool.analyze("<r xmlns:p=\"urn:p\"/>")
        assertEquals(listOf(XmlValidatorNamespace("p", "urn:p", "r", TextPosition(1, 21))), analysis.namespaces)
    }
}
