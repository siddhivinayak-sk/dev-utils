package com.sk.devutils.util.text

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlin.random.Random

class TextActionInputException(
    message: String,
    val position: Int? = null,
    val parameter: String? = null
) : IllegalArgumentException(message)

enum class TextParameterKind { TEXT, INTEGER, CHOICE, CHARSET }

data class TextActionParameter(
    val key: String,
    val label: String,
    val default: String,
    val kind: TextParameterKind = TextParameterKind.TEXT,
    val choices: List<String> = emptyList(),
    val min: Int? = null,
    val max: Int? = null,
    val allowEmpty: Boolean = true
)

interface ParameterizedTextAction : TextAction {
    val parameters: List<TextActionParameter>
}

class ResolvedParams(private val values: Map<String, String>) {
    fun text(key: String): String = values.getValue(key)

    fun int(key: String): Int = values.getValue(key).toInt()

    fun choice(key: String): String = values.getValue(key)

    fun charset(key: String = "charset"): Charset = Charset.forName(values.getValue(key))

    fun delimiter(key: String): String = TextParameters.unescapeDelimiter(values.getValue(key))

    fun random(): Random {
        val seed = values["seed"].orEmpty()
        return if (seed.isBlank()) Random.Default else Random(seed.trim().toLongOrNull() ?: seed.hashCode().toLong())
    }
}

object TextParameters {

    fun resolve(declared: List<TextActionParameter>, raw: Map<String, String>): ResolvedParams {
        val out = LinkedHashMap<String, String>()
        for (parameter in declared) {
            out[parameter.key] = validate(parameter, raw[parameter.key] ?: parameter.default)
        }
        return ResolvedParams(out)
    }

    fun unescapeDelimiter(value: String): String {
        if (!value.contains('\\')) return value
        val out = StringBuilder()
        var index = 0
        while (index < value.length) {
            val c = value[index]
            if (c == '\\' && index + 1 < value.length) {
                when (value[index + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    '\\' -> out.append('\\')
                    else -> out.append(c).append(value[index + 1])
                }
                index += 2
            } else {
                out.append(c)
                index++
            }
        }
        return out.toString()
    }

    private fun validate(parameter: TextActionParameter, value: String): String {
        val key = parameter.key
        return when (parameter.kind) {
            TextParameterKind.TEXT -> {
                if (!parameter.allowEmpty && value.isEmpty()) {
                    throw TextActionInputException("${parameter.label} must not be empty", parameter = key)
                }
                value
            }
            TextParameterKind.INTEGER -> {
                val number = value.trim().toIntOrNull()
                    ?: throw TextActionInputException("${parameter.label} must be a whole number", parameter = key)
                val min = parameter.min
                val max = parameter.max
                if (min != null && number < min) {
                    throw TextActionInputException("${parameter.label} must be at least $min", parameter = key)
                }
                if (max != null && number > max) {
                    throw TextActionInputException("${parameter.label} must be at most $max", parameter = key)
                }
                number.toString()
            }
            TextParameterKind.CHOICE ->
                parameter.choices.firstOrNull { it.equals(value.trim(), ignoreCase = true) }
                    ?: throw TextActionInputException(
                        "${parameter.label} must be one of ${parameter.choices.joinToString()}",
                        parameter = key
                    )
            TextParameterKind.CHARSET -> {
                val name = value.trim()
                val supported = try {
                    Charset.isSupported(name)
                } catch (failure: IllegalArgumentException) {
                    false
                }
                if (!supported) throw TextActionInputException("Unsupported charset '$name'", parameter = key)
                Charset.forName(name).name()
            }
        }
    }
}

internal enum class Span { EXACT, LINES }

internal class LineBlock(val lines: List<String>, val trailingNewline: Boolean) {
    fun with(newLines: List<String>): String {
        if (newLines.isEmpty()) return ""
        return newLines.joinToString("\n") + if (trailingNewline) "\n" else ""
    }

