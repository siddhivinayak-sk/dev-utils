package com.sk.devutils.ui.catalog

import com.sk.devutils.i18n.Messages
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer
import javax.swing.UIManager

internal class PaletteEntryRenderer : ListCellRenderer<PaletteEntry> {
    private val panel = JPanel(BorderLayout())
    private val lines = JPanel()
    private val name = JLabel()
    private val detail = JLabel()
    private val star = StarIcon()
    private val blank = StarIcon(visible = false)

    init {
        panel.border = BorderFactory.createEmptyBorder(GAP, GAP * 2, GAP, GAP * 2)
        lines.layout = BoxLayout(lines, BoxLayout.Y_AXIS)
        lines.isOpaque = false
        name.iconTextGap = GAP
        name.alignmentX = Component.LEFT_ALIGNMENT
        detail.alignmentX = Component.LEFT_ALIGNMENT
        lines.add(name)
        lines.add(detail)
        panel.add(lines, BorderLayout.CENTER)
    }

    override fun getListCellRendererComponent(
        list: JList<out PaletteEntry>,
        value: PaletteEntry?,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean
    ): Component {
        val title = value?.displayName.orEmpty()
        val subtitle = value?.let(::detailOf).orEmpty()
        name.text = title
        detail.text = subtitle
        name.icon = if ((value as? PaletteEntry.UtilityEntry)?.favorite == true) star else blank
        panel.accessibleContext.accessibleName = accessibleNameOf(title, subtitle)
        panel.background = if (isSelected) list.selectionBackground else list.background
        name.foreground = if (isSelected) list.selectionForeground else list.foreground
        detail.foreground = if (isSelected) list.selectionForeground else dimmed(list)
        name.font = list.font.deriveFont(Font.BOLD)
        detail.font = list.font.deriveFont(Font.PLAIN, list.font.size2D * DETAIL_SCALE)
        panel.isOpaque = true
        return panel
    }

    private fun dimmed(list: JList<*>): Color =
        UIManager.getColor("Label.disabledForeground") ?: list.foreground

    companion object {
        private const val GAP = 4
        private const val DETAIL_SCALE = 0.85f

        fun detailOf(entry: PaletteEntry): String = when (entry) {
            is PaletteEntry.UtilityEntry -> {
                val descriptor = entry.utility.descriptor
                val category = CatalogFilterModel.categoryLabel(descriptor.category)
                if (descriptor.summary.isBlank()) category else Messages.text("palette.entry.detail", category, descriptor.summary)
            }
            is PaletteEntry.ActionEntry ->
                entry.action.shortcutText?.takeIf { it.isNotBlank() } ?: Messages.text("palette.action")
            is PaletteEntry.HelpEntry -> Messages.text("palette.help.detail")
            is PaletteEntry.PresetEntry -> {
                val label = Messages.text("palette.preset")
                val description = entry.summary.preset.description
                if (description.isNullOrBlank()) label else Messages.text("palette.entry.detail", label, description)
            }
        }

        fun accessibleNameOf(title: String, detail: String): String =
            if (detail.isBlank()) title else Messages.text("palette.entry.accessible", title, detail)
    }
}
