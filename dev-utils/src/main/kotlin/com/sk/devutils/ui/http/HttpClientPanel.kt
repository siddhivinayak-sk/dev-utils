package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.http.CodeLanguage
import com.sk.devutils.util.http.CollectionFiles
import com.sk.devutils.util.http.CollectionItem
import com.sk.devutils.util.http.CurlParseException
import com.sk.devutils.util.http.EnvVariable
import com.sk.devutils.util.http.HttpAuth
import com.sk.devutils.util.http.HttpBody
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpCollection
import com.sk.devutils.util.http.HttpEnvironment
import com.sk.devutils.util.http.HttpField
import com.sk.devutils.util.http.HttpMethods
import com.sk.devutils.util.http.HttpOutcome
import com.sk.devutils.util.http.HttpRequestModel
import com.sk.devutils.util.http.HttpRequestOptions
import com.sk.devutils.util.http.HttpResult
import com.sk.devutils.util.http.HttpVersionChoice
import com.sk.devutils.util.http.ImportException
import com.sk.devutils.util.http.SecretMasker
import com.sk.devutils.util.http.ShellDialect
import com.sk.devutils.util.http.TransferListener
import com.sk.devutils.util.http.capture.InterceptionCa
import com.sk.devutils.util.http.stream.HexView
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JPopupMenu
import javax.swing.JProgressBar
import javax.swing.JMenuItem
import javax.swing.JScrollPane
import javax.swing.JSpinner
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JTextField
import javax.swing.JTree
import javax.swing.SpinnerNumberModel
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

