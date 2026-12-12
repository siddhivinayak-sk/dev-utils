package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.concurrent.CancellationException
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenGraphToolTest {
    private val tool = OpenGraphTool()
    private val base = mapOf(
        "title" to "Example",
        "url" to "https://example.com/",
        "image" to "https://example.com/image.png"
    )

    private fun request(options: Map<String, String> = base, charset: Charset = Charsets.UTF_8,
                        cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(ByteArray(0), null, options, charset, cancellation, ProgressSink.IGNORED)

    @Test
    fun `generates required and optional metadata with safely escaped attributes`() {
        val title = "A \"quote\" & <tag>\n\u4e16\u754c"
        val options = base + mapOf(
            "title" to title, "description" to "one\ttwo", "imageAlt" to "A photo",
            "url" to "https://example.com/?a=1&b=2", "type" to "video.movie", "locale" to "en_US"
        )
        val markup = tool.run(request(options)).output.toString(Charsets.UTF_8)
        val xml = "<root>" + markup.replace(">", "/>") + "</root>"
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val nodes = document.getElementsByTagName("meta")
        val values = (0 until nodes.length).associate { index ->
            val attrs = nodes.item(index).attributes
            attrs.getNamedItem("property").nodeValue to attrs.getNamedItem("content").nodeValue
        }
        assertEquals(title, values["og:title"])
        assertEquals("https://example.com/?a=1&b=2", values["og:url"])
        assertEquals("one\ttwo", values["og:description"])
        assertEquals("video.movie", values["og:type"])
        assertEquals("A photo", values["og:image:alt"])
        assertFalse("og:site_name" in values)
        assertEquals(7, nodes.length)
    }

    @Test
    fun `converts unrepresentable characters to html entities`() {
        val output = tool.run(request(base + ("title" to "\u4e16\u754c"), Charsets.US_ASCII))
        val markup = output.output.toString(Charsets.US_ASCII)
        assertTrue(markup.contains("&#"), markup)
        assertFalse(markup.contains("?"), markup)
    }

    @Test
    fun `rejects invalid urls text type and locale`() {
        for (url in listOf("", "relative/path", "file:///test", "https://user:pw@example.com/", "https://example.com:99999/",
            "https://example.com:", "https://\u4e16\u754c.example/")) {
            assertTrue(tool.validate(request(base + ("url" to url))).isNotEmpty(), url)
        }
        for ((key, value) in listOf("title" to "\u0000", "title" to "x".repeat(8193), "type" to "bad type", "locale" to "en-US")) {
            assertTrue(tool.validate(request(base + (key to value))).isNotEmpty(), key)
        }
        assertTrue(tool.validate(request(base + ("image" to "http://[::1]:8080/image"))).isEmpty())
    }

    @Test
    fun `sample works and cancellation is honored`() {
        val sample = tool.descriptor.examples.single()
        assertTrue(tool.run(request(sample.options)).output.isNotEmpty())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(cancellation = cancelled)) }
    }
}
