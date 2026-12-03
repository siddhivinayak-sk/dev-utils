package com.sk.devutils.util.notes

import com.sk.cryptoutils.persist.store.Note
import com.sk.cryptoutils.persist.store.NoteMode
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NotesCodecTest {

    private fun note(title: String, body: String?, mode: NoteMode, tags: Set<String>, pinned: Boolean) =
        Note.blank(Instant.parse("2025-01-02T03:04:05Z")).copy(
            title = title, body = body, mode = mode, tags = tags, pinned = pinned, bodyWithheld = body == null
        )

    @Test
    fun jsonRoundTripKeepsTitleBodyTagsModeAndPinned() {
        val notes = listOf(
            note("A \"quoted\" title", "line1\nline2 \u00e9\u4e2d", NoteMode.JSON, setOf("x", "y"), true),
            note("Empty", "", NoteMode.CHECKLIST, emptySet(), false)
        )
        val parsed = NotesCodec.parse(NotesCodec.toJson(notes).text)
        assertEquals(
            notes.map { listOf(it.title, it.body, it.tags, it.mode, it.pinned) },
            parsed.map { listOf(it.title, it.body, it.tags, it.mode, it.pinned) }
        )
    }

    @Test
    fun lockedProtectedNotesAreLeftOutOfExports() {
        val notes = listOf(note("Open", "a", NoteMode.PLAIN, emptySet(), false), note("Locked", null, NoteMode.PLAIN, emptySet(), false))
        val exported = NotesCodec.toJson(notes)
        assertEquals(1, exported.exported)
        assertEquals(1, exported.skipped)
        assertTrue(!exported.text.contains("Locked"))
    }

    @Test
    fun foreignFilesAreRejected() {
        assertFailsWith<NotesFormatException> { NotesCodec.parse("{\"hello\":1}") }
        assertFailsWith<NotesFormatException> { NotesCodec.parse("not json") }
    }

    @Test
    fun checklistLinesToggleBetweenOpenAndDone() {
        val body = "- [ ] one\ntext\n- [x] two"
        assertEquals(listOf(false, true), ChecklistModel.items(body).map { it.checked })
        assertEquals("- [x] one\ntext\n- [x] two", ChecklistModel.toggle(body, 0))
        assertEquals("- [ ] one\ntext\n- [ ] two", ChecklistModel.toggle(body, 2))
        assertEquals(body, ChecklistModel.toggle(body, 1))
    }
}
