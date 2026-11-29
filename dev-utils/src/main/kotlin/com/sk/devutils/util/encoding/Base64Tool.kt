package com.sk.devutils.util.encoding
import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.OutputKinds
import com.sk.devutils.util.spi.ReverseRule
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
import java.text.ParseException
import java.util.Locale
import java.util.concurrent.CancellationException
class Base64FormatException(
    val position: TextPosition,
    val offset: Int,
    val reason: String
) : ParseException(reason, offset)
class Base64Tool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.base64.name"),
        category = UtilityCategory.ENCODING,
        summary = Messages.text("utility.base64.summary"),
        inputKind = InputKind.TEXT_OR_FILE,
        options = listOf(
            UtilityOption.Choice(MODE, label(MODE), MODES, MODE_ENCODE),
            UtilityOption.Choice(VARIANT, label(VARIANT), Base64Variant.names, Base64Variant.STANDARD.name),
            UtilityOption.Toggle(WRAP_LINES, label(WRAP_LINES), false, ENCODING),
            UtilityOption.IntRange(
                WRAP_WIDTH,
                label(WRAP_WIDTH),
                MIN_WRAP_WIDTH,
                MAX_WRAP_WIDTH,
                MIME_LINE_LENGTH,
                OptionCondition.IsTrue(WRAP_LINES)
            ),
            UtilityOption.Choice(
                LINE_SEPARATOR,
                label(LINE_SEPARATOR),
                Base64LineSeparator.names,
                Base64LineSeparator.CRLF.name,
                OptionCondition.IsTrue(WRAP_LINES)
            ),
            UtilityOption.Charset(INPUT_CHARSET, label(INPUT_CHARSET), DEFAULT_CHARSET, ENCODING),
            UtilityOption.Charset(OUTPUT_CHARSET, label(OUTPUT_CHARSET), DEFAULT_CHARSET, DECODING),
            UtilityOption.Toggle(DATA_URI, label(DATA_URI), false, ENCODING)
        ),
        syntaxStyle = SyntaxStyle.BASE64,
        isSecurityTool = false,
        autoRunDefault = true,
        reverse = ReverseRule(MODE, mapOf(MODE_ENCODE to MODE_DECODE, MODE_DECODE to MODE_ENCODE))
    )
    private class Settings(
        val decode: Boolean,
        val variant: Base64Variant,
        val wrapLines: Boolean,
        val wrapWidth: Int,
        val separator: Base64LineSeparator,
        val inputCharset: Charset,
        val outputCharset: Charset,
        val dataUri: Boolean
    )
    private sealed interface Decoding {
        class Decoded(val bytes: ByteArray, val usedAlternate: Boolean, val dataUriMimeType: String?) : Decoding
        class Invalid(val position: TextPosition, val offset: Int, val reason: String) : Decoding
    }
    private class EncodePayload(val bytes: ByteArray, val mimeType: String)
    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        if (!settings.decode) return emptyList()
        val outcome = decodeText(String(request.input, request.charset), settings.variant, request.cancellation)
        return if (outcome is Decoding.Invalid) {
            listOf(UtilityFinding(null, outcome.reason, emptyList(), outcome.position))
        } else {
            emptyList()
        }
    }
    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val settings = settingsOf(request.options)
        checkCancelled(request.cancellation)
        return if (settings.decode) decode(request, settings) else encode(request, settings)
    }
    override fun supportsStreaming(): Boolean = false
    private fun encode(request: UtilityRequest, settings: Settings): UtilityResult {
        val payload = encodePayload(request.input, request.charset, settings.inputCharset)
        checkCancelled(request.cancellation)
        val warnings = mutableListOf<String>()
        val body = encodeBody(payload.bytes, settings, request.cancellation)
        val text = if (settings.dataUri) {
            if (settings.wrapLines) warnings += Messages.text("utility.base64.warning.dataUriUnwrapped")
            DATA_URI_SCHEME + payload.mimeType + DATA_URI_BASE64_MARKER + body
        } else {
            body
        }
        checkCancelled(request.cancellation)
        val details = linkedMapOf(
            DETAIL_MODE to MODE_ENCODE,
            DETAIL_VARIANT to settings.variant.name,
            DETAIL_INPUT_BYTES to payload.bytes.size.toString(),
            DETAIL_OUTPUT_CHARACTERS to text.length.toString(),
            DETAIL_MIME_TYPE to payload.mimeType
        )
        return UtilityResult(text.toByteArray(request.charset), SyntaxStyle.BASE64, details, warnings, null)
    }
    private fun encodePayload(input: ByteArray, requestCharset: Charset, inputCharset: Charset): EncodePayload {
        Base64ImagePreview.detect(input)?.let { return EncodePayload(input, it.mimeType) }
        val text = decodeStrict(input, requestCharset) ?: return EncodePayload(input, BINARY_MIME_TYPE)
        val mimeType = TEXT_MIME_PREFIX + inputCharset.name()
        if (inputCharset == requestCharset) return EncodePayload(input, mimeType)
        return EncodePayload(encodeStrict(text, inputCharset), mimeType)
    }
    private fun encodeBody(bytes: ByteArray, settings: Settings, cancellation: CancellationToken): String {
        val variant = settings.variant
        if (variant == Base64Variant.MIME && !settings.wrapLines && !settings.dataUri) {
            return EncodingCodec.encode(bytes, EncodingScheme.BASE64_MIME)
        }
        val encoded = EncodingCodec.encode(bytes, variant.unwrappedScheme)
        val unwrapped = if (variant.padded) encoded else encoded.trimEnd(PADDING)
        if (!settings.wrapLines || settings.dataUri) return unwrapped
        return wrap(unwrapped, settings.wrapWidth, settings.separator.text, cancellation)
    }
    private fun wrap(text: String, width: Int, separator: String, cancellation: CancellationToken): String {
        if (text.length <= width) return text
        val builder = StringBuilder(text.length + (text.length / width) * separator.length)
        var start = 0
        while (start < text.length) {
            checkCancelled(cancellation)
            if (start > 0) builder.append(separator)
            val end = minOf(start + width, text.length)
            builder.append(text, start, end)
            start = end
        }
        return builder.toString()
    }
    private fun decode(request: UtilityRequest, settings: Settings): UtilityResult {
        val decoded = when (val outcome = decodeText(String(request.input, request.charset), settings.variant, request.cancellation)) {
            is Decoding.Invalid -> throw Base64FormatException(outcome.position, outcome.offset, outcome.reason)
            is Decoding.Decoded -> outcome
        }
        val warnings = mutableListOf<String>()
        if (decoded.usedAlternate) {
            warnings += Messages.text("utility.base64.warning.alternateAlphabet", alphabetName(!settings.variant.urlSafe))
        }
        val details = linkedMapOf(
            DETAIL_MODE to MODE_DECODE,
            DETAIL_VARIANT to settings.variant.name,
            DETAIL_DECODED_BYTES to decoded.bytes.size.toString()
        )
        decoded.dataUriMimeType?.let { details[DETAIL_DATA_URI_MIME_TYPE] = it }
        checkCancelled(request.cancellation)
        val imageType = Base64ImagePreview.detect(decoded.bytes)
            ?: return decodedResult(decoded.bytes, settings.outputCharset, request.charset, details, warnings)
        details[DETAIL_MIME_TYPE] = imageType.mimeType
        val preview = Base64ImagePreview.preview(decoded.bytes, imageType)
        if (preview == null) {
            warnings += Messages.text("utility.base64.warning.previewUnavailable", imageType.format)
        } else {
            details[DETAIL_IMAGE_WIDTH] = preview.width.toString()
            details[DETAIL_IMAGE_HEIGHT] = preview.height.toString()
        }
        val extension = OutputKinds.sniff(decoded.bytes)?.first ?: imageType.format.lowercase(Locale.ROOT)
        return UtilityResult(
            decoded.bytes,
            SyntaxStyle.NONE,
            details,
            warnings,
            preview,
            OutputKind.BINARY,
            extension,
            imageType.mimeType
        )
    }
    private fun decodedResult(
        bytes: ByteArray,
        outputCharset: Charset,
        requestCharset: Charset,
        details: Map<String, String>,
        warnings: MutableList<String>
    ): UtilityResult {
        val text = decodeStrict(bytes, outputCharset)
        if (text != null && OutputKinds.classify(bytes, outputCharset) == OutputKind.TEXT) {
            val output = if (outputCharset == requestCharset) bytes else encodeStrict(text, requestCharset)
            return UtilityResult(output, SyntaxStyle.NONE, details, warnings, null)
        }
        if (text == null) warnings += Messages.text("utility.base64.warning.notText", outputCharset.name())
        return OutputKinds.asBinary(UtilityResult(bytes, SyntaxStyle.NONE, details, warnings, null))
    }
    private fun decodeText(text: String, variant: Base64Variant, cancellation: CancellationToken): Decoding {
        checkCancelled(cancellation)
        val header = dataUriHeader(text)
        val bodyStart = header?.second ?: 0
        val body = text.substring(bodyStart)
        val primary = EncodingCodec.decode(body, variant.scheme)
        if (primary is DecodeResult.Success) return Decoding.Decoded(primary.bytes, false, header?.first)
        checkCancelled(cancellation)
        val alternate = EncodingCodec.decode(body, variant.alternateScheme)
        if (alternate is DecodeResult.Success) return Decoding.Decoded(alternate.bytes, true, header?.first)
        val offset = bodyStart + (primary as DecodeResult.Failure).error.position
        return Decoding.Invalid(positionOf(text, offset), offset, invalidReason(text, bodyStart, offset, variant))
    }
    private fun dataUriHeader(text: String): Pair<String?, Int>? {
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0 || !text.startsWith(DATA_URI_SCHEME, start, ignoreCase = true)) return null
        val comma = text.indexOf(',', start)
        if (comma < 0) return null
        val header = text.substring(start + DATA_URI_SCHEME.length, comma)
        if (!header.endsWith(DATA_URI_BASE64_PARAMETER, ignoreCase = true)) return null
        val mimeType = header.substringBefore(';').trim().ifEmpty { null }
        return mimeType to comma + 1
    }
    private fun invalidReason(text: String, bodyStart: Int, offset: Int, variant: Base64Variant): String {
        val character = text[offset]
        val shown = displayOf(text, offset)
        val otherAlphabet = if (variant.urlSafe) STANDARD_ONLY_CHARACTERS else URL_SAFE_ONLY_CHARACTERS
        return when {
            character in otherAlphabet -> Messages.text(
                "utility.base64.invalid.alphabet",
                shown,
                alphabetName(!variant.urlSafe),
                alphabetName(variant.urlSafe),
                variantName(variant.alternateVariant)
            )
            text.indexOf(PADDING, bodyStart) in bodyStart until offset ->
                Messages.text("utility.base64.invalid.padding", shown)
            else -> Messages.text("utility.base64.invalid.character", shown)
        }
    }
    private fun displayOf(text: String, offset: Int): String {
        val codePoint = text.codePointAt(offset)
        return if (Character.isISOControl(codePoint) || Character.isWhitespace(codePoint)) {
            String.format(Locale.ROOT, CODE_POINT_FORMAT, codePoint)
        } else {
            String(Character.toChars(codePoint))
        }
    }
    private fun positionOf(text: String, offset: Int): TextPosition {
        var line = 1
        var lineStart = 0
        for (index in 0 until offset) {
            if (text[index] == '\n') {
                line++
                lineStart = index + 1
            }
        }
        return TextPosition(line, offset - lineStart + 1)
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
            is UtilityOption.Charset ->
                if (charsetOrNull(value) != null) {
                    null
                } else {
                    UtilityFinding(option.key, Messages.text("option.invalid.charset", value), SUGGESTED_CHARSETS, null)
                }
            is UtilityOption.TextField, is UtilityOption.MultiChoice -> null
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
    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        decode = options[MODE] == MODE_DECODE,
        variant = Base64Variant.of(options[VARIANT]) ?: Base64Variant.STANDARD,
        wrapLines = options[WRAP_LINES] == TRUE_VALUE,
        wrapWidth = options[WRAP_WIDTH]?.trim()?.toIntOrNull() ?: MIME_LINE_LENGTH,
        separator = Base64LineSeparator.of(options[LINE_SEPARATOR]) ?: Base64LineSeparator.CRLF,
        inputCharset = charsetOrNull(options[INPUT_CHARSET] ?: DEFAULT_CHARSET) ?: Charsets.UTF_8,
        outputCharset = charsetOrNull(options[OUTPUT_CHARSET] ?: DEFAULT_CHARSET) ?: Charsets.UTF_8,
        dataUri = options[DATA_URI] == TRUE_VALUE
    )
    private fun charsetOrNull(name: String): Charset? =
        try {
            Charset.forName(name.trim())
        } catch (invalid: IllegalArgumentException) {
            null
        }
    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? =
        try {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (undecodable: CharacterCodingException) {
            null
        }
    private fun encodeStrict(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }
    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ID)
    }
    private fun alphabetName(urlSafe: Boolean): String =
        Messages.text(if (urlSafe) "utility.base64.alphabet.urlSafe" else "utility.base64.alphabet.standard")
    private fun variantName(variant: Base64Variant): String = Messages.text("utility.base64.variant." + variant.name)
    companion object {
        const val ID = "base64"
        const val MODE = "mode"
        const val VARIANT = "variant"
        const val WRAP_LINES = "wrapLines"
        const val WRAP_WIDTH = "wrapWidth"
        const val LINE_SEPARATOR = "lineSeparator"
        const val INPUT_CHARSET = "inputCharset"
        const val OUTPUT_CHARSET = "outputCharset"
        const val DATA_URI = "dataUri"
        const val MODE_ENCODE = "ENCODE"
        const val MODE_DECODE = "DECODE"
        const val MIN_WRAP_WIDTH = 4
        const val MAX_WRAP_WIDTH = 1024
        const val MIME_LINE_LENGTH = 76
        const val DETAIL_MODE = "mode"
        const val DETAIL_VARIANT = "variant"
        const val DETAIL_INPUT_BYTES = "inputBytes"
        const val DETAIL_OUTPUT_CHARACTERS = "outputCharacters"
        const val DETAIL_DECODED_BYTES = "decodedBytes"
        const val DETAIL_MIME_TYPE = "mimeType"
        const val DETAIL_DATA_URI_MIME_TYPE = "dataUriMimeType"
        const val DETAIL_IMAGE_WIDTH = "imageWidth"
        const val DETAIL_IMAGE_HEIGHT = "imageHeight"
        val MODES: List<String> = listOf(MODE_ENCODE, MODE_DECODE)
        private const val DEFAULT_CHARSET = "UTF-8"
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private const val PADDING = '='
        private const val DATA_URI_SCHEME = "data:"
        private const val DATA_URI_BASE64_PARAMETER = ";base64"
        private const val DATA_URI_BASE64_MARKER = ";base64,"
        private const val TEXT_MIME_PREFIX = "text/plain;charset="
        private const val BINARY_MIME_TYPE = "application/octet-stream"
        private const val STANDARD_ONLY_CHARACTERS = "+/"
        private const val URL_SAFE_ONLY_CHARACTERS = "-_"
        private const val CODE_POINT_FORMAT = "U+%04X"
        private val SUGGESTED_CHARSETS = listOf("UTF-8", "UTF-16", "ISO-8859-1", "US-ASCII")
        private val ENCODING = OptionCondition.Equals(MODE, MODE_ENCODE)
        private val DECODING = OptionCondition.Equals(MODE, MODE_DECODE)
        private fun label(optionKey: String): String = Messages.text("utility.base64.option.$optionKey")
    }
}
