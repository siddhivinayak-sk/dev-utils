package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestReporter
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class ImageConvertRoundTripIntegrationTest {
    private val tool = ImageConvertTool()

    class Sample(private val name: String, val image: BufferedImage) {
        override fun toString(): String = name
    }

    @BeforeEach
    fun requireWebpCodec() {
        Assumptions.assumeTrue(
            ImageConvertFormat.WEBP in ImageConvertCodecs.writableTargets(),
            "webp-imageio native library did not load on ${System.getProperty("os.name")} " +
                "${System.getProperty("os.arch")}; skipping WEBP round-trip tests"
        )
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    fun `png to lossless webp and back to png keeps every pixel`(sample: Sample, reporter: TestReporter) {
        val sourcePng = png(sample.image)
        val webp = convert(sourcePng, ImageConvertTool.TARGET_FORMAT to "WEBP", ImageConvertTool.LOSSLESS to "true")
        assertEquals("PNG", webp.details[ImageConvertTool.DETAIL_SOURCE_FORMAT])
        assertEquals(ImageConvertTool.COMPRESSION_LOSSLESS, webp.details[ImageConvertTool.DETAIL_COMPRESSION])
        val back = convert(webp.output, ImageConvertTool.TARGET_FORMAT to "PNG")
        assertEquals("WEBP", back.details[ImageConvertTool.DETAIL_SOURCE_FORMAT])
        val pngReaders = readerNames(sourcePng)
        val webpReaders = readerNames(webp.output)
        reporter.publishEntry("pngReaders", pngReaders.joinToString())
        reporter.publishEntry("webpReaders", webpReaders.joinToString())
        println("$sample png readers=$pngReaders webp readers=$webpReaders")
        assertTrue(webpReaders.any { it.startsWith(WEBP_IMAGEIO_PACKAGE) }, webpReaders.toString())
        assertTrue(webpReaders.any { it.startsWith(TWELVE_MONKEYS_PACKAGE) }, webpReaders.toString())
        val expected = decode(sourcePng)
        assertSamePixels(expected, decode(back.output), "tool chain")
        assertSamePixels(expected, decodeWith(WEBP_IMAGEIO_PACKAGE, webp.output), WEBP_IMAGEIO_PACKAGE)
    }

    @Test
    fun `lossy webp at quality 80 keeps dimensions and stays close`() {
        val source = decode(png(gradient(48, 32, alpha = false)))
        val webp = convert(png(source), ImageConvertTool.TARGET_FORMAT to "WEBP", ImageConvertTool.QUALITY to "80")
        assertEquals("80", webp.details[ImageConvertTool.DETAIL_QUALITY])
        assertEquals(ImageConvertTool.COMPRESSION_LOSSY, webp.details[ImageConvertTool.DETAIL_COMPRESSION])
        val result = decode(convert(webp.output, ImageConvertTool.TARGET_FORMAT to "PNG").output)
        assertEquals(source.width to source.height, result.width to result.height)
        val error = meanChannelError(source, result)
        println("lossy webp quality 80 mean channel error=$error")
        assertTrue(error <= MAX_LOSSY_MEAN_ERROR, "mean channel error $error")
    }

    private fun convert(input: ByteArray, vararg options: Pair<String, String>): UtilityResult =
        tool.run(UtilityRequest(input, null, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED))

    private fun png(image: BufferedImage): ByteArray =
        ByteArrayOutputStream().also { assertTrue(ImageIO.write(image, "png", it)) }.toByteArray()

    private fun decode(bytes: ByteArray): BufferedImage = assertNotNull(ImageIO.read(ByteArrayInputStream(bytes)))

    private fun readerNames(bytes: ByteArray): List<String> =
        MemoryCacheImageInputStream(ByteArrayInputStream(bytes)).use { stream ->
            val names = mutableListOf<String>()
            ImageIO.getImageReaders(stream).forEach { reader ->
                names += reader.javaClass.name
                reader.dispose()
            }
            names
        }

    private fun decodeWith(readerPackage: String, bytes: ByteArray): BufferedImage =
        MemoryCacheImageInputStream(ByteArrayInputStream(bytes)).use { stream ->
            val reader = ImageIO.getImageReaders(stream).asSequence()
                .firstOrNull { it.javaClass.name.startsWith(readerPackage) }
            assertNotNull(reader, readerPackage)
            try {
                reader.setInput(stream, true, true)
                reader.read(0)
            } finally {
                reader.dispose()
            }
        }

    private fun pixels(image: BufferedImage): IntArray =
        image.getRGB(0, 0, image.width, image.height, null, 0, image.width)

    private fun visiblePixels(image: BufferedImage): IntArray =
        pixels(image).map { if (it ushr 24 == 0) 0 else it }.toIntArray()

    private fun assertSamePixels(expected: BufferedImage, actual: BufferedImage, decoder: String) {
        assertEquals(expected.width to expected.height, actual.width to actual.height, decoder)
        val want = visiblePixels(expected)
        val got = visiblePixels(actual)
        val index = want.indices.firstOrNull { want[it] != got[it] } ?: return
        val mismatches = want.indices.count { want[it] != got[it] }
        fail(
            "$decoder: $mismatches of ${want.size} pixels differ; first at (${index % expected.width}, " +
                "${index / expected.width}) expected ${hex(want[index])} actual ${hex(got[index])}"
        )
    }

    private fun meanChannelError(expected: BufferedImage, actual: BufferedImage): Double {
        val want = pixels(expected)
        val got = pixels(actual)
        val total = want.indices.sumOf { index ->
            CHANNEL_SHIFTS.sumOf { shift -> abs((want[index] ushr shift and 0xFF) - (got[index] ushr shift and 0xFF)).toLong() }
        }
        return total.toDouble() / (want.size * CHANNEL_SHIFTS.size)
    }

    private fun hex(argb: Int): String = "%08X".format(argb)

    companion object {
        private const val WEBP_IMAGEIO_PACKAGE = "com.luciad.imageio.webp."
        private const val TWELVE_MONKEYS_PACKAGE = "com.twelvemonkeys."
        private const val MAX_LOSSY_MEAN_ERROR = 8.0
        private const val SEED = 20240611L
        private val CHANNEL_SHIFTS = listOf(16, 8, 0)
        private val EDGE_ALPHAS = intArrayOf(0, 1, 2, 64, 127, 128, 200, 254, 255)

        init {
            System.setProperty("java.awt.headless", "true")
        }

        @JvmStatic
        fun samples(): List<Sample> = listOf(
            Sample("solid 1x1", filled(1, 1, alpha = false) { _, _ -> 0xFF3366CC.toInt() }),
            Sample("gradient 17x9", gradient(17, 9, alpha = false)),
            Sample("checkerboard 16x16", checkerboard(16, 16, 0xFF000000.toInt(), 0xFFFFFFFF.toInt())),
            Sample("noise 23x11", noise(23, 11, alpha = false)),
            Sample("alpha gradient 17x9", gradient(17, 9, alpha = true)),
            Sample("transparent checkerboard 12x12", checkerboard(12, 12, 0, 0x80FF4020.toInt())),
            Sample("alpha noise 13x7", noise(13, 7, alpha = true)),
            Sample("fully transparent 5x3", filled(5, 3, alpha = true) { _, _ -> 0 })
        )

        private fun filled(width: Int, height: Int, alpha: Boolean, argb: (Int, Int) -> Int): BufferedImage {
            val type = if (alpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB
            val image = BufferedImage(width, height, type)
            for (y in 0 until height) {
                for (x in 0 until width) image.setRGB(x, y, argb(x, y))
            }
            return image
        }

        private fun gradient(width: Int, height: Int, alpha: Boolean): BufferedImage =
            filled(width, height, alpha) { x, y ->
                val red = x * 255 / maxOf(1, width - 1)
                val green = y * 255 / maxOf(1, height - 1)
                val blue = (x + y) * 255 / maxOf(1, width + height - 2)
                val opacity = if (alpha) maxOf(1, red) else 0xFF
                (opacity shl 24) or (red shl 16) or (green shl 8) or blue
            }

        private fun checkerboard(width: Int, height: Int, first: Int, second: Int): BufferedImage =
            filled(width, height, alpha = true) { x, y -> if ((x / 2 + y / 2) % 2 == 0) first else second }

        private fun noise(width: Int, height: Int, alpha: Boolean): BufferedImage {
            val random = Random(SEED)
            return filled(width, height, alpha) { _, _ ->
                val rgb = random.nextInt(0x1000000)
                val opacity = if (alpha) EDGE_ALPHAS[random.nextInt(EDGE_ALPHAS.size)] else 0xFF
                (opacity shl 24) or rgb
            }
        }
    }
}
