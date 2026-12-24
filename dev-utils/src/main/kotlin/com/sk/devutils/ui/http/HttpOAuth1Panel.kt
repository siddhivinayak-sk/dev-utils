package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.http.HttpAuth
import java.awt.FlowLayout
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JTextField

internal class HttpOAuth1Panel : JPanel(WrapLayout(FlowLayout.LEFT)) {
    private val consumerKey = field("http.oauth1.consumerKey")
    private val consumerSecret = password("http.oauth1.consumerSecret")
    private val token = password("http.oauth1.token")
    private val tokenSecret = password("http.oauth1.tokenSecret")
    private val signature = JComboBox(arrayOf("HMAC-SHA1", "HMAC-SHA256", "PLAINTEXT"))

    init {
        signature.isEditable = true
        signature.accessibleContext.accessibleName = Messages.text("http.oauth1.signature")
        add(consumerKey)
        add(consumerSecret)
        add(token)
        add(tokenSecret)
        add(JLabel(Messages.text("http.oauth1.signature")))
        add(signature)
    }

    fun show(auth: HttpAuth.OAuth1) {
        consumerKey.text = auth.consumerKey
        consumerSecret.text = auth.consumerSecret
        token.text = auth.token
        tokenSecret.text = auth.tokenSecret
        signature.selectedItem = auth.signatureMethod
    }

    fun auth(): HttpAuth.OAuth1 = HttpAuth.OAuth1(
        consumerKey.text, String(consumerSecret.password), String(token.password), String(tokenSecret.password),
        signature.editor.item?.toString()?.trim().orEmpty()
    )

    fun reveal(enabled: Boolean) {
        val echo = if (enabled) 0.toChar() else ECHO
        listOf(consumerSecret, token, tokenSecret).forEach { it.echoChar = echo }
    }

    private fun field(key: String): JTextField = JTextField(16).also { setup(it, key) }

    private fun password(key: String): JPasswordField = JPasswordField(16).also {
        setup(it, key)
        it.echoChar = ECHO
    }

    private fun setup(field: JTextField, key: String) {
        val label = Messages.text(key)
        field.putClientProperty("JTextField.placeholderText", label)
        field.accessibleContext.accessibleName = label
    }

    companion object {
        private const val ECHO = '\u2022'
    }
}
