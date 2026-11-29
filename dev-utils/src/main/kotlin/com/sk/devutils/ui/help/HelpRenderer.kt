package com.sk.devutils.ui.help

import com.sk.devutils.util.inspect.MarkdownHtml
import com.sk.devutils.util.inspect.MarkdownPreviewAttributes
import com.vladsch.flexmark.ast.Heading
import com.vladsch.flexmark.ext.tables.TablesExtension
import com.vladsch.flexmark.html.HtmlRenderer
import com.vladsch.flexmark.html.renderer.NodeRenderer
import com.vladsch.flexmark.html.renderer.NodeRendererFactory
import com.vladsch.flexmark.html.renderer.NodeRenderingHandler
import com.vladsch.flexmark.parser.Parser
import com.vladsch.flexmark.util.data.DataHolder
import com.vladsch.flexmark.util.data.MutableDataSet
import com.vladsch.flexmark.util.misc.Extension

internal object HelpRenderer {
    private const val SUPPRESSED_LINKS = "(?i)\\s*(?:javascript:|vbscript:|data:|file:).*"

    private val OPTIONS: DataHolder = MutableDataSet()
        .set(Parser.EXTENSIONS, listOf<Extension>(TablesExtension.create()))
        .set(HtmlRenderer.ESCAPE_HTML, true)
        .set(HtmlRenderer.SUPPRESSED_LINKS, SUPPRESSED_LINKS)
        .set(HtmlRenderer.SOFT_BREAK, "\n")
        .toImmutable()

    private val parser: Parser = Parser.builder(OPTIONS).build()

    private val renderer: HtmlRenderer = HtmlRenderer.builder(OPTIONS)
        .nodeRendererFactory(NodeRendererFactory { AnchoredHeadings() })
        .attributeProviderFactory(MarkdownPreviewAttributes)
        .build()

    fun html(markdown: String): String = MarkdownHtml.previewPage(renderer.render(parser.parse(markdown)))

    private class AnchoredHeadings : NodeRenderer {
        override fun getNodeRenderingHandlers(): Set<NodeRenderingHandler<*>> = setOf(
            NodeRenderingHandler(
                Heading::class.java,
                NodeRenderingHandler.CustomNodeRenderer { node, context, html ->
                    val anchor = HelpAnchors.slug(node.text.toString())
                    html.line()
                    html.raw("<h${node.level}><a name=\"$anchor\"></a>")
                    context.renderChildren(node)
                    html.raw("</h${node.level}>")
                    html.line()
                }
            )
        )
    }
}
