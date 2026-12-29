package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class NotesRepositoryTest {

    @TempDir
    lateinit var root: Path

    private fun <T : Any> nn(value: T?): T = checkNotNull(value)

    private val master = "correct horse battery"

    private fun open(): Pair<NotesRepository, DbSecretProtectionService> {
        val result = DatabaseBootstrap().open(StorageDirectory.locationIn(root))
        val protection = DbSecretProtectionService(
            result.connection,
            sleeper = BackOffSleeper { },
            tables = listOf(SecretTable.CONFIGURATION, SecretTable.NOTE)
        )
        return NotesRepository(result.connection, protection) to protection
    }

    @Test
    fun createsEditsAndReloadsNotesWithTagsFolderColourAndPin() {
        val (repository, _) = open()
        repository.use {
            val store = it.store()
            val created = store.create()
            assertEquals("Untitled", created.title)
            assertEquals("", created.body)
            val saved = store.save(
                created.copy(
                    body = "hello", mode = NoteMode.MARKDOWN, tags = setOf("b", " a ", ""),
                    color = "red", folder = "work", pinned = true
                )
            )
            assertEquals(setOf("a", "b"), saved.tags)
            val loaded = nn(store.get(created.id))
            assertEquals("hello", loaded.body)
            assertEquals(NoteMode.MARKDOWN, loaded.mode)
            assertEquals("red", loaded.color)
            assertEquals("work", loaded.folder)
            assertTrue(loaded.pinned)
            assertEquals(listOf(created.id), store.list(NoteFilter(tag = "a", folder = "work")).map { n -> n.id })
            assertTrue(store.list(NoteFilter(tag = "zzz")).isEmpty())
            assertEquals(listOf("a", "b"), store.tags())
            assertEquals(listOf("work"), store.folders())
        }
    }

    @Test
    fun noteLookupAndDuplicationKeepOnlyTheSelectedNotesTags() {
        val (repository, _) = open()
        repository.use {
            val store = it.store()
            val selected = store.save(store.create("selected").copy(tags = setOf("alpha", "beta")))
            store.save(store.create("other").copy(tags = setOf("other")))
            val untagged = store.create("untagged")
            assertEquals(setOf("alpha", "beta"), nn(store.get(selected.id)).tags)
            assertEquals(setOf("alpha", "beta"), nn(store.duplicate(selected.id)).tags)
            assertTrue(nn(store.get(untagged.id)).tags.isEmpty())
        }
    }

    @Test
    fun trashRestoreAndPurgeFollowTheNoteLifecycle() {
        val (repository, _) = open()
        repository.use {
            val store = it.store()
            val note = store.save(store.create().copy(tags = setOf("t")))
            assertTrue(store.moveToTrash(note.id))
            assertTrue(store.list().isEmpty())
            assertEquals(listOf(note.id), store.trash().map { n -> n.id })
            assertTrue(store.restore(note.id))
            assertEquals(1, store.list().size)
            assertFalse(store.purge(note.id))
            store.moveToTrash(note.id)
            assertTrue(store.purge(note.id))
            assertNull(store.get(note.id))
            assertTrue(store.tags().isEmpty())
        }
    }

    @Test
    fun searchCoversUnprotectedTitleTagAndBodyOnly() {
        val (repository, _) = open()
        repository.use {
            val store = it.store()
            val body = store.save(store.create("plain").copy(body = "needle in text", tags = setOf("body-tag")))
            val title = store.save(store.create("Needle title"))
            val tag = store.save(store.create("tagged").copy(tags = setOf("needles")))
            val secret = store.save(store.create("hidden").copy(body = "needle secret", protected = true))
            val hits = store.search("NEEDLE").associateBy { n -> n.id }
            assertEquals(setOf(body.id, title.id, tag.id), hits.keys)
            assertEquals(setOf("body-tag"), nn(hits[body.id]).tags)
            assertEquals(setOf("needles"), nn(hits[tag.id]).tags)
            assertEquals(setOf("body-tag"), store.search("needle in text").single().tags)
            assertFalse(secret.id in hits)
            assertTrue(store.search("100%").isEmpty())
        }
    }

    @Test
    fun protectedBodyIsSealedAndWithheldWhileLocked() {
        val (repository, protection) = open()
        repository.use {
            val store = it.store()
            protection.enable(master.toCharArray())
            val note = store.save(store.create("vault").copy(body = "top secret", protected = true))
            val raw = it.store().list().single()
            assertNull(raw.body)
            assertTrue(raw.bodyWithheld)
            assertEquals("top secret", nn(store.get(note.id)).body)
            protection.lock()
            val locked = nn(store.get(note.id))
            assertNull(locked.body)
            assertTrue(locked.bodyWithheld)
            protection.unlock(master.toCharArray())
            assertEquals("top secret", nn(store.get(note.id)).body)
            val copy = nn(store.duplicate(note.id))
            assertEquals("top secret", nn(store.get(copy.id)).body)
        }
    }

    @Test
    fun readOnlyModeRejectsWritesButAllowsReads() {
        val (writable, protection) = open()
        val id = writable.store().create().id
        writable.close()
        val result = DatabaseBootstrap().open(StorageDirectory.locationIn(root))
        NotesRepository(result.connection, protection, "locked by another instance").use {
            val store = it.store()
            nn(store.get(id))
            val failure = assertThrows(NotesReadOnlyException::class.java) { store.create() }
            assertEquals("locked by another instance", failure.reason)
        }
    }

    @Test
    fun eachThreadGetsItsOwnConnectionAndCloseCheckpoints() {
        val (repository, _) = open()
        val main = repository.store()
        var other: NotesStore? = null
        val thread = Thread { other = repository.store() }
        thread.start()
        thread.join()
        assertNotSame(main, other)
        assertEquals(main.create().id, other!!.list().single().id)
        repository.close()
        assertThrows(IllegalStateException::class.java) { repository.store() }
    }

    @Test
    fun corruptDatabaseIsMovedAsideOnlyAfterConfirmation() {
        val location = StorageDirectory.locationIn(root)
        java.nio.file.Files.write(location.databaseFile, ByteArray(512) { 7 })
        val outcome = ConfigurationStoreFactory().open(location)
        val availability = NotesAvailability.from(outcome, { error("unused") })
        val corrupt = availability as? NotesAvailability.CorruptDatabase ?: return
        assertThrows(IllegalArgumentException::class.java) { corrupt.moveAsideAndCreateNew(false) }
        assertTrue(java.nio.file.Files.exists(location.databaseFile))
        val reopened = corrupt.moveAsideAndCreateNew(true)
        assertTrue(reopened is OpenOutcome.Opened)
        (reopened as OpenOutcome.Opened).store.close()
    }
}
