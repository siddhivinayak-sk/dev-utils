package com.sk.devutils.persist

import com.sk.devutils.persist.StoreTestDatabase.newLocation
import com.sk.devutils.persist.StoreTestDatabase.withSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RecentUtilitiesStoreTest {

    @Test
    fun `records most recent first without duplicates and keeps only eight`() {
        withSession(newLocation()) { service ->
            val store = RecentUtilitiesStore(service)
            (1..10).forEach { assertTrue(store.record("u$it")) }
            assertEquals((10 downTo 3).map { "u$it" }, store.entries())
            store.record("u5")
            assertEquals(listOf("u5", "u10", "u9", "u8", "u7", "u6", "u4", "u3"), store.entries())
        }
    }

    @Test
    fun `hidden ids are stored as their replacements`() {
        withSession(newLocation()) { service ->
            val store = RecentUtilitiesStore(service, resolve = { if (it == "old") "new" else it })
            store.record("a")
            store.record("old")
            store.record("new")
            assertEquals(listOf("new", "a"), store.entries())
            assertEquals(listOf("new", "a"), service.load().state.recentUtilities)
        }
    }

    @Test
    fun `entries survive reopening the session database and clear removes them`() {
        val location = newLocation()
        withSession(location) { service -> listOf("x", "y", "z").forEach(RecentUtilitiesStore(service)::record) }
        withSession(location) { service ->
            val store = RecentUtilitiesStore(service)
            assertEquals(listOf("z", "y", "x"), store.entries())
            assertTrue(store.clear())
        }
        withSession(location) { service -> assertEquals(emptyList(), RecentUtilitiesStore(service).entries()) }
    }

    @Test
    fun `blank ids and a zero cap are rejected`() {
        withSession(newLocation()) { service ->
            assertFailsWith<IllegalArgumentException> { RecentUtilitiesStore(service).record(" ") }
            assertFailsWith<IllegalArgumentException> { RecentUtilitiesStore(service, maxEntries = 0) }
        }
    }
}
