package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Locale

class ImageCompressTool(maxPixels: Long = DEFAULT_MAX_PIXELS) : Utility {

    private class Settings(val quality: Int, val stripMetadata: Boolean, val keepOriginal: Boolean)

    init {
        require(maxPixels > 0) { "maxPixels must be positive" }
    }

    val pixelLimit: Long = maxPixels

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.image-compress.name"),
        category = UtilityCategory.CONVERSION,
        summary = Messages.text("utility.image-compress.summary"),
        inputKind = InputKind.IMAGE,
        options = listOf(
            UtilityOption.IntRange(QUALITY, label(QUALITY), MIN_QUALITY, MAX_QUALITY, DEFAULT_QUALITY, QUALITY_VISIBLE),
            UtilityOption.Toggle(STRIP_METADATA, label(STRIP_METADATA), false),
            UtilityOption.Toggle(KEEP_ORIGINAL, label(KEEP_ORIGINAL), true)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = descriptor.options.mapNotNull { optionFinding(it, request.options[it.key]) }
        if (findings.isNotEmpty()) return findings
        if (request.input.isEmpty()) {
            return listOf(UtilityFinding(null, Messages.text("utility.image-compress.invalid.empty"), emptyList(), null))
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val settings = settingsOf(request.options)
        val cancellation = request.cancellation
        ImageCompressCodec.checkCancelled(cancellation)
        val original = request.input
        val source = ImageCompressCodec.decode(original, pixelLimit, cancellation)
        request.progress.report(DECODED_PERCENT)
        val encoded = ImageCompressCodec.encode(source, settings.quality, settings.stripMetadata, cancellation)
        request.progress.report(ENCODED_PERCENT)
        val result = encoded.bytes
        val larger = result.size > original.size
        val keptOriginal = larger && settings.keepOriginal
        val output = if (keptOriginal) original else result
        val warnings = mutableListOf<String>()
        if (larger) {
            val key = if (keptOriginal) "utility.image-compress.warning.largerKept" else "utility.image-compress.warning.larger"
            warnings += Messages.text(key, original.size.toString(), result.size.toString())
        }
        if (encoded.metadataDropped) {
            warnings += Messages.text("utility.image-compress.warning.metadataDropped", source.format.name)
        }
        if (source.format == ImageCompressFormat.PNG) layoutWarning(original, result)?.let { warnings += it }
        val details = linkedMapOf(
            DETAIL_FORMAT to source.format.name,
            DETAIL_WIDTH to source.width.toString(),
            DETAIL_HEIGHT to source.height.toString(),
            DETAIL_ORIGINAL_SIZE to original.size.toString(),
            DETAIL_RESULT_SIZE to result.size.toString(),
            DETAIL_REDUCTION to reduction(original.size, result.size),
            DETAIL_KEPT_ORIGINAL to keptOriginal.toString(),
            DETAIL_OUTPUT_SIZE to output.size.toString(),
            DETAIL_METADATA to metadataState(settings.stripMetadata, encoded.metadataDropped)
        )
        if (source.format == ImageCompressFormat.JPG) details[DETAIL_QUALITY] = settings.quality.toString()
        ImageCompressCodec.checkCancelled(cancellation)
        val preview = comparison(original, output, source, cancellation)
        if (preview == null) warnings += Messages.text("utility.image-compress.warning.previewUnavailable")
        request.progress.report(COMPLETE_PERCENT)
        return UtilityResult(
            output,
            SyntaxStyle.NONE,
            details,
            warnings,
            preview,
            OutputKind.BINARY,
            source.format.extension,
            source.format.mediaType
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun comparison(
        original: ByteArray,
        output: ByteArray,
        source: ImageCompressSource,
        cancellation: CancellationToken
    ): PreviewModel.ImageComparison? {
        val before = ImageCompressCodec.preview(original, source.format, source.width, source.height) ?: return null
        ImageCompressCodec.checkCancelled(cancellation)
        val after = if (output === original) {
            before
        } else {
            ImageCompressCodec.preview(output, source.format, source.width, source.height) ?: return null
        }
        return PreviewModel.ImageComparison(
            PreviewModel.ImageSide(before, original.size.toLong()),
            PreviewModel.ImageSide(after, output.size.toLong())
        )
    }

    private fun layoutWarning(original: ByteArray, result: ByteArray): String? {
        val before = ImageCompressCodec.pngLayout(original) ?: return null
        val after = ImageCompressCodec.pngLayout(result) ?: return null
        if (before == after) return null
        return Messages.text(
            "utility.image-compress.warning.layoutChanged",
            before.colorType.toString(),
            before.bitDepth.toString(),
            after.colorType.toString(),
            after.bitDepth.toString()
        )
    }

    private fun metadataState(stripMetadata: Boolean, dropped: Boolean): String = when {
        stripMetadata -> METADATA_STRIPPED
        dropped -> METADATA_DROPPED
        else -> METADATA_KEPT
    }

    private fun reduction(originalSize: Int, resultSize: Int): String =
        String.format(Locale.ROOT, "%.2f%%", (originalSize - resultSize) * PERCENT / originalSize)

    private fun optionFinding(option: UtilityOption, value: String?): UtilityFinding? {
        if (value == null) return null
        return when (option) {
            is UtilityOption.IntRange -> qualityFinding(option, value)
            is UtilityOption.Toggle ->
                if (value == TRUE_VALUE || value == FALSE_VALUE) {
                    null
                } else {
                    UtilityFinding(option.key, Messages.text("option.invalid.toggle"), listOf(TRUE_VALUE, FALSE_VALUE), null)
                }
            else -> null
        }
    }

    private fun qualityFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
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

    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        quality = options[QUALITY]?.trim()?.toIntOrNull() ?: DEFAULT_QUALITY,
        stripMetadata = options[STRIP_METADATA] == TRUE_VALUE,
        keepOriginal = options[KEEP_ORIGINAL]?.let { it == TRUE_VALUE } ?: true
    )

    companion object {
        const val ID = "image-compress"
        const val QUALITY = "quality"
        const val STRIP_METADATA = "stripMetadata"
        const val KEEP_ORIGINAL = "keepOriginal"
        const val MIN_QUALITY = 0
        const val MAX_QUALITY = 100
        const val DEFAULT_QUALITY = 80
        const val DEFAULT_MAX_PIXELS = 40_000_000L
        const val DETAIL_FORMAT = "format"
        const val DETAIL_WIDTH = "width"
        const val DETAIL_HEIGHT = "height"
        const val DETAIL_ORIGINAL_SIZE = "originalSize"
        const val DETAIL_RESULT_SIZE = "resultSize"
        const val DETAIL_REDUCTION = "reduction"
        const val DETAIL_KEPT_ORIGINAL = "keptOriginal"
        const val DETAIL_OUTPUT_SIZE = "outputSize"
        const val DETAIL_METADATA = "metadata"
        const val DETAIL_QUALITY = "quality"
        const val METADATA_KEPT = "KEPT"
        const val METADATA_STRIPPED = "STRIPPED"
        const val METADATA_DROPPED = "DROPPED"
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private const val PERCENT = 100.0
        private const val DECODED_PERCENT = 30
        private const val ENCODED_PERCENT = 80
        private const val COMPLETE_PERCENT = 100
        val NON_JPEG_FORMATS: Set<String> = setOf("PNG", "GIF", "BMP", "TIFF", "WEBP")
        private val QUALITY_VISIBLE: OptionCondition =
            OptionCondition.Not(OptionCondition.Equals(OptionCondition.INPUT_FORMAT, NON_JPEG_FORMATS))
        private fun label(optionKey: String): String = Messages.text("utility.image-compress.option.$optionKey")
    }
}
