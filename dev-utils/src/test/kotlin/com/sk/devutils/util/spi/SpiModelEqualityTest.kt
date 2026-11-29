package com.sk.devutils.util.spi

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SpiModelEqualityTest {

    private fun requestOf(input: String, secondary: String?): UtilityRequest =
        UtilityRequest(
            input = input.toByteArray(),
            secondaryInput = secondary?.toByteArray(),
            options = mapOf("mode" to "encode"),
            charset = Charsets.UTF_8,
            cancellation = CancellationToken.NEVER,
            progress = ProgressSink.IGNORED
        )

    private fun resultOf(output: String, preview: PreviewModel?): UtilityResult =
        UtilityResult(
            output = output.toByteArray(),
            outputSyntax = SyntaxStyle.JSON,
            details = mapOf("length" to output.length.toString()),
            warnings = emptyList(),
            preview = preview
        )

    @Test
    fun `requests with equal byte content are equal and share a hash code`() {
        val first = requestOf("payload", "other")
        val second = requestOf("payload", "other")
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertEquals(requestOf("payload", null), requestOf("payload", null))
        assertEquals(first, first)
    }

    @Test
    fun `requests differing in any field are not equal`() {
        val base = requestOf("payload", "other")
        assertNotEquals(base, requestOf("changed", "other"))
        assertNotEquals(base, requestOf("payload", null))
        assertNotEquals(base, base.copy(options = emptyMap()))
        assertNotEquals(base, base.copy(charset = Charsets.ISO_8859_1))
        assertNotEquals(base, base.copy(progress = ProgressSink { }))
        assertNotEquals<Any>(base, "payload")
    }

    @Test
    fun `results compare output bytes by content including image previews`() {
        val image = PreviewModel.Image(byteArrayOf(1, 2, 3), 4, 5, "png")
        val first = resultOf("{}", image)
        val second = resultOf("{}", image.copy(pngBytes = byteArrayOf(1, 2, 3)))
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertEquals(first, first)
        assertEquals(resultOf("{}", null).hashCode(), resultOf("{}", null).hashCode())
        assertNotEquals(first, resultOf("[]", image))
        assertNotEquals(first, resultOf("{}", null))
        assertNotEquals(first, first.copy(outputSyntax = SyntaxStyle.YAML))
        assertNotEquals(first, first.copy(warnings = listOf("lossy")))
        assertNotEquals(first, first.copy(outputKind = OutputKind.BINARY))
        assertNotEquals(first, first.copy(fileExtension = "png"))
        assertNotEquals(first, first.copy(mediaType = "image/png"))
        val binary = first.copy(outputKind = OutputKind.BINARY, fileExtension = "png", mediaType = "image/png")
        assertEquals(binary, binary.copy(output = "{}".toByteArray()))
        assertEquals(binary.hashCode(), binary.copy(output = "{}".toByteArray()).hashCode())
        assertEquals(OutputKind.TEXT, first.outputKind)
        assertNotEquals<Any>(first, "{}")
    }

    @Test
    fun `image previews differ when any field differs`() {
        val image = PreviewModel.Image(byteArrayOf(9), 1, 1, "png")
        assertEquals(image, image)
        assertNotEquals(image, image.copy(pngBytes = byteArrayOf(8)))
        assertNotEquals(image, image.copy(width = 2))
        assertNotEquals(image, image.copy(height = 2))
        assertNotEquals(image, image.copy(format = "gif"))
        assertNotEquals<PreviewModel>(image, PreviewModel.HtmlDocument("<p/>"))
    }

    @Test
    fun `option variants expose their key and label through the sealed interface`() {
        val options: List<UtilityOption> = listOf(
            UtilityOption.Choice("variant", "Variant", listOf("standard", "url"), "standard"),
            UtilityOption.Toggle("padding", "Padding", true),
            UtilityOption.IntRange("indent", "Indent", 0, 8, 2),
            UtilityOption.TextField("name", "Name", "", true),
            UtilityOption.Charset("charset", "Charset", "UTF-8"),
            UtilityOption.MultiChoice("algorithms", "Algorithms", listOf("MD5", "SHA-256"), listOf("SHA-256"))
        )
        assertEquals(listOf("variant", "padding", "indent", "name", "charset", "algorithms"), options.map { it.key })
        assertTrue(options.all { it.visibleWhen == null })
        assertTrue(options.all { it.label.isNotEmpty() })
    }
}
