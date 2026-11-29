package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.app.UtilityLimits
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

class GzipTool(maxOutputBytes: Long = UtilityLimits.DEFAULT_MAX_INPUT_BYTES) : Utility {

    enum class Direction { COMPRESS, DECOMPRESS }

    enum class Algorithm { GZIP, ZLIB, DEFLATE }

    enum class InputEncoding { BASE64, HEX, RAW }

    private data class Settings(
        val direction: Direction,
        val algorithm: Algorithm,
        val level: Int,
        val inputEncoding: InputEncoding
    )

    private sealed interface DecodedInput {
        class Bytes(val bytes: ByteArray) : DecodedInput
        class Invalid(val finding: UtilityFinding) : DecodedInput
    }

    init {
        require(maxOutputBytes > 0) { "maxOutputBytes must be positive" }
    }

    val outputLimitBytes: Long = maxOutputBytes.coerceAtMost(MAX_ARRAY_BYTES)

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.gzip.name"),
        category = UtilityCategory.ENCODING,
        summary = Messages.text("utility.gzip.summary"),
        inputKind = InputKind.TEXT_OR_FILE,
        options = listOf(
            UtilityOption.Choice(
                DIRECTION,
                Messages.text("utility.gzip.option.direction"),
                Direction.entries.map { it.name },
                Direction.COMPRESS.name
            ),
            UtilityOption.Choice(
                ALGORITHM,
                Messages.text("utility.gzip.option.algorithm"),
                Algorithm.entries.map { it.name },
                Algorithm.GZIP.name
            ),
            UtilityOption.IntRange(
                LEVEL,
                Messages.text("utility.gzip.option.level"),
                MIN_LEVEL,
                MAX_LEVEL,
                DEFAULT_LEVEL,
                OptionCondition.Equals(DIRECTION, Direction.COMPRESS.name)
            ),
            UtilityOption.Choice(
                INPUT_ENCODING,
                Messages.text("utility.gzip.option.inputEncoding"),
                InputEncoding.entries.map { it.name },
                InputEncoding.BASE64.name,
                OptionCondition.Equals(DIRECTION, Direction.DECOMPRESS.name)
            )
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        reverse = ReverseRule(DIRECTION, mapOf(Direction.COMPRESS.name to Direction.DECOMPRESS.name, Direction.DECOMPRESS.name to Direction.COMPRESS.name))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        if (settings.direction == Direction.COMPRESS) return emptyList()
        val compressed = when (val decoded = decodeInput(request, settings.inputEncoding)) {
            is DecodedInput.Bytes -> decoded.bytes
            is DecodedInput.Invalid -> return listOf(decoded.finding)
        }
        if (readable(settings.algorithm, compressed, request.cancellation)) return emptyList()
        return listOf(mismatchFinding(settings.algorithm, compressed, request.cancellation))
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        return when (settings.direction) {
            Direction.COMPRESS -> compress(request, settings)
            Direction.DECOMPRESS -> decompress(request, settings)
        }
    }

    override fun supportsStreaming(): Boolean = false

    private fun compress(request: UtilityRequest, settings: Settings): UtilityResult {
        val original = request.input
        val compressed = deflate(settings.algorithm, settings.level, original, request.cancellation)
        val encoded = EncodingCodec.encode(compressed, EncodingScheme.BASE64)
        val details = linkedMapOf(
            DETAIL_ALGORITHM to settings.algorithm.name,
            DETAIL_LEVEL to settings.level.toString(),
            DETAIL_ORIGINAL_SIZE to original.size.toString(),
            DETAIL_COMPRESSED_SIZE to compressed.size.toString(),
            DETAIL_RATIO to ratio(original.size, compressed.size)
        )
        return UtilityResult(encoded.toByteArray(request.charset), SyntaxStyle.BASE64, details, emptyList(), null)
    }

