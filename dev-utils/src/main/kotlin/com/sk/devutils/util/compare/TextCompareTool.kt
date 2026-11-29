package com.sk.devutils.util.compare

import com.sk.cryptoutils.crypto.spi.CancellationToken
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
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

class TextCompareTool : Utility {

    enum class View { SIDE_BY_SIDE, INLINE }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.text-compare.name"),
        category = UtilityCategory.COMPARISON,
        summary = Messages.text("utility.text-compare.summary"),
        inputKind = InputKind.DUAL_TEXT,
        options = listOf(
            UtilityOption.Choice(OPTION_VIEW, label(OPTION_VIEW), View.entries.map { it.name }, View.SIDE_BY_SIDE.name),
            UtilityOption.Choice(
                OPTION_GRANULARITY,
                label(OPTION_GRANULARITY),
                DiffGranularity.entries.map { it.name },
                DiffGranularity.LINE.name
            ),
            UtilityOption.Toggle(OPTION_IGNORE_WHITESPACE, label(OPTION_IGNORE_WHITESPACE), false),
            UtilityOption.Toggle(OPTION_IGNORE_CASE, label(OPTION_IGNORE_CASE), false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        autoRunDefault = true,
        inputCaptions = InputCaptions.forUtility(ID)
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        if (request.secondaryInput == null) return listOf(UtilityFinding(null, missingRightReason(), emptyList(), null))
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val rightBytes = requireNotNull(request.secondaryInput) { missingRightReason() }
        val left = decode(request.input, request.charset)
        val right = decode(rightBytes, request.charset)
        val options = diffOptionsOf(request.options)
        val report = DiffEngine.compare(left, right, options, request.cancellation)
        val output = inlineText(report, request.cancellation)
        DiffEngine.checkCancelled(request.cancellation)
        return UtilityResult(
            output.toByteArray(request.charset),
            SyntaxStyle.NONE,
            detailsOf(report, viewOf(request.options), options),
            emptyList(),
            report.toPreviewModel()
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun inlineText(report: DiffReport, cancellation: CancellationToken): String {
        val builder = StringBuilder()
        report.inlineView().rows.forEachIndexed { index, row ->
            if (index and POLL_MASK == 0) DiffEngine.checkCancelled(cancellation)
            if (index > 0) builder.append(LINE_FEED)
            builder.append(markerOf(row)).append(MARKER_GAP).append(row.text)
        }
        return builder.toString()
    }

    private fun markerOf(row: InlineRow): String = when {
        row.leftNumber != null && row.rightNumber == null -> REMOVED_MARKER
        row.leftNumber == null && row.rightNumber != null -> ADDED_MARKER
        else -> EQUAL_MARKER
    }

    private fun detailsOf(report: DiffReport, view: View, options: DiffOptions): Map<String, String> = linkedMapOf(
        DETAIL_ADDED to report.added.toString(),
        DETAIL_REMOVED to report.removed.toString(),
        DETAIL_CHANGED to report.changed.toString(),
        DETAIL_DIFFERENCES to report.hunks.size.toString(),
        DETAIL_IDENTICAL to report.identical.toString(),
        DETAIL_LEFT_LINES to report.leftLineCount.toString(),
        DETAIL_RIGHT_LINES to report.rightLineCount.toString(),
        DETAIL_VIEW to view.name,
        DETAIL_GRANULARITY to options.granularity.name,
        DETAIL_IGNORE_WHITESPACE to options.ignoreWhitespace.toString(),
        DETAIL_IGNORE_CASE to options.ignoreCase.toString()
    )

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option -> options[option.key]?.let { checkOption(option, it) } }

    private fun checkOption(option: UtilityOption, value: String): UtilityFinding? = when (option) {
        is UtilityOption.Choice ->
            if (value in option.values) null else UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
        is UtilityOption.Toggle ->
            if (value in TOGGLE_VALUES) null else UtilityFinding(option.key, Messages.text("option.invalid.toggle"), TOGGLE_VALUES, null)
        else -> null
    }

    private fun decode(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()

    private fun missingRightReason(): String = Messages.text("utility.text-compare.reason.rightMissing")

    private fun label(key: String): String = Messages.text("utility.text-compare.option.$key")

    companion object {
        const val ID = "text-compare"
        const val OPTION_VIEW = "view"
        const val OPTION_GRANULARITY = "granularity"
        const val OPTION_IGNORE_WHITESPACE = "ignoreWhitespace"
        const val OPTION_IGNORE_CASE = "ignoreCase"
        const val DETAIL_ADDED = "added"
        const val DETAIL_REMOVED = "removed"
        const val DETAIL_CHANGED = "changed"
        const val DETAIL_DIFFERENCES = "differences"
        const val DETAIL_IDENTICAL = "identical"
        const val DETAIL_LEFT_LINES = "leftLines"
        const val DETAIL_RIGHT_LINES = "rightLines"
        const val DETAIL_VIEW = "view"
        const val DETAIL_GRANULARITY = "granularity"
        const val DETAIL_IGNORE_WHITESPACE = "ignoreWhitespace"
        const val DETAIL_IGNORE_CASE = "ignoreCase"
        const val REMOVED_MARKER = "-"
        const val ADDED_MARKER = "+"
        const val EQUAL_MARKER = " "
        private const val MARKER_GAP = " "
        private const val LINE_FEED = "\n"
        private const val POLL_MASK = 1023
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private val TOGGLE_VALUES = listOf(TRUE_VALUE, FALSE_VALUE)

        fun diffOptionsOf(options: Map<String, String>): DiffOptions = DiffOptions(
            ignoreWhitespace = options[OPTION_IGNORE_WHITESPACE] == TRUE_VALUE,
            ignoreCase = options[OPTION_IGNORE_CASE] == TRUE_VALUE,
            granularity = DiffGranularity.entries.firstOrNull { it.name == options[OPTION_GRANULARITY] }
                ?: DiffGranularity.LINE
        )

        fun viewOf(options: Map<String, String>): View =
            View.entries.firstOrNull { it.name == options[OPTION_VIEW] } ?: View.SIDE_BY_SIDE
    }
}
