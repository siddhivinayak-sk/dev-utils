package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.UtilityExample
import javax.swing.JComponent

fun interface UtilityExampleTarget {
    fun loadExample(example: UtilityExample): Boolean
}

fun interface UtilityPanelFactory {

    fun create(utilityId: String): JComponent?

    companion object {
        val NONE: UtilityPanelFactory = UtilityPanelFactory { null }
    }
}
