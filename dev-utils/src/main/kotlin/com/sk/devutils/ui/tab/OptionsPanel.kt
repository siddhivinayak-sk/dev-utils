package com.sk.devutils.ui.tab

import com.formdev.flatlaf.FlatClientProperties
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.UIManager

class OptionsPanel(title: String) : JPanel(BorderLayout()) {
    private var content: JComponent? = null

    val titleLabel = JLabel(title)
    val resetButton = JButton(Messages.text("option.reset"))
    private val header = JPanel(BorderLayout(GAP, 0))

    var form: OptionForm? = null
        private set

    init {
        titleLabel.putClientProperty(FlatClientProperties.STYLE, "font: bold")
        resetButton.toolTipText = Messages.text("option.reset.tooltip")
        resetButton.accessibleContext.accessibleName = Messages.text("option.reset")
        resetButton.accessibleContext.accessibleDescription = Messages.text("option.reset.tooltip")
        ActionButtons.configure(resetButton, ActionIcons.RESET)
        resetButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON)
        resetButton.addActionListener { form?.resetToDefaults() }
        resetButton.isEnabled = false
        header.isOpaque = false
        header.border = BorderFactory.createEmptyBorder(0, GAP, GAP, 0)
        header.add(titleLabel, BorderLayout.WEST)
        header.add(resetButton, BorderLayout.EAST)
        add(header, BorderLayout.NORTH)
        val frame = UIManager.getBorder("TitledBorder.border") ?: BorderFactory.createEtchedBorder()
        border = BorderFactory.createCompoundBorder(frame, BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP))
    }

    override fun getMinimumSize(): Dimension {
        if (isMinimumSizeSet) return super.getMinimumSize()
        val fields = form?.minimumSize?.width ?: return super.getMinimumSize()
        val scrollBar = UIManager.getInt("ScrollBar.width").takeIf { it > 0 } ?: DEFAULT_SCROLL_BAR_WIDTH
        val outer = insets.left + insets.right
        return Dimension(maxOf(fields + scrollBar, header.minimumSize.width) + outer, super.getMinimumSize().height)
    }

    override fun getPreferredSize(): Dimension {
        if (isPreferredSizeSet) return super.getPreferredSize()
        val preferred = super.getPreferredSize()
        return Dimension(preferred.width.coerceIn(minimumSize.width, maxOf(minimumSize.width, MAX_PREFERRED_WIDTH)), preferred.height)
    }

    fun setContent(component: JComponent, form: OptionForm?) {
        content?.let { remove(it) }
        content = component
        this.form = form
        resetButton.isEnabled = form?.hasOptions == true
        add(component, BorderLayout.CENTER)
        revalidate()
        repaint()
    }

    private companion object {
        const val GAP = 4
        const val DEFAULT_SCROLL_BAR_WIDTH = 12
        const val MAX_PREFERRED_WIDTH = 520
    }
}
