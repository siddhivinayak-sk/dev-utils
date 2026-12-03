package com.sk.devutils.util.text

import com.sk.cryptoutils.crypto.spi.CancellationToken

sealed interface TextSuiteRun {
    data class WholeTextConfirmationRequired(val action: TextAction) : TextSuiteRun

    data class Outcome(val outcome: TextRunOutcome) : TextSuiteRun
}

class TextSuiteSession(
    val catalog: TextActionCatalog,
    val runner: TextActionRunner = TextActionRunner(),
    private val recents: TextActionRecentStore? = null,
    val history: TextUndoHistory = TextUndoHistory()
) {

    var confirmWholeText: Boolean = true

    fun scopeOf(input: CharSequence, selection: IntRange?): TextScope = runner.scopeOf(input, selection)

    fun run(
        action: TextAction,
        input: String,
        selection: IntRange?,
        params: Map<String, String>,
        sizeConfirmed: Boolean = false,
        wholeTextConfirmed: Boolean = false,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): TextSuiteRun {
        if (confirmWholeText && !wholeTextConfirmed && runner.requiresWholeTextConfirmation(action, input, selection)) {
            return TextSuiteRun.WholeTextConfirmationRequired(action)
        }
        val outcome = runner.run(action, input, selection, params, sizeConfirmed, cancellation)
        return TextSuiteRun.Outcome(outcome)
    }

    fun recordUse(action: TextAction) {
        recents?.record(action.id)
    }

    fun replace(current: String, output: String): String {
        if (current != output) history.record(current)
        return output
    }

    fun undo(): String? = history.undo()
}
