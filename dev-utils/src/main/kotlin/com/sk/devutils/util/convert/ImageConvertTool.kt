package com.sk.devutils.util.convert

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
import java.awt.image.BufferedImage
import kotlin.math.roundToInt

class ImageConvertTool internal constructor(
    private val writableTargets: () -> Set<ImageConvertFormat>,
    private val maxPixels: Long
) : Utility {
    constructor() : this(ImageConvertCodecs::writableTargets, MAX_PIXELS)

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.image-convert.name"),
        category = UtilityCategory.CONVERSION,
        summary = Messages.text("utility.image-convert.summary"),
        inputKind = InputKind.IMAGE,
        options = listOf(
            UtilityOption.Choice(TARGET_FORMAT, label(TARGET_FORMAT), TARGET_FORMATS, FORMAT_PNG),
            UtilityOption.IntRange(QUALITY, label(QUALITY), MIN_QUALITY, MAX_QUALITY, DEFAULT_QUALITY, QUALITY_VISIBLE),
            UtilityOption.Toggle(LOSSLESS, label(LOSSLESS), false, OptionCondition.Equals(TARGET_FORMAT, FORMAT_WEBP)),
            UtilityOption.Toggle(RESIZE, label(RESIZE), false),
            UtilityOption.IntRange(WIDTH, label(WIDTH), AUTOMATIC_SIZE, MAX_DIMENSION, AUTOMATIC_SIZE, RESIZING),
            UtilityOption.IntRange(HEIGHT, label(HEIGHT), AUTOMATIC_SIZE, MAX_DIMENSION, AUTOMATIC_SIZE, RESIZING),
            UtilityOption.Toggle(KEEP_ASPECT_RATIO, label(KEEP_ASPECT_RATIO), true, RESIZING)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false
    )

    private class Settings(
        val target: ImageConvertFormat,
        val quality: Int,
        val lossless: Boolean,
        val resize: Boolean,
        val width: Int,
        val height: Int,
        val keepAspectRatio: Boolean
    ) {
        val appliesQuality: Boolean
            get() = target.lossy && !(target == ImageConvertFormat.WEBP && lossless)
    }

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        val available = writableTargets()
        return listOfNotNull(
            availabilityFinding(settings.target, available),
            resizeFinding(settings),
            if (request.input.isEmpty()) {
                UtilityFinding(null, Messages.text("utility.image-convert.invalid.empty"), emptyList(), null)
            } else {
                null
            }
        )
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val settings = settingsOf(request.options)
        val cancellation = request.cancellation
        ImageConvertRaster.checkCancelled(cancellation)
        val decoded = ImageConvertCodecs.decode(request.input, maxPixels)
        request.progress.report(PROGRESS_DECODED)
        val warnings = mutableListOf<String>()
        if (decoded.frames > 1) {
            warnings += Messages.text("utility.image-convert.warning.firstFrameOnly", decoded.frames.toString())
        }
        ImageConvertRaster.checkCancelled(cancellation)
        val source = decoded.image
        val resized = if (settings.resize) resize(source, settings, request) else source
        ImageConvertRaster.checkCancelled(cancellation)
        val prepared = prepare(resized, settings.target, request, warnings)
        request.progress.report(PROGRESS_PREPARED)
        ImageConvertRaster.checkCancelled(cancellation)
        val encoding = ImageConvertEncoding(
            lossless = settings.lossless,
            quality = if (settings.appliesQuality) settings.quality else null
        )
        val output = ImageConvertCodecs.encode(prepared, settings.target, encoding)
        request.progress.report(PROGRESS_ENCODED)
        ImageConvertRaster.checkCancelled(cancellation)
        val before = PreviewModel.ImageSide(
            PreviewModel.Image(
                ImageConvertCodecs.previewPng(request.input, decoded.format, source),
                source.width,
                source.height,
                decoded.format
            ),
            request.input.size.toLong()
        )
        ImageConvertRaster.checkCancelled(cancellation)
        val after = PreviewModel.ImageSide(
            PreviewModel.Image(
                ImageConvertCodecs.previewPng(output, settings.target, prepared),
                prepared.width,
                prepared.height,
                settings.target.name
            ),
            output.size.toLong()
        )
        val preview = PreviewModel.ImageComparison(before, after)
        val details = linkedMapOf(
            DETAIL_SOURCE_FORMAT to decoded.format,
            DETAIL_SOURCE_WIDTH to source.width.toString(),
            DETAIL_SOURCE_HEIGHT to source.height.toString(),
            DETAIL_SOURCE_BYTES to request.input.size.toString(),
            DETAIL_TARGET_FORMAT to settings.target.name,
            DETAIL_RESULT_WIDTH to prepared.width.toString(),
            DETAIL_RESULT_HEIGHT to prepared.height.toString(),
            DETAIL_RESULT_BYTES to output.size.toString()
        )
        encoding.quality?.let { details[DETAIL_QUALITY] = it.toString() }
        if (settings.target == ImageConvertFormat.WEBP) {
            details[DETAIL_COMPRESSION] = if (settings.lossless) COMPRESSION_LOSSLESS else COMPRESSION_LOSSY
        }
        request.progress.report(PROGRESS_DONE)
        return UtilityResult(
            output,
            SyntaxStyle.NONE,
            details,
            warnings,
            preview,
            OutputKind.BINARY,
            settings.target.extension,
            settings.target.mediaType
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun resize(image: BufferedImage, settings: Settings, request: UtilityRequest): BufferedImage {
        val (width, height) = targetSize(image.width, image.height, settings)
        if (width.toLong() * height > maxPixels) {
            throw ImageConvertPixelLimitExceeded(width.toLong(), height.toLong(), maxPixels)
        }
        if (width == image.width && height == image.height) return image
        return ImageConvertRaster.scale(image, width, height, request.cancellation)
    }

    private fun targetSize(sourceWidth: Int, sourceHeight: Int, settings: Settings): Pair<Int, Int> {
        if (!settings.keepAspectRatio) {
            return orSource(settings.width, sourceWidth) to orSource(settings.height, sourceHeight)
        }
        val widthScale = settings.width.toDouble() / sourceWidth
        val heightScale = settings.height.toDouble() / sourceHeight
        val scale = when {
            settings.width > 0 && settings.height > 0 -> minOf(widthScale, heightScale)
            settings.width > 0 -> widthScale
            else -> heightScale
        }
        return scaled(sourceWidth, scale) to scaled(sourceHeight, scale)
    }

    private fun orSource(requested: Int, source: Int): Int = if (requested > 0) requested else source

    private fun scaled(dimension: Int, scale: Double): Int = maxOf(1, (dimension * scale).roundToInt())

    private fun prepare(
        image: BufferedImage,
        target: ImageConvertFormat,
        request: UtilityRequest,
        warnings: MutableList<String>
    ): BufferedImage {
        val cancellation = request.cancellation
        return when {
            !target.alpha && image.colorModel.hasAlpha() -> {
                if (ImageConvertRaster.hasTranslucency(image, cancellation)) {
                    warnings += Messages.text("utility.image-convert.warning.alphaFlattened", target.name)
                }
                ImageConvertRaster.flatten(image)
            }
            target == ImageConvertFormat.WEBP -> ImageConvertRaster.standardize(image)
            target == ImageConvertFormat.GIF -> {
                if (ImageConvertRaster.exceedsGifPalette(image, cancellation)) {
                    warnings += Messages.text("utility.image-convert.warning.paletteReduced")
                }
                image
            }
            else -> image
        }
    }

    private fun availabilityFinding(target: ImageConvertFormat, available: Set<ImageConvertFormat>): UtilityFinding? {
        if (target in available) return null
        val names = ImageConvertFormat.entries.filter { it in available }.map { it.name }
        val listed = if (names.isEmpty()) Messages.text("utility.image-convert.invalid.noFormats") else names.joinToString(", ")
        return UtilityFinding(
            TARGET_FORMAT,
            Messages.text("utility.image-convert.invalid.unavailable", target.name, listed),
            names,
            null
        )
    }

    private fun resizeFinding(settings: Settings): UtilityFinding? {
        if (!settings.resize || settings.width > 0 || settings.height > 0) return null
        return UtilityFinding(
            WIDTH,
            Messages.text("utility.image-convert.invalid.resizeSize"),
            listOf(Messages.text("option.allowed.range", "1", MAX_DIMENSION.toString())),
            null
        )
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
            is UtilityOption.Charset, is UtilityOption.TextField, is UtilityOption.MultiChoice -> null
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
        target = ImageConvertFormat.of(options[TARGET_FORMAT]) ?: ImageConvertFormat.PNG,
        quality = options[QUALITY]?.trim()?.toIntOrNull() ?: DEFAULT_QUALITY,
        lossless = options[LOSSLESS] == TRUE_VALUE,
        resize = options[RESIZE] == TRUE_VALUE,
        width = options[WIDTH]?.trim()?.toIntOrNull() ?: AUTOMATIC_SIZE,
        height = options[HEIGHT]?.trim()?.toIntOrNull() ?: AUTOMATIC_SIZE,
        keepAspectRatio = options[KEEP_ASPECT_RATIO] != FALSE_VALUE
    )

    companion object {
        const val ID = "image-convert"
        const val TARGET_FORMAT = "targetFormat"
        const val QUALITY = "quality"
        const val LOSSLESS = "lossless"
        const val RESIZE = "resize"
        const val WIDTH = "width"
        const val HEIGHT = "height"
        const val KEEP_ASPECT_RATIO = "keepAspectRatio"
        const val FORMAT_PNG = "PNG"
        const val FORMAT_JPG = "JPG"
        const val FORMAT_GIF = "GIF"
        const val FORMAT_BMP = "BMP"
        const val FORMAT_TIFF = "TIFF"
        const val FORMAT_WEBP = "WEBP"
        const val MIN_QUALITY = 0
        const val MAX_QUALITY = 100
        const val DEFAULT_QUALITY = 85
        const val AUTOMATIC_SIZE = 0
        const val MAX_DIMENSION = 16384
        const val MAX_PIXELS: Long = 40_000_000L
        const val UNKNOWN_FORMAT = "UNKNOWN"
        const val COMPRESSION_LOSSY = "LOSSY"
        const val COMPRESSION_LOSSLESS = "LOSSLESS"
        const val DETAIL_SOURCE_FORMAT = "sourceFormat"
        const val DETAIL_SOURCE_WIDTH = "sourceWidth"
        const val DETAIL_SOURCE_HEIGHT = "sourceHeight"
        const val DETAIL_SOURCE_BYTES = "sourceBytes"
        const val DETAIL_TARGET_FORMAT = "targetFormat"
        const val DETAIL_RESULT_WIDTH = "resultWidth"
        const val DETAIL_RESULT_HEIGHT = "resultHeight"
        const val DETAIL_RESULT_BYTES = "resultBytes"
        const val DETAIL_QUALITY = "quality"
        const val DETAIL_COMPRESSION = "compression"
        val TARGET_FORMATS: List<String> =
            listOf(FORMAT_PNG, FORMAT_JPG, FORMAT_GIF, FORMAT_BMP, FORMAT_TIFF, FORMAT_WEBP)
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private const val PROGRESS_DECODED = 25
        private const val PROGRESS_PREPARED = 50
        private const val PROGRESS_ENCODED = 90
        private const val PROGRESS_DONE = 100
        private val RESIZING: OptionCondition = OptionCondition.IsTrue(RESIZE)
        private val QUALITY_VISIBLE: OptionCondition = OptionCondition.All(
            OptionCondition.Equals(TARGET_FORMAT, FORMAT_JPG, FORMAT_WEBP),
            OptionCondition.Not(OptionCondition.All(OptionCondition.Equals(TARGET_FORMAT, FORMAT_WEBP), OptionCondition.IsTrue(LOSSLESS)))
        )
        private fun label(optionKey: String): String = Messages.text("utility.image-convert.option.$optionKey")
    }
}
