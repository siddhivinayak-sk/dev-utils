package com.sk.devutils.mcp

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.mcp.JsonRpcErrorCode
import com.sk.cryptoutils.mcp.McpActivityLog
import com.sk.cryptoutils.mcp.McpRequestHandler
import com.sk.cryptoutils.mcp.McpSessionTracker
import com.sk.cryptoutils.mcp.McpToolRegistry
import com.sk.cryptoutils.mcp.SseSession
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.http.PrivateAddressGuard
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class McpEndToEndTest {

    @TempDir
    lateinit var root: Path

    private val mapper = JsonMapper.builder().build()
    private val runs = AtomicInteger()
    private val closeables = ArrayList<AutoCloseable>()
    private val nextId = AtomicInteger(1)

    private lateinit var registry: McpToolRegistry
    private lateinit var handler: McpRequestHandler
    private lateinit var activityLog: McpActivityLog
    private val session = RecordingSession()

    @AfterTest
    fun close() {
        closeables.forEach { it.close() }
    }

    private class RecordingSession : SseSession {
        override val sessionId = "s1"
        override val clientAddress = "127.0.0.1:1"
        override val openedAt: Instant = Instant.now()
        override val isOpen = true
        val delivered = ArrayList<String>()
        override fun deliver(payload: String) {
            delivered += payload
        }

        override fun sendEvent(name: String, data: String) = Unit
        override fun close() = Unit
    }

    private inner class Fake(
        id: String,
        category: UtilityCategory,
        kind: InputKind,
        options: List<UtilityOption> = emptyList(),
        private val action: (UtilityRequest) -> UtilityResult
    ) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id, displayName = id, category = category, summary = "summary of $id", inputKind = kind,
            options = options, syntaxStyle = SyntaxStyle.NONE, isSecurityTool = false, sensitiveInput = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()
        override fun run(request: UtilityRequest): UtilityResult {
            runs.incrementAndGet()
            return action(request)
        }

        override fun supportsStreaming(): Boolean = false
        override fun readiness(): UtilityReadiness = UtilityReadiness.Ready
    }

    private fun text(value: String) = UtilityResult(value.toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)

    private fun echo(action: (UtilityRequest) -> UtilityResult = { text(String(it.input)) }) = Fake(
        "fake-echo", UtilityCategory.ENCODING, InputKind.TEXT,
        listOf(UtilityOption.TextField("token", "Token", "", false, secret = true)), action
    )

    private fun redactor() = Fake("pdf.redactor", UtilityCategory.PDF, InputKind.BINARY) { text("x") }

    private fun httpClient() = Fake(
        "http-client", UtilityCategory.NETWORK, InputKind.DUAL_TEXT,
        listOf(
            UtilityOption.TextField("url", "Url", "", true),
            UtilityOption.Toggle("allowPrivateAddress", "Private", false)
        )
    ) { text("ok") }

    private fun start(utilities: List<Utility>, settings: McpAccessSettings = McpAccessSettings()) {
        val operations = OperationRegistry.createDefault()
        val engine = ExecutionEngine(operations)
        closeables += AutoCloseable { engine.close() }
        registry = McpToolRegistry(operations, engine)
        val utilityRegistry = UtilityRegistry(utilities)
        val executor = UtilityExecutor(workerCount = 1)
        closeables += AutoCloseable { executor.close() }
        UtilityMcpToolAdapter(
            utilityRegistry, executor, UtilityMcpToolCatalog.build(utilityRegistry), { settings },
            guard = PrivateAddressGuard { emptyList() }
        ).registerWith(registry)
        activityLog = McpActivityLog()
        handler = McpRequestHandler(registry, activityLog, McpSessionTracker())
        registry.addSelectionListener { handler.notifyToolsListChanged(listOf(session)) }
    }

    private fun send(method: String, params: String? = null): JsonNode {
        session.delivered.clear()
        val id = nextId.getAndIncrement()
        val tail = if (params == null) "" else ""","params":$params"""
        handler.onMessage(session, """{"jsonrpc":"2.0","id":$id,"method":"$method"$tail}""")
        return mapper.readTree(session.delivered.last())
    }

    private fun call(name: String, arguments: String): JsonNode =
        send("tools/call", """{"name":"$name","arguments":$arguments}""")

    private fun listed(): List<String> {
        val tools = send("tools/list").get("result").get("tools")
        return (0 until tools.size()).map { tools.get(it).get("name").stringValue() }
    }

    private fun quote(path: Path): String = mapper.writeValueAsString(path.toString())

    private fun errorMessage(response: JsonNode): String = assertNotNull(response.get("error")).get("message").stringValue()

    private fun contentText(response: JsonNode): String =
        response.get("result").get("content").let { items ->
            (0 until items.size()).joinToString("\n") { items.get(it).get("text").stringValue() }
        }

    @Test
    fun disabledToolIsRefusedWithoutRunningAndEnablingNotifiesAndRuns() {
        start(listOf(echo(), redactor()))
        assertFalse(registry.isEnabled("pdf_redact"))
        assertFalse("pdf_redact" in listed())
        val refused = call("pdf_redact", """{"inputBase64":"AQ==","outputPath":"x"}""")
        assertEquals(JsonRpcErrorCode.METHOD_NOT_FOUND, refused.get("error").get("code").intValue())
        assertTrue(errorMessage(refused).contains("is disabled"))
        assertEquals(0, runs.get())
        assertTrue(registry.isEnabled("fake_echo"))
        registry.setEnabled("fake_echo", false)
        assertTrue(errorMessage(call("fake_echo", """{"input":"abc"}""")).contains("is disabled"))
        assertEquals(0, runs.get())

        session.delivered.clear()
        registry.setEnabled("fake_echo", true)
        val notification = mapper.readTree(session.delivered.single())
        assertEquals("notifications/tools/list_changed", notification.get("method").stringValue())
        assertTrue("fake_echo" in listed())
        assertEquals("abc", contentText(call("fake_echo", """{"input":"abc"}""")))
        assertEquals(1, runs.get())
    }

    @Test
    fun emptySelectionYieldsEmptyToolsList() {
        start(listOf(echo(), redactor()))
        registry.tools().forEach { registry.setEnabled(it.name, false) }
        assertEquals(emptyList(), listed())
        val refused = call("fake_echo", """{"input":"abc"}""")
        assertTrue(errorMessage(refused).contains("is disabled"))
        assertEquals(0, runs.get())
    }

    @Test
    fun unsupportedProtocolVersionFallsBackToTheDefault() {
        start(listOf(echo()))
        val unknown = send("initialize", """{"protocolVersion":"1999-01-01"}""").get("result")
        assertEquals("2024-11-05", unknown.get("protocolVersion").stringValue())
        val newer = send("initialize", """{"protocolVersion":"2025-06-18"}""").get("result")
        assertEquals("2025-06-18", newer.get("protocolVersion").stringValue())
    }

    @Test
    fun secretsDoNotAppearInResponsesOrTheActivityLog() {
        start(listOf(echo { throw IllegalStateException("bad token hunter2secret") }))
        registry.setEnabled("fake_echo", true)
        val response = call("fake_echo", """{"input":"abc","token":"hunter2secret"}""")
        val body = response.toString() + activityLog.exportText() + activityLog.entries().joinToString { it.toString() }
        assertFalse(body.contains("hunter2secret"))
        assertTrue(response.get("result").get("isError").booleanValue())
    }

    @Test
    fun oversizedTextResultIsCappedThroughTheProtocol() {
        start(listOf(echo { text("x".repeat(10_000)) }), McpAccessSettings(maxResultBytes = 1024))
        registry.setEnabled("fake_echo", true)
        val body = contentText(call("fake_echo", """{"input":"a"}"""))
        assertTrue(body.toByteArray().size <= 1024 + 128, "size ${body.toByteArray().size}")
        assertTrue(body.contains("truncated"))
    }

    @Test
    fun pathsOutsideTheAllowListAreRefusedIncludingSymlinkEscape() {
        val allowed = Files.createDirectory(root.resolve("allowed"))
        val outside = Files.createDirectory(root.resolve("outside"))
        val secret = Files.writeString(outside.resolve("s.txt"), "secret")
        val inside = Files.writeString(allowed.resolve("a.txt"), "inside")
        val fileTool = Fake("fake-file", UtilityCategory.ENCODING, InputKind.TEXT_OR_FILE) { text(String(it.input)) }
        start(listOf(fileTool), McpAccessSettings(fileAllowList = listOf(allowed.toString())))
        registry.setEnabled("fake_file", true)

        assertEquals("inside", contentText(call("fake_file", """{"inputPath":${quote(inside)}}""")))
        val refused = call("fake_file", """{"inputPath":${quote(secret)}}""")
        assertEquals(JsonRpcErrorCode.INVALID_PARAMS, refused.get("error").get("code").intValue())
        assertFalse(refused.toString().contains("secret\""))

        val link = allowed.resolve("link")
        val linked = runCatching { Files.createSymbolicLink(link, outside) }.isSuccess
        assumeTrue(linked, "symbolic links unavailable")
        val escaped = call("fake_file", """{"inputPath":${quote(link.resolve("s.txt"))}}""")
        assertEquals(JsonRpcErrorCode.INVALID_PARAMS, escaped.get("error").get("code").intValue())
        assertEquals(1, runs.get())
    }

    @Test
    fun hostAllowListAndPrivateAddressRefusalsDoNotRunTheTool() {
        start(listOf(httpClient()), McpAccessSettings(hostAllowList = listOf("api.example.com", "127.0.0.1")))
        registry.setEnabled("http_client", true)

        val other = call("http_client", """{"url":"https://other.example.com/x"}""")
        assertEquals(JsonRpcErrorCode.INVALID_PARAMS, other.get("error").get("code").intValue())
        val privateAddress = call("http_client", """{"url":"http://127.0.0.1/x","allowPrivateAddress":true}""")
        assertEquals(JsonRpcErrorCode.INVALID_PARAMS, privateAddress.get("error").get("code").intValue())
        assertEquals(0, runs.get())
        assertFalse(call("http_client", """{"url":"https://api.example.com/x"}""").get("result").get("isError").booleanValue())
        assertEquals(1, runs.get())
    }
}
