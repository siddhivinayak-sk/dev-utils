package com.sk.devutils.ui.http

import com.sk.devutils.util.http.HttpAuth
import com.sk.devutils.util.http.HttpBody
import com.sk.devutils.util.http.HttpField
import com.sk.devutils.util.http.HttpRequestModel
import com.sk.devutils.util.http.MultipartPart
import com.sk.devutils.util.http.oauth.OAuthGrant
import com.sk.devutils.util.http.oauth.OAuthClientAuth
import com.sk.devutils.util.http.oauth.OAuthTokenSet
import java.awt.Component
import java.awt.Container
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Paths
import java.time.Instant
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JPasswordField
import javax.swing.JTable
import javax.swing.JTabbedPane
import javax.swing.JTextField
import javax.swing.SwingUtilities
import javax.swing.JTree
import javax.swing.JCheckBox
import javax.swing.KeyStroke
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreePath
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import com.sk.devutils.util.http.CollectionItem
import com.sk.devutils.util.http.HttpCollection
import com.sk.devutils.util.http.CollectionEditor
import com.sk.devutils.util.http.CollectionLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpRequestPanelsTest {
    private fun components(root: Component): List<Component> =
        listOf(root) + if (root is Container) root.components.flatMap(::components) else emptyList()

    private fun completion(button: JButton): CompletableFuture<Unit> = CompletableFuture<Unit>().also { future ->
        button.addPropertyChangeListener("enabled") { if (it.newValue == true) future.complete(Unit) }
    }

    @Test
    fun `destination choices preserve duplicate names and select the exact node`() {
        SwingUtilities.invokeAndWait {
            val collections = mutableListOf(
                HttpCollection("same", listOf(CollectionItem.Folder("folder"), CollectionItem.Folder("folder"))),
                HttpCollection("same", listOf(CollectionItem.Folder("folder")))
            )
            val editor = CollectionEditor(collections)
            val initial = CollectionLocation(0, listOf(1))
            val box = HttpUi.destinationBox(editor.destinations(), initial)
            assertEquals(initial, box.getItemAt(box.selectedIndex).location)
            val selected = box.getItemAt(box.selectedIndex)
            val rendered = box.renderer.getListCellRendererComponent(javax.swing.JList(), selected, box.selectedIndex, false, false)
            assertEquals("same / folder", (rendered as JLabel).text)
            editor.add(selected.location, CollectionItem.Request(HttpRequestModel(name = "first")))
            box.selectedItem = box.getItemAt(box.itemCount - 1)
            editor.add((box.selectedItem as HttpUi.CollectionDestination).location,
                CollectionItem.Request(HttpRequestModel(name = "second")))
            assertTrue(editor.children(CollectionLocation(0, listOf(0))).isEmpty())
            assertEquals("first", collections[0].requests().single().name)
            assertEquals("second", collections[1].requests().single().name)
            assertEquals("same", box.getItemAt(0).toString())
            assertEquals("same", box.getItemAt(3).toString())
        }
    }

    @Test
    fun `collection icon actions follow selection and deleting keeps an adjacent node selected`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                val controls = components(panel).filterIsInstance<JButton>()
                val delete = controls.single { it.name == "http.collections.delete" }
                val update = controls.single { it.name == "http.collections.update" }
                val folder = controls.single { it.name == "http.collections.folder" }
                assertFalse(delete.isEnabled)
                assertFalse(update.isEnabled)
                assertFalse(folder.isEnabled)
                panel.session.collections += HttpCollection("collection", listOf(
                    CollectionItem.Request(HttpRequestModel(name = "same")),
                    CollectionItem.Request(HttpRequestModel(name = "same")),
                    CollectionItem.Folder("folder")
                ))
                panel.javaClass.getDeclaredMethod("refreshCollections").apply { isAccessible = true }.invoke(panel)
                assertTrue(folder.isEnabled)
                val tree = components(panel).filterIsInstance<JTree>().single()
                val collection = (tree.model.root as DefaultMutableTreeNode).getChildAt(0) as DefaultMutableTreeNode
                tree.selectionPath = TreePath((collection.getChildAt(0) as DefaultMutableTreeNode).path)
                assertTrue(delete.isEnabled)
                assertTrue(update.isEnabled)
                assertTrue(delete.text.isNullOrEmpty())
                assertTrue(delete.icon != null)
                assertEquals("Delete", delete.toolTipText)
                assertEquals("Delete", delete.accessibleContext.accessibleName)
                delete.doClick()
                assertEquals("same", tree.lastSelectedPathComponent.toString())
                assertTrue(update.isEnabled)
                val remaining = (tree.model.root as DefaultMutableTreeNode).getChildAt(0) as DefaultMutableTreeNode
                tree.selectionPath = TreePath((remaining.getChildAt(1) as DefaultMutableTreeNode).path)
                assertFalse(update.isEnabled)
                assertTrue(delete.isEnabled)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `request response and OAuth layouts share usable space when resized`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("devutils.uiTests") == "true")
        lateinit var panel: HttpClientPanel
        lateinit var frame: javax.swing.JFrame
        lateinit var mainTabs: JTabbedPane
        var cleanup: () -> Unit = {}
        val previousLookAndFeel = javax.swing.UIManager.getLookAndFeel()
        val screenshots = java.nio.file.Paths.get("build", "reports", "http-client-ux")
        fun capture(name: String) {
            val image = java.awt.image.BufferedImage(panel.width, panel.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            try {
                panel.printAll(graphics)
            } finally {
                graphics.dispose()
            }
            java.nio.file.Files.createDirectories(screenshots)
            javax.imageio.ImageIO.write(image, "png", screenshots.resolve("$name.png").toFile())
        }
        try {
            SwingUtilities.invokeAndWait {
                javax.swing.UIManager.setLookAndFeel(com.formdev.flatlaf.FlatLightLaf())
                panel = HttpClientPanel()
                cleanup = { panel.close() }
                panel.session.collections += HttpCollection("Example APIs", listOf(
                    CollectionItem.Folder("Accounts", listOf(CollectionItem.Request(HttpRequestModel(name = "List accounts"))))
                ))
                panel.javaClass.getDeclaredMethod("refreshCollections").apply { isAccessible = true }.invoke(panel)
                panel.showModel(HttpRequestModel(url = "https://example.org/api", body = HttpBody.Raw("{\n  \"enabled\": true\n}", "application/json")))
                val split = components(panel).filterIsInstance<javax.swing.JSplitPane>().single { it.name == "http.requestResponse" }
                components(split.topComponent).filterIsInstance<JTabbedPane>().single().selectedIndex = 3
                mainTabs = split.parent as JTabbedPane
                frame = javax.swing.JFrame("HTTP Client layout validation")
                cleanup = { panel.close(); frame.dispose() }
                frame.contentPane = panel
                frame.setSize(1200, 900)
                frame.isVisible = true
            }
            for (width in listOf(1200, 900)) {
                SwingUtilities.invokeAndWait {
                    frame.setSize(width, 900)
                    frame.validate()
                }
                SwingUtilities.invokeAndWait {
                    val split = mainTabs.getComponentAt(0) as javax.swing.JSplitPane
                    assertTrue(kotlin.math.abs(split.topComponent.height - split.bottomComponent.height) <= 4,
                        "Request ${split.topComponent.height}, response ${split.bottomComponent.height}")
                    assertTrue(split.bottomComponent.height >= 300)
                    val tree = components(panel).filterIsInstance<JTree>().single()
                    assertTrue(tree.isShowing && tree.width >= 200, "Collections must remain visible")
                    val collectionControls = components(panel).filterIsInstance<JButton>().filter {
                        it.name?.startsWith("http.collections.") == true && it.name != "http.collections.update"
                    }
                    assertEquals(1, collectionControls.map { SwingUtilities.convertPoint(it, 0, 0, panel).y }.distinct().size,
                        "Collection icons should fit on one row at the default sidebar width")
                    val send = components(panel).filterIsInstance<JButton>().single { it.text == "Send" }
                    val url = components(panel).filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "URL" }
                    assertEquals(SwingUtilities.convertPoint(send, 0, send.height / 2, panel).y,
                        SwingUtilities.convertPoint(url, 0, url.height / 2, panel).y)
                    assertTrue(url.width >= 250, "URL width ${url.width}")
                    val keys = listOf("http.tools.save", "http.collections.update", "http.tools.exportCollection")
                    val icons = keys.map { key ->
                        val icon = components(panel).filterIsInstance<JButton>().single { it.name == key }.icon
                        val image = java.awt.image.BufferedImage(icon.iconWidth, icon.iconHeight, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                        val graphics = image.createGraphics()
                        try {
                            icon.paintIcon(panel, graphics, 0, 0)
                        } finally {
                            graphics.dispose()
                        }
                        image.getRGB(0, 0, image.width, image.height, null, 0, image.width).toList()
                    }
                    assertEquals(keys.size, icons.toSet().size, "Save, Update and Export must have distinct rendered icons")
                    assertFalse((0 until mainTabs.tabCount).any { mainTabs.getTitleAt(it) == "Response" })
                    if (width == 1200) capture("request-response")
                    mainTabs.selectedComponent = components(panel).filterIsInstance<HttpOAuthPanel>().single()
                    components(mainTabs.selectedComponent).filterIsInstance<JComboBox<*>>()
                        .single { it.getItemAt(0) is OAuthGrant }.selectedItem = OAuthGrant.AUTHORIZATION_CODE_PKCE
                }
                SwingUtilities.invokeAndWait {
                    val oauth = mainTabs.selectedComponent as HttpOAuthPanel
                    val split = components(oauth).filterIsInstance<javax.swing.JSplitPane>()
                        .single { it.name == "http.oauth.configurationOutcome" }
                    assertTrue(kotlin.math.abs(split.topComponent.height.toDouble() /
                        (split.topComponent.height + split.bottomComponent.height) - 0.6) < 0.025,
                        "Configuration ${split.topComponent.height}, outcome ${split.bottomComponent.height}")
                    val grant = components(oauth).filterIsInstance<JComboBox<*>>().single { it.getItemAt(0) is OAuthGrant }
                    assertTrue(SwingUtilities.convertPoint(grant, 0, 0, split.topComponent).y < 70,
                        "OAuth inputs must start at the top")
                    assertTrue(split.bottomComponent.height >= 200)
                    if (width == 1200) capture("oauth")
                    mainTabs.selectedIndex = 0
                }
            }
        } finally {
            SwingUtilities.invokeAndWait {
                try {
                    cleanup()
                } finally {
                    javax.swing.UIManager.setLookAndFeel(previousLookAndFeel)
                }
            }
        }
    }

    @Test
    fun `collection delete works repeatedly for nested and duplicate requests`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                val value = CollectionItem.Request(HttpRequestModel(name = "same"))
                panel.session.collections += HttpCollection("one", listOf(CollectionItem.Folder("folder",
                    listOf(value, value, CollectionItem.Folder("nested", listOf(value))))))
                panel.javaClass.getDeclaredMethod("refreshCollections").apply { isAccessible = true }.invoke(panel)
                val tree = components(panel).filterIsInstance<JTree>().single()
                val delete = components(panel).filterIsInstance<JButton>().single { it.name == "http.collections.delete" }
                repeat(2) {
                    val root = tree.model.root as DefaultMutableTreeNode
                    val folder = (root.getChildAt(0) as DefaultMutableTreeNode).getChildAt(0) as DefaultMutableTreeNode
                    tree.selectionPath = TreePath((folder.getChildAt(0) as DefaultMutableTreeNode).path)
                    delete.doClick()
                }
                assertEquals(1, panel.session.collections.single().requests().size)
                val root = tree.model.root as DefaultMutableTreeNode
                val folder = (root.getChildAt(0) as DefaultMutableTreeNode).getChildAt(0) as DefaultMutableTreeNode
                val nested = folder.getChildAt(0) as DefaultMutableTreeNode
                tree.selectionPath = TreePath((nested.getChildAt(0) as DefaultMutableTreeNode).path)
                delete.doClick()
                assertTrue(panel.session.collections.single().requests().isEmpty())
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `Ctrl Enter sends malformed JSON unchanged with a non blocking warning`() {
        val body = CompletableFuture<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") {
            body.complete(it.requestBody.readAllBytes().toString(Charsets.UTF_8))
            it.sendResponseHeaders(204, -1)
            it.close()
        }
        server.start()
        lateinit var panel: HttpClientPanel
        lateinit var done: CompletableFuture<Unit>
        try {
            SwingUtilities.invokeAndWait {
                panel = HttpClientPanel()
                panel.showModel(HttpRequestModel(method = "POST", url = "http://127.0.0.1:${server.address.port}/",
                    body = HttpBody.Raw("""{"broken":}""", "application/json")))
                val send = components(panel).filterIsInstance<JButton>().single { it.text == "Send" }
                done = completion(send)
                val input = components(panel).filterIsInstance<org.fife.ui.rsyntaxtextarea.RSyntaxTextArea>()
                    .single { it.accessibleContext.accessibleName == "Body" }
                val key = input.getInputMap(javax.swing.JComponent.WHEN_FOCUSED)
                    .get(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, java.awt.event.InputEvent.CTRL_DOWN_MASK))
                input.actionMap.get(key).actionPerformed(java.awt.event.ActionEvent(input, 0, "send"))
                assertTrue(components(panel).filterIsInstance<JLabel>().any { it.text.contains("Parsing warning at line") })
            }
            assertEquals("""{"broken":}""", body.get(5, TimeUnit.SECONDS))
            done.get(5, TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                val workspace = components(panel).filterIsInstance<javax.swing.JSplitPane>()
                    .single { it.name == "http.requestResponse" }
                assertEquals(workspace, (workspace.parent as JTabbedPane).selectedComponent)
                assertTrue(components(workspace.bottomComponent).filterIsInstance<JLabel>().any { it.text.startsWith("204") })
                val send = components(panel).filterIsInstance<JButton>().single { it.text == "Send" }
                done = completion(send)
                send.doClick()
                (workspace.parent as JTabbedPane).selectedIndex = 1
            }
            done.get(5, TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                val workspace = components(panel).filterIsInstance<javax.swing.JSplitPane>()
                    .single { it.name == "http.requestResponse" }
                val tabs = workspace.parent as JTabbedPane
                assertEquals("Traffic", tabs.getTitleAt(tabs.selectedIndex))
            }
        } finally {
            SwingUtilities.invokeAndWait { panel.close() }
            server.stop(0)
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = [true, false])
    fun `expired OAuth token renews before sending and Clear removes its bearer`(refreshAvailable: Boolean) {
        val forms = CopyOnWriteArrayList<String>()
        val authorization = CompletableFuture<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/token") {
            forms += it.requestBody.readAllBytes().toString(Charsets.UTF_8)
            val refreshField = if (refreshAvailable) ""","refresh_token":"refresh"""" else ""
            val text = if (forms.size == 1) """{"access_token":"expired","expires_in":-1$refreshField}"""
                else """{"access_token":"renewed","expires_in":3600}"""
            val bytes = text.toByteArray()
            it.sendResponseHeaders(200, bytes.size.toLong())
            it.responseBody.use { stream -> stream.write(bytes) }
        }
        server.createContext("/api") {
            authorization.complete(it.requestHeaders.getFirst("Authorization"))
            it.sendResponseHeaders(204, -1)
            it.close()
        }
        server.start()
        lateinit var panel: HttpClientPanel
        lateinit var getDone: CompletableFuture<Unit>
        lateinit var sendDone: CompletableFuture<Unit>
        try {
            SwingUtilities.invokeAndWait {
                panel = HttpClientPanel()
                panel.showModel(HttpRequestModel(url = "http://127.0.0.1:${server.address.port}/api"))
                val oauth = components(panel).filterIsInstance<HttpOAuthPanel>().single()
                val fields = components(oauth)
                fields.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Token URL" }
                    .text = "http://127.0.0.1:${server.address.port}/token"
                fields.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Client id" }.text = "client"
                val get = fields.filterIsInstance<JButton>().single { it.text == "Get token" }
                getDone = completion(get)
                get.doClick()
            }
            getDone.get(5, TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                val fields = components(panel)
                fields.filterIsInstance<JButton>().single { it.text == "Use as bearer" }.doClick()
                assertEquals(HttpAuth.Bearer("expired"), panel.currentModel().auth)
                val send = fields.filterIsInstance<JButton>().single { it.text == "Send" }
                sendDone = completion(send)
                send.doClick()
            }
            assertEquals("Bearer renewed", authorization.get(5, TimeUnit.SECONDS))
            sendDone.get(5, TimeUnit.SECONDS)
            val expectedGrant = if (refreshAvailable) "refresh_token" else "client_credentials"
            assertTrue(forms[1].contains("grant_type=$expectedGrant"))
            if (refreshAvailable) assertTrue(forms[1].contains("refresh_token=refresh"))
            SwingUtilities.invokeAndWait {
                assertEquals(HttpAuth.Bearer("renewed"), panel.currentModel().auth)
                val oauth = components(panel).filterIsInstance<HttpOAuthPanel>().single()
                val fields = components(oauth)
                val reveal = fields.filterIsInstance<JCheckBox>().last { it.text == "Reveal secrets" }
                reveal.doClick()
                assertTrue(fields.filterIsInstance<javax.swing.JTextArea>().any {
                    it.text.contains("grant_type=$expectedGrant") && it.text.contains("HTTP 200")
                })
                if (!refreshAvailable) panel.showModel(panel.currentModel().copy(auth = HttpAuth.Basic("manual", "password")))
                fields.filterIsInstance<JButton>().single { it.name == "http.oauth.clear" }.doClick()
                assertEquals(if (refreshAvailable) HttpAuth.Bearer("") else HttpAuth.Basic("manual", "password"), panel.currentModel().auth)
                assertEquals("", fields.filterIsInstance<JTextField>().single {
                    it.accessibleContext.accessibleName == "Token URL"
                }.text)
                assertEquals("", String(fields.filterIsInstance<JPasswordField>().single {
                    it.accessibleContext.accessibleName == "Refresh token"
                }.password))
                assertFalse(fields.filterIsInstance<JButton>().single { it.name == "http.oauth.copyToken" }.isEnabled)
            }
        } finally {
            SwingUtilities.invokeAndWait { panel.close() }
            server.stop(0)
        }
    }

    @Test
    fun `OAuth stop restart and clear discard an old authorization result`() {
        val urls = java.util.concurrent.LinkedBlockingQueue<Pair<String, String>>()
        lateinit var panel: HttpOAuthPanel
        SwingUtilities.invokeAndWait {
            panel = HttpOAuthPanel(browserLauncher = { url ->
                val redirect = java.net.URLDecoder.decode(Regex("redirect_uri=([^&]+)").find(url)!!.groupValues[1], Charsets.UTF_8)
                urls.put(url to redirect)
            }) { }
            val fields = components(panel)
            fields.filterIsInstance<JComboBox<*>>().single { it.itemCount > 0 && it.getItemAt(0) is OAuthGrant }
                .selectedItem = OAuthGrant.AUTHORIZATION_CODE
            fields.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Authorization URL" }
                .text = "http://127.0.0.1/authorize"
            fields.filterIsInstance<JCheckBox>().single { it.text == "Random port on each run" }.doClick()
            fields.filterIsInstance<JButton>().single { it.text == "Get token" }.doClick()
        }
        try {
            val first = urls.poll(5, TimeUnit.SECONDS) ?: error("Browser was not opened")
            SwingUtilities.invokeAndWait {
                val fields = components(panel)
                assertFalse(fields.filterIsInstance<JButton>().single { it.text == "Get token" }.isEnabled)
                fields.filterIsInstance<JButton>().single { it.name == "http.oauth.restart" }.doClick()
            }
            val second = urls.poll(5, TimeUnit.SECONDS) ?: error("Browser was not reopened")
            assertTrue(first.first != second.first)
            assertEquals(first.second, second.second, "Restart must keep the callback URI when random ports are disabled")
            SwingUtilities.invokeAndWait {
                components(panel).filterIsInstance<JButton>().single { it.name == "http.oauth.clear" }.doClick()
            }
            SwingUtilities.invokeAndWait {
                val fields = components(panel)
                assertTrue(fields.filterIsInstance<JButton>().single { it.text == "Get token" }.isEnabled)
                assertFalse(fields.filterIsInstance<JButton>().single { it.name == "http.oauth.stop" }.isEnabled)
                assertEquals("Get a token to see token details here.",
                    fields.filterIsInstance<javax.swing.JTextArea>().single {
                        it.accessibleContext.accessibleName == "Tokens"
                    }.text)
                assertFalse(fields.filterIsInstance<JLabel>().any { it.text.contains("listener_failed") })
            }
            val firstPort = URI.create(first.second).port
            ServerSocket(firstPort, 1, InetAddress.getByName("127.0.0.1")).use { assertTrue(it.isBound) }
            val secondPort = URI.create(second.second).port
            ServerSocket(secondPort, 1, InetAddress.getByName("127.0.0.1")).use { assertTrue(it.isBound) }
        } finally {
            SwingUtilities.invokeAndWait { panel.close() }
        }
    }

    @Test
    fun `request shows applicable credentials and preserves raw content types`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                panel.showModel(HttpRequestModel(auth = HttpAuth.Bearer("token"), body = HttpBody.Raw("data", "application/custom")))
                val fields = components(panel)
                val token = fields.filterIsInstance<JPasswordField>().single { it.accessibleContext.accessibleName == "Bearer token" }
                assertTrue(token.isVisible)
                assertFalse(fields.filterIsInstance<JTextField>().first { it.accessibleContext.accessibleName == "Username" }.isVisible)
                assertEquals(HttpAuth.Bearer("token"), panel.currentModel().auth)
                assertEquals(HttpBody.Raw("data", "application/custom"), panel.currentModel().body)
                val contentType = fields.filterIsInstance<JComboBox<*>>().single {
                    it.itemCount > 0 && it.getItemAt(0) == "application/json"
                }
                (contentType.editor.editorComponent as JTextField).text = "application/edited"
                assertEquals(HttpBody.Raw("data", "application/edited"), panel.currentModel().body)
                panel.showModel(HttpRequestModel(auth = HttpAuth.Digest("user", "secret")))
                assertEquals(HttpAuth.Digest("user", "secret"), panel.currentModel().auth)
                assertTrue(fields.filterIsInstance<JTextField>().first { it.accessibleContext.accessibleName == "Username" }.isVisible)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `bearer authentication opens the OAuth harness without changing the request`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                panel.showModel(HttpRequestModel(auth = HttpAuth.Bearer("token")))
                val fields = components(panel)
                val openOAuth = fields.filterIsInstance<JButton>().single { it.accessibleContext.accessibleName == "Open OAuth 2.0" }
                assertTrue(openOAuth.isVisible)
                openOAuth.doClick()
                assertTrue(fields.filterIsInstance<JTabbedPane>().any { it.selectedComponent is HttpOAuthPanel })
                assertEquals(HttpAuth.Bearer("token"), panel.currentModel().auth)
                panel.showModel(HttpRequestModel(auth = HttpAuth.None))
                assertFalse(openOAuth.isVisible)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `oauth grant selection shows relevant fields`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpOAuthPanel { }
            val fields = components(panel)
            val grant = fields.filterIsInstance<JComboBox<*>>().single { it.itemCount > 0 && it.getItemAt(0) is OAuthGrant }
            val username = fields.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Username" }
            val refresh = fields.filterIsInstance<JPasswordField>().single { it.accessibleContext.accessibleName == "Refresh token" }
            val authUrl = fields.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Authorization URL" }
            val subject = fields.filterIsInstance<JPasswordField>().single { it.accessibleContext.accessibleName == "Subject token" }
            val clientSecret = fields.filterIsInstance<JPasswordField>().single { it.accessibleContext.accessibleName == "Client secret" }
            val clientAuth = fields.filterIsInstance<JComboBox<*>>().single {
                it.itemCount > 0 && it.getItemAt(0) is OAuthClientAuth
            }

            assertEquals("Username", username.getClientProperty("JTextField.placeholderText"))
            assertEquals("", username.text)
            assertTrue(clientSecret.isVisible)
            clientAuth.selectedItem = OAuthClientAuth.NONE
            assertFalse(clientSecret.isVisible)
            clientAuth.selectedItem = OAuthClientAuth.CLIENT_SECRET_BASIC
            assertTrue(clientSecret.isVisible)
            assertFalse(username.isVisible)
            assertFalse(refresh.isVisible)
            assertFalse(authUrl.isVisible)
            grant.selectedItem = OAuthGrant.PASSWORD
            assertTrue(username.isVisible)
            grant.selectedItem = OAuthGrant.REFRESH_TOKEN
            assertFalse(username.isVisible)
            assertTrue(refresh.isVisible)
            grant.selectedItem = OAuthGrant.AUTHORIZATION_CODE_PKCE
            assertFalse(refresh.isVisible)
            assertTrue(authUrl.isVisible)
            grant.selectedItem = OAuthGrant.TOKEN_EXCHANGE
            assertFalse(authUrl.isVisible)
            assertTrue(subject.isVisible)
            grant.selectedItem = OAuthGrant.IMPLICIT
            assertFalse(clientAuth.isVisible)
            assertFalse(clientSecret.isVisible)
        }
    }

    @Test
    fun `callback port can be explicit or allocated once and remembers it after stopping`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpOAuthPanel { }
            try {
                val fields = components(panel)
                val random = fields.filterIsInstance<JCheckBox>().single { it.text == "Random port on each run" }
                val port = fields.filterIsInstance<javax.swing.JSpinner>().single { it.accessibleContext.accessibleName == "Callback port" }
                val show = fields.filterIsInstance<JButton>().single { it.name == "http.oauth.showRedirect" }
                assertTrue(random.isSelected)
                assertFalse(port.isEnabled)
                random.doClick()
                assertTrue(port.isEnabled)
                show.doClick()
                val redirect = fields.filterIsInstance<JTextField>().single { it.text.startsWith("http://127.0.0.1:") }.text
                assertEquals(URI(redirect).port, (port.value as Number).toInt())
                panel.javaClass.getDeclaredMethod("stop").apply { isAccessible = true }.invoke(panel)
                show.doClick()
                assertTrue(fields.filterIsInstance<JTextField>().any { it.text == redirect })
                panel.clear()
                assertTrue(random.isSelected)
                assertEquals(0, (port.value as Number).toInt())
                val available = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
                random.doClick()
                port.value = available
                show.doClick()
                assertTrue(fields.filterIsInstance<JTextField>().any { it.text == "http://127.0.0.1:$available/callback" })
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `show redirect reserves an actual callback URL until the panel closes`() {
        var port = 0
        SwingUtilities.invokeAndWait {
            val panel = HttpOAuthPanel { }
            val fields = components(panel)
            fields.filterIsInstance<JButton>().single { it.accessibleContext.accessibleName == "Show redirect URL" }.doClick()
            val redirect = fields.filterIsInstance<JTextField>().single { it.text.startsWith("http://127.0.0.1:") }.text
            port = URI.create(redirect).port
            assertTrue(port > 0)
            assertEquals("/callback", URI.create(redirect).path)
            panel.close()
        }
        ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use { assertTrue(it.isBound) }
    }

    @Test
    fun `field tables preserve duplicates disabled entries and edits`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpFieldsPanel("Fields")
            panel.setFields(listOf(HttpField("name", "one"), HttpField("name", "two", false)))
            val table = components(panel).filterIsInstance<JTable>().single()
            table.setValueAt("updated", 0, 2)
            assertEquals(listOf(HttpField("name", "updated"), HttpField("name", "two", false)), panel.fields())
            table.setRowSelectionInterval(1, 1)
            components(panel).filterIsInstance<JButton>().single { it.accessibleContext.accessibleName == "Remove selected" }.doClick()
            assertEquals(listOf(HttpField("name", "updated")), panel.fields())
            components(panel).filterIsInstance<JButton>().single { it.accessibleContext.accessibleName == "Add" }.doClick()
            table.cellEditor?.stopCellEditing()
            table.setValueAt("another", 1, 1)
            table.setValueAt("value", 1, 2)
            assertEquals(listOf(HttpField("name", "updated"), HttpField("another", "value")), panel.fields())
        }
    }

    @Test
    fun `request round trips query headers and form fields`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                val request = HttpRequestModel(
                    query = listOf(HttpField("q", "1"), HttpField("q", "2", false)),
                    headers = listOf(HttpField("X-Test", "a:b")),
                    body = HttpBody.Form(listOf(HttpField("a", "1"), HttpField("a", "2", false)))
                )
                panel.showModel(request)
                val actual = panel.currentModel()
                assertEquals(request.query, actual.query)
                assertEquals(request.headers, actual.headers)
                assertEquals(request.body, actual.body)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `request round trips file multipart and graphql bodies`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                val file = Paths.get("example file.txt")
                val bodies = listOf(
                    HttpBody.Binary(file, "application/custom"),
                    HttpBody.Multipart(listOf(
                        MultipartPart("description", text = "hello"),
                        MultipartPart("upload", file = file, fileName = "public.txt", contentType = "text/plain")
                    )),
                    HttpBody.GraphQl("query { test }", """{"v":1}""", "Test")
                )
                bodies.forEach {
                    panel.showModel(HttpRequestModel(body = it))
                    assertEquals(it, panel.currentModel().body)
                }
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `request round trips API key placement custom headers and AWS credentials`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                val options = listOf(
                    HttpAuth.ApiKey("api", "key", inQuery = true),
                    HttpAuth.CustomHeader("X-Auth", "value"),
                    HttpAuth.AwsSigV4("access", "secret", "us-east-1", "s3", "session"),
                    HttpAuth.OAuth1("consumer", "secret", "token", "token-secret", "HMAC-SHA256"),
                    HttpAuth.Hawk("hawk-id", "hawk-secret", "sha1", "extra", true),
                    HttpAuth.EdgeGrid("client", "secret", "access", listOf("X-Test"), 1024),
                    HttpAuth.Asap(HttpAuth.JwtBearer(
                        signAlgorithm = "RS256", issuer = "issuer", keyId = "issuer/key",
                        audience = listOf("api"), expiresInSeconds = 300
                    ))
                )
                options.forEach {
                    panel.showModel(HttpRequestModel(auth = it))
                    assertEquals(it, panel.currentModel().auth)
                }
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `oauth reports reserved parameters before starting a request`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpOAuthPanel { }
            val fields = components(panel)
            val parameters = fields.filterIsInstance<HttpFieldsPanel>().single { candidate ->
                components(candidate).filterIsInstance<JTable>().any {
                    it.accessibleContext.accessibleName == "Authorization query"
                }

            }
            parameters.setFields(listOf(HttpField("state", "unsafe")))
            fields.filterIsInstance<JButton>().single { it.text == "Get token" }.doClick()
            assertTrue(fields.filterIsInstance<JLabel>().any { it.text.contains("Duplicate or reserved parameter: state") })
        }
    }

    @Test
    fun `oauth response and cookies stay hidden until secrets are revealed`() {
        val tokens = OAuthTokenSet(
            accessToken = "access", obtainedAt = Instant.EPOCH,
            rawResponse = """{"custom_secret":"private"}""",
            responseCookies = listOf("session=cookie-secret")
        )
        val hidden = oauthResponseDetails(tokens, false)
        assertFalse(hidden.contains("private"))
        assertFalse(hidden.contains("cookie-secret"))
        val revealed = oauthResponseDetails(tokens, true)
        assertTrue(revealed.contains("private"))
        assertTrue(revealed.contains("cookie-secret"))
    }
}
