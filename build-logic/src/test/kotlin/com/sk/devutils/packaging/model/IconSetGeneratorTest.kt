package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.abs

/** Unit tests for [IconSetGenerator] (Requirement 5.3). */
class IconSetGeneratorTest {

    /** One ICO directory entry as written on disk. */
    private data class IcoEntry(
        val width: Int,
        val height: Int,
        val colorCount: Int,
        val reserved: Int,
        val planes: Int,
        val bitCount: Int,
        val size: Int,
        val offset: Int,
    )

    /** Parses [ico], asserting the header and that the entries are contiguous, in order, and fill the file. */
    private fun parseIco(ico: ByteArray): List<Pair<IcoEntry, BufferedImage>> {
        val buffer = ByteBuffer.wrap(ico).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, buffer.getShort(0).toInt(), "ICONDIR reserved")
        assertEquals(1, buffer.getShort(2).toInt(), "ICONDIR type (1 = icon)")
        val count = buffer.getShort(4).toInt()
        var expectedOffset = 6 + 16 * count
        return (0 until count).map { index ->
            val base = 6 + 16 * index
            val entry = IcoEntry(
                width = ico[base].toInt() and 0xFF,
                height = ico[base + 1].toInt() and 0xFF,
                colorCount = ico[base + 2].toInt() and 0xFF,
                reserved = ico[base + 3].toInt() and 0xFF,
                planes = buffer.getShort(base + 4).toInt(),
                bitCount = buffer.getShort(base + 6).toInt(),
                size = buffer.getInt(base + 8),
                offset = buffer.getInt(base + 12),
            )
            assertEquals(expectedOffset, entry.offset, "entry $index offset follows the previous image")
            assertTrue(entry.size > 0 && entry.offset + entry.size <= ico.size, "entry $index lies inside the file")
            expectedOffset += entry.size
            entry to decodePng(ico.copyOfRange(entry.offset, entry.offset + entry.size), "ICO entry $index")
        }.also { assertEquals(ico.size, expectedOffset, "the images end at the end of the file") }
    }

    /** Parses [icns], asserting the magic, the total length, and that the chunks fill the file. */
    private fun parseIcns(icns: ByteArray): List<Pair<String, BufferedImage>> {
        val buffer = ByteBuffer.wrap(icns).order(ByteOrder.BIG_ENDIAN)
        assertEquals("icns", String(icns, 0, 4, Charsets.US_ASCII), "ICNS magic")
        assertEquals(icns.size, buffer.getInt(4), "ICNS total length")
        val chunks = mutableListOf<Pair<String, BufferedImage>>()
        var position = 8
        while (position < icns.size) {
            assertTrue(position + 8 <= icns.size, "chunk header at $position lies inside the file")
            val type = String(icns, position, 4, Charsets.US_ASCII)
            val length = buffer.getInt(position + 4)
            assertTrue(length > 8 && position + length <= icns.size, "chunk '$type' lies inside the file")
            chunks += type to decodePng(icns.copyOfRange(position + 8, position + length), "ICNS chunk '$type'")
            position += length
        }
        assertEquals(icns.size, position, "chunk lengths sum to the total length")
        return chunks
    }

    private fun decodePng(bytes: ByteArray, what: String): BufferedImage {
        assertArrayEquals(PNG_SIGNATURE, bytes.copyOfRange(0, PNG_SIGNATURE.size), "$what is a PNG stream")
        return checkNotNull(ImageIO.read(ByteArrayInputStream(bytes))) { "$what does not decode" }
    }

    private fun assertSize(expected: Int, image: BufferedImage, what: String) {
        assertEquals(expected, image.width, "$what width")
        assertEquals(expected, image.height, "$what height")
    }

    private fun alpha(image: BufferedImage, x: Int, y: Int): Int = image.getRGB(x, y) ushr 24

    @Test
    fun `ico has the icon header, one 32-bit entry per size, and PNG images of the listed sizes`() {
        val entries = parseIco(placeholderSet.ico)
        assertEquals(listOf(16, 24, 32, 48, 64, 128, 256), IconSetGenerator.ICO_SIZES)
        assertEquals(IconSetGenerator.ICO_SIZES.size, entries.size, "entry count")
        entries.zip(IconSetGenerator.ICO_SIZES).forEach { (parsed, size) ->
            val (entry, image) = parsed
            val encoded = if (size == 256) 0 else size
            assertEquals(encoded, entry.width, "$size px entry width byte")
            assertEquals(encoded, entry.height, "$size px entry height byte")
            assertEquals(0, entry.colorCount, "$size px entry colour count")
            assertEquals(0, entry.reserved, "$size px entry reserved")
            assertEquals(1, entry.planes, "$size px entry planes")
            assertEquals(32, entry.bitCount, "$size px entry bit count")
            assertSize(size, image, "$size px ICO image")
        }
    }

    @Test
    fun `icns has the magic, the total length, and ic07 to ic10 chunks of 128 to 1024 px`() {
        val chunks = parseIcns(placeholderSet.icns)
        assertEquals(listOf("ic07", "ic08", "ic09", "ic10"), chunks.map { it.first })
        chunks.zip(listOf(128, 256, 512, 1024)).forEach { (chunk, size) ->
            assertSize(size, chunk.second, "ICNS chunk '${chunk.first}'")
        }
    }

    @Test
    fun `linux png is 512 px`() {
        assertSize(512, decodePng(placeholderSet.png, "Linux PNG"), "Linux PNG")
    }

    @Test
    fun `transparent corners stay transparent and the body stays opaque at 16 px`() {
        val small = parseIco(placeholderSet.ico).first().second
        assertSize(16, small, "smallest ICO image")
        listOf(0 to 0, 15 to 0, 0 to 15, 15 to 15).forEach { (x, y) ->
            assertEquals(0, alpha(small, x, y), "corner ($x, $y) alpha")
        }
        assertEquals(255, alpha(small, 8, 3), "body alpha")
    }

    @Test
    fun `scale returns an ARGB image of the requested size`() {
        val scaled = IconSetGenerator.scale(placeholderSource, 48)
        assertSize(48, scaled, "scaled image")
        assertEquals(BufferedImage.TYPE_INT_ARGB, scaled.type)
        assertThrows<IllegalArgumentException> { IconSetGenerator.scale(placeholderSource, 0) }
    }

    @Test
    fun `generate rejects non-square and too-small sources`() {
        val nonSquare = assertThrows<IllegalArgumentException> {
            IconSetGenerator.generate(BufferedImage(1024, 1100, BufferedImage.TYPE_INT_ARGB))
        }
        assertTrue("square" in nonSquare.message!! && "1024x1100" in nonSquare.message!!, nonSquare.message)
        val tooSmall = assertThrows<IllegalArgumentException> {
            IconSetGenerator.generate(BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB))
        }
        assertTrue("1024x1024" in tooSmall.message!! && "512x512" in tooSmall.message!!, tooSmall.message)
    }

    @Test
    fun `generate from files writes each requested file and rejects unreadable sources`(@TempDir dir: Path) {
        val source = dir.resolve("source.png").toFile()
        assertTrue(ImageIO.write(placeholderSource, "png", source))
        val ico = dir.resolve("out/nested/app.ico").toFile()
        val png = dir.resolve("out/app.png").toFile()
        IconSetGenerator.generate(source, ico = ico, icns = null, png = png)
        assertEquals(IconSetGenerator.ICO_SIZES.size, parseIco(ico.readBytes()).size)
        assertSize(512, decodePng(png.readBytes(), "written PNG"), "written PNG")
        assertEquals(listOf("app.ico"), ico.parentFile.list()!!.toList())

        val text = dir.resolve("not-an-image.png").toFile().apply { writeText("plain text") }
        assertThrows<IllegalArgumentException> { IconSetGenerator.generate(text, ico, null, null) }
    }

    @Test
    fun `committed icon set is well formed and matches what the generator derives from the committed source`() {
        val directory = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "packaging/icons") }
            .first { File(it, "devutils-source.png").isFile }
        val source = checkNotNull(ImageIO.read(File(directory, "devutils-source.png")))
        assertSize(1024, source, "committed source")
        val expected = IconSetGenerator.generate(source)

        val committedIco = parseIco(File(directory, "devutils.ico").readBytes())
        val committedIcns = parseIcns(File(directory, "devutils.icns").readBytes())
        val committedPng = decodePng(File(directory, "devutils.png").readBytes(), "committed PNG")

        val expectedIco = parseIco(expected.ico)
        assertEquals(expectedIco.map { it.first.width }, committedIco.map { it.first.width })
        expectedIco.zip(committedIco).forEach { (want, have) ->
            assertSamePixels(want.second, have.second, "ICO ${want.second.width} px")
        }
        val expectedIcns = parseIcns(expected.icns)
        assertEquals(expectedIcns.map { it.first }, committedIcns.map { it.first })
        expectedIcns.zip(committedIcns).forEach { (want, have) ->
            assertSamePixels(want.second, have.second, "ICNS '${want.first}'")
        }
        assertSamePixels(decodePng(expected.png, "generated PNG"), committedPng, "Linux PNG")
    }

    /**
     * Asserts equal dimensions and per-channel differences of at most [PIXEL_TOLERANCE], so a JDK update that
     * changes bicubic rounding does not fail the check while a changed source or a stale icon set does.
     */
    private fun assertSamePixels(expected: BufferedImage, actual: BufferedImage, what: String) {
        assertEquals(expected.width, actual.width, "$what width")
        assertEquals(expected.height, actual.height, "$what height")
        var worst = 0
        for (y in 0 until expected.height) for (x in 0 until expected.width) {
            val a = expected.getRGB(x, y)
            val b = actual.getRGB(x, y)
            for (shift in 0..24 step 8) worst = maxOf(worst, abs((a ushr shift and 0xFF) - (b ushr shift and 0xFF)))
        }
        assertTrue(worst <= PIXEL_TOLERANCE, "$what differs by up to $worst per channel; rerun generateIconSet")
    }

    companion object {
        private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        private const val PIXEL_TOLERANCE = 2

        private val placeholderSource: BufferedImage by lazy { PlaceholderIcon.render(1024) }
        private val placeholderSet: IconSet by lazy { IconSetGenerator.generate(placeholderSource) }
    }
}
