package com.sk.devutils.persist

import com.sk.devutils.persist.StoreTestDatabase.newLocation
import com.sk.devutils.persist.StoreTestDatabase.withSession
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecentFilesStoreTest {

    private val start: Instant = Instant.parse("2024-05-06T07:08:09.123456789Z")

    @Test
    fun recordingExactlyCapEntriesKeepsAllThenDropsOldest() {
        val location = newLocation()
        val clock = SettableClock(start)
        withSession(location) { service ->
            val store = RecentFilesStore(service, maxEntries = 3, clock = clock)
            listOf("/1", "/2", "/3").forEach { store.record(it, "UTF-8") }
            assertEquals(listOf("/3", "/2", "/1"), store.entries().map { it.path })
        }
        withSession(location) { service ->
            val store = RecentFilesStore(service, maxEntries = 3, clock = clock)
            assertEquals(listOf("/3", "/2", "/1"), store.entries().map { it.path })
            store.record("/4", "UTF-8")
            assertEquals(listOf("/4", "/3", "/2"), store.entries().map { it.path })
            assertEquals(listOf("/4", "/3", "/2"), service.load().state.recentFiles.map { it.path })
        }
    }

    @Test
    fun capOfOneKeepsOnlyTheNewestEntry() {
        val location = newLocation()
        val clock = SettableClock(start)
        withSession(location) { service ->
            val store = RecentFilesStore(service, maxEntries = 1, clock = clock)
            store.record("/first", "UTF-8")
            clock.now = start.plusSeconds(1)
            store.record("/second", "UTF-16")
        }
        withSession(location) { service ->
            assertEquals(
                listOf(RecentFile("/second", "UTF-16", start.plusSeconds(1))),
                service.load().state.recentFiles
            )
        }
    }

    @Test
    fun rerecordingMovesEntryToFrontWithNewCharsetAndTime() {
        val location = newLocation()
        val clock = SettableClock(start)
        withSession(location) { service ->
            val store = RecentFilesStore(service, maxEntries = 5, clock = clock)
            store.record("/a", "UTF-8")
            clock.now = start.plusSeconds(10)
            store.record("/b", "UTF-8")
            clock.now = start.plusSeconds(20)
            store.record("/a", "windows-1252")
        }
        withSession(location) { service ->
            assertEquals(
                listOf(
                    RecentFile("/a", "windows-1252", start.plusSeconds(20)),
                    RecentFile("/b", "UTF-8", start.plusSeconds(10))
                ),
                RecentFilesStore(service).entries()
            )
        }
    }

    @Test
    fun fixedClockTimestampsSurviveReopenWithNanoPrecision() {
        val location = newLocation()
        withSession(location) { service ->
            RecentFilesStore(service, clock = SettableClock(start)).record("/precise.txt", "UTF-8")
        }
        withSession(location) { service ->
            assertEquals(start, RecentFilesStore(service).entries().single().lastUsedAt)
        }
    }

    @Test
    fun removeOfAbsentPathAndClearPersistAcrossReopen() {
        val location = newLocation()
        val clock = SettableClock(start)
        withSession(location) { service ->
            val store = RecentFilesStore(service, clock = clock)
            assertTrue(store.clear())
            store.record("/x", "UTF-8")
            store.record("/y", "UTF-8")
            assertTrue(store.remove("/missing"))
            assertEquals(listOf("/y", "/x"), store.entries().map { it.path })
            assertTrue(store.remove("/y"))
        }
        withSession(location) { service ->
            val store = RecentFilesStore(service, clock = clock)
            assertEquals(listOf("/x"), store.entries().map { it.path })
            assertTrue(store.clear())
        }
        withSession(location) { service ->
            assertEquals(emptyList(), RecentFilesStore(service).entries())
        }
    }

    @Test
    fun lowerCapTrimsReadsButPersistsTrimOnlyOnWrite() {
        val location = newLocation()
        val clock = SettableClock(start)
        withSession(location) { service ->
            val wide = RecentFilesStore(service, maxEntries = 5, clock = clock)
            listOf("/1", "/2", "/3", "/4", "/5").forEach { wide.record(it, "UTF-8") }
            val narrow = RecentFilesStore(service, maxEntries = 2, clock = clock)
            assertEquals(listOf("/5", "/4"), narrow.entries().map { it.path })
            assertEquals(5, service.load().state.recentFiles.size)
            narrow.record("/6", "UTF-8")
        }
        withSession(location) { service ->
            assertEquals(listOf("/6", "/5"), service.load().state.recentFiles.map { it.path })
            assertEquals(listOf("/6", "/5"), RecentFilesStore(service, maxEntries = 5).entries().map { it.path })
        }
    }
}
