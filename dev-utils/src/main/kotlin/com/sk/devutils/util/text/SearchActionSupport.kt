package com.sk.devutils.util.text

internal class SearchContext(
    val text: CharSequence,
    val start: Int,
    val end: Int,
    val hasSelection: Boolean,
    val params: ResolvedParams
) {
    val segment: String get() = text.subSequence(start, end).toString()

    fun spec(): SearchSpec = SearchSpec(
        params.text("pattern"),
        SearchMode.fromKey(params.choice("mode")),
        params.choice("matchCase") == "true",
        params.choice("wholeWord") == "true",
        params.choice("dotAll") == "true",
        params.choice("wrap") == "true"
    )

    fun replaceSegment(produced: String): String =
        StringBuilder().append(text, 0, start).append(produced).append(text, end, text.length).toString()
}

internal class SearchAction(
    override val id: TextActionId,
    override val group: TextActionGroup,
    override val name: String,
    override val description: String,
    override val keywords: List<String>,
    override val removesContent: Boolean,
    override val parameters: List<TextActionParameter>,
    private val span: Span?,
    private val body: (SearchContext) -> String
) : ParameterizedTextAction {

    override fun apply(input: CharSequence, selection: IntRange?, params: Map<String, String>): TextActionResult {
        val resolved = TextParameters.resolve(parameters, params)
        val hasSelection = span != null && selection != null && !selection.isEmpty()
        var start = 0
        var end = input.length
        if (hasSelection) {
            start = selection!!.first.coerceIn(0, input.length)
            end = (selection.last + 1).coerceIn(start, input.length)
            if (span == Span.LINES) {
                while (start > 0 && input[start - 1] != '\n') start--
                if (end > start && input[end - 1] == '\n') {
                    end--
                } else {
                    while (end < input.length && input[end] != '\n') end++
                }
            }
        }
        val output = body(SearchContext(input, start, end, hasSelection, resolved))
        val original = input.toString()
        return if (output == original) TextActionResult.unchanged(original) else TextActionResult.between(original, output)
    }
}

internal fun searchAction(
    id: String,
    group: TextActionGroup,
    name: String,
    description: String,
    keywords: List<String> = emptyList(),
    parameters: List<TextActionParameter> = emptyList(),
    removesContent: Boolean = false,
    span: Span? = null,
    body: (SearchContext) -> String
): TextAction = SearchAction(
    TextActionId(id), group, name, description, keywords, removesContent, parameters, span, body
)

internal object SearchParameters {
    private fun flag(key: String, label: String, default: String) =
        TextActionParameter(key, label, default, TextParameterKind.CHOICE, choices = listOf("true", "false"))

    val pattern = TextActionParameter("pattern", "Find", "", allowEmpty = false)
    val replacement = TextActionParameter("replacement", "Replace with", "")
    val mode = TextActionParameter(
        "mode", "Search mode", "normal", TextParameterKind.CHOICE, choices = SearchMode.entries.map { it.key }
    )
    val matchCase = flag("matchCase", "Match case", "true")
    val wholeWord = flag("wholeWord", "Whole word", "false")
    val dotAll = flag("dotAll", "Dot matches newline", "false")
    val wrap = flag("wrap", "Wrap around", "true")
    val from = TextActionParameter("from", "Start offset", "0", TextParameterKind.INTEGER, min = 0)
    val marks = TextActionParameter("marks", "Marked lines (for example 1,3,5-7)", "")

    val search = listOf(pattern, mode, matchCase, wholeWord, dotAll, wrap)
    val searchWithReplacement = search.take(1) + replacement + search.drop(1)
}
