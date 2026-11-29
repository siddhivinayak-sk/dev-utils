package com.sk.devutils.ui.catalog

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.catalogLabel
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import java.util.Locale

sealed interface CatalogGroupKey {
    data object Favorites : CatalogGroupKey
    data class Category(val category: UtilityCategory) : CatalogGroupKey
}

data class CatalogGroup(val key: CatalogGroupKey, val label: String, val utilities: List<Utility>) {
    val isFavorites: Boolean get() = key == CatalogGroupKey.Favorites
}

class CatalogFilterModel(private val registry: UtilityRegistry) {

    fun groups(query: String, favoriteIds: List<String>): List<CatalogGroup> {
        val keepEmpty = TextMatcher.tokens(query).isEmpty()
        val result = ArrayList<CatalogGroup>()
        val favorites = TextMatcher.rank(favoriteUtilities(favoriteIds), query)
        if (favorites.isNotEmpty()) {
            result.add(CatalogGroup(CatalogGroupKey.Favorites, favoritesLabel(), favorites))
        }
        registry.filterGrouped(query).forEach { (category, listed) ->
            if (keepEmpty || listed.isNotEmpty()) {
                result.add(CatalogGroup(CatalogGroupKey.Category(category), categoryLabel(category), listed))
            }
        }
        return result
    }

    fun matchCount(query: String): Int = registry.filter(query).size

    fun favoriteUtilities(favoriteIds: List<String>): List<Utility> =
        favoriteIds.map { registry.replacementFor(it) ?: it }.distinct()
            .mapNotNull(registry::find)
            .filter { it.descriptor.listed }

    companion object {
        fun favoritesLabel(): String = Messages.text("catalog.favorites")

        fun categoryLabel(category: UtilityCategory): String =
            Messages.textOrNull("catalog.category." + category.name.lowercase(Locale.ROOT)) ?: category.catalogLabel
    }
}
