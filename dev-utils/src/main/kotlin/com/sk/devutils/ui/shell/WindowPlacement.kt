package com.sk.devutils.ui.shell

import com.sk.devutils.persist.SessionState
import com.sk.devutils.persist.WindowBounds

data class WindowState(val bounds: WindowBounds?, val maximized: Boolean)

object WindowPlacement {
    const val MIN_WIDTH: Int = 640
    const val MIN_HEIGHT: Int = 480
    const val DEFAULT_SCREEN_PERCENT: Int = 80

    fun place(saved: WindowBounds?, screens: List<WindowBounds>): WindowBounds? {
        val usable = screens.filter { it.width > 0 && it.height > 0 }
        if (usable.isEmpty()) return null
        if (saved == null || saved.width <= 0 || saved.height <= 0) return defaultBounds(usable.first())
        val best = usable.maxBy { overlapArea(saved, it) }
        if (overlapArea(saved, best) <= 0L) return defaultBounds(usable.first())
        return fit(saved, best)
    }

    fun defaultBounds(screen: WindowBounds): WindowBounds {
        val width = fitSize(screen.width * DEFAULT_SCREEN_PERCENT / 100, MIN_WIDTH, screen.width)
        val height = fitSize(screen.height * DEFAULT_SCREEN_PERCENT / 100, MIN_HEIGHT, screen.height)
        return WindowBounds(
            screen.x + (screen.width - width) / 2,
            screen.y + (screen.height - height) / 2,
            width,
            height
        )
    }

    fun fit(bounds: WindowBounds, screen: WindowBounds): WindowBounds {
        val width = fitSize(bounds.width, MIN_WIDTH, screen.width)
        val height = fitSize(bounds.height, MIN_HEIGHT, screen.height)
        val x = bounds.x.coerceIn(screen.x, screen.x + screen.width - width)
        val y = bounds.y.coerceIn(screen.y, screen.y + screen.height - height)
        return WindowBounds(x, y, width, height)
    }

    fun overlapArea(first: WindowBounds, second: WindowBounds): Long {
        val width = minOf(first.x.toLong() + first.width, second.x.toLong() + second.width) - maxOf(first.x, second.x)
        val height = minOf(first.y.toLong() + first.height, second.y.toLong() + second.height) - maxOf(first.y, second.y)
        return if (width <= 0 || height <= 0) 0L else width * height
    }

    fun stateOf(session: SessionState): WindowState = WindowState(session.windowBounds, session.windowMaximized)

    fun applyTo(session: SessionState, window: WindowState): SessionState =
        session.copy(windowBounds = window.bounds ?: session.windowBounds, windowMaximized = window.maximized)

    private fun fitSize(requested: Int, minimum: Int, available: Int): Int =
        requested.coerceIn(minOf(minimum, available), available)
}
