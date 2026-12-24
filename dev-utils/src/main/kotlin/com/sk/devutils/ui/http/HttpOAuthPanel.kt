package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpField
import com.sk.devutils.util.http.oauth.DeviceAuthorization
import com.sk.devutils.util.http.oauth.OAuthClientAuth
import com.sk.devutils.util.http.oauth.OAuthClientConfig
import com.sk.devutils.util.http.oauth.OAuthException
import com.sk.devutils.util.http.oauth.OAuthFlowRunner
import com.sk.devutils.util.http.oauth.OAuthGrant
import com.sk.devutils.util.http.oauth.NonceCheck
import com.sk.devutils.util.http.oauth.LoopbackListener
import com.sk.devutils.util.http.oauth.OAuthTokenSet
import com.sk.devutils.util.http.oauth.OAuthTokenExchange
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
import javax.swing.JSplitPane
import javax.swing.JSpinner
import javax.swing.JTabbedPane
import javax.swing.JTextField
import javax.swing.SpinnerNumberModel

class HttpOAuthPanel(private val useToken: (String) -> Unit) : JPanel(BorderLayout()), AutoCloseable {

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
    private val clientSecretEcho = clientSecret.echoChar
    private val scope = JTextField(20)
    private val username = JTextField(16)
    private val password = JPasswordField(16)
    private val refreshTokenField = JPasswordField(20)
    private val subjectToken = JPasswordField(20)
    private val subjectTokenType = JTextField("urn:ietf:params:oauth:token-type:access_token", 30)
    private val actorToken = JPasswordField(20)
    private val actorTokenType = JTextField(30)
    private val requestedTokenType = JTextField(30)
    private val audience = JTextField(20)
    private val resource = JTextField(20)
    private val redirectPort = JSpinner(SpinnerNumberModel(0, 0, 65535, 1))
    private val redirectValue = JTextField(30).apply { isEditable = false }
    private val authorizationParameters = HttpFieldsPanel(Messages.text("http.oauth.authorizationParameters"))
    private val tokenQuery = HttpFieldsPanel(Messages.text("http.oauth.tokenQuery"))
    private val tokenHeaders = HttpFieldsPanel(Messages.text("http.oauth.tokenHeaders"))
    private val tokenFields = HttpFieldsPanel(Messages.text("http.oauth.tokenFields"))
    private val revealBox = JCheckBox(Messages.text("http.reveal"))
    private val output = HttpUi.readOnlyArea(Messages.text("http.oauth.tokens"))
    private val status = JLabel(" ")
    private var tokens: OAuthTokenSet? = null
    private var nonceCheck: NonceCheck? = null
    private val inspector = TokenInspector()
    private val devicePanel = JPanel(FlowLayout(FlowLayout.LEFT))
    private val deviceCodeLabel = JLabel(" ")
    private val deviceUriLabel = JLabel(" ")
    private var deviceAuthorization: DeviceAuthorization? = null
    private var reservedListener: LoopbackListener? = null

    @Volatile
    private var deviceCancellation: FlagToken? = null

    @Volatile
    private var activeListener: LoopbackListener? = null

