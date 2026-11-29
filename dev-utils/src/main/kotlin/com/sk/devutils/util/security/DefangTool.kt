package com.sk.devutils.util.security

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.ReverseRule
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult

class DefangTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = message("name"),
        category = UtilityCategory.SECURITY,
        summary = message("summary"),
        inputKind = InputKind.TEXT,
        options = listOf(UtilityOption.Choice(MODE, message("option.$MODE"), MODE_VALUES, DefangMode.DEFANG.name)),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = true,
        autoRunDefault = true,
        reverse = ReverseRule(MODE, mapOf(DefangMode.DEFANG.name to DefangMode.REFANG.name, DefangMode.REFANG.name to DefangMode.DEFANG.name))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> = optionFindings(request.options)

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val mode = modeOf(request.options)
        val outcome = DefangCodec.transform(String(request.input, request.charset), mode, request.cancellation)
        request.progress.report(COMPLETE)
        val types = typesFor(mode)
        val details = linkedMapOf(
            DETAIL_MODE to mode.name,
            DETAIL_FOUND to outcome.found.toString(),
            DETAIL_CHANGED to outcome.changed.toString()
        )
        types.forEach { details[DETAIL_CHANGED_PREFIX + it.name] = countOf(outcome, it).toString() }
        val preview = PreviewModel.KeyValueTable(types.map { message("type.${it.name}") to countOf(outcome, it).toString() })
        return UtilityResult(
            outcome.text.toByteArray(request.charset),
            SyntaxStyle.NONE,
            details,
            warningsOf(mode, outcome),
            preview
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun warningsOf(mode: DefangMode, outcome: DefangOutcome): List<String> = when {
        outcome.changed > 0 -> emptyList()
        mode == DefangMode.REFANG -> listOf(message("warning.noDefanged"))
        outcome.found == 0 -> listOf(message("warning.noIndicators"))
        else -> listOf(message("warning.alreadyDefanged", outcome.found.toString()))
    }

    private fun countOf(outcome: DefangOutcome, type: DefangIndicatorType): Int = outcome.changedByType[type] ?: 0

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> {
        val value = options[MODE] ?: return emptyList()
        return if (value.trim() in MODE_VALUES) {
            emptyList()
        } else {
            listOf(UtilityFinding(MODE, Messages.text("option.invalid.choice"), MODE_VALUES, null))
        }
    }

    private fun modeOf(options: Map<String, String>): DefangMode =
        DefangMode.entries.firstOrNull { it.name == options[MODE]?.trim() } ?: DefangMode.DEFANG

    companion object {
        const val ID = "defang"
        const val MODE = "mode"
        const val DETAIL_MODE = "mode"
        const val DETAIL_FOUND = "indicatorsFound"
        const val DETAIL_CHANGED = "indicatorsChanged"
        const val DETAIL_CHANGED_PREFIX = "changed."
        val MODE_VALUES: List<String> = DefangMode.entries.map { it.name }
        private const val KEY_PREFIX = "utility.$ID"
        private const val COMPLETE = 100

        fun typesFor(mode: DefangMode): List<DefangIndicatorType> =
            if (mode == DefangMode.DEFANG) {
                DefangIndicatorType.entries.filter { it != DefangIndicatorType.OTHER }
            } else {
                DefangIndicatorType.entries
            }

        private fun message(suffix: String, vararg args: Any): String = Messages.text("$KEY_PREFIX.$suffix", *args)
    }
}
