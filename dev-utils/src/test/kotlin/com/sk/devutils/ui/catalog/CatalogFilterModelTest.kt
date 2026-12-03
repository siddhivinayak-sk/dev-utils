package com.sk.devutils.ui.catalog

import com.sk.devutils.util.spi.UtilityCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogFilterModelTest {

    private val model = CatalogFilterModel(CatalogSamples.registry())

    private fun summary(groups: List<CatalogGroup>): List<Pair<CatalogGroupKey, List<String>>> =
        groups.map { group -> group.key to group.utilities.map { it.descriptor.id } }

    @Test
    fun `blank query lists the eight categories in order`() {
        val groups = model.groups("  ", emptyList())
        assertEquals(UtilityCategory.entries.map { CatalogGroupKey.Category(it) }, groups.map { it.key })
        assertEquals(
            listOf("Encoding", "Formatting", "Conversion", "Generation", "Inspection", "Comparison", "Security", "Crypto",
                "PDF", "Text", "Network", "Data"
            ),
            groups.map { it.label }
        )
        assertEquals(listOf("base64", "url"), groups.first().utilities.map { it.descriptor.id })
        assertTrue(groups.single { it.key == CatalogGroupKey.Category(UtilityCategory.GENERATION) }.utilities.isEmpty())
    }

    @Test
    fun `favorites group comes first and skips unknown ids`() {
        val groups = model.groups("", listOf("jwt", "missing", "base64", "jwt"))
        val favorites = groups.first()
        assertTrue(favorites.isFavorites)
        assertEquals("Favorites", favorites.label)
        assertEquals(listOf("jwt", "base64"), favorites.utilities.map { it.descriptor.id })
        assertEquals(listOf("jwt"), groups.single { it.key == CatalogGroupKey.Category(UtilityCategory.SECURITY) }
            .utilities.map { it.descriptor.id })
    }

    @Test
    fun `unmarking the last favorite removes the favorites group`() {
        assertTrue(model.groups("", listOf("aes")).first().isFavorites)
        assertTrue(model.groups("", emptyList()).none { it.isFavorites })
    }

    @Test
    fun `query filters case-insensitively and hides empty groups`() {
        val groups = model.groups("  jSoN ", listOf("json", "aes"))
        assertEquals(
            listOf(
                CatalogGroupKey.Favorites to listOf("json"),
                CatalogGroupKey.Category(UtilityCategory.FORMATTING) to listOf("json"),
                CatalogGroupKey.Category(UtilityCategory.CONVERSION) to listOf("json-yaml")
            ),
            summary(groups)
        )
        assertEquals(2, model.matchCount("JSON"))
        assertEquals(emptyList(), model.groups("nothing", listOf("json")))
        assertEquals(0, model.matchCount("nothing"))
    }
}
