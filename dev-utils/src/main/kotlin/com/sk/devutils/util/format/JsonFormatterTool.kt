package com.sk.devutils.util.format

import com.jayway.jsonpath.Configuration
import com.jayway.jsonpath.EvaluationListener
import com.jayway.jsonpath.InvalidPathException
import com.jayway.jsonpath.JsonPath
import com.jayway.jsonpath.JsonPathException
import com.jayway.jsonpath.PathNotFoundException
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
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
import java.util.concurrent.CancellationException
import tools.jackson.core.JacksonException
import tools.jackson.core.util.DefaultIndenter
import tools.jackson.core.util.DefaultPrettyPrinter
import tools.jackson.core.util.Separators
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.cfg.JsonNodeFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.NullNode

class JsonFormatterTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.json-format.name"),
        category = UtilityCategory.FORMATTING,
        summary = Messages.text("utility.json-format.summary"),
        inputKind = InputKind.DUAL_TEXT,
        options = listOf(
            UtilityOption.Choice(OPTION_MODE, label(OPTION_MODE), MODES, MODE_PRETTY),
            UtilityOption.IntRange(
                OPTION_INDENT_WIDTH,
                label(OPTION_INDENT_WIDTH),
                MIN_INDENT_WIDTH,
                MAX_INDENT_WIDTH,
                DEFAULT_INDENT_WIDTH,
                OptionCondition.Equals(OPTION_INDENT_STYLE, INDENT_SPACES)
            ),
            UtilityOption.Choice(
                OPTION_INDENT_STYLE,
                label(OPTION_INDENT_STYLE),
                INDENT_STYLES,
                INDENT_SPACES,
                OptionCondition.Equals(OPTION_MODE, MODE_PRETTY, MODE_JSON_PATH)
            ),
            UtilityOption.Toggle(
                OPTION_SORT_KEYS,
                label(OPTION_SORT_KEYS),
                false,
                OptionCondition.Equals(OPTION_MODE, MODE_PRETTY, MODE_MINIFY, MODE_JSON_PATH)
            ),
            UtilityOption.TextField(
                OPTION_JSON_PATH,
                label(OPTION_JSON_PATH),
                DEFAULT_JSON_PATH,
                false,
                visibleWhen = OptionCondition.Equals(OPTION_MODE, MODE_JSON_PATH)
            )
        ),
        syntaxStyle = SyntaxStyle.JSON,
        isSecurityTool = false,
        autoRunDefault = true,
        autoRunWhen = OptionCondition.Equals(OPTION_MODE, MODE_PRETTY, MODE_MINIFY, MODE_JSON_PATH, MODE_VALIDATE_SCHEMA),
        inputCaptions = InputCaptions.forUtility(ID),
        secondaryInputOptional = true
    )

    private val mapper: JsonMapper = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
        .build()

    private val pathProvider = JsonFormatterPathProvider(mapper)

    private class Settings(
        val mode: String,
        val indent: String,
        val sortKeys: Boolean,
        val jsonPath: String
    )

    private sealed interface Parsed {
        class Document(val node: JsonNode) : Parsed
        class Invalid(val position: TextPosition, val offset: Int, val reason: String, val cause: Throwable?) : Parsed
    }

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        val text = try {
            decode(request.input, request.charset)
        } catch (undecodable: CharacterCodingException) {
            return emptyList()
        }
        if (settings.mode == MODE_GENERATE_PATHS) return JsonPathBuilder.validate(text, request)
        if (settings.mode == MODE_GENERATE_SCHEMA) return JsonSchemaGenerator.validate(text, request)
        val parsed = parse(text)
        if (parsed is Parsed.Invalid) return listOf(UtilityFinding(null, parsed.reason, emptyList(), parsed.position))
        return when (settings.mode) {
            MODE_JSON_PATH -> pathFindings(settings.jsonPath)
            MODE_VALIDATE_SCHEMA -> schemaFindings(request)
            else -> emptyList()
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val settings = settingsOf(request.options)
        checkCancelled(request.cancellation)
        val text = decode(request.input, request.charset)
        if (settings.mode == MODE_GENERATE_PATHS) return JsonPathBuilder.run(text, request)
        if (settings.mode == MODE_GENERATE_SCHEMA) return JsonSchemaGenerator.run(text, request)
        val node = when (val parsed = parse(text)) {
            is Parsed.Invalid -> throw JsonFormatterParseException(parsed.position, parsed.offset, parsed.reason, parsed.cause)
            is Parsed.Document -> parsed.node
        }
        checkCancelled(request.cancellation)
        return when (settings.mode) {
            MODE_MINIFY -> formatted(node, settings, text, false, request)
            MODE_JSON_PATH -> jsonPath(node, settings, text, request)
            MODE_VALIDATE_SCHEMA -> schemaReport(text, settings, request)
            else -> formatted(node, settings, text, true, request)
        }
    }

    override fun supportsStreaming(): Boolean = false

    private fun formatted(
        node: JsonNode,
        settings: Settings,
        text: String,
        pretty: Boolean,
        request: UtilityRequest
    ): UtilityResult {
        val output = write(node, settings, pretty)
        checkCancelled(request.cancellation)
        val details = baseDetails(settings, text, output)
        return UtilityResult(encode(output, request.charset), SyntaxStyle.JSON, details, emptyList(), null)
    }

    private fun jsonPath(node: JsonNode, settings: Settings, text: String, request: UtilityRequest): UtilityResult {
        val compiled = compilePath(settings.jsonPath)
        val document = mapper.treeToValue(node, Any::class.java)
        val configuration = Configuration.builder()
            .jsonProvider(pathProvider)
            .evaluationListener(cancellationListener(request.cancellation))
            .build()
        val warnings = mutableListOf<String>()
        val result: Any? = try {
            if (node.isNull && settings.jsonPath.trim() == "$") null else compiled.read<Any?>(document, configuration)
        } catch (missing: PathNotFoundException) {
            NO_MATCH
        } catch (failed: JsonPathException) {
            throw IllegalArgumentException(Messages.text("utility.json-format.invalid.jsonPath", failed.message.orEmpty()), failed)
        }
        checkCancelled(request.cancellation)
        val matchCount = when {
            result === NO_MATCH -> 0
            compiled.isDefinite -> 1
            result is Collection<*> -> result.size
            else -> 1
        }
        val output = if (result === NO_MATCH) "" else write(mapper.valueToTree<JsonNode>(result) ?: NullNode.instance, settings, true)
        if (matchCount == 0) warnings += Messages.text("utility.json-format.jsonPath.noMatch")
        val details = baseDetails(settings, text, output)
        details[DETAIL_JSON_PATH] = settings.jsonPath
        details[DETAIL_DEFINITE] = compiled.isDefinite.toString()
        details[DETAIL_MATCH_COUNT] = matchCount.toString()
        return UtilityResult(encode(output, request.charset), SyntaxStyle.JSON, details, warnings, null)
    }

    private fun schemaReport(text: String, settings: Settings, request: UtilityRequest): UtilityResult {
        val schemaText = schemaTextOf(request)
            ?: throw IllegalArgumentException(Messages.text("utility.json-format.invalid.schemaMissing"))
        val loaded = when (val load = JsonFormatterSchema.load(schemaText)) {
            is JsonFormatterSchemaLoad.Invalid -> throw IllegalArgumentException(load.reason)
            is JsonFormatterSchemaLoad.Loaded -> load
        }
        checkCancelled(request.cancellation)
        val document = JsonFormatterSchema.readDocument(text)
        checkCancelled(request.cancellation)
        val errors = JsonFormatterSchema.validate(loaded.schema, document)
        checkCancelled(request.cancellation)
        val output = if (errors.isEmpty()) {
            Messages.text("utility.json-format.schema.valid")
        } else {
            val lines = errors.map(::errorLine)
            (listOf(Messages.text("utility.json-format.schema.invalid", errors.size.toString())) + lines)
                .joinToString(LINE_FEED)
        }
        val details = baseDetails(settings, text, output)
        details[DETAIL_SCHEMA_VERSION] = loaded.version.name
        details[DETAIL_VALID] = errors.isEmpty().toString()
        details[DETAIL_ERROR_COUNT] = errors.size.toString()
        return UtilityResult(encode(output, request.charset), SyntaxStyle.NONE, details, emptyList(), null)
    }

    private fun errorLine(error: JsonFormatterSchemaError): String {
        val pointer = error.pointer.ifEmpty { Messages.text("utility.json-format.schema.root") }
        val position = error.position
            ?: return Messages.text("utility.json-format.schema.errorAtPath", pointer, error.message)
        return Messages.text(
            "utility.json-format.schema.errorAt",
            position.line.toString(),
            position.column.toString(),
            pointer,
            error.message
        )
    }

    private fun pathFindings(expression: String): List<UtilityFinding> {
        if (expression.isBlank()) return listOf(requiredFinding(OPTION_JSON_PATH))
        return try {
            compilePath(expression)
            emptyList()
        } catch (invalid: IllegalArgumentException) {
            listOf(UtilityFinding(OPTION_JSON_PATH, invalid.message.orEmpty(), emptyList(), null))
        }
    }

    private fun schemaFindings(request: UtilityRequest): List<UtilityFinding> {
        val schemaText = try {
            schemaTextOf(request)
        } catch (undecodable: CharacterCodingException) {
            return emptyList()
        } ?: return listOf(
            UtilityFinding(FINDING_SCHEMA, Messages.text("utility.json-format.invalid.schemaMissing"), emptyList(), null)
        )
        return when (val load = JsonFormatterSchema.load(schemaText)) {
            is JsonFormatterSchemaLoad.Invalid -> listOf(UtilityFinding(FINDING_SCHEMA, load.reason, emptyList(), null))
            is JsonFormatterSchemaLoad.Loaded -> emptyList()
        }
    }

    private fun compilePath(expression: String): JsonPath {
        require(expression.isNotBlank()) { Messages.text("option.invalid.required") }
        return try {
            JsonPath.compile(expression.trim())
        } catch (invalid: InvalidPathException) {
            throw IllegalArgumentException(Messages.text("utility.json-format.invalid.jsonPath", invalid.message.orEmpty()), invalid)
        }
    }

    private fun cancellationListener(cancellation: CancellationToken): EvaluationListener =
        EvaluationListener {
            if (cancellation.cancelled) {
                EvaluationListener.EvaluationContinuation.ABORT
            } else {
                EvaluationListener.EvaluationContinuation.CONTINUE
            }
        }

    private fun schemaTextOf(request: UtilityRequest): String? =
        request.secondaryInput?.let { decode(it, request.charset) }?.ifBlank { null }

    private fun parse(text: String): Parsed {
        val node = try {
            mapper.readTree(text)
        } catch (invalid: JacksonException) {
            return invalidOf(text, invalid)
        }
        if (node == null || node.isMissingNode) {
            val offset = text.length
            return Parsed.Invalid(positionAt(text, offset), offset, Messages.text("utility.json-format.reason.empty"), null)
        }
        return Parsed.Document(node)
    }

    private fun invalidOf(text: String, invalid: JacksonException): Parsed.Invalid {
        val location = invalid.location
        val reason = invalid.originalMessage ?: invalid.message.orEmpty()
        val charOffset = location?.charOffset ?: -1L
        val offset = if (charOffset in 0L..text.length.toLong()) charOffset.toInt() else -1
        val position = if (location != null && location.lineNr > 0 && location.columnNr > 0) {
            TextPosition(location.lineNr, location.columnNr)
        } else {
            positionAt(text, if (offset >= 0) offset else text.length)
        }
        return Parsed.Invalid(position, offset.coerceAtLeast(0), reason, invalid)
    }

    private fun write(node: JsonNode, settings: Settings, pretty: Boolean): String {
        var writer = mapper.writer()
        if (settings.sortKeys) writer = writer.with(JsonNodeFeature.WRITE_PROPERTIES_SORTED)
        if (pretty) writer = writer.with(prettyPrinter(settings.indent))
        return writer.writeValueAsString(node)
    }

    private fun prettyPrinter(indent: String): DefaultPrettyPrinter {
        val indenter = DefaultIndenter(indent, LINE_FEED)
        val separators = Separators.createDefaultInstance()
            .withObjectNameValueSpacing(Separators.Spacing.AFTER)
            .withObjectEmptySeparator("")
            .withArrayEmptySeparator("")
        return DefaultPrettyPrinter(separators).withObjectIndenter(indenter).withArrayIndenter(indenter)
    }

    private fun baseDetails(settings: Settings, text: String, output: String): LinkedHashMap<String, String> =
        linkedMapOf(
            DETAIL_MODE to settings.mode,
            DETAIL_SORT_KEYS to settings.sortKeys.toString(),
            DETAIL_INPUT_CHARACTERS to text.length.toString(),
            DETAIL_OUTPUT_CHARACTERS to output.length.toString()
        )

    private fun positionAt(text: String, offset: Int): TextPosition {
        val end = offset.coerceIn(0, text.length)
        var line = 1
        var lineStart = 0
        for (index in 0 until end) {
            if (text[index] == '\n') {
                line++
                lineStart = index + 1
            }
        }
        return TextPosition(line, end - lineStart + 1)
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { optionFinding(it, options[it.key]) }

    private fun optionFinding(option: UtilityOption, value: String?): UtilityFinding? {
        if (value == null) return null
        return when (option) {
            is UtilityOption.Choice ->
                if (value in option.values) null else finding(option.key, "option.invalid.choice", option.values)
            is UtilityOption.Toggle ->
                if (value == TRUE_VALUE || value == FALSE_VALUE) {
                    null
                } else {
                    finding(option.key, "option.invalid.toggle", listOf(TRUE_VALUE, FALSE_VALUE))
                }
            is UtilityOption.IntRange -> integerFinding(option, value)
            is UtilityOption.TextField, is UtilityOption.Charset, is UtilityOption.MultiChoice -> null
        }
    }

    private fun integerFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
        val number = value.trim().toIntOrNull()
        if (number != null && number in option.min..option.max) return null
        val minimum = option.min.toString()
        val maximum = option.max.toString()
        return UtilityFinding(
            option.key,
            Messages.text("option.invalid.integer", minimum, maximum),
            listOf(Messages.text("option.allowed.range", minimum, maximum)),
            null
        )
    }

    private fun finding(optionKey: String, reasonKey: String, allowedValues: List<String>): UtilityFinding =
        UtilityFinding(optionKey, Messages.text(reasonKey), allowedValues, null)

    private fun requiredFinding(optionKey: String): UtilityFinding =
        UtilityFinding(optionKey, Messages.text("option.invalid.required"), emptyList(), null)

    private fun settingsOf(options: Map<String, String>): Settings {
        val width = options[OPTION_INDENT_WIDTH]?.trim()?.toIntOrNull() ?: DEFAULT_INDENT_WIDTH
        val indent = if (options[OPTION_INDENT_STYLE] == INDENT_TABS) TAB else SPACE.repeat(width)
        return Settings(
            mode = options[OPTION_MODE] ?: MODE_PRETTY,
            indent = indent,
            sortKeys = options[OPTION_SORT_KEYS] == TRUE_VALUE,
            jsonPath = options[OPTION_JSON_PATH] ?: DEFAULT_JSON_PATH
        )
    }

    private fun decode(bytes: ByteArray, charset: Charset): String {
        val text = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
        return text.removePrefix(BYTE_ORDER_MARK)
    }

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
        const val ID = "json-format"
        const val OPTION_MODE = "mode"
        const val OPTION_INDENT_WIDTH = "indentWidth"
        const val OPTION_INDENT_STYLE = "indentStyle"
        const val OPTION_SORT_KEYS = "sortKeys"
        const val OPTION_JSON_PATH = "jsonPath"
        const val FINDING_SCHEMA = "schema"
        const val MODE_PRETTY = "PRETTY"
        const val MODE_MINIFY = "MINIFY"
        const val MODE_JSON_PATH = "JSONPATH"
        const val MODE_GENERATE_PATHS = "GENERATE_PATHS"
        const val MODE_GENERATE_SCHEMA = "GENERATE_SCHEMA"
        const val MODE_VALIDATE_SCHEMA = "VALIDATE_SCHEMA"
        const val INDENT_SPACES = "SPACES"
        const val INDENT_TABS = "TABS"
        const val MIN_INDENT_WIDTH = 1
        const val MAX_INDENT_WIDTH = 8
        const val DEFAULT_INDENT_WIDTH = 2
        const val DEFAULT_JSON_PATH = "$"
        const val DETAIL_MODE = "mode"
        const val DETAIL_SORT_KEYS = "sortKeys"
        const val DETAIL_INPUT_CHARACTERS = "inputCharacters"
        const val DETAIL_OUTPUT_CHARACTERS = "outputCharacters"
        const val DETAIL_JSON_PATH = "jsonPath"
        const val DETAIL_DEFINITE = "definite"
        const val DETAIL_MATCH_COUNT = "matchCount"
        const val DETAIL_SCHEMA_VERSION = "schemaVersion"
        const val DETAIL_VALID = "valid"
        const val DETAIL_ERROR_COUNT = "errorCount"
        val MODES: List<String> = listOf(MODE_PRETTY, MODE_MINIFY, MODE_JSON_PATH, MODE_GENERATE_PATHS, MODE_VALIDATE_SCHEMA, MODE_GENERATE_SCHEMA)
        val INDENT_STYLES: List<String> = listOf(INDENT_SPACES, INDENT_TABS)
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private const val LINE_FEED = "\n"
        private const val TAB = "\t"
        private const val SPACE = " "
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private val NO_MATCH = Any()
        private fun label(optionKey: String): String = Messages.text("utility.json-format.option.$optionKey")
    }
}
