package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import javax.xml.parsers.DocumentBuilderFactory

class XmlDataConversionTest {
    private val tool = JsonYamlTool()
    private val namespace = "http://www.w3.org/2005/xpath-functions"

    @Test
    fun jsonRoundTripPreservesTypesKeysUnicodeAndCarriageReturns() {
        val source = """{"":"", "complex & key":[null,true,false,123456789012345678901234567890,1.234567890123456789,"a\r\nb\t😀"],"empty":{}}"""
        val xml = convert(source, "JSON_TO_XML")
        assertTrue(xml.contains("&#xD;"))
        assertEquals(JsonYamlDocuments.readJsonExact(source), JsonYamlDocuments.readJsonExact(convert(xml, "XML_TO_JSON")))
        assertEquals("XML_TO_JSON", tool.descriptor.reverse?.mapping?.get("JSON_TO_XML"))
    }

    @Test
    fun yamlAndTomlCanRoundTripThroughTypedXml() {
        val yaml = "service: api\nports: [80, 443]\nenabled: true\n"
        val yamlResult = convert(convert(yaml, "YAML_TO_XML"), "XML_TO_YAML")
        assertEquals(JsonYamlDocuments.readYamlExact(yaml), JsonYamlDocuments.readYamlExact(yamlResult))
        val toml = "service = \"api\"\nports = [80, 443]\n[settings]\nenabled = true\n"
        val tomlResult = convert(convert(toml, "TOML_TO_XML"), "XML_TO_TOML")
        val sourceJson = TomlConversion.convert(toml, JsonYamlTool.Direction.TOML_TO_JSON, 0, CancellationToken.NEVER)
        val resultJson = TomlConversion.convert(tomlResult, JsonYamlTool.Direction.TOML_TO_JSON, 0, CancellationToken.NEVER)
        assertEquals(JsonYamlDocuments.readJsonExact(sourceJson), JsonYamlDocuments.readJsonExact(resultJson))
    }

