package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.color.ColorSpace
import java.awt.image.BufferedImage
import java.awt.image.DataBuffer
import java.awt.image.IndexColorModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.Random
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam
import javax.imageio.ImageWriter
import javax.imageio.metadata.IIOMetadataNode
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

class ImageCompressCasesTest {
    private val tool = ImageCompressTool()

    class PngLayoutCase(val name: String, val colorType: Int, val bitDepth: Int, val image: () -> BufferedImage) {
        override fun toString(): String = name
    }

    class GrayPaletteCase(val name: String, val bitDepth: Int) {
        override fun toString(): String = name
    }

    class JpgCase(val name: String, val width: Int, val height: Int, val type: Int) {
        override fun toString(): String = name
    }

    class MetadataCase(val name: String, val container: String, val text: String, val source: () -> ByteArray) {
        override fun toString(): String = name
    }

    class LargerCase(
        val name: String,
        val format: String,
        val options: Map<String, String>,
        val source: () -> ByteArray
    ) {
        override fun toString(): String = name
    }

    private fun request(input: ByteArray, options: Map<String, String>) =
        UtilityRequest(input, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun run(input: ByteArray, options: Map<String, String> = emptyMap()): UtilityResult =
        tool.run(request(input, options))

    private fun decode(bytes: ByteArray): BufferedImage = ImageIO.read(ByteArrayInputStream(bytes))

    private fun contains(bytes: ByteArray, text: String): Boolean = String(bytes, Charsets.ISO_8859_1).contains(text)

    private fun layoutWarnings(result: UtilityResult): List<String> {
        val prefix = Messages.text(LAYOUT_KEY).substringBefore("{")
        return result.warnings.filter { it.startsWith(prefix) }
    }

    private fun assertSamePixels(expected: BufferedImage, actual: BufferedImage, samples: Boolean) {
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        val width = expected.width
        val height = expected.height
        assertContentEquals(
            expected.getRGB(0, 0, width, height, null, 0, width),
            actual.getRGB(0, 0, width, height, null, 0, width)
        )
        if (!samples) return
        assertEquals(expected.raster.numBands, actual.raster.numBands)
        assertContentEquals(
            expected.raster.getPixels(0, 0, width, height, null as IntArray?),
            actual.raster.getPixels(0, 0, width, height, null as IntArray?)
        )
    }

    private fun assertSizes(result: UtilityResult, original: ByteArray) {
        val details = result.details
        assertEquals(original.size.toString(), details[ImageCompressTool.DETAIL_ORIGINAL_SIZE])
        assertEquals(result.output.size.toString(), details[ImageCompressTool.DETAIL_OUTPUT_SIZE])
        val originalSize = details.getValue(ImageCompressTool.DETAIL_ORIGINAL_SIZE).toInt()
        val resultSize = details.getValue(ImageCompressTool.DETAIL_RESULT_SIZE).toInt()
        val expected = String.format(Locale.ROOT, "%.2f%%", (originalSize - resultSize) * 100.0 / originalSize)
        val reduction = details.getValue(ImageCompressTool.DETAIL_REDUCTION)
        assertEquals(expected, reduction)
        assertTrue(Regex("-?\\d+\\.\\d{2}%").matches(reduction), reduction)
        assertEquals(resultSize < originalSize, !reduction.startsWith("-") && reduction != "0.00%")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pngLayoutCases")
    fun pngReencodeIsLosslessAndKeepsColorTypeAndDepth(case: PngLayoutCase) {
        val original = encoded(case.image(), "png", null)
        val layout = ImageCompressPngLayout(case.colorType, case.bitDepth)
        assertEquals(layout, ImageCompressCodec.pngLayout(original))
        for (strip in listOf(false, true)) {
            val result = run(original, NO_KEEP + (ImageCompressTool.STRIP_METADATA to strip.toString()))
            assertEquals(layout, ImageCompressCodec.pngLayout(result.output), "strip=$strip")
            assertSamePixels(decode(original), decode(result.output), true)
            assertEquals("PNG", result.details[ImageCompressTool.DETAIL_FORMAT])
            assertEquals(PNG_WIDTH.toString(), result.details[ImageCompressTool.DETAIL_WIDTH])
            assertEquals(PNG_HEIGHT.toString(), result.details[ImageCompressTool.DETAIL_HEIGHT])
            assertEquals(result.output.size.toString(), result.details[ImageCompressTool.DETAIL_RESULT_SIZE])
            assertFalse(ImageCompressTool.DETAIL_QUALITY in result.details)
            assertTrue(layoutWarnings(result).isEmpty(), result.warnings.toString())
            assertSizes(result, original)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("grayPaletteCases")
    fun grayRampPaletteBecomesGrayscaleOnlyWhenStripped(case: GrayPaletteCase) {
        val original = grayRampPalettePng(case.bitDepth)
        val depth = case.bitDepth.toString()
        val kept = run(original, NO_KEEP)
        assertEquals(ImageCompressPngLayout(3, case.bitDepth), ImageCompressCodec.pngLayout(kept.output))
        assertTrue(layoutWarnings(kept).isEmpty(), kept.warnings.toString())
        assertSamePixels(decode(original), decode(kept.output), false)
        val stripped = run(original, NO_KEEP + (ImageCompressTool.STRIP_METADATA to "true"))
        assertEquals(ImageCompressPngLayout(0, case.bitDepth), ImageCompressCodec.pngLayout(stripped.output))
        assertEquals(listOf(Messages.text(LAYOUT_KEY, "3", depth, "0", depth)), layoutWarnings(stripped))
        assertContentEquals(grayLevels(decode(original)), grayLevels(decode(stripped.output)))
        assertSizes(stripped, original)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("jpgCases")
    fun jpgSizeNeverGrowsAsQualityDrops(case: JpgCase) {
        val original = encoded(jpgImage(case.width, case.height, case.type), "jpeg", 0.9f)
        val sizes = QUALITIES.map { quality ->
            val options = NO_KEEP + (ImageCompressTool.QUALITY to quality.toString())
            assertTrue(tool.validate(request(original, options)).isEmpty())
            val result = run(original, options)
            assertEquals("JPG", result.details[ImageCompressTool.DETAIL_FORMAT])
            assertEquals(quality.toString(), result.details[ImageCompressTool.DETAIL_QUALITY])
            assertEquals(case.width.toString(), result.details[ImageCompressTool.DETAIL_WIDTH])
            assertEquals(case.height.toString(), result.details[ImageCompressTool.DETAIL_HEIGHT])
            assertEquals(0xFF, result.output[0].toInt() and 0xFF)
            assertEquals(0xD8, result.output[1].toInt() and 0xFF)
            val decoded = decode(result.output)
            assertEquals(case.width, decoded.width)
            assertEquals(case.height, decoded.height)
            assertEquals(result.output.size.toString(), result.details[ImageCompressTool.DETAIL_RESULT_SIZE])
            assertSizes(result, original)
            result.output.size
        }
        sizes.zipWithNext().forEach { (higher, lower) -> assertTrue(lower <= higher, "sizes by quality $QUALITIES: $sizes") }
        assertTrue(sizes.last() < sizes.first(), sizes.toString())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("metadataCases")
    fun metadataIsKeptByDefaultAndRemovedWhenStripping(case: MetadataCase) {
        val original = case.source()
        val png = isPng(original)
        assertTrue(case.container in containers(original))
        assertTrue(contains(original, case.text))
        val kept = run(original, NO_KEEP)
        assertTrue(case.container in containers(kept.output), containers(kept.output).toString())
        assertTrue(contains(kept.output, case.text))
        assertEquals(ImageCompressTool.METADATA_KEPT, kept.details[ImageCompressTool.DETAIL_METADATA])
        assertFalse(Messages.text(DROPPED_KEY, if (png) "PNG" else "JPG") in kept.warnings)
        val stripped = run(original, NO_KEEP + (ImageCompressTool.STRIP_METADATA to "true"))
        val strippedContainers = containers(stripped.output)
        assertTrue(METADATA_CONTAINERS.none { it in strippedContainers }, strippedContainers.toString())
        assertFalse(contains(stripped.output, case.text))
        assertEquals(ImageCompressTool.METADATA_STRIPPED, stripped.details[ImageCompressTool.DETAIL_METADATA])
        val source = decode(original)
        for (result in listOf(kept, stripped)) {
            if (png) {
                assertSamePixels(source, decode(result.output), true)
            } else {
                assertEquals(source.width, decode(result.output).width)
                assertEquals(source.height, decode(result.output).height)
            }
            assertSizes(result, original)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("largerCases")
    fun largerResultIsReportedAndTheOriginalKeptOnRequest(case: LargerCase) {
        val original = case.source()
        val kept = run(original, case.options)
        val resultSize = kept.details.getValue(ImageCompressTool.DETAIL_RESULT_SIZE).toInt()
        assertTrue(resultSize > original.size, "$resultSize > ${original.size}")
        val largerKept = Messages.text(LARGER_KEPT_KEY, original.size.toString(), resultSize.toString())
        val larger = Messages.text(LARGER_KEY, original.size.toString(), resultSize.toString())
        assertEquals(case.format, kept.details[ImageCompressTool.DETAIL_FORMAT])
        assertContentEquals(original, kept.output)
        assertEquals("true", kept.details[ImageCompressTool.DETAIL_KEPT_ORIGINAL])
        assertTrue(largerKept in kept.warnings, kept.warnings.toString())
        assertFalse(larger in kept.warnings)
        assertTrue(kept.details.getValue(ImageCompressTool.DETAIL_REDUCTION).startsWith("-"))
        assertSizes(kept, original)
        val replaced = run(original, case.options + (ImageCompressTool.KEEP_ORIGINAL to "false"))
        assertEquals(resultSize, replaced.output.size)
        assertEquals(resultSize.toString(), replaced.details[ImageCompressTool.DETAIL_RESULT_SIZE])
        assertEquals("false", replaced.details[ImageCompressTool.DETAIL_KEPT_ORIGINAL])
        assertTrue(larger in replaced.warnings, replaced.warnings.toString())
        assertFalse(largerKept in replaced.warnings)
        assertTrue(layoutWarnings(replaced).isEmpty())
        assertEquals(kept.details[ImageCompressTool.DETAIL_REDUCTION], replaced.details[ImageCompressTool.DETAIL_REDUCTION])
        assertSizes(replaced, original)
        val source = decode(original)
        val decoded = decode(replaced.output)
        assertEquals(source.width, decoded.width)
        assertEquals(source.height, decoded.height)
    }

    @Test
    fun equalSizeResultIsNotReportedAsLarger() {
        val original = rawPng(1, 1, 8, 0, null, byteArrayOf(0, 7))
        val result = run(original)
        assertEquals(original.size.toString(), result.details[ImageCompressTool.DETAIL_RESULT_SIZE])
        assertEquals("0.00%", result.details[ImageCompressTool.DETAIL_REDUCTION])
        assertEquals("false", result.details[ImageCompressTool.DETAIL_KEPT_ORIGINAL])
        assertTrue(result.warnings.isEmpty(), result.warnings.toString())
        assertSizes(result, original)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["gif", "bmp", "tiff"])
    fun otherImageFormatsAreRejectedListingPngAndJpg(format: String) {
        val input = encoded(jpgImage(16, 16, BufferedImage.TYPE_INT_RGB), format, null)
        val failure = assertFailsWith<ImageCompressUnsupportedFormat> { run(input) }
        assertEquals(format.uppercase(Locale.ROOT), failure.formatName)
        assertEquals(listOf("PNG", "JPG"), failure.supportedFormats)
        assertTrue(failure.message.orEmpty().endsWith("PNG, JPG"), failure.message)
        val notice = RemediationCatalog.noticeFor(ImageCompressTool.ID, failure, null)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertTrue("PNG" in notice.remediation && "JPG" in notice.remediation, notice.remediation)
    }

    companion object {
        init {
            System.setProperty("java.awt.headless", "true")
        }

        private const val PNG_WIDTH = 24
        private const val PNG_HEIGHT = 16
        private const val PNG_FORMAT = "javax_imageio_png_1.0"
        private const val LAYOUT_KEY = "utility.image-compress.warning.layoutChanged"
        private const val LARGER_KEY = "utility.image-compress.warning.larger"
        private const val LARGER_KEPT_KEY = "utility.image-compress.warning.largerKept"
        private const val DROPPED_KEY = "utility.image-compress.warning.metadataDropped"
        private val QUALITIES = listOf(100, 95, 75, 50, 25, 5, 0)
        private val NO_KEEP = mapOf(ImageCompressTool.KEEP_ORIGINAL to "false")
        private val METADATA_CONTAINERS = setOf("tEXt", "iTXt", "zTXt", "APP1", "COM")
        private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        private val EXIF_PAYLOAD = "Exif".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0, 0, 0x49, 0x49, 0x2A, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0)

        @JvmStatic
        fun pngLayoutCases(): List<PngLayoutCase> = listOf(
            PngLayoutCase("rgb 8-bit", 2, 8) { patterned(BufferedImage(PNG_WIDTH, PNG_HEIGHT, BufferedImage.TYPE_INT_RGB)) },
            PngLayoutCase("rgba 8-bit", 6, 8) { patterned(BufferedImage(PNG_WIDTH, PNG_HEIGHT, BufferedImage.TYPE_INT_ARGB)) },
            PngLayoutCase("gray 8-bit", 0, 8) { patterned(BufferedImage(PNG_WIDTH, PNG_HEIGHT, BufferedImage.TYPE_BYTE_GRAY)) },
            PngLayoutCase("gray alpha 8-bit", 4, 8) { patterned(interleaved(ColorSpace.CS_GRAY, 2, DataBuffer.TYPE_BYTE, true)) },
            PngLayoutCase("indexed palette", 3, 8) {
                patterned(BufferedImage(PNG_WIDTH, PNG_HEIGHT, BufferedImage.TYPE_BYTE_INDEXED))
            },
            PngLayoutCase("black and white 1-bit", 0, 1) {
                patterned(BufferedImage(PNG_WIDTH, PNG_HEIGHT, BufferedImage.TYPE_BYTE_BINARY))
            },
            PngLayoutCase("gray 16-bit", 0, 16) { patterned(BufferedImage(PNG_WIDTH, PNG_HEIGHT, BufferedImage.TYPE_USHORT_GRAY)) },
            PngLayoutCase("rgb 16-bit", 2, 16) { patterned(interleaved(ColorSpace.CS_sRGB, 3, DataBuffer.TYPE_USHORT, false)) }
        )

        @JvmStatic
        fun grayPaletteCases(): List<GrayPaletteCase> = listOf(
            GrayPaletteCase("gray ramp palette 8-bit", 8),
            GrayPaletteCase("gray ramp palette 2-bit", 2)
        )

        @JvmStatic
        fun jpgCases(): List<JpgCase> = listOf(
            JpgCase("rgb 48x32", 48, 32, BufferedImage.TYPE_INT_RGB),
            JpgCase("gray 48x32", 48, 32, BufferedImage.TYPE_BYTE_GRAY),
            JpgCase("rgb odd 37x23", 37, 23, BufferedImage.TYPE_INT_RGB)
        )

        @JvmStatic
        fun metadataCases(): List<MetadataCase> = listOf(
            MetadataCase("png tEXt chunk", "tEXt", "text-note-101") {
                pngWithText(
                    IIOMetadataNode("tEXt").apply {
                        appendChild(entry("tEXtEntry", "keyword" to "Comment", "value" to "text-note-101"))
                    }
                )
            },
            MetadataCase("png iTXt chunk", "iTXt", "itxt-note-202") {
                pngWithText(
                    IIOMetadataNode("iTXt").apply {
                        appendChild(
                            entry(
                                "iTXtEntry",
                                "keyword" to "Author",
                                "compressionFlag" to "FALSE",
                                "compressionMethod" to "0",
                                "languageTag" to "en",
                                "translatedKeyword" to "Author",
                                "text" to "itxt-note-202"
                            )
                        )
                    }
                )
            },
            MetadataCase("png zTXt chunk", "zTXt", "Description") {
                pngWithText(
                    IIOMetadataNode("zTXt").apply {
                        appendChild(
                            entry("zTXtEntry", "keyword" to "Description", "compressionMethod" to "deflate", "text" to "ztxt")
                        )
                    }
                )
            },
            MetadataCase("jpg exif app1 segment", "APP1", "Exif") { jpgWithSegment(0xE1, EXIF_PAYLOAD) },
            MetadataCase("jpg xmp app1 segment", "APP1", "xmp-note-303") {
                jpgWithSegment(0xE1, "http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta>xmp-note-303</x:xmpmeta>".toByteArray())
            },
            MetadataCase("jpg com segment", "COM", "com-note-404") { jpgWithSegment(0xFE, "com-note-404".toByteArray()) }
        )

        @JvmStatic
        fun largerCases(): List<LargerCase> = listOf(
            LargerCase("sub-filtered gray png", "PNG", emptyMap()) { subFilteredGradientPng() },
            LargerCase("rgb jpg compressed at quality 0", "JPG", mapOf(ImageCompressTool.QUALITY to "100")) {
                compressedJpg(BufferedImage.TYPE_INT_RGB, 0)
            },
            LargerCase("gray jpg compressed at quality 5", "JPG", mapOf(ImageCompressTool.QUALITY to "100")) {
                compressedJpg(BufferedImage.TYPE_BYTE_GRAY, 5)
            }
        )

        private fun compressedJpg(type: Int, quality: Int): ByteArray {
            val source = encoded(jpgImage(64, 64, type), "jpeg", 0.9f)
            val options = NO_KEEP + (ImageCompressTool.QUALITY to quality.toString())
            return ImageCompressTool().run(
                UtilityRequest(source, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
            ).output
        }

        private fun grayLevels(image: BufferedImage): IntArray {
            val model = image.colorModel
            return IntArray(image.width * image.height) { index ->
                val sample = image.raster.getSample(index % image.width, index / image.width, 0)
                if (model is IndexColorModel) model.getRed(sample) else sample
            }
        }

        private fun interleaved(space: Int, bands: Int, dataType: Int, alpha: Boolean): BufferedImage =
            ImageTypeSpecifier.createInterleaved(
                ColorSpace.getInstance(space),
                IntArray(bands) { it },
                dataType,
                alpha,
                false
            ).createBufferedImage(PNG_WIDTH, PNG_HEIGHT)

        private fun patterned(image: BufferedImage): BufferedImage {
            val random = Random(11)
            val raster = image.raster
            val sizes = raster.sampleModel.sampleSize
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    for (band in 0 until raster.numBands) {
                        val max = (1 shl sizes[band]) - 1
                        val value = ((x * 37 + y * 53 + band * 89) * 257 + random.nextInt(4096)) and max
                        raster.setSample(x, y, band, value)
                    }
                }
            }
            return image
        }

        private fun jpgImage(width: Int, height: Int, type: Int): BufferedImage {
            val image = BufferedImage(width, height, type)
            val random = Random(7)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val red = (x * 5 + random.nextInt(16)) and 0xFF
                    val green = (y * 7 + random.nextInt(16)) and 0xFF
                    val blue = (x + y) and 0xFF
                    image.setRGB(x, y, (0xFF shl 24) or (red shl 16) or (green shl 8) or blue)
                }
            }
            return image
        }

        private fun written(writer: ImageWriter, image: IIOImage, param: ImageWriteParam?): ByteArray {
            val output = ByteArrayOutputStream()
            ImageIO.createImageOutputStream(output).use { stream ->
                writer.output = stream
                writer.write(null, image, param)
            }
            return output.toByteArray()
        }

        private fun encoded(image: BufferedImage, format: String, quality: Float?): ByteArray {
            val writer = ImageIO.getImageWritersByFormatName(format).next()
            try {
                val param = writer.defaultWriteParam
                if (quality != null) {
                    param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                    param.compressionQuality = quality
                }
                return written(writer, IIOImage(image, null, null), param)
            } finally {
                writer.dispose()
            }
        }

        private fun entry(name: String, vararg attributes: Pair<String, String>): IIOMetadataNode =
            IIOMetadataNode(name).apply { attributes.forEach { (key, value) -> setAttribute(key, value) } }

        private fun pngWithText(textNode: IIOMetadataNode): ByteArray {
            val image = patterned(BufferedImage(PNG_WIDTH, PNG_HEIGHT, BufferedImage.TYPE_INT_RGB))
            val writer = ImageIO.getImageWritersByFormatName("png").next()
            try {
                val metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), null)
                metadata.mergeTree(PNG_FORMAT, IIOMetadataNode(PNG_FORMAT).apply { appendChild(textNode) })
                return written(writer, IIOImage(image, null, metadata), null)
            } finally {
                writer.dispose()
            }
        }

        private fun jpgWithSegment(marker: Int, payload: ByteArray): ByteArray {
            val jpeg = encoded(jpgImage(48, 32, BufferedImage.TYPE_INT_RGB), "jpeg", 0.9f)
            val app0End = 4 + unsigned16(jpeg, 4)
            val length = payload.size + 2
            val segment = byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()) + payload
            return jpeg.copyOfRange(0, app0End) + segment + jpeg.copyOfRange(app0End, jpeg.size)
        }

        private fun unsigned16(bytes: ByteArray, offset: Int): Int =
            ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

        private fun isPng(bytes: ByteArray): Boolean =
            bytes.size >= PNG_SIGNATURE.size && bytes.copyOfRange(0, PNG_SIGNATURE.size).contentEquals(PNG_SIGNATURE)

        private fun containers(bytes: ByteArray): List<String> = if (isPng(bytes)) pngChunkTypes(bytes) else jpgSegments(bytes)

        private fun pngChunkTypes(bytes: ByteArray): List<String> {
            val types = mutableListOf<String>()
            var offset = PNG_SIGNATURE.size
            while (offset + 8 <= bytes.size) {
                val length = ByteBuffer.wrap(bytes, offset, 4).int
                types += String(bytes, offset + 4, 4, Charsets.US_ASCII)
                offset += 12 + length
            }
            return types
        }

        private fun jpgSegments(bytes: ByteArray): List<String> {
            val names = mutableListOf<String>()
            var offset = 2
            while (offset + 4 <= bytes.size && (bytes[offset].toInt() and 0xFF) == 0xFF) {
                val marker = bytes[offset + 1].toInt() and 0xFF
                if (marker == 0xDA) break
                names += when (marker) {
                    0xE1 -> "APP1"
                    0xFE -> "COM"
                    else -> "M" + marker.toString(16)
                }
                offset += 2 + unsigned16(bytes, offset + 2)
            }
            return names
        }

        private fun chunk(type: String, data: ByteArray): ByteArray {
            val typeBytes = type.toByteArray(Charsets.US_ASCII)
            val crc = CRC32().apply {
                update(typeBytes)
                update(data)
            }
            return ByteBuffer.allocate(12 + data.size).putInt(data.size).put(typeBytes).put(data).putInt(crc.value.toInt()).array()
        }

        private fun deflated(data: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.BEST_COMPRESSION)
            val output = ByteArrayOutputStream()
            try {
                DeflaterOutputStream(output, deflater).use { it.write(data) }
            } finally {
                deflater.end()
            }
            return output.toByteArray()
        }

        private fun rawPng(width: Int, height: Int, bitDepth: Int, colorType: Int, palette: ByteArray?, rows: ByteArray): ByteArray {
            val header = ByteBuffer.allocate(13).putInt(width).putInt(height)
                .put(byteArrayOf(bitDepth.toByte(), colorType.toByte(), 0, 0, 0)).array()
            val output = ByteArrayOutputStream()
            output.write(PNG_SIGNATURE)
            output.write(chunk("IHDR", header))
            if (palette != null) output.write(chunk("PLTE", palette))
            output.write(chunk("IDAT", deflated(rows)))
            output.write(chunk("IEND", ByteArray(0)))
            return output.toByteArray()
        }

        private fun grayRampPalettePng(bitDepth: Int): ByteArray {
            val width = 32
            val height = 16
            val entries = 1 shl bitDepth
            val palette = ByteArray(entries * 3) { (it / 3 * 255 / (entries - 1)).toByte() }
            val rowBytes = (width * bitDepth + 7) / 8
            val random = Random(5)
            val rows = ByteArray(height * (rowBytes + 1))
            for (y in 0 until height) {
                for (i in 1..rowBytes) rows[y * (rowBytes + 1) + i] = random.nextInt(256).toByte()
            }
            return rawPng(width, height, bitDepth, 3, palette, rows)
        }

        private fun subFilteredGradientPng(): ByteArray {
            val size = 64
            val rows = ByteArray(size * (size + 1))
            for (y in 0 until size) {
                val start = y * (size + 1)
                rows[start] = 1
                rows[start + 1] = (y + 40).toByte()
                for (x in 1 until size) rows[start + 1 + x] = 3
            }
            return rawPng(size, size, 8, 0, null, rows)
        }
    }
}
