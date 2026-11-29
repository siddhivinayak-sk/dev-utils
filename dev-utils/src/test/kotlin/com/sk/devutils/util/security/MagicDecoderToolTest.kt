package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MagicDecoderToolTest {
    private val tool = MagicDecoderTool()

    private fun request(text: String, options: Map<String, String> = emptyMap()): UtilityRequest =
        UtilityRequest(text.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun outputOf(text: String, options: Map<String, String> = emptyMap()): String =
        tool.run(request(text, options)).output.toString(Charsets.UTF_8)

    @Test
    fun descriptorDeclaresSecurityToolWithOptions() {
        val descriptor = tool.descriptor
        assertEquals("magic-decoder", descriptor.id)
        assertEquals(UtilityCategory.SECURITY, descriptor.category)
        assertTrue(descriptor.isSecurityTool)
        assertEquals(InputKind.TEXT, descriptor.inputKind)
        assertEquals(listOf("candidate", "peel", "maxLayers"), descriptor.options.map { it.key })
        assertTrue(!descriptor.displayName.startsWith("utility."))
        assertEquals(false, tool.supportsStreaming())
    }

    @Test
    fun detectsEachSupportedSchemeAsTheTopCandidate() {
        val cases = mapOf(
            "SGVsbG8gV29ybGQ=" to MagicDecoderScheme.BASE64,
            "PDw_Pz4-" to MagicDecoderScheme.BASE64URL,
            "JBSWY3DPEBLW64TMMQ======" to MagicDecoderScheme.BASE32,
            "48656c6c6f20576f726c64" to MagicDecoderScheme.HEX,
            "Hello%20World%21" to MagicDecoderScheme.URL_PERCENT,
            "&lt;b&gt;bold&lt;/b&gt;" to MagicDecoderScheme.HTML_ENTITY,
            "\\u0048\\u0069 there" to MagicDecoderScheme.UNICODE_ESCAPE
        )
        for ((input, scheme) in cases) {
            val candidates = MagicDecoderDetector.detect(input)
            assertEquals(scheme, candidates.first().scheme, input)
            assertTrue(candidates.all { it.confidence in MagicDecoderDetector.MIN_CONFIDENCE..100 }, input)
            assertEquals(candidates.sortedByDescending { it.confidence }.map { it.confidence }, candidates.map { it.confidence })
        }
    }

    @Test
    fun autoAppliesTheBestCandidateAndReportsDetails() {
        val result = tool.run(request("48656c6c6f20576f726c64"))
        assertEquals("Hello World", result.output.toString(Charsets.UTF_8))
        assertEquals("HEX", result.details[MagicDecoderTool.DETAIL_BEST_CANDIDATE])
        assertEquals("90", result.details[MagicDecoderTool.DETAIL_CONFIDENCE])
        assertEquals("1", result.details[MagicDecoderTool.DETAIL_LAYERS])
        assertEquals("TEXT", result.details[MagicDecoderTool.DETAIL_OUTPUT_KIND])
        val preview = result.preview as PreviewModel.GroupedLists
        assertTrue(preview.groups.values.first().first().contains("Hello World"))
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun selectedCandidateIsAppliedEvenWhenRankedLower() {
        val result = tool.run(request("48656c6c6f20576f726c64", mapOf(MagicDecoderTool.CANDIDATE to "BASE64")))
        assertEquals("BASE64", result.details[MagicDecoderTool.DETAIL_APPLIED])
        assertEquals("BINARY", result.details[MagicDecoderTool.DETAIL_OUTPUT_KIND])
        assertTrue(result.details.getValue(MagicDecoderTool.DETAIL_HEX_PREVIEW).isNotEmpty())
    }

    @Test
    fun resultKindFollowsTheFinalLayerAndMatchesTheOutputKindDetail() {
        val text = tool.run(request("48656c6c6f20576f726c64"))
        assertEquals(OutputKind.TEXT, text.outputKind)
        assertNull(text.fileExtension)
        assertNull(text.mediaType)
        val bytes = tool.run(request("ABCD2345"))
        assertEquals(OutputKind.BINARY, bytes.outputKind)
        assertEquals("bin" to "application/octet-stream", bytes.fileExtension to bytes.mediaType)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D)
        val image = tool.run(request(Base64.getEncoder().encodeToString(png), mapOf(MagicDecoderTool.CANDIDATE to "BASE64")))
        assertEquals(OutputKind.BINARY, image.outputKind)
        assertEquals("png" to "image/png", image.fileExtension to image.mediaType)
        assertContentEquals(png, image.output)
        val control = tool.run(request("12345678", mapOf(MagicDecoderTool.CANDIDATE to "HEX")))
        assertContentEquals(byteArrayOf(0x12, 0x34, 0x56, 0x78), control.output)
        assertEquals(OutputKind.BINARY, control.outputKind)
        assertEquals("BINARY", control.details[MagicDecoderTool.DETAIL_OUTPUT_KIND])
        assertNull(control.details[MagicDecoderTool.DETAIL_HEX_PREVIEW])
        val plain = tool.run(request("hello world"))
        assertEquals(OutputKind.TEXT, plain.outputKind)
        for (result in listOf(text, bytes, image, control, plain)) {
            assertEquals(result.outputKind.name, result.details[MagicDecoderTool.DETAIL_OUTPUT_KIND])
        }
    }

    @Test
    fun singleLayerOffersRerunAndPeelDecodesNestedLayers() {
        val nested = "U0dWc2JHOGdWMjl5YkdRPQ=="
        val single = tool.run(request(nested))
        assertEquals("SGVsbG8gV29ybGQ=", single.output.toString(Charsets.UTF_8))
        assertEquals("BASE64", single.details[MagicDecoderTool.DETAIL_NEXT_CANDIDATE])
        assertEquals(1, single.warnings.size)
        val peeled = tool.run(request(nested, mapOf(MagicDecoderTool.PEEL to "true")))
        assertEquals("Hello World", peeled.output.toString(Charsets.UTF_8))
        assertEquals("BASE64 > BASE64", peeled.details[MagicDecoderTool.DETAIL_APPLIED])
        assertEquals(MagicDecoderStop.NO_CANDIDATE.name, peeled.details[MagicDecoderTool.DETAIL_STOP_REASON])
        assertNull(peeled.details[MagicDecoderTool.DETAIL_NEXT_CANDIDATE])
        val limited = tool.run(request(nested, mapOf(MagicDecoderTool.PEEL to "true", MagicDecoderTool.MAX_LAYERS to "1")))
        assertEquals(MagicDecoderStop.LIMIT.name, limited.details[MagicDecoderTool.DETAIL_STOP_REASON])
        assertEquals("SGVsbG8gV29ybGQ=", limited.output.toString(Charsets.UTF_8))
    }

    @Test
    fun peelingMixesSchemesAcrossLayers() {
        val layered = "JTNDYiUzRWhpJTNDJTJGYiUzRQ=="
        val result = tool.run(request(layered, mapOf(MagicDecoderTool.PEEL to "true")))
        assertEquals("<b>hi</b>", result.output.toString(Charsets.UTF_8))
        assertEquals("BASE64 > URL_PERCENT", result.details[MagicDecoderTool.DETAIL_APPLIED])
    }

    @Test
    fun plainTextIsReportedAndLeftUnchanged() {
        for (input in listOf("hello world", "password", "test", "Just a normal sentence, nothing to see.")) {
            val result = tool.run(request(input))
            assertContentEquals(input.toByteArray(Charsets.UTF_8), result.output, input)
            assertEquals(MagicDecoderTool.PLAIN_TEXT, result.details[MagicDecoderTool.DETAIL_BEST_CANDIDATE], input)
            assertEquals(1, result.warnings.size)
            assertTrue(result.warnings.single().contains("plain text"))
        }
    }

    @Test
    fun detectionIsDeterministic() {
        val input = "SGVsbG8gV29ybGQ="
        assertEquals(MagicDecoderDetector.detect(input), MagicDecoderDetector.detect(input))
        assertEquals(outputOf(input), outputOf(input))
    }

    @Test
    fun undecodableSelectionAndInvalidOptionsFail() {
        val error = assertFailsWith<MagicDecoderSchemeException> {
            tool.run(request("hello world", mapOf(MagicDecoderTool.CANDIDATE to "HEX")))
        }
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(error))
        val options = mapOf(
            MagicDecoderTool.CANDIDATE to "ROT13",
            MagicDecoderTool.PEEL to "maybe",
            MagicDecoderTool.MAX_LAYERS to "99"
        )
        assertEquals(listOf("candidate", "peel", "maxLayers"), tool.validate(request("x", options)).map { it.optionKey })
        assertTrue(tool.validate(request("x")).isEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(request("x", options)) }
    }
}
