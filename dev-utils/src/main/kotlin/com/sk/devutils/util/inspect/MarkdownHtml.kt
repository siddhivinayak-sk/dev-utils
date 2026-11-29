package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.vladsch.flexmark.ast.FencedCodeBlock
import com.vladsch.flexmark.ast.Image
import com.vladsch.flexmark.ast.ImageRef
import com.vladsch.flexmark.ext.tables.TableBlock
import com.vladsch.flexmark.html.AttributeProvider
import com.vladsch.flexmark.html.HtmlWriter
import com.vladsch.flexmark.html.IndependentAttributeProviderFactory
import com.vladsch.flexmark.html.renderer.AttributablePart
import com.vladsch.flexmark.html.renderer.LinkResolverContext
import com.vladsch.flexmark.html.renderer.NodeRenderer
import com.vladsch.flexmark.html.renderer.NodeRendererContext
import com.vladsch.flexmark.html.renderer.NodeRenderingHandler
import com.vladsch.flexmark.util.ast.Node

internal enum class MarkdownTarget { PREVIEW, EXPORT }

internal class MarkdownFence(val line: Int, val problem: String?)

internal class MarkdownFenceRenderer(
    private val fences: Map<Node, MarkdownFence>,
    private val target: MarkdownTarget,
    private val diagrams: Boolean
) : NodeRenderer {
    override fun getNodeRenderingHandlers(): Set<NodeRenderingHandler<*>> {
        val handlers = mutableSetOf<NodeRenderingHandler<*>>(
            NodeRenderingHandler(
                FencedCodeBlock::class.java,
                NodeRenderingHandler.CustomNodeRenderer { node, context, html -> fence(node, context, html) }
            )
        )
        if (target == MarkdownTarget.PREVIEW) {
            handlers += NodeRenderingHandler(
                Image::class.java,
                NodeRenderingHandler.CustomNodeRenderer { node, _, html -> placeholder(node.text.toString(), html) }
            )
            handlers += NodeRenderingHandler(
                ImageRef::class.java,
                NodeRenderingHandler.CustomNodeRenderer { node, _, html -> placeholder(node.text.toString(), html) }
            )
        }
        return handlers
    }

    private fun fence(node: FencedCodeBlock, context: NodeRendererContext, html: HtmlWriter) {
        val fence = fences[node]
        if (fence == null) {
            context.delegateRender()
            return
        }
        val source = MarkdownHtml.escape(node.contentChars.toString())
        val caption = fence.problem?.let { Messages.text("$KEY_PREFIX.invalid", fence.line.toString(), it) }
        html.line()
        when {
            target == MarkdownTarget.PREVIEW -> html.rawPre(previewFence(caption, source))
            caption == null && diagrams -> html.rawPre("<pre class=\"mermaid\">$source</pre>\n")
            else -> html.rawPre(exportFence(caption, source))
        }
    }

    private fun previewFence(caption: String?, source: String): String {
        val label = MarkdownHtml.escape(caption ?: Messages.text("$KEY_PREFIX.preview"))
        val color = if (caption == null) CAPTION_COLOR else ERROR_COLOR
        return "<table border=\"1\" cellspacing=\"0\" cellpadding=\"6\" width=\"100%\" bgcolor=\"$FENCE_BACKGROUND\">" +
            "<tr><td><font color=\"$color\"><b>$label</b></font>" +
            "<pre><code class=\"language-mermaid\">$source</code></pre></td></tr></table>\n"
    }

    private fun exportFence(caption: String?, source: String): String {
        val label = MarkdownHtml.escape(caption ?: Messages.text("$KEY_PREFIX.unrendered"))
        val kind = if (caption == null) "mermaid-fence" else "mermaid-fence invalid"
        return "<div class=\"$kind\"><div class=\"mermaid-caption\">$label</div>" +
            "<pre><code class=\"language-mermaid\">$source</code></pre></div>\n"
    }

    private fun placeholder(alt: String, html: HtmlWriter) {
        html.raw("<i>${MarkdownHtml.escape(Messages.text("$KEY_PREFIX.image", alt))}</i>")
    }

    private companion object {
        const val KEY_PREFIX = "utility.markdown.mermaid"
        const val CAPTION_COLOR = "#57606a"
        const val ERROR_COLOR = "#cf222e"
        const val FENCE_BACKGROUND = "#f6f8fa"
    }
}

