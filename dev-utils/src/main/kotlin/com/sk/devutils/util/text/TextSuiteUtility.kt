package com.sk.devutils.util.text

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult

data class TextActionInfo(
    val id: String,
    val name: String,
    val group: String,
    val description: String,
    val shortcut: String?,
    val keywords: List<String>,
    val parameters: List<TextActionParameter>,
    val removesContent: Boolean
)

class TextSuiteUtility(
    private val catalog: TextActionCatalog = defaultCatalog(),
    private val runner: TextActionRunner = TextActionRunner()
) : Utility {

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.text-suite.name"),
        category = UtilityCategory.TEXT,
        summary = Messages.text("utility.text-suite.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(
                OPTION_ACTION, label(OPTION_ACTION), catalog.actionIds().map { it.value }, DEFAULT_ACTION, rawLabels = true
            ),
            UtilityOption.TextField(OPTION_PARAMS, label(OPTION_PARAMS), "", false, rows = 3),
            UtilityOption.TextField(OPTION_SELECTION_START, label(OPTION_SELECTION_START), "", false),
            UtilityOption.TextField(OPTION_SELECTION_END, label(OPTION_SELECTION_END), "", false),
            UtilityOption.Toggle(OPTION_CONFIRM_LARGE, label(OPTION_CONFIRM_LARGE), false),
            UtilityOption.Toggle(OPTION_CONFIRM_WHOLE, label(OPTION_CONFIRM_WHOLE), false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        inputCaptions = InputCaptions.forUtility(ID),
        listed = true
    )

    fun catalog(): TextActionCatalog = catalog

    fun listActions(query: String = "", group: String? = null): List<TextActionInfo> =
        catalog.search(query)
            .filter { group == null || it.group.name.equals(group, true) || it.group.displayName.equals(group, true) }
            .map(::infoOf)

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val options = request.options
        val findings = ArrayList<UtilityFinding>()
        val action = catalog.find(options[OPTION_ACTION].orEmpty())
        if (action == null) {
            findings += UtilityFinding(
                OPTION_ACTION, Messages.text("option.invalid.choice"), catalog.actionIds().map { it.value }, null
            )
        }
        val params = parseParams(options[OPTION_PARAMS].orEmpty())
        if (params == null) {
            findings += UtilityFinding(OPTION_PARAMS, Messages.text("utility.text-suite.reason.badParams"), emptyList(), null)
        } else if (action is ParameterizedTextAction) {
            try {
                TextParameters.resolve(action.parameters, params)
            } catch (failure: TextActionInputException) {
                findings += UtilityFinding(OPTION_PARAMS, failure.message.orEmpty(), emptyList(), null)
            }
        }
        for (key in listOf(OPTION_SELECTION_START, OPTION_SELECTION_END)) {
            val raw = options[key].orEmpty().trim()
            if (raw.isNotEmpty() && (raw.toIntOrNull() ?: -1) < 0) {
                findings += UtilityFinding(key, Messages.text("utility.text-suite.reason.badSelection"), emptyList(), null)
            }
        }
        return findings
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val options = request.options
        val action = catalog.find(options.getValue(OPTION_ACTION))!!
        val params = parseParams(options[OPTION_PARAMS].orEmpty())!!
        val input = String(request.input, request.charset)
        val selection = selectionOf(options)
        if (runner.requiresWholeTextConfirmation(action, input, selection) && options[OPTION_CONFIRM_WHOLE] != "true") {
            throw IllegalStateException(Messages.text("utility.text-suite.reason.wholeTextConfirmation", action.name))
        }
        val outcome = runner.run(
            action, input, selection, params, options[OPTION_CONFIRM_LARGE] == "true", request.cancellation
        )
        return when (outcome) {
            is TextRunOutcome.Completed -> UtilityResult(
                outcome.output.toByteArray(request.charset),
                SyntaxStyle.NONE,
                linkedMapOf(
                    DETAIL_ACTION to action.id.value,
                    DETAIL_SCOPE to outcome.scope.name,
                    DETAIL_CHANGED_LINES to outcome.result.changedLines.toString(),
                    DETAIL_CHANGED_CHARS to outcome.result.changedChars.toString(),
                    DETAIL_LINE_ENDING to outcome.lineEnding.name
                ),
                emptyList(),
                null
            )
            is TextRunOutcome.SizeConfirmationRequired ->
                throw IllegalStateException(
                    Messages.text("utility.text-suite.reason.sizeConfirmation", outcome.inputBytes, outcome.limitBytes)
                )
            is TextRunOutcome.InvalidRegex ->
                throw IllegalArgumentException("${outcome.message} (index ${outcome.index})")
            is TextRunOutcome.InvalidInput ->
                throw IllegalArgumentException(
                    outcome.message + (outcome.position?.let { " (position $it)" } ?: "")
                )
            is TextRunOutcome.TimedOut ->
                throw IllegalStateException(Messages.text("utility.text-suite.reason.timeout", outcome.timeoutMillis))
            TextRunOutcome.Cancelled -> throw java.util.concurrent.CancellationException("The text action was cancelled")
        }
    }

    override fun supportsStreaming(): Boolean = false

    private fun selectionOf(options: Map<String, String>): IntRange? {
        val start = options[OPTION_SELECTION_START].orEmpty().trim().toIntOrNull() ?: return null
        val end = options[OPTION_SELECTION_END].orEmpty().trim().toIntOrNull() ?: return null
        return if (end > start) start..<end else null
    }

    private fun infoOf(action: TextAction): TextActionInfo =
        TextActionInfo(
            action.id.value,
            action.name,
            action.group.displayName,
            action.description,
            action.shortcut,
            action.keywords,
            (action as? ParameterizedTextAction)?.parameters.orEmpty(),
            action.removesContent
        )

    private fun label(key: String): String = Messages.text("utility.text-suite.option.$key")

    companion object {
        const val ID = "text-suite"
        const val OPTION_ACTION = "action"
        const val OPTION_PARAMS = "params"
        const val OPTION_SELECTION_START = "selectionStart"
        const val OPTION_SELECTION_END = "selectionEnd"
        const val OPTION_CONFIRM_LARGE = "confirmLarge"
        const val OPTION_CONFIRM_WHOLE = "confirmWholeText"
        const val DETAIL_ACTION = "action"
        const val DETAIL_SCOPE = "scope"
        const val DETAIL_CHANGED_LINES = "changedLines"
        const val DETAIL_CHANGED_CHARS = "changedChars"
        const val DETAIL_LINE_ENDING = "lineEnding"
        const val DEFAULT_ACTION = "case.upper"

        fun defaultCatalog(): TextActionCatalog =
            TextActionCatalog(TextTransformActions.all + TextSearchActions.all)

        fun parseParams(raw: String): Map<String, String>? {
            val out = LinkedHashMap<String, String>()
            for (line in raw.split('\n')) {
                val clean = line.trimEnd('\r')
                if (clean.isBlank()) continue
                val split = clean.indexOf('=')
                if (split <= 0) return null
                out[clean.substring(0, split).trim()] = clean.substring(split + 1)
            }
            return out
        }

        fun formatParams(params: Map<String, String>): String =
            params.entries.joinToString("\n") { "${it.key}=${it.value}" }
    }
}
