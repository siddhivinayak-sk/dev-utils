package com.sk.devutils.util.encoding

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.ReverseRule
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import tools.jackson.databind.json.JsonMapper

class UrlTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.url.name"),
        category = UtilityCategory.ENCODING,
        summary = Messages.text("utility.url.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(OPTION_MODE, Messages.text("utility.url.option.mode"), MODES, MODE_ENCODE),
            UtilityOption.Choice(
                OPTION_SCOPE,
                Messages.text("utility.url.option.scope"),
                SCOPES,
                SCOPE_COMPONENT,
                OptionCondition.Equals(OPTION_MODE, MODE_ENCODE)
            ),
            UtilityOption.Charset(OPTION_CHARSET, Messages.text("utility.url.option.charset"), DEFAULT_CHARSET)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        autoRunDefault = true,
        reverse = ReverseRule(OPTION_MODE, mapOf(MODE_ENCODE to MODE_DECODE, MODE_DECODE to MODE_ENCODE))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val mode = optionValue(request.options, OPTION_MODE, MODE_ENCODE)
        if (mode == MODE_COMPONENTS) {
            if (request.input.size > MAX_URI_BYTES) {
                return listOf(UtilityFinding(null, Messages.text("utility.url.invalid.uriSize"), emptyList(), null))
            }
            return try {
                val value = UrlPercentCodec.decodeStrict(request.input, request.charset)
                if (value.isBlank()) return listOf(UtilityFinding(null, Messages.text("utility.url.invalid.uri"), emptyList(), null))
                URI(value)
                emptyList()
            } catch (_: URISyntaxException) {
                listOf(UtilityFinding(null, Messages.text("utility.url.invalid.uri"), emptyList(), null))
            } catch (_: CharacterCodingException) {
                listOf(UtilityFinding(null, Messages.text("utility.url.invalid.uri"), emptyList(), null))
            }
        }
        if (mode != MODE_DECODE && mode != MODE_PARSE) return emptyList()
        return try {
            transform(request, mode)
            emptyList()
        } catch (invalid: UrlPercentEscapeException) {
            listOf(UtilityFinding(null, invalid.reason, emptyList(), invalid.position))
        } catch (undecodable: CharacterCodingException) {
            emptyList()
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val mode = optionValue(request.options, OPTION_MODE, MODE_ENCODE)
        if (mode == MODE_COMPONENTS) return components(request)
        val transformed = transform(request, mode)
        val details = linkedMapOf(
            "mode" to mode,
            "charset" to charsetOf(request.options).name()
        )
        if (mode == MODE_ENCODE) {
            details["scope"] = optionValue(request.options, OPTION_SCOPE, SCOPE_COMPONENT)
        }
        val pairs = transformed.pairs
        val warnings = mutableListOf<String>()
        if (pairs != null) {
            details["pairs"] = pairs.size.toString()
            if (pairs.isEmpty()) warnings += Messages.text("utility.url.warning.noPairs")
        }
        return UtilityResult(
            output = UrlPercentCodec.encodeStrict(transformed.output, request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = warnings,
            preview = pairs?.let { PreviewModel.KeyValueTable(it) }
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun components(request: UtilityRequest): UtilityResult {
        UrlPercentCodec.checkCancelled(request.cancellation)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val uri = URI(UrlPercentCodec.decodeStrict(request.input, request.charset))
        val fields = linkedMapOf<String, Any?>(
            "absolute" to uri.isAbsolute,
            "opaque" to uri.isOpaque,
            "scheme" to uri.scheme,
            "authority" to uri.rawAuthority,
            "userInfo" to uri.rawUserInfo,
            "host" to uri.host,
            "port" to uri.port.takeIf { it >= 0 },
            "path" to uri.rawPath,
            "query" to uri.rawQuery,
            "fragment" to uri.rawFragment,
            "schemeSpecificPart" to uri.rawSchemeSpecificPart
        )
        val rows = fields.map { (key, value) ->
            Messages.text("utility.url.component.$key") to (value?.toString() ?: Messages.text("utility.url.value.undefined"))
        }
        val warnings = mutableListOf<String>()
        if (uri.rawAuthority != null && uri.host == null) warnings += Messages.text("utility.url.warning.unparsedHost")
        if (uri.rawUserInfo != null || uri.rawAuthority?.contains('@') == true) {
            warnings += Messages.text("utility.url.warning.userInfo")
        }
        val output = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(fields)
        return UtilityResult(UrlPercentCodec.encodeStrict(output, request.charset), SyntaxStyle.JSON,
            mapOf("mode" to MODE_COMPONENTS), warnings, PreviewModel.KeyValueTable(rows))
    }

    private class Transformed(val output: String, val pairs: List<Pair<String, String>>?)

    private fun transform(request: UtilityRequest, mode: String): Transformed {
        val text = UrlPercentCodec.decodeStrict(request.input, request.charset)
        val charset = charsetOf(request.options)
        val cancellation = request.cancellation
        return when (mode) {
            MODE_ENCODE -> Transformed(encode(text, charset, request), null)
            MODE_DECODE -> Transformed(UrlPercentCodec.decodeOrThrow(text, charset, false, cancellation, text, 0), null)
            MODE_PARSE -> {
                val pairs = UrlQueryPairs.parse(text, charset, cancellation)
                Transformed(UrlQueryPairs.render(pairs), pairs)
            }
            else -> {
                val built = UrlQueryPairs.build(text, charset, cancellation)
                Transformed(built.query, built.pairs)
            }
        }
    }

    private fun encode(text: String, charset: Charset, request: UtilityRequest): String =
        if (optionValue(request.options, OPTION_SCOPE, SCOPE_COMPONENT) == SCOPE_FULL_URL) {
            UrlPercentCodec.encodeFullUrl(text, charset, request.cancellation)
        } else {
            UrlPercentCodec.encodeComponent(text, charset, request.cancellation)
        }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> {
        val findings = mutableListOf<UtilityFinding>()
        choiceFinding(options, OPTION_MODE, MODE_ENCODE, MODES)?.let { findings += it }
        choiceFinding(options, OPTION_SCOPE, SCOPE_COMPONENT, SCOPES)?.let { findings += it }
        val charsetName = optionValue(options, OPTION_CHARSET, DEFAULT_CHARSET)
        if (supportedCharset(charsetName) == null) {
            findings += UtilityFinding(
                OPTION_CHARSET,
                Messages.text("utility.url.invalid.charset", charsetName),
                emptyList(),
                null
            )
        }
        return findings
    }

    private fun choiceFinding(
        options: Map<String, String>,
        key: String,
        default: String,
        allowed: List<String>
    ): UtilityFinding? {
        val value = optionValue(options, key, default)
        if (value in allowed) return null
        return UtilityFinding(key, Messages.text("utility.url.invalid.choice", value), allowed, null)
    }

    private fun optionValue(options: Map<String, String>, key: String, default: String): String =
        options[key]?.trim() ?: default

    private fun charsetOf(options: Map<String, String>): Charset =
        requireNotNull(supportedCharset(optionValue(options, OPTION_CHARSET, DEFAULT_CHARSET)))

    private fun supportedCharset(name: String): Charset? {
        val charset = try {
            if (Charset.isSupported(name)) Charset.forName(name) else null
        } catch (illegal: IllegalArgumentException) {
            null
        }
        return charset?.takeIf { it.canEncode() }
    }

    companion object {
        const val ID = "url"
        const val OPTION_MODE = "mode"
        const val OPTION_SCOPE = "scope"
        const val OPTION_CHARSET = "charset"
        const val MODE_ENCODE = "encode"
        const val MODE_DECODE = "decode"
        const val MODE_PARSE = "parse"
        const val MODE_COMPONENTS = "parse-components"
        const val MODE_BUILD = "build-from-pairs"
        const val SCOPE_COMPONENT = "component"
        const val SCOPE_FULL_URL = "full-url"
        const val DEFAULT_CHARSET = "UTF-8"
        val MODES: List<String> = listOf(MODE_ENCODE, MODE_DECODE, MODE_PARSE, MODE_BUILD, MODE_COMPONENTS)
        val SCOPES: List<String> = listOf(SCOPE_COMPONENT, SCOPE_FULL_URL)
        private const val MAX_URI_BYTES = 1_000_000
        private val MAPPER = JsonMapper.builder().build()
    }
}
