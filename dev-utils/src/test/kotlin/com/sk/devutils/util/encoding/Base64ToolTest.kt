package com.sk.devutils.util.encoding
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Base64
import java.util.concurrent.CancellationException
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
class Base64ToolTest {
    private val tool = Base64Tool()
    private fun request(
        input: ByteArray,
        options: Map<String, String> = emptyMap(),
        charset: Charset = Charsets.UTF_8,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input, null, options, charset, cancellation, ProgressSink.IGNORED)
    private fun encode(text: String, vararg options: Pair<String, String>): String =
        String(tool.run(request(text.toByteArray(Charsets.UTF_8), mapOf(*options))).output, Charsets.UTF_8)
    private fun decodeOptions(vararg options: Pair<String, String>): Map<String, String> =
        mapOf(Base64Tool.MODE to Base64Tool.MODE_DECODE, *options)
    private fun pngBytes(width: Int, height: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, 0xFF0000)
        val buffer = ByteArrayOutputStream()
        ImageIO.write(image, "png", buffer)
        return buffer.toByteArray()
    }
    @Test
    fun `descriptor exposes the base64 encoding utility and its options`() {
        val descriptor = tool.descriptor
        assertEquals("base64", descriptor.id)
        assertEquals(UtilityCategory.ENCODING, descriptor.category)
        assertEquals(InputKind.TEXT_OR_FILE, descriptor.inputKind)
        assertFalse(descriptor.isSecurityTool)
        assertFalse(tool.supportsStreaming())
        val variant = descriptor.options.single { it.key == Base64Tool.VARIANT }
        assertIs<UtilityOption.Choice>(variant)
        assertEquals(
            listOf("STANDARD", "STANDARD_NO_PADDING", "URL_SAFE", "URL_SAFE_NO_PADDING", "MIME"),
            variant.values
        )
        assertTrue(descriptor.options.any { it is UtilityOption.Charset && it.key == Base64Tool.INPUT_CHARSET })
        assertTrue(descriptor.options.any { it is UtilityOption.Charset && it.key == Base64Tool.OUTPUT_CHARSET })
        assertTrue(descriptor.options.none { it.label.startsWith("utility.") })
    }
    @Test
    fun `encodes text with every variant`() {
        assertEquals("aGVsbG8/Pg==", encode("hello?>"))
        assertEquals("aGVsbG8/Pg", encode("hello?>", Base64Tool.VARIANT to "STANDARD_NO_PADDING"))
        assertEquals("aGVsbG8_Pg==", encode("hello?>", Base64Tool.VARIANT to "URL_SAFE"))
        assertEquals("aGVsbG8_Pg", encode("hello?>", Base64Tool.VARIANT to "URL_SAFE_NO_PADDING"))
        val mime = encode("x".repeat(60), Base64Tool.VARIANT to "MIME")
        val lines = mime.split("\r\n")
        assertEquals(listOf(76, 4), lines.map { it.length })
        assertEquals(Base64.getEncoder().encodeToString("x".repeat(60).toByteArray()), lines.joinToString(""))
    }
    @Test
    fun `wraps lines at the configured width and separator`() {
        val wrapped = encode(
            "hello?>",
            Base64Tool.WRAP_LINES to "true",
            Base64Tool.WRAP_WIDTH to "4",
            Base64Tool.LINE_SEPARATOR to "LF"
        )
        assertEquals("aGVs\nbG8/\nPg==", wrapped)
        val mime = encode(
            "x".repeat(60),
            Base64Tool.VARIANT to "MIME",
            Base64Tool.WRAP_LINES to "true",
            Base64Tool.WRAP_WIDTH to "40",
            Base64Tool.LINE_SEPARATOR to "CR"
        )
        assertEquals(listOf(40, 40), mime.split("\r").map { it.length })
        assertEquals("aGVsbG8/Pg==", encode("hello?>", Base64Tool.WRAP_LINES to "false", Base64Tool.WRAP_WIDTH to "4"))
    }
    @Test
    fun `encodes the text in the selected input charset`() {
        assertEquals("AEE=", encode("A", Base64Tool.INPUT_CHARSET to "UTF-16BE"))
        assertEquals("6Q==", encode("\u00e9", Base64Tool.INPUT_CHARSET to "ISO-8859-1"))
        assertEquals("w6k=", encode("\u00e9"))
    }
    @Test
    fun `wraps text and images as data uris with the detected mime type`() {
        assertEquals("data:text/plain;charset=UTF-8;base64,aGk=", encode("hi", Base64Tool.DATA_URI to "true"))
        val png = pngBytes(3, 2)
        val result = tool.run(request(png, mapOf(Base64Tool.DATA_URI to "true", Base64Tool.WRAP_LINES to "true")))
        val text = String(result.output, Charsets.UTF_8)
        assertEquals("data:image/png;base64," + Base64.getEncoder().encodeToString(png), text)
        assertEquals("image/png", result.details[Base64Tool.DETAIL_MIME_TYPE])
        assertEquals(1, result.warnings.size)
        assertEquals(SyntaxStyle.BASE64, result.outputSyntax)
    }
    @Test
    fun `decodes with or without padding and with either alphabet`() {
        val padded = tool.run(request("aGVsbG8/Pg==".toByteArray(), decodeOptions()))
        assertEquals("hello?>", String(padded.output, Charsets.UTF_8))
        assertTrue(padded.warnings.isEmpty())
        val urlSafe = tool.run(request("aGVsbG8_Pg".toByteArray(), decodeOptions()))
        assertEquals("hello?>", String(urlSafe.output, Charsets.UTF_8))
        assertEquals(1, urlSafe.warnings.size)
        val standardOnUrl = tool.run(request("aGVsbG8/Pg".toByteArray(), decodeOptions(Base64Tool.VARIANT to "URL_SAFE")))
        assertEquals("hello?>", String(standardOnUrl.output, Charsets.UTF_8))
        val mime = tool.run(request("aGVs\r\nbG8/\r\nPg==".toByteArray(), decodeOptions(Base64Tool.VARIANT to "MIME")))
        assertEquals("hello?>", String(mime.output, Charsets.UTF_8))
        assertNull(mime.preview)
    }
    @Test
    fun `decodes into the selected output charset`() {
        val latin = tool.run(request("6Q==".toByteArray(), decodeOptions(Base64Tool.OUTPUT_CHARSET to "ISO-8859-1")))
        assertEquals("\u00e9", String(latin.output, Charsets.UTF_8))
        assertTrue(latin.warnings.isEmpty())
        val raw = tool.run(request("6Q==".toByteArray(), decodeOptions()))
        assertContentEquals(byteArrayOf(0xE9.toByte()), raw.output)
        assertEquals(1, raw.warnings.size)
    }
    @Test
    fun `decoding an image yields the raw bytes and an image preview`() {
        val png = pngBytes(3, 2)
        val dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(png)
        val result = tool.run(request(dataUri.toByteArray(), decodeOptions()))
        assertContentEquals(png, result.output)
        val preview = assertIs<PreviewModel.Image>(result.preview)
        assertEquals(3, preview.width)
        assertEquals(2, preview.height)
        assertEquals("PNG", preview.format)
        assertEquals(3, ImageIO.read(preview.pngBytes.inputStream()).width)
        assertEquals("image/png", result.details[Base64Tool.DETAIL_MIME_TYPE])
        assertEquals("image/png", result.details[Base64Tool.DETAIL_DATA_URI_MIME_TYPE])
    }
    @Test
    fun `an unreadable image payload decodes without a preview`() {
        val broken = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        val encoded = Base64.getEncoder().encodeToString(broken)
        val result = tool.run(request(encoded.toByteArray(), decodeOptions()))
        assertContentEquals(broken, result.output)
        assertNull(result.preview)
        assertEquals(1, result.warnings.size)
    }
    @Test
    fun `decoded images and bytes are binary results and decoded text stays text`() {
        fun decode(bytes: ByteArray, vararg options: Pair<String, String>) =
            tool.run(request(Base64.getEncoder().encodeToString(bytes).toByteArray(), decodeOptions(*options)))
        val png = decode(pngBytes(3, 2))
        assertEquals(OutputKind.BINARY, png.outputKind)
        assertEquals("png" to "image/png", png.fileExtension to png.mediaType)
        val jpegBytes = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "jpeg", it)
        }.toByteArray()
        val jpeg = decode(jpegBytes)
        assertEquals(OutputKind.BINARY, jpeg.outputKind)
        assertEquals("jpg" to "image/jpeg", jpeg.fileExtension to jpeg.mediaType)
        val text = decode("tab\tand\r\nlines".toByteArray())
        assertEquals(OutputKind.TEXT, text.outputKind)
        assertNull(text.fileExtension)
        assertNull(text.mediaType)
        val invalid = decode(byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte()))
        assertEquals(OutputKind.BINARY, invalid.outputKind)
        assertEquals("bin" to "application/octet-stream", invalid.fileExtension to invalid.mediaType)
        assertEquals(1, invalid.warnings.size)
        val control = decode("bell\u0007".toByteArray())
        assertEquals(OutputKind.BINARY, control.outputKind)
        assertContentEquals("bell\u0007".toByteArray(), control.output)
        assertTrue(control.warnings.isEmpty())
        val gzip = decode(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00, 0x00))
        assertEquals("gz" to "application/gzip", gzip.fileExtension to gzip.mediaType)
        val latin = byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte())
        assertEquals(OutputKind.TEXT, decode(latin, Base64Tool.OUTPUT_CHARSET to "ISO-8859-1").outputKind)
        assertEquals(OutputKind.BINARY, decode(latin).outputKind)
        assertEquals(OutputKind.TEXT, tool.run(request(byteArrayOf(0, 1, 2))).outputKind)
    }
    @Test
    fun `invalid input reports the first invalid character position`() {
        val input = "QUJD\nQU*D".toByteArray()
        val findings = tool.validate(request(input, decodeOptions()))
        val finding = findings.single()
        assertEquals(TextPosition(2, 3), finding.position)
        assertContains(finding.reason, "*")
        val notice = RemediationCatalog.noticeFor(Base64Tool.ID, finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(TextPosition(2, 3), notice.position)
        assertContains(notice.remediation, "URL-safe")
        assertContains(notice.remediation, "line 2, column 3")
        val failure = assertFailsWith<Base64FormatException> { tool.run(request(input, decodeOptions())) }
        assertEquals(TextPosition(2, 3), failure.position)
        assertEquals(7, failure.offset)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
    }
    @Test
    fun `invalid input reasons suggest the matching variant`() {
        val mixed = tool.validate(request("ab+-".toByteArray(), decodeOptions())).single()
        assertEquals(TextPosition(1, 4), mixed.position)
        assertContains(mixed.reason, "URL-safe")
        val mixedUrl = tool.validate(request("ab-+".toByteArray(), decodeOptions(Base64Tool.VARIANT to "URL_SAFE_NO_PADDING"))).single()
        assertContains(mixedUrl.reason, "Standard without padding")
        val afterPadding = tool.validate(request("QQ==QQ".toByteArray(), decodeOptions())).single()
        assertEquals(TextPosition(1, 5), afterPadding.position)
        assertContains(afterPadding.reason, "padding")
        val withUri = tool.validate(request("data:text/plain;base64,a!".toByteArray(), decodeOptions())).single()
        assertEquals(TextPosition(1, 25), withUri.position)
        assertTrue(tool.validate(request("aGk=".toByteArray(), decodeOptions())).isEmpty())
        assertTrue(tool.validate(request("not base64 !".toByteArray())).isEmpty())
    }
    @Test
    fun `invalid option values are reported and rejected`() {
        val findings = tool.validate(
            request(
                "aGk=".toByteArray(),
                mapOf(
                    Base64Tool.VARIANT to "BOGUS",
                    Base64Tool.WRAP_LINES to "maybe",
                    Base64Tool.WRAP_WIDTH to "2",
                    Base64Tool.INPUT_CHARSET to "no-such-charset"
                )
            )
        )
        assertEquals(
            listOf(Base64Tool.VARIANT, Base64Tool.WRAP_LINES, Base64Tool.WRAP_WIDTH, Base64Tool.INPUT_CHARSET),
            findings.map { it.optionKey }
        )
        assertTrue(findings.all { it.allowedValues.isNotEmpty() && it.position == null })
        assertFailsWith<IllegalArgumentException> {
            tool.run(request("aGk=".toByteArray(), mapOf(Base64Tool.VARIANT to "BOGUS")))
        }
    }
    @Test
    fun `a cancelled request stops the run`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request("aGk=".toByteArray(), cancellation = cancelled)) }
        assertFailsWith<CancellationException> {
            tool.validate(request("aGk=".toByteArray(), decodeOptions(), cancellation = cancelled))
        }
    }
    @Test
    fun `image detection recognises common formats by magic bytes`() {
        assertEquals("image/jpeg", Base64ImagePreview.detect(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))?.mimeType)
        assertEquals("image/gif", Base64ImagePreview.detect("GIF89a....".toByteArray())?.mimeType)
        assertEquals("image/webp", Base64ImagePreview.detect("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray())?.mimeType)
        assertEquals("image/tiff", Base64ImagePreview.detect(byteArrayOf(0x49, 0x49, 0x2A, 0x00))?.mimeType)
        assertEquals("image/bmp", Base64ImagePreview.detect("BM".toByteArray() + ByteArray(12))?.mimeType)
        assertNull(Base64ImagePreview.detect("BMW is a car brand".toByteArray()))
        assertNotNull(Base64ImagePreview.detect(pngBytes(1, 1)))
    }
}
