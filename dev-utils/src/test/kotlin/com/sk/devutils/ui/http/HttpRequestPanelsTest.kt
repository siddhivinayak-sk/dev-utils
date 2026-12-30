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
import javax.swing.JList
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

    private fun visibleIn(root: Component, component: Component): Boolean =
        generateSequence(component) { it.parent }.takeWhile { it !== root }.all { it.isVisible }

    private fun renderedValue(table: JTable, row: Int): String =
        (table.prepareRenderer(table.getCellRenderer(row, 1), row, 1) as JLabel).text

    private fun answerDialogs(vararg answers: Any, action: () -> Unit) {
        val pending = java.util.ArrayDeque(answers.toList())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        var timedOut = false
        val timer = javax.swing.Timer(20) {
            val dialog = java.awt.Window.getWindows().filterIsInstance<javax.swing.JDialog>().firstOrNull { it.isShowing }
            if (System.nanoTime() > deadline) {
                timedOut = true
                dialog?.dispatchEvent(java.awt.event.WindowEvent(dialog, java.awt.event.WindowEvent.WINDOW_CLOSING))
            } else if (dialog != null && pending.isNotEmpty()) {
                val pane = components(dialog).filterIsInstance<javax.swing.JOptionPane>().firstOrNull()
                if (pane != null) {
                    val answer = pending.removeFirst()
                    if (answer is String) {
                        if (pane.wantsInput) pane.inputValue = answer
                        else components(pane).filterIsInstance<javax.swing.JTextArea>()
                            .single { it.accessibleContext.accessibleName == "cURL" }.text = answer
                        pane.value = javax.swing.JOptionPane.OK_OPTION
                    } else pane.value = answer
                } else {
                    val chooser = components(dialog).filterIsInstance<javax.swing.JFileChooser>().firstOrNull()
                    val answer = pending.peekFirst()
                    if (chooser != null && answer is java.nio.file.Path) {
                        pending.removeFirst()
                        chooser.selectedFile = answer.toFile()
                        chooser.approveSelection()
                    }
                }
            }
        }
        timer.start()
        try {
            action()
        } finally {
            timer.stop()
        }
        assertFalse(timedOut, "Dialog action timed out")
        assertTrue(pending.isEmpty(), "The enabled button must open its expected dialogs")
    }

    private fun completion(button: JButton): CompletableFuture<Unit> = CompletableFuture<Unit>().also { future ->
        button.addPropertyChangeListener("enabled") { if (it.newValue == true) future.complete(Unit) }
    }

    @Test
    fun `global OAuth profiles resolve environment credentials and reuse tokens across isolated request panels`() {
        val tokenRequests = CopyOnWriteArrayList<String>()
        val authorizations = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/token") { exchange ->
            tokenRequests += exchange.requestBody.readAllBytes().toString(Charsets.UTF_8)
            val body = """{"access_token":"shared-access","expires_in":3600}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/data") { exchange ->
            authorizations += exchange.requestHeaders.getFirst("Authorization")
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        val session = com.sk.devutils.util.http.HttpClientSession()
        session.environments = com.sk.devutils.util.http.EnvironmentSet(listOf(com.sk.devutils.util.http.HttpEnvironment("Dev", listOf(
            com.sk.devutils.util.http.EnvVariable("base", "http://127.0.0.1:${server.address.port}"),
            com.sk.devutils.util.http.EnvVariable("clientSecret", "local-test-secret", true)
        ))), "Dev")
        session.oauthProfiles += com.sk.devutils.util.http.HttpOAuthProfile("shared", "Shared OAuth",
            com.sk.devutils.util.http.HttpModelJson.mapper.createObjectNode().apply {
                put("tokenUrl", "{{base}}/token")
                put("clientId", "client")
                put("clientSecret", "{{clientSecret}}")
                put("grant", OAuthGrant.CLIENT_CREDENTIALS.name)
                put("clientAuth", OAuthClientAuth.CLIENT_SECRET_POST.name)
            })
        val panels = mutableListOf<HttpClientPanel>()
        try {
            SwingUtilities.invokeAndWait { repeat(2) { panels += HttpClientPanel(session) } }
            for (panel in panels) {
                lateinit var done: CompletableFuture<Unit>
                SwingUtilities.invokeAndWait {
                    panel.showModel(HttpRequestModel(url = "{{base}}/data", auth = HttpAuth.OAuth2("shared")))
                    val send = components(panel).filterIsInstance<JButton>().single { it.text == "Send" }
                    done = completion(send)
                    send.doClick()
                }
                done.get(10, TimeUnit.SECONDS)
            }
            SwingUtilities.invokeAndWait {
                assertEquals(1, tokenRequests.size)
                assertTrue(tokenRequests.single().contains("client_secret=local-test-secret"))
                assertEquals(listOf("Bearer shared-access", "Bearer shared-access"), authorizations)
                assertEquals(listOf(1, 1), panels.map { it.requestTraffic.store.size() })
                assertEquals(0, session.traffic.store.size())
                assertTrue(session.history.entries(true).all { it.request.auth == HttpAuth.OAuth2("shared") })
                assertEquals("{{clientSecret}}", session.oauthProfiles.single().configuration.path("clientSecret").asText())
                val panel = panels.first()
                components(panel).filterIsInstance<JButton>().single { it.name == "http.request.clear" }.doClick()
                assertEquals("", panel.currentModel().url)
                assertEquals(HttpAuth.None, panel.currentModel().auth)
                assertEquals("{{base}}/data", panels.last().currentModel().url)
                assertEquals(2, session.history.entries().size)
                assertEquals(1, session.oauthProfiles.size)
                val controls = components(panel).filterIsInstance<JButton>()
                assertEquals(1, controls.count { it.name == "http.tools.importFile" })
                assertEquals(1, controls.count { it.name == "http.tools.export" })
                assertFalse(controls.any { it.name in setOf("http.tools.curl", "http.tools.exportCurl", "http.tools.exportPostman", "http.tools.exportCollection") })
                val radios = components(panel).filterIsInstance<javax.swing.JRadioButton>()
                radios.single { it.name == "http.protocol.WebSocket" }.doClick()
                val websocketUrl = components(panel).filterIsInstance<JTextField>().single { it.name == "http.websocket.url" }
                websocketUrl.text = "wss://draft.example"
                radios.single { it.name == "http.protocol.SSE" }.doClick()
                radios.single { it.name == "http.protocol.HTTP" }.doClick()
                radios.single { it.name == "http.protocol.WebSocket" }.doClick()
                assertEquals("wss://draft.example", websocketUrl.text)
            }
        } finally {
            SwingUtilities.invokeAndWait { panels.forEach(HttpClientPanel::close) }
            server.stop(0)
        }
    }

    @Test
    fun `environment drafts commit active editors and mask secrets without losing values`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                panel.session.environments = com.sk.devutils.util.http.EnvironmentSet(listOf(
                    com.sk.devutils.util.http.HttpEnvironment("First", listOf(com.sk.devutils.util.http.EnvVariable("original", "original-value", true))),
                    com.sk.devutils.util.http.HttpEnvironment("Second")
                ))
                panel.session.changed()
                val fields = components(panel)
                val manager = fields.filterIsInstance<HttpEnvironmentsPanel>().single()
                val navigation = fields.filterIsInstance<JTabbedPane>().single { it.name == "http.navigation.tabs" }
                val table = components(manager).filterIsInstance<JTable>().single()
                val names = components(manager.navigationPanel).filterIsInstance<javax.swing.JList<*>>().single()
                fun click(key: String) = fields.filterIsInstance<JButton>().single { it.name == key }.doClick()
                navigation.selectedComponent = manager.navigationPanel
                assertFalse(visibleIn(manager, table))
                assertTrue(fields.filterIsInstance<JButton>().single { it.name == "http.env.addVariable" }.let { !it.isEnabled })
                names.selectedIndex = 0
                click("http.env.addVariable")
                (table.editorComponent as JTextField).text = "new"
                navigation.selectedIndex = 1
                navigation.selectedComponent = manager.navigationPanel
                assertEquals("new", table.getValueAt(1, 0))
                assertTrue(table.editCellAt(1, 1))
                (table.editorComponent as JTextField).text = "new-value"
                navigation.selectedIndex = 3
                navigation.selectedComponent = manager.navigationPanel
                assertEquals("new-value", table.getValueAt(1, 1))
                assertTrue(table.editCellAt(1, 2))
                (table.editorComponent as JCheckBox).doClick()
                assertEquals("********", renderedValue(table, 1))
                assertTrue(table.editCellAt(1, 1))
                assertTrue(table.editorComponent is JPasswordField)
                table.cellEditor.stopCellEditing()
                val reveal = components(manager).filterIsInstance<JCheckBox>().single()
                reveal.doClick()
                assertEquals("new-value", renderedValue(table, 1))
                reveal.doClick()
                table.setValueAt("renamed-original", 0, 0)
                table.setRowSelectionInterval(0, 0)
                val clipboard = java.awt.datatransfer.Clipboard("environment-test")
                table.transferHandler.exportToClipboard(table, clipboard, javax.swing.TransferHandler.COPY)
                val copied = clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor).toString()
                assertFalse(copied.contains("original-value"))
                assertTrue(copied.contains("********"))
                assertEquals(listOf(com.sk.devutils.util.http.EnvVariable("renamed-original", "original-value", true),
                    com.sk.devutils.util.http.EnvVariable("new", "new-value", true)), panel.session.environments.environments.first().variables)
                names.selectedIndex = 1
                names.selectedIndex = 0
                assertEquals(2, table.rowCount)
                assertEquals("renamed-original", table.getValueAt(0, 0))
                assertEquals("********", renderedValue(table, 0))
                click("http.env.addVariable")
                table.cellEditor.cancelCellEditing()
                table.setValueAt("value-without-name", 2, 1)
                assertTrue(components(manager).filterIsInstance<JLabel>().any { it.text.contains("Enter a name") })
                assertEquals(2, panel.session.environments.environments.first().variables.size)
                click("http.env.save")
                assertTrue(components(manager).filterIsInstance<JLabel>().any { it.text.contains("Enter a name") })
                table.setRowSelectionInterval(2, 2)
                click("http.env.deleteVariable")
                click("http.env.save")
                assertEquals(2, table.rowCount)
                assertTrue(components(manager).filterIsInstance<JLabel>().any { it.text == "Environment saved." })
                assertTrue(table.showHorizontalLines && table.showVerticalLines)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `environment edits retain masked values and unsaved rows during unrelated workspace changes`() {
        SwingUtilities.invokeAndWait {
            val session = com.sk.devutils.util.http.HttpClientSession()
            session.environments = com.sk.devutils.util.http.EnvironmentSet(listOf(com.sk.devutils.util.http.HttpEnvironment("Dev",
                listOf(com.sk.devutils.util.http.EnvVariable("secret", "original-secret", true)))), "Dev")
            val first = HttpClientPanel(session)
            val second = HttpClientPanel(session)
            try {
                fun select(panel: HttpClientPanel) {
                    components(panel).filterIsInstance<javax.swing.JList<*>>().single { it.name == "http.env.list" }.selectedIndex = 0
                }
                select(first)
                val table = components(first).filterIsInstance<JTable>().single { it.name == "http.env.variables" }
                assertEquals("********", renderedValue(table, 0))
                components(first).filterIsInstance<JButton>().single { it.name == "http.env.addVariable" }.doClick()
                table.cellEditor?.cancelCellEditing()
                table.setValueAt("base", 1, 0)
                table.setValueAt("https://api.example", 1, 1)
                session.changed()
                assertEquals("https://api.example", table.getValueAt(1, 1))
                assertEquals("original-secret", session.environments.activeValues()["secret"])
                assertEquals("https://api.example", session.environments.activeValues()["base"])
                select(second)
                val sharedTable = components(second).filterIsInstance<JTable>().single { it.name == "http.env.variables" }
                assertEquals("https://api.example", sharedTable.getValueAt(1, 1))
                assertEquals("********", renderedValue(sharedTable, 0))
            } finally {
                first.close()
                second.close()
            }
        }
    }

    @Test
    fun `environment and OAuth CRUD buttons preserve drafts and update shared lists`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("devutils.uiTests") == "true")
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            val other = HttpClientPanel(panel.session)
            try {
                fun click(key: String) = components(panel).filterIsInstance<JButton>().single { it.name == key }.doClick()
                val navigation = components(panel).filterIsInstance<JTabbedPane>().single { it.name == "http.navigation.tabs" }
                val manager = components(panel).filterIsInstance<HttpEnvironmentsPanel>().single()
                navigation.selectedComponent = manager.navigationPanel
                answerDialogs("Development") { click("http.env.new") }
                click("http.env.addVariable")
                val table = components(manager).filterIsInstance<JTable>().single()
                (table.editorComponent as JTextField).text = "host"
                manager.commitEdits()
                table.setValueAt("dev.example", 0, 1)
                answerDialogs("Local") { click("http.env.rename") }
                assertEquals("host", table.getValueAt(0, 0))
                assertEquals("dev.example", table.getValueAt(0, 1))
                assertEquals("dev.example", panel.session.environments.environments.single().values()["host"])
                answerDialogs("Local copy") { click("http.env.clone") }
                assertEquals(listOf("Local", "Local copy"), panel.session.environments.environments.map { it.name })
                assertEquals("dev.example", panel.session.environments.environments.last().values()["host"])
                val otherNames = components(other).filterIsInstance<javax.swing.JList<*>>().single { it.name == "http.env.list" }
                assertEquals(listOf("Local", "Local copy"), (0 until otherNames.model.size).map { otherNames.model.getElementAt(it) })
                answerDialogs(javax.swing.JOptionPane.YES_OPTION) { click("http.env.delete") }
                assertEquals(1, otherNames.model.size)
                assertEquals(0, table.rowCount)
                assertFalse(components(panel).filterIsInstance<JButton>().single { it.name == "http.env.save" }.isEnabled)
                val oauth = components(panel).filterIsInstance<HttpOAuthProfilesPanel>().single()
                navigation.selectedComponent = oauth.navigationPanel
                assertTrue(components(oauth).none { it is HttpOAuthPanel })
                answerDialogs("First") { click("http.oauth.profileNew") }
                val first = components(oauth).filterIsInstance<HttpOAuthPanel>().single()
                components(first).filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Client id" }.text = "first-client"
                click("http.oauth.profileSave")
                assertEquals("first-client", panel.session.oauthProfiles.single().configuration.path("clientId").asText())
                answerDialogs("Second") { click("http.oauth.profileClone") }
                val second = components(oauth).filterIsInstance<HttpOAuthPanel>().single()
                assertEquals("first-client", second.configurationSnapshot().path("clientId").asText())
                components(second).filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Client id" }.text = "second-client"
                answerDialogs("Renamed") { click("http.oauth.profileRename") }
                navigation.selectedIndex = 0
                assertEquals("second-client", panel.session.oauthProfiles.last().configuration.path("clientId").asText())
                navigation.selectedComponent = oauth.navigationPanel
                val otherProfiles = components(other).filterIsInstance<javax.swing.JList<*>>().single { it.name == "http.oauth.profiles" }
                assertEquals(listOf("First", "Renamed"), (0 until otherProfiles.model.size).map { otherProfiles.model.getElementAt(it).toString() })
                answerDialogs("First", javax.swing.JOptionPane.OK_OPTION) { click("http.oauth.profileNew") }
                assertEquals(2, panel.session.oauthProfiles.size)
                answerDialogs(javax.swing.JOptionPane.YES_OPTION) { click("http.oauth.profileDelete") }
                assertEquals("First", panel.session.oauthProfiles.single().name)
                assertEquals(1, otherProfiles.model.size)
                assertTrue(components(oauth).none { it is HttpOAuthPanel })
            } finally {
                panel.close()
                other.close()
            }
        }
    }

    @Test
    fun `import export and first collection save execute their actual dialog workflows`(
        @org.junit.jupiter.api.io.TempDir directory: java.nio.file.Path
    ) {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("devutils.uiTests") == "true")
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                fun click(key: String) = components(panel).filterIsInstance<JButton>().single { it.name == key }.doClick()
                answerDialogs("cURL", """curl -X POST https://api.example/items -H 'Content-Type: application/json' -d '{"active":true}'""") {
                    click("http.tools.importFile")
                }
                assertEquals("POST", panel.currentModel().method)
                assertEquals("https://api.example/items", panel.currentModel().url)
                answerDialogs("Imported request") { click("http.tools.save") }
                assertEquals("Imported request", panel.session.collections.single().requests().single().name)
                answerDialogs(javax.swing.JOptionPane.OK_OPTION, "Folder") { click("http.collections.folder") }
                answerDialogs(javax.swing.JOptionPane.OK_OPTION, "Nested") { click("http.collections.request") }
                answerDialogs("Renamed nested") { click("http.collections.rename") }
                val title = components(panel).filterIsInstance<javax.swing.JLabel>().single { it.name == "http.request.title" }
                val state = components(panel).filterIsInstance<javax.swing.JLabel>().single { it.name == "http.request.state" }
                val refreshState = panel.javaClass.getDeclaredMethod("updateRequestState").apply { isAccessible = true }
                assertEquals("${com.sk.devutils.i18n.Messages.text("http.collections.default")} / Folder / Renamed nested", title.text)
                assertEquals("Saved", state.text)
                components(panel).filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "URL" }.text =
                    "https://api.example/nested"
                refreshState.invoke(panel)
                assertEquals("Unsaved changes", state.text)
                click("http.request.save")
                assertEquals("Saved", state.text)
                assertEquals("https://api.example/nested",
                    panel.session.collections.single().requests().single { it.name == "Renamed nested" }.url)
                assertEquals(2, panel.session.collections.single().requests().size)
                answerDialogs("Copy") { click("http.collections.duplicate") }
                answerDialogs(javax.swing.JOptionPane.OK_OPTION) { click("http.collections.move") }
                assertEquals(3, panel.session.collections.single().requests().size)
                click("http.collections.delete")
                assertEquals(2, panel.session.collections.single().requests().size)
                val tree = components(panel).filterIsInstance<JTree>().single()
                val root = tree.model.root as DefaultMutableTreeNode
                val collection = root.getChildAt(0) as DefaultMutableTreeNode
                tree.selectionPath = TreePath((collection.getChildAt(0) as DefaultMutableTreeNode).path)
                val exported = directory.resolve("collection.json")
                answerDialogs("Dev Utils collection", javax.swing.JOptionPane.NO_OPTION, exported) { click("http.tools.export") }
                assertTrue(java.nio.file.Files.exists(exported))
                click("http.request.clear")
                assertEquals("", panel.currentModel().url)
                answerDialogs("Dev Utils collection", exported, javax.swing.JOptionPane.OK_OPTION) { click("http.tools.importFile") }
                assertEquals(2, panel.session.collections.size)
                assertEquals("https://api.example/items", panel.session.collections.last().requests().single().url)
                answerDialogs("Empty") { click("http.collections.new") }
                answerDialogs("Renamed collection") { click("http.collections.rename") }
                answerDialogs("Empty copy") { click("http.collections.duplicate") }
                answerDialogs(javax.swing.JOptionPane.OK_OPTION) { click("http.collections.move") }
                assertEquals("Empty copy", panel.session.collections.first().name)
                click("http.collections.delete")
                val finalRoot = tree.model.root as DefaultMutableTreeNode
                tree.selectionPath = TreePath((finalRoot.getChildAt(finalRoot.childCount - 1) as DefaultMutableTreeNode).path)
                click("http.collections.delete")
                assertEquals(2, panel.session.collections.size)
            } finally {
                panel.close()
            }
        }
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
    fun `sidebar lists select management editors while request tabs and empty choices stay meaningful`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                val fields = components(panel)
                val navigation = fields.filterIsInstance<JTabbedPane>().single { it.name == "http.navigation.tabs" }
                val requests = fields.filterIsInstance<JTabbedPane>().single { it.name == "http.workspace.tabs" }
                val environments = fields.filterIsInstance<HttpEnvironmentsPanel>().single()
                val oauth = fields.filterIsInstance<HttpOAuthProfilesPanel>().single()
                assertEquals(listOf("Collection", "History", "Environment", "OAuth 2.0"),
                    (0 until navigation.tabCount).map(navigation::getTitleAt))
                assertEquals(listOf("Request", "Traffic", "Capture"), (0 until requests.tabCount).map(requests::getTitleAt))
                val profileChoices = fields.filterIsInstance<JComboBox<*>>().filter {
                    it.name in setOf("http.request.oauthProfile", "http.stream.oauthProfile")
                }
                assertEquals(3, profileChoices.size)
                for (choice in profileChoices) {
                    val renderer = choice.renderer
                    assertTrue(renderer is javax.swing.DefaultListCellRenderer)
                    val rendered = renderer.getListCellRendererComponent(javax.swing.JList<Any>(), choice.selectedItem, -1, false, false)
                    assertEquals("No OAuth profile", (rendered as JLabel).text)
                    assertFalse(choice.isEnabled)
                }
                panel.session.environments = com.sk.devutils.util.http.EnvironmentSet(listOf(
                    com.sk.devutils.util.http.HttpEnvironment("Development", listOf(com.sk.devutils.util.http.EnvVariable("host", "dev"))),
                    com.sk.devutils.util.http.HttpEnvironment("Testing", listOf(com.sk.devutils.util.http.EnvVariable("host", "test")))
                ))
                panel.session.oauthProfiles += listOf(
                    com.sk.devutils.util.http.HttpOAuthProfile("first", "First", com.sk.devutils.util.http.HttpModelJson.mapper.createObjectNode().put("clientId", "client-first")),
                    com.sk.devutils.util.http.HttpOAuthProfile("second", "Second", com.sk.devutils.util.http.HttpModelJson.mapper.createObjectNode().put("clientId", "client-second"))
                )
                panel.session.changed()
                requests.selectedIndex = 1
                navigation.selectedComponent = environments.navigationPanel
                assertTrue(environments.isVisible)
                assertFalse(requests.isVisible)
                val environmentTable = components(environments).filterIsInstance<JTable>().single()
                assertFalse(visibleIn(environments, environmentTable))
                val environmentList = components(environments.navigationPanel).filterIsInstance<javax.swing.JList<*>>().single()
                assertEquals(listOf("Development", "Testing"), (0 until environmentList.model.size).map { environmentList.model.getElementAt(it) })
                assertEquals(-1, environmentList.selectedIndex)
                environmentList.selectedIndex = 1
                assertTrue(visibleIn(environments, environmentTable))
                assertEquals("test", components(environments).filterIsInstance<JTable>().single().getValueAt(0, 1))
                assertTrue(components(environments).filterIsInstance<JLabel>().any { it.text == "Testing" })
                assertEquals(listOf("http.env.new", "http.env.save", "http.env.rename", "http.env.clone", "http.env.delete"),
                    components(environments.navigationPanel).filterIsInstance<JButton>().mapNotNull { it.name })
                navigation.selectedComponent = oauth.navigationPanel
                assertTrue(oauth.isVisible)
                assertFalse(environments.isVisible)
                assertTrue(components(oauth).none { it is HttpOAuthPanel })
                val oauthList = components(oauth.navigationPanel).filterIsInstance<javax.swing.JList<*>>().single()
                assertEquals(listOf("First", "Second"), (0 until oauthList.model.size).map { oauthList.model.getElementAt(it).toString() })
                oauthList.selectedIndex = 1
                assertEquals("client-second", components(oauth).filterIsInstance<HttpOAuthPanel>().single().configurationSnapshot().path("clientId").asText())
                assertEquals(listOf("http.oauth.profileNew", "http.oauth.profileSave", "http.oauth.profileRename", "http.oauth.profileClone", "http.oauth.profileDelete"),
                    components(oauth.navigationPanel).filterIsInstance<JButton>().mapNotNull { it.name })
                assertTrue(components(oauth.navigationPanel).none { it is JComboBox<*> })
                for (index in listOf(1, 0)) {
                    navigation.selectedIndex = index
                    assertTrue(requests.isVisible)
                    assertFalse(oauth.isVisible)
                    assertEquals("Traffic", requests.getTitleAt(requests.selectedIndex))
                }
                oauth.selectProfile("first")
                navigation.selectedComponent = oauth.navigationPanel
                panel.showModel(HttpRequestModel(auth = HttpAuth.OAuth2("second")))
                assertEquals(0, navigation.selectedIndex)
                assertTrue(requests.isVisible)
                fields.filterIsInstance<JButton>().single {
                    it.toolTipText == com.sk.devutils.i18n.Messages.text("http.request.openOAuth")
                }.doClick()
                assertEquals(oauth.navigationPanel, navigation.selectedComponent)
                assertEquals("Second", oauthList.selectedValue.toString())
                panel.session.oauthProfiles.removeAll { it.id == "second" }
                repeat(2) { panel.session.changed() }
                assertEquals(HttpAuth.OAuth2("second"), panel.currentModel().auth)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `shared refresh keeps collection and history actions attached to their selected request`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                panel.session.collections += HttpCollection("Saved", listOf(CollectionItem.Request(HttpRequestModel(url = "https://saved.example"))))
                panel.session.history.record(HttpRequestModel(url = "https://history.example"), 200, null, 1)
                panel.session.changed()
                val fields = components(panel)
                val tree = fields.filterIsInstance<JTree>().single()
                val collection = (tree.model.root as DefaultMutableTreeNode).getChildAt(0) as DefaultMutableTreeNode
                tree.selectionPath = TreePath((collection.getChildAt(0) as DefaultMutableTreeNode).path)
                val history = fields.filterIsInstance<javax.swing.JList<*>>().single { it.name == "http.history.list" }
                history.selectedIndex = 0
                panel.session.runtimeChanged()
                assertEquals(0, history.selectedIndex)
                val navigation = fields.filterIsInstance<JTabbedPane>().single { it.name == "http.navigation.tabs" }
                navigation.selectedIndex = 1
                history.actionMap.get("openRequest").actionPerformed(java.awt.event.ActionEvent(history, 0, "openRequest"))
                assertEquals("https://history.example", panel.currentModel().url)
                fields.filterIsInstance<JButton>().single { it.name == "http.history.clear" }.doClick()
                assertEquals(0, history.model.size)
                fields.filterIsInstance<JButton>().single { it.name == "http.response.clear" }.doClick()
                assertEquals("https://history.example", panel.currentModel().url)
                fields.filterIsInstance<JButton>().single { it.name == "http.request.clear" }.doClick()
                assertEquals("", panel.currentModel().url)
                assertEquals(1, panel.session.collections.size)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `stream actions require a live connection and deleted OAuth choices do not switch credentials`() {
        SwingUtilities.invokeAndWait {
            val workspace = com.sk.devutils.util.http.HttpClientSession()
            workspace.oauthProfiles += listOf(com.sk.devutils.util.http.HttpOAuthProfile("first", "First"),
                com.sk.devutils.util.http.HttpOAuthProfile("second", "Second"))
            val authorization = HttpStreamAuthorizationPanel(workspace, { emptyMap() }) { _, _, _ -> { "token" to null } }
            val controls = components(authorization).filterIsInstance<JComboBox<*>>()
            controls.single { it.name != "http.stream.oauthProfile" }.selectedIndex = 2
            val profiles = controls.single { it.name == "http.stream.oauthProfile" }
            profiles.selectedIndex = 1
            workspace.oauthProfiles.removeAll { it.id == "second" }
            repeat(2) { authorization.refresh() }
            assertEquals(null, profiles.selectedItem)
            kotlin.test.assertFailsWith<IllegalArgumentException> {
                authorization.prepare("https://api.example", emptyMap(), FlagToken())
            }
            val websocket = HttpWebSocketPanel()
            val sse = HttpSsePanel()
            try {
                val disabled = setOf("http.stream.sendText", "http.stream.sendHex", "http.stream.ping",
                    "http.stream.clear", "http.stream.exportJson", "http.stream.exportText")
                assertTrue(components(websocket).filterIsInstance<JButton>().filter { it.name in disabled }.all { !it.isEnabled })
                assertTrue(components(sse).filterIsInstance<JButton>().filter { it.name in disabled }.all { !it.isEnabled })
            } finally {
                websocket.close()
                sse.close()
            }
        }
    }

    @Test
    fun `capture controls record inspect compare replay and clear independently of request Traffic`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("devutils.uiTests") == "true")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") {
            val body = "captured-response".toByteArray()
            it.sendResponseHeaders(200, body.size.toLong())
            it.responseBody.use { output -> output.write(body) }
        }
        server.start()
        lateinit var panel: HttpClientPanel
        lateinit var capture: HttpCapturePanel
        lateinit var inspector: HttpTrafficPanel
        lateinit var table: JTable
        var proxyPort = 0
        val captured = CompletableFuture<Unit>()
        var cleanup: () -> Unit = {}
        try {
            SwingUtilities.invokeAndWait {
                panel = HttpClientPanel()
                cleanup = { panel.close() }
                val fields = components(panel)
                capture = fields.filterIsInstance<HttpCapturePanel>().single()
                val tabs = fields.filterIsInstance<JTabbedPane>().single { it.name == "http.workspace.tabs" }
                tabs.selectedIndex = 2
                inspector = components(tabs.selectedComponent).filterIsInstance<HttpTrafficPanel>().single()
                table = components(inspector).filterIsInstance<JTable>().single()
                table.model.addTableModelListener { if (table.rowCount > 0) captured.complete(Unit) }
                val controls = components(capture)
                val start = controls.filterIsInstance<JButton>().single { it.text == com.sk.devutils.i18n.Messages.text("http.capture.start") }
                assertFalse(start.isEnabled)
                controls.filterIsInstance<JCheckBox>().single { it.text == com.sk.devutils.i18n.Messages.text("http.capture.legalAck") }.doClick()
                controls.filterIsInstance<JTextField>().single { it.text == com.sk.devutils.util.http.capture.CaptureProxyConfig.DEFAULT_PORT.toString() }.text = "0"
                start.doClick()
                assertTrue(capture.running)
                proxyPort = controls.filterIsInstance<JLabel>().mapNotNull {
                    Regex("127\\.0\\.0\\.1:(\\d+)").find(it.text)?.groupValues?.get(1)?.toInt()
                }.single()
            }
            val url = "http://127.0.0.1:${server.address.port}/capture"
            val client = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(3))
                .proxy(java.net.ProxySelector.of(InetSocketAddress("127.0.0.1", proxyPort))).build()
            val response = client.send(java.net.http.HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(3)).build(),
                java.net.http.HttpResponse.BodyHandlers.ofString())
            assertEquals("captured-response", response.body())
            captured.get(5, TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                assertEquals(0, panel.requestTraffic.store.size())
                table.setRowSelectionInterval(0, 0)
                val selected = table.getValueAt(0, 0)
                inspector.refresh()
                assertEquals(selected, table.getValueAt(table.selectedRow, 0))
                val first = panel.session.traffic.store.snapshot().single()
                panel.session.traffic.store.add(first.copy(url = "$url/second"))
                inspector.refresh()
                table.setRowSelectionInterval(0, 1)
                val compare = components(inspector).filterIsInstance<JButton>().single { it.name == "http.traffic.compare" }
                assertTrue(compare.isEnabled)
                answerDialogs(javax.swing.JOptionPane.OK_OPTION) { compare.doClick() }
                table.setRowSelectionInterval(0, 0)
                components(inspector).filterIsInstance<JButton>().single { it.name == "http.traffic.sendToClient" }.doClick()
                assertEquals(url, panel.currentModel().url)
                components(inspector).filterIsInstance<JButton>().single { it.name == "http.traffic.clear" }.doClick()
                assertEquals(0, table.rowCount)
                assertEquals(0, panel.requestTraffic.store.size())
                components(capture).filterIsInstance<JButton>().single {
                    it.toolTipText == com.sk.devutils.i18n.Messages.text("http.capture.stop")
                }.doClick()
                assertFalse(capture.running)
            }
        } finally {
            SwingUtilities.invokeAndWait { cleanup() }
            server.stop(0)
        }
    }

    @Test
    fun `collection icon actions follow selection and deleting keeps an adjacent node selected`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                val controls = components(panel).filterIsInstance<JButton>()
                val delete = controls.single { it.name == "http.collections.delete" }
                val folder = controls.single { it.name == "http.collections.folder" }
                assertFalse(delete.isEnabled)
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
                assertTrue(delete.text.isNullOrEmpty())
                assertTrue(delete.icon != null)
                assertEquals("Delete", delete.toolTipText)
                assertEquals("Delete", delete.accessibleContext.accessibleName)
                delete.doClick()
                assertEquals("same", tree.lastSelectedPathComponent.toString())
                val remaining = (tree.model.root as DefaultMutableTreeNode).getChildAt(0) as DefaultMutableTreeNode
                tree.selectionPath = TreePath((remaining.getChildAt(1) as DefaultMutableTreeNode).path)
                assertTrue(delete.isEnabled)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `collection requests keep their own traffic and unsaved edits prompt before switching`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("devutils.uiTests") == "true")
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                panel.session.collections += HttpCollection("API", listOf(
                    CollectionItem.Folder("Users", listOf(CollectionItem.Request(HttpRequestModel(name = "list", url = "https://a.example")))),
                    CollectionItem.Request(HttpRequestModel(name = "health", method = "HEAD", url = "https://b.example"))
                ))
                panel.javaClass.getDeclaredMethod("refreshCollections").apply { isAccessible = true }.invoke(panel)
                val tree = components(panel).filterIsInstance<JTree>().single()
                val collection = (tree.model.root as DefaultMutableTreeNode).getChildAt(0) as DefaultMutableTreeNode
                val folder = collection.getChildAt(0) as DefaultMutableTreeNode
                val list = folder.getChildAt(0) as DefaultMutableTreeNode
                val health = collection.getChildAt(1) as DefaultMutableTreeNode
                fun open(node: DefaultMutableTreeNode) {
                    tree.selectionPath = TreePath(node.path)
                    tree.actionMap.get("openRequest").actionPerformed(java.awt.event.ActionEvent(tree, 0, "openRequest"))
                }
                fun icon(node: DefaultMutableTreeNode) = (tree.cellRenderer.getTreeCellRendererComponent(
                    tree, node, false, true, node.isLeaf, 0, false) as javax.swing.JLabel).icon
                assertEquals(3, listOf(collection, folder, list).map(::icon).toSet().size)
                val title = components(panel).filterIsInstance<javax.swing.JLabel>().single { it.name == "http.request.title" }
                open(list)
                assertEquals("API / Users / list", title.text)
                panel.requestTraffic.store.add(com.sk.devutils.util.http.HttpExchange(
                    startedAt = java.time.Instant.now(), method = "GET", url = "https://a.example"))
                open(health)
                assertEquals("API / health", title.text)
                assertEquals(0, panel.requestTraffic.store.size())
                open(list)
                assertEquals(1, panel.requestTraffic.store.size())
                components(panel).filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "URL" }.text =
                    "https://changed.example"
                answerDialogs(javax.swing.JOptionPane.CANCEL_OPTION) { open(health) }
                assertEquals("https://changed.example", panel.currentModel().url)
                assertEquals("API / Users / list", title.text)
                answerDialogs(javax.swing.JOptionPane.YES_OPTION) { open(health) }
                assertEquals("https://changed.example", panel.session.collections.single().requests().single { it.name == "list" }.url)
                assertEquals("HEAD", panel.currentModel().method)
                assertEquals("API / health", title.text)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `OAuth callback hostname choice survives reload`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("devutils.uiTests") == "true")
        SwingUtilities.invokeAndWait {
            val panel = HttpOAuthPanel { }
            try {
                val saved = panel.configurationSnapshot().put("grant", "AUTHORIZATION_CODE_PKCE")
                    .put("redirectIp", false).put("redirectHost", "app.localtest.me")
                    .put("randomPort", false).put("redirectPort", 59394)
                panel.loadConfiguration(saved)
                assertFalse(panel.configurationSnapshot().path("redirectIp").asBoolean())
                assertEquals("http://app.localtest.me:59394/callback", components(panel).filterIsInstance<JTextField>()
                    .single { it.text.endsWith("/callback") }.text)
                panel.loadConfiguration(saved.put("redirectIp", true))
                assertTrue(panel.configurationSnapshot().path("redirectIp").asBoolean())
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
                mainTabs = components(panel).filterIsInstance<JTabbedPane>().single { it.name == "http.workspace.tabs" }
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
                    val split = components(mainTabs.getComponentAt(0)).filterIsInstance<javax.swing.JSplitPane>().single { it.name == "http.requestResponse" }
                    assertTrue(kotlin.math.abs(split.topComponent.height - split.bottomComponent.height) <= 4,
                        "Request ${split.topComponent.height}, response ${split.bottomComponent.height}")
                    assertTrue(split.bottomComponent.height >= 300)
                    val tree = components(panel).filterIsInstance<JTree>().single()
                    assertTrue(tree.isShowing && tree.width >= 200, "Collections must remain visible")
                    val collectionControls = components(panel).filterIsInstance<JButton>().filter {
                        it.name?.startsWith("http.collections.") == true
                    }
                    assertEquals(1, collectionControls.map { SwingUtilities.convertPoint(it, 0, 0, panel).y }.distinct().size,
                        "Collection icons should fit on one row at the default sidebar width")
                    val send = components(panel).filterIsInstance<JButton>().single { it.text == "Send" }
                    val url = components(panel).filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "URL" }
                    assertEquals(SwingUtilities.convertPoint(send, 0, send.height / 2, panel).y,
                        SwingUtilities.convertPoint(url, 0, url.height / 2, panel).y)
                    assertTrue(url.width >= 250, "URL width ${url.width}")
                    val keys = listOf("http.request.save", "http.tools.save", "http.tools.export")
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
                    assertEquals(keys.size, icons.toSet().size, "Save, Save to collection and Export must have distinct rendered icons")
                    assertFalse((0 until mainTabs.tabCount).any { mainTabs.getTitleAt(it) == "Response" })
                    if (width == 1200) capture("request-response")
                    val manager = components(panel).filterIsInstance<HttpOAuthProfilesPanel>().single()
                    components(panel).filterIsInstance<JTabbedPane>().single { it.name == "http.navigation.tabs" }
                        .selectedComponent = manager.navigationPanel
                    if (panel.session.oauthProfiles.isEmpty()) {
                        panel.session.oauthProfiles += com.sk.devutils.util.http.HttpOAuthProfile(name = "Layout")
                        panel.session.changed()
                    }
                    manager.selectProfile(panel.session.oauthProfiles.first().id)
                    components(manager).filterIsInstance<JComboBox<*>>()
                        .single { it.getItemAt(0) is OAuthGrant }.selectedItem = OAuthGrant.AUTHORIZATION_CODE_PKCE
                    val oauthControls = components(manager)
                    val gateway = oauthControls.filterIsInstance<JCheckBox>().single { it.text == "Enable gateway session cookies" }
                    if (!gateway.isSelected) gateway.doClick()
                    oauthControls.filterIsInstance<JTextField>().single {
                        it.accessibleContext.accessibleName == "Issuer or OpenID configuration URL"
                    }.text = "https://gateway.example/auth"
                    oauthControls.filterIsInstance<JTextField>().single {
                        it.accessibleContext.accessibleName == "Gateway HTTPS origins (comma-separated)"
                    }.text = "https://gateway.example, https://api.example"
                }
                SwingUtilities.invokeAndWait {
                    val oauth = components(panel).filterIsInstance<HttpOAuthPanel>().single()
                    val split = components(oauth).filterIsInstance<javax.swing.JSplitPane>()
                        .single { it.name == "http.oauth.configurationOutcome" }
                    assertTrue(kotlin.math.abs(split.topComponent.height.toDouble() /
                        (split.topComponent.height + split.bottomComponent.height) - 0.6) < 0.025,
                        "Configuration ${split.topComponent.height}, outcome ${split.bottomComponent.height}")
                    val grant = components(oauth).filterIsInstance<JComboBox<*>>().single { it.getItemAt(0) is OAuthGrant }
                    assertTrue(SwingUtilities.convertPoint(grant, 0, 0, split.topComponent).y < 70,
                        "OAuth inputs must start at the top")
                    assertTrue(split.bottomComponent.height >= 200)
                    val controls = components(oauth)
                    val enabled = controls.filterIsInstance<JCheckBox>().single { it.text == "Enable gateway session cookies" }
                    val managed = controls.filterIsInstance<JCheckBox>().single { it.name == "http.oauth.managedEnabled" }
                    val enabledPoint = SwingUtilities.convertPoint(enabled, 0, 0, split.topComponent)
                    val managedPoint = SwingUtilities.convertPoint(managed, 0, 0, split.topComponent)
                    assertEquals(enabledPoint.x, managedPoint.x)
                    assertTrue(managedPoint.y >= enabledPoint.y + enabled.height)
                    assertTrue(managedPoint.y - enabledPoint.y - enabled.height <= 8)
                    assertTrue(managed.isShowing && managed.isSelected && managed.isEnabled)
                    assertTrue(managed.width >= managed.preferredSize.width)
                    assertFalse(controls.filterIsInstance<JTextField>().single {
                        it.accessibleContext.accessibleName == "Gateway cookie path"
                    }.isEnabled)
                    assertFalse(controls.filterIsInstance<JPasswordField>().single {
                        it.accessibleContext.accessibleName == "Gateway session cookies"
                    }.isEnabled)
                    if (width == 1200) capture("oauth")
                    mainTabs.selectedIndex = 0
                    components(panel).filterIsInstance<JTabbedPane>().single { it.name == "http.navigation.tabs" }.selectedIndex = 0
                }
            }
            SwingUtilities.invokeAndWait {
                panel.session.environments = com.sk.devutils.util.http.EnvironmentSet(listOf(
                    com.sk.devutils.util.http.HttpEnvironment("Development", listOf(
                        com.sk.devutils.util.http.EnvVariable("baseUrl", "https://api.example"),
                        com.sk.devutils.util.http.EnvVariable("apiKey", "example-private-value", true)
                    )), com.sk.devutils.util.http.HttpEnvironment("Testing")
                ))
                panel.session.changed()
                val manager = components(panel).filterIsInstance<HttpEnvironmentsPanel>().single()
                components(panel).filterIsInstance<JTabbedPane>().single { it.name == "http.navigation.tabs" }
                    .selectedComponent = manager.navigationPanel
                components(panel).filterIsInstance<JList<*>>().single { it.name == "http.env.list" }.selectedIndex = 0
                components(panel).filterIsInstance<JButton>().single { it.name == "http.env.addVariable" }.doClick()
                val table = components(manager).filterIsInstance<JTable>().single()
                table.cellEditor?.cancelCellEditing()
                frame.validate()
                assertEquals("********", renderedValue(table, 1))
                capture("environments-light")
                javax.swing.UIManager.setLookAndFeel(com.formdev.flatlaf.FlatDarkLaf())
                SwingUtilities.updateComponentTreeUI(frame)
                frame.validate()
                assertEquals("********", renderedValue(table, 1))
                capture("environments-dark")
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
            it.responseHeaders.add("Set-Cookie", "test-session=visible-after-reveal; Path=/")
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
                assertTrue(components(panel).filterIsInstance<JButton>()
                    .filter { it.name in setOf("http.request.clear", "http.response.clear") }.all { !it.isEnabled })
                assertTrue(components(panel).filterIsInstance<JLabel>().any { it.text.contains("Parsing warning at line") })
            }
            assertEquals("""{"broken":}""", body.get(5, TimeUnit.SECONDS))
            done.get(5, TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                val workspace = components(panel).filterIsInstance<javax.swing.JSplitPane>()
                    .single { it.name == "http.requestResponse" }
                val tabs = components(panel).filterIsInstance<JTabbedPane>().single { it.name == "http.workspace.tabs" }
                assertTrue(components(tabs.selectedComponent).contains(workspace))
                assertTrue(components(workspace.bottomComponent).filterIsInstance<JLabel>().any { it.text.startsWith("204") })
                val headers = components(workspace.bottomComponent).filterIsInstance<javax.swing.JTextArea>()
                    .single { it.accessibleContext.accessibleName == com.sk.devutils.i18n.Messages.text("http.response.headers") }
                assertFalse(headers.text.contains("visible-after-reveal"))
                val reveal = components(panel).filterIsInstance<JCheckBox>().single { it.name == "http.request.reveal" }
                reveal.doClick()
                assertTrue(headers.text.contains("visible-after-reveal"))
                assertFalse(panel.requestTraffic.reveal)
                reveal.doClick()
                assertFalse(headers.text.contains("visible-after-reveal"))
                val send = components(panel).filterIsInstance<JButton>().single { it.text == "Send" }
                done = completion(send)
                send.doClick()
                tabs.selectedIndex = 1
            }
            done.get(5, TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                val workspace = components(panel).filterIsInstance<javax.swing.JSplitPane>()
                    .single { it.name == "http.requestResponse" }
                val tabs = components(panel).filterIsInstance<JTabbedPane>().single { it.name == "http.workspace.tabs" }
                assertEquals("Traffic", tabs.getTitleAt(tabs.selectedIndex))
            }
        } finally {
            SwingUtilities.invokeAndWait { panel.close() }
            server.stop(0)
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = [true, false])
    fun `Use OAuth profile selects OAuth auth and renews an expired profile token before sending`(refreshAvailable: Boolean) {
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
        val profile = com.sk.devutils.util.http.HttpOAuthProfile(name = "Service")
        try {
            SwingUtilities.invokeAndWait {
                panel = HttpClientPanel()
                panel.session.oauthProfiles += profile
                panel.session.changed()
                panel.showModel(HttpRequestModel(url = "http://127.0.0.1:${server.address.port}/api"))
                val manager = components(panel).filterIsInstance<HttpOAuthProfilesPanel>().single()
                manager.selectProfile(profile.id)
                val fields = components(manager)
                fields.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Token URL" }
                    .text = "http://127.0.0.1:${server.address.port}/token"
                fields.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Client id" }.text = "client"
                val get = fields.filterIsInstance<JButton>().single { it.text == "Get token" }
                getDone = completion(get)
                get.doClick()
            }
            getDone.get(5, TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                val manager = components(panel).filterIsInstance<HttpOAuthProfilesPanel>().single()
                components(manager).filterIsInstance<JButton>().single { it.name == "http.oauth.useProfile" }.doClick()
                assertEquals(HttpAuth.OAuth2(profile.id), panel.currentModel().auth)
                assertEquals("expired", profile.tokens?.accessToken)
                assertEquals("client", profile.configuration.path("clientId").asText())
                val navigation = components(panel).filterIsInstance<JTabbedPane>().single { it.name == "http.navigation.tabs" }
                assertEquals(0, navigation.selectedIndex)
                val send = components(panel).filterIsInstance<JButton>().single { it.text == "Send" }
                sendDone = completion(send)
                send.doClick()
            }
            assertEquals("Bearer renewed", authorization.get(5, TimeUnit.SECONDS))
            sendDone.get(5, TimeUnit.SECONDS)
            val expectedGrant = if (refreshAvailable) "refresh_token" else "client_credentials"
            assertTrue(forms[1].contains("grant_type=$expectedGrant"))
            if (refreshAvailable) assertTrue(forms[1].contains("refresh_token=refresh"))
            SwingUtilities.invokeAndWait {
                assertEquals(HttpAuth.OAuth2(profile.id), panel.currentModel().auth)
                assertEquals("renewed", profile.tokens?.accessToken)
                val oauth = components(panel).filterIsInstance<HttpOAuthPanel>().single()
                val fields = components(oauth)
                fields.filterIsInstance<JButton>().single { it.name == "http.oauth.clear" }.doClick()
                assertEquals(HttpAuth.OAuth2(profile.id), panel.currentModel().auth)
                assertEquals(null, profile.tokens)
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
    fun `OAuth profiles have dedicated authentication and bearer stays separate`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                panel.showModel(HttpRequestModel(auth = HttpAuth.Bearer("token")))
                val fields = components(panel)
                val openOAuth = fields.filterIsInstance<JButton>().single { it.accessibleContext.accessibleName == "Open OAuth 2.0" }
                assertFalse(openOAuth.isVisible)
                assertEquals(HttpAuth.Bearer("token"), panel.currentModel().auth)
                panel.session.oauthProfiles += com.sk.devutils.util.http.HttpOAuthProfile(id = "test-profile", name = "Shared")
                panel.session.changed()
                panel.showModel(HttpRequestModel(auth = HttpAuth.OAuth2("test-profile")))
                assertTrue(openOAuth.isVisible)
                openOAuth.doClick()
                val navigation = fields.filterIsInstance<JTabbedPane>().single { it.name == "http.navigation.tabs" }
                assertEquals("http.oauth.navigation", navigation.selectedComponent.name)
                assertTrue(fields.filterIsInstance<HttpOAuthProfilesPanel>().single().isVisible)
                assertEquals(HttpAuth.OAuth2("test-profile"), panel.currentModel().auth)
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
    fun `managed gateway checkbox gates login and keeps imported cookies out of the manual field`() {
        lateinit var panel: HttpOAuthPanel
        lateinit var prepare: (com.sk.cryptoutils.crypto.spi.CancellationToken) -> com.sk.devutils.util.http.oauth.OAuthGatewaySession?
        var logins = 0
        val manager = com.sk.devutils.util.http.oauth.GatewaySessionManager(
            login = { settings, _ ->
                logins++
                assertEquals(URI.create("https://gateway.example/auth/.well-known/openid-configuration"), settings.loginUri)
                assertEquals("/", settings.path)
                com.sk.devutils.util.http.oauth.OAuthGatewaySession(settings.origins, "_oauth2_proxy_0=imported-secret", settings.path)
            }, probe = { _, current, _ -> current == null })
        try {
            SwingUtilities.invokeAndWait {
                panel = HttpOAuthPanel(gatewayManager = manager) { }
                val fields = components(panel)
                val enabled = fields.filterIsInstance<JCheckBox>().single { it.text == "Enable gateway session cookies" }
                val managed = fields.filterIsInstance<JCheckBox>().single { it.name == "http.oauth.managedEnabled" }
                val form = enabled.parent as javax.swing.JPanel
                val layout = form.layout as java.awt.GridBagLayout
                assertEquals(form, managed.parent)
                assertEquals(layout.getConstraints(enabled).gridy + 1, layout.getConstraints(managed).gridy)
                assertEquals(layout.getConstraints(enabled).gridx, layout.getConstraints(managed).gridx)
                assertEquals(managed.text, managed.accessibleContext.accessibleName)
                assertFalse(fields.filterIsInstance<JTextField>().any { it.accessibleContext.accessibleName == "Managed login discovery URL" })
                val cookies = fields.filterIsInstance<JPasswordField>().single {
                    it.accessibleContext.accessibleName == "Gateway session cookies"
                }
                val path = fields.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Gateway cookie path" }
                val issuer = fields.filterIsInstance<JTextField>().single {
                    it.accessibleContext.accessibleName == "Issuer or OpenID configuration URL"
                }
                assertTrue(managed.isSelected)
                assertFalse(managed.isEnabled)
                assertEquals(null, panel.gatewayPreparation()(com.sk.cryptoutils.crypto.spi.CancellationToken.NEVER))
                assertEquals(0, logins)
                enabled.doClick()
                assertTrue(managed.isEnabled)
                fields.filterIsInstance<JTextField>().single {
                    it.accessibleContext.accessibleName == "Gateway HTTPS origins (comma-separated)"
                }.text = "https://gateway.example, https://api.example"
                assertFalse(cookies.isEditable)
                assertFalse(cookies.isEnabled)
                assertFalse(path.isEditable)
                assertFalse(path.isEnabled)
                assertTrue(cookies.password.isEmpty())
                path.text = "ignored-invalid-manual-path"
                fields.filterIsInstance<JButton>().single { it.name == "http.oauth.discover" }.doClick()
                assertTrue(fields.filterIsInstance<JLabel>().any { it.text.contains("Managed gateway login requires") })
                issuer.text = "https://gateway.example/auth"
                assertEquals(null, panel.gatewaySession())
                prepare = panel.gatewayPreparation()
            }
            val imported = CompletableFuture.supplyAsync {
                prepare(com.sk.cryptoutils.crypto.spi.CancellationToken.NEVER)
            }.get(5, TimeUnit.SECONDS)
            assertEquals(imported, CompletableFuture.supplyAsync {
                prepare(com.sk.cryptoutils.crypto.spi.CancellationToken.NEVER)
            }.get(5, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait {
                assertEquals(imported, panel.gatewaySession())
                assertEquals(1, logins)
                val fields = components(panel)
                val cookies = fields.filterIsInstance<JPasswordField>().single {
                    it.accessibleContext.accessibleName == "Gateway session cookies"
                }
                assertTrue(cookies.password.isEmpty())
                val issuer = fields.filterIsInstance<JTextField>().single {
                    it.accessibleContext.accessibleName == "Issuer or OpenID configuration URL"
                }
                issuer.text = "https://gateway.example/changed"
                assertEquals(null, panel.gatewaySession())
                val enabled = fields.filterIsInstance<JCheckBox>().single { it.text == "Enable gateway session cookies" }
                enabled.doClick()
                assertEquals(null, panel.gatewayPreparation()(com.sk.cryptoutils.crypto.spi.CancellationToken.NEVER))
                enabled.doClick()
                assertEquals(null, panel.gatewaySession())
                fields.filterIsInstance<JCheckBox>().single { it.name == "http.oauth.managedEnabled" }.doClick()
                assertTrue(cookies.isEditable)
                assertTrue(cookies.isEnabled)
                val path = fields.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Gateway cookie path" }
                assertTrue(path.isEditable)
                assertTrue(path.isEnabled)
                assertEquals("ignored-invalid-manual-path", path.text)
                path.text = "/"
                cookies.text = "session=manual-secret"
                assertEquals("session=manual-secret", panel.gatewaySession()!!.cookieHeader)
                fields.filterIsInstance<JCheckBox>().single { it.name == "http.oauth.managedEnabled" }.doClick()
                assertEquals("session=manual-secret", String(cookies.password))
                assertFalse(cookies.isEnabled)
                assertEquals(null, panel.gatewaySession())
                panel.clear()
                assertTrue(fields.filterIsInstance<JCheckBox>().single { it.name == "http.oauth.managedEnabled" }.isSelected)
                assertFalse(fields.filterIsInstance<JCheckBox>().single { it.name == "http.oauth.managedEnabled" }.isEnabled)
                assertTrue(issuer.text.isEmpty())
            }
        } finally {
            SwingUtilities.invokeAndWait { panel.close() }
        }
    }

    @Test
    fun `pasted discovery JSON works with default managed mode without browser or gateway inputs`() {
        lateinit var panel: HttpOAuthPanel
        lateinit var done: CompletableFuture<Unit>
        val manager = com.sk.devutils.util.http.oauth.GatewaySessionManager(
            login = { _, _ -> error("Pasted metadata must not open a browser") },
            probe = { _, _, _ -> error("Pasted metadata must not make a network request") })
        try {
            SwingUtilities.invokeAndWait {
                panel = HttpOAuthPanel(gatewayManager = manager) { }
                val fields = components(panel)
                fields.filterIsInstance<JCheckBox>().single { it.text == "Enable gateway session cookies" }.doClick()
                fields.filterIsInstance<JTextField>().single {
                    it.accessibleContext.accessibleName == "Issuer or OpenID configuration URL"
                }.text = """{"token_endpoint":"https://gateway.example/auth/token"}"""
                val discover = fields.filterIsInstance<JButton>().single { it.name == "http.oauth.discover" }
                done = completion(discover)
                discover.doClick()
            }
            done.get(5, TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                assertEquals("https://gateway.example/auth/token", components(panel).filterIsInstance<JTextField>().single {
                    it.accessibleContext.accessibleName == "Token URL"
                }.text)
            }
        } finally {
            SwingUtilities.invokeAndWait { panel.close() }
        }
    }

    @Test
    fun `gateway session checkbox gates validation and clears hidden settings and masked cookies`() {
        lateinit var panel: HttpOAuthPanel
        lateinit var done: CompletableFuture<Unit>
        try {
            SwingUtilities.invokeAndWait {
                panel = HttpOAuthPanel { }
                val fields = components(panel)
                val origin = fields.filterIsInstance<JTextField>().single {
                    it.accessibleContext.accessibleName == "Gateway HTTPS origins (comma-separated)"
                }
                val enabled = fields.filterIsInstance<JCheckBox>().single { it.text == "Enable gateway session cookies" }
                val settings = fields.filterIsInstance<javax.swing.JPanel>().single { it.name == "http.oauth.gatewaySettings" }
                assertFalse(enabled.isSelected)
                assertFalse(settings.isVisible)
                val cookies = fields.filterIsInstance<JPasswordField>().single {
                    it.accessibleContext.accessibleName == "Gateway session cookies"
                }
                val issuer = fields.filterIsInstance<JTextField>().single {
                    it.accessibleContext.accessibleName == "Issuer or OpenID configuration URL"
                }
                val discover = fields.filterIsInstance<JButton>().single { it.name == "http.oauth.discover" }
                cookies.text = "session=test-gateway-secret"
                assertTrue(cookies.echoChar != 0.toChar())
                issuer.text = """{"token_endpoint":"https://gateway.example/auth/token"}"""
                assertEquals(null, panel.gatewaySession())
                enabled.doClick()
                fields.filterIsInstance<JCheckBox>().single { it.name == "http.oauth.managedEnabled" }.doClick()
                assertTrue(settings.isVisible)
                discover.doClick()
                assertTrue(fields.filterIsInstance<JLabel>().any { it.text.contains("Gateway origins must be HTTPS origins") })
                origin.text = "https://gateway.example, https://api.example"
                val session = panel.gatewaySession()!!
                assertTrue(session.appliesTo(URI.create("https://gateway.example/auth/token")))
                assertTrue(session.appliesTo(URI.create("https://api.example/resource")))
                enabled.doClick()
                assertFalse(settings.isVisible)
                assertEquals(null, panel.gatewaySession())
                enabled.doClick()
                done = completion(discover)
                discover.doClick()
            }
            done.get(5, TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                val fields = components(panel)
                assertTrue(fields.filterIsInstance<JTextField>().any { it.text == "https://gateway.example/auth/token" })
                panel.clear()
                val cookies = fields.filterIsInstance<JPasswordField>().single {
                    it.accessibleContext.accessibleName == "Gateway session cookies"
                }
                assertTrue(cookies.password.isEmpty())
                assertTrue(cookies.echoChar != 0.toChar())
                assertEquals("", fields.filterIsInstance<JTextField>().single {
                    it.accessibleContext.accessibleName == "Gateway HTTPS origins (comma-separated)"
                }.text)
                assertEquals(null, panel.gatewaySession())
                assertFalse(fields.filterIsInstance<JCheckBox>().single { it.text == "Enable gateway session cookies" }.isSelected)
                assertFalse(fields.filterIsInstance<javax.swing.JPanel>().single { it.name == "http.oauth.gatewaySettings" }.isVisible)
                cookies.text = "session=test-gateway-secret"
                panel.close()
                assertTrue(cookies.password.isEmpty())
            }
        } finally {
            SwingUtilities.invokeAndWait { panel.close() }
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
