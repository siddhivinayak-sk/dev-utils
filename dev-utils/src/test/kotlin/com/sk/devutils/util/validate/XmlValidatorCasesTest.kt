package com.sk.devutils.util.validate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class XmlValidatorCasesTest {
    private val tool = XmlValidatorTool()

    @TempDir
    lateinit var folder: Path

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedCases")
    fun malformedInputIsReportedAtItsLineAndColumn(case: MalformedCase) {
        val finding = tool.validate(request(case.xml, case.mode, case.grammar)).single()
        assertNull(finding.optionKey)
        assertEquals(case.position, finding.position)
        assertTrue(finding.reason.contains(case.fragment), finding.reason)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.noticeFor(XmlValidatorTool.ID, finding).kind)
        val failure = assertFailsWith<XmlValidatorParseFailure> { tool.run(request(case.xml, case.mode, case.grammar)) }
        assertEquals(case.position, failure.position)
        assertEquals(finding.reason, failure.reason)
        assertFalse(tool.analyze(case.xml, case.mode, case.grammar).wellFormed)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("wellFormedCases")
    fun wellFormedInputIsAccepted(case: WellFormedCase) {
        val request = request(case.xml, XmlValidatorMode.WELL_FORMED)
        assertTrue(tool.validate(request).isEmpty())
        val result = tool.run(request)
        assertEquals("true", result.details[XmlValidatorTool.DETAIL_WELL_FORMED])
        assertEquals("true", result.details[XmlValidatorTool.DETAIL_VALID])
        assertEquals("0", result.details[XmlValidatorTool.DETAIL_ERROR_COUNT])
        assertEquals(case.elements.toString(), result.details[XmlValidatorTool.DETAIL_ELEMENT_COUNT])
        assertTrue(report(result).contains("The document is well-formed."), report(result))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("namespaceCases")
    fun declaredNamespacesAreReportedWithElementAndPosition(case: NamespaceCase) {
        assertEquals(case.expected, tool.analyze(case.xml).namespaces)
        val result = tool.run(request(case.xml, XmlValidatorMode.WELL_FORMED))
        assertEquals(case.expected.size.toString(), result.details[XmlValidatorTool.DETAIL_NAMESPACE_COUNT])
        val text = report(result)
        if (case.expected.isEmpty()) assertTrue(text.contains("No namespaces are declared."), text)
        case.expected.forEach { assertTrue(text.contains(namespaceLine(it)), text) }
        val preview = assertIs<PreviewModel.GroupedLists>(result.preview)
        assertEquals(case.expected.map(::namespaceLine), preview.groups.getValue("Namespaces"))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("xsdCases")
    fun xsdErrorsAreListedWithLineAndColumn(case: ValidityCase) {
        val viaSecondary = assertValidity(case, XmlValidatorMode.XSD, ORDER_SCHEMA, null)
        val withLegacyOption = assertValidity(case, XmlValidatorMode.XSD, ORDER_SCHEMA, "<broken")
        assertEquals(viaSecondary, withLegacyOption)
        val result = tool.run(request(case.xml, XmlValidatorMode.XSD, ORDER_SCHEMA))
        assertTrue(result.warnings.contains(Messages.text("utility.xml-validate.note.xsdLimit")), result.warnings.toString())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("dtdCases")
    fun dtdErrorsAreListedWithLineAndColumn(case: ValidityCase) {
        val viaSecondary = assertValidity(case, XmlValidatorMode.DTD, case.grammar, null)
        if (case.grammar == null) return
        val withLegacyOption = assertValidity(case, XmlValidatorMode.DTD, case.grammar, "<!ELEMENT")
        assertEquals(viaSecondary, withLegacyOption)
        val result = tool.run(request(case.xml, XmlValidatorMode.DTD, case.grammar))
        assertFalse(result.warnings.contains(GRAMMAR_UNUSED), result.warnings.toString())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("brokenSchemaCases")
    fun brokenSchemaOrDtdIsReportedAsASchemaFinding(case: BrokenGrammarCase) {
        val viaSecondary = tool.validate(request(case.xml, case.mode, case.grammar)).single()
        assertEquals(XmlValidatorTool.FINDING_SCHEMA, viaSecondary.optionKey)
        assertNull(viaSecondary.position)
        assertTrue(viaSecondary.reason.contains(case.expected), viaSecondary.reason)
        assertEquals(FailureKind.VALIDATION, RemediationCatalog.noticeFor(XmlValidatorTool.ID, viaSecondary).kind)
        val failure = assertFailsWith<IllegalArgumentException> { tool.run(request(case.xml, case.mode, case.grammar)) }
        assertEquals(viaSecondary.reason, failure.message)
    }

    @Test
    fun `the schema comes from the secondary input only`() {
        val schema = "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\"><xs:element name=\"r\" type=\"xs:int\"/></xs:schema>"
        assertTrue(tool.validate(request("<r>1</r>", XmlValidatorMode.XSD, schema, "<broken")).isEmpty())
        val result = tool.run(request("<r>\n x</r>", XmlValidatorMode.XSD, schema))
        assertEquals("2", result.details[XmlValidatorTool.DETAIL_ERROR_COUNT])
        assertEquals(listOf(TextPosition(2, 7), TextPosition(2, 7)), positionsIn(report(result)))
        val ignored = tool.validate(request("<r>1</r>", XmlValidatorMode.XSD, "  ", schema)).single()
        assertEquals(XmlValidatorTool.FINDING_SCHEMA, ignored.optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(request("<r>1</r>", XmlValidatorMode.XSD, "  ", schema)) }
    }

    @Test
    fun `xsd include of a local file is blocked with a note`() {
        val included = folder.resolve("types.xsd")
        Files.writeString(included, "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\"/>")
        val uri = included.toUri().toString()
        val schema = "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\">\n" +
            "<xs:include schemaLocation=\"$uri\"/><xs:element name=\"r\" type=\"xs:string\"/></xs:schema>"
        val finding = tool.validate(request("<r>v</r>", XmlValidatorMode.XSD, schema)).single()
        assertEquals(XmlValidatorTool.FINDING_SCHEMA, finding.optionKey)
        assertTrue(finding.reason.contains("line 2, column ${uri.length + 32}:"), finding.reason)
        assertTrue(finding.reason.contains("types.xsd\" was not loaded because external schema access is blocked"), finding.reason)
        val failure = assertFailsWith<IllegalArgumentException> { tool.run(request("<r>v</r>", XmlValidatorMode.XSD, schema)) }
        assertEquals(finding.reason, failure.message)
    }

    @Test
    fun `supplied dtd without a doctype system id produces the note`() {
        val xml = "<r>\n  <a id=\"1\">x</a>\n  <b/>\n</r>"
        val finding = tool.validate(request(xml, XmlValidatorMode.DTD, SUPPLIED_DTD)).single()
        assertEquals(TextPosition(1, 3), finding.position)
        assertTrue(finding.reason.contains("no grammar found"), finding.reason)
        val unused = tool.run(request(xml, XmlValidatorMode.DTD, SUPPLIED_DTD))
        assertEquals("false", unused.details[XmlValidatorTool.DETAIL_VALID])
        assertTrue(unused.warnings.contains(GRAMMAR_UNUSED), unused.warnings.toString())
        assertTrue(report(unused).contains(GRAMMAR_UNUSED), report(unused))
        val internalOnly = tool.run(request("<!DOCTYPE r [<!ELEMENT r EMPTY>]>\n<r/>", XmlValidatorMode.DTD, SUPPLIED_DTD))
        assertEquals("true", internalOnly.details[XmlValidatorTool.DETAIL_VALID])
        assertTrue(internalOnly.warnings.contains(GRAMMAR_UNUSED), internalOnly.warnings.toString())
        val noGrammar = tool.run(request("<!DOCTYPE r [<!ELEMENT r EMPTY>]>\n<r/>", XmlValidatorMode.DTD))
        assertFalse(noGrammar.warnings.contains(GRAMMAR_UNUSED), noGrammar.warnings.toString())
    }

    private fun assertValidity(case: ValidityCase, mode: XmlValidatorMode, secondary: String?, option: String?): Any {
        val request = request(case.xml, mode, secondary, option)
        val findings = tool.validate(request)
        val result = tool.run(request(case.xml, mode, secondary, option))
        assertEquals("true", result.details[XmlValidatorTool.DETAIL_WELL_FORMED])
        assertEquals(case.positions.isEmpty().toString(), result.details[XmlValidatorTool.DETAIL_VALID])
        assertEquals(case.positions.size.toString(), result.details[XmlValidatorTool.DETAIL_ERROR_COUNT])
        assertEquals(case.positions, positionsIn(report(result)))
        val preview = assertIs<PreviewModel.GroupedLists>(result.preview)
        assertEquals(case.positions.size, preview.groups.getValue("Errors").size)
        if (case.positions.isEmpty()) {
            assertTrue(findings.isEmpty(), findings.toString())
            return findings
        }
        val finding = findings.single()
        assertNull(finding.optionKey)
        assertEquals(case.positions.first(), finding.position)
        assertTrue(finding.reason.contains("Errors: ${case.positions.size}."), finding.reason)
        assertTrue(finding.reason.contains(case.fragment), finding.reason)
        assertEquals(case.positions, positionsIn(finding.reason))
        val first = case.positions.first()
        val notice = RemediationCatalog.noticeFor(XmlValidatorTool.ID, finding)
        assertTrue(notice.remediation.contains("line ${first.line}, column ${first.column}"), notice.remediation)
        return findings
    }

    private fun request(
        xml: String,
        mode: XmlValidatorMode,
        secondary: String? = null,
        option: String? = null
    ): UtilityRequest {
        val options = mutableMapOf(XmlValidatorTool.OPTION_MODE to mode.name)
        if (option != null) options[LEGACY_SCHEMA] = option
        return UtilityRequest(
            xml.toByteArray(),
            secondary?.toByteArray(),
            options,
            Charsets.UTF_8,
            CancellationToken.NEVER,
            ProgressSink.IGNORED
        )
    }

    private fun report(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    private fun positionsIn(text: String): List<TextPosition> =
        ISSUE_POSITION.findAll(text).map { TextPosition(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.toList()

    private fun namespaceLine(namespace: XmlValidatorNamespace): String {
        val prefix = namespace.prefix.ifEmpty { "(default)" }
        val uri = namespace.uri.ifEmpty { "(no namespace)" }
        val position = namespace.position ?: return "$prefix = $uri (declared on <${namespace.element}>)"
        return "$prefix = $uri (declared on <${namespace.element}> at line ${position.line}, column ${position.column})"
    }

    data class MalformedCase(
        val label: String,
        val xml: String,
        val position: TextPosition,
        val fragment: String,
        val mode: XmlValidatorMode = XmlValidatorMode.WELL_FORMED,
        val grammar: String? = null
    ) {
        override fun toString(): String = label
    }

    data class WellFormedCase(val label: String, val xml: String, val elements: Int) {
        override fun toString(): String = label
    }

    data class NamespaceCase(val label: String, val xml: String, val expected: List<XmlValidatorNamespace>) {
        override fun toString(): String = label
    }

    data class ValidityCase(
        val label: String,
        val xml: String,
        val positions: List<TextPosition>,
        val fragment: String = "",
        val grammar: String? = null
    ) {
        override fun toString(): String = label
    }

    data class BrokenGrammarCase(val label: String, val mode: XmlValidatorMode, val xml: String, val grammar: String, val expected: String) {
        override fun toString(): String = label
    }

    companion object {
        private val ISSUE_POSITION = Regex("line (\\d+), column (\\d+):")
        private val GRAMMAR_UNUSED = Messages.text("utility.xml-validate.note.grammarUnused")

        private const val LEGACY_SCHEMA = "schema"
        private const val ORDER_SCHEMA =
            "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\" targetNamespace=\"urn:t\" xmlns=\"urn:t\" " +
                "elementFormDefault=\"qualified\"><xs:element name=\"order\"><xs:complexType><xs:sequence>" +
                "<xs:element name=\"id\" type=\"xs:int\"/><xs:element name=\"status\"><xs:simpleType>" +
                "<xs:restriction base=\"xs:string\"><xs:enumeration value=\"open\"/><xs:enumeration value=\"closed\"/>" +
                "</xs:restriction></xs:simpleType></xs:element><xs:element name=\"note\" type=\"xs:string\" minOccurs=\"0\"/>" +
                "</xs:sequence><xs:attribute name=\"ref\" type=\"xs:int\" use=\"required\"/></xs:complexType></xs:element>" +
                "</xs:schema>"

        private const val INTERNAL_SUBSET =
            "<!DOCTYPE r [\n<!ELEMENT r (a, b)>\n<!ELEMENT a (#PCDATA)>\n<!ELEMENT b EMPTY>\n" +
                "<!ATTLIST a id CDATA #REQUIRED>\n]>\n"

        private const val SUPPLIED_DTD =
            "<!ELEMENT r (a, b)>\n<!ELEMENT a (#PCDATA)>\n<!ELEMENT b EMPTY>\n<!ATTLIST a id CDATA #REQUIRED>"

        private const val SYSTEM_DOCTYPE = "<!DOCTYPE r SYSTEM \"r.dtd\">\n"

        private fun at(line: Int, column: Int) = TextPosition(line, column)

        private fun ns(prefix: String, uri: String, element: String, line: Int, column: Int) =
            XmlValidatorNamespace(prefix, uri, element, TextPosition(line, column))

        @JvmStatic
        fun malformedCases(): List<MalformedCase> = listOf(
            MalformedCase("mismatched tags", "<r>\n  <a></b>\n</r>", at(2, 8), "matching end-tag \"</a>\""),
            MalformedCase("unclosed tag", "<r>\n  <a>\n</r>", at(3, 3), "matching end-tag \"</a>\""),
            MalformedCase("unclosed at end of input", "<r>\n  <a>text</a>", at(2, 14), "start and end within the same entity"),
            MalformedCase("duplicate attribute", "<r>\n <a x=\"1\" x=\"2\"/></r>", at(2, 18), "Attribute \"x\" was already specified"),
            MalformedCase("unquoted attribute", "<r>\n<a x=1/></r>", at(2, 6), "Open quote is expected for attribute \"x\""),
            MalformedCase("less-than in attribute value", "<r>\n  <a x=\"a<b\"/></r>", at(2, 10), "must not contain the '<' character"),
            MalformedCase("undeclared entity", "<r>\n  &foo;</r>", at(2, 8), "The entity \"foo\" was referenced, but not declared"),
            MalformedCase("content after root", "<r/>\ntext", at(2, 1), "Content is not allowed in trailing section"),
            MalformedCase("two roots", "<r/>\n<s/>", at(2, 2), "following the root element must be well-formed"),
            MalformedCase("illegal character", "<r>\n ab\u0001</r>", at(2, 4), "An invalid XML character (Unicode: 0x1)"),
            MalformedCase("undeclared element prefix", "<r>\n  <p:a/></r>", at(2, 9), "The prefix \"p\" for element \"p:a\" is not bound"),
            MalformedCase("undeclared attribute prefix", "<r>\n  <a p:x=\"1\"/></r>", at(2, 15), "The prefix \"p\" for attribute \"p:x\""),
            MalformedCase("declaration not first", "\n<?xml version=\"1.0\"?><r/>", at(2, 6), "\"[xX][mM][lL]\" is not allowed"),
            MalformedCase("byte order mark before mismatch", "\uFEFF<a></b>", at(1, 6), "matching end-tag \"</a>\""),
            MalformedCase("empty input", "", at(1, 1), "Premature end of file"),
            MalformedCase(
                "xsd mode mismatched root end tag",
                "<order xmlns=\"urn:t\" ref=\"1\">\n  <id>1</id>\n</ordr>",
                at(3, 3),
                "matching end-tag \"</order>\"",
                XmlValidatorMode.XSD,
                ORDER_SCHEMA
            ),
            MalformedCase(
                "dtd mode mismatched end tag",
                INTERNAL_SUBSET + "<r>\n  <a id=\"1\">x</b>\n</r>",
                at(8, 16),
                "matching end-tag \"</a>\"",
                XmlValidatorMode.DTD
            )
        )

        @JvmStatic
        fun wellFormedCases(): List<WellFormedCase> = listOf(
            WellFormedCase("byte order mark", "\uFEFF<r/>", 1),
            WellFormedCase("byte order mark and declaration", "\uFEFF<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<r/>", 1),
            WellFormedCase("standalone declaration", "<?xml version=\"1.0\" standalone=\"yes\"?><r><a/></r>", 2),
            WellFormedCase("comments around root", "<!-- head -->\n<r><!-- inner --></r>\n<!-- tail -->", 1),
            WellFormedCase("processing instructions", "<?xml-stylesheet href=\"s.xsl\"?><r><?app data?></r><?end?>", 1),
            WellFormedCase("cdata with markup characters", "<r><![CDATA[<x a=\"1\">&amp;</x> ]]]]></r>", 1),
            WellFormedCase(
                "declaration comments pis and cdata",
                "<?xml version=\"1.0\"?>\n<!-- c --><?pi data?><r><![CDATA[<x>&]]><!--x--><?q?></r><!-- t -->",
                1
            ),
            WellFormedCase("predefined and character references", "<r a=\"&lt;&#x41;\">&amp;&#65;&quot;</r>", 1),
            WellFormedCase("nested elements", "<r>\n  <a><b/></a>\n  <a/>\n</r>", 4),
            WellFormedCase("internal subset without validation", "<!DOCTYPE r [<!ELEMENT r ANY>]><r><x/></r>", 2)
        )

        @JvmStatic
        fun namespaceCases(): List<NamespaceCase> = listOf(
            NamespaceCase("no namespaces", "<r><s/></r>", emptyList()),
            NamespaceCase("default namespace", "<r xmlns=\"urn:x\"/>", listOf(ns("", "urn:x", "r", 1, 19))),
            NamespaceCase(
                "several prefixes on a multi-line tag",
                "<r xmlns=\"urn:d\" xmlns:a=\"urn:a\"\n   xmlns:b=\"urn:b\">\n  <a:c/>\n</r>",
                listOf(ns("", "urn:d", "r", 2, 20), ns("a", "urn:a", "r", 2, 20), ns("b", "urn:b", "r", 2, 20))
            ),
            NamespaceCase(
                "redeclaration in a nested element",
                "<p:r xmlns:p=\"urn:1\">\n  <p:s xmlns:p=\"urn:2\"/>\n</p:r>",
                listOf(ns("p", "urn:1", "p:r", 1, 22), ns("p", "urn:2", "p:s", 2, 25))
            ),
            NamespaceCase(
                "same prefix bound at three depths",
                "<a:r xmlns:a=\"urn:1\"><a:s><a:t xmlns:a=\"urn:2\"><a:u xmlns:a=\"urn:3\"/></a:t></a:s></a:r>",
                listOf(ns("a", "urn:1", "a:r", 1, 22), ns("a", "urn:2", "a:t", 1, 48), ns("a", "urn:3", "a:u", 1, 70))
            ),
            NamespaceCase(
                "default namespace undeclared",
                "<r xmlns=\"urn:d\"><d xmlns=\"\"/></r>",
                listOf(ns("", "urn:d", "r", 1, 18), ns("", "", "d", 1, 31))
            ),
            NamespaceCase(
                "same declaration on sibling elements",
                "<r><a xmlns:x=\"urn:x\"/><b xmlns:x=\"urn:x\"/></r>",
                listOf(ns("x", "urn:x", "a", 1, 24), ns("x", "urn:x", "b", 1, 44))
            ),
            NamespaceCase(
                "prefixed attribute and implicit xml prefix",
                "<r xmlns:x=\"urn:x\" x:a=\"1\" xml:lang=\"en\"/>",
                listOf(ns("x", "urn:x", "r", 1, 43))
            )
        )

        @JvmStatic
        fun xsdCases(): List<ValidityCase> = listOf(
            ValidityCase("valid document", "<order xmlns=\"urn:t\" ref=\"1\">\n  <id>1</id>\n  <status>open</status>\n</order>", emptyList()),
            ValidityCase(
                "wrong element type",
                "<order xmlns=\"urn:t\" ref=\"1\">\n  <id>abc</id>\n  <status>open</status>\n</order>",
                listOf(at(2, 15), at(2, 15)),
                "'abc' is not a valid value for 'integer'"
            ),
            ValidityCase(
                "missing required element",
                "<order xmlns=\"urn:t\" ref=\"1\">\n  <id>1</id>\n</order>",
                listOf(at(3, 9)),
                "cvc-complex-type.2.4.b"
            ),
            ValidityCase(
                "unexpected element",
                "<order xmlns=\"urn:t\" ref=\"1\">\n  <id>1</id>\n  <status>open</status>\n  <extra/>\n</order>",
                listOf(at(4, 11)),
                "cvc-complex-type.2.4.a"
            ),
            ValidityCase(
                "enumeration violation",
                "<order xmlns=\"urn:t\" ref=\"1\">\n  <id>1</id>\n  <status>pending</status>\n</order>",
                listOf(at(3, 27), at(3, 27)),
                "cvc-enumeration-valid"
            ),
            ValidityCase(
                "missing required attribute",
                "<order xmlns=\"urn:t\">\n  <id>1</id>\n  <status>open</status>\n</order>",
                listOf(at(1, 22)),
                "Attribute 'ref' must appear on element 'order'"
            ),
            ValidityCase(
                "wrong attribute type",
                "<order xmlns=\"urn:t\" ref=\"x\">\n  <id>1</id>\n  <status>open</status>\n</order>",
                listOf(at(1, 30), at(1, 30)),
                "cvc-attribute.3"
            ),
            ValidityCase(
                "attribute not allowed",
                "<order xmlns=\"urn:t\" ref=\"1\" bad=\"y\">\n  <id>1</id>\n  <status>open</status>\n</order>",
                listOf(at(1, 38)),
                "Attribute 'bad' is not allowed"
            ),
            ValidityCase(
                "target namespace mismatch",
                "<order xmlns=\"urn:other\" ref=\"1\">\n  <id>1</id>\n  <status>open</status>\n</order>",
                listOf(at(1, 34)),
                "cvc-elt.1.a"
            ),
            ValidityCase(
                "missing target namespace",
                "<order ref=\"1\">\n  <id>1</id>\n  <status>open</status>\n</order>",
                listOf(at(1, 16)),
                "Cannot find the declaration of element 'order'"
            ),
            ValidityCase(
                "errors on three lines",
                "<order xmlns=\"urn:t\" ref=\"z\">\n  <id>q</id>\n  <status>nope</status>\n</order>",
                listOf(at(1, 30), at(1, 30), at(2, 13), at(2, 13), at(3, 24), at(3, 24)),
                "'z' is not a valid value"
            )
        )

        @JvmStatic
        fun dtdCases(): List<ValidityCase> = listOf(
            ValidityCase("internal subset valid", INTERNAL_SUBSET + "<r>\n  <a id=\"1\">x</a>\n  <b/>\n</r>", emptyList()),
            ValidityCase(
                "internal subset missing required attribute",
                INTERNAL_SUBSET + "<r>\n  <a>x</a>\n  <b/>\n</r>",
                listOf(at(8, 6)),
                "Attribute \"id\" is required"
            ),
            ValidityCase(
                "internal subset undeclared element",
                INTERNAL_SUBSET + "<r>\n  <a id=\"1\">x</a>\n  <b/>\n  <c/>\n</r>",
                listOf(at(10, 7), at(11, 5)),
                "Element type \"c\" must be declared"
            ),
            ValidityCase(
                "internal subset wrong content order",
                INTERNAL_SUBSET + "<r>\n  <b/>\n  <a id=\"1\">x</a>\n</r>",
                listOf(at(10, 5)),
                "must match \"(a,b)\""
            ),
            ValidityCase(
                "internal subset undeclared attribute",
                INTERNAL_SUBSET + "<r>\n  <a id=\"1\" z=\"2\">x</a>\n  <b/>\n</r>",
                listOf(at(8, 19)),
                "Attribute \"z\" must be declared"
            ),
            ValidityCase(
                "internal subset root mismatch",
                "<!DOCTYPE q [<!ELEMENT r EMPTY>]>\n<r/>",
                listOf(at(2, 5)),
                "must match DOCTYPE root \"q\""
            ),
            ValidityCase(
                "supplied dtd valid",
                SYSTEM_DOCTYPE + "<r>\n  <a id=\"1\">x</a>\n  <b/>\n</r>",
                emptyList(),
                grammar = SUPPLIED_DTD
            ),
            ValidityCase(
                "supplied dtd missing required attribute",
                SYSTEM_DOCTYPE + "<r>\n  <a>x</a>\n  <b/>\n</r>",
                listOf(at(3, 6)),
                "Attribute \"id\" is required",
                SUPPLIED_DTD
            ),
            ValidityCase(
                "supplied dtd undeclared element",
                SYSTEM_DOCTYPE + "<r>\n  <a id=\"1\">x</a>\n  <b/>\n  <c/>\n</r>",
                listOf(at(5, 7), at(6, 5)),
                "Element type \"c\" must be declared",
                SUPPLIED_DTD
            ),
            ValidityCase(
                "supplied dtd wrong content order",
                SYSTEM_DOCTYPE + "<r>\n  <b/>\n  <a id=\"1\">x</a>\n</r>",
                listOf(at(5, 5)),
                "must match \"(a,b)\"",
                SUPPLIED_DTD
            ),
            ValidityCase(
                "supplied dtd for a public id",
                "<!DOCTYPE r PUBLIC \"-//X//DTD R//EN\" \"r.dtd\">\n<r>\n  <b/>\n</r>",
                listOf(at(4, 5)),
                "is incomplete, it must match \"(a,b)\"",
                SUPPLIED_DTD
            )
        )

        @JvmStatic
        fun brokenSchemaCases(): List<BrokenGrammarCase> {
            val xsdHead = "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\">\n"
            val doctype = "<!DOCTYPE r SYSTEM \"r.dtd\"><r/>"
            return listOf(
                BrokenGrammarCase(
                    "xsd unknown type",
                    XmlValidatorMode.XSD,
                    "<r/>",
                    xsdHead + "<xs:element name=\"r\" type=\"xs:nope\"/></xs:schema>",
                    "The XSD schema is not valid at line 2, column 38: src-resolve.4.2"
                ),
                BrokenGrammarCase(
                    "xsd element without name",
                    XmlValidatorMode.XSD,
                    "<r/>",
                    xsdHead + "<xs:element/></xs:schema>",
                    "The XSD schema is not valid at line 2, column 14: s4s-att-must-appear"
                ),
                BrokenGrammarCase(
                    "xsd not xml",
                    XmlValidatorMode.XSD,
                    "<r/>",
                    "not xml",
                    "The XSD schema is not valid at line 1, column 1: Content is not allowed in prolog"
                ),
                BrokenGrammarCase(
                    "xsd root outside schema namespace",
                    XmlValidatorMode.XSD,
                    "<r/>",
                    "<root/>",
                    "The XSD schema is not valid at line 1, column 8: s4s-elt-schema-ns"
                ),
                BrokenGrammarCase(
                    "dtd attribute without default",
                    XmlValidatorMode.DTD,
                    doctype,
                    "<!ELEMENT r EMPTY>\n<!ATTLIST r a CDATA>",
                    "The supplied DTD is not valid: supplied DTD line 2, column 20: White space is required"
                ),
                BrokenGrammarCase(
                    "dtd element without name",
                    XmlValidatorMode.DTD,
                    doctype,
                    "<!ELEMENT r EMPTY>\n\n<!ELEMENT>",
                    "The supplied DTD is not valid: supplied DTD line 3, column 10: White space is required after \"<!ELEMENT\""
                ),
                BrokenGrammarCase(
                    "dtd containing an element",
                    XmlValidatorMode.DTD,
                    doctype,
                    "<r/>",
                    "The supplied DTD is not valid: supplied DTD line 1, column 2: The markup declarations"
                ),
                BrokenGrammarCase(
                    "dtd trailing comma in content model",
                    XmlValidatorMode.DTD,
                    doctype,
                    "<!ELEMENT r (a,)>",
                    "The supplied DTD is not valid: supplied DTD line 1, column 16: A '(' character or an element type"
                )
            )
        }
    }
}
