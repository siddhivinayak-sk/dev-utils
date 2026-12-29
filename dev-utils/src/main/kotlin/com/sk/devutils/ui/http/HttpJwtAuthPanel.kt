package com.sk.devutils.ui.http

import com.fasterxml.jackson.core.JsonProcessingException
import com.sk.cryptoutils.crypto.jose.JwtService
import com.sk.cryptoutils.crypto.key.KeyLoadHints
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.http.HttpAuth
import com.sk.devutils.util.http.HttpModelJson
import java.awt.FlowLayout
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Paths
import java.util.Base64
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JTextField

internal class HttpJwtAuthPanel : JPanel(WrapLayout(FlowLayout.LEFT)) {
    private val algorithm = JComboBox(JwtService.SIGN_ALGORITHMS.toTypedArray())
    private val issuer = field("http.jwt.issuer")
    private val subject = field("http.jwt.subject")
    private val audience = field("http.jwt.audience", 18)
    private val expires = field("http.jwt.expires")
    private val keyId = field("http.jwt.keyId")
    private val claims = field("http.jwt.claims", 24)
    private val secret = password("http.jwt.secret")
    private val base64 = JCheckBox(Messages.text("http.jwt.base64"))
    private val keyFile = field("http.jwt.keyFile", 18)
    private val filePassword = password("http.jwt.filePassword")
    private val loaded = JLabel()
    private var existingKey: KeyMaterial? = null

    init {
        algorithm.isEditable = true
        algorithm.accessibleContext.accessibleName = Messages.text("http.jwt.algorithm")
        add(JLabel(Messages.text("http.jwt.algorithm")))
        add(algorithm)
        listOf(issuer, subject, audience, expires, keyId, claims, secret, base64, keyFile).forEach(::add)
        add(JButton(Messages.text("http.multipart.chooseFile")).also { button ->
            ActionButtons.configure(button, ActionIcons.OPEN)
            button.addActionListener { HttpUi.chooseOpen(this)?.let { keyFile.text = it.toString() } }
        })
        add(filePassword)
        add(loaded)
        add(JButton(Messages.text("http.jwt.clearKey")).also { button ->
            ActionButtons.configure(button, ActionIcons.CLEAR)
            button.addActionListener {
                existingKey = null
                secret.text = ""
                keyFile.text = ""
                filePassword.text = ""
                loaded.text = ""
            }
        })
    }

    fun reveal(enabled: Boolean) {
        secret.echoChar = if (enabled) 0.toChar() else ECHO
        filePassword.echoChar = if (enabled) 0.toChar() else ECHO
    }

    fun show(auth: HttpAuth.JwtBearer) {
        algorithm.selectedItem = auth.signAlgorithm
        issuer.text = auth.issuer.orEmpty()
        subject.text = auth.subject.orEmpty()
        audience.text = if (auth.audience.isEmpty()) "" else HttpModelJson.mapper.writeValueAsString(auth.audience)
        expires.text = auth.expiresInSeconds?.toString().orEmpty()
        keyId.text = auth.keyId.orEmpty()
        claims.text = auth.customClaimsJson.orEmpty()
        secret.text = ""
        keyFile.text = ""
        filePassword.text = ""
        base64.isSelected = false
        existingKey = auth.key
        loaded.text = if (auth.key != null) Messages.text("http.jwt.keyLoaded") else ""
    }

    fun auth(): HttpAuth.JwtBearer {
        val duration = expires.text.trim().takeIf { it.isNotEmpty() }?.let {
            it.toLongOrNull() ?: throw IllegalArgumentException(Messages.text("http.jwt.invalidExpiry"))
        }
        return HttpAuth.JwtBearer(
            signAlgorithm = algorithm.editor.item?.toString()?.trim().orEmpty(),
            issuer = issuer.text.takeIf { it.isNotBlank() },
            subject = subject.text.takeIf { it.isNotBlank() },
            audience = readAudience(),
            expiresInSeconds = duration,
            customClaimsJson = claims.text.takeIf { it.isNotBlank() },
            keyId = keyId.text.takeIf { it.isNotBlank() },
            key = readKey()
        )
    }

    private fun readAudience(): List<String> {
        val value = audience.text.trim()
        if (value.isEmpty()) return emptyList()
        val node = try {
            HttpModelJson.mapper.readTree(value)
        } catch (_: JsonProcessingException) {
            throw IllegalArgumentException(Messages.text("http.jwt.invalidAudience"))
        }
        require(node != null && node.isArray && node.all { it.isTextual }) { Messages.text("http.jwt.invalidAudience") }
        return node.map { it.asText() }
    }

    private fun readKey(): KeyMaterial? {
        val text = String(secret.password)
        val file = keyFile.text.trim()
        require(text.isEmpty() || file.isEmpty()) { Messages.text("http.jwt.ambiguousKey") }
        if (text.isNotEmpty()) {
            val bytes = if (base64.isSelected) {
                try {
                    Base64.getDecoder().decode(text)
                } catch (_: IllegalArgumentException) {
                    throw IllegalArgumentException(Messages.text("http.jwt.invalidBase64"))
                }
            } else text.toByteArray(Charsets.UTF_8)
            return KeyMaterial.Symmetric(SecretMaterial(bytes, KeyFormat.RAW_BASE64), bytes.size * 8)
        }
        if (file.isEmpty()) return existingKey
        val chars = filePassword.password
        try {
            val path = try {
                Paths.get(file)
            } catch (_: InvalidPathException) {
                throw IllegalArgumentException(Messages.text("http.jwt.invalidKeyFile"))
            }
            val result = try {
                KeyLoader().load(KeySource.File(path), KeyLoadHints(password = chars.takeIf { it.isNotEmpty() }))
            } catch (failure: IOException) {
                throw IllegalArgumentException(Messages.text("http.jwt.keyLoadFailure", failure.message.orEmpty()), failure)
            }
            return result.material ?: throw IllegalArgumentException(
                Messages.text("http.jwt.keyLoadFailure", result.requiredInteraction?.kind?.name
                    ?: result.attemptsOnFailure.joinToString { it.reason })
            )
        } finally {
            chars.fill('\u0000')
        }
    }

    private fun field(key: String, columns: Int = 12): JTextField = JTextField(columns).also {
        val label = Messages.text(key)
        it.putClientProperty("JTextField.placeholderText", label)
        it.accessibleContext.accessibleName = label
    }

    private fun password(key: String): JPasswordField = JPasswordField(16).also {
        val label = Messages.text(key)
        it.putClientProperty("JTextField.placeholderText", label)
        it.accessibleContext.accessibleName = label
        it.echoChar = ECHO
    }

    companion object {
        private const val ECHO = '\u2022'
    }
}