    init {
        val form = JPanel(GridBagLayout())
        val labels = mutableMapOf<JComponent, JLabel>()
        var row = 0
        fun add(label: String, field: JComponent) {
            val l = GridBagConstraints().apply { gridx = 0; gridy = row; anchor = GridBagConstraints.WEST; insets = Insets(2, 2, 2, 2) }
            val f = GridBagConstraints().apply {
                gridx = 1; gridy = row; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL; insets = Insets(2, 2, 2, 2)
            }
            field.accessibleContext.accessibleName = label
            if (field is JTextField && field.isEditable) field.putClientProperty("JTextField.placeholderText", label)
            val labelComponent = JLabel(label)
            labels[field] = labelComponent
            form.add(labelComponent, l)
            form.add(field, f)
            row++
        }
        add(Messages.text("http.oauth.grant"), grantBox)
        add(Messages.text("http.oauth.issuer"), issuerField)
        issuerField.putClientProperty("JTextField.placeholderText", Messages.text("http.oauth.issuerPlaceholder"))
        add(Messages.text("http.oauth.authUrl"), authUrl)
        add(Messages.text("http.oauth.tokenUrl"), tokenUrl)
        add(Messages.text("http.oauth.deviceUrl"), deviceAuthUrl)
        add(Messages.text("http.oauth.revokeUrl"), revokeUrl)
        add(Messages.text("http.oauth.introspectUrl"), introspectUrl)
        add(Messages.text("http.oauth.clientId"), clientId)
        add(Messages.text("http.oauth.clientSecret"), clientSecret)
        add(Messages.text("http.oauth.clientAuth"), authBox)
        add(Messages.text("http.oauth.scope"), scope)
        add(Messages.text("http.oauth.audience"), audience)
        add(Messages.text("http.oauth.resource"), resource)
        val redirectControls = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0))
        redirectControls.add(redirectPort)
        redirectControls.add(button("http.oauth.showRedirect") { showRedirect() })
        redirectControls.add(redirectValue)
        add(Messages.text("http.oauth.redirect"), redirectControls)
        add(Messages.text("http.oauth.username"), username)
        add(Messages.text("http.oauth.password"), password)
        add(Messages.text("http.oauth.refreshToken"), refreshTokenField)
        add(Messages.text("http.oauth.subjectToken"), subjectToken)
        add(Messages.text("http.oauth.subjectTokenType"), subjectTokenType)
        add(Messages.text("http.oauth.actorToken"), actorToken)
        add(Messages.text("http.oauth.actorTokenType"), actorTokenType)
        add(Messages.text("http.oauth.requestedTokenType"), requestedTokenType)
        val buttons = JPanel(FlowLayout(FlowLayout.LEFT))
        buttons.add(button("http.oauth.discover") { discover() })
        buttons.add(button("http.oauth.getToken") { getToken() })
        buttons.add(button("http.oauth.refresh") { refresh() })
        buttons.add(button("http.oauth.revoke") { revoke() })
        buttons.add(button("http.oauth.introspect") { introspect() })
        buttons.add(button("http.oauth.useBearer") { tokens?.let { useToken(it.accessToken) } })
        buttons.add(revealBox)
        val actions = JPanel(BorderLayout())
        actions.add(buttons, BorderLayout.NORTH)
        actions.add(buildDevicePanel(), BorderLayout.SOUTH)
        val north = JPanel(BorderLayout())
        north.add(form, BorderLayout.CENTER)
        north.add(actions, BorderLayout.SOUTH)
        val extras = JTabbedPane()
        extras.addTab(Messages.text("http.oauth.authorizationParameters"), authorizationParameters)
        extras.addTab(Messages.text("http.oauth.tokenQuery"), tokenQuery)
        extras.addTab(Messages.text("http.oauth.tokenHeaders"), tokenHeaders)
        extras.addTab(Messages.text("http.oauth.tokenFields"), tokenFields)
        val configuration = JTabbedPane()
        configuration.addTab(Messages.text("http.oauth.configuration"), HttpUi.scroll(north))
        configuration.addTab(Messages.text("http.oauth.additional"), extras)
        add(JSplitPane(JSplitPane.VERTICAL_SPLIT, configuration, HttpUi.scroll(output)).also {
            it.resizeWeight = 0.65
        }, BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)
        revealBox.addActionListener {
            val echo = if (revealBox.isSelected) 0.toChar() else clientSecretEcho
            clientSecret.echoChar = echo
            password.echoChar = echo
            refreshTokenField.echoChar = echo
            subjectToken.echoChar = echo
            actorToken.echoChar = echo
            renderTokens()
        }
        HttpUi.choiceLabels(grantBox, "grant")
        HttpUi.choiceLabels(authBox, "clientauth")
        fun updateFields() {
            val grant = grantBox.selectedItem as OAuthGrant
            fun visible(field: JComponent, show: Boolean) {
                field.isVisible = show
                labels.getValue(field).isVisible = show
            }
            visible(authUrl, grant == OAuthGrant.AUTHORIZATION_CODE_PKCE || grant == OAuthGrant.IMPLICIT)
            visible(tokenUrl, grant != OAuthGrant.IMPLICIT)
            visible(authBox, grant != OAuthGrant.IMPLICIT)
            visible(clientSecret, grant != OAuthGrant.IMPLICIT && authBox.selectedItem != OAuthClientAuth.NONE)
            visible(deviceAuthUrl, grant == OAuthGrant.DEVICE_CODE)
            visible(username, grant == OAuthGrant.PASSWORD)
            visible(password, grant == OAuthGrant.PASSWORD)
            visible(redirectControls, grant == OAuthGrant.AUTHORIZATION_CODE_PKCE)
            visible(refreshTokenField, grant == OAuthGrant.REFRESH_TOKEN)
            val exchanging = grant == OAuthGrant.TOKEN_EXCHANGE
            visible(subjectToken, exchanging)
            visible(subjectTokenType, exchanging)
            visible(actorToken, exchanging)
            visible(actorTokenType, exchanging)
            visible(requestedTokenType, exchanging)
            form.revalidate()
            form.repaint()
        }
        grantBox.addActionListener { updateFields() }
        authBox.addActionListener { updateFields() }
        redirectPort.addChangeListener {
            reservedListener?.close()
            reservedListener = null
            redirectValue.text = ""
        }
        updateFields()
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
        audience = audience.text.trim().ifEmpty { null },
        resource = resource.text.trim().ifEmpty { null },
        authorizationParams = unique(authorizationParameters.fields(), PROTECTED_AUTHORIZATION),
        tokenParams = unique(tokenFields.fields(), PROTECTED_TOKEN),
        tokenQuery = tokenQuery.fields(),
        tokenHeaders = unique(tokenHeaders.fields(), PROTECTED_HEADERS, ignoreCase = true),
        revocationUrl = revokeUrl.text.trim().ifEmpty { null },
        introspectionUrl = introspectUrl.text.trim().ifEmpty { null },
        deviceAuthorizationUrl = deviceAuthUrl.text.trim().ifEmpty { null },
        redirectPort = (redirectPort.value as Number).toInt()
    )

    private fun unique(fields: List<HttpField>, reserved: Set<String>, ignoreCase: Boolean = false): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val names = mutableSetOf<String>()
        fields.filter { it.enabled }.forEach {
            val name = it.name.trim()
            val canonical = if (ignoreCase) name.lowercase(java.util.Locale.ROOT) else name
            require(canonical !in reserved && names.add(canonical)) {
                Messages.text("http.oauth.invalidParameter", name)
            }
            result[name] = it.value
        }
        return result
    }

    private fun readConfig(): OAuthClientConfig? = try {
        config()
    } catch (failure: IllegalArgumentException) {
        status.text = HttpUi.failureText(failure)
        null
    }

    private fun showRedirect() {
        activeListener?.let {
            redirectValue.text = it.redirectUri
            return
        }
        reservedListener?.let {
            redirectValue.text = it.redirectUri
            return
        }
        val port = (redirectPort.value as Number).toInt()
        try {
            val listener = LoopbackListener(port)
            reservedListener = listener
            redirectValue.text = listener.redirectUri
        } catch (failure: java.io.IOException) {
            status.text = HttpUi.failureText(failure)
        }
    }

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
            val endpoints = if (issuer.startsWith("{")) runner().discoveryDocument(issuer) else runner().discover(issuer)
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
        val config = readConfig() ?: return
        val grant = grantBox.selectedItem as OAuthGrant
        if (grant == OAuthGrant.PASSWORD &&
            !HttpUi.confirmBlocking(this, Messages.text("http.oauth.passwordWarning"), Messages.text("http.warning.title"))
        ) return
        if (grant == OAuthGrant.IMPLICIT &&
            !HttpUi.confirmBlocking(this, Messages.text("http.oauth.implicitWarning"), Messages.text("http.warning.title"))
        ) return
        val user = username.text
        val pass = String(password.password)
        val refreshToken = String(refreshTokenField.password).ifEmpty { tokens?.refreshToken.orEmpty() }
        val exchange = OAuthTokenExchange(
            subjectToken = String(subjectToken.password),
            subjectTokenType = subjectTokenType.text.trim(),
            actorToken = String(actorToken.password).ifEmpty { null },
            actorTokenType = actorTokenType.text.trim().ifEmpty { null },
            requestedTokenType = requestedTokenType.text.trim().ifEmpty { null }
        )
        val callbackListener = if (grant == OAuthGrant.AUTHORIZATION_CODE_PKCE) {
            if (activeListener != null) {
                status.text = Messages.text("http.oauth.authorizationBusy")
                return
            }
            val listener = reservedListener ?: try {
                LoopbackListener(config.redirectPort)
            } catch (failure: java.io.IOException) {
                status.text = HttpUi.failureText(failure)
                return
            }
            reservedListener = null
            activeListener = listener
            redirectValue.text = listener.redirectUri
            listener
        } else null
        async("token") {
            try {
                val oauth = runner()
                when (grant) {
                    OAuthGrant.CLIENT_CREDENTIALS -> setTokens(oauth.clientCredentials(config))
                    OAuthGrant.PASSWORD -> setTokens(oauth.password(config, user, pass))
                    OAuthGrant.REFRESH_TOKEN -> setTokens(oauth.refresh(config, refreshToken.ifEmpty { throw OAuthException(null, "missing_refresh_token") }))
                    OAuthGrant.AUTHORIZATION_CODE_PKCE -> {
                        val result = oauth.authorizationCode(config, { url, redirect ->
                            HttpUi.onEdt { redirectValue.text = redirect }
                            openBrowser(url)
                        }, listener = callbackListener)
                        setTokens(result.tokens, result.nonceCheck)
                    }
                    OAuthGrant.IMPLICIT -> implicit(oauth, config)
                    OAuthGrant.DEVICE_CODE -> deviceCode(oauth, config)
                    OAuthGrant.TOKEN_EXCHANGE -> setTokens(oauth.tokenExchange(config, exchange))
                }
            } finally {
                if (callbackListener != null) {
                    callbackListener.close()
                    if (activeListener === callbackListener) activeListener = null
                }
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
        config.audience?.let { query["audience"] = it }
        config.resource?.let { query["resource"] = it }
        query.putAll(config.authorizationParams)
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
        val config = readConfig() ?: return
        val refreshToken = String(refreshTokenField.password).ifEmpty { tokens?.refreshToken.orEmpty() }
        if (refreshToken.isEmpty()) {
            status.text = Messages.text("http.oauth.missingRefreshToken")
            return
        }
        async("refresh") { setTokens(runner().refresh(config, refreshToken)) }
    }

    private fun revoke() {
        val config = readConfig() ?: return
        val token = tokens?.accessToken ?: return
        async("revoke") {
            runner().revoke(config, token)
            HttpUi.onEdt {
                tokens = null
                nonceCheck = null
                renderTokens()
            }
        }
    }

    private fun introspect() {
        val config = readConfig() ?: return
        val token = tokens?.accessToken ?: return
        async("introspect") {
            val body = runner().introspect(config, token)
            HttpUi.onEdt { output.text = body }
        }
    }

    private fun setTokens(set: OAuthTokenSet, nonce: NonceCheck? = null) {
        HttpUi.onEdt {
            tokens = set
            nonceCheck = nonce
            set.refreshToken?.let { refreshTokenField.text = it }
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
            nonceCheck?.let { appendLine(Messages.text("http.oauth.nonce", it.name)) }
            report.tokens.forEach {
                appendLine()
                appendLine("${it.kind}: ${it.display}")
                it.headerJson?.let { h -> appendLine(h) }
                it.claimsJson?.let { c -> appendLine(c) }
            }
            append(oauthResponseDetails(set, revealBox.isSelected))
        }

        output.caretPosition = 0
    }

    override fun close() {
        deviceCancellation?.flag = true
        reservedListener?.close()
        reservedListener = null
        activeListener?.close()
        activeListener = null
    }

    private companion object {
        const val CODE_FONT_SCALE = 1.5f
        val PROTECTED_AUTHORIZATION = setOf(
            "response_type", "client_id", "redirect_uri", "state", "code_challenge", "code_challenge_method", "nonce"
        )
        val PROTECTED_TOKEN = setOf(
            "grant_type", "client_id", "client_secret", "code", "redirect_uri", "code_verifier", "refresh_token",
            "username", "password", "subject_token", "subject_token_type", "actor_token", "actor_token_type",
            "requested_token_type", "audience", "resource", "scope", "device_code"
        )
        val PROTECTED_HEADERS = setOf("authorization", "content-type")
    }
}

internal fun oauthResponseDetails(tokens: OAuthTokenSet, reveal: Boolean): String = buildString {
    if (tokens.rawResponse == null && tokens.responseCookies.isEmpty()) return@buildString
    appendLine()
    if (!reveal) {
        appendLine(Messages.text("http.oauth.responseHidden"))
        return@buildString
    }
    tokens.rawResponse?.let {
        appendLine(Messages.text("http.oauth.rawResponse"))
        appendLine(it)
    }
    if (tokens.responseCookies.isNotEmpty()) {
        appendLine(Messages.text("http.oauth.responseCookies"))
        tokens.responseCookies.forEach(::appendLine)
    }
}
