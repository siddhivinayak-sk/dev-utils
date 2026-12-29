package com.sk.devutils.ui.catalog

import com.sk.devutils.persist.FavoritesStore
import com.sk.devutils.persist.StoreTestDatabase.newLocation
import com.sk.devutils.persist.StoreTestDatabase.withSession
import com.sk.devutils.util.spi.UtilityCategory
import javax.swing.JLabel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UtilityCatalogPanelTest {

    @Test
    fun `favorite toggles update the group and persist`() {
        val location = newLocation()
        withSession(location) { service ->
            val store = FavoritesStore(service)
            val notified = mutableListOf<List<String>>()
            val panel = UtilityCatalogPanel(CatalogSamples.registry(), store) {}
            panel.addFavoritesListener { notified += it }
            assertTrue(panel.groups().none { it.isFavorites })
            panel.setFavorite(CatalogSamples.jwt, true)
            panel.toggleFavorite(CatalogSamples.base64)
            val favorites = panel.groups().first()
            assertTrue(favorites.isFavorites)
            assertEquals(listOf("jwt", "base64"), favorites.utilities.map { it.descriptor.id })
            assertEquals(listOf("jwt", "base64"), store.favorites())
            panel.toggleFavorite(CatalogSamples.jwt)
            assertEquals(listOf("base64"), panel.groups().first().utilities.map { it.descriptor.id })
            assertEquals(listOf(listOf("jwt"), listOf("jwt", "base64"), listOf("base64")), notified)
        }
        withSession(location) { service ->
            val panel = UtilityCatalogPanel(CatalogSamples.registry(), FavoritesStore(service)) {}
            assertEquals(listOf("base64"), panel.favoriteIds())
        }
    }

    @Test
    fun `search field filters the listed utilities by name`() {
        withSession(newLocation()) { service ->
            val panel = UtilityCatalogPanel(CatalogSamples.registry(), FavoritesStore(service)) {}
            assertEquals(UtilityCategory.entries.size, panel.groups().size)
            panel.filterText = "BASE"
            assertEquals(
                listOf(CatalogGroupKey.Category(UtilityCategory.ENCODING) to listOf("base64")),
                panel.groups().map { group -> group.key to group.utilities.map { it.descriptor.id } }
            )
        }
    }

    @Test
    fun `empty search notice tracks matching groups including favorites`() {
        withSession(newLocation()) { service ->
            SwingUtilities.invokeAndWait {
                val panel = UtilityCatalogPanel(CatalogSamples.registry(), FavoritesStore(service)) {}
                val emptyLabel = panel.components.filterIsInstance<JLabel>().single()
                panel.setFavorite(CatalogSamples.json, true)
                panel.filterText = "json"
                assertFalse(emptyLabel.isVisible)
                panel.filterText = "no matching utility"
                assertTrue(emptyLabel.isVisible)
                panel.filterText = ""
                assertFalse(emptyLabel.isVisible)
            }
        }
    }
}
