package com.sk.cryptoutils.persist.store

import java.time.Instant
import java.util.UUID

enum class NoteMode { PLAIN, MARKDOWN, JSON, CHECKLIST }

enum class NoteSort { MODIFIED, TITLE }

data class Note(
    val id: UUID,
    val title: String,
    val mode: NoteMode,
    val body: String?,
    val protected: Boolean,
    val bodyWithheld: Boolean,
    val tags: Set<String>,
    val color: String?,
    val folder: String?,
    val pinned: Boolean,
    val deletedAt: Instant?,
    val createdAt: Instant,
    val modifiedAt: Instant
) {
    val trashed: Boolean get() = deletedAt != null

    companion object {
        const val DEFAULT_TITLE: String = "Untitled"

        fun blank(now: Instant, title: String = DEFAULT_TITLE, mode: NoteMode = NoteMode.PLAIN): Note =
            Note(
                id = UUID.randomUUID(),
                title = title,
                mode = mode,
                body = "",
                protected = false,
                bodyWithheld = false,
                tags = emptySet(),
                color = null,
                folder = null,
                pinned = false,
                deletedAt = null,
                createdAt = now,
                modifiedAt = now
            )
    }
}

data class NoteFilter(val tag: String? = null, val folder: String? = null)

class NotesReadOnlyException(val reason: String) : IllegalStateException("Notes are read-only: $reason")
