package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.oauth.DeviceAuthorization
import com.sk.devutils.util.http.oauth.OAuthClientAuth
import com.sk.devutils.util.http.oauth.OAuthClientConfig
import com.sk.devutils.util.http.oauth.OAuthException
import com.sk.devutils.util.http.oauth.OAuthFlowRunner
import com.sk.devutils.util.http.oauth.OAuthGrant
import com.sk.devutils.util.http.oauth.OAuthTokenSet
import com.sk.devutils.util.http.oauth.PkceGenerator
import com.sk.devutils.util.http.oauth.TokenInspector
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JProgressBar
import javax.swing.JTextField

class HttpOAuthPanel(private val useToken: (String) -> Unit) : JPanel(BorderLayout()) {

    private val grantBox = JComboBox(OAuthGrant.entries.toTypedArray())
    private val authBox = JComboBox(OAuthClientAuth.entries.toTypedArray())
    private val issuerField = JTextField(30)
    private val tokenUrl = JTextField(30)
    private val authUrl = JTextField(30)
    private val deviceAuthUrl = JTextField(30)
    private val revokeUrl = JTextField(30)
    private val introspectUrl = JTextField(30)
    private val clientId = JTextField(20)
    private val clientSecret = JPasswordField(20)
    private val scope = JTextField(20)
    private val username = JTextField(16)
    private val password = JPasswordField(16)
    private val revealBox = JCheckBox(Messages.text("http.reveal"))
    private val output = HttpUi.readOnlyArea(Messages.text("http.oauth.tokens"))
    private val status = JLabel(" ")
    private var tokens: OAuthTokenSet? = null
    private val inspector = TokenInspector()
    private val devicePanel = JPanel(FlowLayout(FlowLayout.LEFT))
    private val deviceCodeLabel = JLabel(" ")
    private val deviceUriLabel = JLabel(" ")
    private var deviceAuthorization: DeviceAuthorization? = null

    @Volatile
    private var deviceCancellation: FlagToken? = null

    init {
        val form = JPanel(GridBagLayout())
        var row = 0
        fun add(label: String, field: JComponent) {
            val l = GridBagConstraints().apply { gridx = 0; gridy = row; anchor = GridBagConstraints.WEST; insets = Insets(2, 2, 2, 2) }
            val f = GridBagConstraints().apply {
                gridx = 1; gridy = row; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL; insets = Insets(2, 2, 2, 2)
            }
            field.accessibleContext.accessibleName = label
            form.add(JLabel(label), l)
            form.add(field, f)
            row++
        }
        add(Messages.text("http.oauth.grant"), grantBox)
        add(Messages.text("http.oauth.issuer"), issuerField)
        add(Messages.text("http.oauth.authUrl"), authUrl)
        add(Messages.text("http.oauth.tokenUrl"), tokenUrl)
        add(Messages.text("http.oauth.deviceUrl"), deviceAuthUrl)
        add(Messages.text("http.oauth.revokeUrl"), revokeUrl)
        add(Messages.text("http.oauth.introspectUrl"), introspectUrl)
        add(Messages.text("http.oauth.clientId"), clientId)
        add(Messages.text("http.oauth.clientSecret"), clientSecret)
        add(Messages.text("http.oauth.clientAuth"), authBox)
        add(Messages.text("http.oauth.scope"), scope)
        add(Messages.text("http.oauth.username"), username)
        add(Messages.text("http.oauth.password"), password)
        val buttons = JPanel(FlowLayout(FlowLayout.LEFT))
        buttons.add(button("http.oauth.discover") { discover() })
        buttons.add(button("http.oauth.getToken") { getToken() })
        buttons.add(button("http.oauth.refresh") { refresh() })
        buttons.add(button("http.oauth.revoke") { revoke() })
        buttons.add(button("http.oauth.introspect") { introspect() })
        buttons.add(button("http.oauth.useBearer") { tokens?.let { useToken(it.accessToken) } })
        buttons.add(revealBox)
        buttons.add(status)
        val actions = JPanel(BorderLayout())
        actions.add(buttons, BorderLayout.NORTH)
        actions.add(buildDevicePanel(), BorderLayout.SOUTH)
        val north = JPanel(BorderLayout())
        north.add(form, BorderLayout.CENTER)
        north.add(actions, BorderLayout.SOUTH)
        add(north, BorderLayout.NORTH)
        add(HttpUi.scroll(output), BorderLayout.CENTER)
        revealBox.addActionListener { renderTokens() }
        HttpUi.choiceLabels(grantBox, "grant")
        HttpUi.choiceLabels(authBox, "clientauth")
    }

