package com.sk.devutils.ui.tab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreviewHtmlTest {
    @Test
    fun elementsAndAttributesThatLoadRemoteResourcesAreRemoved() {
        val html = """
            <html><head><link rel="stylesheet" href="http://example.com/a.css"><style>@import url(http://x);</style></head>
            <body background="http://example.com/bg.png"><p style="background-image:url(http://x)">Hello</p>
            <iframe src="http://example.com">x</iframe><input type="image" src="http://example.com/i.png"></body></html>
        """.trimIndent()
        val sanitized = PreviewHtml.sanitize(html).lowercase()
        listOf("<link", "<style", "@import", "background", "<iframe", "<input").forEach {
            assertFalse(sanitized.contains(it), "kept $it")
        }
        assertTrue(sanitized.contains("<p>hello</p>"))
    }

    @Test
    fun plainMarkupIsUnchanged() {
        val html = "<h1>Title</h1><ul><li><a href=\"#a\">a</a></li></ul>"
        assertEquals(html, PreviewHtml.sanitize(html))
    }
}
