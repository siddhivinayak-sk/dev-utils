package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import java.awt.BorderLayout
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

class CaptionedEditor(
    val caption: String,
    content: JComponent,
    labelTarget: JComponent,
    onOpen: () -> Unit
) : JPanel(BorderLayout()) {

    val captionLabel = JLabel(caption)
    val openButton = JButton(Messages.text("tab.input.open"))

    init {
        captionLabel.putClientProperty(STYLE_CLASS, CAPTION_STYLE)
        captionLabel.labelFor = labelTarget
        labelTarget.accessibleContext.accessibleName = caption
        captionLabel.accessibleContext.accessibleName = caption
        val openDescription = Messages.text("tab.input.open.accessible", caption)
        openButton.toolTipText = openDescription
        openButton.accessibleContext.accessibleName = openDescription
        openButton.addActionListener { onOpen() }
        val header = JPanel(BorderLayout(GAP, 0))
        header.border = BorderFactory.createEmptyBorder(GAP / 2, GAP, GAP / 2, GAP)
        header.add(captionLabel, BorderLayout.CENTER)
        header.add(openButton, BorderLayout.EAST)
        add(header, BorderLayout.NORTH)
        add(content, BorderLayout.CENTER)
    }

    private companion object {
        const val STYLE_CLASS = "FlatLaf.styleClass"
        const val CAPTION_STYLE = "h4"
        const val GAP = 6
    }
}
