package com.sk.devutils.util.http

import com.sk.devutils.util.http.oauth.OAuthTokenSet
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class HttpWorkspaceTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `workspace persists reusable data but not runtime OAuth or cookie credentials`() {
        val path = directory.resolve("http-workspace.json")
        val workspace = HttpClientSession()
        workspace.openWorkspace(path)
        workspace.environments = EnvironmentSet(listOf(HttpEnvironment("Dev", listOf(
            EnvVariable("base", "https://api.example"),
            EnvVariable("secret", "environment-credential", true)
        ))), "Dev")
        val oauth = HttpRequestModel(name = "OAuth request", url = "{{base}}/data", auth = HttpAuth.OAuth2("shared"))
        val browser = HttpRequestModel(name = "Browser request", url = "{{base}}/data",
            auth = HttpAuth.BrowserCookie("https://api.example/check"))
        workspace.collections += HttpCollection("APIs", listOf(CollectionItem.Folder("Private", listOf(
            CollectionItem.Request(oauth), CollectionItem.Request(browser)
        ))))
        workspace.history.record(oauth, 200, null, 10)
        val configuration = HttpModelJson.mapper.createObjectNode().apply {
            put("clientId", "{{id}}")
            put("clientSecret", "runtime-client-credential")
            put("password", "{{secret}}")
            put("refreshToken", "runtime-refresh")
            put("gatewayCookies", "runtime-cookie")
            put("scope", "api.read")
            putArray("tokenFields").addObject().put("name", "tenant").put("value", "Dev")
            putArray("tokenHeaders").addObject().put("name", "Authorization").put("value", "runtime-header-credential")
        }
        workspace.oauthProfiles += HttpOAuthProfile("shared", "Shared OAuth", configuration).apply {
            tokens = OAuthTokenSet("runtime-access", refreshToken = "runtime-rotated-refresh", obtainedAt = Instant.now())
            tokenEnvironment = mapOf("secret" to "runtime-context-credential")
        }
        workspace.changed()
        val persisted = Files.readString(path)
        for (secret in listOf("runtime-", "environment-credential")) assertFalse(persisted.contains(secret))
        assertEquals("runtime-client-credential", configuration.path("clientSecret").asText())
        val reopened = HttpClientSession()
        reopened.openWorkspace(path)
        assertEquals(listOf(oauth, browser), reopened.collections.single().requests())
        assertEquals(oauth, reopened.history.entries(true).single().request)
        assertEquals("https://api.example", reopened.environments.activeValues()["base"])
        assertEquals("", reopened.environments.activeValues()["secret"])
        val profile = reopened.oauthProfiles.single()
        assertEquals("shared", profile.id)
        assertNull(profile.tokens)
        assertEquals("{{secret}}", profile.configuration.path("password").asText())
        assertEquals("api.read", profile.configuration.path("scope").asText())
        assertEquals("Dev", profile.configuration.path("tokenFields").first().path("value").asText())
        assertEquals("", profile.configuration.path("clientSecret").asText())
    }

    @Test
    fun `encrypted vault restores masked credentials while the workspace file stays masked`() {
        val path = directory.resolve("http-workspace.json")
        val stored = mutableMapOf<String, String>()
        val vault = object : com.sk.devutils.util.http.oauth.OAuthTokenVault {
            override fun write(key: String, sealedJson: String) { stored[key] = sealedJson }
            override fun read(key: String): String? = stored[key]
            override fun delete(key: String) { stored.remove(key) }
        }
        val workspace = HttpClientSession()
        workspace.openWorkspace(path, vault)
        workspace.environments = EnvironmentSet(listOf(HttpEnvironment("Dev", listOf(
            EnvVariable("secret", "environment-credential", true)))), "Dev")
        val request = HttpRequestModel(name = "Basic", url = "https://api.example", auth = HttpAuth.Basic("user", "request-password"))
        workspace.collections += HttpCollection("APIs", listOf(CollectionItem.Request(request)))
        workspace.oauthProfiles += HttpOAuthProfile("shared", "Shared", HttpModelJson.mapper.createObjectNode().apply {
            put("clientSecret", "client-credential")
            put("redirectPort", 59394)
            put("randomPort", false)
        })
        workspace.changed()
        val persisted = Files.readString(path)
        for (secret in listOf("client-credential", "environment-credential", "request-password")) assertFalse(persisted.contains(secret))
        val reopened = HttpClientSession()
        reopened.openWorkspace(path, vault)
        assertEquals("environment-credential", reopened.environments.activeValues()["secret"])
        assertEquals(request, reopened.collections.single().requests().single())
        val configuration = reopened.oauthProfiles.single().configuration
        assertEquals("client-credential", configuration.path("clientSecret").asText())
        assertEquals(59394, configuration.path("redirectPort").asInt())
        reopened.oauthProfiles.single().configuration.put("clientSecret", "")
        reopened.changed()
        val cleared = HttpClientSession()
        cleared.openWorkspace(path, vault)
        assertEquals("", cleared.oauthProfiles.single().configuration.path("clientSecret").asText())
    }

    @Test
    fun `workspace changes notify all subscribers and unsubscription stops notifications`() {
        val workspace = HttpClientSession()
        workspace.openWorkspace(directory.resolve("http-workspace.json"))
        var first = 0
        var second = 0
        val subscription = workspace.observe { first++ }
        workspace.observe { second++ }
        workspace.changed()
        subscription.close()
        workspace.changed()
        assertEquals(1, first)
        assertEquals(2, second)
        Files.writeString(directory.resolve("invalid.json"), """{"format":"unknown","version":1}""")
        assertFailsWith<IllegalArgumentException> { workspace.openWorkspace(directory.resolve("invalid.json")) }
    }
}
