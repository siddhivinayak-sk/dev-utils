package com.sk.devutils.util.text

import com.sk.devutils.persist.LineEnding

object LineEndingActions {

    private fun conversion(id: String, name: String, ending: LineEnding): TextAction = action(
        id,
        TextActionGroup.ENCODE_AND_CONVERT,
        name,
        "Convert every line ending of the text to ${ending.name}",
        listOf("eol", "newline", "line break", "unix", "windows", "mac"),
        span = Span.EXACT,
        wholeOutput = true,
        changesLineEndings = true
    ) { TextLineEndings.convert(it.text, ending) }

    val actions: List<TextAction> = listOf(
        conversion("lineending.lf", "Convert Line Endings to LF", LineEnding.LF),
        conversion("lineending.crlf", "Convert Line Endings to CRLF", LineEnding.CRLF),
        conversion("lineending.cr", "Convert Line Endings to CR", LineEnding.CR)
    )
}
