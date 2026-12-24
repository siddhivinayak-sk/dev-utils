package com.sk.devutils.util.text

class TextActionCatalog(actions: List<TextAction>) {

    private val ordered: List<TextAction> = actions.toList()
    private val byId: Map<TextActionId, TextAction>
    private val searchable: List<Pair<TextAction, String>>

    init {
        val duplicates = ordered.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Text action ids must be unique: ${duplicates.joinToString()}" }
        byId = ordered.associateBy { it.id }
        searchable = ordered.map { action ->
            action to (listOf(action.name, action.id.value, action.description, action.group.displayName) + action.keywords)
                .joinToString(" ").lowercase()
        }
    }

    fun actions(): List<TextAction> = ordered

    fun actionIds(): List<TextActionId> = ordered.map { it.id }

    fun find(id: TextActionId): TextAction? = byId[id]

    fun find(rawId: String): TextAction? = TextActionId.parseOrNull(rawId)?.let(byId::get)

    fun byGroup(group: TextActionGroup): List<TextAction> = ordered.filter { it.group == group }

    fun groups(): List<TextActionGroup> = TextActionGroup.entries.filter { group -> ordered.any { it.group == group } }

    fun search(query: String): List<TextAction> {
        val terms = query.lowercase().split(' ', '\t').filter { it.isNotEmpty() }
        if (terms.isEmpty()) return ordered
        return searchable.mapNotNull { (action, haystack) -> action.takeIf { terms.all { it in haystack } } }
    }

    fun shortcutConflicts(): Map<String, List<TextAction>> =
        ordered.mapNotNull { action -> action.shortcut?.let { it to action } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size > 1 }
}
