package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OutputAreaTest {
    @Test
    fun suggestedNameUsesTheInputFileStemOrTheUtilityId() {
        assertEquals("photo.webp", OutputArea.suggestedName("photo.jpeg", "image-convert", "webp"))
        assertEquals("archive.tar.bin", OutputArea.suggestedName("archive.tar.gz", "gzip", "bin"))
        assertEquals(".hidden.bin", OutputArea.suggestedName(".hidden", "gzip", "bin"))
        assertEquals("README.png", OutputArea.suggestedName("README", "base64", ".png"))
        assertEquals("base64-output.png", OutputArea.suggestedName(null, "base64", "png"))
        assertEquals("gzip-output.gz", OutputArea.suggestedName("  ", "gzip", "gz"))
    }

    @Test
    fun extensionFallsBackToBin() {
        assertEquals("png", OutputArea.extensionOf(result(extension = "png")))
        assertEquals("bin", OutputArea.extensionOf(result(extension = null)))
        assertEquals("bin", OutputArea.extensionOf(result(extension = " ")))
    }

    @Test
    fun dimensionsComeFromTheImagePreviewThenFromDetails() {
        val preview = PreviewModel.Image(ByteArray(0), 640, 480, "PNG")
        assertEquals(640 to 480, BinaryOutputPanel.dimensionsOf(result(preview = preview)))
        val comparison = PreviewModel.ImageComparison(
            PreviewModel.ImageSide(preview, 900),
            PreviewModel.ImageSide(PreviewModel.Image(ByteArray(0), 320, 240, "JPG"), 300)
        )
        assertEquals(320 to 240, BinaryOutputPanel.dimensionsOf(result(preview = comparison)))
        val details = mapOf("resultWidth" to "32", "resultHeight" to "16")
        assertEquals(32 to 16, BinaryOutputPanel.dimensionsOf(result(details = details)))
        assertNull(BinaryOutputPanel.dimensionsOf(result()))
    }

    @Test
    fun dataUriCarriesTheMediaType() {
        assertEquals("data:image/png;base64,AQID", BinaryOutputPanel.dataUri(byteArrayOf(1, 2, 3), "image/png"))
        assertEquals("application/octet-stream", BinaryOutputPanel.mediaTypeOf(result()))
    }

    private fun result(
        extension: String? = "bin",
        preview: PreviewModel? = null,
        details: Map<String, String> = emptyMap()
    ) = UtilityResult(byteArrayOf(1, 2, 3), SyntaxStyle.NONE, details, emptyList(), preview, OutputKind.BINARY, extension, null)
}
