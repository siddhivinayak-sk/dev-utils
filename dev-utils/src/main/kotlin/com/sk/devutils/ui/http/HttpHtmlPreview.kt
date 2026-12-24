package com.sk.devutils.ui.http

import java.io.StringReader
import javax.swing.text.MutableAttributeSet
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLEditorKit
import javax.swing.text.html.parser.ParserDelegator

internal object HttpHtmlPreview {
    private val allowed = setOf(
        "p", "div", "span", "pre", "code", "blockquote", "b", "i", "u", "strong", "em",
        "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "dl", "dt", "dd",
        "table", "tr", "td", "th", "caption", "br", "hr"
    )
    private val blockedContent = setOf("head", "script", "style", "object", "applet", "iframe")
    private val voidTags = setOf("br", "hr")

    fun renderable(html: String): String {
        val output = StringBuilder("<html><body>")
        var blocked = 0
        ParserDelegator().parse(StringReader(html), object : HTMLEditorKit.ParserCallback() {
            override fun handleStartTag(tag: HTML.Tag, attributes: MutableAttributeSet, position: Int) {
                val name = tag.toString()
                if (name in blockedContent) blocked++
                if (blocked == 0 && name in allowed) output.append('<').append(name).append('>')
            }

            override fun handleEndTag(tag: HTML.Tag, position: Int) {
                val name = tag.toString()
                if (name in blockedContent && blocked > 0) blocked--
                else if (blocked == 0 && name in allowed && name !in voidTags) output.append("</").append(name).append('>')
            }

            override fun handleSimpleTag(tag: HTML.Tag, attributes: MutableAttributeSet, position: Int) {
                val name = tag.toString()
                if (blocked == 0 && name in voidTags) output.append('<').append(name).append('>')
            }

            override fun handleText(data: CharArray, position: Int) {
                if (blocked != 0) return
                data.forEach {
                    when (it) {
                        '&' -> output.append("&amp;")
                        '<' -> output.append("&lt;")
                        '>' -> output.append("&gt;")
                        else -> output.append(it)
                    }
                }
            }
        }, true)
        return output.append("</body></html>").toString()
    }
}
