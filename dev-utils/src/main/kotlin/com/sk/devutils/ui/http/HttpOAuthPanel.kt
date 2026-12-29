package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.WrapLayout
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
import com.sk.devutils.util.http.oauth.OAuthAuthorizationResult
import com.sk.devutils.util.http.oauth.PkceGenerator
import com.sk.devutils.util.http.oauth.TokenInspector
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Dimension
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
import javax.swing.ButtonGroup
import javax.swing.JRadioButton
import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.time.Instant

class HttpOAuthPanel(
    private val warningDialogs: () -> Boolean = { false },
    private val browserLauncher: (String) -> Unit = { java.awt.Desktop.getDesktop().browse(URI.create(it)) },
    private val useToken: (String) -> Unit
) : JPanel(BorderLayout()), AutoCloseable {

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
    private val randomPort = JCheckBox(Messages.text("http.oauth.randomPort"), true)
    private val redirectValue = JTextField(30).apply { isEditable = false }
    private val redirectIp = JRadioButton(Messages.text("http.oauth.redirectIp"), true)
    private val redirectName = JRadioButton(Messages.text("http.oauth.redirectName"))
    private val redirectHost = JTextField("localhost", 16)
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
    private val devicePanel = JPanel(WrapLayout(FlowLayout.LEFT))
    private val deviceCodeLabel = JLabel(" ")
    private val deviceUriLabel = JLabel(" ")
    private var deviceAuthorization: DeviceAuthorization? = null
    private var reservedListener: LoopbackListener? = null
    private val configuration = JTabbedPane()
    private val console = HttpUi.readOnlyArea(Messages.text("http.oauth.console"))
    private val consoleReveal = JCheckBox(Messages.text("http.reveal"))
    private val consoleText = StringBuilder()
    private val operationButtons = mutableListOf<JButton>()
    private val stopButton = button("http.oauth.stop") { stop() }
    private val restartButton = button("http.oauth.restart") { stop(); getToken() }
    private val copyButton = button("http.oauth.copyToken") { copyToken() }
    private val useButton = button("http.oauth.useBearer") {
        tokens?.let { appliedToken = it.accessToken; useToken(it.accessToken) }
    }
    private var appliedToken: String? = null
    @Volatile private var operation: FlagToken? = null
    private var worker: Thread? = null
    private val workerToken = ThreadLocal<CancellationToken>()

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
        val redirectControls = JPanel(BorderLayout(6, 0))
        val portControls = JPanel(WrapLayout(FlowLayout.LEFT, 4, 0))
        randomPort.toolTipText = Messages.text("http.oauth.randomPort.tooltip")
        randomPort.accessibleContext.accessibleName = randomPort.text
        redirectPort.accessibleContext.accessibleName = Messages.text("http.oauth.port")
        redirectPort.toolTipText = Messages.text("http.oauth.port.tooltip")
        redirectPort.isEnabled = false
        portControls.add(randomPort)
        portControls.add(redirectPort)
        redirectControls.add(portControls, BorderLayout.NORTH)
        redirectControls.add(button("http.oauth.showRedirect") { showRedirect() }, BorderLayout.EAST)
        redirectControls.add(redirectValue, BorderLayout.CENTER)
        add(Messages.text("http.oauth.redirect"), redirectControls)
        val hostControls = JPanel(WrapLayout(FlowLayout.LEFT, 4, 0))
        ButtonGroup().apply { add(redirectIp); add(redirectName) }
        hostControls.add(redirectIp)
        hostControls.add(redirectName)
        hostControls.add(redirectHost)
        add(Messages.text("http.oauth.redirectHost"), hostControls)
        add(Messages.text("http.oauth.username"), username)
        add(Messages.text("http.oauth.password"), password)
        add(Messages.text("http.oauth.refreshToken"), refreshTokenField)
        add(Messages.text("http.oauth.subjectToken"), subjectToken)
        add(Messages.text("http.oauth.subjectTokenType"), subjectTokenType)
        add(Messages.text("http.oauth.actorToken"), actorToken)
        add(Messages.text("http.oauth.actorTokenType"), actorTokenType)
        add(Messages.text("http.oauth.requestedTokenType"), requestedTokenType)
        val buttons = JPanel(WrapLayout(FlowLayout.LEFT))
        fun action(key: String, work: () -> Unit) {
            val control = button(key, work)
            operationButtons += control
            buttons.add(control)
        }
        action("http.oauth.discover") { discover() }
        action("http.oauth.getToken") { getToken() }
        action("http.oauth.refresh") { refresh() }
        action("http.oauth.revoke") { revoke() }
        action("http.oauth.introspect") { introspect() }
        buttons.add(useButton)
        buttons.add(copyButton)
        buttons.add(stopButton)
        buttons.add(restartButton)
        buttons.add(button("http.oauth.clear") { clear() })
        buttons.add(button("http.oauth.console") { configuration.selectedIndex = 2 })
        buttons.add(revealBox)
        val actions = JPanel(BorderLayout())
        actions.add(buttons, BorderLayout.NORTH)
        actions.add(buildDevicePanel(), BorderLayout.SOUTH)
        val north = JPanel(BorderLayout())
        north.add(form, BorderLayout.NORTH)
        val extras = JTabbedPane()
        extras.addTab(Messages.text("http.oauth.authorizationParameters"), authorizationParameters)
        extras.addTab(Messages.text("http.oauth.tokenQuery"), tokenQuery)
        extras.addTab(Messages.text("http.oauth.tokenHeaders"), tokenHeaders)
        extras.addTab(Messages.text("http.oauth.tokenFields"), tokenFields)
        configuration.addTab(Messages.text("http.oauth.configuration"), HttpUi.scroll(north))
        configuration.addTab(Messages.text("http.oauth.additional"), extras)
        val consolePanel = JPanel(BorderLayout())
        val consoleActions = JPanel(WrapLayout(FlowLayout.LEFT))
        consoleActions.add(consoleReveal)
        consoleActions.add(button("http.oauth.clearConsole") { consoleText.setLength(0); renderConsole() })
        consoleActions.add(button("http.oauth.copyConsole") {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(console.text), null)
        })
        consolePanel.add(consoleActions, BorderLayout.NORTH)
        consolePanel.add(HttpUi.scroll(console), BorderLayout.CENTER)
        configuration.addTab(Messages.text("http.oauth.console"), consolePanel)
        consoleReveal.addActionListener { renderConsole() }
        configuration.minimumSize = Dimension(0, 120)
        val outcome = JPanel(BorderLayout())
        outcome.add(JLabel(Messages.text("http.oauth.tokens")), BorderLayout.NORTH)
        outcome.add(HttpUi.scroll(output), BorderLayout.CENTER)
        outcome.minimumSize = Dimension(0, 120)
        add(actions, BorderLayout.NORTH)
        add(HttpUi.splitPane(JSplitPane.VERTICAL_SPLIT, configuration, outcome, 0.6).apply {
            name = "http.oauth.configurationOutcome"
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
            val codeFlow = grant == OAuthGrant.AUTHORIZATION_CODE_PKCE || grant == OAuthGrant.AUTHORIZATION_CODE
            visible(authUrl, codeFlow || grant == OAuthGrant.IMPLICIT)
            visible(tokenUrl, grant != OAuthGrant.IMPLICIT)
            visible(authBox, grant != OAuthGrant.IMPLICIT)
            visible(clientSecret, grant != OAuthGrant.IMPLICIT && authBox.selectedItem != OAuthClientAuth.NONE)
            visible(deviceAuthUrl, grant == OAuthGrant.DEVICE_CODE)
            visible(username, grant == OAuthGrant.PASSWORD)
            visible(password, grant == OAuthGrant.PASSWORD)
            visible(redirectControls, codeFlow)
            visible(hostControls, codeFlow)
            redirectHost.isEnabled = redirectName.isSelected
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
            if (reservedListener?.let { URI(it.redirectUri).port != (redirectPort.value as Number).toInt() } != false) {
                reservedListener?.close()
                reservedListener = null
                redirectValue.text = ""
            }
        }
        fun resetRedirect() {
            reservedListener?.close()
            reservedListener = null
            redirectValue.text = ""
            updateFields()
        }
        redirectIp.addActionListener { resetRedirect() }
        randomPort.addActionListener {
            redirectPort.isEnabled = !randomPort.isSelected
            resetRedirect()
        }
        redirectName.addActionListener { resetRedirect() }
        redirectHost.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = resetRedirect()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = resetRedirect()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = resetRedirect()
        })
        updateFields()
        busy(false)
        renderTokens()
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
        devicePanel.add(button("http.cancel") { stop() })
        devicePanel.isVisible = false
        return devicePanel
    }

    private fun button(key: String, action: () -> Unit): JButton {
        val icon = when (key) {
            "http.oauth.copyToken", "http.oauth.deviceCopy", "http.oauth.copyConsole" -> ActionIcons.COPY
            "http.oauth.clear", "http.oauth.clearConsole" -> ActionIcons.CLEAR
            "http.oauth.stop", "http.cancel" -> ActionIcons.CANCEL
            "http.oauth.restart", "http.oauth.refresh" -> ActionIcons.REFRESH
            "http.oauth.console" -> ActionIcons.CONSOLE
            "http.oauth.revoke" -> ActionIcons.CLOSE_ALL
            "http.oauth.introspect" -> ActionIcons.FIND
            "http.oauth.showRedirect", "http.oauth.deviceOpen" -> ActionIcons.LINK
            "http.oauth.discover" -> ActionIcons.FIND
            else -> null
        }
        if (icon != null && key !in setOf("http.oauth.refresh", "http.oauth.discover")) return HttpUi.iconButton(key, icon, action)
        val button = JButton(Messages.text(key)).apply {
            name = key
            accessibleContext.accessibleName = text
            toolTipText = text
            this.icon = ActionIcons.icon(icon ?: when (key) {
                "http.oauth.getToken" -> ActionIcons.RUN
                "http.oauth.useBearer" -> ActionIcons.KEY
                else -> ActionIcons.OPEN
            })
        }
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
        redirectPort = callbackPort(),
        redirectHost = if (redirectIp.isSelected) "127.0.0.1" else redirectHost.text.trim()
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
        val port = callbackPort()
        try {
            val listener = LoopbackListener(port, host = if (redirectIp.isSelected) "127.0.0.1" else redirectHost.text.trim())
            rememberPort(listener)
            reservedListener = listener
            redirectValue.text = listener.redirectUri
        } catch (failure: java.io.IOException) {
            status.text = HttpUi.failureText(failure)
        } catch (failure: IllegalArgumentException) {
            status.text = HttpUi.failureText(failure)
        }
    }

    private fun callbackPort(): Int = if (randomPort.isSelected) 0 else (redirectPort.value as Number).toInt()

    private fun rememberPort(listener: LoopbackListener) {
        redirectPort.value = URI(listener.redirectUri).port
    }

    private fun runner(cancel: CancellationToken = workerToken.get() ?: CancellationToken.NEVER) = OAuthFlowRunner(
        HttpClientCore(HttpClientSettings()),
        hook = if (warningDialogs()) HttpUi.hook(this) else com.sk.devutils.util.http.HttpSafetyHook.ALLOW,
        trace = ::trace,
        cancellation = cancel
    )

    private fun onUi(work: () -> Unit) {
        val cancellation = workerToken.get()
        HttpUi.onEdt { if (cancellation?.cancelled != true) work() }
    }

    private fun trace(text: String) {
        onUi {
            consoleText.append(Instant.now()).append('\n').append(text).append("\n\n")
            if (consoleText.length > CONSOLE_LIMIT) consoleText.delete(0, consoleText.length - CONSOLE_LIMIT)
            renderConsole()
        }
    }

    private fun renderConsole() {
        console.text = if (consoleReveal.isSelected) consoleText.toString() else Messages.text("http.oauth.consoleHidden")
        console.caretPosition = console.document.length
    }

    private fun busy(value: Boolean) {
        operationButtons.forEach { it.isEnabled = !value }
        stopButton.isEnabled = value
        restartButton.isEnabled = value
    }

    private fun async(label: String, work: () -> Unit) {
        if (operation != null) {
            status.text = Messages.text("http.oauth.authorizationBusy")
            return
        }
        val flag = FlagToken()
        operation = flag
        busy(true)
        status.text = Messages.text("http.oauth.working")
        worker = HttpUi.background("http-oauth") {
            workerToken.set(flag)
            try {
                work()
                onUi { status.text = Messages.text("http.oauth.done", label) }
            } catch (e: OAuthException) {
                trace("ERROR ${e.message}")
                onUi { status.text = e.message.orEmpty() }
            } catch (e: Exception) {
                trace("ERROR ${HttpUi.failureText(e)}")
                onUi { status.text = HttpUi.failureText(e) }
            } finally {
                HttpUi.onEdt {
                    if (operation === flag) {
                        operation = null
                        worker = null
                        busy(false)
                    }
                }
                workerToken.remove()
            }
        }
    }

    private fun discover() {
        val issuer = issuerField.text.trim()
        async("discover") {
            val endpoints = if (issuer.startsWith("{")) runner().discoveryDocument(issuer) else runner().discover(issuer)
            onUi {
                endpoints.authorizationUrl?.let { authUrl.text = it }
                endpoints.tokenUrl?.let { tokenUrl.text = it }
                endpoints.deviceAuthorizationUrl?.let { deviceAuthUrl.text = it }
                endpoints.revocationUrl?.let { revokeUrl.text = it }
                endpoints.introspectionUrl?.let { introspectUrl.text = it }
            }
        }
    }

    private fun getToken() {
        if (operation != null) {
            status.text = Messages.text("http.oauth.authorizationBusy")
            return
        }
        val config = readConfig() ?: return
        val grant = grantBox.selectedItem as OAuthGrant
        if (warningDialogs() && grant == OAuthGrant.PASSWORD &&
            !HttpUi.confirmBlocking(this, Messages.text("http.oauth.passwordWarning"), Messages.text("http.warning.title"))
        ) return
        if (warningDialogs() && grant == OAuthGrant.IMPLICIT &&
            !HttpUi.confirmBlocking(this, Messages.text("http.oauth.implicitWarning"), Messages.text("http.warning.title"))
        ) return
        val request = tokenRequest(config)
        val callbackListener = if (grant == OAuthGrant.AUTHORIZATION_CODE_PKCE || grant == OAuthGrant.AUTHORIZATION_CODE) {
            try {
                takeListener(config)
            } catch (failure: java.io.IOException) {
                status.text = HttpUi.failureText(failure)
                return
            } catch (failure: IllegalArgumentException) {
                status.text = HttpUi.failureText(failure)
                return
            }
        } else null
        async("token") {
            val result = acquire(runner(), request, callbackListener)
            setTokens(result.tokens, result.nonceCheck)
        }
    }

    private class TokenRequest(
        val config: OAuthClientConfig,
        val grant: OAuthGrant,
        val username: String,
        val password: String,
        val refreshToken: String,
        val exchange: OAuthTokenExchange
    )

    private fun tokenRequest(settings: OAuthClientConfig) = TokenRequest(
        settings, grantBox.selectedItem as OAuthGrant, username.text, String(password.password),
        String(refreshTokenField.password).ifEmpty { tokens?.refreshToken.orEmpty() },
        OAuthTokenExchange(String(subjectToken.password), subjectTokenType.text.trim(),
            String(actorToken.password).ifEmpty { null }, actorTokenType.text.trim().ifEmpty { null },
            requestedTokenType.text.trim().ifEmpty { null })
    )

    private fun takeListener(config: OAuthClientConfig): LoopbackListener {
        check(activeListener == null) { Messages.text("http.oauth.authorizationBusy") }
        val listener = reservedListener ?: LoopbackListener(config.redirectPort, host = config.redirectHost)
        reservedListener = null
        rememberPort(listener)
        activeListener = listener
        redirectValue.text = listener.redirectUri
        return listener
    }

    private fun acquire(oauth: OAuthFlowRunner, request: TokenRequest, listener: LoopbackListener? = null): OAuthAuthorizationResult {
        if (workerToken.get()?.cancelled == true) throw OAuthException(null, "cancelled")
        val config = request.config
        val set = when (request.grant) {
            OAuthGrant.CLIENT_CREDENTIALS -> oauth.clientCredentials(config)
            OAuthGrant.PASSWORD -> oauth.password(config, request.username, request.password)
            OAuthGrant.REFRESH_TOKEN -> oauth.refresh(config, request.refreshToken.ifEmpty { throw OAuthException(null, "missing_refresh_token") })
            OAuthGrant.AUTHORIZATION_CODE_PKCE, OAuthGrant.AUTHORIZATION_CODE -> {
                val callback = listener ?: LoopbackListener(config.redirectPort, host = config.redirectHost)
                if (listener == null) activeListener = callback
                try {
                    return oauth.authorizationCode(config, { url, redirect ->
                        onUi { redirectValue.text = redirect }
                        openBrowser(url)
                    }, listener = callback, pkce = request.grant == OAuthGrant.AUTHORIZATION_CODE_PKCE)
                } finally {
                    callback.close()
                    if (activeListener === callback) activeListener = null
                }
            }
            OAuthGrant.IMPLICIT -> return implicit(oauth, config)
            OAuthGrant.DEVICE_CODE -> deviceCode(oauth, config)
            OAuthGrant.TOKEN_EXCHANGE -> oauth.tokenExchange(config, request.exchange)
        }
        return OAuthAuthorizationResult(set, null)
    }

    private fun deviceCode(oauth: OAuthFlowRunner, config: OAuthClientConfig): OAuthTokenSet {
        val cancellation = workerToken.get() ?: CancellationToken.NEVER
        try {
            return oauth.deviceCode(config, ::showDeviceAuthorization, cancellation)
        } finally {
            onUi { devicePanel.isVisible = false }
        }
    }

    private fun showDeviceAuthorization(authorization: DeviceAuthorization) {
        onUi {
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

    private fun implicit(oauth: OAuthFlowRunner, config: OAuthClientConfig): OAuthAuthorizationResult {
        val authorization = config.authorizationUrl ?: throw OAuthException(null, "missing_authorization_url")
        val state = PkceGenerator.randomValue(SecureRandom())
        val query = linkedMapOf("response_type" to "token", "client_id" to config.clientId, "state" to state)
        if (config.scope.isNotBlank()) query["scope"] = config.scope
        config.audience?.let { query["audience"] = it }
        config.resource?.let { query["resource"] = it }
        query.putAll(config.authorizationParams)
        val separator = if (authorization.contains('?')) "&" else "?"
        val url = authorization + separator + query.entries.joinToString("&") { encode(it.key) + "=" + encode(it.value) }
        trace("BROWSER GET $url")
        openBrowser(url)
        var redirect: String? = null
        javax.swing.SwingUtilities.invokeAndWait {
            redirect = DialogSupport.input(this, Messages.text("http.oauth.pasteRedirect"), Messages.text("http.title"))
        }
        val pasted = redirect?.takeIf { it.isNotBlank() } ?: throw OAuthException(null, "cancelled")
        return oauth.implicitFromRedirect(pasted, state)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    private fun openBrowser(url: String) {
        try {
            browserLauncher(url)
        } catch (failure: UnsupportedOperationException) {
            trace(Messages.text("http.oauth.openManually", url))
            onUi { status.text = Messages.text("http.oauth.openManually", url) }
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
            onUi {
                if (appliedToken == token) useToken("")
                appliedToken = null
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
            onUi { output.text = if (revealBox.isSelected) body else Messages.text("http.oauth.responseHidden") }
        }
    }

    private fun setTokens(set: OAuthTokenSet, nonce: NonceCheck? = null) {
        onUi {
            if (tokens?.accessToken == appliedToken && appliedToken != null) {
                appliedToken = set.accessToken
                useToken(set.accessToken)
            }
            tokens = set
            nonceCheck = nonce
            set.refreshToken?.let { refreshTokenField.text = it }
            renderTokens()
        }
    }

    private fun renderTokens() {
        val set = tokens
        copyButton.isEnabled = set != null
        useButton.isEnabled = set != null
        if (set == null) {
            output.text = Messages.text("http.oauth.empty")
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

    private fun copyToken() {
        val value = tokens?.accessToken ?: return
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(value), null)
            status.text = Messages.text("http.oauth.copied")
        } catch (failure: IllegalStateException) {
            status.text = HttpUi.failureText(failure)
        }
    }

    private fun stop() {
        if (operation != null) trace("CANCELLED OAuth operation")
        operation?.flag = true
        operation = null
        worker?.interrupt()
        worker = null
        reservedListener?.close()
        reservedListener = null
        activeListener?.close()
        activeListener = null
        devicePanel.isVisible = false
        redirectValue.text = ""
        busy(false)
        status.text = Messages.text("http.oauth.stopped")
    }

    fun clear() {
        stop()
        if (appliedToken != null) useToken("")
        appliedToken = null
        tokens = null
        nonceCheck = null
        deviceAuthorization = null
        deviceCodeLabel.text = " "
        deviceUriLabel.text = " "
        listOf(issuerField, tokenUrl, authUrl, deviceAuthUrl, revokeUrl, introspectUrl, clientId, clientSecret,
            scope, username, password, refreshTokenField, subjectToken, actorToken, actorTokenType,
            requestedTokenType, audience, resource).forEach { it.text = "" }
        subjectTokenType.text = "urn:ietf:params:oauth:token-type:access_token"
        grantBox.selectedItem = OAuthGrant.CLIENT_CREDENTIALS
        authBox.selectedItem = OAuthClientAuth.CLIENT_SECRET_BASIC
        redirectPort.value = 0
        randomPort.isSelected = true
        redirectPort.isEnabled = false
        redirectIp.isSelected = true
        redirectHost.text = "localhost"
        redirectHost.isEnabled = false
        redirectValue.text = ""
        listOf(authorizationParameters, tokenQuery, tokenHeaders, tokenFields).forEach { it.setFields(emptyList()) }
        revealBox.isSelected = false
        listOf(clientSecret, password, refreshTokenField, subjectToken, actorToken).forEach { it.echoChar = clientSecretEcho }
        consoleReveal.isSelected = false
        consoleText.setLength(0)
        renderConsole()
        renderTokens()
        configuration.selectedIndex = 0
        status.text = " "
    }

    fun renewal(existing: String, cancel: CancellationToken): (() -> String)? {
        val set = tokens ?: return null
        if (existing != appliedToken || existing != set.accessToken) return null
        val expires = set.expiresAt ?: inspector.claim(set.accessToken, "exp")?.toLongOrNull()?.let(Instant::ofEpochSecond)
        if (expires == null || expires.isAfter(Instant.now())) return null
        check(operation == null) { Messages.text("http.oauth.authorizationBusy") }
        val settings = config()
        val request = tokenRequest(settings)
        val listener = if (request.refreshToken.isEmpty() &&
            request.grant in setOf(OAuthGrant.AUTHORIZATION_CODE, OAuthGrant.AUTHORIZATION_CODE_PKCE)
        ) takeListener(settings) else null
        val flag = FlagToken()
        val cancellation = object : CancellationToken {
            override val cancelled: Boolean get() = flag.cancelled || cancel.cancelled
        }
        operation = flag
        busy(true)
        return {
            workerToken.set(cancellation)
            try {
                if (cancellation.cancelled) throw OAuthException(null, "cancelled")
                val thread = Thread.currentThread()
                onUi { worker = thread }
                val flow = runner(cancellation)
                val result = if (request.refreshToken.isNotEmpty()) OAuthAuthorizationResult(flow.refresh(settings, request.refreshToken), null)
                    else acquire(flow, request, listener)
                val renewed = result.tokens
                if (cancellation.cancelled) throw OAuthException(null, "cancelled")
                setTokens(renewed, result.nonceCheck)
                onUi { appliedToken = renewed.accessToken; useToken(renewed.accessToken); devicePanel.isVisible = false }
                renewed.accessToken
            } catch (failure: Exception) {
                trace("ERROR ${HttpUi.failureText(failure)}")
                throw failure
            } finally {
                listener?.close()
                if (activeListener === listener) activeListener = null
                onUi { devicePanel.isVisible = false }
                HttpUi.onEdt {
                    if (operation === flag) {
                        operation = null
                        worker = null
                        busy(false)
                    }
                }
                workerToken.remove()
            }
        }
    }

    override fun close() {
        stop()
    }

    private companion object {
        const val CODE_FONT_SCALE = 1.5f
        const val CONSOLE_LIMIT = 1024 * 1024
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
