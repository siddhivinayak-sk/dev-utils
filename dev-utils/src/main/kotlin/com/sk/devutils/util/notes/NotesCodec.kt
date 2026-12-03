package com.sk.devutils.util.notes

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.sk.cryptoutils.persist.store.Note
import com.sk.cryptoutils.persist.store.NoteMode
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID

class NotesFormatException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

class NotesExport(val text: String, val exported: Int, val skipped: Int)

object NotesCodec {

    const val FORMAT: String = "dev-utils-notes"
    const val VERSION: Int = 1

    private val mapper = ObjectMapper()

    fun toJson(notes: List<Note>): NotesExport {
        val readable = notes.filter { it.body != null }
        val root = mapper.createObjectNode()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        val array = root.putArray("notes")
        readable.forEach { array.add(toNode(it)) }
        return NotesExport(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root), readable.size, notes.size - readable.size)
    }

    fun toMarkdown(notes: List<Note>): NotesExport {
        val readable = notes.filter { it.body != null }
        val text = readable.joinToString("\n\n") { note ->
            val builder = StringBuilder("# ").append(note.title.replace('\n', ' ')).append('\n')
            val meta = ArrayList<String>()
            if (note.tags.isNotEmpty()) meta += "Tags: " + note.tags.joinToString(", ")
            note.folder?.let { meta += "Folder: $it" }
            meta += "Mode: " + note.mode.name.lowercase()
            builder.append("*").append(meta.joinToString(" | ")).append("*\n\n").append(note.body.orEmpty())
            builder.toString()
        }
        return NotesExport(text, readable.size, notes.size - readable.size)
    }

    fun parse(text: String): List<Note> {
        val root = try {
            mapper.readTree(text)
        } catch (failure: JsonProcessingException) {
            throw NotesFormatException("The file is not valid JSON: ${failure.originalMessage}", failure)
        }
        if (root == null || !root.isObject || root.path("format").asText() != FORMAT) {
            throw NotesFormatException("The file was not written by Notes export")
        }
        val version = root.path("version").asInt(0)
        if (version < 1 || version > VERSION) throw NotesFormatException("Unsupported notes file version $version")
        val array = root.path("notes")
        if (!array.isArray) throw NotesFormatException("The file has no notes list")
        return array.map(::fromNode)
    }

    private fun toNode(note: Note): ObjectNode {
        val node = mapper.createObjectNode()
        node.put("id", note.id.toString())
        node.put("title", note.title)
        node.put("mode", note.mode.name)
        node.put("body", note.body.orEmpty())
        node.put("protected", note.protected)
        val tags: ArrayNode = node.putArray("tags")
        note.tags.sorted().forEach { tags.add(it) }
        note.color?.let { node.put("color", it) }
        note.folder?.let { node.put("folder", it) }
        node.put("pinned", note.pinned)
        note.deletedAt?.let { node.put("deletedAt", it.toString()) }
        node.put("createdAt", note.createdAt.toString())
        node.put("modifiedAt", note.modifiedAt.toString())
        return node
    }

    private fun fromNode(node: JsonNode): Note {
        if (!node.isObject) throw NotesFormatException("A note entry is not an object")
        val now = Instant.now()
        val mode = node.path("mode").asText(NoteMode.PLAIN.name)
        return Note(
            id = node.path("id").asText().takeIf { it.isNotEmpty() }?.let(::uuidOf) ?: UUID.randomUUID(),
            title = node.path("title").asText(Note.DEFAULT_TITLE).ifBlank { Note.DEFAULT_TITLE },
            mode = NoteMode.entries.firstOrNull { it.name == mode } ?: throw NotesFormatException("Unknown note mode '$mode'"),
            body = node.path("body").asText(""),
            protected = node.path("protected").asBoolean(false),
            bodyWithheld = false,
            tags = node.path("tags").map { it.asText() }.filter { it.isNotBlank() }.toSet(),
            color = node.path("color").takeIf { it.isTextual }?.asText(),
            folder = node.path("folder").takeIf { it.isTextual }?.asText(),
            pinned = node.path("pinned").asBoolean(false),
            deletedAt = node.path("deletedAt").takeIf { it.isTextual }?.let { instantOf(it.asText()) },
            createdAt = node.path("createdAt").takeIf { it.isTextual }?.let { instantOf(it.asText()) } ?: now,
            modifiedAt = node.path("modifiedAt").takeIf { it.isTextual }?.let { instantOf(it.asText()) } ?: now
        )
    }

    private fun uuidOf(text: String): UUID =
        try {
            UUID.fromString(text)
        } catch (failure: IllegalArgumentException) {
            throw NotesFormatException("Invalid note id '$text'", failure)
        }

    private fun instantOf(text: String): Instant =
        try {
            Instant.parse(text)
        } catch (failure: DateTimeParseException) {
            throw NotesFormatException("Invalid time '$text'", failure)
        }
}
