package com.sk.devutils.util.text

enum class MenuSectionKind { FAVORITES, RECENT, GROUP, RESULTS }

data class MenuSection(
    val kind: MenuSectionKind,
    val title: String,
    val group: TextActionGroup?,
    val actions: List<TextAction>
)

class TextActionMenu(
    private val catalog: TextActionCatalog,
    private val favorites: () -> List<TextActionId> = { emptyList() },
    private val recents: () -> List<TextActionId> = { emptyList() }
) {

    fun rank(query: String): List<TextAction> {
        val needle = query.trim().lowercase()
        val matches = catalog.search(query)
        if (needle.isEmpty()) return matches
        return matches.sortedBy { rankOf(it, needle) }
    }

    fun sections(query: String): List<MenuSection> {
        if (query.isNotBlank()) {
            return listOf(MenuSection(MenuSectionKind.RESULTS, "Results", null, rank(query)))
        }
        val out = ArrayList<MenuSection>()
        val favorite = favorites().mapNotNull(catalog::find)
        if (favorite.isNotEmpty()) out += MenuSection(MenuSectionKind.FAVORITES, "Favorites", null, favorite)
        val recent = recents().mapNotNull(catalog::find)
        if (recent.isNotEmpty()) out += MenuSection(MenuSectionKind.RECENT, "Recent", null, recent)
        for (group in catalog.groups()) {
            out += MenuSection(MenuSectionKind.GROUP, group.displayName, group, catalog.byGroup(group))
        }
        return out
    }

    fun shortcutConflicts(): Map<String, List<TextAction>> = catalog.shortcutConflicts()

    fun describeConflicts(): List<String> =
        shortcutConflicts().map { (shortcut, actions) -> "$shortcut: ${actions.joinToString { it.name }}" }

    private fun rankOf(action: TextAction, needle: String): Int {
        val name = action.name.lowercase()
        return when {
            name == needle -> 0
            name.startsWith(needle) -> 1
            name.contains(needle) -> 2
            action.keywords.any { it.lowercase().contains(needle) } -> 3
            else -> 4
        }
    }
}
