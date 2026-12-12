package com.sk.devutils.util.generate

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.encoding.HtmlEntityCodec
import com.sk.devutils.util.encoding.HtmlEntityScope
import com.sk.devutils.util.encoding.HtmlEntitySet
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.CancellationException

class OpenGraphTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.GENERATION,
        summary = text("summary"),
        inputKind = InputKind.NONE,
        options = listOf(
            UtilityOption.TextField(TITLE, text("option.title"), "", true),
            UtilityOption.TextField(TYPE, text("option.type"), "website", true),
            UtilityOption.TextField(URL, text("option.url"), "", true),
            UtilityOption.TextField(IMAGE, text("option.image"), "", true),
            UtilityOption.TextField(IMAGE_ALT, text("option.imageAlt"), "", false),
            UtilityOption.TextField(DESCRIPTION, text("option.description"), "", false, rows = 3),
            UtilityOption.TextField(SITE_NAME, text("option.siteName"), "", false),
            UtilityOption.TextField(LOCALE, text("option.locale"), "", false)
        ),
        syntaxStyle = SyntaxStyle.HTML,
        isSecurityTool = false,
        keywords = listOf("open graph", "opengraph", "meta", "social", "html", "og"),
        examples = listOf(UtilityExample("page", "utility.open-graph.example.page.title", "", null, mapOf(
            TITLE to "Example page", URL to "https://example.com/", IMAGE to "https://example.com/preview.png",
            IMAGE_ALT to "Example preview", DESCRIPTION to "An example page."
        )))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        for (option in descriptor.options.filterIsInstance<UtilityOption.TextField>()) {
            val value = request.options[option.key] ?: option.default
            if (option.required && value.isBlank()) {
                return listOf(UtilityFinding(option.key, Messages.text("option.invalid.required"), emptyList(), null))
            }
            if (value.length > MAX_FIELD_LENGTH || value.codePoints().anyMatch {
                (it < 32 && it != 9 && it != 10 && it != 13) || it in 127..159 || it in 0xD800..0xDFFF
            }) {
                return listOf(UtilityFinding(option.key, text("error.text"), emptyList(), null))
            }
        }
        for (key in listOf(URL, IMAGE)) {
            if (!validUrl(request.options[key].orEmpty())) {
                return listOf(UtilityFinding(key, text("error.url"), emptyList(), null))
            }
        }
        if (!TYPE_PATTERN.matches(request.options[TYPE] ?: "website")) {
            return listOf(UtilityFinding(TYPE, text("error.type"), emptyList(), null))
        }
        val locale = request.options[LOCALE].orEmpty()
        if (locale.isNotEmpty() && !LOCALE_PATTERN.matches(locale)) {
            return listOf(UtilityFinding(LOCALE, text("error.locale"), emptyList(), null))
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val fields = listOf(
            "og:title" to request.options[TITLE].orEmpty(),
            "og:type" to (request.options[TYPE] ?: "website"),
            "og:url" to request.options[URL].orEmpty(),
            "og:image" to request.options[IMAGE].orEmpty(),
            "og:image:alt" to request.options[IMAGE_ALT].orEmpty(),
            "og:description" to request.options[DESCRIPTION].orEmpty(),
            "og:site_name" to request.options[SITE_NAME].orEmpty(),
            "og:locale" to request.options[LOCALE].orEmpty()
        ).filter { it.second.isNotEmpty() }
        val markup = fields.joinToString("\n") { (property, value) ->
            if (request.cancellation.cancelled) throw CancellationException(ID)
            val escaped = HtmlEntityCodec.encode(value, HtmlEntitySet.NAMED, HtmlEntityScope.RESERVED,
                request.charset, request.cancellation).text
                .replace("\r", "&#13;").replace("\n", "&#10;").replace("\t", "&#9;")
            "<meta property=\"$property\" content=\"$escaped\">"
        }
        return UtilityResult(markup.toByteArray(request.charset), SyntaxStyle.HTML,
            mapOf("properties" to fields.size.toString()), emptyList(), null)
    }

    override fun supportsStreaming(): Boolean = false

    private fun validUrl(value: String): Boolean {
        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            return false
        }
        return (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
            uri.host != null && uri.rawUserInfo == null && !uri.rawAuthority.endsWith(":") &&
            (uri.port == -1 || uri.port in 1..65535)
    }

    companion object {
        const val ID = "open-graph"
        const val TITLE = "title"
        const val TYPE = "type"
        const val URL = "url"
        const val IMAGE = "image"
        const val IMAGE_ALT = "imageAlt"
        const val DESCRIPTION = "description"
        const val SITE_NAME = "siteName"
        const val LOCALE = "locale"
        private const val MAX_FIELD_LENGTH = 8192
        private val TYPE_PATTERN = Regex("[a-z][a-z0-9_]*(?:[.:][a-z0-9_]+)*")
        private val LOCALE_PATTERN = Regex("[a-z]{2,3}_[A-Z]{2}")
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