    companion object {
        fun of(text: String): LineBlock {
            if (text.isEmpty()) return LineBlock(listOf(""), false)
            val trailing = text.endsWith("\n")
            val body = if (trailing) text.dropLast(1) else text
            return LineBlock(body.split("\n"), trailing)
        }
    }
}

internal class ActionContext(
    val text: String,
    val start: Int,
    val end: Int,
    val hasSelection: Boolean,
    val params: ResolvedParams
) {
    val segment: String get() = text.substring(start, end)

    fun lineRange(lineCount: Int): IntRange {
        val lastIndex = (lineCount - 1).coerceAtLeast(0)
        if (hasSelection) {
            val first = countNewlines(0, start)
            val last = first + countNewlines(start, end)
            return first.coerceAtMost(lastIndex)..last.coerceAtMost(lastIndex)
        }
        val line = (params.int(LINE_KEY) - 1).coerceIn(0, lastIndex)
        return line..line
    }

    private fun countNewlines(from: Int, to: Int): Int {
        var count = 0
        for (index in from until to) if (text[index] == '\n') count++
        return count
    }

    companion object {
        const val LINE_KEY = "line"
    }
}

internal val LINE_PARAMETER = TextActionParameter(
    ActionContext.LINE_KEY,
    "Current line (used when nothing is selected)",
    "1",
    TextParameterKind.INTEGER,
    min = 1
)

internal val SEED_PARAMETER = TextActionParameter("seed", "Seed (optional)", "")

internal val CHARSET_PARAMETER = TextActionParameter("charset", "Charset", "UTF-8", TextParameterKind.CHARSET)

internal val ORDER_PARAMETER = TextActionParameter(
    "order",
    "Order",
    "asc",
    TextParameterKind.CHOICE,
    choices = listOf("asc", "desc")
)

internal class TransformAction(
    override val id: TextActionId,
    override val group: TextActionGroup,
    override val name: String,
    override val description: String,
    override val keywords: List<String>,
    override val shortcut: String?,
    override val removesContent: Boolean,
    override val changesLineEndings: Boolean,
    override val parameters: List<TextActionParameter>,
    private val span: Span,
    private val wholeOutput: Boolean,
    private val body: (ActionContext) -> String
) : ParameterizedTextAction {

    override fun apply(input: CharSequence, selection: IntRange?, params: Map<String, String>): TextActionResult {
        val resolved = TextParameters.resolve(parameters, params)
        val text = input.toString()
        val hasSelection = selection != null && !selection.isEmpty()
        var start = 0
        var end = text.length
        if (hasSelection) {
            start = selection!!.first.coerceIn(0, text.length)
            end = (selection.last + 1).coerceIn(start, text.length)
            if (span == Span.LINES) {
                start = text.lastIndexOf('\n', start - 1) + 1
                end = if (end > start && text[end - 1] == '\n') {
                    end - 1
                } else {
                    val next = text.indexOf('\n', end)
                    if (next < 0) text.length else next
                }
            }
        }
        val produced = try {
            body(ActionContext(text, start, end, hasSelection, resolved))
        } catch (failure: TextActionInputException) {
            val offset = if (wholeOutput) 0 else start
            throw TextActionInputException(failure.message.orEmpty(), failure.position?.plus(offset), failure.parameter)
        }
        val output = if (wholeOutput) produced else text.substring(0, start) + produced + text.substring(end)
        return if (output == text) TextActionResult.unchanged(text) else TextActionResult.between(text, output)
    }
}

internal fun action(
    id: String,
    group: TextActionGroup,
    name: String,
    description: String,
    keywords: List<String> = emptyList(),
    parameters: List<TextActionParameter> = emptyList(),
    removesContent: Boolean = false,
    span: Span = Span.EXACT,
    wholeOutput: Boolean = false,
    changesLineEndings: Boolean = false,
    shortcut: String? = null,
    body: (ActionContext) -> String
): TextAction = TransformAction(
    TextActionId(id), group, name, description, keywords, shortcut,
    removesContent, changesLineEndings, parameters, span, wholeOutput, body
)

internal fun lineAction(
    id: String,
    group: TextActionGroup,
    name: String,
    description: String,
    keywords: List<String> = emptyList(),
    parameters: List<TextActionParameter> = emptyList(),
    removesContent: Boolean = false,
    transform: (List<String>, ResolvedParams) -> List<String>
): TextAction = action(
    id, group, name, description, keywords, parameters, removesContent, span = Span.LINES
) { context ->
    val block = LineBlock.of(context.segment)
    block.with(transform(block.lines, context.params))
}

internal fun perLineAction(
    id: String,
    group: TextActionGroup,
    name: String,
    description: String,
    keywords: List<String> = emptyList(),
    parameters: List<TextActionParameter> = emptyList(),
    removesContent: Boolean = false,
    transform: (String, ResolvedParams) -> String
): TextAction = lineAction(id, group, name, description, keywords, parameters, removesContent) { lines, params ->
    lines.map { transform(it, params) }
}

internal fun currentLineAction(
    id: String,
    group: TextActionGroup,
    name: String,
    description: String,
    keywords: List<String> = emptyList(),
    removesContent: Boolean = false,
    transform: (List<String>, IntRange) -> List<String>
): TextAction = action(
    id, group, name, description, keywords, listOf(LINE_PARAMETER), removesContent,
    span = Span.LINES, wholeOutput = true
) { context ->
    val block = LineBlock.of(context.text)
    block.with(transform(block.lines, context.lineRange(block.lines.size)))
}

internal class SourceBytes {
    private val buffer = ByteArrayOutputStream()
    private val sources = ArrayList<Int>()

