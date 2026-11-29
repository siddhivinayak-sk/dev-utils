package com.sk.devutils.ui.diff

import com.sk.devutils.util.compare.DiffLineKind
import java.awt.Color

data class DiffPalette(
    val addedLine: Color,
    val addedEmphasis: Color,
    val removedLine: Color,
    val removedEmphasis: Color,
    val changedLine: Color,
    val changedEmphasis: Color,
    val fillerLine: Color,
    val currentMarker: Color
) {
    fun lineColor(kind: DiffLineKind?): Color? = when (kind) {
        null -> fillerLine
        DiffLineKind.EQUAL -> null
        DiffLineKind.ADDED -> addedLine
        DiffLineKind.REMOVED -> removedLine
        DiffLineKind.CHANGED -> changedLine
    }

    fun emphasisColor(kind: DiffLineKind?): Color? = when (kind) {
        DiffLineKind.ADDED -> addedEmphasis
        DiffLineKind.REMOVED -> removedEmphasis
        DiffLineKind.CHANGED -> changedEmphasis
        else -> null
    }

    companion object {
        val LIGHT: DiffPalette = DiffPalette(
            addedLine = Color(0xE6FFEC),
            addedEmphasis = Color(0xACF2BD),
            removedLine = Color(0xFFEBE9),
            removedEmphasis = Color(0xFFB8B3),
            changedLine = Color(0xE3EEFF),
            changedEmphasis = Color(0xA8C8FF),
            fillerLine = Color(0xF0F0F0),
            currentMarker = Color(0x3D7EFF)
        )
        val DARK: DiffPalette = DiffPalette(
            addedLine = Color(0x1F3A27),
            addedEmphasis = Color(0x2E6B40),
            removedLine = Color(0x45232A),
            removedEmphasis = Color(0x7D3240),
            changedLine = Color(0x1F3350),
            changedEmphasis = Color(0x30598F),
            fillerLine = Color(0x2A2A2C),
            currentMarker = Color(0x5C9BFF)
        )

        fun forDarkTheme(dark: Boolean): DiffPalette = if (dark) DARK else LIGHT
    }
}
