package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import java.awt.BorderLayout
import javafx.application.Platform
import javafx.concurrent.Worker
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.web.WebView
import javax.swing.JLabel
import javax.swing.JPanel
import org.jsoup.Jsoup
import org.jsoup.safety.Cleaner
import org.jsoup.safety.Safelist

internal object HttpHtmlPreview {
    private val safelist = Safelist.relaxed()
        .addTags("div", "span", "section", "article", "header", "footer", "main", "nav")
        .addAttributes(":all", "class", "id", "style")
        .removeAttributes("a", "href")
        .removeTags("img")
    private const val POLICY = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; form-action 'none'; base-uri 'none'"

    fun renderable(html: String): String {
        val source = Jsoup.parse(html)
        source.select("script,iframe,object,applet,embed,form,link,meta,base").remove()
        val styles = source.select("style").map { it.data() }
        source.select("style").remove()
        val clean = Cleaner(safelist).clean(source)
        source.body().attributes().forEach {
            if (it.key in setOf("class", "id", "style")) clean.body().attr(it.key, it.value)
        }
        clean.head().appendElement("meta").attr("http-equiv", "Content-Security-Policy").attr("content", POLICY)
        styles.forEach { clean.head().appendElement("style").text(it) }
        clean.outputSettings().prettyPrint(false)
        return clean.outerHtml()
    }
}

internal class HttpHtmlPreviewPanel : JPanel(BorderLayout()), AutoCloseable {
    private var bridge: JFXPanel? = null
    private var browser: WebView? = null
    @Volatile private var closed = false
    private val failure = JLabel()

    fun showHtml(html: String) {
        if (closed) return
        if (html.isEmpty() && bridge == null) return
        failure.text = ""
        val content = HttpHtmlPreview.renderable(html)
        if (bridge == null) {
            try {
                bridge = JFXPanel()
                add(bridge, BorderLayout.CENTER)
                Platform.setImplicitExit(false)
                revalidate()
            } catch (error: RuntimeException) {
                showFailure(error)
                return
            } catch (error: LinkageError) {
                showFailure(error)
                return
            }
        }
        Platform.runLater {
            if (closed) return@runLater
            try {
                val view = browser ?: WebView().also {
                    browser = it
                    it.engine.isJavaScriptEnabled = false
                    it.engine.createPopupHandler = javafx.util.Callback { null }
                    it.engine.loadWorker.stateProperty().addListener { _, _, state ->
                        if (state == Worker.State.FAILED) showFailure(it.engine.loadWorker.exception)
                    }
                    bridge?.scene = Scene(it)
                }
                view.engine.loadContent(content, "text/html")
            } catch (error: RuntimeException) {
                showFailure(error)
            } catch (error: LinkageError) {
                showFailure(error)
            }
        }
    }

    private fun showFailure(error: Throwable?) {
        HttpUi.onEdt {
            failure.text = Messages.text("http.response.htmlFailure", error?.message ?: "WebView")
            add(failure, BorderLayout.SOUTH)
            revalidate()
        }
    }

    override fun close() {
        closed = true
        if (bridge != null) Platform.runLater {
            browser?.engine?.loadWorker?.cancel()
            browser?.engine?.load(null)
            bridge?.scene = null
            browser = null
        }
    }
}
