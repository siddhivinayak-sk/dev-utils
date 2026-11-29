package com.sk.devutils.ui.tab

import com.formdev.flatlaf.FlatClientProperties
import com.sk.devutils.i18n.Messages
import java.awt.BorderLayout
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

    var form: OptionForm? = null
        private set

    init {
        titleLabel.putClientProperty(FlatClientProperties.STYLE, "font: bold")
        resetButton.toolTipText = Messages.text("option.reset.tooltip")
        resetButton.accessibleContext.accessibleName = Messages.text("option.reset")
        resetButton.accessibleContext.accessibleDescription = Messages.text("option.reset.tooltip")
        resetButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON)
        resetButton.addActionListener { form?.resetToDefaults() }
        resetButton.isEnabled = false
        val header = JPanel(BorderLayout(GAP, 0)).apply {
            isOpaque = false
            border = BorderFactory.createEmptyBorder(0, GAP, GAP, 0)
            add(titleLabel, BorderLayout.WEST)
            add(resetButton, BorderLayout.EAST)
        }
        add(header, BorderLayout.NORTH)
        val frame = UIManager.getBorder("TitledBorder.border") ?: BorderFactory.createEtchedBorder()
        border = BorderFactory.createCompoundBorder(frame, BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP))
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
    }
}
