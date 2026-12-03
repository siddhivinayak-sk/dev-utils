package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import java.time.Instant
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import kotlin.test.assertNotNull
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class McpMessageHandlingTest {

    private val mapper = JsonMapper.builder().build()
    private lateinit var operations: OperationRegistry
    private lateinit var engine: ExecutionEngine
    private lateinit var registry: McpToolRegistry
    private lateinit var activityLog: McpActivityLog
    private lateinit var sessionTracker: McpSessionTracker
    private lateinit var handler: McpRequestHandler
    private lateinit var session: FakeSseSession

    @BeforeEach
    fun setUp() {
        operations = OperationRegistry.createDefault()
        engine = ExecutionEngine(operations)
        registry = McpToolRegistry(operations, engine)
        activityLog = McpActivityLog()
        sessionTracker = McpSessionTracker()
        handler = McpRequestHandler(registry, activityLog, sessionTracker)
        session = FakeSseSession()
    }

    @AfterEach
    fun tearDown() {
        engine.close()
    }

    @Test
    fun initializeReturnsProtocolServerInfoAndCapabilities() {
        val result = sendForResult(INITIALIZE)
        assertEquals("2024-11-05", result.get("protocolVersion").stringValue())
        val info = result.get("serverInfo")
        assertEquals("crypto-utils", info.get("name").stringValue())
        assertTrue(info.get("version").stringValue().isNotEmpty())
        assertTrue(result.get("capabilities").get("tools").isObject)
    }

    @Test
    fun initializeAnswersWithClientRequestedVersionAndDeclaresListChanged() {
        for (version in listOf("2025-06-18", "2024-11-05")) {
            session.delivered.clear()
            val body = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":""" +
                """{"protocolVersion":"$version"}}"""
            val result = sendForResult(body)
            assertEquals(version, result.get("protocolVersion").stringValue())
            assertTrue(result.get("capabilities").get("tools").get("listChanged").booleanValue())
        }
    }

    @Test
    fun toolsListCarriesAllFiveAnnotationFields() {
        val tools = sendForResult(toolsList(2)).get("tools")
        for (index in 0 until tools.size()) {
            val annotations = tools.get(index).get("annotations")
            for (field in listOf("title", "readOnlyHint", "destructiveHint", "idempotentHint", "openWorldHint")) {
                assertTrue(annotations.has(field), "missing $field")
            }
        }
    }

    @Test
    fun toolsListIsEmptyWhenNoToolIsEnabled() {
        registry.tools().forEach { registry.setEnabled(it.name, false) }
        val tools = sendForResult(toolsList(2)).get("tools")
        assertEquals(0, tools.size())
    }

    @Test
    fun externalToolIsListedCalledAndGatedByEnabledState() {
        var calls = 0
        val template = registry.tool("hash")!!
        val external = template.copy(
            name = "ext_tool",
            enabled = false,
            defaultEnabled = false
        )
        registry.registerExternal(listOf(external)) { _, _, _ ->
            calls++
            McpToolResult(listOf(McpToolContent.text("ok")), false)
        }
        assertFalse(registry.isEnabled("ext_tool"))
        assertFalse(registry.listedTools().any { it.name == "ext_tool" })
        val failure = org.junit.jupiter.api.assertThrows<McpToolCallException> {
            registry.call("ext_tool", mapper.createObjectNode(), "x")
        }
        assertTrue(failure.error.message.contains("disabled"))
        assertEquals(0, calls)
        registry.setEnabled("ext_tool", true)
        assertTrue(registry.listedTools().any { it.name == "ext_tool" })
        registry.call("ext_tool", mapper.createObjectNode(), "x")
        assertEquals(1, calls)
    }

    @Test
    fun selectionChangeNotifiesSessions() {
        registry.addSelectionListener { handler.notifyToolsListChanged(listOf(session)) }
        registry.setEnabled("mac", false)
        val message = singleResponse()
        assertEquals("notifications/tools/list_changed", message.get("method").stringValue())
        assertFalse(message.has("id"))
    }

    @Test
    fun toolsListReturnsEnabledToolsAndOmitsDisabled() {
        registry.setEnabled("mac", false)
        val result = sendForResult(toolsList(2))
        val names = toolNames(result.get("tools"))
        assertTrue(names.contains("hash"))
        assertFalse(names.contains("mac"))
    }

    @Test
    fun toolsCallHashReturnsContentWithoutError() {
        val result = sendForResult(hashCall(3, "abc"))
        assertFalse(result.get("isError").booleanValue())
        val text = result.get("content").get(0).get("text").stringValue()
        assertEquals(SHA256_ABC, text)
    }

    @Test
    fun toolsCallOnUnknownToolReturnsError() {
        val error = sendForError(unknownCall(4))
        assertEquals(JsonRpcErrorCode.METHOD_NOT_FOUND, error.get("code").intValue())
    }

    @Test
    fun toolsCallOnDisabledToolReturnsError() {
        registry.setEnabled("mac", false)
        val error = sendForError(disabledCall(5))
        assertEquals(JsonRpcErrorCode.METHOD_NOT_FOUND, error.get("code").intValue())
    }

    @Test
    fun toolsCallWithInvalidArgumentsReturnsError() {
        val error = sendForError(missingAlgorithmCall(6))
        assertEquals(JsonRpcErrorCode.INVALID_PARAMS, error.get("code").intValue())
    }

    @Test
    fun malformedBodyReturnsParseError() {
        handler.onMessage(session, "this is not json {")
        val response = singleResponse()
        assertTrue(response.get("id").isNull)
        assertEquals(JsonRpcErrorCode.PARSE_ERROR, response.get("error").get("code").intValue())
    }

    @Test
    fun notificationInitializedProducesNoResponse() {
        handler.onMessage(session, NOTIFICATION_INITIALIZED)
        assertTrue(session.delivered.isEmpty())
    }

    @Test
    fun requestRecordsOneActivityEntry() {
        handler.onMessage(session, INITIALIZE)
        val entries = activityLog.entries()
        assertEquals(1, entries.size)
        assertEquals("initialize", entries[0].method)
    }

    @Test
    fun activityEntryExcludesPlaintextMaterial() {
        handler.onMessage(session, hashCall(7, PLAINTEXT))
        val entry = activityLog.entries().single()
        assertEquals("tools/call", entry.method)
        assertEquals("hash", entry.toolName)
        val rendered = entry.toString() + activityLog.exportText()
        assertFalse(rendered.contains(PLAINTEXT))
    }

    @Test
    fun notificationRecordsNoActivityEntry() {
        handler.onMessage(session, NOTIFICATION_INITIALIZED)
        assertTrue(activityLog.entries().isEmpty())
    }

    private fun sendForResult(body: String): JsonNode {
        handler.onMessage(session, body)
        val response = singleResponse()
        return assertNotNull(response.get("result"))
    }

    private fun sendForError(body: String): JsonNode {
        handler.onMessage(session, body)
        val response = singleResponse()
        return assertNotNull(response.get("error"))
    }

    private fun singleResponse(): JsonNode {
        assertEquals(1, session.delivered.size)
        return mapper.readTree(session.delivered.single())
    }

    private fun toolNames(tools: JsonNode): List<String> =
        (0 until tools.size()).map { tools.get(it).get("name").stringValue() }

    private fun toolsList(id: Int): String =
        """{"jsonrpc":"2.0","id":$id,"method":"tools/list"}"""

    private fun hashCall(id: Int, input: String): String =
        """{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":""" +
            """{"name":"hash","arguments":{"algorithm":"SHA-256","input":"$input",""" +
            """"inputEncoding":"utf-8","outputEncoding":"hex"}}}"""

    private fun unknownCall(id: Int): String =
        """{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":""" +
            """{"name":"does_not_exist","arguments":{}}}"""

    private fun disabledCall(id: Int): String =
        """{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":""" +
            """{"name":"mac","arguments":{}}}"""

    private fun missingAlgorithmCall(id: Int): String =
        """{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":""" +
            """{"name":"hash","arguments":{"input":"abc"}}}"""

    private class FakeSseSession(
        override val sessionId: String = "session-1",
        override val clientAddress: String = "127.0.0.1:50000"
    ) : SseSession {
        override val openedAt: Instant = Instant.now()
        override val isOpen: Boolean = true
        val delivered = mutableListOf<String>()
        val events = mutableListOf<Pair<String, String>>()

        override fun deliver(payload: String) {
            delivered.add(payload)
        }

        override fun sendEvent(name: String, data: String) {
            events.add(name to data)
        }

        override fun close() {}
    }

    private companion object {
        const val INITIALIZE = """{"jsonrpc":"2.0","id":1,"method":"initialize"}"""
        const val NOTIFICATION_INITIALIZED =
            """{"jsonrpc":"2.0","method":"notifications/initialized"}"""
        const val SHA256_ABC =
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        const val PLAINTEXT = "topsecretplaintext"
    }
}
