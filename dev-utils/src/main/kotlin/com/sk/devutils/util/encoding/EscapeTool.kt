package com.sk.devutils.util.encoding

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.ReverseRule
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

class EscapeTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.escape.name"),
        category = UtilityCategory.ENCODING,
        summary = Messages.text("utility.escape.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(
                OPTION_CONTEXT,
                Messages.text("utility.escape.option.context"),
                EscapeContext.entries.map { it.name },
                EscapeContext.JAVA.name
            ),
            UtilityOption.Choice(
                OPTION_DIRECTION,
                Messages.text("utility.escape.option.direction"),
                EscapeDirection.entries.map { it.name },
                EscapeDirection.ESCAPE.name
            ),
            UtilityOption.TextField(
                OPTION_CSV_DELIMITER,
                Messages.text("utility.escape.option.csvDelimiter"),
                DEFAULT_CSV_DELIMITER,
                false,
                visibleWhen = CSV_CONTEXT
            ),
            UtilityOption.TextField(
                OPTION_CSV_QUOTE,
                Messages.text("utility.escape.option.csvQuote"),
                DEFAULT_CSV_QUOTE,
                false,
                visibleWhen = CSV_CONTEXT
            ),
            UtilityOption.Toggle(
                OPTION_UNICODE_NON_ASCII_ONLY,
                Messages.text("utility.escape.option.unicodeNonAsciiOnly"),
                true,
                OptionCondition.All(
                    OptionCondition.Equals(OPTION_CONTEXT, EscapeContext.UNICODE.name),
                    OptionCondition.Equals(OPTION_DIRECTION, EscapeDirection.ESCAPE.name)
                )
            )
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        autoRunDefault = true,
        reverse = ReverseRule(OPTION_DIRECTION, mapOf(EscapeDirection.ESCAPE.name to EscapeDirection.UNESCAPE.name, EscapeDirection.UNESCAPE.name to EscapeDirection.ESCAPE.name))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val parsed = parseOptions(request.options)
        val config = parsed.config ?: return parsed.findings
        if (config.direction == EscapeDirection.ESCAPE) return emptyList()
        val text = try {
            decode(request.input, request.charset)
        } catch (malformed: CharacterCodingException) {
            return emptyList()
        }
        return try {
            config.context.unescape(text, config.settings, request.cancellation)
            emptyList()
        } catch (invalid: EscapeSyntaxException) {
            listOf(UtilityFinding(null, invalid.reason, emptyList(), invalid.position))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val parsed = parseOptions(request.options)
        val config = parsed.config
            ?: throw IllegalArgumentException(parsed.findings.joinToString("; ") { it.reason })
        val text = decode(request.input, request.charset)
        val output = when (config.direction) {
            EscapeDirection.ESCAPE -> config.context.escape(text, config.settings, request.cancellation)
            EscapeDirection.UNESCAPE -> config.context.unescape(text, config.settings, request.cancellation)
        }
        val details = linkedMapOf(
            DETAIL_CONTEXT to config.context.name,
            DETAIL_DIRECTION to config.direction.name,
            DETAIL_INPUT_LENGTH to text.length.toString(),
            DETAIL_OUTPUT_LENGTH to output.length.toString()
        )
        return UtilityResult(encode(output, request.charset), SyntaxStyle.NONE, details, emptyList(), null)
    }

    override fun supportsStreaming(): Boolean = false

    private data class EscapeConfig(
        val context: EscapeContext,
        val direction: EscapeDirection,
        val settings: EscapeSettings
    )

    private data class ParsedOptions(val config: EscapeConfig?, val findings: List<UtilityFinding>)

    private fun parseOptions(options: Map<String, String>): ParsedOptions {
        val findings = mutableListOf<UtilityFinding>()
        val context = choiceOf(options, OPTION_CONTEXT, EscapeContext.JAVA, findings)
        val direction = choiceOf(options, OPTION_DIRECTION, EscapeDirection.ESCAPE, findings)
        val nonAsciiOnly = toggleOf(options, OPTION_UNICODE_NON_ASCII_ONLY, findings)
        var delimiter = DEFAULT_CSV_DELIMITER[0]
        var quote = DEFAULT_CSV_QUOTE[0]
        if (context == EscapeContext.CSV) {
            delimiter = csvCharOf(options, OPTION_CSV_DELIMITER, DEFAULT_CSV_DELIMITER, findings) ?: delimiter
            quote = csvCharOf(options, OPTION_CSV_QUOTE, DEFAULT_CSV_QUOTE, findings) ?: quote
            if (findings.isEmpty() && delimiter == quote) {
                findings += UtilityFinding(
                    OPTION_CSV_QUOTE,
                    Messages.text("utility.escape.invalid.csvDistinct"),
                    emptyList(),
                    null
                )
            }
        }
        if (findings.isNotEmpty() || context == null || direction == null || nonAsciiOnly == null) {
            return ParsedOptions(null, findings)
        }
        val settings = EscapeSettings(delimiter, quote, nonAsciiOnly)
        return ParsedOptions(EscapeConfig(context, direction, settings), emptyList())
    }

    private inline fun <reified T : Enum<T>> choiceOf(
        options: Map<String, String>,
        key: String,
        default: T,
        findings: MutableList<UtilityFinding>
    ): T? {
        val raw = options[key]?.trim()?.uppercase(Locale.ROOT) ?: return default
        val match = enumValues<T>().firstOrNull { it.name == raw }
        if (match == null) {
            findings += UtilityFinding(
                key,
                Messages.text("option.invalid.choice"),
                enumValues<T>().map { it.name },
                null
            )
        }
        return match
    }

    private fun toggleOf(options: Map<String, String>, key: String, findings: MutableList<UtilityFinding>): Boolean? {
        val raw = options[key]?.trim()?.lowercase(Locale.ROOT) ?: return true
        return when (raw) {
            TRUE_VALUE -> true
            FALSE_VALUE -> false
            else -> {
                findings += UtilityFinding(
                    key,
                    Messages.text("option.invalid.toggle"),
                    listOf(TRUE_VALUE, FALSE_VALUE),
                    null
                )
                null
            }
        }
    }

    private fun csvCharOf(
        options: Map<String, String>,
        key: String,
        default: String,
        findings: MutableList<UtilityFinding>
    ): Char? {
        val raw = options[key]?.ifEmpty { default } ?: default
        val value = when {
            raw == TAB_TOKEN || raw.equals(TAB_NAME, ignoreCase = true) -> '\t'
            raw.length == 1 && raw[0] != '\r' && raw[0] != '\n' -> raw[0]
            else -> null
        }
        if (value == null) {
            findings += UtilityFinding(key, Messages.text("utility.escape.invalid.csvCharacter"), emptyList(), null)
        }
        return value
    }

    private fun decode(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()

    private fun encode(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        return bytes
    }

    companion object {
        const val ID = "escape"
        const val OPTION_CONTEXT = "context"
        const val OPTION_DIRECTION = "direction"
        const val OPTION_CSV_DELIMITER = "csvDelimiter"
        const val OPTION_CSV_QUOTE = "csvQuote"
        const val OPTION_UNICODE_NON_ASCII_ONLY = "unicodeNonAsciiOnly"
        const val DETAIL_CONTEXT = "context"
        const val DETAIL_DIRECTION = "direction"
        const val DETAIL_INPUT_LENGTH = "inputLength"
        const val DETAIL_OUTPUT_LENGTH = "outputLength"
        private const val DEFAULT_CSV_DELIMITER = ","
        private const val DEFAULT_CSV_QUOTE = "\""
        private const val TAB_TOKEN = "\\t"
        private const val TAB_NAME = "tab"
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private val CSV_CONTEXT = OptionCondition.Equals(OPTION_CONTEXT, EscapeContext.CSV.name)
    }
}
