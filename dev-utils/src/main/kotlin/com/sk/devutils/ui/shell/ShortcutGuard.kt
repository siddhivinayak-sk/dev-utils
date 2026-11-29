package com.sk.devutils.ui.shell

import java.awt.Component
import java.awt.Container
import javax.swing.JComponent
import javax.swing.KeyStroke

object ShortcutGuard {
    const val NO_ACTION: String = "none"

    private val conditions = intArrayOf(JComponent.WHEN_FOCUSED, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)

    fun release(root: Component, strokes: Collection<KeyStroke>) {
        if (strokes.isEmpty()) return
        val pending = ArrayDeque<Component>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val component = pending.removeFirst()
            if (component is JComponent) releaseOn(component, strokes)
            if (component is Container) component.components.forEach(pending::add)
        }
    }

    private fun releaseOn(component: JComponent, strokes: Collection<KeyStroke>) {
        conditions.forEach { condition ->
            val map = component.getInputMap(condition) ?: return@forEach
            strokes.forEach { stroke ->
                val bound = map.get(stroke)
                if (bound != null && bound != NO_ACTION) map.put(stroke, NO_ACTION)
            }
        }
    }
}
