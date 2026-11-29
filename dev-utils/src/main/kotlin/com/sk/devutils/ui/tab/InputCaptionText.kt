package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.UtilityDescriptor

object InputCaptionText {

    fun primary(descriptor: UtilityDescriptor): String =
        Messages.textOrNull(descriptor.inputCaptions.primaryKey) ?: Messages.text(InputCaptions.DEFAULT.primaryKey)

    fun secondary(descriptor: UtilityDescriptor): String =
        descriptor.inputCaptions.secondaryKey?.let { Messages.textOrNull(it) }
            ?: Messages.text(requireNotNull(InputCaptions.DEFAULT.secondaryKey))

    fun primaryPlaceholder(descriptor: UtilityDescriptor): String =
        descriptor.inputCaptions.primaryPlaceholderKey?.let { Messages.textOrNull(it) }
            ?: Messages.textOrNull("utility.${descriptor.id}.input.placeholder")
            ?: Messages.textOrNull("$GENERIC_PRIMARY.${descriptor.inputKind.name}")
            ?: Messages.text("$GENERIC_PRIMARY.${InputKind.TEXT.name}")

    fun secondaryPlaceholder(descriptor: UtilityDescriptor): String =
        descriptor.inputCaptions.secondaryPlaceholderKey?.let { Messages.textOrNull(it) }
            ?: Messages.textOrNull("utility.${descriptor.id}.input.secondary.placeholder")
            ?: Messages.text(GENERIC_SECONDARY)

    private const val GENERIC_PRIMARY = "tab.input.placeholder"
    private const val GENERIC_SECONDARY = "tab.input.secondary.placeholder"
}
