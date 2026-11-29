package com.sk.devutils.util.format
import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException
class JsonYamlFormatFailure(
    val sourceFormat: String,
    val position: TextPosition?,
    val detail: String,
    cause: Throwable?
) : ParseException(formatMessage(sourceFormat, position, detail), 0) {
    init {
        if (cause != null) initCause(cause)
    }
    private companion object {
        fun formatMessage(sourceFormat: String, position: TextPosition?, detail: String): String {
            val location = position?.let { " at line ${it.line}, column ${it.column}" }.orEmpty()
            return "The input is not valid $sourceFormat$location: $detail"
        }
    }
}
