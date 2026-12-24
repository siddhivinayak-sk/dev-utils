package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.http.HttpAuth
import java.awt.FlowLayout
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JTextField

internal class HttpEdgeGridPanel : JPanel(WrapLayout(FlowLayout.LEFT)) {
    private val clientToken = password("http.edgegrid.clientToken")
    private val clientSecret = password("http.edgegrid.clientSecret")
    private val accessToken = password("http.edgegrid.accessToken")
    private val headers = field("http.edgegrid.headers", 18)
    private val maxBody = field("http.edgegrid.maxBody", 8).apply { text = "131072" }

    init {
        add(clientToken)
        add(clientSecret)
        add(accessToken)
        add(headers)
        add(maxBody)
    }

    fun show(auth: HttpAuth.EdgeGrid) {
        clientToken.text = auth.clientToken
        clientSecret.text = auth.clientSecret
        accessToken.text = auth.accessToken
        headers.text = auth.headersToSign.joinToString(", ")
        maxBody.text = auth.maxBodyBytes.toString()
    }

    fun auth(): HttpAuth.EdgeGrid {
        val maximum = maxBody.text.trim().toIntOrNull()
        require(maximum != null && maximum >= 0) { Messages.text("http.edgegrid.invalidMaxBody") }
        return HttpAuth.EdgeGrid(
            String(clientToken.password), String(clientSecret.password), String(accessToken.password),
            headers.text.split(',').map(String::trim).filter(String::isNotEmpty), maximum
        )
    }

    fun reveal(enabled: Boolean) {
        val echo = if (enabled) 0.toChar() else '\u2022'
        listOf(clientToken, clientSecret, accessToken).forEach { it.echoChar = echo }
    }

    private fun field(key: String, columns: Int): JTextField = JTextField(columns).also { setup(it, key) }

    private fun password(key: String): JPasswordField = JPasswordField(16).also { setup(it, key) }

    private fun setup(field: JTextField, key: String) {
        val label = Messages.text(key)
        field.putClientProperty("JTextField.placeholderText", label)
        field.accessibleContext.accessibleName = label
    }
}
