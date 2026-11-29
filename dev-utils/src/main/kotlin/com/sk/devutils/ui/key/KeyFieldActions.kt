package com.sk.devutils.ui.key

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.tab.SecretBlockField
import com.sk.devutils.util.crypto.KeyFieldContext
import com.sk.devutils.util.crypto.KeyFieldSource
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.Utility
import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.Action

class KeyFieldActions(
    private val utility: Utility?,
    private val presenter: KeyGeneratorPresenter = KeyGeneratorDialog
) : (SecretBlockField) -> List<Action> {

    override fun invoke(field: SecretBlockField): List<Action> {
        if (field.option.fileLoad != FileLoad.KEY) return emptyList()
        return listOf(generateAction(field))
    }

    fun contextFor(field: SecretBlockField): KeyFieldContext =
        (utility as? KeyFieldSource)?.keyFieldContext(field.option.key, field.formValues()) ?: KeyFieldContext.ANY

    fun generate(field: SecretBlockField) {
        val text = presenter.show(field, contextFor(field)) ?: return
        field.replaceText(text)
    }

    private fun generateAction(field: SecretBlockField): Action =
        object : AbstractAction(Messages.text(GENERATE_KEY)) {
            init {
                putValue(SHORT_DESCRIPTION, Messages.text("$GENERATE_KEY.tooltip"))
                putValue(SecretBlockField.ACCESSIBLE_NAME, Messages.text("$GENERATE_KEY.accessible", field.option.label))
            }

            override fun actionPerformed(event: ActionEvent?) = generate(field)
        }

    private companion object {
        const val GENERATE_KEY = "option.key.generate"
    }
}
