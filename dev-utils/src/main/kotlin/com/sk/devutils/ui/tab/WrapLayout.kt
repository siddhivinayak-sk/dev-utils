package com.sk.devutils.ui.tab

import java.awt.Container
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.JComponent
import javax.swing.SwingUtilities

class WrapLayout(align: Int = LEADING, hgap: Int = DEFAULT_GAP, vgap: Int = DEFAULT_GAP) : FlowLayout(align, hgap, vgap) {
    private var laidOutWidth = UNSET

    override fun preferredLayoutSize(target: Container): Dimension = layoutSize(target, preferred = true)

    override fun layoutContainer(target: Container) {
        super.layoutContainer(target)
        val width = target.width
        if (width == laidOutWidth) return
        laidOutWidth = width
        if (target is JComponent) SwingUtilities.invokeLater { target.revalidate() }
    }

    override fun minimumLayoutSize(target: Container): Dimension {
        val insets = target.insets
        var width = 0
        var height = 0
        synchronized(target.treeLock) {
            for (index in 0 until target.componentCount) {
                val component = target.getComponent(index)
                if (!component.isVisible) continue
                val size = component.minimumSize
                width = maxOf(width, size.width)
                height = maxOf(height, size.height)
            }
        }
        return Dimension(width + insets.left + insets.right + hgap * 2, height + insets.top + insets.bottom + vgap * 2)
    }

    private fun layoutSize(target: Container, preferred: Boolean): Dimension = synchronized(target.treeLock) {
        val insets = target.insets
        val available = availableWidth(target)
        val maxRowWidth = if (available <= 0) Int.MAX_VALUE else available - insets.left - insets.right - hgap * 2
        var width = 0
        var height = 0
        var rowWidth = 0
        var rowHeight = 0
        for (index in 0 until target.componentCount) {
            val component = target.getComponent(index)
            if (!component.isVisible) continue
            val size = if (preferred) component.preferredSize else component.minimumSize
            if (rowWidth > 0 && rowWidth + hgap + size.width > maxRowWidth) {
                width = maxOf(width, rowWidth)
                height += rowHeight + vgap
                rowWidth = 0
                rowHeight = 0
            }
            if (rowWidth > 0) rowWidth += hgap
            rowWidth += size.width
            rowHeight = maxOf(rowHeight, size.height)
        }
        width = maxOf(width, rowWidth)
        height += rowHeight
        Dimension(width + insets.left + insets.right + hgap * 2, height + insets.top + insets.bottom + vgap * 2)
    }

    private fun availableWidth(target: Container): Int {
        var container: Container? = target
        while (container != null) {
            if (container.width > 0) return container.width
            container = container.parent
        }
        return 0
    }

    private companion object {
        const val DEFAULT_GAP = 5
        const val UNSET = -1
    }
}
