package com.sk.devutils.ui.http

import com.nimbusds.jose.crypto.MACVerifier
import com.nimbusds.jwt.SignedJWT
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.devutils.util.http.HttpAuth
import com.sk.devutils.util.http.HttpOutcome
import com.sk.devutils.util.http.HttpRequestExecutor
import com.sk.devutils.util.http.HttpRequestModel
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.PrivateAddressGuard
import com.sun.net.httpserver.HttpServer
import java.awt.Component
import java.awt.Container
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JCheckBox
import javax.swing.JButton
import javax.swing.JPasswordField
import javax.swing.JTextField
import javax.swing.SwingUtilities
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HttpJwtAuthPanelTest {
    private fun components(root: Component): List<Component> =
        listOf(root) + if (root is Container) root.components.flatMap(::components) else emptyList()

    private fun field(root: Component, name: String): JTextField =
        components(root).filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == name }

    @Test
    fun `request editor preserves JWT bearer settings and an existing signing key`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            try {
                val key = KeyMaterial.Symmetric(SecretMaterial(ByteArray(32) { it.toByte() }, KeyFormat.RAW_BASE64), 256)
                val auth = HttpAuth.JwtBearer(
                    signAlgorithm = "HS256", issuer = "issuer", subject = "subject",
                    audience = listOf("api,with-comma", "other"), expiresInSeconds = 120,
                    customClaimsJson = """{"role":"test"}""", keyId = "id", key = key
                )
                panel.showModel(HttpRequestModel(auth = auth))
                val restored = assertIs<HttpAuth.JwtBearer>(panel.currentModel().auth)
                assertEquals(auth, restored)
                assertSame(key, restored.key)
            } finally {
                panel.close()
            }
        }
    }

    @Test
    fun `hmac secrets support text and base64 and reject invalid inputs`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpJwtAuthPanel()
            val secret = field(panel, "HMAC secret") as JPasswordField
            val audience = field(panel, "Audience (JSON array)")
            val expires = field(panel, "Expires in seconds")
            val encoded = components(panel).filterIsInstance<JCheckBox>().single()
            secret.text = "secret text"
            assertContentEquals("secret text".toByteArray(), assertIs<KeyMaterial.Symmetric>(panel.auth().key).secret.bytes)
            encoded.isSelected = true
            secret.text = "AAECAw=="
            assertContentEquals(byteArrayOf(0, 1, 2, 3), assertIs<KeyMaterial.Symmetric>(panel.auth().key).secret.bytes)
            secret.text = "not base64!"
            assertFailsWith<IllegalArgumentException> { panel.auth() }
            secret.text = ""
            audience.text = """["valid",1]"""
            assertFailsWith<IllegalArgumentException> { panel.auth() }
            audience.text = ""
            expires.text = "invalid"
            assertFailsWith<IllegalArgumentException> { panel.auth() }
        }

    }

    @Test
    fun `clearing the signing key removes retained key material`() {
        SwingUtilities.invokeAndWait {
            val panel = HttpJwtAuthPanel()
            val key = KeyMaterial.Symmetric(SecretMaterial(ByteArray(32), KeyFormat.RAW_BASE64), 256)
            panel.show(HttpAuth.JwtBearer(key = key))
            assertSame(key, panel.auth().key)
            components(panel).filterIsInstance<JButton>().single { it.accessibleContext.accessibleName == "Clear signing key" }.doClick()
            assertNull(panel.auth().key)
        }
    }

    @Test
    fun `loads a PEM signing key and rejects ambiguous key sources`(@TempDir tempDir: Path) {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val file = tempDir.resolve("key.pem")
        val pem = "-----BEGIN PRIVATE KEY-----\n" +
            Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte())).encodeToString(pair.private.encoded) +
            "\n-----END PRIVATE KEY-----\n"
        Files.writeString(file, pem)
        SwingUtilities.invokeAndWait {
            val panel = HttpJwtAuthPanel()
            field(panel, "Signing key file").text = file.toString()
            assertIs<KeyMaterial.Pair>(panel.auth().key)
            field(panel, "HMAC secret").text = "secret"
            assertFailsWith<IllegalArgumentException> { panel.auth() }
        }
    }

    @Test
    fun `request editor sends a signed JWT bearer with the configured claims`() {
        val authorization = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            authorization.set(exchange.requestHeaders.getFirst("Authorization"))
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        try {
            val secret = "0123456789abcdef0123456789abcdef"
            lateinit var model: HttpRequestModel
            SwingUtilities.invokeAndWait {
                val panel = HttpClientPanel()
                try {
                    panel.showModel(HttpRequestModel(
                        url = "http://127.0.0.1:${server.address.port}/",
                        auth = HttpAuth.JwtBearer(issuer = "issuer", audience = listOf("api"), expiresInSeconds = 120)
                    ))
                    val jwtPanel = components(panel).filterIsInstance<HttpJwtAuthPanel>().single { it.isVisible }
                    field(jwtPanel, "HMAC secret").text = secret
                    model = panel.currentModel()
                } finally {
                    panel.close()
                }
            }
            val result = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })
                .execute(model, hook = HttpSafetyHook.ALLOW)
            assertIs<HttpOutcome.Success>(result)
            val token = SignedJWT.parse(authorization.get().removePrefix("Bearer "))
            assertTrue(token.verify(MACVerifier(secret.toByteArray())))
            assertEquals("issuer", token.jwtClaimsSet.issuer)
            assertEquals(listOf("api"), token.jwtClaimsSet.audience)
        } finally {
            server.stop(0)
        }
    }
}
