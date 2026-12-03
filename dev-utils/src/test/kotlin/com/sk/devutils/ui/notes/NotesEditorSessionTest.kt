package com.sk.devutils.ui.notes

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.cryptoutils.persist.store.NotesStore
import com.sk.cryptoutils.persist.store.StorageDirectory
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class NotesEditorSessionTest {

    @TempDir
    lateinit var root: Path

    private fun open(): Pair<NotesRepository, NotesRepository> {
        val result = DatabaseBootstrap().open(StorageDirectory.locationIn(root))
        val protection = DbSecretProtectionService(
            result.connection,
            sleeper = BackOffSleeper { },
            tables = listOf(SecretTable.CONFIGURATION, SecretTable.NOTE)
        )
        return NotesRepository(result.connection, protection) to NotesRepository(result.connection, protection, "locked")
    }

    @Test
    fun editsAreSavedOnFlush() {
        val (writable, _) = open()
        writable.use { repo ->
            val store = repo.store()
            val session = NotesEditorSession { store }
            session.open(store.create())
            session.update { it.copy(body = "draft") }
            assertTrue(session.dirty)
            assertTrue(session.flush())
            assertFalse(session.dirty)
            assertEquals("draft", store.get(session.note!!.id)!!.body)
        }
    }

    @Test
    fun failedSaveKeepsTheDraftAndRetrySucceedsAfterRecovery() {
        val (writable, readOnly) = open()
        writable.use { repo ->
            val good = repo.store()
            val bad = readOnly.store()
            var target: NotesStore = bad
            val session = NotesEditorSession { target }
            session.open(good.create())
            session.update { it.copy(body = "keep me") }
            assertFalse(session.flush())
            assertNotNull(session.error)
            assertEquals("keep me", session.note!!.body)
            assertTrue(session.dirty)
            target = good
            assertTrue(session.retry())
            assertNull(session.error)
            assertEquals("keep me", good.get(session.note!!.id)!!.body)
        }
    }
}
