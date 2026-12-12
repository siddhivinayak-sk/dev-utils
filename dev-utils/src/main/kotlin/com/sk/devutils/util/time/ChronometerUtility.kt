package com.sk.devutils.util.time

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.concurrent.CancellationException

class ChronometerUtility : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID, displayName = text("name"), category = UtilityCategory.CONVERSION,
        summary = text("summary"), inputKind = InputKind.TEXT, options = emptyList(),
        syntaxStyle = SyntaxStyle.NONE, isSecurityTool = false,
        keywords = listOf("stopwatch", "timer", "lap", "elapsed"),
        examples = listOf(UtilityExample("duration", "utility.chronometer.example.duration.title", "123456", null, emptyMap()))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val raw = String(request.input, request.charset).trim()
        if (raw.length > 19 || raw.isEmpty() || raw.any { it !in '0'..'9' } || raw.toLongOrNull() == null) {
            return listOf(UtilityFinding(null, text("error.duration"), emptyList(), null))
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val millis = String(request.input, request.charset).trim().toLong()
        return UtilityResult(
            Chronometer.formatMillis(millis).toByteArray(request.charset),
            SyntaxStyle.NONE,
            mapOf("milliseconds" to millis.toString()),
            emptyList(),
            null
        )
    }

    override fun supportsStreaming(): Boolean = false

    companion object {
        const val ID = "chronometer"
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
