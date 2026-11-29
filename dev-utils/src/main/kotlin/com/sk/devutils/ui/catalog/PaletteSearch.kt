package com.sk.devutils.ui.catalog

import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.PresetKeys
import com.sk.devutils.persist.PresetSummary
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.Utility
import java.util.Locale

sealed interface PaletteEntry {
    val id: String
    val displayName: String

    data class UtilityEntry(val utility: Utility, val favorite: Boolean) : PaletteEntry {
        override val id: String get() = utility.descriptor.id
        override val displayName: String get() = utility.descriptor.displayName
    }

    data class ActionEntry(val action: PaletteAction) : PaletteEntry {
        override val id: String get() = action.id
        override val displayName: String get() = action.displayName
    }

    data class HelpEntry(val utility: Utility) : PaletteEntry {
        override val id: String get() = HELP_ID_PREFIX + utility.descriptor.id
        override val displayName: String get() = Messages.text(HELP_LABEL_KEY, utility.descriptor.displayName)

        companion object {
            const val HELP_ID_PREFIX: String = "help:"
            private const val HELP_LABEL_KEY = "palette.help.label"
        }
    }

    data class PresetEntry(val utility: Utility, val summary: PresetSummary) : PaletteEntry {
        override val id: String get() = PRESET_ID_PREFIX + summary.preset.id
        override val displayName: String
            get() = Messages.text(PRESET_LABEL_KEY, utility.descriptor.displayName, summary.preset.key)

        companion object {
            const val PRESET_ID_PREFIX: String = "preset:"
            private const val PRESET_LABEL_KEY = "palette.preset.label"
        }
    }
}

class PalettePresets(
    val summaries: () -> List<PresetSummary>,
    val utilityIdFor: (String) -> String = { it }
) {
    companion object {
        val NONE: PalettePresets = PalettePresets({ emptyList() })
    }
}

class PaletteSearch(
    private val registry: UtilityRegistry,
    private val actionSource: PaletteActionSource = PaletteActionSource.EMPTY,
    private val presets: PalettePresets = PalettePresets.NONE,
    private val favoriteIds: () -> List<String> = { emptyList() }
) {

    fun search(query: String, limit: Int = Int.MAX_VALUE): List<PaletteEntry> {
        require(limit >= 0) { "The result limit must not be negative" }
        val favorites = favoriteIds().toSet()
        val searching = TextMatcher.tokens(query).isNotEmpty()
        val candidates = ArrayList<Candidate>()
        registry.listed().forEachIndexed { index, utility ->
            val score = TextMatcher.score(utility.descriptor, query) ?: return@forEachIndexed
            val favorite = utility.descriptor.id in favorites
            val sortName = if (searching) TextMatcher.tieBreakName(utility.descriptor.displayName) else ""
            candidates.add(
                Candidate(PaletteEntry.UtilityEntry(utility, favorite), score, favorite, UTILITY_KIND, sortName, index)
            )
        }
        presetEntries().forEachIndexed { index, entry ->
            val score = presetScore(entry, query) ?: return@forEachIndexed
            candidates.add(Candidate(entry, score, false, PRESET_KIND, "", index))
        }
        actionSource.actions().distinctBy { it.id }.forEachIndexed { index, action ->
            val score = TextMatcher.nameScore(action.displayName, query) ?: return@forEachIndexed
            candidates.add(Candidate(PaletteEntry.ActionEntry(action), score, false, ACTION_KIND, "", index))
        }
        if (TextMatcher.tokens(query).any { it.length >= HELP_PREFIX_MIN && HELP_WORD.startsWith(it) }) {
            registry.listed().forEachIndexed { index, utility ->
                val entry = PaletteEntry.HelpEntry(utility)
                val score = TextMatcher.nameScore(entry.displayName, query) ?: return@forEachIndexed
                val sortName = TextMatcher.tieBreakName(utility.descriptor.displayName)
                candidates.add(Candidate(entry, score, false, HELP_KIND, sortName, index))
            }
        }
        return candidates.sortedWith(ORDER).asSequence().take(limit).map { it.entry }.toList()
    }

    private fun presetEntries(): List<PaletteEntry.PresetEntry> =
        presets.summaries()
            .mapNotNull { summary ->
                registry.find(presets.utilityIdFor(summary.preset.utilityId))?.let { PaletteEntry.PresetEntry(it, summary) }
            }
            .sortedWith(
                compareBy<PaletteEntry.PresetEntry>(
                    { it.utility.descriptor.displayName.lowercase(Locale.ROOT) },
                    { PresetKeys.fold(it.summary.preset.key) }
                )
            )

    private fun presetScore(entry: PaletteEntry.PresetEntry, query: String): Int? {
        val preset = entry.summary.preset
        val scores = listOfNotNull(
            TextMatcher.nameScore(entry.displayName, query),
            TextMatcher.nameScore(preset.key, query),
            preset.description?.let { TextMatcher.summaryScore(it, query) }
        )
        return scores.maxOrNull()
    }

    private data class Candidate(
        val entry: PaletteEntry,
        val score: Int,
        val favorite: Boolean,
        val kind: Int,
        val sortName: String,
        val position: Int
    )

    private companion object {
        const val UTILITY_KIND = 0
        const val PRESET_KIND = 1
        const val ACTION_KIND = 2
        const val HELP_KIND = 3
        const val HELP_PREFIX_MIN = 3
        const val HELP_WORD = "help"
        val ORDER: Comparator<Candidate> = compareBy<Candidate>(
            { -it.score },
            { !it.favorite },
            { it.kind },
            { it.sortName },
            { it.position }
        )
    }
}
