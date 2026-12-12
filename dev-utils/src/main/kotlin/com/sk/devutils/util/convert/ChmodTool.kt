package com.sk.devutils.util.convert

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Locale
import java.util.concurrent.CancellationException

class ChmodTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.CONVERSION,
        summary = text("summary"),
        inputKind = InputKind.NONE,
        options = listOf(
            UtilityOption.Choice(SOURCE, text("option.source"), listOf(TEXT, CHECKBOXES), TEXT, rawLabels = true),
            UtilityOption.TextField(MODE, text("option.mode"), "0755", true, visibleWhen = OptionCondition.Equals(SOURCE, TEXT))
        ) + bits.map { bit ->
            UtilityOption.Toggle(bit.key, text("option.${bit.key}"), bit.mask and DEFAULT_MODE != 0,
                OptionCondition.Equals(SOURCE, CHECKBOXES))
        },
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        keywords = listOf("chmod", "permissions", "octal", "unix", "mode", "setuid", "sticky"),
        examples = listOf(
            UtilityExample("mode", "utility.chmod.example.mode.title", "", null, mapOf(MODE to "0755")),
            UtilityExample("special", "utility.chmod.example.special.title", "", null, mapOf(MODE to "rwsr-xr-x"))
        )
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val source = request.options[SOURCE] ?: TEXT
        if (source !in listOf(TEXT, CHECKBOXES)) {
            return listOf(UtilityFinding(SOURCE, Messages.text("option.invalid.choice"), listOf(TEXT, CHECKBOXES), null))
        }
        if (source == TEXT && parseMode(request.options[MODE] ?: "0755") == null) {
            return listOf(UtilityFinding(MODE, text("error.mode"), emptyList(), null))
        }
        if (source == CHECKBOXES) {
            for (bit in bits) {
                val value = request.options[bit.key] ?: continue
                if (value != "true" && value != "false") {
                    return listOf(UtilityFinding(bit.key, Messages.text("option.invalid.toggle"), listOf("true", "false"), null))
                }
            }
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val mode = if ((request.options[SOURCE] ?: TEXT) == TEXT) {
            requireNotNull(parseMode(request.options[MODE] ?: "0755"))
        } else {
            bits.fold(0) { result, bit ->
                val enabled = request.options[bit.key]?.toBooleanStrictOrNull() ?: (bit.mask and DEFAULT_MODE != 0)
                if (enabled) result or bit.mask else result
            }
        }
        val octal = String.format(Locale.ROOT, "%04o", mode)
        val symbolic = symbolic(mode)
        val rows = listOf(text("row.octal") to octal, text("row.symbolic") to symbolic)
        return UtilityResult(rows.joinToString("\n") { (label, value) -> "$label: $value" }.toByteArray(request.charset),
            SyntaxStyle.NONE, mapOf("octal" to octal, "symbolic" to symbolic), emptyList(), PreviewModel.KeyValueTable(rows))
    }

    override fun supportsStreaming(): Boolean = false

    private fun parseMode(raw: String): Int? {
        val value = raw.trim()
        if (OCTAL.matches(value)) return value.toInt(8)
        val permissions = if (value.length == 10 && value[0] in "-bcdlps") value.substring(1) else value
        if (!PERMISSIONS.matches(permissions)) return null
        var result = 0
        for (index in 0..8) {
            val char = permissions[index]
            if (char == 'r' || char == 'w' || char == 'x' || char == 's' || char == 't') {
                result = result or (1 shl (8 - index))
            }
        }
        if (permissions[2] == 's' || permissions[2] == 'S') result = result or 0x800
        if (permissions[5] == 's' || permissions[5] == 'S') result = result or 0x400
        if (permissions[8] == 't' || permissions[8] == 'T') result = result or 0x200
        return result
    }

    private fun symbolic(mode: Int): String {
        val result = CharArray(9) { index ->
            if (mode and (1 shl (8 - index)) == 0) '-' else "rwx"[index % 3]
        }
        for ((index, mask, lower, upper) in listOf(
            Special(2, 0x800, 's', 'S'), Special(5, 0x400, 's', 'S'), Special(8, 0x200, 't', 'T')
        )) {
            if (mode and mask != 0) result[index] = if (result[index] == 'x') lower else upper
        }
        return String(result)
    }

    private data class Bit(val key: String, val mask: Int)
    private data class Special(val index: Int, val mask: Int, val lower: Char, val upper: Char)

    companion object {
        const val ID = "chmod"
        const val SOURCE = "source"
        const val MODE = "mode"
        const val TEXT = "Text"
        const val CHECKBOXES = "Checkboxes"
        private const val DEFAULT_MODE = 0x1ed
        private val OCTAL = Regex("[0-7]{3,4}")
        private val PERMISSIONS = Regex("[r-][w-][xsS-][r-][w-][xsS-][r-][w-][xtT-]")
        private val bits = listOf(
            Bit("ownerRead", 0x100), Bit("ownerWrite", 0x80), Bit("ownerExecute", 0x40),
            Bit("groupRead", 0x20), Bit("groupWrite", 0x10), Bit("groupExecute", 0x08),
            Bit("otherRead", 0x04), Bit("otherWrite", 0x02), Bit("otherExecute", 0x01),
            Bit("setuid", 0x800), Bit("setgid", 0x400), Bit("sticky", 0x200)
        )
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