class HttpClientPanel(
    val session: HttpClientSession = HttpClientSession(),
    ca: InterceptionCa? = null
) : JPanel(BorderLayout()), AutoCloseable {

    private enum class BodyType { NONE, RAW, FORM, GRAPHQL }

    private enum class AuthType { NONE, BASIC, BEARER, API_KEY }

    private enum class BodyView { PRETTY, RAW, HEX }

    private val methodBox = JComboBox(HttpMethods.STANDARD.toTypedArray())
    private val urlField = JTextField(40)
    private val queryArea = HttpUi.editArea(Messages.text("http.request.query"), 3)
    private val headersArea = HttpUi.editArea(Messages.text("http.request.headers"), 5)
    private val bodyArea = HttpUi.editArea(Messages.text("http.request.body"), 8)
    private val bodyTypeBox = JComboBox(BodyType.entries.toTypedArray())
    private val contentTypeField = JTextField("application/json", 20)
    private val authTypeBox = JComboBox(AuthType.entries.toTypedArray())
    private val authUser = JTextField(14)
    private val authSecret = JPasswordField(20)
    private val revealBox = JCheckBox(Messages.text("http.reveal"))
    private val followBox = JCheckBox(Messages.text("http.request.follow"), true)
    private val timeoutSpinner = JSpinner(SpinnerNumberModel(DEFAULT_TIMEOUT, 1, MAX_TIMEOUT, 1))
    private val versionBox = JComboBox(HttpVersionChoice.entries.toTypedArray())
    private val envBox = JComboBox<String>()
    private val sendButton = JButton(Messages.text("http.send"))
    private val cancelButton = JButton(Messages.text("http.cancel"))
    private val progress = JProgressBar()
    private val statusLabel = JLabel(" ")
    private val responseHeaders = HttpUi.readOnlyArea(Messages.text("http.response.headers"))
    private val responseBody = HttpUi.readOnlyArea(Messages.text("http.response.body"))
    private val responseTiming = HttpUi.readOnlyArea(Messages.text("http.response.timing"))
    private val responseTls = HttpUi.readOnlyArea(Messages.text("http.response.tls"))
    private val viewBox = JComboBox(BodyView.entries.toTypedArray())
    private val historyModel = DefaultListModel<String>()
    private val historyList = JList(historyModel)
    private val treeRoot = DefaultMutableTreeNode(Messages.text("http.collections"))
    private val treeModel = DefaultTreeModel(treeRoot)
    private val tree = JTree(treeModel)
    private val traffic = HttpTrafficPanel(session) { showModel(it) }
    private val capture = HttpCapturePanel(session, ca) { traffic.refresh() }
    private val webSocket = HttpWebSocketPanel()
    private val sse = HttpSsePanel()
    private val oauth = HttpOAuthPanel { token ->
        authTypeBox.selectedItem = AuthType.BEARER
        authSecret.text = token
    }
    private val tabs = JTabbedPane()
    private var token: FlagToken? = null
    private var lastResult: HttpResult? = null
    private var historyIds: List<String> = emptyList()
    private var updatingEnvironments = false

    init {
        revealBox.addActionListener {
            authSecret.echoChar = if (revealBox.isSelected) 0.toChar() else DEFAULT_ECHO
            session.reveal = revealBox.isSelected
            renderBody()
            refreshHistory()
            traffic.refresh()
        }
        authSecret.echoChar = DEFAULT_ECHO
        HttpUi.choiceLabels(bodyTypeBox, "body")
        HttpUi.choiceLabels(authTypeBox, "auth")
        HttpUi.choiceLabels(viewBox, "view")
        HttpUi.choiceLabels(versionBox, "version")
        cancelButton.isEnabled = false
        progress.isVisible = false
        tabs.addTab(Messages.text("http.tab.request"), requestPanel())
        tabs.addTab(Messages.text("http.tab.response"), responsePanel())
        tabs.addTab(Messages.text("http.tab.traffic"), traffic)
        tabs.addTab(Messages.text("http.tab.capture"), capture)
        tabs.addTab(Messages.text("http.tab.websocket"), webSocket)
        tabs.addTab(Messages.text("http.tab.sse"), sse)
        tabs.addTab(Messages.text("http.tab.oauth"), oauth)
        add(JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sidebar(), tabs).also { it.resizeWeight = SIDE_SPLIT }, BorderLayout.CENTER)
        sendButton.addActionListener { send() }
        cancelButton.addActionListener { token?.flag = true }
        viewBox.addActionListener { renderBody() }
        envBox.addActionListener { selectEnvironment() }
        historyList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) loadHistory()
            }
        })
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) loadFromTree()
            }
        })
        refreshEnvironments()
        refreshCollections()
        refreshHistory()
    }

    fun currentModel(): HttpRequestModel {
        val type = bodyTypeBox.selectedItem as BodyType
        val body = when (type) {
            BodyType.NONE -> HttpBody.None
            BodyType.RAW -> HttpBody.Raw(bodyArea.text, contentTypeField.text.trim().ifEmpty { "text/plain" })
            BodyType.FORM -> HttpBody.Form(pairs(bodyArea.text))
            BodyType.GRAPHQL -> HttpBody.GraphQl(bodyArea.text)
        }
        val secret = String(authSecret.password)
        val auth = when (authTypeBox.selectedItem as AuthType) {
            AuthType.NONE -> HttpAuth.None
            AuthType.BASIC -> HttpAuth.Basic(authUser.text, secret)
            AuthType.BEARER -> HttpAuth.Bearer(secret)
            AuthType.API_KEY -> HttpAuth.ApiKey(authUser.text.trim(), secret)
        }
        val timeout = (timeoutSpinner.value as Number).toLong()
        return HttpRequestModel(
            method = methodBox.selectedItem?.toString().orEmpty().trim().uppercase(),
            url = urlField.text.trim(),
            query = pairs(queryArea.text),
            headers = headerFields(headersArea.text),
            auth = auth,
            body = body,
            version = versionBox.selectedItem as HttpVersionChoice,
            options = HttpRequestOptions(
                followRedirects = followBox.isSelected,
                connectTimeoutSeconds = timeout,
                readTimeoutSeconds = timeout,
                totalTimeoutSeconds = timeout
            )
        )
    }

    fun showModel(model: HttpRequestModel) {
        methodBox.selectedItem = model.method
        urlField.text = model.url
        queryArea.text = model.query.filter { it.enabled }.joinToString("\n") { "${it.name}=${it.value}" }
        headersArea.text = model.headers.filter { it.enabled }.joinToString("\n") { "${it.name}: ${it.value}" }
        when (val body = model.body) {
            is HttpBody.Raw -> {
                bodyTypeBox.selectedItem = BodyType.RAW
                bodyArea.text = body.text
                contentTypeField.text = body.contentType
            }
            is HttpBody.Form -> {
                bodyTypeBox.selectedItem = BodyType.FORM
                bodyArea.text = body.fields.joinToString("\n") { "${it.name}=${it.value}" }
            }
            is HttpBody.GraphQl -> {
                bodyTypeBox.selectedItem = BodyType.GRAPHQL
                bodyArea.text = body.query
            }
            else -> {
                bodyTypeBox.selectedItem = BodyType.NONE
                bodyArea.text = ""
            }
        }
        when (val auth = model.auth) {
            is HttpAuth.Basic -> {
                authTypeBox.selectedItem = AuthType.BASIC
                authUser.text = auth.username
                authSecret.text = auth.password
            }
            is HttpAuth.Bearer -> {
                authTypeBox.selectedItem = AuthType.BEARER
                authSecret.text = auth.token
            }
            is HttpAuth.ApiKey -> {
                authTypeBox.selectedItem = AuthType.API_KEY
                authUser.text = auth.name
                authSecret.text = auth.value
            }
            else -> authTypeBox.selectedItem = AuthType.NONE
        }
        followBox.isSelected = model.options.followRedirects
        versionBox.selectedItem = model.version
        tabs.selectedIndex = 0
    }

    private fun pairs(text: String): List<HttpField> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map {
            val eq = it.indexOf('=')
            if (eq < 0) HttpField(it, "") else HttpField(it.substring(0, eq).trim(), it.substring(eq + 1))
        }

    private fun headerFields(text: String): List<HttpField> =
        text.lines().map { it.trim() }.filter { it.contains(':') && !it.startsWith("#") }.map {
            HttpField(it.substringBefore(':').trim(), it.substringAfter(':').trim())
        }

    private fun requestPanel(): JPanel {
        val line = JPanel(WrapLayout(FlowLayout.LEFT))
        methodBox.isEditable = true
        methodBox.accessibleContext.accessibleName = Messages.text("http.request.method")
        urlField.accessibleContext.accessibleName = "URL"
        line.add(methodBox)
        line.add(urlField)
        line.add(sendButton)
        line.add(cancelButton)
        line.add(progress)
        val env = JPanel(WrapLayout(FlowLayout.LEFT))
        env.add(JLabel(Messages.text("http.env")))
        env.add(envBox)
        env.add(button("http.env.edit") { editEnvironment() })
        env.add(button("http.env.new") { newEnvironment() })
        env.add(JLabel(Messages.text("http.request.timeout")))
        env.add(timeoutSpinner)
        env.add(versionBox)
        env.add(followBox)
        val auth = JPanel(WrapLayout(FlowLayout.LEFT))
        auth.add(JLabel(Messages.text("http.request.auth")))
        auth.add(authTypeBox)
        auth.add(authUser)
        auth.add(authSecret)
        auth.add(revealBox)
        val tools = JPanel(WrapLayout(FlowLayout.LEFT))
        tools.add(button("http.tools.curl") { importCurl() })
        tools.add(button("http.tools.exportCurl") { showCode(CodeLanguage.CURL) })
        tools.add(button("http.tools.code") { showCode() })
        tools.add(button("http.tools.save") { saveToCollection() })
        tools.add(button("http.tools.importFile") { importFile() })
        tools.add(button("http.tools.exportPostman") { exportPostman() })
        tools.add(button("http.tools.exportCollection") { exportCollection() })
        val bodyHead = JPanel(WrapLayout(FlowLayout.LEFT))
        bodyHead.add(JLabel(Messages.text("http.request.body")))
        bodyHead.add(bodyTypeBox)
        bodyHead.add(contentTypeField)
        val north = JPanel()
        north.layout = javax.swing.BoxLayout(north, javax.swing.BoxLayout.Y_AXIS)
        north.add(line)
        north.add(env)
        north.add(auth)
        north.add(tools)
        val fields = JTabbedPane()
        fields.addTab(Messages.text("http.request.query"), JScrollPane(queryArea))
        fields.addTab(Messages.text("http.request.headers"), JScrollPane(headersArea))
        val bodyPanel = JPanel(BorderLayout())
        bodyPanel.add(bodyHead, BorderLayout.NORTH)
        bodyPanel.add(JScrollPane(bodyArea), BorderLayout.CENTER)
        fields.addTab(Messages.text("http.request.body"), bodyPanel)
        val panel = JPanel(BorderLayout())
        panel.add(north, BorderLayout.NORTH)
        panel.add(fields, BorderLayout.CENTER)
        panel.add(statusLabel, BorderLayout.SOUTH)
        return panel
    }

    private fun responsePanel(): JPanel {
        val head = JPanel(WrapLayout(FlowLayout.LEFT))
        head.add(JLabel(Messages.text("http.response.view")))
        head.add(viewBox)
        val bodyPanel = JPanel(BorderLayout())
        bodyPanel.add(head, BorderLayout.NORTH)
        bodyPanel.add(JScrollPane(responseBody), BorderLayout.CENTER)
        val inner = JTabbedPane()
        inner.addTab(Messages.text("http.response.body"), bodyPanel)
        inner.addTab(Messages.text("http.response.headers"), JScrollPane(responseHeaders))
        inner.addTab(Messages.text("http.response.timing"), JScrollPane(responseTiming))
        inner.addTab(Messages.text("http.response.tls"), JScrollPane(responseTls))
        val panel = JPanel(BorderLayout())
        panel.add(inner, BorderLayout.CENTER)
        return panel
    }

    private fun sidebar(): JPanel {
        val side = JTabbedPane()
        val collectionPanel = JPanel(BorderLayout())
        collectionPanel.add(JScrollPane(tree), BorderLayout.CENTER)
        val popup = JPopupMenu()
        popup.add(JMenuItem(Messages.text("http.collections.delete")).also { it.addActionListener { deleteFromTree() } })
        tree.componentPopupMenu = popup
        side.addTab(Messages.text("http.collections"), collectionPanel)
        val historyPanel = JPanel(BorderLayout())
        historyPanel.add(JScrollPane(historyList), BorderLayout.CENTER)
        historyPanel.add(button("http.history.clear") {
            session.history.clear()
            refreshHistory()
        }, BorderLayout.SOUTH)
        side.addTab(Messages.text("http.history"), historyPanel)
        val panel = JPanel(BorderLayout())
        panel.add(side, BorderLayout.CENTER)
        panel.preferredSize = Dimension(SIDEBAR_WIDTH, 0)
        return panel
    }

    private fun button(key: String, action: () -> Unit): JButton {
        val button = JButton(Messages.text(key))
        button.addActionListener { action() }
        return button
    }

    private fun send() {
        val model = currentModel()
        val missing = session.unresolved(model)
        if (missing.isNotEmpty()) {
            statusLabel.text = Messages.text("http.unresolved", missing.joinToString(", "))
            return
        }
        val flag = FlagToken()
        token = flag
        busy(true)
        statusLabel.text = Messages.text("http.sending")
        val listener = TransferListener { p ->
            HttpUi.onEdt {
                progress.isIndeterminate = p.total <= 0
                if (p.total > 0) progress.value = (p.transferred * PERCENT / p.total).toInt()
            }
        }
        val hook = HttpUi.hook(this)
        HttpUi.background("http-client-send") {
            val outcome = try {
                Result.success(session.send(model, hook, flag, listener))
            } catch (e: Exception) {
                Result.failure(e)
            }
            HttpUi.onEdt {
                busy(false)
                outcome.onSuccess { show(it.outcome) }.onFailure { statusLabel.text = HttpUi.failureText(it) }
                refreshHistory()
                refreshEnvironments()
                traffic.refresh()
            }
        }
    }

    private fun busy(working: Boolean) {
        sendButton.isEnabled = !working
        cancelButton.isEnabled = working
        progress.isVisible = working
        progress.isIndeterminate = working
    }

    private fun show(outcome: HttpOutcome) {
        when (outcome) {
            is HttpOutcome.Failure -> {
                lastResult = null
                statusLabel.text = "${outcome.failure.stage}: ${outcome.failure.message}"
                responseHeaders.text = ""
                responseBody.text = ""
                responseTiming.text = ""
                responseTls.text = Messages.text("http.tls.none")
            }
            is HttpOutcome.Success -> {
                val result = outcome.result
                lastResult = result
                statusLabel.text = "${result.status} ${result.reason}  ${result.elapsedMillis} ms  ${result.decodedSize} B"
                responseHeaders.text = result.headers.entries.joinToString("\n") { (name, values) ->
                    values.joinToString("\n") { "$name: ${if (session.reveal || !SecretMasker.isSecretHeader(name)) it else SecretMasker.mask(it)}" }
                }
                responseTiming.text = timingText(result)
                responseTls.text = tlsText(result)
                renderBody()
                tabs.selectedIndex = 1
            }
        }
    }

    private fun timingText(result: HttpResult): String = buildString {
        appendLine(Messages.text("http.response.total", result.elapsedMillis))
        appendLine(Messages.text("http.response.attempts", result.attempts))
        appendLine(Messages.text("http.response.sizes", result.rawSize, result.decodedSize))
        result.redirects.forEach { appendLine("${it.status} -> ${if (session.reveal) it.uri else SecretMasker.maskUrl(it.uri.toString())}") }
        result.evaluation.assertions.forEach { appendLine("${if (it.passed) "PASS" else "FAIL"} ${it.description}") }
        result.evaluation.extracted.forEach { (name, _) -> appendLine(Messages.text("http.response.extracted", name)) }
        result.warnings.forEach { appendLine(Messages.text("utility.http-client.warning.${it.name}")) }
    }

    private fun tlsText(result: HttpResult): String =
        result.tls?.describe() ?: if (result.finalUri.scheme.equals("https", true)) {
            Messages.text("http.tls.https", result.finalUri.host, result.finalUri.port.takeIf { it > 0 } ?: HTTPS_PORT)
        } else {
            Messages.text("http.tls.none")
        }

    private fun renderBody() {
        val result = lastResult ?: return
        val limit = DISPLAY_LIMIT
        val view = viewBox.selectedItem as BodyView
        val preview = result.preview(limit)
        val text = when (view) {
            BodyView.HEX -> HexView.render(preview.bytes)
            BodyView.RAW -> String(preview.bytes, com.sk.devutils.util.http.ResponseEvaluator.charsetOf(result.headers))
            BodyView.PRETTY -> pretty(String(preview.bytes, com.sk.devutils.util.http.ResponseEvaluator.charsetOf(result.headers)))
        }
        responseBody.text = text + if (preview.truncated) "\n" + Messages.text("http.response.truncated", limit, preview.totalSize) else ""
        responseBody.caretPosition = 0
    }

    private fun pretty(raw: String): String {
        val trimmed = raw.trimStart()
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return raw
        return runCatching {
            com.sk.devutils.util.http.HttpModelJson.mapper.let { it.writerWithDefaultPrettyPrinter().writeValueAsString(it.readTree(raw)) }
        }.getOrDefault(raw)
    }

    private fun refreshHistory() {
        val entries = session.history.entries(session.reveal)
        historyIds = entries.map { it.id }
        historyModel.clear()
        entries.forEach {
            val url = if (session.reveal) it.request.url else SecretMasker.maskUrl(it.request.url)
            historyModel.addElement("${it.status ?: it.failure?.stage ?: "-"}  ${it.request.method} $url  ${it.elapsedMillis} ms")
        }
    }

    private fun loadHistory() {
        val index = historyList.selectedIndex
        val id = historyIds.getOrNull(index) ?: return
        session.history.entries(true).firstOrNull { it.id == id }?.let { showModel(it.request) }
    }

    private fun refreshEnvironments() {
        updatingEnvironments = true
        val set = session.environments
        val selected = set.activeName
        envBox.removeAllItems()
        envBox.addItem(NO_ENVIRONMENT)
        set.environments.forEach { envBox.addItem(it.name) }
        envBox.selectedItem = selected ?: NO_ENVIRONMENT
        updatingEnvironments = false
    }

    private fun selectEnvironment() {
        if (updatingEnvironments) return
        val name = envBox.selectedItem as? String ?: return
        session.environments = session.environments.select(name.takeIf { it != NO_ENVIRONMENT && it.isNotEmpty() })
    }

    private fun newEnvironment() {
        val name = DialogSupport.input(this, Messages.text("http.env.name"), Messages.text("http.title"))?.trim().orEmpty()
        if (name.isEmpty() || session.environments.environments.any { it.name == name }) return
        session.environments = session.environments.copy(environments = session.environments.environments + HttpEnvironment(name)).select(name)
        refreshEnvironments()
    }

    private fun editEnvironment() {
        val active = session.environments.active ?: return
        val area = HttpUi.editArea(Messages.text("http.env.variables"), ENV_ROWS)
        area.text = active.variables.joinToString("\n") {
            val value = if (it.secret && !session.reveal) SecretMasker.mask(it.value) else it.value
            (if (it.secret) "secret:" else "") + "${it.name}=$value"
        }
        val pane = JScrollPane(area)
        pane.preferredSize = Dimension(ENV_WIDTH, ENV_HEIGHT)
        val choice = DialogSupport.confirm(
            this, arrayOf(Messages.text("http.env.help"), pane), active.name, JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE
        )
        if (choice != JOptionPane.OK_OPTION) return
        val old = active.variables.associateBy { it.name }
        val variables = area.text.lines().map { it.trim() }.filter { it.contains('=') }.map { line ->
            val secret = line.startsWith("secret:")
            val body = line.removePrefix("secret:")
            val name = body.substringBefore('=').trim()
            var value = body.substringAfter('=')
            if (secret && value == SecretMasker.MASK && old[name] != null) value = old[name]!!.value
            EnvVariable(name, value, secret)
        }
        val updated = active.copy(variables = variables)
        session.environments = session.environments.copy(
            environments = session.environments.environments.map { if (it.name == active.name) updated else it }
        )
    }

    private fun importCurl() {
        val area = HttpUi.editArea("cURL", CURL_ROWS)
        val pane = JScrollPane(area)
        pane.preferredSize = Dimension(ENV_WIDTH, ENV_HEIGHT)
        val choice = DialogSupport.confirm(
            this, pane, Messages.text("http.tools.curl"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE
        )
        if (choice != JOptionPane.OK_OPTION) return
        try {
            val imported = session.importCurl(area.text)
            showModel(imported.request)
            if (imported.warnings.isNotEmpty()) HttpUi.info(this, imported.warnings.joinToString("\n"))
        } catch (e: CurlParseException) {
            HttpUi.error(this, e.message.orEmpty())
        }
    }

    private fun showCode(initialLanguage: CodeLanguage? = null) {
        val model = currentModel()
        val language = JComboBox(CodeLanguage.entries.toTypedArray())
        if (initialLanguage != null) language.selectedItem = initialLanguage
        val shell = JComboBox(ShellDialect.entries.toTypedArray())
        val area = HttpUi.readOnlyArea(Messages.text("http.tools.code"))
        val render = {
            area.text = try {
                session.generateCode(model, language.selectedItem as CodeLanguage, shell.selectedItem as ShellDialect)
            } catch (e: RuntimeException) {
                HttpUi.failureText(e)
            }
            area.caretPosition = 0
        }
        language.addActionListener { render() }
        shell.addActionListener { render() }
        render()
        val head = JPanel(WrapLayout(FlowLayout.LEFT))
        head.add(language)
        head.add(shell)
        head.add(JButton(Messages.text("http.copy")).also { b ->
            b.addActionListener {
                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(area.text), null)
            }
        })
        val panel = JPanel(BorderLayout())
        panel.add(head, BorderLayout.NORTH)
        panel.add(JScrollPane(area), BorderLayout.CENTER)
        panel.preferredSize = Dimension(ENV_WIDTH, ENV_HEIGHT)
        DialogSupport.message(this, panel, Messages.text("http.tools.code"), JOptionPane.PLAIN_MESSAGE)
    }

    private fun saveToCollection() {
        val model = currentModel()
        val name = DialogSupport.input(
            this, Messages.text("http.collections.requestName"), Messages.text("http.title"), model.name.ifEmpty { "${model.method} ${model.url}" }
        )?.trim().orEmpty()
        if (name.isEmpty()) return
        val saved = model.copy(name = name)
        if (session.collections.isEmpty()) session.collections += HttpCollection(Messages.text("http.collections.default"))
        val first = session.collections[0]
        session.collections[0] = first.copy(items = first.items + CollectionItem.Request(saved))
        refreshCollections()
    }

    private fun refreshCollections() {
        treeRoot.removeAllChildren()
        session.collections.forEach { treeRoot.add(node(it.name, it)) }
        session.collections.forEachIndexed { index, collection ->
            val parent = treeRoot.getChildAt(index) as DefaultMutableTreeNode
            collection.items.forEach { parent.add(itemNode(it)) }
        }
        treeModel.reload()
        for (row in 0 until tree.rowCount) tree.expandRow(row)
    }

    private fun node(label: String, payload: Any) = DefaultMutableTreeNode(TreeEntry(label, payload))

    private fun itemNode(item: CollectionItem): DefaultMutableTreeNode {
        val result = node(item.name.ifEmpty { "(unnamed)" }, item)
        if (item is CollectionItem.Folder) item.items.forEach { result.add(itemNode(it)) }
        return result
    }

    private class TreeEntry(val label: String, val payload: Any) {
        override fun toString(): String = label
    }

    private fun loadFromTree() {
        val entry = (tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? TreeEntry ?: return
        val item = entry.payload as? CollectionItem.Request ?: return
        showModel(item.model)
    }

    private fun deleteFromTree() {
        val selected = tree.lastSelectedPathComponent as? DefaultMutableTreeNode ?: return
        val entry = selected.userObject as? TreeEntry ?: return
        val payload = entry.payload
        if (payload is HttpCollection) {
            session.collections.remove(payload)
        } else {
            val parent = selected.parent as? DefaultMutableTreeNode ?: return
            val parentPayload = (parent.userObject as? TreeEntry)?.payload
            val index = session.collections.indexOfFirst { it === parentPayload }
            if (index >= 0) {
                session.collections[index] = session.collections[index].copy(items = session.collections[index].items - payload as CollectionItem)
            } else {
                return
            }
        }
        refreshCollections()
    }

    private fun importFile() {
        val kinds = arrayOf("Postman collection", "Postman environment", "OpenAPI 3", "Dev Utils collection", "Dev Utils environments")
        val kind = DialogSupport.input(
            this, Messages.text("http.import.kind"), Messages.text("http.tools.importFile"),
            kinds[0], JOptionPane.PLAIN_MESSAGE, kinds
        ) ?: return
        val path = HttpUi.chooseOpen(this) ?: return
        try {
            val report = when (kind) {
                kinds[0] -> session.importPostman(path)
                kinds[1] -> session.importPostmanEnvironment(path)
                kinds[2] -> session.importOpenApi(path)
                kinds[3] -> {
                    session.collections += CollectionFiles.read(path)
                    null
                }
                else -> {
                    session.environments = com.sk.devutils.util.http.EnvironmentFiles.read(path)
                    null
                }
            }
            refreshCollections()
            refreshEnvironments()
            HttpUi.info(this, report?.render() ?: Messages.text("http.import.done"))
        } catch (e: ImportException) {
            HttpUi.error(this, e.message.orEmpty())
        } catch (e: java.io.IOException) {
            HttpUi.error(this, HttpUi.failureText(e))
        } catch (e: RuntimeException) {
            HttpUi.error(this, HttpUi.failureText(e))
        }
    }

    private fun selectedCollection(): HttpCollection? = session.collections.firstOrNull()

    private fun exportPostman() {
        val collection = selectedCollection() ?: return
        val secrets = confirmSecrets() ?: return
        val export = session.exportPostman(collection, secrets)
        if (HttpUi.saveText(this, export.text, "${collection.name}.postman_collection.json") && export.report.notes.isNotEmpty()) {
            HttpUi.info(this, export.report.render())
        }
    }

    private fun exportCollection() {
        val collection = selectedCollection() ?: return
        val secrets = confirmSecrets() ?: return
        val path = HttpUi.chooseSave(this, "${collection.name}.json") ?: return
        try {
            CollectionFiles.write(path, collection, secrets)
        } catch (e: java.io.IOException) {
            HttpUi.error(this, HttpUi.failureText(e))
        }
    }

    private fun confirmSecrets(): Boolean? {
        val choice = DialogSupport.confirm(
            this, Messages.text("http.includeSecrets.ask"), Messages.text("http.warning.title"),
            JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE
        )
        return when (choice) {
            JOptionPane.YES_OPTION -> true
            JOptionPane.NO_OPTION -> false
            else -> null
        }
    }

    override fun close() {
        token?.flag = true
        capture.close()
        webSocket.close()
        sse.close()
    }

    companion object {
        private const val DEFAULT_TIMEOUT = 30
        private const val MAX_TIMEOUT = 300
        private const val SIDEBAR_WIDTH = 260
        private const val SIDE_SPLIT = 0.0
        private const val ENV_ROWS = 10
        private const val CURL_ROWS = 8
        private const val ENV_WIDTH = 640
        private const val ENV_HEIGHT = 320
        private const val DISPLAY_LIMIT = 1024 * 1024
        private const val PERCENT = 100L
        private const val HTTPS_PORT = 443
        private const val NO_ENVIRONMENT = ""
        private val DEFAULT_ECHO = '\u2022'
    }
}
