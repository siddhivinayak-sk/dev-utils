package com.sk.devutils.util
import com.sk.devutils.ui.catalog.TextMatcher
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import java.util.Locale
class UtilityRegistry(utilities: Iterable<Utility> = emptyList()) {
    private val lock = Any()
    private val byId = LinkedHashMap<String, Utility>()
    private val byCategory = UtilityCategory.entries.associateWith { mutableListOf<Utility>() }
    init {
        utilities.forEach(::register)
    }
    val categories: List<UtilityCategory> get() = UtilityCategory.entries
    val size: Int get() = synchronized(lock) { byId.size }
    fun register(utility: Utility) {
        val descriptor = utility.descriptor
        val id = descriptor.id
        require(id.isNotBlank()) { "Utility id must not be blank (display name '${descriptor.displayName}')" }
        synchronized(lock) {
            require(id !in byId) { "Utility id '$id' is already registered" }
            byId[id] = utility
            byCategory.getValue(descriptor.category).add(utility)
        }
    }
    fun contains(id: String): Boolean = synchronized(lock) { id in byId }
    fun find(id: String): Utility? = synchronized(lock) { byId[id] }
    fun get(id: String): Utility =
        find(id) ?: throw NoSuchElementException("No utility is registered with id '$id'")
    fun all(): List<Utility> = synchronized(lock) {
        categories.flatMap { byCategory.getValue(it) }
    }
    fun listed(): List<Utility> = all().filter { it.descriptor.listed }

    fun listedGrouped(): Map<UtilityCategory, List<Utility>> = synchronized(lock) {
        categories.associateWithTo(LinkedHashMap()) { category ->
            byCategory.getValue(category).filter { it.descriptor.listed }
        }
    }

    fun replacementFor(id: String): String? {
        val replacement = CatalogConsolidation.replacements[id] ?: return null
        return replacement.takeIf { contains(it) }
    }

    fun inCategory(category: UtilityCategory): List<Utility> = synchronized(lock) {
        byCategory.getValue(category).toList()
    }
    fun grouped(): Map<UtilityCategory, List<Utility>> = synchronized(lock) {
        categories.associateWithTo(LinkedHashMap()) { byCategory.getValue(it).toList() }
    }
    fun filter(query: String): List<Utility> = TextMatcher.rank(listed(), query)
    fun filterGrouped(query: String): Map<UtilityCategory, List<Utility>> =
        listedGrouped().mapValuesTo(LinkedHashMap()) { (_, list) -> TextMatcher.rank(list, query) }
}
val UtilityCategory.catalogLabel: String
    get() = name.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