    fun add(value: Int, position: Int) {
        buffer.write(value)
        sources.add(position)
    }

    fun addAll(values: ByteArray, position: Int) {
        for (value in values) add(value.toInt() and 0xFF, position)
    }

    fun toByteArray(): ByteArray = buffer.toByteArray()

    fun positionOf(byteIndex: Int): Int = sources.getOrElse(byteIndex) { sources.lastOrNull() ?: 0 }
}

internal object TextCodecs {

    fun encodeStrict(text: String, charset: Charset): ByteArray {
        val encoder = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val input = CharBuffer.wrap(text)
        val output = ByteBuffer.allocate((text.length * encoder.maxBytesPerChar()).toInt() + 16)
        val result = encoder.encode(input, output, true)
        if (result.isError) {
            throw TextActionInputException(
                "The character at position ${input.position()} cannot be encoded as ${charset.name()}",
                input.position()
            )
        }
        encoder.flush(output)
        output.flip()
        return ByteArray(output.remaining()).also { output.get(it) }
    }

    fun decodeStrict(source: SourceBytes, charset: Charset): String {
        val bytes = source.toByteArray()
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val input = ByteBuffer.wrap(bytes)
        val output = CharBuffer.allocate((bytes.size * decoder.maxCharsPerByte()).toInt() + 16)
        val result = decoder.decode(input, output, true)
        if (result.isError) {
            val position = source.positionOf(input.position())
            throw TextActionInputException(
                "The bytes at position $position are not valid ${charset.name()}",
                position
            )
        }
        decoder.flush(output)
        output.flip()
        return output.toString()
    }

    fun isHexDigit(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}

object TextInputDetection {

    fun charset(text: CharSequence): String {
        var ascii = true
        var index = 0
        while (index < text.length) {
            val c = text[index]
            if (c.code >= 0x80) ascii = false
            if (Character.isHighSurrogate(c)) {
                if (index + 1 >= text.length || !Character.isLowSurrogate(text[index + 1])) return "Invalid UTF-16"
                index++
            } else if (Character.isLowSurrogate(c)) {
                return "Invalid UTF-16"
            }
            index++
        }
        return if (ascii) "ASCII" else "UTF-8"
    }
}