    @Test
    fun typedXmlPreservesEscapedKeysAndStrings() {
        val source = """{"line\nkey":"\u0000\b\t\\\"😀\ufffe","tab\tkey":"ordinary"}"""
        val xml = convert(source, "JSON_TO_XML")
        assertTrue(xml.contains("""escaped-key="true""""))
        assertTrue(xml.contains("""escaped="true""""))
        assertEquals(JsonYamlDocuments.readJsonExact(source), JsonYamlDocuments.readJsonExact(convert(xml, "XML_TO_JSON")))
        val supplied = """<map xmlns="$namespace"><string key="a\u000Ab" escaped-key="true" escaped="true">literal " and \u0000\n\\</string><string key="x" escaped="false">\n</string></map>"""
        val expected = """{"a\nb":"literal \" and \u0000\n\\","x":"\\n"}"""
        assertEquals(JsonYamlDocuments.readJsonExact(expected), JsonYamlDocuments.readJsonExact(convert(supplied, "XML_TO_JSON")))
    }

    @Test
    fun rejectsLossyAndUnsupportedInputs() {
        val invalid = listOf(
            request("a: 1\n---\nb: 2", "YAML_TO_XML"),
            request("<arbitrary/>", "XML_TO_JSON"),
            request("""<map xmlns="$namespace"><string key="x">a</string><null key="x"/></map>""", "XML_TO_JSON"),
            request("""<string xmlns="$namespace" escaped="true">\q</string>""", "XML_TO_JSON"),
            request("""<string xmlns="$namespace" escaped="true">\uD800</string>""", "XML_TO_JSON"),
            request("""<string xmlns="$namespace" escaped="yes">x</string>""", "XML_TO_JSON"),
            request("""<array xmlns="$namespace" escaped="true"/>""", "XML_TO_JSON"),
            request("""<map xmlns="$namespace"><string key="x">a</string><null key="\u0078" escaped-key="true"/></map>""", "XML_TO_JSON"),
            request("""<number xmlns="$namespace">NaN</number>""", "XML_TO_JSON"),
            request("""<null xmlns="$namespace"/>""", "XML_TO_TOML"),
            request("""<!DOCTYPE map [<!ENTITY x SYSTEM "file:///missing">]><map xmlns="$namespace">&x;</map>""", "XML_TO_JSON")
        )
        invalid.forEach { input ->
            assertTrue(tool.validate(input).isNotEmpty(), input.options.toString())
            assertFailsWith<IllegalArgumentException>(input.options.toString()) { tool.run(input) }
        }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request("{}", "JSON_TO_XML", cancelled)) }
    }

    @Test
    fun supportsPrefixedVocabularyAndRejectsUnencodableOutput() {
        val xml = """<f:array xmlns:f="$namespace"><f:string>é</f:string><f:number>42</f:number></f:array>"""
        assertEquals(JsonYamlDocuments.readJsonExact("""["é",42]"""), JsonYamlDocuments.readJsonExact(convert(xml, "XML_TO_JSON")))
        val input = """<string xmlns="$namespace">&#233;</string>"""
        val request = UtilityRequest(input.toByteArray(StandardCharsets.US_ASCII), null,
            mapOf("direction" to "XML_TO_JSON"), StandardCharsets.US_ASCII, CancellationToken.NEVER, ProgressSink.IGNORED)
        assertTrue(tool.validate(request).any { it.reason.contains("encoded") })
        assertFailsWith<IllegalArgumentException> { tool.run(request) }
    }

    @Test
    fun xmlDeclarationMatchesSelectedOutputEncoding() {
        val charset = StandardCharsets.UTF_16LE
        val request = UtilityRequest("""{"name":"é"}""".toByteArray(charset), null,
            mapOf("direction" to "JSON_TO_XML"), charset, CancellationToken.NEVER, ProgressSink.IGNORED)
        val bytes = tool.run(request).output
        val document = DocumentBuilderFactory.newDefaultInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        assertEquals(namespace, document.documentElement.namespaceURI)
        assertEquals("é", document.documentElement.firstChild.textContent)
    }

    @Test
    fun conventionalMappingHandlesAttributesRepeatedElementsAndNamespaces() {
        val source = """<p:book xmlns:p="urn:books" id="1"><p:title>A</p:title><p:title>B</p:title></p:book>"""
        val json = natural(source, "XML_TO_JSON")
        val expected = """{"p:book":{"@xmlns:p":"urn:books","@id":"1","p:title":["A","B"]}}"""
        assertEquals(JsonYamlDocuments.readJsonExact(expected), JsonYamlDocuments.readJsonExact(json))
        val xml = natural(json, "JSON_TO_XML")
        assertEquals(JsonYamlDocuments.readJsonExact(expected), JsonYamlDocuments.readJsonExact(natural(xml, "XML_TO_JSON")))
        val withText = """{"book":{"@id":"1","#text":"a\r\nb"}}"""
        assertEquals(JsonYamlDocuments.readJsonExact(withText),
            JsonYamlDocuments.readJsonExact(natural(natural(withText, "JSON_TO_XML"), "XML_TO_JSON")))
    }

    @Test
    fun conventionalMappingWorksWithYamlAndTomlAndWarnsAboutScalarTypes() {
        val yaml = "root:\n  item: [a, b]\n  enabled: true\n"
        val xml = natural(yaml, "YAML_TO_XML")
        val yamlResult = natural(xml, "XML_TO_YAML")
        val tree = JsonYamlDocuments.readYamlExact(yamlResult).single()
        assertEquals("true", tree.get("root").get("enabled").stringValue())
        val toml = natural(xml, "XML_TO_TOML")
        val tomlJson = TomlConversion.convert(toml, JsonYamlTool.Direction.TOML_TO_JSON, 0, CancellationToken.NEVER)
        assertEquals("true", JsonYamlDocuments.readJsonExact(tomlJson).get("root").get("enabled").stringValue())
        val back = natural(toml, "TOML_TO_XML")
        assertEquals(JsonYamlDocuments.readJsonExact(natural(xml, "XML_TO_JSON")),
            JsonYamlDocuments.readJsonExact(natural(back, "XML_TO_JSON")))
        assertTrue(tool.run(naturalRequest(yaml, "YAML_TO_XML")).warnings.any { it.contains("strings") })
    }

    @Test
    fun conventionalMappingPreservesMixedContentAndInterleavedElementsAcrossFormats() {
        val source = """<p:root xmlns:p="urn:books" id="1">before<p:a>A</p:a> between <p:b/><p:a>C</p:a>after</p:root>"""
        val json = natural(source, "XML_TO_JSON")
        val expected = """{"p:root":{"@xmlns:p":"urn:books","@id":"1","#content":[{"#text":"before"},{"p:a":"A"},{"#text":" between "},{"p:b":""},{"p:a":"C"},{"#text":"after"}]}}"""
        assertEquals(JsonYamlDocuments.readJsonExact(expected), JsonYamlDocuments.readJsonExact(json))
        for ((toData, toXml) in listOf(
            "XML_TO_JSON" to "JSON_TO_XML",
            "XML_TO_YAML" to "YAML_TO_XML",
            "XML_TO_TOML" to "TOML_TO_XML"
        )) {
            val restored = natural(natural(source, toData), toXml)
            assertEquals(JsonYamlDocuments.readJsonExact(expected), JsonYamlDocuments.readJsonExact(natural(restored, "XML_TO_JSON")), toData)
            val document = DocumentBuilderFactory.newDefaultInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(ByteArrayInputStream(restored.toByteArray(Charsets.UTF_8)))
            val root = document.documentElement
            assertEquals("urn:books", root.namespaceURI)
            assertEquals(listOf("#text", "p:a", "#text", "p:b", "p:a", "#text"),
                (0 until root.childNodes.length).map { root.childNodes.item(it).nodeName })
            assertEquals("beforeA between Cafter", root.textContent)
        }
        val interleaved = """<r><a>1</a><b>2</b><a>3</a></r>"""
        assertEquals("""{"r":{"#content":[{"a":"1"},{"b":"2"},{"a":"3"}]}}""",
            JsonYamlDocuments.writeJson(JsonYamlDocuments.readJsonExact(natural(interleaved, "XML_TO_JSON")), 0))
    }

    @Test
    fun conventionalMappingPreservesProcessingInstructionsAcrossFormats() {
        val source = """<?before mode="a"?><root>A<?inside data?><a/>B</root><?after done?>"""
        val expected = """{"#document":[{"#pi":{"target":"before","data":"mode=\"a\""}},{"root":{"#content":[{"#text":"A"},{"#pi":{"target":"inside","data":"data"}},{"a":""},{"#text":"B"}]}},{"#pi":{"target":"after","data":"done"}}]}"""
        assertEquals(JsonYamlDocuments.readJsonExact(expected), JsonYamlDocuments.readJsonExact(natural(source, "XML_TO_JSON")))
        for ((toData, toXml) in listOf(
            "XML_TO_JSON" to "JSON_TO_XML",
            "XML_TO_YAML" to "YAML_TO_XML",
            "XML_TO_TOML" to "TOML_TO_XML"
        )) {
            val restored = natural(natural(source, toData), toXml)
            assertEquals(JsonYamlDocuments.readJsonExact(expected), JsonYamlDocuments.readJsonExact(natural(restored, "XML_TO_JSON")), toData)
            val document = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder()
                .parse(ByteArrayInputStream(restored.toByteArray(Charsets.UTF_8)))
            assertEquals(listOf("before", "root", "after"),
                (0 until document.childNodes.length).map { document.childNodes.item(it).nodeName })
            assertEquals(listOf("#text", "inside", "a", "#text"),
                (0 until document.documentElement.childNodes.length).map { document.documentElement.childNodes.item(it).nodeName })
        }
    }

    @Test
    fun conventionalProcessingInstructionRetainsTrailingWhitespace() {
        val source = """{"root":{"#content":[{"#pi":{"target":"note","data":"value \t\n"}}]}}"""
        val xml = natural(source, "JSON_TO_XML")
        assertEquals(JsonYamlDocuments.readJsonExact(source), JsonYamlDocuments.readJsonExact(natural(xml, "XML_TO_JSON")))
    }

    @Test
    fun conventionalMappingOptionallyPreservesCommentsAcrossFormats() {
        val source = """<!--before--><root>A<!--inside--><a/><!-- -->B</root><!--after-->"""
        val expected = """{"#document":[{"#comment":"before"},{"root":{"#content":[{"#text":"A"},{"#comment":"inside"},{"a":""},{"#comment":" "},{"#text":"B"}]}},{"#comment":"after"}]}"""
        val default = natural(source, "XML_TO_JSON")
        assertEquals(JsonYamlDocuments.readJsonExact("""{"root":{"#content":[{"#text":"A"},{"a":""},{"#text":"B"}]}}"""),
            JsonYamlDocuments.readJsonExact(default))
        fun preserving(input: String, direction: String): String {
            val base = naturalRequest(input, direction)
            return tool.run(base.copy(options = base.options + (JsonYamlTool.PRESERVE_XML_COMMENTS to "true")))
                .output.toString(Charsets.UTF_8)
        }
        for ((toData, toXml) in listOf(
            "XML_TO_JSON" to "JSON_TO_XML",
            "XML_TO_YAML" to "YAML_TO_XML",
            "XML_TO_TOML" to "TOML_TO_XML"
        )) {
            val data = preserving(source, toData)
            val restored = natural(data, toXml)
            assertEquals(JsonYamlDocuments.readJsonExact(expected),
                JsonYamlDocuments.readJsonExact(preserving(restored, "XML_TO_JSON")), toData)
            val document = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder()
                .parse(ByteArrayInputStream(restored.toByteArray(Charsets.UTF_8)))
            assertEquals(listOf("#comment", "root", "#comment"),
                (0 until document.childNodes.length).map { document.childNodes.item(it).nodeName })
            assertEquals(listOf("#text", "#comment", "a", "#comment", "#text"),
                (0 until document.documentElement.childNodes.length).map { document.documentElement.childNodes.item(it).nodeName })
        }
        val request = naturalRequest("<root><!--only--></root>", "XML_TO_JSON")
        val preserved = tool.run(request.copy(options = request.options + (JsonYamlTool.PRESERVE_XML_COMMENTS to "true")))
        assertTrue(preserved.warnings.any { it.contains("Comments in data formats") })
        assertEquals("""{"root":{"#content":[{"#comment":"only"}]}}""",
            JsonYamlDocuments.writeJson(JsonYamlDocuments.readJsonExact(preserved.output.toString(Charsets.UTF_8)), 0))
    }

    @Test
    fun conventionalMappingOptionallyPreservesCdataAcrossFormats() {
        val source = "<root>before<![CDATA[<raw>&]]><![CDATA[  ]]><child/>after</root>"
        val expected = """{"root":{"#content":[{"#text":"before"},{"#cdata":"<raw>&"},{"#cdata":"  "},{"child":""},{"#text":"after"}]}}"""
        fun preserving(input: String, direction: String): String {
            val base = naturalRequest(input, direction)
            return tool.run(base.copy(options = base.options + (JsonYamlTool.PRESERVE_XML_CDATA to "true")))
                .output.toString(Charsets.UTF_8)
        }
        assertTrue(!natural(source, "XML_TO_JSON").contains("#cdata"))
        for ((toData, toXml) in listOf(
            "XML_TO_JSON" to "JSON_TO_XML",
            "XML_TO_YAML" to "YAML_TO_XML",
            "XML_TO_TOML" to "TOML_TO_XML"
        )) {
            val data = preserving(source, toData)
            assertEquals(JsonYamlDocuments.readJsonExact(expected),
                JsonYamlDocuments.readJsonExact(preserving(natural(data, toXml), "XML_TO_JSON")), toData)
        }
        val onlyCdata = preserving("<root><![CDATA[]]></root>", "XML_TO_JSON")
        assertTrue(onlyCdata.contains("#cdata"))
    }

    @Test
    fun conventionalMappingRejectsLossyAndUnsafeStructures() {
        val invalid = listOf(
            naturalRequest("""<!DOCTYPE root [<!ENTITY x SYSTEM "file:///missing">]><root>&x;</root>""", "XML_TO_JSON"),
            naturalRequest("""{"root":{"a":[]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"a":null}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#text":"text","a":"value"}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#text":"text"}],"a":"value"}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"a":"value"}],"#text":"text"}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":["text"]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"a":"1","b":"2"}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"a":["1","2"]}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"@a":"1"}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"#document":[]}""", "JSON_TO_XML"),
            naturalRequest("""{"#document":[{"a":""},{"b":""}]}""", "JSON_TO_XML"),
            naturalRequest("""{"#document":[{"#pi":{"target":"x","data":"y"}}]}""", "JSON_TO_XML"),
            naturalRequest("""{"#document":[{"#comment":"only"}]}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#comment":42}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#comment":"bad--comment"}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#comment":"bad-"}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#comment":"a\rb"}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#comment":"\u0000"}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#cdata":42}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#cdata":"bad]]>data"}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#cdata":"a\rb"}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#cdata":"\u0000"}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#pi":{"target":"xml","data":"bad"}}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#pi":{"target":"bad target","data":"bad"}}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#pi":{"target":"ok","data":"?>inject"}}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#pi":{"target":"ok","data":"a\rb"}}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#pi":{"target":"ok","data":" leading"}}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#pi":{"target":"ok","data":"\tleading"}}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#pi":{"target":"ok","data":"\nleading"}}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"#content":[{"#pi":{"target":"ok","data":"x","extra":"y"}}]}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"@a":"line\nbreak"}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"child attr='injected'":"value"}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"@attr injected='yes'":"value"}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"a::b":"value"}}""", "JSON_TO_XML"),
            naturalRequest("""{"root":{"value":"\u0000"}}""", "JSON_TO_XML"),
            naturalRequest("""{"p:root":"value"}""", "JSON_TO_XML")
        )
        invalid.forEach { input ->
            assertTrue(tool.validate(input).isNotEmpty(), input.options.toString())
            assertFailsWith<IllegalArgumentException> { tool.run(input) }
        }
    }

    private fun natural(input: String, direction: String): String =
        tool.run(naturalRequest(input, direction)).output.toString(Charsets.UTF_8)

    private fun naturalRequest(input: String, direction: String) =
        UtilityRequest(input.toByteArray(Charsets.UTF_8), null, mapOf("direction" to direction, "xmlMapping" to "CONVENTIONAL"),
            Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun convert(input: String, direction: String): String =
        tool.run(request(input, direction)).output.toString(Charsets.UTF_8)

    private fun request(input: String, direction: String, cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(input.toByteArray(Charsets.UTF_8), null, mapOf("direction" to direction), Charsets.UTF_8,
            cancellation, ProgressSink.IGNORED)
}
