package com.sk.devutils.util.spi

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.nio.charset.Charset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class OutputKindsTest {

    @Test
    fun textWithTabLineFeedAndCarriageReturnIsText() {
        assertEquals(OutputKind.TEXT, OutputKinds.classify(ByteArray(0), Charsets.UTF_8))
        assertEquals(OutputKind.TEXT, OutputKinds.classify("hello world".toByteArray(), Charsets.US_ASCII))
        assertEquals(OutputKind.TEXT, OutputKinds.classify("a\tb\nc\r\nd".toByteArray(), Charsets.UTF_8))
        assertEquals(OutputKind.TEXT, OutputKinds.classify("caf\u00e9 \u2713 \uD83D\uDE00".toByteArray(), Charsets.UTF_8))
    }

    @Test
    fun invalidEncodingsNulAndOtherControlCharactersAreBinary() {
        assertEquals(OutputKind.BINARY, OutputKinds.classify(bytes(0xC3), Charsets.UTF_8))
        assertEquals(OutputKind.BINARY, OutputKinds.classify(bytes(0xFF, 0xFE, 0x41), Charsets.UTF_8))
        assertEquals(OutputKind.BINARY, OutputKinds.classify(bytes(0xC3, 0x28), Charsets.UTF_8))
        assertEquals(OutputKind.BINARY, OutputKinds.classify("a\u0000b".toByteArray(), Charsets.UTF_8))
        assertEquals(OutputKind.BINARY, OutputKinds.classify(bytes(0x00), Charsets.ISO_8859_1))
        for (control in listOf(0x01, 0x07, 0x08, 0x0B, 0x0C, 0x1B, 0x1F)) {
            assertEquals(OutputKind.BINARY, OutputKinds.classify(bytes(0x61, control, 0x62), Charsets.UTF_8), "0x%02x".format(control))
        }
    }

    @Test
    fun classificationDependsOnTheCharset() {
        val latin = "caf\u00e9".toByteArray(Charsets.ISO_8859_1)
        assertEquals(OutputKind.TEXT, OutputKinds.classify(latin, Charsets.ISO_8859_1))
        assertEquals(OutputKind.BINARY, OutputKinds.classify(latin, Charsets.UTF_8))
        assertEquals(OutputKind.BINARY, OutputKinds.classify(bytes(0x80), Charsets.US_ASCII))
        val utf16 = "hi".toByteArray(Charsets.UTF_16LE)
        assertEquals(OutputKind.TEXT, OutputKinds.classify(utf16, Charsets.UTF_16LE))
        assertEquals(OutputKind.BINARY, OutputKinds.classify(utf16, Charsets.UTF_8))
        assertEquals(OutputKind.BINARY, OutputKinds.classify(bytes(0x00, 0x41, 0x00), Charsets.UTF_16BE))
    }

    @Test
    fun sniffRecognisesEveryKnownSignature() {
        val cases = listOf(
            padded(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) to ("png" to "image/png"),
            padded(0xFF, 0xD8, 0xFF, 0xE0) to ("jpg" to "image/jpeg"),
            ascii("GIF87a") to ("gif" to "image/gif"),
            ascii("GIF89a") to ("gif" to "image/gif"),
            padded(0x49, 0x49, 0x2A, 0x00) to ("tiff" to "image/tiff"),
            padded(0x4D, 0x4D, 0x00, 0x2A) to ("tiff" to "image/tiff"),
            ascii("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ") to ("webp" to "image/webp"),
            padded(0x1F, 0x8B, 0x08) to ("gz" to "application/gzip"),
            padded(0x50, 0x4B, 0x03, 0x04) to ("zip" to "application/zip"),
            padded(0x50, 0x4B, 0x05, 0x06) to ("zip" to "application/zip"),
            padded(0x50, 0x4B, 0x07, 0x08) to ("zip" to "application/zip"),
            ascii("%PDF-1.7\n") to ("pdf" to "application/pdf"),
            bytes(0x30, 0x82, 0x00, 0x04, 0x30, 0x02, 0x01, 0x00) to ("der" to "application/pkix-cert"),
            (ascii("BM") + ByteArray(24)) to ("bmp" to "image/bmp")
        )
        for ((input, expected) in cases) {
            assertEquals(expected, OutputKinds.sniff(input), input.joinToString(" ") { "%02x".format(it) })
        }
    }

    @Test
    fun sniffReturnsNullForUnknownOrTruncatedSignatures() {
        val cases = listOf(
            ByteArray(0),
            ascii("hello world"),
            bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A),
            bytes(0xFF, 0xD8),
            ascii("GIF8"),
            ascii("GIF88a"),
            bytes(0x49, 0x49, 0x2A),
            ascii("RIFF\u0000\u0000\u0000\u0000WAVE"),
            ascii("RIFF\u0000\u0000\u0000\u0000WEB"),
            bytes(0x1F),
            bytes(0x50, 0x4B, 0x01, 0x02),
            ascii("%PDF"),
            ascii("BM") + ByteArray(23)
        )
        for (input in cases) {
            assertNull(OutputKinds.sniff(input), input.joinToString(" ") { "%02x".format(it) })
        }
    }

    @Test
    fun derRequiresALengthWithinTheInputAndAnInnerSequence() {
        assertNull(OutputKinds.sniff(bytes(0x30, 0x82, 0x00, 0x00)))
        assertNull(OutputKinds.sniff(bytes(0x30, 0x82, 0x00, 0x00, 0x30)))
        assertNull(OutputKinds.sniff(bytes(0x30, 0x82, 0x01, 0x00, 0x30, 0x00, 0x00, 0x00)))
        assertNull(OutputKinds.sniff(bytes(0x30, 0x82, 0x00, 0x05, 0x30, 0x00, 0x00, 0x00)))
        assertNull(OutputKinds.sniff(bytes(0x30, 0x82, 0x00, 0x04, 0x02, 0x01, 0x00, 0x00)))
        assertNull(OutputKinds.sniff(bytes(0x30, 0x81, 0x04, 0x30, 0x02, 0x01, 0x00)))
        assertEquals("der" to "application/pkix-cert", OutputKinds.sniff(bytes(0x30, 0x82, 0x00, 0x01, 0x30)))
    }

    @Test
    fun bmpNeedsAtLeastTheMinimumHeaderSize() {
        assertNull(OutputKinds.sniff(ascii("BM")))
        assertNull(OutputKinds.sniff(ascii("BM") + ByteArray(23)))
        assertEquals("bmp" to "image/bmp", OutputKinds.sniff(ascii("BM") + ByteArray(24)))
        assertEquals("bmp" to "image/bmp", OutputKinds.sniff(ascii("BM") + ByteArray(100)))
    }

    @Test
    fun binaryTypeFallsBackToOctetStream() {
        assertEquals(OutputKinds.DEFAULT_BINARY_EXTENSION to OutputKinds.DEFAULT_BINARY_MEDIA_TYPE, OutputKinds.binaryType(bytes(0, 1, 2)))
        assertEquals("bin" to "application/octet-stream", OutputKinds.binaryType(ByteArray(0)))
        assertEquals("gz" to "application/gzip", OutputKinds.binaryType(padded(0x1F, 0x8B)))
    }

    @Test
    fun asBinaryAndClassifiedSetTheKindAndSniffedType() {
        val png = result(padded(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val binary = OutputKinds.asBinary(png)
        assertEquals(OutputKind.BINARY, binary.outputKind)
        assertEquals("png", binary.fileExtension)
        assertEquals("image/png", binary.mediaType)
        val text = result("plain\n".toByteArray())
        assertSame(text, OutputKinds.classified(text, Charsets.UTF_8))
        val unknown = OutputKinds.classified(result(bytes(0x00, 0x01)), Charsets.UTF_8)
        assertEquals(OutputKind.BINARY, unknown.outputKind)
        assertEquals("bin", unknown.fileExtension)
        assertEquals("application/octet-stream", unknown.mediaType)
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: dev-utils-polish, Property 2: Output classification (Validates: Requirements 6.3)")
    fun bytesWithANulAreBinaryAndTextWithoutControlCharactersIsText(): Unit = runBlocking {
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), withNul, Arb.element(NUL_IS_ZERO_CHARSETS)) { bytes, charset ->
            assertEquals(OutputKind.BINARY, OutputKinds.classify(bytes, charset), charset.name())
        }
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), unicodeText, Arb.element(UNICODE_CHARSETS)) { text, charset ->
            assertEquals(OutputKind.TEXT, OutputKinds.classify(text.toByteArray(charset), charset), charset.name())
        }
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), latinText) { text ->
            assertEquals(OutputKind.TEXT, OutputKinds.classify(text.toByteArray(Charsets.ISO_8859_1), Charsets.ISO_8859_1))
        }
    }

    private fun result(output: ByteArray) = UtilityResult(output, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    private fun padded(vararg values: Int): ByteArray = bytes(*values) + ByteArray(16)

    private fun ascii(text: String): ByteArray = text.toByteArray(Charsets.ISO_8859_1)

    private companion object {
        const val SEED = 0x6F75_7470L
        const val ITERATIONS = 200
        val NUL_IS_ZERO_CHARSETS: List<Charset> =
            listOf(Charsets.UTF_8, Charsets.ISO_8859_1, Charsets.US_ASCII, Charset.forName("windows-1252"))
        val UNICODE_CHARSETS: List<Charset> =
            listOf(Charsets.UTF_8, Charsets.UTF_16, Charsets.UTF_16LE, Charsets.UTF_16BE)
        val withNul: Arb<ByteArray> = Arb.bind(Arb.list(Arb.byte(), 0..64), Arb.list(Arb.byte(), 0..64)) { before, after ->
            (before + 0.toByte() + after).toByteArray()
        }
        val allowedControl: Arb<Int> = Arb.element(0x09, 0x0A, 0x0D)
        val unicodeText: Arb<String> = Arb.string(
            0..64,
            Arb.choice(
                allowedControl,
                Arb.int(0x20..0x7E),
                Arb.int(0xA0..0xD7FF),
                Arb.int(0xE000..0xFFFD),
                Arb.int(0x10000..0x10FFFF)
            ).map(::Codepoint)
        )
        val latinText: Arb<String> =
            Arb.string(0..64, Arb.choice(allowedControl, Arb.int(0x20..0x7E), Arb.int(0xA0..0xFF)).map(::Codepoint))
    }
}
