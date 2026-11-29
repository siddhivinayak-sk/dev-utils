package com.sk.devutils.persist

import com.sk.devutils.persist.StoreTestDatabase.newLocation
import com.sk.devutils.persist.StoreTestDatabase.withSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FavoritesStoreTest {

    @Test
    fun repeatedMarkIsIdempotentAndKeepsFirstMarkOrder() {
        val location = newLocation()
        withSession(location) { service ->
            val store = FavoritesStore(service)
            listOf("jwt", "base64", "uuid", "base64", "jwt").forEach { assertTrue(store.mark(it)) }
            assertEquals(listOf("jwt", "base64", "uuid"), store.favorites())
            assertEquals(listOf("jwt", "base64", "uuid"), service.load().state.favorites)
        }
        withSession(location) { service ->
            assertEquals(listOf("jwt", "base64", "uuid"), FavoritesStore(service).favorites())
        }
    }

    @Test
    fun unmarkOfAbsentIdLeavesFavoritesUnchanged() {
        val location = newLocation()
        withSession(location) { service ->
            val store = FavoritesStore(service)
            assertTrue(store.unmark("never-marked"))
            assertEquals(emptyList(), store.favorites())
            store.mark("gzip")
            assertTrue(store.unmark("never-marked"))
            assertTrue(store.setFavorite("also-absent", false))
            assertEquals(listOf("gzip"), store.favorites())
        }
        withSession(location) { service ->
            assertEquals(listOf("gzip"), FavoritesStore(service).favorites())
        }
    }

    @Test
    fun blankIdsAreRejectedWithoutChangingFavorites() {
        withSession(newLocation()) { service ->
            val store = FavoritesStore(service)
            store.mark("hash")
            assertFailsWith<IllegalArgumentException> { store.mark("") }
            assertFailsWith<IllegalArgumentException> { store.mark("\t ") }
            assertFailsWith<IllegalArgumentException> { store.setFavorite("  ", true) }
            assertEquals(listOf("hash"), store.favorites())
        }
    }

    @Test
    fun remarkAfterUnmarkMovesFavoriteToTheEnd() {
        val location = newLocation()
        withSession(location) { service ->
            val store = FavoritesStore(service)
            store.mark("a")
            store.mark("b")
            store.mark("c")
            store.unmark("a")
            store.mark("a")
            assertEquals(listOf("b", "c", "a"), store.favorites())
        }
        withSession(location) { service ->
            val store = FavoritesStore(service)
            assertEquals(listOf("b", "c", "a"), store.favorites())
            store.unmark("c")
            assertEquals(listOf("b", "a"), store.favorites())
        }
        withSession(location) { service ->
            assertEquals(listOf("b", "a"), FavoritesStore(service).favorites())
        }
    }

    @Test
    fun favoriteIdsAreCaseSensitive() {
        withSession(newLocation()) { service ->
            val store = FavoritesStore(service)
            store.mark("Base64")
            store.mark("base64")
            assertEquals(listOf("Base64", "base64"), store.favorites())
            assertFalse(store.isFavorite("BASE64"))
            store.unmark("BASE64")
            assertEquals(listOf("Base64", "base64"), store.favorites())
            store.unmark("Base64")
            assertEquals(listOf("base64"), store.favorites())
        }
    }
}
