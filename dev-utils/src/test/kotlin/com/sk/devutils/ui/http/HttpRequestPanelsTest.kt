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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpRequestPanelsTest {
    private fun components(root: Component): List<Component> =
        listOf(root) + if (root is Container) root.components.flatMap(::components) else emptyList()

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
                val openOAuth = fields.filterIsInstance<JButton>().single { it.text == "Open OAuth 2.0" }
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
    fun `show redirect reserves an actual callback URL until the panel closes`() {
        var port = 0
        SwingUtilities.invokeAndWait {
            val panel = HttpOAuthPanel { }
            val fields = components(panel)
            fields.filterIsInstance<JButton>().single { it.text == "Show redirect URL" }.doClick()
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
            components(panel).filterIsInstance<JButton>().single { it.text == "Remove selected" }.doClick()
            assertEquals(listOf(HttpField("name", "updated")), panel.fields())
            components(panel).filterIsInstance<JButton>().single { it.text == "Add" }.doClick()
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
