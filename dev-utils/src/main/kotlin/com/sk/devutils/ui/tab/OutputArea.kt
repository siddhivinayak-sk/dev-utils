package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.editor.RichEditor
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.OutputKinds
import com.sk.devutils.util.spi.UtilityResult
import java.awt.CardLayout
import java.nio.charset.Charset
import javax.swing.JPanel

class OutputArea(
    val textOutput: RichEditor,
    val binaryOutput: BinaryOutputPanel
) : JPanel(CardLayout()) {
    private val cards = layout as CardLayout

    var showingBinary: Boolean = false
        private set

    init {
        getAccessibleContext().accessibleName = Messages.text("tab.output")
        add(textOutput, TEXT_CARD)
        add(binaryOutput, BINARY_CARD)
        cards.show(this, TEXT_CARD)
    }

    fun show(result: UtilityResult, charset: Charset) {
        if (result.outputKind == OutputKind.BINARY) {
            textOutput.clear()
            textOutput.syntaxStyle = result.outputSyntax
            binaryOutput.show(result)
            showingBinary = true
            cards.show(this, BINARY_CARD)
        } else {
            binaryOutput.clear()
            textOutput.loadBytes(result.output, charset)
            textOutput.syntaxStyle = result.outputSyntax
            showingBinary = false
            cards.show(this, TEXT_CARD)
        }
    }

    companion object {
        const val TEXT_CARD = "text"
        const val BINARY_CARD = "binary"
        private const val OUTPUT_SUFFIX = "-output"

        fun extensionOf(result: UtilityResult): String =
            result.fileExtension?.trim()?.trimStart('.')?.takeIf { it.isNotEmpty() } ?: OutputKinds.DEFAULT_BINARY_EXTENSION

        fun suggestedName(inputFileName: String?, utilityId: String, extension: String): String {
            val suffix = extension.trim().trimStart('.')
            val name = inputFileName?.trim()?.takeIf { it.isNotEmpty() }
            val stem = when {
                name == null -> utilityId + OUTPUT_SUFFIX
                name.lastIndexOf('.') > 0 -> name.substring(0, name.lastIndexOf('.'))
                else -> name
            }
            return if (suffix.isEmpty()) stem else "$stem.$suffix"
        }
    }
}
