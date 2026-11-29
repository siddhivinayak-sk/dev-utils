package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException

class GlobTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.glob.name"),
        category = UtilityCategory.INSPECTION,
        summary = Messages.text("utility.glob.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.TextField(OPTION_GLOB, Messages.text("utility.glob.option.glob"), DEFAULT_GLOB, true),
            UtilityOption.Choice(
                OPTION_SEMANTICS,
                Messages.text("utility.glob.option.semantics"),
                SEMANTICS,
                GlobSemantics.UNIX.name
            )
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        autoRunDefault = true
    )

    private data class GlobSettings(val glob: String, val semantics: GlobSemantics)

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        return try {
            GlobTranslator.compile(settings.glob, settings.semantics)
            emptyList()
        } catch (invalid: GlobSyntaxException) {
            listOf(UtilityFinding(OPTION_GLOB, invalid.reason, emptyList(), positionOf(invalid)))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val settings = settingsOf(request.options)
        val regex = GlobTranslator.toRegex(settings.glob, settings.semantics)
        val pattern = GlobTranslator.compile(settings.glob, settings.semantics)
        val text = decode(request.input, request.charset)
        val matched = mutableListOf<String>()
        val unmatched = mutableListOf<String>()
        val output = StringBuilder()
        val width = maxOf(matchedMark().length, unmatchedMark().length)
        for (candidate in candidatesOf(text)) {
            checkCancelled(request.cancellation)
            val isMatch = GlobTranslator.matches(pattern, candidate, settings.semantics)
            if (isMatch) matched += candidate else unmatched += candidate
            val mark = if (isMatch) matchedMark() else unmatchedMark()
            if (output.isNotEmpty()) output.append(LINE_FEED)
            output.append(mark.padEnd(width)).append(' ').append(candidate)
        }
        checkCancelled(request.cancellation)
        val details = linkedMapOf(
            DETAIL_GLOB to settings.glob,
            DETAIL_SEMANTICS to settings.semantics.name,
            DETAIL_REGEX to regex,
            DETAIL_CASE_SENSITIVE to settings.semantics.caseSensitive.toString(),
            DETAIL_CANDIDATES to (matched.size + unmatched.size).toString(),
            DETAIL_MATCHED to matched.size.toString(),
            DETAIL_UNMATCHED to unmatched.size.toString()
        )
        val warnings = if (matched.isEmpty() && unmatched.isEmpty()) {
            listOf(Messages.text("utility.glob.warning.noCandidates"))
        } else {
            emptyList()
        }
        val preview = PreviewModel.GroupedLists(
            linkedMapOf(
                Messages.text("utility.glob.group.matched") to matched.toList(),
                Messages.text("utility.glob.group.unmatched") to unmatched.toList()
            )
        )
        return UtilityResult(encode(output.toString(), request.charset), SyntaxStyle.NONE, details, warnings, preview)
    }

    override fun supportsStreaming(): Boolean = false

    private fun candidatesOf(text: String): List<String> =
        text.split(LINE_FEED).map { it.removeSuffix(CARRIAGE_RETURN) }.filter { it.isNotEmpty() }

    private fun positionOf(invalid: GlobSyntaxException): TextPosition? {
        if (invalid.globIndex < 0) return null
        val end = invalid.globIndex.coerceIn(0, invalid.glob.length)
        var line = 1
        var lineStart = 0
        for (offset in 0 until end) {
            if (invalid.glob[offset] == '\n') {
                line++
                lineStart = offset + 1
            }
        }
        return TextPosition(line, end - lineStart + 1)
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> {
        val findings = mutableListOf<UtilityFinding>()
        val glob = options[OPTION_GLOB]
        if (glob != null && glob.isEmpty()) {
            findings += UtilityFinding(OPTION_GLOB, Messages.text("option.invalid.required"), emptyList(), null)
        }
        val semantics = options[OPTION_SEMANTICS]
        if (semantics != null && semantics !in SEMANTICS) {
            findings += UtilityFinding(OPTION_SEMANTICS, Messages.text("option.invalid.choice"), SEMANTICS, null)
        }
        return findings
    }

    private fun settingsOf(options: Map<String, String>): GlobSettings =
        GlobSettings(
            glob = options[OPTION_GLOB] ?: DEFAULT_GLOB,
            semantics = GlobSemantics.valueOf(options[OPTION_SEMANTICS] ?: GlobSemantics.UNIX.name)
        )

    private fun matchedMark(): String = Messages.text("utility.glob.mark.matched")

    private fun unmatchedMark(): String = Messages.text("utility.glob.mark.unmatched")

    private fun decode(bytes: ByteArray, charset: Charset): String {
        val text = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
        return text.removePrefix(BYTE_ORDER_MARK)
    }

    private fun encode(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ID)
    }

    companion object {
        const val ID = "glob"
        const val OPTION_GLOB = "glob"
        const val OPTION_SEMANTICS = "semantics"
        const val DEFAULT_GLOB = "**/*.txt"
        const val DETAIL_GLOB = "glob"
        const val DETAIL_SEMANTICS = "semantics"
        const val DETAIL_REGEX = "regex"
        const val DETAIL_CASE_SENSITIVE = "caseSensitive"
        const val DETAIL_CANDIDATES = "candidates"
        const val DETAIL_MATCHED = "matched"
        const val DETAIL_UNMATCHED = "unmatched"
        val SEMANTICS: List<String> = GlobSemantics.entries.map { it.name }
        private const val LINE_FEED = "\n"
        private const val CARRIAGE_RETURN = "\r"
        private const val BYTE_ORDER_MARK = "\uFEFF"
    }
}
