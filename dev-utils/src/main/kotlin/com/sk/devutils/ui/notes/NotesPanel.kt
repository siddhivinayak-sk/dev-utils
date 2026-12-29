package com.sk.devutils.ui.notes

import com.formdev.flatlaf.FlatClientProperties
import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.persist.store.Note
import com.sk.cryptoutils.persist.store.NoteFilter
import com.sk.cryptoutils.persist.store.NoteMode
import com.sk.cryptoutils.persist.store.NoteSort
import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.cryptoutils.persist.store.NotesStore
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.pipeline.ForwardedOutput
import com.sk.devutils.ui.pipeline.OutputForwarder
import com.sk.devutils.ui.pipeline.SendOutputMenu
import com.sk.devutils.ui.shell.AppFileChooser
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.notes.ChecklistModel
import com.sk.devutils.util.notes.NotesTransfer
import com.vladsch.flexmark.html.HtmlRenderer
import com.vladsch.flexmark.parser.Parser
import com.vladsch.flexmark.util.data.MutableDataSet
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JEditorPane
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.html.HTMLEditorKit

class NotesPanel(
    private val repository: NotesRepository,
    registry: UtilityRegistry,
    forwarder: OutputForwarder
) : JPanel(BorderLayout()), AutoCloseable {

    private val session = NotesEditorSession(::store)
    private val listModel = DefaultListModel<Note>()
    private val list = JList(listModel)
    private val searchField = JTextField()
    private val sortCombo = JComboBox(NoteSort.entries.toTypedArray())
    private val tagCombo = JComboBox<String>()
    private val folderCombo = JComboBox<String>()
    private val trashToggle = JCheckBox(Messages.text("notes.trash"))
    private val titleField = JTextField()
    private val modeCombo = JComboBox(NoteMode.entries.toTypedArray())
    private val tagsField = JTextField()
    private val folderField = JTextField()
    private val colorCombo = JComboBox(COLORS.keys.toTypedArray())
    private val pinnedCheck = JCheckBox(Messages.text("notes.pinned"))
    private val protectedCheck = JCheckBox(Messages.text("notes.protected"))
    private val editor = JTextArea()
    private val preview = JEditorPane()
    private val checklist = JPanel()
    private val aside = JPanel(BorderLayout())
    private val body = JSplitPane(JSplitPane.HORIZONTAL_SPLIT)
    private val statusLabel = JLabel(" ")
    private val retryButton = JButton(Messages.text("notes.retry"))
    private val newButton = JButton(Messages.text("notes.new"))
    private val duplicateButton = JButton(Messages.text("notes.duplicate"))
    private val deleteButton = JButton(Messages.text("notes.delete"))
    private val restoreButton = JButton(Messages.text("notes.restore"))
    private val purgeButton = JButton(Messages.text("notes.purge"))
    private val exportButton = JButton(Messages.text("notes.export"))
    private val importButton = JButton(Messages.text("notes.import"))
    private val backupButton = JButton(Messages.text("notes.backup"))
    private val restoreBackupButton = JButton(Messages.text("notes.restoreBackup"))
    private val sendButton = SendOutputMenu.button(registry, forwarder) { outgoing() }
    private val autosave = Timer(AUTOSAVE_DELAY_MS) { saveNow() }
    private var loading = false
    private var closed = false

    init {
        ActionButtons.configure(newButton, ActionIcons.NEW_REQUEST, primary = true)
        ActionButtons.configure(duplicateButton, ActionIcons.COPY)
        ActionButtons.configure(deleteButton, ActionIcons.DELETE)
        ActionButtons.configure(restoreButton, ActionIcons.RESET)
        ActionButtons.configure(purgeButton, ActionIcons.DELETE)
        ActionButtons.configure(exportButton, ActionIcons.EXPORT)
        ActionButtons.configure(importButton, ActionIcons.IMPORT)
        ActionButtons.configure(backupButton, ActionIcons.SAVE)
        ActionButtons.configure(restoreBackupButton, ActionIcons.RESET)
        ActionButtons.configure(retryButton, ActionIcons.REFRESH)
        titleField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, Messages.text("notes.empty"))
        autosave.isRepeats = false
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.cellRenderer = ListCellRenderer { source, note, _, selected, _ -> render(source, note, selected) }
        list.accessibleContext.accessibleName = Messages.text("notes.list")
        editor.lineWrap = true
        editor.wrapStyleWord = true
        editor.accessibleContext.accessibleName = Messages.text("notes.editor")
        preview.isEditable = false
        preview.editorKit = HTMLEditorKit()
        checklist.layout = BoxLayout(checklist, BoxLayout.Y_AXIS)
        aside.add(JScrollPane(preview), BorderLayout.CENTER)
        body.leftComponent = JScrollPane(editor)
        body.resizeWeight = 1.0
        buildLayout()
        wireListeners()
        reload()
        showNote(null)
        applyReadOnly()
    }

    val selectedNote: Note? get() = session.note

    val listedNotes: List<Note> get() = (0 until listModel.size()).map { listModel.get(it) }

    fun saveNow(): Boolean {
        autosave.stop()
        val saved = session.flush()
        renderStatus()
        if (saved) refreshKeepingSelection()
        return saved
    }

    override fun close() {
        if (closed) return
        closed = true
        saveNow()
        autosave.stop()
    }

    private fun store(): NotesStore = repository.store()

    private fun buildLayout() {
        val filters = JPanel()
        filters.layout = BoxLayout(filters, BoxLayout.Y_AXIS)
        filters.add(searchField)
        filters.add(row(JLabel(Messages.text("notes.sort")), sortCombo))
        filters.add(row(JLabel(Messages.text("notes.tag")), tagCombo))
        filters.add(row(JLabel(Messages.text("notes.folder")), folderCombo))
        filters.add(row(trashToggle))
        val left = JPanel(BorderLayout())
        left.add(filters, BorderLayout.NORTH)
        left.add(JScrollPane(list), BorderLayout.CENTER)
        left.add(row(newButton, duplicateButton, deleteButton, restoreButton, purgeButton), BorderLayout.SOUTH)
        searchField.accessibleContext.accessibleName = Messages.text("notes.search")
        searchField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, Messages.text("notes.search"))
        val header = JPanel()
        header.layout = BoxLayout(header, BoxLayout.Y_AXIS)
        header.add(titleField)
        header.add(row(modeCombo, pinnedCheck, protectedCheck, colorCombo))
        header.add(row(JLabel(Messages.text("notes.tags")), tagsField, JLabel(Messages.text("notes.folder")), folderField))
        tagsField.columns = FIELD_COLUMNS
        folderField.columns = FIELD_COLUMNS
        titleField.accessibleContext.accessibleName = Messages.text("notes.title")
        tagsField.accessibleContext.accessibleName = Messages.text("notes.tags")
        folderField.accessibleContext.accessibleName = Messages.text("notes.folder")
        val right = JPanel(BorderLayout())
        right.add(header, BorderLayout.NORTH)
        right.add(body, BorderLayout.CENTER)
        right.add(
            row(sendButton, exportButton, importButton, backupButton, restoreBackupButton, retryButton, statusLabel),
            BorderLayout.SOUTH
        )
        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right)
        split.dividerLocation = LIST_WIDTH
        add(split, BorderLayout.CENTER)
        retryButton.isVisible = false
        modeCombo.renderer = ListCellRenderer { _, value, _, _, _ -> JLabel(Messages.text("notes.mode.${value.name.lowercase()}")) }
        val allLabel = ListCellRenderer<String> { _, value, _, _, _ -> JLabel(if (value == ALL) Messages.text("notes.all") else value) }
        tagCombo.renderer = allLabel
        folderCombo.renderer = allLabel
        sortCombo.renderer = ListCellRenderer { _, value, _, _, _ -> JLabel(Messages.text("notes.sort.${value.name.lowercase()}")) }
        colorCombo.renderer = ListCellRenderer { _, value, _, _, _ -> JLabel(Messages.text("notes.color.$value")) }
    }

    private fun wireListeners() {
        list.addListSelectionListener { event ->
            if (!event.valueIsAdjusting && !loading) select(list.selectedValue)
        }
        searchField.document.addDocumentListener(onChange { if (!loading) reload() })
        sortCombo.addActionListener { if (!loading) reload() }
        tagCombo.addActionListener { if (!loading) reload() }
        folderCombo.addActionListener { if (!loading) reload() }
        trashToggle.addActionListener {
            session.flush()
            reload()
            showNote(null)
        }
        titleField.document.addDocumentListener(onChange { edited { it.copy(title = titleField.text.ifBlank { Note.DEFAULT_TITLE }) } })
        tagsField.document.addDocumentListener(onChange { edited { it.copy(tags = tagsOf(tagsField.text)) } })
        folderField.document.addDocumentListener(onChange { edited { it.copy(folder = folderField.text.trim().ifEmpty { null }) } })
        editor.document.addDocumentListener(onChange {
            edited { it.copy(body = editor.text) }
            refreshAside()
        })
        modeCombo.addActionListener {
            edited { it.copy(mode = modeCombo.selectedItem as NoteMode) }
            applyMode()
        }
        pinnedCheck.addActionListener { edited { it.copy(pinned = pinnedCheck.isSelected) } }
        protectedCheck.addActionListener { edited { it.copy(protected = protectedCheck.isSelected) } }
        colorCombo.addActionListener { edited { it.copy(color = COLORS[colorCombo.selectedItem as String]) } }
        newButton.addActionListener { createNote() }
        duplicateButton.addActionListener { act { store ->
            session.note?.let { store.duplicate(it.id) }?.let { copy -> reload(copy.id) }
        } }
        deleteButton.addActionListener { confirmDelete() }
        restoreButton.addActionListener { act { store ->
            session.note?.let { store.restore(it.id) }
            session.discard()
            reload()
            showNote(null)
        } }
        purgeButton.addActionListener { confirmPurge() }
        retryButton.addActionListener { saveNow() }
        exportButton.addActionListener { exportNotes() }
        importButton.addActionListener { importNotes() }
        backupButton.addActionListener { backup() }
        restoreBackupButton.addActionListener { restoreBackup() }
    }

    private fun reload(select: UUID? = null) {
        loading = true
        try {
            val store = store()
            val tags = listOf(ALL) + store.tags()
            val folders = listOf(ALL) + store.folders()
            val tagChoice = tagCombo.selectedItem as String? ?: ALL
            val folderChoice = folderCombo.selectedItem as String? ?: ALL
            tagCombo.model = DefaultComboBoxModel(tags.toTypedArray()).also { it.selectedItem = tagChoice.takeIf { c -> c in tags } ?: ALL }
            folderCombo.model = DefaultComboBoxModel(folders.toTypedArray()).also { it.selectedItem = folderChoice.takeIf { c -> c in folders } ?: ALL }
            val term = searchField.text.trim()
            val notes = when {
                trashToggle.isSelected -> store.trash()
                term.isNotEmpty() -> store.search(term)
                else -> store.list(
                    NoteFilter(
                        tag = (tagCombo.selectedItem as String).takeIf { it != ALL },
                        folder = (folderCombo.selectedItem as String).takeIf { it != ALL }
                    ),
                    sortCombo.selectedItem as NoteSort
                )
            }
            val keep = select ?: session.note?.id
            listModel.clear()
            notes.forEach { listModel.addElement(it) }
            val index = notes.indexOfFirst { it.id == keep }
            if (index >= 0) list.selectedIndex = index
        } catch (failure: Exception) {
            fail(failure)
        } finally {
            loading = false
        }
        if (select != null) list.selectedValue?.let { select(it) }
        updateButtons()
    }

    private fun refreshKeepingSelection() {
        if (!trashToggle.isSelected) reload()
    }

    private fun select(summary: Note?) {
        val full = summary?.let { runCatching { store().get(it.id) }.getOrNull() }
        if (!session.open(full)) {
            renderStatus()
            reload()
            return
        }
        showNote(full)
    }

    private fun showNote(note: Note?) {
        loading = true
        try {
            val present = note != null
            val locked = note?.bodyWithheld == true
            titleField.text = note?.title.orEmpty()
            tagsField.text = note?.tags?.joinToString(", ").orEmpty()
            folderField.text = note?.folder.orEmpty()
            editor.text = if (locked) "" else note?.body.orEmpty()
            editor.caretPosition = 0
            modeCombo.selectedItem = note?.mode ?: NoteMode.PLAIN
            pinnedCheck.isSelected = note?.pinned == true
            protectedCheck.isSelected = note?.protected == true
            colorCombo.selectedItem = COLORS.entries.firstOrNull { it.value == note?.color }?.key ?: NONE
            val editable = present && !locked && !repository.readOnly && note?.trashed != true
            listOf(titleField, tagsField, folderField, editor).forEach { it.isEditable = editable }
            listOf(modeCombo, colorCombo, pinnedCheck, protectedCheck).forEach { it.isEnabled = editable }
            statusLabel.text = if (locked) Messages.text("notes.locked") else " "
        } finally {
            loading = false
        }
        applyMode()
        updateButtons()
    }

    private fun applyMode() {
        val mode = modeCombo.selectedItem as NoteMode
        aside.removeAll()
        when (mode) {
            NoteMode.MARKDOWN -> aside.add(JScrollPane(preview), BorderLayout.CENTER)
            NoteMode.CHECKLIST -> aside.add(JScrollPane(checklist), BorderLayout.CENTER)
            else -> Unit
        }
        val showAside = mode == NoteMode.MARKDOWN || mode == NoteMode.CHECKLIST
        body.rightComponent = if (showAside) aside else null
        if (showAside) body.dividerLocation = (body.width * ASIDE_SPLIT).toInt().coerceAtLeast(MIN_DIVIDER)
        refreshAside()
        body.revalidate()
        body.repaint()
    }

    private fun refreshAside() {
        when (modeCombo.selectedItem as NoteMode) {
            NoteMode.MARKDOWN -> preview.text = markdownHtml(editor.text)
            NoteMode.CHECKLIST -> rebuildChecklist()
            else -> Unit
        }
    }

    private fun rebuildChecklist() {
        checklist.removeAll()
        ChecklistModel.items(editor.text).forEach { item ->
            val box = JCheckBox(item.label, item.checked)
            box.isEnabled = editor.isEditable
            box.addActionListener { editor.text = ChecklistModel.toggle(editor.text, item.line) }
            checklist.add(box)
        }
        checklist.revalidate()
        checklist.repaint()
    }

    private fun edited(change: (Note) -> Note) {
        if (loading || session.note == null) return
        session.update(change)
        autosave.restart()
        renderStatus()
    }

    private fun createNote() {
        act { store ->
            if (!session.flush()) return@act
            trashToggle.isSelected = false
            val created = store.create()
            searchField.text = ""
            reload(created.id)
            titleField.requestFocusInWindow()
            titleField.selectAll()
        }
    }

    private fun confirmDelete() {
        val note = session.note ?: return
        val choice = DialogSupport.confirm(
            this, Messages.text("notes.delete.confirm", note.title), Messages.text("notes.delete"), JOptionPane.OK_CANCEL_OPTION
        )
        if (choice != JOptionPane.OK_OPTION) return
        act { store ->
            autosave.stop()
            session.discard()
            store.moveToTrash(note.id)
            reload()
            showNote(null)
        }
    }

    private fun confirmPurge() {
        val note = session.note ?: return
        val choice = DialogSupport.confirm(
            this, Messages.text("notes.purge.confirm", note.title), Messages.text("notes.purge"), JOptionPane.OK_CANCEL_OPTION
        )
        if (choice != JOptionPane.OK_OPTION) return
        act { store ->
            session.discard()
            store.purge(note.id)
            reload()
            showNote(null)
        }
    }

    private fun exportNotes() {
        val chooser = AppFileChooser()
        chooser.dialogTitle = Messages.text("notes.export")
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return
        val path = chooser.selectedFile.toPath()
        val ids = session.note?.takeIf { it.body != null }?.let { setOf(it.id) }
        act { store ->
            saveNow()
            val markdown = path.fileName.toString().lowercase().endsWith(".md")
            val exported = if (markdown) NotesTransfer.exportMarkdown(store, ids) else NotesTransfer.exportJson(store, ids)
            write(path, exported.text)
            statusLabel.text = Messages.text("notes.exported", exported.exported, exported.skipped)
        }
    }

    private fun importNotes() {
        val chooser = AppFileChooser()
        chooser.dialogTitle = Messages.text("notes.import")
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return
        val path = chooser.selectedFile.toPath()
        act { store ->
            val report = NotesTransfer.importAsNew(store, read(path))
            reload()
            statusLabel.text = Messages.text("notes.imported", report.imported)
        }
    }

    private fun backup() {
        val chooser = AppFileChooser()
        chooser.dialogTitle = Messages.text("notes.backup")
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return
        val path = chooser.selectedFile.toPath()
        act { store ->
            saveNow()
            val exported = NotesTransfer.backup(store)
            write(path, exported.text)
            statusLabel.text = Messages.text("notes.exported", exported.exported, exported.skipped)
        }
    }

    private fun restoreBackup() {
        val chooser = AppFileChooser()
        chooser.dialogTitle = Messages.text("notes.restoreBackup")
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return
        val path = chooser.selectedFile.toPath()
        act { store ->
            val text = read(path)
            val replacements = NotesTransfer.countReplacements(store, text)
            val choice = DialogSupport.confirm(
                this, Messages.text("notes.restore.confirm", replacements), Messages.text("notes.restoreBackup"),
                JOptionPane.OK_CANCEL_OPTION
            )
            if (choice != JOptionPane.OK_OPTION) return@act
            session.discard()
            val report = NotesTransfer.restore(store, text)
            reload()
            showNote(null)
            statusLabel.text = Messages.text("notes.restored", report.imported, report.replaced)
        }
    }

    private fun outgoing(): ForwardedOutput? {
        val text = editor.selectedText?.takeIf { it.isNotEmpty() } ?: editor.text
        if (text.isEmpty() || session.note?.bodyWithheld == true) return null
        return ForwardedOutput.Text(text, StandardCharsets.UTF_8.name())
    }

    private fun act(action: (NotesStore) -> Unit) {
        try {
            action(store())
        } catch (failure: Exception) {
            fail(failure)
        }
        updateButtons()
    }

    private fun fail(failure: Exception) {
        AppLogger.warn("component=notes error=${failure.javaClass.name}")
        statusLabel.text = Messages.text("notes.error", failure.message ?: failure.javaClass.simpleName)
        statusLabel.foreground = ERROR_COLOR
    }

    private fun renderStatus() {
        val error = session.error
        retryButton.isVisible = error != null
        if (error != null) {
            statusLabel.text = Messages.text("notes.saveFailed", error)
            statusLabel.foreground = ERROR_COLOR
        } else if (session.dirty) {
            statusLabel.text = Messages.text("notes.unsaved")
            statusLabel.foreground = null
        } else {
            statusLabel.text = if (repository.readOnly) readOnlyText() else " "
            statusLabel.foreground = null
        }
    }

    private fun applyReadOnly() {
        if (!repository.readOnly) return
        statusLabel.text = readOnlyText()
        listOf(newButton, importButton, restoreBackupButton).forEach { it.isEnabled = false }
        updateButtons()
    }

    private fun readOnlyText(): String = Messages.text("notes.readOnly", repository.readOnlyReason.orEmpty())

    private fun updateButtons() {
        val writable = !repository.readOnly
        val has = session.note != null
        val trashed = trashToggle.isSelected
        newButton.isEnabled = writable && !trashed
        duplicateButton.isEnabled = writable && has && !trashed && session.note?.bodyWithheld != true
        deleteButton.isEnabled = writable && has && !trashed
        restoreButton.isVisible = trashed
        purgeButton.isVisible = trashed
        restoreButton.isEnabled = writable && has
        purgeButton.isEnabled = writable && has
        deleteButton.isVisible = !trashed
        duplicateButton.isVisible = !trashed
        importButton.isEnabled = writable
        restoreBackupButton.isEnabled = writable
    }

    private fun render(source: JList<out Note>, note: Note, selected: Boolean): Component {
        val label = JLabel()
        label.isOpaque = true
        val term = searchField.text.trim()
        val pin = if (note.pinned) "\u2605 " else ""
        label.text = "<html>$pin${highlight(note.title, term)}${tagSuffix(note)}</html>"
        label.border = BorderFactory.createMatteBorder(0, COLOR_STRIP, 0, 0, colorOf(note.color) ?: source.background)
        label.background = if (selected) source.selectionBackground else source.background
        label.foreground = if (selected) source.selectionForeground else source.foreground
        return label
    }

    private fun tagSuffix(note: Note): String =
        if (note.tags.isEmpty()) "" else " <font color=\"gray\">${note.tags.joinToString(" ") { "#" + escape(it) }}</font>"

    private fun row(vararg components: Component): JPanel {
        val panel = JPanel(WrapLayout(FlowLayout.LEADING, GAP, GAP / 2))
        components.forEach { panel.add(it) }
        return panel
    }

    private fun onChange(action: () -> Unit): DocumentListener =
        object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent?) = action()
            override fun removeUpdate(event: DocumentEvent?) = action()
            override fun changedUpdate(event: DocumentEvent?) = action()
        }

    private fun write(path: Path, text: String) {
        Files.writeString(path, text, StandardCharsets.UTF_8)
    }

    private fun read(path: Path): String = Files.readString(path, StandardCharsets.UTF_8)

    companion object {
        const val AUTOSAVE_DELAY_MS = 1000
        private const val ALL = "*"
        private const val NONE = "none"
        private const val GAP = 6
        private const val FIELD_COLUMNS = 14
        private const val LIST_WIDTH = 260
        private const val COLOR_STRIP = 6
        private const val ASIDE_SPLIT = 0.6
        private const val MIN_DIVIDER = 200
        private val ERROR_COLOR = Color(0xC0, 0x30, 0x30)
        private val IMAGE_TAG = Regex("<img[^>]*>", RegexOption.IGNORE_CASE)
        private val parser = Parser.builder().build()
        private val renderer = HtmlRenderer.builder(MutableDataSet().set(HtmlRenderer.ESCAPE_HTML, true)).build()

        val COLORS: Map<String, String?> = linkedMapOf(
            NONE to null, "red" to "#D9534F", "orange" to "#F0AD4E", "yellow" to "#E6D04A",
            "green" to "#5CB85C", "blue" to "#4A90D9", "purple" to "#8E5CC0"
        )

        fun markdownHtml(markdown: String): String =
            "<html><body>" + IMAGE_TAG.replace(renderer.render(parser.parse(markdown)), "") + "</body></html>"

        fun tagsOf(text: String): Set<String> =
            text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

        fun escape(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        fun highlight(text: String, term: String): String {
            if (term.isEmpty()) return escape(text)
            val builder = StringBuilder()
            var from = 0
            while (true) {
                val at = text.indexOf(term, from, ignoreCase = true)
                if (at < 0) break
                builder.append(escape(text.substring(from, at)))
                builder.append("<b>").append(escape(text.substring(at, at + term.length))).append("</b>")
                from = at + term.length
            }
            return builder.append(escape(text.substring(from))).toString()
        }

        private fun colorOf(hex: String?): Color? = hex?.let { runCatching { Color.decode(it) }.getOrNull() }
    }
}
