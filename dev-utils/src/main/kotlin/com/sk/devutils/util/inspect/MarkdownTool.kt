package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.vladsch.flexmark.ast.FencedCodeBlock
import com.vladsch.flexmark.ast.Heading
import com.vladsch.flexmark.ext.autolink.AutolinkExtension
import com.vladsch.flexmark.ext.gfm.strikethrough.StrikethroughExtension
import com.vladsch.flexmark.ext.gfm.tasklist.TaskListExtension
import com.vladsch.flexmark.ext.tables.TablesExtension
import com.vladsch.flexmark.html.HtmlRenderer
import com.vladsch.flexmark.html.renderer.NodeRendererFactory
import com.vladsch.flexmark.parser.Parser
import com.vladsch.flexmark.util.ast.Document
import com.vladsch.flexmark.util.ast.Node
import com.vladsch.flexmark.util.data.DataHolder
import com.vladsch.flexmark.util.data.MutableDataSet
import com.vladsch.flexmark.util.misc.Extension
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException

class MarkdownTool internal constructor(private val mermaidResource: String) : Utility {
    constructor() : this(MERMAID_RESOURCE)

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("$KEY_PREFIX.name"),
        category = UtilityCategory.INSPECTION,
        summary = Messages.text("$KEY_PREFIX.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(OPTION_MODE, Messages.text("$KEY_PREFIX.option.$OPTION_MODE"), MODES, MODE_PREVIEW)
        ),
        syntaxStyle = SyntaxStyle.MARKDOWN,
        isSecurityTool = false,
        autoRunDefault = true
    )

    private val parser: Parser = Parser.builder(BASE_OPTIONS).build()

    private val mermaidScript: String? by lazy {
        MarkdownTool::class.java.getResourceAsStream(mermaidResource)
            ?.use { String(it.readAllBytes(), Charsets.UTF_8) }
            ?.takeIf { it.isNotBlank() }
    }

    override fun validate(request: UtilityRequest): List<UtilityFinding> = optionFindings(request.options)

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val mode = request.options[OPTION_MODE]?.trim() ?: MODE_PREVIEW
        checkCancelled(request.cancellation)
        val text = decode(request.input, request.charset)
        val document = parser.parse(text)
        checkCancelled(request.cancellation)
        val fences = mermaidFences(document, text, request.cancellation)
        val warnings = fences.values.sortedBy { it.line }.mapNotNullTo(mutableListOf()) { fence ->
            fence.problem?.let { Messages.text("$KEY_PREFIX.warning.malformed", fence.line.toString(), it) }
        }
        request.progress.report(HALF)
        val previewHtml = MarkdownHtml.previewPage(render(document, fences, MarkdownTarget.PREVIEW, false))
        checkCancelled(request.cancellation)
        val details = linkedMapOf(
            DETAIL_MODE to mode,
            DETAIL_MERMAID_BLOCKS to fences.size.toString(),
            DETAIL_MALFORMED_MERMAID to warnings.size.toString()
        )
        val output = if (mode == MODE_EXPORT_HTML) {
            val needsScript = fences.values.any { it.problem == null }
            val script = if (needsScript) mermaidScript else null
            if (needsScript && script == null) warnings += Messages.text("$KEY_PREFIX.warning.scriptMissing", mermaidResource)
            details[DETAIL_MERMAID_EMBEDDED] = (script != null).toString()
            val body = render(document, fences, MarkdownTarget.EXPORT, script != null)
            MarkdownHtml.exportPage(titleOf(document), body, request.charset.name(), script)
        } else {
            previewHtml
        }
        checkCancelled(request.cancellation)
        details[DETAIL_OUTPUT_CHARACTERS] = output.length.toString()
        request.progress.report(COMPLETE)
        return UtilityResult(
            encode(output, request.charset),
            SyntaxStyle.HTML,
            details,
            warnings,
            PreviewModel.HtmlDocument(previewHtml)
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun mermaidFences(document: Document, text: String, cancellation: CancellationToken): Map<Node, MarkdownFence> {
        val fences = IdentityHashMap<Node, MarkdownFence>()
        for (node in document.descendants) {
            checkCancelled(cancellation)
            if (node is FencedCodeBlock && isMermaid(node)) {
                fences[node] = MarkdownFence(lineOf(text, node.startOffset), MarkdownMermaidLint.problem(node.contentChars.toString()))
            }
        }
        return fences
    }

    private fun isMermaid(node: FencedCodeBlock): Boolean =
        node.info.toString().trim().split(WHITESPACE, 2).first().equals(MERMAID, ignoreCase = true)

    private fun lineOf(text: String, offset: Int): Int {
        val end = offset.coerceIn(0, text.length)
        var line = 1
        for (index in 0 until end) {
            if (text[index] == '\n') line++
        }
        return line
    }

    private fun render(
        document: Document,
        fences: Map<Node, MarkdownFence>,
        target: MarkdownTarget,
        diagrams: Boolean
    ): String {
        val preview = target == MarkdownTarget.PREVIEW
        val builder = HtmlRenderer.builder(if (preview) PREVIEW_OPTIONS else BASE_OPTIONS)
            .nodeRendererFactory(NodeRendererFactory { MarkdownFenceRenderer(fences, target, diagrams) })
        if (preview) builder.attributeProviderFactory(MarkdownPreviewAttributes)
        return builder.build().render(document)
    }

    private fun titleOf(document: Document): String {
        val heading = document.descendants.firstOrNull { it is Heading } as Heading?
        return heading?.text?.toString()?.trim()?.ifEmpty { null } ?: Messages.text("$KEY_PREFIX.export.title")
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> {
        val mode = options[OPTION_MODE] ?: return emptyList()
        if (mode.trim() in MODES) return emptyList()
        return listOf(UtilityFinding(OPTION_MODE, Messages.text("option.invalid.choice"), MODES, null))
    }

    private fun decode(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
            .removePrefix(BYTE_ORDER_MARK)

    private fun encode(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ID)
    }

    companion object {
        const val ID = "markdown"
        const val OPTION_MODE = "mode"
        const val MODE_PREVIEW = "PREVIEW"
        const val MODE_EXPORT_HTML = "EXPORT_HTML"
        const val DETAIL_MODE = "mode"
        const val DETAIL_MERMAID_BLOCKS = "mermaidBlocks"
        const val DETAIL_MALFORMED_MERMAID = "malformedMermaidBlocks"
        const val DETAIL_MERMAID_EMBEDDED = "mermaidScriptEmbedded"
        const val DETAIL_OUTPUT_CHARACTERS = "outputCharacters"
        const val MERMAID_RESOURCE = "/markdown/mermaid.min.js"
        val MODES: List<String> = listOf(MODE_PREVIEW, MODE_EXPORT_HTML)
        private const val KEY_PREFIX = "utility.$ID"
        private const val MERMAID = "mermaid"
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private const val HALF = 50
        private const val COMPLETE = 100
        private const val SUPPRESSED_LINKS =
            "(?i)\\s*(?:javascript:|vbscript:|data:(?!image/(?:png|gif|jpe?g|webp)[;,])).*"
        private val WHITESPACE = Regex("\\s+")
        private val BASE_OPTIONS: DataHolder = MutableDataSet()
            .set(
                Parser.EXTENSIONS,
                listOf<Extension>(
                    TablesExtension.create(),
                    TaskListExtension.create(),
                    StrikethroughExtension.create(),
                    AutolinkExtension.create()
                )
            )
            .set(TablesExtension.COLUMN_SPANS, false)
            .set(TablesExtension.APPEND_MISSING_COLUMNS, true)
            .set(TablesExtension.DISCARD_EXTRA_COLUMNS, true)
            .set(TablesExtension.HEADER_SEPARATOR_COLUMN_MATCH, true)
            .set(HtmlRenderer.ESCAPE_HTML, true)
            .set(HtmlRenderer.SUPPRESSED_LINKS, SUPPRESSED_LINKS)
            .set(HtmlRenderer.SOFT_BREAK, "\n")
            .toImmutable()
        private val PREVIEW_OPTIONS: DataHolder = MutableDataSet(BASE_OPTIONS)
            .set(TaskListExtension.ITEM_DONE_MARKER, "[x]&nbsp;")
            .set(TaskListExtension.ITEM_NOT_DONE_MARKER, "[&nbsp;&nbsp;]&nbsp;")
            .set(StrikethroughExtension.STRIKETHROUGH_STYLE_HTML_OPEN, "<s>")
            .set(StrikethroughExtension.STRIKETHROUGH_STYLE_HTML_CLOSE, "</s>")
            .toImmutable()
    }
}
