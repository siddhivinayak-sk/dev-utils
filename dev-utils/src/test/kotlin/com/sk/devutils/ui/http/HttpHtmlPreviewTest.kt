package com.sk.devutils.ui.http

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpHtmlPreviewTest {
    @Test
    fun `preview retains basic markup without active or external content`() {
        val html = """
            <html><head><style>body { background: url(https://example.test/a) }</style></head>
            <body><h1 onclick="run()">Hello &lt;world&gt;</h1>
            <a href="https://example.test/">link</a><img src="https://example.test/i.png">
            <script>danger()</script><p>Text &amp; more</p></body></html>
        """.trimIndent()
        val result = HttpHtmlPreview.renderable(html)
        assertTrue(result.contains("<h1>Hello &lt;world&gt;</h1>"))
        assertTrue(result.contains("<p>Text &amp; more</p>"))
        assertTrue(result.contains("link"))
        assertFalse(result.contains("example.test"))
        assertFalse(result.contains("onclick"))
        assertFalse(result.contains("danger"))
        assertFalse(result.contains("<img"))
    }
}
