package com.sk.devutils.ui.catalog

import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Polygon
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.UIManager
import kotlin.math.cos
import kotlin.math.sin

class StarIcon(private val size: Int = DEFAULT_SIZE, private val visible: Boolean = true) : Icon {

    override fun getIconWidth(): Int = size

    override fun getIconHeight(): Int = size

    override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
        if (!visible) return
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = starColor()
            g.fillPolygon(star(x, y))
        } finally {
            g.dispose()
        }
    }

    private fun star(x: Int, y: Int): Polygon {
        val polygon = Polygon()
        val center = size / 2.0
        val outer = size / 2.0
        val inner = outer * INNER_RATIO
        for (point in 0 until POINTS * 2) {
            val radius = if (point % 2 == 0) outer else inner
            val angle = Math.PI * point / POINTS - Math.PI / 2
            polygon.addPoint(
                (x + center + radius * cos(angle)).toInt(),
                (y + center + radius * sin(angle)).toInt()
            )
        }
        return polygon
    }

    private fun starColor(): Color =
        UIManager.getColor("Actions.Yellow") ?: FALLBACK_COLOR

    private companion object {
        const val DEFAULT_SIZE = 14
        const val POINTS = 5
        const val INNER_RATIO = 0.45
        val FALLBACK_COLOR = Color(0xE0, 0xA8, 0x00)
    }
}
