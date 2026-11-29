package com.sk.devutils.util.format

import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader
import kotlin.test.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.assertAll
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 9: XML parse-format-parse round-trip (Validates: Requirements 35.5)")
class XmlFormatRoundTripPropertyTest {
    private val tool = XmlFormatterTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun formattedOutputParsesToEquivalentDocument(case: XmlCase) {
        val expected = canonicalOf(case.xml)
        assertAll(case.label, allSettings.map { settings ->
            { assertEquals(expected, canonicalOf(tool.format(case.xml, settings)), settings.toString()) }
        })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun formattingTwiceEqualsFormattingOnce(case: XmlCase) {
        assertAll(case.label, allSettings.map { settings ->
            {
                val once = tool.format(case.xml, settings)
                assertEquals(once, tool.format(once, settings), settings.toString())
            }
        })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun minifyOfFormattedEqualsMinifyOfInput(case: XmlCase) {
        val minified = tool.format(case.xml, minify)
        assertAll(case.label, formatSettings.map { settings ->
            { assertEquals(minified, tool.format(tool.format(case.xml, settings), minify), settings.toString()) }
        })
    }

    data class XmlCase(val label: String, val xml: String) {
        override fun toString(): String = label
    }

    sealed interface CanonicalNode

    data class CanonicalAttribute(val namespace: String, val local: String, val value: String)

    data class CanonicalElement(
        val namespace: String,
        val prefix: String,
        val local: String,
        val declarations: List<Pair<String, String>>,
        val attributes: List<CanonicalAttribute>,
        val children: List<CanonicalNode>
    ) : CanonicalNode

    data class CanonicalText(val value: String) : CanonicalNode

    data class CanonicalCData(val value: String) : CanonicalNode

    data class CanonicalComment(val value: String) : CanonicalNode

    data class CanonicalInstruction(val target: String, val data: String) : CanonicalNode

    data class CanonicalDocument(
        val version: String?,
        val encoding: String?,
        val standalone: Boolean?,
        val prolog: List<CanonicalNode>,
        val root: CanonicalElement,
        val epilog: List<CanonicalNode>
    )

    private class OpenElement(
        val namespace: String,
        val prefix: String,
        val local: String,
        val declarations: List<Pair<String, String>>,
        val attributes: List<CanonicalAttribute>,
        val preserve: Boolean
    ) {
        val children = mutableListOf<CanonicalNode>()
    }

    private fun canonicalOf(xml: String): CanonicalDocument {
        val reader = hardenedFactory().createXMLStreamReader(StringReader(xml.removePrefix(BYTE_ORDER_MARK)))
        try {
            return buildCanonical(reader)
        } finally {
            reader.close()
        }
    }

    private fun buildCanonical(reader: XMLStreamReader): CanonicalDocument {
        val version = reader.version
        val encoding = reader.characterEncodingScheme
        val standalone = if (reader.standaloneSet()) reader.isStandalone else null
        val prolog = mutableListOf<CanonicalNode>()
        val epilog = mutableListOf<CanonicalNode>()
        val open = ArrayDeque<OpenElement>()
        var root: CanonicalElement? = null
        fun add(node: CanonicalNode) = when {
            open.isNotEmpty() -> open.last().children.add(node)
            root == null -> prolog.add(node)
            else -> epilog.add(node)
        }
        while (reader.hasNext()) {
            when (reader.next()) {
                XMLStreamConstants.START_ELEMENT -> open.addLast(openElement(reader, open.lastOrNull()))
                XMLStreamConstants.END_ELEMENT -> {
                    val element = closeElement(open.removeLast())
                    if (open.isEmpty()) root = element else open.last().children.add(element)
                }
                XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE ->
                    if (open.isNotEmpty()) add(CanonicalText(reader.text))
                XMLStreamConstants.CDATA -> add(CanonicalCData(reader.text))
                XMLStreamConstants.COMMENT -> add(CanonicalComment(reader.text))
                XMLStreamConstants.PROCESSING_INSTRUCTION ->
                    add(CanonicalInstruction(reader.piTarget, reader.piData.orEmpty()))
                else -> Unit
            }
        }
        return CanonicalDocument(version, encoding, standalone, prolog, checkNotNull(root), epilog)
    }

    private fun openElement(reader: XMLStreamReader, parent: OpenElement?): OpenElement {
        val declarations = (0 until reader.namespaceCount).map {
            reader.getNamespacePrefix(it).orEmpty() to reader.getNamespaceURI(it).orEmpty()
        }
        val attributes = (0 until reader.attributeCount).map {
            CanonicalAttribute(
                reader.getAttributeNamespace(it).orEmpty(),
                reader.getAttributeLocalName(it),
                reader.getAttributeValue(it)
            )
        }
        val space = attributes.lastOrNull { it.namespace == XMLConstants.XML_NS_URI && it.local == "space" }
        val preserve = when (space?.value) {
            "preserve" -> true
            "default" -> false
            else -> parent?.preserve ?: false
        }
        return OpenElement(
            reader.namespaceURI.orEmpty(),
            reader.prefix.orEmpty(),
            reader.localName,
            declarations,
            attributes,
            preserve
        )
    }

    private fun closeElement(element: OpenElement): CanonicalElement {
        val merged = coalesce(element.children)
        val structured = merged.any {
            it is CanonicalElement || it is CanonicalComment || it is CanonicalInstruction
        }
        val significant = merged.any { it is CanonicalCData || (it is CanonicalText && !isWhitespace(it.value)) }
        val children = if (structured && !significant && !element.preserve) {
            merged.filterNot { it is CanonicalText }
        } else {
            merged
        }
        return CanonicalElement(
            element.namespace,
            element.prefix,
            element.local,
            element.declarations,
            element.attributes,
            children
        )
    }

    private fun coalesce(nodes: List<CanonicalNode>): List<CanonicalNode> {
        val result = mutableListOf<CanonicalNode>()
        for (node in nodes) {
            val last = result.lastOrNull()
            when {
                node is CanonicalText && last is CanonicalText -> result[result.lastIndex] = CanonicalText(last.value + node.value)
                node is CanonicalCData && last is CanonicalCData -> result[result.lastIndex] = CanonicalCData(last.value + node.value)
                else -> result.add(node)
            }
        }
        return result
    }

    private fun isWhitespace(text: String): Boolean = text.all { it == ' ' || it == '\t' || it == '\n' || it == '\r' }

    private fun hardenedFactory(): XMLInputFactory = XMLInputFactory.newDefaultFactory().apply {
        setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true)
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        setProperty(XMLInputFactory.IS_COALESCING, false)
        setProperty(REPORT_CDATA_EVENT, true)
        setProperty(MAX_ELEMENT_DEPTH, "1000")
    }

    companion object {
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private const val REPORT_CDATA_EVENT = "http://java.sun.com/xml/stream/properties/report-cdata-event"
        private const val MAX_ELEMENT_DEPTH = "jdk.xml.maxElementDepth"
        private const val NESTING_DEPTH = 200

        private val minify = XmlFormatterSettings(mode = XmlFormatterMode.MINIFY)

        private val formatSettings = listOf(
            XmlFormatterSettings(indentWidth = 2),
            XmlFormatterSettings(indentWidth = 4),
            XmlFormatterSettings(indentWidth = 0),
            XmlFormatterSettings(indentStyle = XmlFormatterIndent.TABS),
            XmlFormatterSettings(attributePerLine = true, attributeThreshold = 0),
            XmlFormatterSettings(attributePerLine = true, attributeThreshold = 1, indentWidth = 4),
            XmlFormatterSettings(
                indentStyle = XmlFormatterIndent.TABS,
                attributePerLine = true,
                attributeThreshold = 3
            )
        )

        private val allSettings = formatSettings + minify

        private fun deeplyNested(): String =
            (0 until NESTING_DEPTH).joinToString("") { "<n$it d=\"$it\">" } + "leaf" +
                (NESTING_DEPTH - 1 downTo 0).joinToString("") { "</n$it>" }

        @JvmStatic
        fun cases(): List<XmlCase> = listOf(
            XmlCase("single empty element", "<root/>"),
            XmlCase(
                "declaration with encoding and standalone",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<root><child>v</child></root>\n"
            ),
            XmlCase(
                "nested elements with irregular whitespace",
                "<a>\n\t<b>\n      <c>x</c>\n <d/></b>   <e></e>\n<f><g><h/></g></f></a>"
            ),
            XmlCase(
                "many attributes",
                "<item id=\"1\" name=\"n\" type=\"t\" size=\"4\" color=\"red\">" +
                    "<sub a=\"1\"/><sub a=\"1\" b=\"2\"/><sub a=\"1\" b=\"2\" c=\"3\" d=\"4\"><leaf/></sub></item>"
            ),
            XmlCase(
                "prefixed and default namespaces",
                "<p:root xmlns:p=\"urn:p\" xmlns=\"urn:d\" xmlns:q=\"urn:q\">" +
                    "<child q:attr=\"v\" plain=\"w\"><p:inner xmlns=\"urn:other\"><deep/></p:inner></child>" +
                    "<q:x xmlns:q=\"urn:q2\" q:y=\"z\"/></p:root>"
            ),
            XmlCase(
                "mixed content",
                "<doc>\n  <p>Hello <b>bold</b> and <i>it<u>al</u></i>!\n  <br/> tail </p>\n  <q> <e/> x</q>\n</doc>"
            ),
            XmlCase(
                "xml space preserve",
                "<doc><pre xml:space=\"preserve\">\n  <line>  a  </line>\n    <line/>\n</pre>" +
                    "<normal>\n  <x/>\n</normal>" +
                    "<pre xml:space=\"preserve\"><inner xml:space=\"default\">\n  <y/>\n</inner>  </pre></doc>"
            ),
            XmlCase(
                "cdata with bracket sequences",
                "<r><a><![CDATA[a]]b]] ]>c ]]]></a><b><![CDATA[<x> & </x>]]><![CDATA[second]]></b></r>"
            ),
            XmlCase(
                "cdata split to carry a closing delimiter",
                "<r><![CDATA[x]]]]><![CDATA[>y]]></r>"
            ),
            XmlCase(
                "comments everywhere",
                "<!-- lead --><r><!--a--><x/><!-- b - c --><y>t<!--in text--></y></r><!--trail-->"
            ),
            XmlCase(
                "processing instructions",
                "<?xml-stylesheet type=\"text/xsl\" href=\"s.xsl\"?><r><?target data with spaces?>" +
                    "<?empty?><x/></r><?after?>"
            ),
            XmlCase(
                "entity and character references",
                "<r a=\"&amp;&lt;&gt;&quot;&apos;\">&amp; &lt; &gt; &quot; &apos; &#x1F600; &#65; &#13;" +
                    "<s>&#x9;&#xA;</s></r>"
            ),
            XmlCase(
                "attribute values with tabs newlines and quotes",
                "<r tab=\"a&#9;b\" nl=\"a&#10;b\" cr=\"a&#13;b\" dq='say \"hi\"' sq=\"it's\" " +
                    "raw=\"lit\teral\nline\" gt=\"a>b\"/>"
            ),
            XmlCase(
                "unicode text and names",
                "<r lang=\"多言語\"><名前>日本語 Ελληνικά العربية \uD83D\uDE00</名前><x ключ=\"значение\"/></r>"
            ),
            XmlCase("deep nesting of 200 levels", deeplyNested()),
            XmlCase("leading byte order mark", "\uFEFF<?xml version=\"1.0\"?><r>\n  <x/>\n</r>"),
            XmlCase("whitespace only element content", "<r><a>   </a><b>\n</b><c>\t<d/>\t</c></r>")
        )
    }
}
