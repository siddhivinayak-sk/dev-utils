package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Humanize
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.UtilityOption
import java.awt.Component
import java.util.Locale
import javax.swing.JList
import javax.swing.plaf.basic.BasicComboBoxRenderer

object OptionLabels {

    fun valueKey(utilityId: String, optionKey: String, value: String): String =
        "utility.$utilityId.option.$optionKey.value.$value"

    fun helpKey(utilityId: String, optionKey: String): String = "utility.$utilityId.option.$optionKey.help"

    fun choice(
        utilityId: String?,
        option: UtilityOption,
        value: String,
        locale: Locale = Messages.activeLocale
    ): String {
        val custom = utilityId?.let { Messages.textOrNull(locale, valueKey(it, option.key, value)) }
        if (custom != null) return custom
        val shared = sharedValueKey(option, value)?.let { Messages.textOrNull(locale, it) }
        if (shared != null) return shared
        return if (usesRawLabels(option)) value else Humanize.enumValue(value)
    }

    fun sharedValueKey(option: UtilityOption, value: String): String? =
        (option as? UtilityOption.Choice)?.valueLabelPrefix?.let { "$it.$value" }

    fun help(utilityId: String?, option: UtilityOption, locale: Locale = Messages.activeLocale): String? =
        utilityId?.let { Messages.textOrNull(locale, helpKey(it, option.key)) }?.takeIf { it.isNotBlank() }

    private fun usesRawLabels(option: UtilityOption): Boolean = when (option) {
        is UtilityOption.Choice -> option.rawLabels
        is UtilityOption.MultiChoice -> option.rawLabels
        else -> false
    }
}

internal class ChoiceCellRenderer(private val labelOf: (String) -> String) : BasicComboBoxRenderer() {

    override fun getListCellRendererComponent(
        list: JList<*>?,
        value: Any?,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean
    ): Component {
        val shown = (value as? String)?.let(labelOf) ?: value
        return super.getListCellRendererComponent(list, shown, index, isSelected, cellHasFocus)
    }
}
