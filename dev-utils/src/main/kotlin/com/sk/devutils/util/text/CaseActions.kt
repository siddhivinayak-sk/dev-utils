package com.sk.devutils.util.text

import java.util.Locale
import java.text.Normalizer

object CaseActions {

    private val IDENTIFIER_WORD = Regex(
        "\\p{Lu}+(?=\\p{Lu}\\p{Ll})|\\p{Lu}?[\\p{Ll}\\p{M}]+|\\p{Lu}+|\\p{N}+|[\\p{L}\\p{M}]+"
    )
    private val TEXT_WORD = Regex("[\\p{L}\\p{N}]+(?:['\\u2019]\\p{L}+)*")
    private val SLUG_SEPARATOR = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val SMALL_WORDS = setOf(
        "a", "an", "and", "as", "at", "but", "by", "for", "in", "nor", "of", "on", "or", "the", "to", "up"
    )

    private fun lower(word: String): String = word.lowercase(Locale.ROOT)

    private fun capitalize(word: String): String {
        if (word.isEmpty()) return word
        val first = word.codePointAt(0)
        return String(Character.toChars(Character.toTitleCase(first))) +
            word.substring(Character.charCount(first)).lowercase(Locale.ROOT)
    }

    private fun mapCodePoints(text: String, transform: (Int) -> Int): String {
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            out.appendCodePoint(transform(cp))
            index += Character.charCount(cp)
        }
        return out.toString()
    }

    private fun swap(cp: Int): Int = when {
        Character.isUpperCase(cp) -> Character.toLowerCase(cp)
        Character.isLowerCase(cp) -> Character.toUpperCase(cp)
        else -> cp
    }

    private fun simple(
        id: String,
        name: String,
        description: String,
        keywords: List<String> = emptyList(),
        shortcut: String? = null,
        transform: (String) -> String
    ): TextAction = action(id, TextActionGroup.CASE, name, description, keywords, shortcut = shortcut) {
        transform(it.segment)
    }

    private fun identifier(
        id: String,
        name: String,
        description: String,
        keywords: List<String>,
        join: (List<String>) -> String
    ): TextAction = action(id, TextActionGroup.CASE, name, description, keywords) { context ->
        context.segment.split('\n').joinToString("\n") { line ->
            val words = IDENTIFIER_WORD.findAll(line).map { it.value }.toList()
            if (words.isEmpty()) line else line.takeWhile { it.isWhitespace() } + join(words)
        }
    }

    private fun titleCase(text: String): String =
        text.split('\n').joinToString("\n") { line ->
            var first = true
            TEXT_WORD.replace(line) { match ->
                val word = match.value
                val result = if (!first && lower(word) in SMALL_WORDS) lower(word) else capitalize(word)
                first = false
                result
            }
        }

    private fun sentenceCase(text: String): String {
        val lowered = lower(text)
        val out = StringBuilder(lowered.length)
        var capitalizeNext = true
        for (index in lowered.indices) {
            val c = lowered[index]
            if (c.isLetter() && capitalizeNext) {
                out.append(c.titlecaseChar())
                capitalizeNext = false
            } else {
                out.append(c)
                if ((c == '.' || c == '!' || c == '?') && (index + 1 >= lowered.length || lowered[index + 1].isWhitespace())) {
                    capitalizeNext = true
                }
            }
        }
        return out.toString()
    }

    val actions: List<TextAction> = listOf(
        simple("case.upper", "UPPERCASE", "Convert all letters to upper case", listOf("capital", "upper"), "Ctrl+Shift+U") {
            it.uppercase(Locale.ROOT)
        },
        simple("case.lower", "lowercase", "Convert all letters to lower case", listOf("small", "lower"), "Ctrl+U") {
            lower(it)
        },
        simple("case.title", "Title Case", "Capitalise each word and keep short words such as 'of' in lower case", listOf("headline")) {
            titleCase(it)
        },
        simple("case.sentence", "Sentence case", "Capitalise the first letter of each sentence and lower the rest", listOf("sentence")) {
            sentenceCase(it)
        },
        simple("case.proper", "Proper Case", "Capitalise the first letter of every word and lower the rest", listOf("notepad++", "capitalize")) {
            TEXT_WORD.replace(it) { match -> capitalize(match.value) }
        },
        simple("case.invert", "Invert Case", "Swap upper and lower case letters", listOf("toggle", "flip")) {
            mapCodePoints(it, ::swap)
        },
        simple("case.swap", "Swap Case", "Swap upper and lower case letters", listOf("sublime", "toggle")) {
            mapCodePoints(it, ::swap)
        },
        action(
            "case.random", TextActionGroup.CASE, "Random Case", "Set the case of each letter at random",
            listOf("mixed"), listOf(SEED_PARAMETER)
        ) { context ->
            val random = context.params.random()
            mapCodePoints(context.segment) { cp ->
                if (!Character.isLetter(cp)) cp
                else if (random.nextBoolean()) Character.toUpperCase(cp) else Character.toLowerCase(cp)
            }
        },
        identifier("case.camel", "camelCase", "Join words with the first word in lower case", listOf("camel")) { words ->
            words.mapIndexed { index, word -> if (index == 0) lower(word) else capitalize(word) }.joinToString("")
        },
        identifier("case.pascal", "PascalCase", "Join words, each starting with a capital letter", listOf("upper camel")) { words ->
            words.joinToString("") { capitalize(it) }
        },
        identifier("case.snake", "snake_case", "Join lower case words with underscores", listOf("underscore")) { words ->
            words.joinToString("_") { lower(it) }
        },
        identifier("case.screamingsnake", "SCREAMING_SNAKE_CASE", "Join upper case words with underscores", listOf("underscore", "upper")) { words ->
            words.joinToString("_") { it.uppercase(Locale.ROOT) }
        },
        identifier("case.kebab", "kebab-case", "Join lower case words with hyphens", listOf("dash", "hyphen", "lisp")) { words ->
            words.joinToString("-") { lower(it) }
        },
        action(
            "case.slugify", TextActionGroup.CASE, "Slugify", "Normalize and join letters and numbers with hyphens",
            listOf("slug", "url", "unicode"), removesContent = true
        ) { context ->
            context.segment.split('\n').joinToString("\n") { line ->
                SLUG_SEPARATOR.replace(Normalizer.normalize(line, Normalizer.Form.NFKC).lowercase(Locale.ROOT), "-").trim('-')
            }
        },
        identifier("case.train", "Train-Case", "Join capitalised words with hyphens", listOf("dash", "hyphen")) { words ->
            words.joinToString("-") { capitalize(it) }
        },
        identifier("case.dot", "dot.case", "Join lower case words with dots", listOf("period")) { words ->
            words.joinToString(".") { lower(it) }
        },
        identifier("case.path", "path/case", "Join lower case words with slashes", listOf("slash")) { words ->
            words.joinToString("/") { lower(it) }
        },
        identifier("case.constant", "CONSTANT_CASE", "Join upper case words with underscores", listOf("constant", "underscore")) { words ->
            words.joinToString("_") { it.uppercase(Locale.ROOT) }
        },
        action(
            "case.firstletterperline", TextActionGroup.CASE, "Capitalize first letter of each line",
            "Upper case the first letter of every line", listOf("capitalize", "line"), span = Span.LINES
        ) { context ->
            context.segment.split('\n').joinToString("\n") { line ->
                val index = line.indexOfFirst { !it.isWhitespace() }
                if (index < 0) line else {
                    val cp = line.codePointAt(index)
                    line.substring(0, index) + String(Character.toChars(Character.toUpperCase(cp))) +
                        line.substring(index + Character.charCount(cp))
                }
            }
        }
    )
}