    private fun buildDevicePanel(): JPanel {
        deviceCodeLabel.font = deviceCodeLabel.font.deriveFont(Font.BOLD, deviceCodeLabel.font.size * CODE_FONT_SCALE)
        deviceCodeLabel.accessibleContext.accessibleName = Messages.text("http.oauth.deviceCode")
        deviceUriLabel.accessibleContext.accessibleName = Messages.text("http.oauth.deviceUri")
        val progress = JProgressBar().apply { isIndeterminate = true }
        devicePanel.add(JLabel(Messages.text("http.oauth.deviceCode")))
        devicePanel.add(deviceCodeLabel)
        devicePanel.add(JLabel(Messages.text("http.oauth.deviceUri")))
        devicePanel.add(deviceUriLabel)
        devicePanel.add(button("http.oauth.deviceCopy") { copyDeviceCode() })
        devicePanel.add(button("http.oauth.deviceOpen") { openVerification() })
        devicePanel.add(progress)
        devicePanel.add(button("http.cancel") { deviceCancellation?.flag = true })
        devicePanel.isVisible = false
        return devicePanel
    }

    private fun button(key: String, action: () -> Unit): JButton {
        val button = JButton(Messages.text(key))
        button.addActionListener { action() }
        return button
    }

    private fun config() = OAuthClientConfig(
        tokenUrl = tokenUrl.text.trim(),
        clientId = clientId.text.trim(),
        authorizationUrl = authUrl.text.trim().ifEmpty { null },
        clientSecret = String(clientSecret.password).ifEmpty { null },
        clientAuth = authBox.selectedItem as OAuthClientAuth,
        scope = scope.text.trim(),
        revocationUrl = revokeUrl.text.trim().ifEmpty { null },
        introspectionUrl = introspectUrl.text.trim().ifEmpty { null },
        deviceAuthorizationUrl = deviceAuthUrl.text.trim().ifEmpty { null }
    )

    private fun runner() = OAuthFlowRunner(HttpClientCore(HttpClientSettings()), hook = HttpUi.hook(this))

    private fun async(label: String, work: () -> Unit) {
        status.text = Messages.text("http.oauth.working")
        HttpUi.background("http-oauth") {
            try {
                work()
                HttpUi.onEdt { status.text = Messages.text("http.oauth.done", label) }
            } catch (e: OAuthException) {
                HttpUi.onEdt { status.text = e.message.orEmpty() }
            } catch (e: Exception) {
                HttpUi.onEdt { status.text = HttpUi.failureText(e) }
            }
        }
    }

    private fun discover() {
        val issuer = issuerField.text.trim()
        async("discover") {
            val endpoints = runner().discover(issuer)
            HttpUi.onEdt {
                endpoints.authorizationUrl?.let { authUrl.text = it }
                endpoints.tokenUrl?.let { tokenUrl.text = it }
                endpoints.deviceAuthorizationUrl?.let { deviceAuthUrl.text = it }
                endpoints.revocationUrl?.let { revokeUrl.text = it }
                endpoints.introspectionUrl?.let { introspectUrl.text = it }
            }
        }
    }

    private fun getToken() {
        val config = config()
        val grant = grantBox.selectedItem as OAuthGrant
        if (grant == OAuthGrant.PASSWORD &&
            !HttpUi.confirmBlocking(this, Messages.text("http.oauth.passwordWarning"), Messages.text("http.warning.title"))
        ) return
        if (grant == OAuthGrant.IMPLICIT &&
            !HttpUi.confirmBlocking(this, Messages.text("http.oauth.implicitWarning"), Messages.text("http.warning.title"))
        ) return
        val user = username.text
        val pass = String(password.password)
        async("token") {
            val oauth = runner()
            when (grant) {
                OAuthGrant.CLIENT_CREDENTIALS -> setTokens(oauth.clientCredentials(config))
                OAuthGrant.PASSWORD -> setTokens(oauth.password(config, user, pass))
                OAuthGrant.REFRESH_TOKEN -> setTokens(oauth.refresh(config, tokens?.refreshToken ?: throw OAuthException(null, "missing_refresh_token")))
                OAuthGrant.AUTHORIZATION_CODE_PKCE -> {
                    val result = oauth.authorizationCode(config, { url, _ -> openBrowser(url) })
                    setTokens(result.tokens)
                    result.nonceCheck?.let { check -> HttpUi.onEdt { status.text = Messages.text("http.oauth.nonce", check.name) } }
                }
                OAuthGrant.IMPLICIT -> implicit(oauth, config)
                OAuthGrant.DEVICE_CODE -> deviceCode(oauth, config)
            }
        }
    }