    private fun decompress(request: UtilityRequest, settings: Settings): UtilityResult {
        val compressed = when (val decoded = decodeInput(request, settings.inputEncoding)) {
            is DecodedInput.Bytes -> decoded.bytes
            is DecodedInput.Invalid -> throw IllegalArgumentException(decoded.finding.reason)
        }
        val original = try {
            inflate(settings.algorithm, compressed, outputLimitBytes, true, request.cancellation)
        } catch (failure: IOException) {
            val alternatives = alternativesFor(settings.algorithm, compressed, request.cancellation)
            throw GzipFormatFailure(settings.algorithm.name, alternatives.map { it.name }, failure)
        }
        val details = linkedMapOf(
            DETAIL_ALGORITHM to settings.algorithm.name,
            DETAIL_ORIGINAL_SIZE to original.size.toString(),
            DETAIL_COMPRESSED_SIZE to compressed.size.toString(),
            DETAIL_RATIO to ratio(original.size, compressed.size)
        )
        return OutputKinds.classified(UtilityResult(original, SyntaxStyle.NONE, details, emptyList(), null), request.charset)
    }

    private fun deflate(algorithm: Algorithm, level: Int, data: ByteArray, cancellation: CancellationToken): ByteArray {
        val output = ByteArrayOutputStream()
        val deflater = if (algorithm == Algorithm.GZIP) null else Deflater(level, algorithm == Algorithm.DEFLATE)
        try {
            openDeflating(output, level, deflater).use { stream ->
                var offset = 0
                while (offset < data.size) {
                    checkCancelled(cancellation)
                    val length = minOf(BUFFER_SIZE, data.size - offset)
                    stream.write(data, offset, length)
                    offset += length
                }
            }
        } finally {
            deflater?.end()
        }
        return output.toByteArray()
    }

    private fun openDeflating(output: OutputStream, level: Int, deflater: Deflater?): OutputStream =
        if (deflater == null) {
            object : GZIPOutputStream(output, BUFFER_SIZE) {
                init {
                    def.setLevel(level)
                }
            }
        } else {
            DeflaterOutputStream(output, deflater, BUFFER_SIZE)
        }

    private fun inflate(
        algorithm: Algorithm,
        data: ByteArray,
        limit: Long,
        enforceLimit: Boolean,
        cancellation: CancellationToken
    ): ByteArray {
        val inflater = if (algorithm == Algorithm.GZIP) null else Inflater(algorithm == Algorithm.DEFLATE)
        try {
            return openInflating(data, inflater).use { drain(it, limit, enforceLimit, cancellation) }
        } finally {
            inflater?.end()
        }
    }

    private fun openInflating(data: ByteArray, inflater: Inflater?): InputStream {
        val source = ByteArrayInputStream(data)
        return if (inflater == null) GZIPInputStream(source, BUFFER_SIZE) else InflaterInputStream(source, inflater, BUFFER_SIZE)
    }

