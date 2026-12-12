package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.diff.DiffViewMode
import com.sk.devutils.ui.diff.DiffViewer
import com.sk.devutils.ui.settings.AppearanceService
import com.sk.devutils.ui.time.TimeZoneTimelinePanel
import com.sk.devutils.util.compare.TextCompareTool
import com.sk.devutils.util.spi.PreviewModel
import java.awt.BorderLayout
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.util.Hashtable
import javax.imageio.ImageIO
import javax.swing.ImageIcon
import javax.swing.JComponent
import javax.swing.JEditorPane
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTable
import javax.swing.JTree
import javax.swing.SwingConstants
import javax.swing.table.DefaultTableModel
import javax.swing.text.html.HTMLEditorKit
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

object PreviewHtml {
    private val CONTAINER_ELEMENTS = listOf("frameset", "iframe", "object", "applet", "script", "style")
    private val BLOCKED_ELEMENTS = CONTAINER_ELEMENTS + listOf("link", "base", "meta", "frame", "embed", "input")
    private val BLOCKED_ATTRIBUTES = listOf("style", "background")
    private val containerPatterns = CONTAINER_ELEMENTS.map {
        Regex("<\\s*$it\\b[^>]*>.*?<\\s*/\\s*$it\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    }
    private val tagPatterns = BLOCKED_ELEMENTS.map { Regex("<\\s*/?\\s*$it\\b[^>]*>", RegexOption.IGNORE_CASE) }
    private val attributePatterns = BLOCKED_ATTRIBUTES.map {
        Regex("\\s$it\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)", RegexOption.IGNORE_CASE)
    }

    fun sanitize(html: String): String {
        var result = html
        containerPatterns.forEach { result = it.replace(result, "") }
        tagPatterns.forEach { result = it.replace(result, "") }
        attributePatterns.forEach { result = it.replace(result, "") }
        return result
    }
}

class RenderedPreview(val component: JComponent, private val disposer: () -> Unit = {}) : AutoCloseable {
    override fun close() = disposer()
}

class PreviewRenderer(private val appearanceService: AppearanceService?) {
    fun render(
        preview: PreviewModel,
        primaryText: String,
        secondaryText: String?,
        options: Map<String, String> = emptyMap()
    ): RenderedPreview = when (preview) {
        is PreviewModel.Image -> RenderedPreview(image(preview))
        is PreviewModel.ImageComparison -> RenderedPreview(ImageComparePanel(preview))
        is PreviewModel.HtmlDocument -> RenderedPreview(html(preview))
        is PreviewModel.KeyValueTable -> RenderedPreview(table(preview))
        is PreviewModel.TimeZoneTimeline -> RenderedPreview(
            JSplitPane(JSplitPane.VERTICAL_SPLIT, TimeZoneTimelinePanel(preview), tableOf(preview.rows)).apply {
                resizeWeight = 0.7
            }
        )
        is PreviewModel.Table -> RenderedPreview(columns(preview))
        is PreviewModel.GroupedLists -> RenderedPreview(groups(preview))
        is PreviewModel.DiffResult -> diff(preview, primaryText, secondaryText, options)
    }

    fun details(
        utilityId: String,
        details: Map<String, String>,
        copySink: (String) -> Unit = { DetailsPanel.copyToSystemClipboard(it) },
        onCopied: (String) -> Unit = {}
    ): DetailsPanel = DetailsPanel(utilityId, details, copySink, onCopied)

    private fun image(preview: PreviewModel.Image): JComponent {
        val image = ImageIO.read(ByteArrayInputStream(preview.pngBytes))
            ?: throw IllegalArgumentException("The preview image could not be decoded")
        val label = JLabel(ImageIcon(image))
        label.horizontalAlignment = SwingConstants.CENTER
        val caption = JLabel(
            Messages.text("preview.image.caption", preview.width.toString(), preview.height.toString(), preview.format)
        )
        val panel = JPanel(BorderLayout())
        panel.add(JScrollPane(label), BorderLayout.CENTER)
        panel.add(caption, BorderLayout.SOUTH)
        return panel
    }

    private fun html(preview: PreviewModel.HtmlDocument): JComponent {
        val kit = HTMLEditorKit().apply { isAutoFormSubmission = false }
        val document = kit.createDefaultDocument()
        document.putProperty(IMAGE_CACHE_PROPERTY, Hashtable<Any, Any>())
        kit.read(StringReader(PreviewHtml.sanitize(preview.html)), document, 0)
        val pane = JEditorPane()
        pane.isEditable = false
        pane.editorKit = kit
        pane.document = document
        pane.caretPosition = 0
        return JScrollPane(pane)
    }

    private fun table(preview: PreviewModel.KeyValueTable): JComponent = tableOf(preview.rows)

    private fun tableOf(rows: List<Pair<String, String>>): JComponent {
        val model = object : DefaultTableModel(
            arrayOf<Any>(Messages.text("details.key"), Messages.text("details.value")),
            0
        ) {
            override fun isCellEditable(row: Int, column: Int): Boolean = false
        }
        rows.forEach { (key, value) -> model.addRow(arrayOf<Any>(key, value)) }
        val table = JTable(model)
        table.autoCreateRowSorter = true
        return JScrollPane(table)
    }

    private fun columns(preview: PreviewModel.Table): JComponent {
        val model = object : DefaultTableModel(preview.headers.toTypedArray<Any>(), 0) {
            override fun isCellEditable(row: Int, column: Int): Boolean = false
        }
        preview.rows.forEach { model.addRow(it.toTypedArray<Any>()) }
        val table = JTable(model)
        table.autoCreateRowSorter = true
        return JScrollPane(table)
    }

    private fun groups(preview: PreviewModel.GroupedLists): JComponent {
        val root = DefaultMutableTreeNode()
        for ((group, items) in preview.groups) {
            val node = DefaultMutableTreeNode(Messages.text("preview.group", group, items.size.toString()))
            items.forEach { node.add(DefaultMutableTreeNode(it)) }
            root.add(node)
        }
        val tree = JTree(DefaultTreeModel(root))
        tree.isRootVisible = false
        tree.showsRootHandles = true
        var row = 0
        while (row < tree.rowCount) {
            tree.expandRow(row)
            row++
        }
        return JScrollPane(tree)
    }

    private fun diff(
        preview: PreviewModel.DiffResult,
        primaryText: String,
        secondaryText: String?,
        options: Map<String, String>
    ): RenderedPreview {
        if (secondaryText == null) {
            val counts = Messages.text(
                "diff.counts",
                preview.added.toString(),
                preview.removed.toString(),
                preview.changed.toString()
            )
            return RenderedPreview(JLabel(counts))
        }
        val viewer = DiffViewer(appearanceService)
        viewer.options = TextCompareTool.diffOptionsOf(options)
        viewer.viewMode = when (TextCompareTool.viewOf(options)) {
            TextCompareTool.View.SIDE_BY_SIDE -> DiffViewMode.SIDE_BY_SIDE
            TextCompareTool.View.INLINE -> DiffViewMode.INLINE
        }
        viewer.compare(primaryText, secondaryText)
        return RenderedPreview(viewer) { viewer.close() }
    }

    private companion object {
        const val IMAGE_CACHE_PROPERTY = "imageCache"
    }
}
