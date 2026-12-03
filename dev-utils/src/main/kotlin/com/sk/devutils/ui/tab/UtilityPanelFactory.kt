package com.sk.devutils.ui.tab

import javax.swing.JComponent

fun interface UtilityPanelFactory {

    fun create(utilityId: String): JComponent?

    companion object {
        val NONE: UtilityPanelFactory = UtilityPanelFactory { null }
    }
}
