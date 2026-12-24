package com.sk.devutils.ui.catalog

import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.ui.tab.OptionLabels
import java.util.Locale
import java.util.WeakHashMap

object TextMatcher {

    private const val NAME_TIER = 40
    private const val KEYWORD_TIER = 30
    private const val CATEGORY_TIER = 20
    private const val SUMMARY_TIER = 10
    private const val OPTION_TIER = 5
    private const val PREFIX = 3
    private const val WORD_START = 2
    private const val SUBSTRING = 1
    private val WHITESPACE = Regex("\\s+")
    private val optionCache = WeakHashMap<UtilityDescriptor, Pair<Locale, List<String>>>()

    const val EMPTY_QUERY_SCORE: Int = 0

    fun tokens(query: String): List<String> =
        NameMatcher.normalize(query).split(WHITESPACE).filter { it.isNotEmpty() }

    fun score(descriptor: UtilityDescriptor, query: String): Int? {
        val name = fold(descriptor.displayName)
        val keywords = descriptor.keywords.map(::fold)
        val summary = fold(descriptor.summary)
        val category = fold(CatalogFilterModel.categoryLabel(descriptor.category))
        val options = optionTerms(descriptor)
        return scoreTokens(query) { token ->
            maxOfNotNull(
                kindOf(name, token)?.plus(NAME_TIER),
                keywords.mapNotNull { kindOf(it, token) }.maxOrNull()?.plus(KEYWORD_TIER),
                kindOf(category, token)?.plus(CATEGORY_TIER),
                kindOf(summary, token)?.plus(SUMMARY_TIER),
                options.mapNotNull { kindOf(it, token) }.maxOrNull()?.plus(OPTION_TIER)
            )
        }?.let { total -> maxOf(total, phraseScore(name, query) ?: total) }
    }

    fun nameScore(name: String, query: String): Int? {
        val folded = fold(name)
        return scoreTokens(query) { token -> kindOf(folded, token)?.plus(NAME_TIER) }
            ?.let { total -> maxOf(total, phraseScore(folded, query) ?: total) }
    }

    fun summaryScore(text: String, query: String): Int? {
        val folded = fold(text)
        return scoreTokens(query) { token -> kindOf(folded, token)?.plus(SUMMARY_TIER) }
    }

    fun rank(utilities: List<Utility>, query: String): List<Utility> {
        if (tokens(query).isEmpty()) return utilities
        return utilities
            .mapNotNull { utility -> score(utility.descriptor, query)?.let { utility to it } }
            .sortedWith(compareByDescending<Pair<Utility, Int>> { it.second }.thenBy { fold(it.first.descriptor.displayName) })
            .map { it.first }
    }

    fun tieBreakName(name: String): String = fold(name)

    private fun optionTerms(descriptor: UtilityDescriptor): List<String> = synchronized(optionCache) {
        val locale = com.sk.devutils.i18n.Messages.activeLocale
        val cached = optionCache[descriptor]
        if (cached != null && cached.first == locale) return@synchronized cached.second
        val terms = descriptor.options.flatMap { option ->
            val values = when (option) {
                is UtilityOption.Choice -> option.values
                is UtilityOption.MultiChoice -> option.values
                else -> emptyList()
            }
            listOf(option.key, option.label) + values.flatMap { value ->
                listOf(value, OptionLabels.choice(descriptor.id, option, value, locale))
            }
        }.map(::fold).distinct()
        optionCache[descriptor] = locale to terms
        terms
    }

    private fun scoreTokens(query: String, perToken: (String) -> Int?): Int? {
        val tokens = tokens(query)
        if (tokens.isEmpty()) return EMPTY_QUERY_SCORE
        var total = 0
        for (token in tokens) total += perToken(token) ?: return null
        return total
    }

    private fun phraseScore(name: String, query: String): Int? {
        val tokens = tokens(query)
        if (tokens.size < 2) return null
        return kindOf(name, NameMatcher.normalize(query))?.plus(NAME_TIER)?.times(tokens.size)
    }

    private fun kindOf(text: String, token: String): Int? {
        var index = text.indexOf(token)
        if (index < 0) return null
        if (index == 0) return PREFIX
        while (index >= 0) {
            if (!text[index - 1].isLetterOrDigit()) return WORD_START
            index = text.indexOf(token, index + 1)
        }
        return SUBSTRING
    }

    private fun maxOfNotNull(vararg values: Int?): Int? = values.filterNotNull().maxOrNull()

    private fun fold(text: String): String = text.trim().lowercase(Locale.ROOT)
}
