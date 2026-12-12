package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MediaTypeToolTest {
    private val tool = MediaTypeTool()

    private fun request(input: ByteArray, action: String = MediaTypeTool.DETECT, cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(input, null, mapOf(MediaTypeTool.ACTION to action), Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun lookup(value: String, action: String) = tool.run(request(value.toByteArray(), action)).output.toString(Charsets.UTF_8)

    @Test
    fun extensionAndMediaTypeLookupUseBundledAssociations() {
        assertTrue(lookup("REPORT.PDF", MediaTypeTool.EXTENSION).contains("Media type: application/pdf"))
        assertTrue(lookup("jpg", MediaTypeTool.EXTENSION).contains("Media type: image/jpeg"))
        val jpeg = lookup("IMAGE/JPEG; charset=UTF-8", MediaTypeTool.TYPE)
        assertTrue(jpeg.contains("Media type: image/jpeg"))
        assertTrue(jpeg.contains("Extension: .jpg"))
        assertTrue(lookup("application/x-javascript", MediaTypeTool.TYPE).contains("javascript"))
        val ambiguous = tool.run(request(".elc".toByteArray(), MediaTypeTool.EXTENSION))
        assertTrue((ambiguous.preview as PreviewModel.KeyValueTable).rows.count { it.first == "Media type" } > 1)
    }

    @Test
    fun detectsContentAndWarnsThatTheResultIsOnlyAGuess() {
        val samples = listOf(
            byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) to "image/png",
            "%PDF-1.7\n".toByteArray() to "application/pdf",
            byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0, 0, 0, 0) to "application/zip"
        )
        for ((bytes, expected) in samples) {
            val result = tool.run(request(bytes))
            assertEquals("Detected media type: $expected", result.output.toString(Charsets.UTF_8))
            assertTrue(result.warnings.single().contains("guess"))
        }
    }

    @Test
    fun unknownInvalidAndCancelledRequestsAreNotSilentlyAccepted() {
        assertFailsWith<IllegalArgumentException> { lookup(".unlikely-unknown-extension", MediaTypeTool.EXTENSION) }
        assertFailsWith<IllegalArgumentException> { lookup("application/not-a-registered-type-123", MediaTypeTool.TYPE) }
        assertTrue(tool.validate(request(ByteArray(0))).isNotEmpty())
        assertTrue(tool.validate(request(byteArrayOf(0xff.toByte()), MediaTypeTool.TYPE)).isNotEmpty())
        assertTrue(tool.validate(request("test".toByteArray(), "invalid")).isNotEmpty())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request("x".toByteArray(), cancellation = cancelled)) }
    }
}
