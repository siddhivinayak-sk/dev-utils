package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.ui.editor.RichEditor
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.http.CodeLanguage
import com.sk.devutils.util.http.CollectionFiles
import com.sk.devutils.util.http.CollectionItem
import com.sk.devutils.util.http.CollectionEditor
import com.sk.devutils.util.http.CollectionLocation
import com.sk.devutils.util.http.CurlParseException
import com.sk.devutils.util.http.EnvVariable
import com.sk.devutils.util.http.HttpAuth
import com.sk.devutils.util.http.HttpBody
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpCollection
import com.sk.devutils.util.http.HttpEnvironment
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
import java.awt.CardLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Paths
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

    private enum class BodyType { NONE, RAW, FORM, MULTIPART, BINARY, GRAPHQL }

    private enum class AuthType { NONE, BASIC, BEARER, API_KEY, DIGEST, CUSTOM_HEADER, AWS_SIGV4, JWT_BEARER, OAUTH1, HAWK, EDGEGRID, ASAP }

    private enum class BodyView { PRETTY, RAW, HEX }

    private val methodBox = JComboBox(HttpMethods.STANDARD.toTypedArray())
    private val urlField = JTextField(40)
    private val queryFields = HttpFieldsPanel(Messages.text("http.request.query"))
    private val headerFields = HttpFieldsPanel(Messages.text("http.request.headers"))
    private val formFields = HttpFieldsPanel(Messages.text("http.request.body"))
    private val multipartFields = HttpMultipartPanel()
    private val bodyArea = RichEditor(withExample = false)
    private val bodyParser = HttpBodyParser()
    private val bodyWarning = JLabel(" ")
    private val graphQlQuery = HttpUi.editArea(Messages.text("http.graphql.query"), 6)
    private val graphQlVariables = HttpUi.editArea(Messages.text("http.graphql.variables"), 4)
    private val graphQlOperation = JTextField(20)
    private val binaryFile = JTextField(30)
    private val binaryContentType = JComboBox(arrayOf("application/octet-stream", "application/pdf", "image/png", "image/jpeg"))
    private val bodyCards = JPanel(CardLayout())
    private val bodyTypeBox = JComboBox(BodyType.entries.toTypedArray())
    private val contentTypeBox = JComboBox(arrayOf("application/json", "application/xml", "text/plain", "text/html", "application/octet-stream"))
    private val authTypeBox = JComboBox(AuthType.entries.toTypedArray())
    private val openOAuth = JButton(Messages.text("http.request.openOAuth"))
    private val authUser = JTextField(14)
    private val authSecret = JPasswordField(20)
    private val apiKeyQuery = JCheckBox(Messages.text("http.request.apiKeyQuery"))
    private val awsRegion = JTextField(10)
    private val awsService = JTextField(10)
    private val awsSession = JPasswordField(16)
    private val jwtAuth = HttpJwtAuthPanel()
    private val asapAuth = HttpJwtAuthPanel()
    private val oauth1Auth = HttpOAuth1Panel()
    private val hawkAlgorithm = JComboBox(arrayOf("sha256", "sha1"))
    private val hawkExtension = JTextField(16)
    private val hawkHashPayload = JCheckBox(Messages.text("http.hawk.hashPayload"))
    private val edgeGridAuth = HttpEdgeGridPanel()
    private val revealBox = JCheckBox(Messages.text("http.reveal"))
    private val followBox = JCheckBox(Messages.text("http.request.follow"), true)
    private val timeoutSpinner = JSpinner(SpinnerNumberModel(DEFAULT_TIMEOUT, 1, MAX_TIMEOUT, 1))
    private val versionBox = JComboBox(HttpVersionChoice.entries.toTypedArray())
    private val envBox = JComboBox<String>()
    private val sendButton = JButton(Messages.text("http.send"))
    private val cancelButton = JButton(Messages.text("http.cancel"))
    private val progress = JProgressBar()
    private val warningDialogs = JCheckBox(Messages.text("http.warning.dialogs"))
    private val statusLabel = JLabel(" ")
    private val responseHeaders = HttpUi.readOnlyArea(Messages.text("http.response.headers"))
    private val responseBody = HttpUi.readOnlyArea(Messages.text("http.response.body"))
        .apply { text = Messages.text("http.response.empty") }
    private val responseHtml = HttpHtmlPreviewPanel()
    private val htmlNotice = JLabel(Messages.text("http.response.htmlNotice"))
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
    private var oauthAppliedBearer: String? = null
    private val oauth = HttpOAuthPanel({ warningDialogs.isSelected }) { token ->
        if (token.isNotEmpty()) {
            authTypeBox.selectedItem = AuthType.BEARER
            authSecret.text = token
        } else if (authTypeBox.selectedItem == AuthType.BEARER && String(authSecret.password) == oauthAppliedBearer) {
            authSecret.text = ""
        }
        oauthAppliedBearer = token.takeIf { it.isNotEmpty() }
    }
    private val tabs = JTabbedPane()
    private var token: FlagToken? = null
    private var sendWorker: Thread? = null
    private val collectionEditor = CollectionEditor(session.collections)
    private val collectionActions = mutableListOf<Pair<javax.swing.AbstractButton, () -> Boolean>>()
    private val updateRequestButton = HttpUi.iconButton("http.collections.update", ActionIcons.UPDATE) { updateCollectionRequest() }
    private var lastResult: HttpResult? = null
    private var historyIds: List<String> = emptyList()
    private var updatingEnvironments = false
    private var htmlPreviewSelected = false

    init {
        asapAuth.show(HttpAuth.JwtBearer(signAlgorithm = "RS256", expiresInSeconds = 3600))
        revealBox.addActionListener {
            authSecret.echoChar = if (revealBox.isSelected) 0.toChar() else DEFAULT_ECHO
            awsSession.echoChar = if (revealBox.isSelected) 0.toChar() else DEFAULT_ECHO
            jwtAuth.reveal(revealBox.isSelected)
            asapAuth.reveal(revealBox.isSelected)
            oauth1Auth.reveal(revealBox.isSelected)
            edgeGridAuth.reveal(revealBox.isSelected)
            session.reveal = revealBox.isSelected
            renderBody()
            refreshHistory()
            traffic.refresh()
        }
        authSecret.echoChar = DEFAULT_ECHO
        awsSession.echoChar = DEFAULT_ECHO
        urlField.putClientProperty("JTextField.placeholderText", Messages.text("http.request.urlPlaceholder"))
        contentTypeBox.isEditable = true
        binaryContentType.isEditable = true
        authTypeBox.addActionListener { updateAuthFields() }
        bodyTypeBox.addActionListener { updateBodyType() }
        responseHtml.accessibleContext.accessibleName = Messages.text("http.response.html")
        bodyArea.textArea.accessibleContext.accessibleName = Messages.text("http.request.body")
        bodyArea.textArea.addParser(bodyParser)
        bodyArea.textArea.addPropertyChangeListener("RSTA.parserNotices") {
            bodyWarning.text = bodyArea.textArea.parserNotices.firstOrNull()?.message ?: " "
        }
        contentTypeBox.addActionListener { updateBodySyntax() }
        (contentTypeBox.editor.editorComponent as JTextField).document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = updateBodySyntax()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = updateBodySyntax()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = updateBodySyntax()
        })
        HttpUi.choiceLabels(bodyTypeBox, "body")
        HttpUi.choiceLabels(authTypeBox, "auth")
        HttpUi.choiceLabels(viewBox, "view")
        HttpUi.choiceLabels(versionBox, "version")
        cancelButton.isEnabled = false
        cancelButton.icon = ActionIcons.cancel()
        sendButton.icon = ActionIcons.run()
        ActionButtons.configure(cancelButton, ActionIcons.CANCEL)
        ActionButtons.configure(openOAuth, ActionIcons.KEY)
        progress.isVisible = false
        val request = requestPanel().apply { minimumSize = Dimension(0, 160) }
        val response = responsePanel().apply { minimumSize = Dimension(0, 120) }
        tabs.addTab(Messages.text("http.tab.request"), HttpUi.splitPane(JSplitPane.VERTICAL_SPLIT, request, response).apply {
            name = "http.requestResponse"
        })
        tabs.addTab(Messages.text("http.tab.traffic"), traffic)
        tabs.addTab(Messages.text("http.tab.capture"), capture)
        tabs.addTab(Messages.text("http.tab.websocket"), webSocket)
        tabs.addTab(Messages.text("http.tab.sse"), sse)
        tabs.addTab(Messages.text("http.tab.oauth"), oauth)
        openOAuth.addActionListener { tabs.selectedComponent = oauth }
        tabs.minimumSize = Dimension(0, 0)
        add(JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sidebar(), tabs).apply {
            resizeWeight = SIDE_SPLIT
            isContinuousLayout = true
            isOneTouchExpandable = true
            dividerLocation = SIDEBAR_WIDTH
        }, BorderLayout.CENTER)
        sendButton.addActionListener { send() }
        cancelButton.addActionListener { token?.flag = true; sendWorker?.interrupt() }
        val sendKey = javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, java.awt.event.InputEvent.CTRL_DOWN_MASK)
        val sendAction = object : javax.swing.AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) {
                if (tabs.selectedIndex == 0 && sendButton.isEnabled) send()
            }
        }
        getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(sendKey, "send")
        actionMap.put("send", sendAction)
        listOf(bodyArea.textArea, graphQlQuery, graphQlVariables).forEach {
            it.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).put(sendKey, "send")
            it.actionMap.put("send", sendAction)
        }
        sendButton.toolTipText = Messages.text("http.send.shortcut")
        viewBox.addActionListener { renderBody() }
        envBox.addActionListener { selectEnvironment() }
        envBox.accessibleContext.accessibleName = Messages.text("http.env")
        envBox.renderer = object : javax.swing.DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?, value: Any?, index: Int, selected: Boolean, focus: Boolean
            ): java.awt.Component =
                super.getListCellRendererComponent(list,
                    if (value == NO_ENVIRONMENT) Messages.text("http.env.none") else value, index, selected, focus)
        }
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
        tree.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).put(
            javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0), "openRequest"
        )
        tree.actionMap.put("openRequest", object : javax.swing.AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) = loadFromTree()
        })
        refreshEnvironments()
        refreshCollections()
        refreshHistory()
        updateAuthFields()
        updateBodyType()
    }

    fun currentModel(): HttpRequestModel {
        val type = bodyTypeBox.selectedItem as BodyType
        val body = when (type) {
            BodyType.NONE -> HttpBody.None
            BodyType.RAW -> HttpBody.Raw(bodyArea.text, contentTypeBox.editor.item?.toString()?.trim().orEmpty().ifEmpty { "text/plain" })
            BodyType.FORM -> HttpBody.Form(formFields.fields())
            BodyType.MULTIPART -> HttpBody.Multipart(multipartFields.parts())
            BodyType.BINARY -> {
                require(binaryFile.text.isNotBlank()) { Messages.text("http.multipart.missingFile") }
                HttpBody.Binary(Paths.get(binaryFile.text), binaryContentType.editor.item?.toString()?.trim().orEmpty().ifEmpty {
                    "application/octet-stream"
                })
            }
            BodyType.GRAPHQL -> HttpBody.GraphQl(
                graphQlQuery.text, graphQlVariables.text, graphQlOperation.text.trim().ifEmpty { null }
            )
        }
        val secret = String(authSecret.password)
        val auth = when (authTypeBox.selectedItem as AuthType) {
            AuthType.NONE -> HttpAuth.None
            AuthType.BASIC -> HttpAuth.Basic(authUser.text, secret)
            AuthType.BEARER -> HttpAuth.Bearer(secret)
            AuthType.API_KEY -> HttpAuth.ApiKey(authUser.text.trim(), secret, apiKeyQuery.isSelected)
            AuthType.DIGEST -> HttpAuth.Digest(authUser.text, secret)
            AuthType.CUSTOM_HEADER -> HttpAuth.CustomHeader(authUser.text.trim(), secret)
            AuthType.AWS_SIGV4 -> HttpAuth.AwsSigV4(
                authUser.text.trim(), secret, awsRegion.text.trim(), awsService.text.trim(),
                String(awsSession.password).ifEmpty { null }
            )
            AuthType.JWT_BEARER -> jwtAuth.auth()
            AuthType.OAUTH1 -> oauth1Auth.auth()
            AuthType.HAWK -> HttpAuth.Hawk(
                authUser.text, secret, hawkAlgorithm.editor.item?.toString()?.trim().orEmpty(), hawkExtension.text,
                hawkHashPayload.isSelected
            )
            AuthType.EDGEGRID -> edgeGridAuth.auth()
            AuthType.ASAP -> HttpAuth.Asap(asapAuth.auth())
        }
        val timeout = (timeoutSpinner.value as Number).toLong()
        return HttpRequestModel(
            method = methodBox.selectedItem?.toString().orEmpty().trim().uppercase(),
            url = urlField.text.trim(),
            query = queryFields.fields(),
            headers = headerFields.fields(),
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
        queryFields.setFields(model.query)
        headerFields.setFields(model.headers)
        when (val body = model.body) {
            is HttpBody.Raw -> {
                bodyTypeBox.selectedItem = BodyType.RAW
                bodyArea.text = body.text
                contentTypeBox.selectedItem = body.contentType
            }
            is HttpBody.Form -> {
                bodyTypeBox.selectedItem = BodyType.FORM
                formFields.setFields(body.fields)
            }
            is HttpBody.GraphQl -> {
                bodyTypeBox.selectedItem = BodyType.GRAPHQL
                graphQlQuery.text = body.query
                graphQlVariables.text = body.variables
                graphQlOperation.text = body.operationName.orEmpty()
            }
            is HttpBody.Multipart -> {
                bodyTypeBox.selectedItem = BodyType.MULTIPART
                multipartFields.setParts(body.parts)
            }
            is HttpBody.Binary -> {
                bodyTypeBox.selectedItem = BodyType.BINARY
                binaryFile.text = body.file.toString()
                binaryContentType.selectedItem = body.contentType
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
                apiKeyQuery.isSelected = auth.inQuery
            }
            is HttpAuth.Digest -> {
                authTypeBox.selectedItem = AuthType.DIGEST
                authUser.text = auth.username
                authSecret.text = auth.password
            }
            is HttpAuth.CustomHeader -> {
                authTypeBox.selectedItem = AuthType.CUSTOM_HEADER
                authUser.text = auth.name
                authSecret.text = auth.value
            }
            is HttpAuth.AwsSigV4 -> {
                authTypeBox.selectedItem = AuthType.AWS_SIGV4
                authUser.text = auth.accessKey
                authSecret.text = auth.secretKey
                awsRegion.text = auth.region
                awsService.text = auth.service
                awsSession.text = auth.sessionToken.orEmpty()
            }
            is HttpAuth.JwtBearer -> {
                authTypeBox.selectedItem = AuthType.JWT_BEARER
                jwtAuth.show(auth)
            }
            is HttpAuth.OAuth1 -> {
                authTypeBox.selectedItem = AuthType.OAUTH1
                oauth1Auth.show(auth)
            }
            is HttpAuth.Hawk -> {
                authTypeBox.selectedItem = AuthType.HAWK
                authUser.text = auth.id
                authSecret.text = auth.key
                hawkAlgorithm.selectedItem = auth.algorithm
                hawkExtension.text = auth.extension
                hawkHashPayload.isSelected = auth.hashPayload
            }
            is HttpAuth.EdgeGrid -> {
                authTypeBox.selectedItem = AuthType.EDGEGRID
                edgeGridAuth.show(auth)
            }
            is HttpAuth.Asap -> {
                authTypeBox.selectedItem = AuthType.ASAP
                asapAuth.show(auth.jwt)
            }
            HttpAuth.None -> authTypeBox.selectedItem = AuthType.NONE
        }
        followBox.isSelected = model.options.followRedirects
        versionBox.selectedItem = model.version
        tabs.selectedIndex = 0
    }

    private fun requestPanel(): JPanel {
        val line = JPanel(BorderLayout(6, 0))
        methodBox.isEditable = true
        methodBox.accessibleContext.accessibleName = Messages.text("http.request.method")
        urlField.accessibleContext.accessibleName = "URL"
        line.add(methodBox, BorderLayout.WEST)
        line.add(urlField, BorderLayout.CENTER)
        val sendControls = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0))
        sendControls.add(sendButton)
        sendControls.add(cancelButton)
        sendControls.add(progress)
        line.add(sendControls, BorderLayout.EAST)
        val env = JPanel(WrapLayout(FlowLayout.LEFT))
        env.add(JLabel(Messages.text("http.env")))
        env.add(envBox)
        env.add(ActionButtons.button("http.env.manage", ActionIcons.RENAME, primary = true) { manageEnvironments() })
        env.add(HttpUi.iconButton("http.env.new", ActionIcons.NEW_COLLECTION) { newEnvironment() })
        val settings = JPanel(WrapLayout(FlowLayout.LEFT))
        settings.add(JLabel(Messages.text("http.request.timeout")))
        settings.add(timeoutSpinner)
        settings.add(versionBox)
        settings.add(followBox)
        settings.add(warningDialogs)
        val auth = JPanel(WrapLayout(FlowLayout.LEFT))
        auth.add(JLabel(Messages.text("http.request.auth")))
        auth.add(authTypeBox)
        auth.add(authUser)
        auth.add(authSecret)
        auth.add(openOAuth)
        auth.add(apiKeyQuery)
        auth.add(awsRegion)
        auth.add(awsService)
        auth.add(awsSession)
        auth.add(jwtAuth)
        auth.add(asapAuth)
        auth.add(oauth1Auth)
        hawkAlgorithm.isEditable = true
        hawkAlgorithm.accessibleContext.accessibleName = Messages.text("http.hawk.algorithm")
        hawkExtension.putClientProperty("JTextField.placeholderText", Messages.text("http.hawk.extension"))
        hawkExtension.accessibleContext.accessibleName = Messages.text("http.hawk.extension")
        auth.add(hawkAlgorithm)
        auth.add(hawkExtension)
        auth.add(hawkHashPayload)
        auth.add(edgeGridAuth)
        auth.add(revealBox)
        val tools = JPanel(WrapLayout(FlowLayout.LEFT))
        tools.add(HttpUi.iconButton("http.tools.curl", ActionIcons.PASTE) { importCurl() })
        tools.add(HttpUi.iconButton("http.tools.exportCurl", ActionIcons.EXPORT) { showCode(CodeLanguage.CURL) })
        tools.add(HttpUi.iconButton("http.tools.code", ActionIcons.GENERATE) { showCode() })
        tools.add(HttpUi.iconButton("http.tools.save", ActionIcons.SAVE_COLLECTION) { saveToCollection() })
        tools.add(updateRequestButton)
        tools.add(HttpUi.iconButton("http.tools.importFile", ActionIcons.IMPORT) { importFile() })
        tools.add(HttpUi.iconButton("http.tools.exportPostman", ActionIcons.EXPORT) { exportPostman() })
        tools.add(HttpUi.iconButton("http.tools.exportCollection", ActionIcons.EXPORT) { exportCollection() })
        val bodyHead = JPanel(WrapLayout(FlowLayout.LEFT))
        bodyHead.add(JLabel(Messages.text("http.request.body")))
        bodyHead.add(bodyTypeBox)
        bodyHead.add(contentTypeBox)
        val toolbar = JPanel(WrapLayout(FlowLayout.LEFT, 0, 0))
        toolbar.add(env)
        toolbar.add(tools)
        val north = JPanel(BorderLayout())
        north.add(line, BorderLayout.NORTH)
        north.add(toolbar, BorderLayout.CENTER)
        val fields = JTabbedPane()
        fields.addTab(Messages.text("http.request.auth"), auth)
        fields.addTab(Messages.text("http.request.query"), queryFields)
        fields.addTab(Messages.text("http.request.headers"), headerFields)
        val bodyPanel = JPanel(BorderLayout())
        bodyPanel.add(bodyHead, BorderLayout.NORTH)
        bodyCards.add(JPanel(), BodyType.NONE.name)
        val rawPanel = JPanel(BorderLayout())
        rawPanel.add(bodyArea, BorderLayout.CENTER)
        rawPanel.add(bodyWarning, BorderLayout.SOUTH)
        bodyCards.add(rawPanel, BodyType.RAW.name)
        bodyCards.add(formFields, BodyType.FORM.name)
        bodyCards.add(multipartFields, BodyType.MULTIPART.name)
        val binaryPanel = JPanel(WrapLayout(FlowLayout.LEFT))
        binaryFile.accessibleContext.accessibleName = Messages.text("http.multipart.file")
        binaryFile.putClientProperty("JTextField.placeholderText", Messages.text("http.multipart.filePlaceholder"))
        binaryPanel.add(binaryFile)
        binaryPanel.add(button("http.multipart.chooseFile") {
            HttpUi.chooseOpen(this)?.let { binaryFile.text = it.toString() }
        })
        binaryPanel.add(binaryContentType)
        bodyCards.add(binaryPanel, BodyType.BINARY.name)
        val graphQlPanel = JPanel(BorderLayout())
        val operation = JPanel(FlowLayout(FlowLayout.LEFT))
        operation.add(JLabel(Messages.text("http.graphql.operation")))
        operation.add(graphQlOperation)
        graphQlPanel.add(operation, BorderLayout.NORTH)
        graphQlPanel.add(JSplitPane(JSplitPane.VERTICAL_SPLIT, JScrollPane(graphQlQuery), JScrollPane(graphQlVariables)).also {
            it.resizeWeight = 0.6
        }, BorderLayout.CENTER)
        bodyCards.add(graphQlPanel, BodyType.GRAPHQL.name)
        bodyPanel.add(bodyCards, BorderLayout.CENTER)
        fields.addTab(Messages.text("http.request.body"), bodyPanel)
        fields.addTab(Messages.text("http.request.settings"), settings)
        val panel = JPanel(BorderLayout())
        panel.add(north, BorderLayout.NORTH)
        panel.add(fields, BorderLayout.CENTER)
        return panel
    }

    private fun updateBodyType() {
        val type = bodyTypeBox.selectedItem as BodyType
        contentTypeBox.isVisible = type == BodyType.RAW
        (bodyCards.layout as CardLayout).show(bodyCards, type.name)
        bodyCards.revalidate()
        bodyCards.repaint()
        updateBodySyntax()
    }

    private fun updateBodySyntax() {
        bodyParser.contentType = contentTypeBox.editor.item?.toString().orEmpty()
        val mime = bodyParser.contentType.substringBefore(';').trim().lowercase()
        bodyArea.syntaxStyle = when {
            mime == "application/json" || mime.endsWith("+json") -> SyntaxStyle.JSON
            mime == "application/xml" || mime == "text/xml" || mime.endsWith("+xml") -> SyntaxStyle.XML
            mime == "text/html" -> SyntaxStyle.HTML
            else -> SyntaxStyle.NONE
        }
        bodyArea.textArea.forceReparsing(bodyParser)
    }

    private fun updateAuthFields() {
        val type = authTypeBox.selectedItem as AuthType
        authUser.isVisible = type in setOf(AuthType.BASIC, AuthType.API_KEY, AuthType.DIGEST, AuthType.CUSTOM_HEADER, AuthType.AWS_SIGV4, AuthType.HAWK)
        authSecret.isVisible = type !in setOf(AuthType.NONE, AuthType.JWT_BEARER, AuthType.OAUTH1, AuthType.EDGEGRID, AuthType.ASAP)
        openOAuth.isVisible = type == AuthType.BEARER
        revealBox.isVisible = type != AuthType.NONE
        apiKeyQuery.isVisible = type == AuthType.API_KEY
        awsRegion.isVisible = type == AuthType.AWS_SIGV4
        awsService.isVisible = type == AuthType.AWS_SIGV4
        awsSession.isVisible = type == AuthType.AWS_SIGV4
        jwtAuth.isVisible = type == AuthType.JWT_BEARER
        asapAuth.isVisible = type == AuthType.ASAP
        oauth1Auth.isVisible = type == AuthType.OAUTH1
        hawkAlgorithm.isVisible = type == AuthType.HAWK
        hawkExtension.isVisible = type == AuthType.HAWK
        hawkHashPayload.isVisible = type == AuthType.HAWK
        edgeGridAuth.isVisible = type == AuthType.EDGEGRID
        val userLabel = Messages.text(when (type) {
            AuthType.API_KEY -> "http.request.apiKeyName"
            AuthType.CUSTOM_HEADER -> "http.request.headerName"
            AuthType.AWS_SIGV4 -> "http.request.awsAccessKey"
            AuthType.HAWK -> "http.hawk.id"
            else -> "http.request.username"
        })
        val secretLabel = Messages.text(when (type) {
            AuthType.BASIC -> "http.request.password"
            AuthType.BEARER -> "http.request.bearerToken"
            AuthType.API_KEY -> "http.request.apiKeyValue"
            AuthType.DIGEST -> "http.request.password"
            AuthType.CUSTOM_HEADER -> "http.request.headerValue"
            AuthType.AWS_SIGV4 -> "http.request.awsSecretKey"
            AuthType.JWT_BEARER -> "http.jwt.secret"
            AuthType.OAUTH1 -> "http.oauth1.consumerSecret"
            AuthType.HAWK -> "http.hawk.key"
            AuthType.EDGEGRID -> "http.edgegrid.clientSecret"
            AuthType.ASAP -> "http.jwt.secret"
            AuthType.NONE -> "http.request.auth"
        })
        authUser.putClientProperty("JTextField.placeholderText", userLabel)
        authUser.accessibleContext.accessibleName = userLabel
        authSecret.putClientProperty("JTextField.placeholderText", secretLabel)
        authSecret.accessibleContext.accessibleName = secretLabel
        listOf(
            awsRegion to "http.request.awsRegion",
            awsService to "http.request.awsService",
            awsSession to "http.request.awsSession"
        ).forEach { (field, key) ->
            val label = Messages.text(key)
            field.putClientProperty("JTextField.placeholderText", label)
            field.accessibleContext.accessibleName = label
        }
        revalidate()
        repaint()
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
        val htmlPanel = JPanel(BorderLayout())
        htmlPanel.add(htmlNotice, BorderLayout.NORTH)
        htmlPanel.add(responseHtml, BorderLayout.CENTER)
        inner.addTab(Messages.text("http.response.html"), htmlPanel)
        inner.addChangeListener {
            htmlPreviewSelected = inner.selectedComponent === htmlPanel
            if (htmlPreviewSelected) renderHtml()
        }
        inner.addTab(Messages.text("http.response.headers"), JScrollPane(responseHeaders))
        inner.addTab(Messages.text("http.response.timing"), JScrollPane(responseTiming))
        inner.addTab(Messages.text("http.response.tls"), JScrollPane(responseTls))
        val panel = JPanel(BorderLayout())
        val summary = JPanel(BorderLayout(8, 0))
        summary.add(JLabel(Messages.text("http.tab.response")), BorderLayout.WEST)
        summary.add(statusLabel, BorderLayout.CENTER)
        panel.add(summary, BorderLayout.NORTH)
        panel.add(inner, BorderLayout.CENTER)
        return panel
    }

    private fun sidebar(): JPanel {
        val side = JTabbedPane()
        val collectionPanel = JPanel(BorderLayout())
        collectionPanel.add(JScrollPane(tree), BorderLayout.CENTER)
        val popup = JPopupMenu()
        val controls = JPanel(WrapLayout(FlowLayout.LEFT, 2, 2))
        fun action(key: String, icon: String, enabled: () -> Boolean = { true }, work: () -> Unit) {
            val control = HttpUi.iconButton(key, icon, work)
            val menu = JMenuItem(Messages.text(key), ActionIcons.icon(icon)).also { it.addActionListener { work() } }
            controls.add(control)
            popup.add(menu)
            collectionActions += control to enabled
            collectionActions += menu to enabled
        }
        val selected = { selectedLocation() != null }
        val hasCollections = { session.collections.isNotEmpty() }
        action("http.collections.new", ActionIcons.NEW_COLLECTION) { newCollection() }
        action("http.collections.folder", ActionIcons.NEW_FOLDER, hasCollections) { newFolder() }
        action("http.collections.request", ActionIcons.NEW_REQUEST, hasCollections) { newCollectionRequest() }
        action("http.collections.rename", ActionIcons.RENAME, selected) { renameCollectionItem() }
        action("http.collections.move", ActionIcons.MOVE, {
            selectedLocation()?.let { location ->
                if (location.items.isEmpty()) session.collections.size > 1
                else collectionEditor.destinations().any { !location.contains(it.first) }
            } == true
        }) { moveCollectionItem() }
        action("http.collections.duplicate", ActionIcons.COPY, selected) { duplicateCollectionItem() }
        action("http.collections.export", ActionIcons.EXPORT, selected) { exportCollection() }
        action("http.collections.delete", ActionIcons.DELETE, selected) { deleteFromTree() }
        collectionPanel.add(controls, BorderLayout.NORTH)
        tree.addMouseListener(object : MouseAdapter() {
            private fun select(e: MouseEvent) {
                if (e.isPopupTrigger || javax.swing.SwingUtilities.isRightMouseButton(e)) {
                    tree.getPathForLocation(e.x, e.y)?.let { tree.selectionPath = it }
                }
            }
            override fun mousePressed(e: MouseEvent) = select(e)
            override fun mouseReleased(e: MouseEvent) = select(e)
        })
        tree.componentPopupMenu = popup
        tree.isRootVisible = false
        tree.showsRootHandles = true
        tree.accessibleContext.accessibleName = Messages.text("http.collections")
        tree.addTreeSelectionListener { updateCollectionActions() }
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
        panel.minimumSize = Dimension(160, 0)
        return panel
    }

    private fun button(key: String, action: () -> Unit): JButton {
        return HttpUi.iconButton(key, if (key == "http.history.clear") ActionIcons.CLEAR else ActionIcons.OPEN, action)
    }

    private fun send() {
        if (!sendButton.isEnabled) return
        val model = readModel() ?: return
        (model.body as? HttpBody.Raw)?.let {
            bodyParser.contentType = it.contentType
            bodyWarning.text = bodyParser.diagnostic(it.text)?.let { issue ->
                Messages.text("http.body.invalid", issue.line, issue.column, issue.message)
            } ?: " "
        }
        val missing = session.unresolved(model)
        if (missing.isNotEmpty()) {
            statusLabel.text = Messages.text("http.unresolved", missing.joinToString(", "))
            return
        }

        val flag = FlagToken()
        val renewal = try {
            (model.auth as? HttpAuth.Bearer)?.let { oauth.renewal(it.token, flag) }
        } catch (failure: IllegalArgumentException) {
            statusLabel.text = HttpUi.failureText(failure)
            return
        } catch (failure: IllegalStateException) {
            statusLabel.text = HttpUi.failureText(failure)
            return
        } catch (failure: java.io.IOException) {
            statusLabel.text = HttpUi.failureText(failure)
            return
        }
        token = flag
        busy(true)
        statusLabel.text = Messages.text("http.sending")
        val listener = TransferListener { p ->
            HttpUi.onEdt {
                progress.isIndeterminate = p.total <= 0
                if (p.total > 0) progress.value = (p.transferred * PERCENT / p.total).toInt()
            }
        }
        val hook = if (warningDialogs.isSelected) HttpUi.hook(this) else com.sk.devutils.util.http.HttpSafetyHook.ALLOW
        sendWorker = HttpUi.background("http-client-send") {
            val outcome = try {
                val ready = if (renewal == null) model else model.copy(auth = HttpAuth.Bearer(renewal()))
                Result.success(session.send(ready, hook, flag, listener))
            } catch (e: Exception) {
                Result.failure(e)
            }
            HttpUi.onEdt {
                busy(false)
                sendWorker = null
                outcome.onSuccess { show(it.outcome) }.onFailure { statusLabel.text = HttpUi.failureText(it) }
                refreshHistory()
                refreshEnvironments()
                traffic.refresh()
            }
        }
    }

    private fun readModel(): HttpRequestModel? = try {
        currentModel()
    } catch (failure: IllegalArgumentException) {
        statusLabel.text = HttpUi.failureText(failure)
        null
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
                responseHtml.showHtml("")
                htmlNotice.text = Messages.text("http.response.htmlNotice")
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
                renderHtml()
            }
        }
    }

    private fun renderHtml() {
        if (!htmlPreviewSelected) return
        val result = lastResult ?: return
        val preview = result.preview(DISPLAY_LIMIT)
        val text = String(preview.bytes, com.sk.devutils.util.http.ResponseEvaluator.charsetOf(result.headers))
        responseHtml.showHtml(text)
        htmlNotice.text = if (preview.truncated) {
            Messages.text("http.response.htmlNotice") + " " + Messages.text("http.response.truncated", DISPLAY_LIMIT, preview.totalSize)
        } else Messages.text("http.response.htmlNotice")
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
        if (name.isEmpty()) return
        if (session.environments.environments.any { it.name == name }) {
            DialogSupport.message(this, Messages.text("http.env.duplicate"), Messages.text("http.title"), JOptionPane.WARNING_MESSAGE)
            return
        }
        session.environments = session.environments.copy(environments = session.environments.environments + HttpEnvironment(name)).select(name)
        refreshEnvironments()
    }

    private fun manageEnvironments() {
        val choices = JComboBox<String>()
        choices.accessibleContext.accessibleName = Messages.text("http.env")
        val edit = HttpUi.iconButton("http.env.edit", ActionIcons.RENAME) {
            choices.selectedItem?.let { name ->
                session.environments.environments.firstOrNull { it.name == name }?.let(::editEnvironment)
            }
        }
        val rename = HttpUi.iconButton("http.env.rename", ActionIcons.RENAME) {
            val old = choices.selectedItem as? String ?: return@iconButton
            val name = DialogSupport.input(this, Messages.text("http.env.name"), Messages.text("http.title"), old)?.trim()
                ?.takeIf { it.isNotEmpty() } ?: return@iconButton
            if (session.environments.environments.any { it.name == name && it.name != old }) {
                DialogSupport.message(this, Messages.text("http.env.duplicate"), Messages.text("http.title"), JOptionPane.WARNING_MESSAGE)
                return@iconButton
            }
            session.environments = session.environments.copy(
                environments = session.environments.environments.map { if (it.name == old) it.copy(name = name) else it },
                activeName = if (session.environments.activeName == old) name else session.environments.activeName
            )
            choices.removeItem(old)
            choices.addItem(name)
            choices.selectedItem = name
            refreshEnvironments()
        }
        val delete = HttpUi.iconButton("http.env.delete", ActionIcons.DELETE) {
            val name = choices.selectedItem as? String ?: return@iconButton
            if (DialogSupport.confirm(this, Messages.text("http.env.deleteConfirm", name), Messages.text("http.title"),
                    JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return@iconButton
            session.environments = session.environments.copy(
                environments = session.environments.environments.filterNot { it.name == name },
                activeName = session.environments.activeName?.takeUnless { it == name }
            )
            choices.removeItem(name)
            refreshEnvironments()
        }
        fun refreshChoices() {
            val selection = choices.selectedItem
            choices.removeAllItems()
            session.environments.environments.forEach { choices.addItem(it.name) }
            choices.selectedItem = session.environments.activeName ?: selection ?: choices.selectedItem
        }
        choices.addActionListener {
            listOf(edit, rename, delete).forEach { it.isEnabled = choices.selectedIndex >= 0 }
        }
        val controls = JPanel(WrapLayout(FlowLayout.LEFT)).apply {
            add(ActionButtons.button("http.env.new", ActionIcons.ADD, primary = true) { newEnvironment(); refreshChoices() })
            add(edit)
            add(rename)
            add(delete)
        }
        refreshChoices()
        listOf(edit, rename, delete).forEach { it.isEnabled = choices.selectedIndex >= 0 }
        val panel = JPanel(BorderLayout(6, 6)).apply {
            add(JLabel(Messages.text("http.env.manageHelp")), BorderLayout.NORTH)
            add(choices, BorderLayout.CENTER)
            add(controls, BorderLayout.SOUTH)
            preferredSize = Dimension(480, 120)
        }
        DialogSupport.message(this, panel, Messages.text("http.env.manage"), JOptionPane.PLAIN_MESSAGE)
    }

    private fun editEnvironment(active: HttpEnvironment) {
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
        val model = readModel() ?: return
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
            ActionButtons.configure(b, ActionIcons.COPY)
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
        val model = readModel() ?: return
        val name = DialogSupport.input(
            this, Messages.text("http.collections.requestName"), Messages.text("http.title"), model.name.ifEmpty { "${model.method} ${model.url}" }
        )?.trim().orEmpty()
        if (name.isEmpty()) return
        val saved = model.copy(name = name)
        if (session.collections.isEmpty()) session.collections += HttpCollection(Messages.text("http.collections.default"))
        val destination = chooseDestination(selectedDestination()) ?: return
        collectionEditor.add(destination, CollectionItem.Request(saved))
        refreshCollections()
        selectLocation(destination.copy(items = destination.items + collectionEditor.children(destination).lastIndex))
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
        updateCollectionActions()
    }

    private fun updateCollectionActions() {
        collectionActions.forEach { (control, enabled) -> control.isEnabled = enabled() }
        val selected = selectedLocation()
        updateRequestButton.isEnabled = selected != null && selected.items.isNotEmpty() &&
            collectionEditor.item(selected) is CollectionItem.Request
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
        val location = selectedLocation() ?: return
        collectionEditor.delete(location)
        refreshCollections()
        if (location.items.isEmpty()) {
            if (session.collections.isNotEmpty()) selectLocation(CollectionLocation(location.collection.coerceAtMost(session.collections.lastIndex)))
        } else {
            val parent = location.copy(items = location.items.dropLast(1))
            val siblings = collectionEditor.children(parent)
            selectLocation(if (siblings.isEmpty()) parent else parent.copy(items = parent.items + location.items.last().coerceAtMost(siblings.lastIndex)))
        }
    }

    private fun selectedLocation(): CollectionLocation? {
        val path = tree.selectionPath?.path?.drop(1)?.map { it as DefaultMutableTreeNode }.orEmpty()
        if (path.isEmpty()) return null
        val indices = path.map { (it.parent as DefaultMutableTreeNode).getIndex(it) }
        return CollectionLocation(indices.first(), indices.drop(1))
    }

    private fun selectLocation(location: CollectionLocation) {
        var node = treeRoot
        (listOf(location.collection) + location.items).forEach {
            node = node.getChildAt(it) as DefaultMutableTreeNode
        }
        tree.selectionPath = javax.swing.tree.TreePath(node.path)
        tree.scrollPathToVisible(tree.selectionPath)
    }

    private fun selectedDestination(): CollectionLocation? {
        val selected = selectedLocation() ?: return null
        return if (selected.items.isEmpty() || collectionEditor.item(selected) is CollectionItem.Folder) selected
        else selected.copy(items = selected.items.dropLast(1))
    }

    private fun chooseDestination(initial: CollectionLocation? = null, source: CollectionLocation? = null): CollectionLocation? {
        val choices = collectionEditor.destinations().filter { source?.contains(it.first) != true }
        if (choices.isEmpty()) {
            statusLabel.text = Messages.text("http.collections.noDestination")
            return null
        }
        return chooseLocation("http.collections.destination", choices, initial)
    }

    private fun chooseLocation(
        message: String,
        choices: List<Pair<CollectionLocation, String>>,
        initial: CollectionLocation? = null
    ): CollectionLocation? {
        val box = HttpUi.destinationBox(choices, initial)
        val panel = JPanel(BorderLayout(0, 8))
        panel.add(JLabel(Messages.text(message)), BorderLayout.NORTH)
        panel.add(box, BorderLayout.CENTER)
        val answer = DialogSupport.confirm(this, panel, Messages.text("http.collections"),
            JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
        return if (answer == JOptionPane.OK_OPTION) (box.selectedItem as HttpUi.CollectionDestination).location else null
    }

    private fun askName(initial: String = ""): String? =
        DialogSupport.input(this, Messages.text("http.collections.name"), Messages.text("http.collections"), initial)
            ?.trim()?.takeIf { it.isNotEmpty() }

    private fun newCollection() {
        val name = askName() ?: return
        session.collections += HttpCollection(name)
        refreshCollections()
        selectLocation(CollectionLocation(session.collections.lastIndex))
    }

    private fun newFolder() {
        val destination = chooseDestination(selectedDestination()) ?: return
        val name = askName() ?: return
        collectionEditor.add(destination, CollectionItem.Folder(name))
        refreshCollections()
        selectLocation(destination.copy(items = destination.items + collectionEditor.children(destination).lastIndex))
    }

    private fun newCollectionRequest() {
        val destination = chooseDestination(selectedDestination()) ?: return
        val name = askName() ?: return
        val model = HttpRequestModel(name = name)
        collectionEditor.add(destination, CollectionItem.Request(model))
        refreshCollections()
        selectLocation(destination.copy(items = destination.items + collectionEditor.children(destination).lastIndex))
        showModel(model)
    }

    private fun updateCollectionRequest() {
        val selected = selectedLocation()
        if (selected == null || selected.items.isEmpty() || collectionEditor.item(selected) !is CollectionItem.Request) {
            statusLabel.text = Messages.text("http.collections.selectRequest")
            return
        }
        val model = readModel() ?: return
        collectionEditor.replaceRequest(selected, model.copy(name = collectionEditor.item(selected).name))
        refreshCollections()
        selectLocation(selected)
        statusLabel.text = Messages.text("http.collections.updated")
    }

    private fun renameCollectionItem() {
        val selected = selectedLocation() ?: return
        val name = askName(collectionEditor.export(selected).name) ?: return
        collectionEditor.rename(selected, name)
        refreshCollections()
        selectLocation(selected)
    }

    private fun duplicateCollectionItem() {
        val selected = selectedLocation() ?: return
        val name = askName(Messages.text("http.collections.copyName", collectionEditor.export(selected).name)) ?: return
        collectionEditor.duplicate(selected, name)
        refreshCollections()
        selectLocation(if (selected.items.isEmpty()) CollectionLocation(selected.collection + 1) else {
            val parent = selected.copy(items = selected.items.dropLast(1))
            parent.copy(items = parent.items + collectionEditor.children(parent).lastIndex)
        })
    }

    private fun moveCollectionItem() {
        val selected = selectedLocation() ?: return
        val moved: CollectionLocation
        if (selected.items.isEmpty()) {
            val choices = session.collections.indices.filter { it != selected.collection }
            if (choices.isEmpty()) return
            val destination = chooseLocation("http.collections.moveBefore",
                choices.map { CollectionLocation(it) to session.collections[it].name })?.collection ?: return
            val value = session.collections.removeAt(selected.collection)
            val index = destination - if (selected.collection < destination) 1 else 0
            session.collections.add(index, value)
            moved = CollectionLocation(index)
        } else {
            val destination = chooseDestination(source = selected) ?: return
            moved = collectionEditor.move(selected, destination)
        }
        refreshCollections()
        selectLocation(moved)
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

    private fun selectedCollection(): HttpCollection? =
        selectedLocation()?.let(collectionEditor::export) ?: session.collections.firstOrNull()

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
        sendWorker?.interrupt()
        oauth.close()
        capture.close()
        webSocket.close()
        sse.close()
        bodyArea.close()
        responseHtml.close()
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