    private fun deviceCode(oauth: OAuthFlowRunner, config: OAuthClientConfig) {
        val cancellation = FlagToken()
        deviceCancellation = cancellation
        try {
            setTokens(oauth.deviceCode(config, ::showDeviceAuthorization, cancellation))
        } finally {
            deviceCancellation = null
            HttpUi.onEdt { devicePanel.isVisible = false }
        }
    }

    private fun showDeviceAuthorization(authorization: DeviceAuthorization) {
        HttpUi.onEdt {
            deviceAuthorization = authorization
            deviceCodeLabel.text = authorization.userCode
            deviceUriLabel.text = authorization.verificationUri
            devicePanel.isVisible = true
            status.text = Messages.text("http.oauth.deviceWaiting")
        }
    }

    private fun copyDeviceCode() {
        val code = deviceAuthorization?.userCode ?: return
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(code), null)
    }

    private fun openVerification() {
        val uri = deviceAuthorization?.browserUri ?: return
        try {
            openBrowser(uri)
        } catch (e: Exception) {
            status.text = HttpUi.failureText(e)
        }
    }

    private fun implicit(oauth: OAuthFlowRunner, config: OAuthClientConfig) {
        val authorization = config.authorizationUrl ?: throw OAuthException(null, "missing_authorization_url")
        val state = PkceGenerator.randomValue(SecureRandom())
        val query = linkedMapOf("response_type" to "token", "client_id" to config.clientId, "state" to state)
        if (config.scope.isNotBlank()) query["scope"] = config.scope
        val separator = if (authorization.contains('?')) "&" else "?"
        openBrowser(authorization + separator + query.entries.joinToString("&") { encode(it.key) + "=" + encode(it.value) })
        var redirect: String? = null
        javax.swing.SwingUtilities.invokeAndWait {
            redirect = DialogSupport.input(this, Messages.text("http.oauth.pasteRedirect"), Messages.text("http.title"))
        }
        val pasted = redirect?.takeIf { it.isNotBlank() } ?: throw OAuthException(null, "cancelled")
        setTokens(oauth.implicitFromRedirect(pasted, state).tokens)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    private fun openBrowser(url: String) {
        if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
            java.awt.Desktop.getDesktop().browse(URI.create(url))
        } else {
            HttpUi.info(this, Messages.text("http.oauth.openManually", url))
        }
    }

    private fun refresh() {
        val config = config()
        val refreshToken = tokens?.refreshToken ?: return
        async("refresh") { setTokens(runner().refresh(config, refreshToken)) }
    }

    private fun revoke() {
        val config = config()
        val token = tokens?.accessToken ?: return
        async("revoke") {
            runner().revoke(config, token)
            HttpUi.onEdt {
                tokens = null
                renderTokens()
            }
        }
    }

    private fun introspect() {
        val config = config()
        val token = tokens?.accessToken ?: return
        async("introspect") {
            val body = runner().introspect(config, token)
            HttpUi.onEdt { output.text = body }
        }
    }

    private fun setTokens(set: OAuthTokenSet) {
        HttpUi.onEdt {
            tokens = set
            renderTokens()
        }
    }

    private fun renderTokens() {
        val set = tokens
        if (set == null) {
            output.text = ""
            return
        }
        val report = inspector.inspect(set, revealBox.isSelected)
        output.text = buildString {
            appendLine("${Messages.text("http.oauth.type")}: ${report.tokenType}")
            appendLine("${Messages.text("http.oauth.scope")}: ${report.scope}")
            appendLine("${Messages.text("http.oauth.expires")}: ${report.expiresAt ?: "-"}${if (report.expired) " (${Messages.text("http.oauth.expired")})" else ""}")
            report.tokens.forEach {
                appendLine()
                appendLine("${it.kind}: ${it.display}")
                it.headerJson?.let { h -> appendLine(h) }
                it.claimsJson?.let { c -> appendLine(c) }
            }
        }
        output.caretPosition = 0
    }

    private companion object {
        const val CODE_FONT_SCALE = 1.5f
    }
}
