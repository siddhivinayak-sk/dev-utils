package com.sk.devutils.ui.error

import com.sk.cryptoutils.crypto.jose.JweIntegrityFailure
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.crypto.CryptoOperationFailure
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityFinding
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.charset.IllegalCharsetNameException
import java.nio.charset.UnsupportedCharsetException
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException
import java.security.SignatureException
import java.text.ParseException
import java.time.format.DateTimeParseException
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.TimeoutException
import java.util.regex.PatternSyntaxException
import javax.crypto.AEADBadTagException

object RemediationCatalog {
    private const val ERROR_KEY_PREFIX = "error."
    private const val UTILITY_KEY_PREFIX = "utility."
    private const val MESSAGE_SUFFIX = ".message"
    private const val REMEDIATION_SUFFIX = ".remediation"
    private const val MAX_CAUSE_DEPTH = 16
    private const val VALUE_SEPARATOR = ", "
    private const val TIMEOUT_NAME_SUFFIX = "TimeoutException"
    private const val MAX_REASON_LENGTH = 400
    private const val STORE_UNAVAILABLE_CAUSE = "resource.store.unavailable"
    const val CONFIGURATION_STORE_ID: String = "configuration-store"

    private data class Classified(
        val kind: FailureKind,
        val cause: String,
        val args: List<String>,
        val position: TextPosition?,
        val messageCause: String = cause
    )

    fun noticeFor(utilityId: String, error: Throwable, finding: UtilityFinding?): ErrorNotice =
        if (finding != null) render(utilityId, classifyFinding(finding)) else render(utilityId, classifyError(error))

    fun noticeFor(utilityId: String, finding: UtilityFinding): ErrorNotice =
        render(utilityId, classifyFinding(finding))

    fun configurationStoreUnavailable(logsDirectory: String): ErrorNotice =
        render(CONFIGURATION_STORE_ID, resource(STORE_UNAVAILABLE_CAUSE).copy(args = listOf(logsDirectory)))

    fun kindOf(error: Throwable): FailureKind = classifyError(error).kind

    fun failureLogLine(utilityId: String, error: Throwable, position: TextPosition?): String {
        val location = position?.let { " line=${it.line} column=${it.column}" } ?: ""
        return "utility=$utilityId error=${error.javaClass.name} kind=${kindOf(error)}$location"
    }

    fun positionAt(text: CharSequence, index: Int): TextPosition {
        val end = index.coerceIn(0, text.length)
        var line = 1
        var lineStart = 0
        for (offset in 0 until end) {
            if (text[offset] == '\n') {
                line++
                lineStart = offset + 1
            }
        }
        return TextPosition(line, end - lineStart + 1)
    }

    private fun render(utilityId: String, classified: Classified): ErrorNotice {
        val positionArgs = classified.position?.let { listOf(it.line.toString(), it.column.toString()) } ?: emptyList()
        val args = (positionArgs + classified.args).toTypedArray()
        val causeKey = ERROR_KEY_PREFIX + classified.cause
        val message = Messages.text(ERROR_KEY_PREFIX + classified.messageCause + MESSAGE_SUFFIX, *args)
        val remediation = Messages.textOrNull(UTILITY_KEY_PREFIX + utilityId + "." + causeKey + REMEDIATION_SUFFIX, *args)
            ?: Messages.text(causeKey + REMEDIATION_SUFFIX, *args)
        return ErrorNotice(message, remediation, classified.position, classified.kind)
    }

    private fun classifyFinding(finding: UtilityFinding): Classified {
        val position = finding.position
        val optionKey = finding.optionKey
        return when {
            position != null ->
                Classified(FailureKind.FORMAT, "format.position", listOf(finding.reason), position)
            optionKey != null && finding.allowedValues.isNotEmpty() -> Classified(
                FailureKind.VALIDATION,
                "validation.choice",
                listOf(optionKey, finding.reason, finding.allowedValues.joinToString(VALUE_SEPARATOR)),
                null
            )
            optionKey != null ->
                Classified(FailureKind.VALIDATION, "validation.option", listOf(optionKey, finding.reason), null)
            else -> Classified(FailureKind.VALIDATION, "validation.input", listOf(finding.reason), null)
        }
    }

    private fun classifyError(error: Throwable): Classified {
        val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH && visited.add(current)) {
            classifyOne(current)?.let { return it }
            current = current.cause
            depth++
        }
        return Classified(FailureKind.FORMAT, "format.unrecognized", emptyList(), null)
    }

    private fun classifyOne(error: Throwable): Classified? = when (error) {
        is JweIntegrityFailure, is AEADBadTagException, is SignatureException -> integrity()
        is TimeoutException -> resource("resource.timeout")
        is CharacterCodingException -> resource("resource.encoding")
        is NoSuchFileException, is FileNotFoundException -> resource("resource.missing")
        is AccessDeniedException -> resource("resource.denied")
        is IOException -> resource("resource.unreadable")
        is OutOfMemoryError -> resource("resource.memory")
        is UnsupportedCharsetException, is IllegalCharsetNameException -> resource("resource.charset")
        is PatternSyntaxException -> patternFailure(error)
        is DateTimeParseException -> dateTimeFailure(error)
        is NumberFormatException -> Classified(FailureKind.FORMAT, "format.number", emptyList(), null)
        is ParseException -> error.message?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { Classified(FailureKind.FORMAT, "format.parse", listOf(it.take(MAX_REASON_LENGTH)), null, "format.parse.reason") }
            ?: Classified(FailureKind.FORMAT, "format.parse", emptyList(), null)
        is CryptoOperationFailure -> reasoned(error.reason)
        is IllegalArgumentException -> reasoned(error.message)
        else -> if (error.javaClass.simpleName.endsWith(TIMEOUT_NAME_SUFFIX)) resource("resource.timeout") else null
    }

    private fun reasoned(reason: String?): Classified {
        val text = reason?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_REASON_LENGTH)
            ?: return Classified(FailureKind.VALIDATION, "validation.argument", emptyList(), null)
        return Classified(FailureKind.VALIDATION, "validation.reason", listOf(text), null)
    }

    private fun integrity(): Classified = Classified(FailureKind.INTEGRITY, "integrity.mismatch", emptyList(), null)

    private fun resource(cause: String): Classified = Classified(FailureKind.RESOURCE, cause, emptyList(), null)

    private fun patternFailure(error: PatternSyntaxException): Classified {
        val pattern: String? = error.pattern
        val description = error.description.orEmpty()
        return if (pattern != null && error.index >= 0) {
            Classified(FailureKind.FORMAT, "format.pattern.position", listOf(description), positionAt(pattern, error.index))
        } else {
            Classified(FailureKind.FORMAT, "format.pattern", listOf(description), null)
        }
    }

    private fun dateTimeFailure(error: DateTimeParseException): Classified {
        val parsed: CharSequence? = error.parsedString
        return if (parsed != null && error.errorIndex >= 0) {
            Classified(FailureKind.FORMAT, "format.datetime.position", emptyList(), positionAt(parsed, error.errorIndex))
        } else {
            Classified(FailureKind.FORMAT, "format.datetime", emptyList(), null)
        }
    }
}
