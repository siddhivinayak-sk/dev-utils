package com.sk.devutils.util.notes

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.sk.cryptoutils.persist.store.Note
import com.sk.cryptoutils.persist.store.NoteMode
import com.sk.cryptoutils.persist.store.NotesStore
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.UUID

class NotesUtility(private val stores: () -> NotesStore?) : Utility {

    enum class Operation { CREATE, UPDATE, SEARCH, DELETE, EXPORT, IMPORT }

    enum class ExportFormat { JSON, MARKDOWN }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.notes.name"),
        category = UtilityCategory.DATA,
        summary = Messages.text("utility.notes.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(OPTION_OPERATION, label(OPTION_OPERATION), Operation.entries.map { it.name }, Operation.SEARCH.name),
            UtilityOption.TextField(
                OPTION_ID, label(OPTION_ID), "", false,
                visibleWhen = OptionCondition.Equals(OPTION_OPERATION, Operation.UPDATE.name, Operation.DELETE.name, Operation.EXPORT.name)
            ),
            UtilityOption.TextField(
                OPTION_TITLE, label(OPTION_TITLE), "", false,
                visibleWhen = OptionCondition.Equals(OPTION_OPERATION, Operation.CREATE.name, Operation.UPDATE.name)
            ),
            UtilityOption.Choice(
                OPTION_MODE, label(OPTION_MODE), listOf("") + NoteMode.entries.map { it.name }, "",
                visibleWhen = OptionCondition.Equals(OPTION_OPERATION, Operation.CREATE.name, Operation.UPDATE.name)
            ),
            UtilityOption.TextField(
                OPTION_TAGS, label(OPTION_TAGS), "", false,
                visibleWhen = OptionCondition.Equals(OPTION_OPERATION, Operation.CREATE.name, Operation.UPDATE.name)
            ),
            UtilityOption.TextField(
                OPTION_FOLDER, label(OPTION_FOLDER), "", false,
                visibleWhen = OptionCondition.Equals(OPTION_OPERATION, Operation.CREATE.name, Operation.UPDATE.name)
            ),
            UtilityOption.Choice(
                OPTION_FORMAT, label(OPTION_FORMAT), ExportFormat.entries.map { it.name }, ExportFormat.JSON.name,
                visibleWhen = OptionCondition.Equals(OPTION_OPERATION, Operation.EXPORT.name)
            )
        ),
        syntaxStyle = SyntaxStyle.JSON,
        isSecurityTool = false,
        sensitiveInput = true,
        inputCaptions = InputCaptions.forUtility(ID),
        listed = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val options = request.options
        val operationName = options[OPTION_OPERATION] ?: Operation.SEARCH.name
        val operation = Operation.entries.firstOrNull { it.name == operationName }
            ?: return listOf(finding(OPTION_OPERATION, "option.invalid.choice", Operation.entries.map { it.name }))
        val findings = ArrayList<UtilityFinding>()
        val mode = options[OPTION_MODE].orEmpty()
        if (mode.isNotEmpty() && NoteMode.entries.none { it.name == mode }) {
            findings += finding(OPTION_MODE, "option.invalid.choice", NoteMode.entries.map { it.name })
        }
        val format = options[OPTION_FORMAT].orEmpty()
        if (format.isNotEmpty() && ExportFormat.entries.none { it.name == format }) {
            findings += finding(OPTION_FORMAT, "option.invalid.choice", ExportFormat.entries.map { it.name })
        }
        val id = options[OPTION_ID].orEmpty().trim()
        if ((operation == Operation.UPDATE || operation == Operation.DELETE) && id.isEmpty()) {
            findings += finding(OPTION_ID, "option.invalid.required", emptyList())
        } else if (id.isNotEmpty() && ids(id) == null) {
            findings += UtilityFinding(OPTION_ID, Messages.text("utility.notes.reason.badId"), emptyList(), null)
        }
        return findings
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val store = requireNotNull(stores()) { Messages.text("utility.notes.reason.unavailable") }
        val operation = Operation.valueOf(request.options[OPTION_OPERATION] ?: Operation.SEARCH.name)
        val text = String(request.input, request.charset)
        val output = when (operation) {
            Operation.CREATE -> create(store, request.options, text)
            Operation.UPDATE -> update(store, request.options, text)
            Operation.SEARCH -> search(store, text)
            Operation.DELETE -> delete(store, request.options)
            Operation.EXPORT -> export(store, request.options)
            Operation.IMPORT -> import(store, text)
        }
        return UtilityResult(
            output.text.toByteArray(request.charset),
            output.syntax,
            linkedMapOf(DETAIL_OPERATION to operation.name) + output.details,
            output.warnings,
            null
        )
    }

    override fun supportsStreaming(): Boolean = false

    override fun readiness(): UtilityReadiness =
        if (stores() == null) {
            UtilityReadiness.Unavailable(Messages.text("utility.notes.reason.unavailable"), Messages.text("utility.notes.remediation.unavailable"))
        } else {
            UtilityReadiness.Ready
        }

    private class Output(
        val text: String,
        val syntax: SyntaxStyle = SyntaxStyle.JSON,
        val details: Map<String, String> = emptyMap(),
        val warnings: List<String> = emptyList()
    )

    private fun create(store: NotesStore, options: Map<String, String>, body: String): Output {
        val mode = options[OPTION_MODE].orEmpty().takeIf { it.isNotEmpty() }?.let(NoteMode::valueOf) ?: NoteMode.PLAIN
        val base = store.create(options[OPTION_TITLE].orEmpty().trim().ifEmpty { Note.DEFAULT_TITLE }, mode)
        val saved = store.save(
            base.copy(
                body = body,
                tags = tagsOf(options[OPTION_TAGS]),
                folder = options[OPTION_FOLDER].orEmpty().trim().ifEmpty { null }
            )
        )
        return Output(describe(saved).toPrettyString(), details = mapOf(DETAIL_ID to saved.id.toString()))
    }

    private fun update(store: NotesStore, options: Map<String, String>, body: String): Output {
        val id = ids(options.getValue(OPTION_ID))!!.single()
        val current = requireNotNull(store.get(id)) { Messages.text("utility.notes.reason.notFound", id) }
        check(current.body != null) { Messages.text("utility.notes.reason.locked") }
        val title = options[OPTION_TITLE].orEmpty().trim()
        val mode = options[OPTION_MODE].orEmpty()
        val tags = options[OPTION_TAGS].orEmpty()
        val folder = options[OPTION_FOLDER].orEmpty().trim()
        val saved = store.save(
            current.copy(
                title = title.ifEmpty { current.title },
                mode = if (mode.isEmpty()) current.mode else NoteMode.valueOf(mode),
                body = if (body.isEmpty()) current.body else body,
                tags = if (tags.isBlank()) current.tags else tagsOf(tags),
                folder = folder.ifEmpty { current.folder }
            )
        )
        return Output(describe(saved).toPrettyString(), details = mapOf(DETAIL_ID to saved.id.toString()))
    }

    private fun search(store: NotesStore, query: String): Output {
        val hits = store.search(query.trim())
        val array = mapper.createArrayNode()
        hits.forEach { array.add(describe(it)) }
        return Output(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(array), details = mapOf(DETAIL_COUNT to hits.size.toString()))
    }

    private fun delete(store: NotesStore, options: Map<String, String>): Output {
        val id = ids(options.getValue(OPTION_ID))!!.single()
        require(store.moveToTrash(id)) { Messages.text("utility.notes.reason.notFound", id) }
        return Output(id.toString(), SyntaxStyle.NONE, mapOf(DETAIL_ID to id.toString()))
    }

    private fun export(store: NotesStore, options: Map<String, String>): Output {
        val selected = ids(options[OPTION_ID].orEmpty())?.toSet()?.takeIf { it.isNotEmpty() }
        val markdown = options[OPTION_FORMAT] == ExportFormat.MARKDOWN.name
        val exported = if (markdown) NotesTransfer.exportMarkdown(store, selected) else NotesTransfer.exportJson(store, selected)
        val warnings = if (exported.skipped > 0) listOf(Messages.text("utility.notes.warning.skippedProtected", exported.skipped)) else emptyList()
        return Output(
            exported.text,
            if (markdown) SyntaxStyle.MARKDOWN else SyntaxStyle.JSON,
            mapOf(DETAIL_COUNT to exported.exported.toString(), DETAIL_SKIPPED to exported.skipped.toString()),
            warnings
        )
    }

    private fun import(store: NotesStore, text: String): Output {
        val report = NotesTransfer.importAsNew(store, text)
        return Output(report.imported.toString(), SyntaxStyle.NONE, mapOf(DETAIL_COUNT to report.imported.toString()))
    }

    private fun describe(note: Note): ObjectNode {
        val node = mapper.createObjectNode()
        node.put("id", note.id.toString())
        node.put("title", note.title)
        node.put("mode", note.mode.name)
        node.put("pinned", note.pinned)
        node.put("protected", note.protected)
        val tags = node.putArray("tags")
        note.tags.forEach { tags.add(it) }
        note.folder?.let { node.put("folder", it) }
        node.put("modifiedAt", note.modifiedAt.toString())
        if (!note.protected && note.body != null) node.put("body", note.body)
        return node
    }

    private fun tagsOf(text: String?): Set<String> =
        text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun ids(text: String): List<UUID>? {
        if (text.isBlank()) return emptyList()
        return try {
            text.split(',').map { UUID.fromString(it.trim()) }
        } catch (failure: IllegalArgumentException) {
            null
        }
    }

    private fun finding(key: String, reasonKey: String, allowed: List<String>): UtilityFinding =
        UtilityFinding(key, Messages.text(reasonKey), allowed, null)

    private fun label(key: String): String = Messages.text("utility.notes.option.$key")

    companion object {
        const val ID = "notes"
        const val OPTION_OPERATION = "operation"
        const val OPTION_ID = "id"
        const val OPTION_TITLE = "title"
        const val OPTION_MODE = "mode"
        const val OPTION_TAGS = "tags"
        const val OPTION_FOLDER = "folder"
        const val OPTION_FORMAT = "format"
        const val DETAIL_OPERATION = "operation"
        const val DETAIL_ID = "id"
        const val DETAIL_COUNT = "count"
        const val DETAIL_SKIPPED = "skipped"
        private val mapper = ObjectMapper()
    }
}
