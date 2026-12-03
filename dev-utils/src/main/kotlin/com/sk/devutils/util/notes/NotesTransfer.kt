package com.sk.devutils.util.notes

import com.sk.cryptoutils.persist.store.Note
import com.sk.cryptoutils.persist.store.NotesStore
import java.util.UUID

class NotesImportReport(val imported: Int, val replaced: Int)

object NotesTransfer {

    fun exportJson(store: NotesStore, ids: Set<UUID>? = null): NotesExport = NotesCodec.toJson(select(store, ids))

    fun exportMarkdown(store: NotesStore, ids: Set<UUID>? = null): NotesExport = NotesCodec.toMarkdown(select(store, ids))

    fun backup(store: NotesStore): NotesExport = NotesCodec.toJson(everything(store))

    fun importAsNew(store: NotesStore, text: String): NotesImportReport {
        val notes = NotesCodec.parse(text)
        notes.forEach { store.save(it.copy(id = UUID.randomUUID(), deletedAt = null), touch = false) }
        return NotesImportReport(notes.size, 0)
    }

    fun countReplacements(store: NotesStore, text: String): Int {
        val existing = everything(store).mapTo(HashSet()) { it.id }
        return NotesCodec.parse(text).count { it.id in existing }
    }

    fun restore(store: NotesStore, text: String): NotesImportReport {
        val notes = NotesCodec.parse(text)
        val existing = everything(store).mapTo(HashSet()) { it.id }
        notes.forEach { store.save(it, touch = false) }
        return NotesImportReport(notes.size, notes.count { it.id in existing })
    }

    private fun select(store: NotesStore, ids: Set<UUID>?): List<Note> {
        val all = store.list()
        val chosen = if (ids == null) all else all.filter { it.id in ids }
        return chosen.mapNotNull { store.get(it.id) }
    }

    private fun everything(store: NotesStore): List<Note> =
        (store.list() + store.trash()).mapNotNull { store.get(it.id) }
}
