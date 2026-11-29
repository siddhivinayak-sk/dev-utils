package com.sk.devutils.persist

import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.StorageDirectory
import java.sql.Connection
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersistStoresTest {

    @Test
    fun favoritesMarkAndUnmarkPersistAcrossReopen() {
        val location = newLocation()
        open(location).use { connection ->
            val store = FavoritesStore(SessionService(connection))
            assertTrue(store.mark("base64"))
            assertTrue(store.mark("uuid"))
            assertTrue(store.mark("base64"))
            assertTrue(store.setFavorite("jwt", true))
            assertTrue(store.setFavorite("uuid", false))
            assertEquals(listOf("base64", "jwt"), store.favorites())
        }
        open(location).use { connection ->
            val store = FavoritesStore(SessionService(connection))
            assertEquals(listOf("base64", "jwt"), store.favorites())
            assertTrue(store.isFavorite("jwt"))
            assertFalse(store.isFavorite("uuid"))
            assertTrue(store.unmark("base64"))
            assertEquals(listOf("jwt"), store.favorites())
        }
    }

    @Test
    fun favoritesKeepTheRestOfTheSession() {
        withService { service ->
            val tab = PersistedTab("gzip", "Zip", emptyMap(), TabContent.Stored("abc"), "UTF-8", LineEnding.LF)
            assertTrue(service.save(service.policy.emptySession().copy(tabs = listOf(tab))))
            assertTrue(FavoritesStore(service).mark("gzip"))
            val state = service.load().state
            assertEquals(listOf(tab), state.tabs)
            assertEquals(listOf("gzip"), state.favorites)
            assertFailsWith<IllegalArgumentException> { FavoritesStore(service).mark(" ") }
        }
    }

    @Test
    fun recipeSaveAndLoadRestoresOrderedStepsAndOptions() {
        val location = newLocation()
        val steps = listOf(
            PipelineStep("base64", mapOf("mode" to "decode")),
            PipelineStep("gzip", emptyMap()),
            PipelineStep("json-formatter", linkedMapOf("indent" to "2", "sortKeys" to "true"))
        )
        val saved = open(location).use { connection ->
            RecipeStore(SessionService(connection), sequentialIds()).save("  Unpack JSON ", steps)
        }
        assertNotNull(saved)
        assertEquals(Recipe("id-1", "Unpack JSON", steps), saved)
        open(location).use { connection ->
            val store = RecipeStore(SessionService(connection))
            assertEquals(saved, store.load("Unpack JSON"))
            assertEquals(listOf("Unpack JSON"), store.names())
            assertNull(store.load("Missing"))
        }
    }

    @Test
    fun recipeSaveWithSameNameOverwritesInPlace() {
        withService { service ->
            val store = RecipeStore(service, sequentialIds())
            store.save("First", listOf(PipelineStep("base64", emptyMap())))
            store.save("Second", listOf(PipelineStep("uuid", emptyMap())))
            val replacement = listOf(PipelineStep("url", mapOf("mode" to "encode")), PipelineStep("base64", emptyMap()))
            val overwritten = store.save("First", replacement)
            assertEquals(Recipe("id-1", "First", replacement), overwritten)
            assertEquals(listOf("First", "Second"), store.names())
            assertEquals(replacement, store.load("First")?.steps)
        }
    }

    @Test
    fun recipeDeleteAndBlankNameRejection() {
        withService { service ->
            val store = RecipeStore(service)
            store.save("Keep", listOf(PipelineStep("base64", emptyMap())))
            store.save("Drop", listOf(PipelineStep("uuid", emptyMap())))
            assertTrue(store.delete("Drop"))
            assertEquals(listOf("Keep"), store.names())
            assertFailsWith<IllegalArgumentException> { store.save("   ", emptyList()) }
            assertFailsWith<IllegalArgumentException> { PipelineStep("", emptyMap()) }
            assertEquals(listOf("Keep"), store.names())
        }
    }

    @Test
    fun recipeSaveReportsPersistenceFailure() {
        val connection = open(newLocation())
        val store = RecipeStore(SessionService(connection))
        connection.close()
        assertNull(store.save("Lost", emptyList()))
    }

    @Test
    fun recentFilesAreMostRecentFirstDeduplicatedAndCapped() {
        val location = newLocation()
        val clock = SteppingClock()
        open(location).use { connection ->
            val store = RecentFilesStore(SessionService(connection), maxEntries = 3, clock = clock)
            assertTrue(store.record("/a.txt", "UTF-8"))
            assertTrue(store.record("/b.txt", "UTF-8"))
            assertTrue(store.record("/c.txt", "UTF-16"))
            assertTrue(store.record("/a.txt", "ISO-8859-1"))
            assertTrue(store.record("/d.txt", "UTF-8"))
            val entries = store.entries()
            assertEquals(listOf("/d.txt", "/a.txt", "/c.txt"), entries.map { it.path })
            assertEquals("ISO-8859-1", entries[1].charset)
            assertEquals(Instant.ofEpochSecond(4), entries[1].lastUsedAt)
        }
        open(location).use { connection ->
            val service = SessionService(connection)
            assertEquals(listOf("/d.txt", "/a.txt", "/c.txt"), service.load().state.recentFiles.map { it.path })
            val smaller = RecentFilesStore(service, maxEntries = 2, clock = clock)
            assertEquals(listOf("/d.txt", "/a.txt"), smaller.entries().map { it.path })
            assertTrue(smaller.remove("/d.txt"))
            assertEquals(listOf("/a.txt", "/c.txt"), smaller.entries().map { it.path })
            assertTrue(smaller.clear())
            assertEquals(emptyList(), smaller.entries())
        }
    }

    @Test
    fun recentFilesCapDefaultsToPolicyAndRejectsInvalidInput() {
        withService { service ->
            val store = RecentFilesStore(service)
            assertEquals(SessionPolicy.DEFAULT_MAX_RECENT_FILES, store.maxEntries)
            assertFailsWith<IllegalArgumentException> { RecentFilesStore(service, maxEntries = 0) }
            assertFailsWith<IllegalArgumentException> { store.record("", "UTF-8") }
            assertFailsWith<IllegalArgumentException> { SessionPolicy(maxRecentFiles = 0) }
        }
        open(newLocation()).use { connection ->
            val service = SessionService(connection, SessionPolicy(maxRecentFiles = 1))
            val store = RecentFilesStore(service)
            store.record("/x", "UTF-8")
            store.record("/y", "UTF-8")
            assertEquals(listOf("/y"), store.entries().map { it.path })
        }
    }

    @Test
    fun storesSharingOneDatabaseDoNotClobberEachOther() {
        val location = newLocation()
        val steps = listOf(PipelineStep("base64", mapOf("mode" to "decode")), PipelineStep("gzip", emptyMap()))
        val clock = SteppingClock()
        open(location).use { connection ->
            val service = SessionService(connection)
            val favorites = FavoritesStore(service)
            val recipes = RecipeStore(service, sequentialIds())
            val recent = RecentFilesStore(service, maxEntries = 4, clock = clock)
            favorites.mark("base64")
            recipes.save("Unzip", steps)
            recent.record("/in.b64", "UTF-8")
            favorites.mark("gzip")
            recent.record("/out.bin", "ISO-8859-1")
            recipes.save("Noop", emptyList())
        }
        open(location).use { connection ->
            val service = SessionService(connection)
            val state = service.load().state
            assertEquals(listOf("base64", "gzip"), state.favorites)
            assertEquals(listOf(Recipe("id-1", "Unzip", steps), Recipe("id-2", "Noop", emptyList())), state.recipes)
            assertEquals(listOf("/out.bin", "/in.b64"), state.recentFiles.map { it.path })
            assertTrue(RecentFilesStore(service).clear())
            assertTrue(RecipeStore(service).delete("Noop"))
            assertTrue(FavoritesStore(service).unmark("gzip"))
        }
        open(location).use { connection ->
            val state = SessionService(connection).load().state
            assertEquals(listOf("base64"), state.favorites)
            assertEquals(listOf(Recipe("id-1", "Unzip", steps)), state.recipes)
            assertEquals(emptyList(), state.recentFiles)
        }
    }

    private class SteppingClock(private var seconds: Long = 0) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?): Clock = this
        override fun instant(): Instant = Instant.ofEpochSecond(++seconds)
    }

    private fun sequentialIds(): () -> String {
        var next = 0
        return { "id-${++next}" }
    }

    private fun withService(block: (SessionService) -> Unit) {
        open(newLocation()).use { block(SessionService(it)) }
    }

    private fun open(location: DatabaseLocation): Connection =
        DatabaseBootstrap(appVersion = "test").open(location).connection

    private fun newLocation(): DatabaseLocation =
        StorageDirectory.locationIn(createTempDirectory("dev-utils-stores").resolve("store"))
}
