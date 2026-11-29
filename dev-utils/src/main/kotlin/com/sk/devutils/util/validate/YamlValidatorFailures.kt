package com.sk.devutils.util.validate

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException

class YamlValidatorParseException(
    val position: TextPosition?,
    val detail: String,
    cause: Throwable?
) : ParseException(messageOf(position, detail), 0) {
    init {
        if (cause != null) initCause(cause)
    }

    private companion object {
        fun messageOf(position: TextPosition?, detail: String): String =
            if (position == null) {
                Messages.text("utility.yaml-validate.reason.syntax", detail)
            } else {
                Messages.text(
                    "utility.yaml-validate.reason.syntaxAt",
                    position.line.toString(),
                    position.column.toString(),
                    detail
                )
            }
    }
}
