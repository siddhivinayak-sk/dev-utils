package com.sk.devutils.persist

import com.sk.devutils.persist.StoreTestDatabase.newLocation
import com.sk.devutils.persist.StoreTestDatabase.withSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DismissedNoticeStoreTest {

    @Test
    fun dismissalIsPerToolIdempotentAndSurvivesReopen() {
        val location = newLocation()
        withSession(location) { service ->
            val store = DismissedNoticeStore(service)
            assertFalse(store.isDismissed("jwt-inspector"))
            listOf("jwt-inspector", "defang", "jwt-inspector").forEach { assertTrue(store.dismiss(it)) }
            assertEquals(listOf("jwt-inspector", "defang"), store.dismissed())
            assertTrue(store.isDismissed("defang"))
            assertFalse(store.isDismissed("ioc-extractor"))
        }
        withSession(location) { service ->
            val store = DismissedNoticeStore(service)
            assertEquals(listOf("jwt-inspector", "defang"), store.dismissed())
            assertTrue(store.isDismissed("jwt-inspector"))
        }
    }

    @Test
    fun dismissalLeavesOtherSessionFieldsUntouched() {
        val location = newLocation()
        withSession(location) { service ->
            FavoritesStore(service).mark("base64")
            RecentFilesStore(service).record("/tmp/a.txt", "UTF-8")
            DismissedNoticeStore(service).dismiss("magic-decoder")
        }
        withSession(location) { service ->
            val state = service.load().state
            assertEquals(listOf("base64"), state.favorites)
            assertEquals(listOf("/tmp/a.txt"), state.recentFiles.map { it.path })
            assertEquals(listOf("magic-decoder"), state.dismissedSecurityNotices)
        }
    }

    @Test
    fun restoreAndClearBringNoticesBack() {
        val location = newLocation()
        withSession(location) { service ->
            val store = DismissedNoticeStore(service)
            store.dismiss("a")
            store.dismiss("b")
            store.dismiss("c")
            assertTrue(store.restore("b"))
            assertTrue(store.restore("never-dismissed"))
            assertEquals(listOf("a", "c"), store.dismissed())
        }
        withSession(location) { service ->
            val store = DismissedNoticeStore(service)
            assertEquals(listOf("a", "c"), store.dismissed())
            assertTrue(store.clear())
            assertFalse(store.isDismissed("a"))
        }
        withSession(location) { service ->
            assertEquals(emptyList(), DismissedNoticeStore(service).dismissed())
        }
    }

    @Test
    fun blankIdsAreRejectedWithoutChangingDismissals() {
        withSession(newLocation()) { service ->
            val store = DismissedNoticeStore(service)
            store.dismiss("hash-identifier")
            assertFailsWith<IllegalArgumentException> { store.dismiss("") }
            assertFailsWith<IllegalArgumentException> { store.dismiss(" \t") }
            assertEquals(listOf("hash-identifier"), store.dismissed())
        }
    }
}
