package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.OutputKinds
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random
import java.util.concurrent.CancellationException
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageConvertToolTest {
    private val tool = ImageConvertTool()

    private fun request(
        input: ByteArray,
        options: Map<String, String>,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input, null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun image(width: Int, height: Int, translucent: Boolean, noisy: Boolean = false): BufferedImage {
        val type = if (translucent) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB
        val image = BufferedImage(width, height, type)
        val random = Random(7)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val rgb = if (noisy) random.nextInt(0x1000000) else ((x * 255 / width) shl 16) or ((y * 255 / height) shl 8) or 0x40
                val alpha = if (translucent && x < width / 2) 0 else 0xFF
                image.setRGB(x, y, (alpha shl 24) or rgb)
            }
        }
        return image
    }

    private fun png(image: BufferedImage): ByteArray =
        ByteArrayOutputStream().also { assertTrue(ImageIO.write(image, "png", it)) }.toByteArray()

    private fun decode(bytes: ByteArray): BufferedImage = assertNotNull(ImageIO.read(ByteArrayInputStream(bytes)))

    private fun convert(input: ByteArray, vararg options: Pair<String, String>) =
        tool.run(request(input, mapOf(*options)))

    @Test
    fun `descriptor exposes the image conversion tool and its options`() {
        val descriptor = tool.descriptor
        assertEquals("image-convert", descriptor.id)
        assertEquals(UtilityCategory.CONVERSION, descriptor.category)
        assertEquals(InputKind.IMAGE, descriptor.inputKind)
        assertEquals(
            listOf("targetFormat", "quality", "lossless", "resize", "width", "height", "keepAspectRatio"),
            descriptor.options.map { it.key }
        )
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun `every target format is writable at runtime`() {
        assertEquals(ImageConvertFormat.entries.toSet(), ImageConvertCodecs.writableTargets())
    }

    @Test
    fun `png converts to every target and is detected as that format`() {
        val source = png(image(24, 16, translucent = true))
        for (target in ImageConvertTool.TARGET_FORMATS) {
            val result = convert(source, ImageConvertTool.TARGET_FORMAT to target)
            assertEquals("PNG", result.details[ImageConvertTool.DETAIL_SOURCE_FORMAT])
            assertEquals("24", result.details[ImageConvertTool.DETAIL_RESULT_WIDTH])
            assertEquals("16", result.details[ImageConvertTool.DETAIL_RESULT_HEIGHT])
            assertEquals(result.output.size.toString(), result.details[ImageConvertTool.DETAIL_RESULT_BYTES])
            val preview = assertIs<PreviewModel.ImageComparison>(result.preview).after.image
            assertEquals(target, preview.format)
            assertEquals(24, decode(preview.pngBytes).width)
            val back = convert(result.output, ImageConvertTool.TARGET_FORMAT to "PNG")
            assertEquals(target, back.details[ImageConvertTool.DETAIL_SOURCE_FORMAT])
            assertEquals("16", back.details[ImageConvertTool.DETAIL_SOURCE_HEIGHT])
        }
    }

    @Test
    fun `every target returns a binary result with the target extension and media type`() {
        val expected = mapOf(
            "PNG" to ("png" to "image/png"),
            "JPG" to ("jpg" to "image/jpeg"),
            "GIF" to ("gif" to "image/gif"),
            "BMP" to ("bmp" to "image/bmp"),
            "TIFF" to ("tiff" to "image/tiff"),
            "WEBP" to ("webp" to "image/webp")
        )
        assertEquals(expected.keys.toList(), ImageConvertTool.TARGET_FORMATS)
        val source = png(image(12, 8, translucent = false))
        for ((target, type) in expected) {
            val result = convert(source, ImageConvertTool.TARGET_FORMAT to target)
            assertEquals(OutputKind.BINARY, result.outputKind, target)
            assertEquals(type, result.fileExtension to result.mediaType, target)
            assertEquals(type, OutputKinds.sniff(result.output), target)
            assertEquals(SyntaxStyle.NONE, result.outputSyntax, target)
        }
    }

    @Test
    fun `jpg output flattens transparency onto white and reports it`() {
        val result = convert(png(image(32, 8, translucent = true)), ImageConvertTool.TARGET_FORMAT to "JPG")
        assertTrue(result.warnings.single().contains("JPG"))
        assertEquals("85", result.details[ImageConvertTool.DETAIL_QUALITY])
        val pixel = decode(result.output).getRGB(2, 4)
        assertTrue(listOf(16, 8, 0).all { (pixel shr it and 0xFF) > 240 })
    }

    @Test
    fun `opaque sources convert cleanly and png previews reuse output`() {
        val result = convert(png(image(10, 10, translucent = false)), ImageConvertTool.TARGET_FORMAT to "BMP")
        assertTrue(result.warnings.isEmpty())
        assertNull(result.details[ImageConvertTool.DETAIL_QUALITY])
        val pngResult = convert(result.output)
        assertContentEquals(pngResult.output, assertIs<PreviewModel.ImageComparison>(pngResult.preview).after.image.pngBytes)
    }

    @Test
    fun `the comparison preview describes the original and the result`() {
        val source = png(image(40, 20, translucent = false))
        val result = convert(
            source,
            ImageConvertTool.TARGET_FORMAT to "JPG",
            ImageConvertTool.RESIZE to "true",
            ImageConvertTool.WIDTH to "20"
        )
        val comparison = assertIs<PreviewModel.ImageComparison>(result.preview)
        assertEquals(source.size.toLong(), comparison.before.byteSize)
        assertEquals("PNG", comparison.before.image.format)
        assertEquals(40 to 20, comparison.before.image.width to comparison.before.image.height)
        assertContentEquals(source, comparison.before.image.pngBytes)
        assertEquals(result.output.size.toLong(), comparison.after.byteSize)
        assertEquals("JPG", comparison.after.image.format)
        assertEquals(20 to 10, comparison.after.image.width to comparison.after.image.height)
        val afterPreview = decode(comparison.after.image.pngBytes)
        assertEquals(20 to 10, afterPreview.width to afterPreview.height)
        val kept = convert(source, ImageConvertTool.TARGET_FORMAT to "WEBP")
        val keptComparison = assertIs<PreviewModel.ImageComparison>(kept.preview)
        assertEquals(source.size.toLong(), keptComparison.before.byteSize)
        assertEquals(kept.output.size.toLong(), keptComparison.after.byteSize)
        assertEquals(40 to 20, keptComparison.after.image.width to keptComparison.after.image.height)
        val back = convert(result.output, ImageConvertTool.TARGET_FORMAT to "BMP")
        val reverse = assertIs<PreviewModel.ImageComparison>(back.preview)
        assertEquals("JPG", reverse.before.image.format)
        assertEquals(result.output.size.toLong(), reverse.before.byteSize)
        assertEquals(20, decode(reverse.before.image.pngBytes).width)
        assertEquals("BMP", reverse.after.image.format)
    }

    @Test
    fun `lower jpg quality produces a smaller file`() {
        val source = png(image(64, 64, translucent = false, noisy = true))
        val low = convert(source, ImageConvertTool.TARGET_FORMAT to "JPG", ImageConvertTool.QUALITY to "5")
        val high = convert(source, ImageConvertTool.TARGET_FORMAT to "JPG", ImageConvertTool.QUALITY to "95")
        assertTrue(low.output.size < high.output.size)
        assertEquals("5", low.details[ImageConvertTool.DETAIL_QUALITY])
    }

    @Test
    fun `webp reports lossy quality or lossless compression`() {
        val source = png(image(16, 16, translucent = false))
        val lossy = convert(source, ImageConvertTool.TARGET_FORMAT to "WEBP", ImageConvertTool.QUALITY to "40")
        assertEquals("40", lossy.details[ImageConvertTool.DETAIL_QUALITY])
        assertEquals(ImageConvertTool.COMPRESSION_LOSSY, lossy.details[ImageConvertTool.DETAIL_COMPRESSION])
        val lossless = convert(source, ImageConvertTool.TARGET_FORMAT to "WEBP", ImageConvertTool.LOSSLESS to "true")
        assertNull(lossless.details[ImageConvertTool.DETAIL_QUALITY])
        assertEquals(ImageConvertTool.COMPRESSION_LOSSLESS, lossless.details[ImageConvertTool.DETAIL_COMPRESSION])
    }

    @Test
    fun `gif output reports palette reduction for many colors`() {
        val result = convert(png(image(32, 32, translucent = false, noisy = true)), ImageConvertTool.TARGET_FORMAT to "GIF")
        assertTrue(result.warnings.single().contains("256"))
        val few = convert(png(image(4, 4, translucent = false)), ImageConvertTool.TARGET_FORMAT to "GIF")
        assertTrue(few.warnings.isEmpty())
    }

    @Test
    fun `resize preserves the aspect ratio or uses the entered size`() {
        val source = png(image(40, 20, translucent = true))
        fun size(vararg options: Pair<String, String>): Pair<String?, String?> {
            val result = convert(source, ImageConvertTool.RESIZE to "true", *options)
            return result.details[ImageConvertTool.DETAIL_RESULT_WIDTH] to result.details[ImageConvertTool.DETAIL_RESULT_HEIGHT]
        }
        assertEquals("10" to "5", size(ImageConvertTool.WIDTH to "10"))
        assertEquals("30" to "15", size(ImageConvertTool.WIDTH to "30", ImageConvertTool.HEIGHT to "30"))
        assertEquals("160" to "80", size(ImageConvertTool.HEIGHT to "80"))
        assertEquals("40" to "20", size(ImageConvertTool.WIDTH to "40"))
        assertEquals(
            "7" to "30",
            size(ImageConvertTool.WIDTH to "7", ImageConvertTool.HEIGHT to "30", ImageConvertTool.KEEP_ASPECT_RATIO to "false")
        )
        assertEquals("40" to "3", size(ImageConvertTool.HEIGHT to "3", ImageConvertTool.KEEP_ASPECT_RATIO to "false"))
    }

    @Test
    fun `missing resize size and invalid options are findings`() {
        val source = png(image(4, 4, translucent = false))
        val resize = tool.validate(request(source, mapOf(ImageConvertTool.RESIZE to "true"))).single()
        assertEquals(ImageConvertTool.WIDTH, resize.optionKey)
        val invalid = tool.validate(
            request(
                source,
                mapOf(
                    ImageConvertTool.TARGET_FORMAT to "XYZ",
                    ImageConvertTool.QUALITY to "101",
                    ImageConvertTool.LOSSLESS to "maybe"
                )
            )
        )
        assertEquals(listOf("targetFormat", "quality", "lossless"), invalid.map { it.optionKey })
        assertEquals(ImageConvertTool.TARGET_FORMATS, invalid.first().allowedValues)
        val empty = tool.validate(request(ByteArray(0), emptyMap())).single()
        assertNull(empty.optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(request(ByteArray(0), emptyMap())) }
    }

    @Test
    fun `an unavailable target format lists the available formats`() {
        val limited = ImageConvertTool({ setOf(ImageConvertFormat.PNG, ImageConvertFormat.JPG) }, ImageConvertTool.MAX_PIXELS)
        val webp = request(png(image(4, 4, translucent = false)), mapOf(ImageConvertTool.TARGET_FORMAT to "WEBP"))
        val finding = limited.validate(webp).single()
        assertEquals(ImageConvertTool.TARGET_FORMAT, finding.optionKey)
        assertEquals(listOf("PNG", "JPG"), finding.allowedValues)
        assertTrue(finding.reason.contains("WEBP") && finding.reason.contains("PNG, JPG"))
        val notice = RemediationCatalog.noticeFor(ImageConvertTool.ID, finding)
        assertEquals(FailureKind.VALIDATION, notice.kind)
        assertTrue(notice.remediation.contains("PNG, JPG"))
        assertFailsWith<IllegalArgumentException> { limited.run(webp) }
        val none = ImageConvertTool({ emptySet() }, ImageConvertTool.MAX_PIXELS).validate(webp).single()
        assertTrue(none.allowedValues.isEmpty() && none.reason.contains("none"))
    }

    @Test
    fun `undecodable input is a format failure`() {
        val garbage = assertFailsWith<ImageConvertFormatException> {
            convert("not an image".toByteArray())
        }
        assertNull(garbage.detectedFormat)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(garbage))
        val valid = png(image(16, 16, translucent = false, noisy = true))
        val truncated = assertFailsWith<ImageConvertFormatException> { convert(valid.copyOf(valid.size / 2)) }
        assertEquals("PNG", truncated.detectedFormat)
    }

    @Test
    fun `images over the pixel limit are rejected`() {
        val capped = ImageConvertTool(ImageConvertCodecs::writableTargets, 100)
        val large = request(png(image(20, 20, translucent = false)), emptyMap())
        val error = assertFailsWith<ImageConvertPixelLimitExceeded> { capped.run(large) }
        assertEquals(FailureKind.RESOURCE, RemediationCatalog.kindOf(error))
        val small = png(image(5, 5, translucent = false))
        val upscale = request(small, mapOf(ImageConvertTool.RESIZE to "true", ImageConvertTool.WIDTH to "50"))
        assertFailsWith<ImageConvertPixelLimitExceeded> { capped.run(upscale) }
    }

    @Test
    fun `only the first animated gif frame is converted`() {
        val writer = ImageIO.getImageWritersByFormatName("gif").next()
        val buffer = ByteArrayOutputStream()
        MemoryCacheImageOutputStream(buffer).use { output ->
            writer.output = output
            writer.prepareWriteSequence(null)
            writer.writeToSequence(IIOImage(image(6, 6, translucent = false), null, null), null)
            writer.writeToSequence(IIOImage(image(6, 6, translucent = true), null, null), null)
            writer.endWriteSequence()
        }
        writer.dispose()
        val result = convert(buffer.toByteArray())
        assertEquals("GIF", result.details[ImageConvertTool.DETAIL_SOURCE_FORMAT])
        assertTrue(result.warnings.single().contains("2"))
    }

    @Test
    fun `a cancelled request stops the conversion`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> {
            tool.run(request(png(image(4, 4, translucent = false)), emptyMap(), cancelled))
        }
    }

    @Test
    fun `format names map to targets or fall back to the reader name`() {
        assertEquals("JPG", ImageConvertFormat.nameFor(arrayOf("JPEG", "jpg")))
        assertEquals("TIFF", ImageConvertFormat.nameFor(arrayOf("tif")))
        assertEquals("WBMP", ImageConvertFormat.nameFor(arrayOf("wbmp")))
        assertNull(ImageConvertFormat.nameFor(null))
    }

    private companion object {
        init {
            System.setProperty("java.awt.headless", "true")
        }
    }
}
