package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.CatalogConsolidation
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CancellationException
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class QrToolsTest {
    private val generator = QrGeneratorTool()
    private val reader = QrReaderTool()

    private fun request(bytes: ByteArray, options: Map<String, String> = emptyMap(),
                        cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(bytes, null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    @Test
    fun `generates png and reads unicode text at every correction level`() {
        val input = "Hello, 世界 🌍".toByteArray(Charsets.UTF_8)
        for (level in listOf("L", "M", "Q", "H")) {
            val generated = generator.run(request(input, mapOf("size" to "256", "correction" to level)))
            assertEquals(OutputKind.BINARY, generated.outputKind)
            assertEquals("image/png", generated.mediaType)
            val image = assertIs<PreviewModel.Image>(generated.preview)
            assertEquals(256, image.width)
            assertContentEquals(input, reader.run(request(generated.output)).output)
        }
    }

    @Test
    fun `combined tool reads generated images and migrates legacy reader options`() {
        val input = "Hello, 世界 🌍".toByteArray(Charsets.UTF_8)
        val generated = generator.run(request(input))
        val migrated = CatalogConsolidation.migrateOptions("qr-reader", emptyMap())
        assertEquals(mapOf("action" to "read"), migrated)
        val decoded = generator.run(request(generated.output, migrated))
        assertEquals(OutputKind.TEXT, decoded.outputKind)
        assertContentEquals(input, decoded.output)
        assertTrue(generator.validate(request(byteArrayOf(1), mapOf("action" to "invalid"))).isNotEmpty())
    }

    @Test
    fun `invalid options capacity and undecodable images fail explicitly`() {
        assertTrue(generator.validate(request(ByteArray(0))).isNotEmpty())
        assertTrue(generator.validate(request(byteArrayOf(1), mapOf("size" to "255"))).isNotEmpty())
        assertTrue(generator.validate(request(byteArrayOf(1), mapOf("correction" to "bad"))).isNotEmpty())
        assertTrue(generator.validate(request(ByteArray(30_001))).isNotEmpty())
        assertFailsWith<IllegalArgumentException> { generator.run(request(ByteArray(5000) { 'x'.code.toByte() })) }
        assertTrue(reader.validate(request(ByteArray(0))).isNotEmpty())
        val blank = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        val graphics = blank.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, 256, 256)
        } finally {
            graphics.dispose()
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(blank, "png", it) }.toByteArray()
        assertFailsWith<IllegalArgumentException> { reader.run(request(bytes)) }
    }

    @Test
    fun `reader rejects characters not representable in output charset`() {
        val png = generator.run(request("世界".toByteArray(Charsets.UTF_8))).output
        val input = UtilityRequest(png, null, emptyMap(), StandardCharsets.US_ASCII,
            CancellationToken.NEVER, ProgressSink.IGNORED)
        assertFailsWith<java.nio.charset.CharacterCodingException> { reader.run(input) }
    }

    @Test
    fun `reader composites transparent background onto white`() {
        val png = generator.run(request("sample".toByteArray())).output
        val image = ImageIO.read(ByteArrayInputStream(png))
        val transparent = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                if (image.getRGB(x, y) and 0xFFFFFF == 0) transparent.setRGB(x, y, Color.BLACK.rgb)
            }
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(transparent, "png", it) }.toByteArray()
        assertEquals("sample", reader.run(request(bytes)).output.toString(Charsets.UTF_8))
    }

    @Test
    fun `both tools honor cancellation`() {
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { generator.run(request(byteArrayOf(1), cancellation = cancelled)) }
        assertFailsWith<CancellationException> { reader.run(request(byteArrayOf(1), cancellation = cancelled)) }
    }
}