    private fun drain(stream: InputStream, limit: Long, enforceLimit: Boolean, cancellation: CancellationToken): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE)
        while (output.size() < limit) {
            checkCancelled(cancellation)
            val wanted = minOf(buffer.size.toLong(), limit - output.size()).toInt()
            val read = stream.read(buffer, 0, wanted)
            if (read < 0) return output.toByteArray()
            output.write(buffer, 0, read)
        }
        if (enforceLimit && stream.read() >= 0) throw GzipOutputLimitExceeded(limit)
        return output.toByteArray()
    }

    private fun readable(algorithm: Algorithm, data: ByteArray, cancellation: CancellationToken): Boolean =
        try {
            inflate(algorithm, data, PROBE_BYTES.coerceAtMost(outputLimitBytes), false, cancellation)
            true
        } catch (failure: IOException) {
            false
        }

    private fun alternativesFor(algorithm: Algorithm, data: ByteArray, cancellation: CancellationToken): List<Algorithm> =
        Algorithm.entries.filter { it != algorithm && readable(it, data, cancellation) }

    private fun mismatchFinding(algorithm: Algorithm, data: ByteArray, cancellation: CancellationToken): UtilityFinding {
        val alternatives = alternativesFor(algorithm, data, cancellation)
        val selected = displayName(algorithm)
        val reason = if (alternatives.isEmpty()) {
            Messages.text("utility.gzip.mismatch.unknown", selected)
        } else {
            Messages.text("utility.gzip.mismatch.suggest", selected, alternatives.joinToString(", ") { displayName(it) })
        }
        val suggested = alternatives.ifEmpty { Algorithm.entries.filter { it != algorithm } }
        return UtilityFinding(ALGORITHM, reason, suggested.map { it.name }, null)
    }

    private fun decodeInput(request: UtilityRequest, encoding: InputEncoding): DecodedInput {
        if (encoding == InputEncoding.RAW) return DecodedInput.Bytes(request.input)
        val text = String(request.input, request.charset)
        val scheme = if (encoding == InputEncoding.HEX) EncodingScheme.HEX else EncodingScheme.BASE64
        return when (val decoded = EncodingCodec.decode(text, scheme)) {
            is DecodeResult.Success -> DecodedInput.Bytes(decoded.bytes)
            is DecodeResult.Failure -> DecodedInput.Invalid(
                UtilityFinding(null, decoded.error.reason, emptyList(), positionOf(text, decoded.error.position))
            )
        }
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option -> options[option.key]?.let { checkOption(option, it) } }

    private fun checkOption(option: UtilityOption, value: String): UtilityFinding? = when (option) {
        is UtilityOption.Choice ->
            if (value in option.values) null else UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
        is UtilityOption.IntRange -> levelFinding(option, value)
        else -> null
    }

    private fun levelFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
        val number = value.trim().toIntOrNull()
        if (number != null && number in option.min..option.max) return null
        val min = option.min.toString()
        val max = option.max.toString()
        val allowed = listOf(Messages.text("option.allowed.range", min, max))
        return UtilityFinding(option.key, Messages.text("option.invalid.integer", min, max), allowed, null)
    }

    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        direction = Direction.valueOf(options[DIRECTION] ?: Direction.COMPRESS.name),
        algorithm = Algorithm.valueOf(options[ALGORITHM] ?: Algorithm.GZIP.name),
        level = options[LEVEL]?.trim()?.toInt() ?: DEFAULT_LEVEL,
        inputEncoding = InputEncoding.valueOf(options[INPUT_ENCODING] ?: InputEncoding.BASE64.name)
    )

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw GzipOperationCancelled()
    }

    private fun ratio(originalSize: Int, compressedSize: Int): String =
        if (originalSize == 0) {
            Messages.text("utility.gzip.ratio.undefined")
        } else {
            String.format(Locale.ROOT, "%.2f%%", compressedSize * PERCENT / originalSize)
        }

    private fun displayName(algorithm: Algorithm): String = Messages.text("utility.gzip.algorithm.${algorithm.name}")

    private fun positionOf(text: String, index: Int): TextPosition {
        val end = index.coerceIn(0, text.length)
        val line = 1 + text.take(end).count { it == '\n' }
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return TextPosition(line, end - lineStart + 1)
    }

    companion object {
        const val ID = "gzip"
        const val DIRECTION = "direction"
        const val ALGORITHM = "algorithm"
        const val LEVEL = "level"
        const val INPUT_ENCODING = "inputEncoding"
        const val DETAIL_ALGORITHM = "algorithm"
        const val DETAIL_LEVEL = "level"
        const val DETAIL_ORIGINAL_SIZE = "originalSize"
        const val DETAIL_COMPRESSED_SIZE = "compressedSize"
        const val DETAIL_RATIO = "ratio"
        const val MIN_LEVEL = 0
        const val MAX_LEVEL = 9
        const val DEFAULT_LEVEL = 6
        private const val BUFFER_SIZE = 64 * 1024
        private const val PROBE_BYTES = 64L * 1024
        private const val MAX_ARRAY_BYTES = Int.MAX_VALUE - 8L
        private const val PERCENT = 100.0
    }
}
