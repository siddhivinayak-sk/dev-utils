package com.sk.devutils.util.convert

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.concurrent.CancellationException

class ColorTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID, displayName = text("name"), category = UtilityCategory.CONVERSION,
        summary = text("summary"), inputKind = InputKind.TEXT, options = emptyList(),
        syntaxStyle = SyntaxStyle.NONE, isSecurityTool = false,
        keywords = listOf("color", "colour", "picker", "hex", "rgb", "hsl", "alpha"),
        examples = listOf(UtilityExample("color", "utility.color.example.color.title", "#33669980", null, emptyMap()))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> =
        if (request.input.size <= 1024 && ColorCodec.parse(String(request.input, request.charset)) != null) emptyList()
        else listOf(UtilityFinding(null, text("error.input"), emptyList(), null))

    override fun run(request: UtilityRequest): UtilityResult {
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val formats = ColorCodec.formats(requireNotNull(ColorCodec.parse(String(request.input, request.charset))))
        return UtilityResult(
            formats.entries.joinToString("\n") { (name, value) -> "$name: $value" }.toByteArray(request.charset),
            SyntaxStyle.NONE, formats, emptyList(), PreviewModel.KeyValueTable(formats.toList())
        )
    }

    override fun supportsStreaming(): Boolean = false

    companion object {
        const val ID = "color"
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
