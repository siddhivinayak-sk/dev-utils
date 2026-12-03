package com.sk.devutils.util.pdf

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder
import com.vladsch.flexmark.ext.tables.TablesExtension
import com.vladsch.flexmark.html.HtmlRenderer
import com.vladsch.flexmark.parser.Parser
import com.vladsch.flexmark.util.data.MutableDataSet
import org.apache.pdfbox.pdmodel.common.PDRectangle
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.Locale

object PdfHtmlRendering {
    private const val UNICODE_FAMILY = "DevUtilsUnicode"
    private const val POINTS_PER_MM = 72f / 25.4f
    private val FONT_NAME_CHARS = Regex("[^A-Za-z0-9 ]")
    private val DOCTYPE = Regex("<!DOCTYPE[^>]*>", RegexOption.IGNORE_CASE)
    private val HTML_ROOT = Regex("<html[\\s>]", RegexOption.IGNORE_CASE)
    private val VOID_TAG = Regex(
        "<(br|hr|img|meta|link|input|col|area|base|embed|source|track|wbr)(\\s[^<>]*?)?\\s*/?>",
        RegexOption.IGNORE_CASE
    )
    private val BARE_AMPERSAND = Regex("&(?!(amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);)")
    private val NAMED_ENTITIES = mapOf(
        "&nbsp;" to "&#160;", "&copy;" to "&#169;", "&reg;" to "&#174;", "&mdash;" to "&#8212;",
        "&ndash;" to "&#8211;", "&hellip;" to "&#8230;", "&laquo;" to "&#171;", "&raquo;" to "&#187;",
        "&euro;" to "&#8364;"
    )

    private val markdownOptions = MutableDataSet()
        .set(Parser.EXTENSIONS, listOf(TablesExtension.create()))
        .set(HtmlRenderer.ESCAPE_HTML, true)
        .set(HtmlRenderer.SOFT_BREAK, "\n")
        .toImmutable()
    private val markdownParser: Parser = Parser.builder(markdownOptions).build()
    private val markdownRenderer: HtmlRenderer = HtmlRenderer.builder(markdownOptions).build()

    init {
        com.openhtmltopdf.util.XRLog.setLoggingEnabled(false)
    }

    fun markdownToHtml(markdown: String): String = markdownRenderer.render(markdownParser.parse(markdown))

    fun render(
        html: String,
        pageName: String,
        pageSize: PDRectangle,
        margin: Float,
        family: String,
        fontSize: Float,
        unicodeFont: Path?
    ): ByteArray {
        val builder = PdfRendererBuilder()
        builder.useFastMode()
        builder.useUriResolver { _, uri -> if (uri.startsWith("data:", ignoreCase = true)) uri else null }
        builder.useDefaultPageSize(
            pageSize.width / POINTS_PER_MM,
            pageSize.height / POINTS_PER_MM,
            BaseRendererBuilder.PageSizeUnits.MM
        )
        if (unicodeFont != null) builder.useFont(unicodeFont.toFile(), UNICODE_FAMILY)
        builder.withHtmlContent(document(normalize(html), pageName, margin, family, fontSize, unicodeFont != null), null)
        val out = ByteArrayOutputStream()
        builder.toStream(out)
        builder.run()
        return out.toByteArray()
    }

    internal fun normalize(html: String): String {
        var text = html.replace(DOCTYPE, "")
        for ((name, numeric) in NAMED_ENTITIES) text = text.replace(name, numeric, ignoreCase = true)
        text = text.replace(BARE_AMPERSAND, "&amp;")
        return text.replace(VOID_TAG) { match ->
            "<${match.groupValues[1].lowercase(Locale.ROOT)}${match.groupValues[2]} />"
        }
    }

    private fun document(
        html: String,
        pageName: String,
        margin: Float,
        family: String,
        fontSize: Float,
        unicode: Boolean
    ): String {
        val families = buildList {
            val safe = family.replace(FONT_NAME_CHARS, "").trim()
            if (safe.isNotEmpty()) add("'$safe'")
            if (unicode) add("'$UNICODE_FAMILY'")
            add("sans-serif")
        }.joinToString(", ")
        val style = "@page { size: $pageName; margin: ${margin}pt; } " +
            "body { font-family: $families; font-size: ${fontSize}pt; } " +
            "table { border-collapse: collapse; } td, th { border: 1px solid #888888; padding: 3pt; } " +
            "pre, code { font-family: monospace; }"
        if (HTML_ROOT.containsMatchIn(html)) return html
        return "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta charset=\"UTF-8\" />" +
            "<style>$style</style></head><body>$html</body></html>"
    }
}
