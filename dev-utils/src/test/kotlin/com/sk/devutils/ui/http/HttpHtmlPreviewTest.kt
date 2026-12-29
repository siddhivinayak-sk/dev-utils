package com.sk.devutils.ui.http

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpHtmlPreviewTest {
    @Test
    fun `WebView renders CSS without running scripts or fetching external content`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(java.lang.Boolean.getBoolean("devutils.uiTests"))
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") {
            requests.incrementAndGet()
            it.sendResponseHeaders(204, -1)
            it.close()
        }
        server.start()
        val rendered = java.util.concurrent.CompletableFuture<List<String>>()
        lateinit var panel: HttpHtmlPreviewPanel
        try {
            javax.swing.SwingUtilities.invokeAndWait {
                panel = HttpHtmlPreviewPanel()
                panel.showHtml("""
                    <style>@import url(http://127.0.0.1:${server.address.port}/style);
                    .card { color: rgb(255, 0, 0); display: flex; }</style>
                    <div id="card" class="card" style="padding: 12px">Hello</div>
                    <script>window.unsafe = true;</script>
                    <img src="http://127.0.0.1:${server.address.port}/image">
                """.trimIndent())
            }
            javafx.application.Platform.runLater {
                val view = (panel.components.filterIsInstance<javafx.embed.swing.JFXPanel>().single().scene.root as javafx.scene.web.WebView)
                fun read() {
                    rendered.complete(listOf(
                        view.engine.executeScript("getComputedStyle(document.getElementById('card')).color").toString(),
                        view.engine.executeScript("getComputedStyle(document.getElementById('card')).paddingTop").toString(),
                        view.engine.executeScript("typeof window.unsafe").toString()
                    ))
                }
                view.engine.loadWorker.stateProperty().addListener { _, _, state ->
                    if (state == javafx.concurrent.Worker.State.SUCCEEDED) read()
                    if (state == javafx.concurrent.Worker.State.FAILED) rendered.completeExceptionally(view.engine.loadWorker.exception)
                }
                if (view.engine.loadWorker.state == javafx.concurrent.Worker.State.SUCCEEDED) read()
            }
            kotlin.test.assertEquals(listOf("rgb(255, 0, 0)", "12px", "undefined"),
                rendered.get(15, java.util.concurrent.TimeUnit.SECONDS))
            kotlin.test.assertEquals(0, requests.get())
        } finally {
            javax.swing.SwingUtilities.invokeAndWait { panel.close() }
            server.stop(0)
        }
    }

    @Test
    fun `preview preserves embedded and inline CSS with an isolated document`() {
        val result = HttpHtmlPreview.renderable("""
            <html><head><style>.card { color: red; display: flex; }</style></head>
            <body style="background: #eee"><div class="card" style="padding: 12px">Hello</div></body></html>
        """.trimIndent())
        assertTrue(result.contains(".card { color: red; display: flex; }"))
        assertTrue(result.contains("""class="card" style="padding: 12px""""))
        assertTrue(result.contains("""style="background: #eee""""))
        assertTrue(result.contains("Content-Security-Policy"))
        assertTrue(result.contains("default-src 'none'"))
    }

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
        assertFalse(result.contains("https://example.test/\""))
        assertFalse(result.contains("onclick"))
        assertFalse(result.contains("danger"))
        assertFalse(result.contains("<img"))
    }
}