internal object MarkdownPreviewAttributes : IndependentAttributeProviderFactory() {
    override fun apply(context: LinkResolverContext): AttributeProvider = AttributeProvider { node, part, attributes ->
        if (node is TableBlock && part == AttributablePart.NODE) {
            attributes.replaceValue("border", "1")
            attributes.replaceValue("cellspacing", "0")
            attributes.replaceValue("cellpadding", "4")
        }
    }
}

internal object MarkdownHtml {
    private const val SCRIPT_CLOSE = "</script"
    private const val SCRIPT_CLOSE_ESCAPED = "<\\/script"
    private const val MERMAID_INIT =
        "mermaid.initialize({ startOnLoad: true, securityLevel: \"strict\" });"

    fun escape(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(ch)
            }
        }
    }

    fun previewPage(body: String): String = "<html>\n<body>\n$body</body>\n</html>\n"

    fun exportPage(title: String, body: String, charsetName: String, script: String?): String = buildString {
        append("<!DOCTYPE html>\n<html>\n<head>\n")
        append("<meta charset=\"").append(escape(charsetName)).append("\">\n")
        append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        append("<title>").append(escape(title)).append("</title>\n")
        append("<style>\n").append(EXPORT_CSS).append("</style>\n")
        append("</head>\n<body>\n<article class=\"markdown-body\">\n")
        append(body)
        append("</article>\n")
        if (script != null) {
            append("<script>\n").append(script.replace(SCRIPT_CLOSE, SCRIPT_CLOSE_ESCAPED, ignoreCase = true))
            append("\n</script>\n<script>\n").append(MERMAID_INIT).append("\n</script>\n")
        }
        append("</body>\n</html>\n")
    }

    private val EXPORT_CSS = """
        body { margin: 0; background: #ffffff; color: #1f2328; font-size: 16px; line-height: 1.5;
          font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "Noto Sans", Helvetica, Arial, sans-serif; }
        .markdown-body { box-sizing: border-box; max-width: 980px; margin: 0 auto; padding: 45px; }
        h1, h2, h3, h4, h5, h6 { margin-top: 24px; margin-bottom: 16px; font-weight: 600; line-height: 1.25; }
        h1, h2 { padding-bottom: .3em; border-bottom: 1px solid #d1d9e0; }
        h1 { font-size: 2em; } h2 { font-size: 1.5em; } h3 { font-size: 1.25em; }
        p, ul, ol, table, pre, blockquote { margin-top: 0; margin-bottom: 16px; }
        a { color: #0969da; text-decoration: none; } a:hover { text-decoration: underline; }
        code { padding: .2em .4em; font-size: 85%; background: #eff1f3; border-radius: 6px;
          font-family: ui-monospace, SFMono-Regular, Consolas, "Liberation Mono", Menlo, monospace; }
        pre { padding: 16px; overflow: auto; font-size: 85%; line-height: 1.45; background: #f6f8fa; border-radius: 6px; }
        pre code { padding: 0; font-size: 100%; background: transparent; }
        table { display: block; width: max-content; max-width: 100%; overflow: auto; border-collapse: collapse; }
        th, td { padding: 6px 13px; border: 1px solid #d1d9e0; } th { font-weight: 600; }
        tr:nth-child(2n) { background: #f6f8fa; }
        blockquote { margin-left: 0; padding: 0 1em; color: #59636e; border-left: .25em solid #d1d9e0; }
        hr { height: .25em; margin: 24px 0; padding: 0; background: #d1d9e0; border: 0; }
        img { max-width: 100%; }
        .task-list-item { list-style-type: none; }
        .task-list-item input { margin: 0 .2em .25em -1.4em; vertical-align: middle; }
        pre.mermaid { text-align: center; background: transparent; }
        .mermaid-fence { margin-bottom: 16px; border: 1px solid #d1d9e0; border-radius: 6px; }
        .mermaid-fence pre { margin: 0; border-radius: 0 0 6px 6px; }
        .mermaid-caption { padding: 6px 12px; font-size: 85%; color: #59636e; border-bottom: 1px solid #d1d9e0; }
        .mermaid-fence.invalid { border-color: #cf222e; }
        .mermaid-fence.invalid .mermaid-caption { color: #cf222e; }
    """.trimIndent() + "\n"
}
