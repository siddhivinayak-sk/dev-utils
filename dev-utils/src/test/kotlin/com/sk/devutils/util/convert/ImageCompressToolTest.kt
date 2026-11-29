package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.OutputKinds
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam
import javax.imageio.metadata.IIOMetadataNode
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ImageCompressToolTest {
    private val tool = ImageCompressTool()

    private fun request(
        input: ByteArray,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input, null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun sampleImage(width: Int = 48, height: Int = 32, type: Int = BufferedImage.TYPE_INT_ARGB): BufferedImage {
        val image = BufferedImage(width, height, type)
        val random = Random(7)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val alpha = if (x % 5 == 0) 0x80 else 0xFF
                val noise = random.nextInt(16)
                image.setRGB(x, y, (alpha shl 24) or ((x * 5 + noise) shl 16) or ((y * 7) shl 8) or ((x + y) and 0xFF))
            }
        }
        return image
    }

    private fun encode(image: BufferedImage, format: String, quality: Float? = null): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName(format).next()
        val output = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(output).use { stream ->
            writer.output = stream
            val param = writer.defaultWriteParam
            if (quality != null) {
                param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                param.compressionQuality = quality
            }
            writer.write(null, IIOImage(image, null, null), param)
        }
        writer.dispose()
        return output.toByteArray()
    }

    private fun pngWithText(image: BufferedImage, keyword: String, value: String): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("png").next()
        val metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), null)
        val entry = IIOMetadataNode("tEXtEntry").apply {
            setAttribute("keyword", keyword)
            setAttribute("value", value)
        }
        val root = IIOMetadataNode("javax_imageio_png_1.0").apply {
            appendChild(IIOMetadataNode("tEXt").apply { appendChild(entry) })
        }
        metadata.mergeTree("javax_imageio_png_1.0", root)
        val output = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(output).use { stream ->
            writer.output = stream
            writer.write(null, IIOImage(image, null, metadata), null)
        }
        writer.dispose()
        return output.toByteArray()
    }

    private fun decode(bytes: ByteArray): BufferedImage = ImageIO.read(ByteArrayInputStream(bytes))

    private fun contains(bytes: ByteArray, marker: String): Boolean =
        String(bytes, Charsets.ISO_8859_1).contains(marker)

    private fun assertSamePixels(expected: BufferedImage, actual: BufferedImage) {
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        val width = expected.width
        for (y in 0 until expected.height) {
            assertContentEquals(expected.getRGB(0, y, width, 1, null, 0, width), actual.getRGB(0, y, width, 1, null, 0, width))
        }
    }

    @Test
    fun `descriptor exposes the image compressor as a conversion tool`() {
        val descriptor = tool.descriptor
        assertEquals("image-compress", descriptor.id)
        assertEquals(UtilityCategory.CONVERSION, descriptor.category)
        assertEquals(InputKind.IMAGE, descriptor.inputKind)
        assertEquals(listOf("quality", "stripMetadata", "keepOriginal"), descriptor.options.map { it.key })
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun `png is re-encoded losslessly with size details and preview`() {
        val image = sampleImage()
        val original = encode(image, "png", 1f)
        val result = tool.run(request(original))
        assertSamePixels(image, decode(result.output))
        assertEquals("PNG", result.details[ImageCompressTool.DETAIL_FORMAT])
        assertEquals("48", result.details[ImageCompressTool.DETAIL_WIDTH])
        assertEquals("32", result.details[ImageCompressTool.DETAIL_HEIGHT])
        assertEquals(original.size.toString(), result.details[ImageCompressTool.DETAIL_ORIGINAL_SIZE])
        assertEquals("false", result.details[ImageCompressTool.DETAIL_KEPT_ORIGINAL])
        assertTrue(result.output.size < original.size)
        assertTrue(result.output.size <= encode(image, "png").size)
        assertFalse(result.details.getValue(ImageCompressTool.DETAIL_REDUCTION).startsWith("-"))
        val preview = assertIs<PreviewModel.ImageComparison>(result.preview)
        assertContentEquals(original, preview.before.image.pngBytes)
        assertEquals(original.size.toLong(), preview.before.byteSize)
        assertContentEquals(result.output, preview.after.image.pngBytes)
        assertEquals(result.output.size.toLong(), preview.after.byteSize)
        listOf(preview.before, preview.after).forEach {
            assertEquals("PNG", it.image.format)
            assertEquals(48 to 32, it.image.width to it.image.height)
        }
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `indexed png keeps its palette layout`() {
        val image = sampleImage(type = BufferedImage.TYPE_BYTE_INDEXED)
        val original = encode(image, "png", 1f)
        val result = tool.run(request(original))
        assertEquals(ImageCompressCodec.pngLayout(original), ImageCompressCodec.pngLayout(result.output))
        assertEquals(3, ImageCompressCodec.pngLayout(result.output)?.colorType)
        assertSamePixels(decode(original), decode(result.output))
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `png text metadata is kept by default and removed when stripping`() {
        val original = pngWithText(sampleImage(), "Comment", "secret-note")
        val kept = tool.run(request(original, mapOf(ImageCompressTool.KEEP_ORIGINAL to "false")))
        assertTrue(contains(kept.output, "secret-note"))
        assertEquals(ImageCompressTool.METADATA_KEPT, kept.details[ImageCompressTool.DETAIL_METADATA])
        val stripped = tool.run(
            request(original, mapOf(ImageCompressTool.STRIP_METADATA to "true", ImageCompressTool.KEEP_ORIGINAL to "false"))
        )
        assertFalse(contains(stripped.output, "secret-note"))
        assertEquals(ImageCompressTool.METADATA_STRIPPED, stripped.details[ImageCompressTool.DETAIL_METADATA])
    }

    @Test
    fun `jpg quality controls the output size`() {
        val original = encode(sampleImage(type = BufferedImage.TYPE_INT_RGB), "jpeg", 1f)
        val low = tool.run(request(original, mapOf(ImageCompressTool.QUALITY to "10")))
        val high = tool.run(request(original, mapOf(ImageCompressTool.QUALITY to "90")))
        assertTrue(low.output.size < high.output.size)
        assertEquals("JPG", low.details[ImageCompressTool.DETAIL_FORMAT])
        assertEquals("10", low.details[ImageCompressTool.DETAIL_QUALITY])
        assertEquals(48, decode(low.output).width)
        val comparison = assertIs<PreviewModel.ImageComparison>(low.preview)
        assertEquals("JPG", comparison.before.image.format)
        assertEquals("JPG", comparison.after.image.format)
        assertEquals(original.size.toLong(), comparison.before.byteSize)
        assertEquals(low.output.size.toLong(), comparison.after.byteSize)
        assertEquals(48, decode(comparison.before.image.pngBytes).width)
        assertEquals(48 to 32, comparison.after.image.width to comparison.after.image.height)
    }

    @Test
    fun `jpg exif segment is kept by default and removed when stripping`() {
        val jpeg = encode(sampleImage(type = BufferedImage.TYPE_INT_RGB), "jpeg", 1f)
        val app0End = 4 + (((jpeg[4].toInt() and 0xFF) shl 8) or (jpeg[5].toInt() and 0xFF))
        val exifPayload = "Exif".toByteArray() + byteArrayOf(0, 0, 0x49, 0x49, 0x2A, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val length = exifPayload.size + 2
        val segment = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + exifPayload
        val original = jpeg.copyOfRange(0, app0End) + segment + jpeg.copyOfRange(app0End, jpeg.size)
        val options = mapOf(ImageCompressTool.KEEP_ORIGINAL to "false")
        val kept = tool.run(request(original, options))
        assertTrue(contains(kept.output, "Exif"))
        assertEquals(ImageCompressTool.METADATA_KEPT, kept.details[ImageCompressTool.DETAIL_METADATA])
        val stripped = tool.run(request(original, options + (ImageCompressTool.STRIP_METADATA to "true")))
        assertFalse(contains(stripped.output, "Exif"))
    }

    @Test
    fun `larger result keeps the original or reports it`() {
        val original = encode(sampleImage(type = BufferedImage.TYPE_INT_RGB), "jpeg", 0.05f)
        val options = mapOf(ImageCompressTool.QUALITY to "100")
        val kept = tool.run(request(original, options))
        assertContentEquals(original, kept.output)
        assertEquals("true", kept.details[ImageCompressTool.DETAIL_KEPT_ORIGINAL])
        assertTrue(kept.details.getValue(ImageCompressTool.DETAIL_REDUCTION).startsWith("-"))
        assertEquals(1, kept.warnings.size)
        val keptPreview = assertIs<PreviewModel.ImageComparison>(kept.preview)
        assertEquals(original.size.toLong(), keptPreview.before.byteSize)
        assertEquals(kept.output.size.toLong(), keptPreview.after.byteSize)
        assertEquals(keptPreview.before.byteSize, keptPreview.after.byteSize)
        val larger = tool.run(request(original, options + (ImageCompressTool.KEEP_ORIGINAL to "false")))
        assertTrue(larger.output.size > original.size)
        assertEquals("false", larger.details[ImageCompressTool.DETAIL_KEPT_ORIGINAL])
        assertEquals(1, larger.warnings.size)
        val largerPreview = assertIs<PreviewModel.ImageComparison>(larger.preview)
        assertEquals(original.size.toLong(), largerPreview.before.byteSize)
        assertEquals(larger.output.size.toLong(), largerPreview.after.byteSize)
        listOf(keptPreview, largerPreview).forEach {
            assertEquals("JPG", it.after.image.format)
            assertEquals(48 to 32, it.after.image.width to it.after.image.height)
        }
    }

    @Test
    fun `results are binary with the source format extension and media type`() {
        val png = tool.run(request(encode(sampleImage(), "png", 1f)))
        assertEquals(OutputKind.BINARY, png.outputKind)
        assertEquals("png" to "image/png", png.fileExtension to png.mediaType)
        assertEquals("png" to "image/png", OutputKinds.sniff(png.output))
        val jpeg = encode(sampleImage(type = BufferedImage.TYPE_INT_RGB), "jpeg", 0.05f)
        for (keep in listOf("true", "false")) {
            val result = tool.run(request(jpeg, mapOf(ImageCompressTool.QUALITY to "100", ImageCompressTool.KEEP_ORIGINAL to keep)))
            assertEquals(OutputKind.BINARY, result.outputKind, keep)
            assertEquals("jpg" to "image/jpeg", result.fileExtension to result.mediaType, keep)
            assertEquals("jpg" to "image/jpeg", OutputKinds.sniff(result.output), keep)
        }
    }

    @Test
    fun `unsupported and undecodable input fail as format errors`() {
        val gif = encode(sampleImage(type = BufferedImage.TYPE_INT_RGB), "gif")
        val unsupported = assertFailsWith<ImageCompressUnsupportedFormat> { tool.run(request(gif)) }
        assertEquals(listOf("PNG", "JPG"), unsupported.supportedFormats)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(unsupported))
        val garbage = assertFailsWith<ImageCompressUndecodableImage> { tool.run(request("not an image".toByteArray())) }
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(garbage))
        val png = encode(sampleImage(), "png")
        val truncated = assertFailsWith<ImageCompressUndecodableImage> { tool.run(request(png.copyOf(png.size / 2))) }
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(truncated))
    }

    @Test
    fun `pixel limit and cancellation stop the run`() {
        val png = encode(sampleImage(), "png")
        val limited = assertFailsWith<ImageCompressPixelLimitExceeded> { ImageCompressTool(100).run(request(png)) }
        assertEquals(FailureKind.RESOURCE, RemediationCatalog.kindOf(limited))
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<ImageCompressCancelled> { tool.run(request(png, cancellation = cancelled)) }
    }

    @Test
    fun `validate reports empty input and invalid options`() {
        assertEquals(1, tool.validate(request(ByteArray(0))).size)
        val quality = tool.validate(request(byteArrayOf(1), mapOf(ImageCompressTool.QUALITY to "101")))
        assertEquals(ImageCompressTool.QUALITY, quality.single().optionKey)
        val toggle = tool.validate(request(byteArrayOf(1), mapOf(ImageCompressTool.STRIP_METADATA to "yes")))
        assertEquals(ImageCompressTool.STRIP_METADATA, toggle.single().optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(request(ByteArray(0))) }
    }
}
