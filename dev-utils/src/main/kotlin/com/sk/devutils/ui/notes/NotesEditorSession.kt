package com.sk.devutils.ui.notes

import com.sk.cryptoutils.persist.store.Note
import com.sk.cryptoutils.persist.store.NotesStore

class NotesEditorSession(private val store: () -> NotesStore) {

    var note: Note? = null
        private set

    var dirty: Boolean = false
        private set

    var error: String? = null
        private set

    fun open(next: Note?): Boolean {
        if (!flush()) return false
        note = next
        dirty = false
        error = null
        return true
    }

    fun update(change: (Note) -> Note) {
        val current = note ?: return
        note = change(current)
        dirty = true
    }

    fun flush(): Boolean {
        val pending = note
        if (!dirty || pending == null) return true
        return try {
            note = store().save(pending)
            dirty = false
            error = null
            true
        } catch (failure: Exception) {
            error = failure.message ?: failure.javaClass.simpleName
            false
        }
    }

    fun retry(): Boolean = flush()

    fun discard() {
        note = null
        dirty = false
        error = null
    }
}
