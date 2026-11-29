package com.sk.cryptoutils.mcp

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class McpTransportHandshakeTest {

    private val mapper = JsonMapper.builder().build()
    private val client = HttpClient.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT)
        .build()
    private val reads: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mcp-it-reader").apply { isDaemon = true }
    }

    private var service: McpService? = null
    private var stream: InputStream? = null

    @AfterTest
    fun tearDown() {
        runCatching { stream?.close() }
        runCatching { service?.stop() }
        runCatching { service?.close() }
        reads.shutdownNow()
    }

    @Test
    fun handshakeOpensStreamInitialisesAndListsTools() {
        val settings = McpSettings(bindAddress = LOOPBACK, port = freePort())
        val started = McpService(initialSettings = settings)
        service = started
        started.start()

        val reader = openStream(started.endpointUrl ?: settings.endpointUrl)
        val messageUri = URI.create(awaitEvent(reader, EVENT_ENDPOINT))

        val initialize = awaitResponse(reader, messageUri, request(1, "initialize", initializeParams()))
        assertEquals(PROTOCOL_VERSION, initialize.path(RESULT).path(PROTOCOL_FIELD).asString())
        val serverInfo = initialize.path(RESULT).path(SERVER_INFO)
        assertTrue(serverInfo.isObject, "serverInfo must be present")
        assertTrue(serverInfo.path(NAME).asString().isNotEmpty(), "serverInfo.name must be set")

        val list = awaitResponse(reader, messageUri, request(2, "tools/list", null))
        val tools = list.path(RESULT).path(TOOLS)
        assertTrue(tools.isArray, "tools/list must return a tools array")
        assertTrue(tools.size() > 0, "tools array must not be empty")
    }

    private fun openStream(endpointUrl: String): BufferedReader {
        val request = HttpRequest.newBuilder(URI.create(endpointUrl))
            .timeout(RESPONSE_TIMEOUT)
            .GET()
            .build()
        val response = bounded {
            client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        }
        assertEquals(200, response.statusCode(), "SSE stream must open with 200")
        val body = response.body()
        stream = body
        return BufferedReader(InputStreamReader(body, StandardCharsets.UTF_8))
    }

    private fun awaitResponse(reader: BufferedReader, messageUri: URI, payload: String): JsonNode {
        val post = HttpRequest.newBuilder(messageUri)
            .timeout(RESPONSE_TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload))
            .build()
        val accepted = bounded {
            client.send(post, HttpResponse.BodyHandlers.ofString())
        }
        assertEquals(202, accepted.statusCode(), "message POST must be accepted")
        return mapper.readTree(awaitEvent(reader, EVENT_MESSAGE))
    }

    private fun awaitEvent(reader: BufferedReader, name: String): String =
        bounded { readEvent(reader, name) }

    private fun readEvent(reader: BufferedReader, name: String): String {
        var event: String? = null
        val data = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: throw IllegalStateException("stream closed")
            when {
                line.isEmpty() -> {
                    if (event == name) return data.toString()
                    event = null
                    data.setLength(0)
                }
                line.startsWith(FIELD_EVENT) -> event = line.substring(FIELD_EVENT.length).trim()
                line.startsWith(FIELD_DATA) -> data.append(stripLeadingSpace(line.substring(FIELD_DATA.length)))
            }
        }
    }

    private fun stripLeadingSpace(value: String): String =
        if (value.startsWith(" ")) value.substring(1) else value

    private fun <T> bounded(work: Callable<T>): T {
        val future = reads.submit(work)
        return try {
            future.get(RESPONSE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
        } catch (failure: Exception) {
            future.cancel(true)
            throw IllegalStateException("transport step timed out", failure)
        }
    }

    private fun request(id: Int, method: String, params: String?): String {
        val suffix = if (params == null) "" else ",\"params\":$params"
        return "{\"jsonrpc\":\"2.0\",\"id\":$id,\"method\":\"$method\"$suffix}"
    }

    private fun initializeParams(): String =
        "{\"protocolVersion\":\"$PROTOCOL_VERSION\",\"capabilities\":{}," +
            "\"clientInfo\":{\"name\":\"integration-test\",\"version\":\"0\"}}"

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val PROTOCOL_VERSION = "2024-11-05"
        const val EVENT_ENDPOINT = "endpoint"
        const val EVENT_MESSAGE = "message"
        const val FIELD_EVENT = "event:"
        const val FIELD_DATA = "data:"
        const val RESULT = "result"
        const val PROTOCOL_FIELD = "protocolVersion"
        const val SERVER_INFO = "serverInfo"
        const val NAME = "name"
        const val TOOLS = "tools"
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(5)
        val RESPONSE_TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}
