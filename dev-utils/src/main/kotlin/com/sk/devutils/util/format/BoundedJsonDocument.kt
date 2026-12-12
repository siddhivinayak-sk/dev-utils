package com.sk.devutils.util.format

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import java.util.concurrent.CancellationException
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

internal object BoundedJsonDocument {
    private const val MAX_INPUT_BYTES = 1024 * 1024
    private const val MAX_NODES = 10_000
    private const val MAX_DEPTH = 128
    private val mapper = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build()

    fun parse(text: String, request: UtilityRequest): JsonNode {
        checkCancelled(request)
        if (request.input.size > MAX_INPUT_BYTES) fail("bounded.error.size")
        val root = try {
            mapper.readTree(text)
        } catch (failure: JacksonException) {
            val location = failure.location
            val position = if (location != null && location.lineNr > 0 && location.columnNr > 0) {
                TextPosition(location.lineNr, location.columnNr)
            } else null
            throw Failure(failure.originalMessage ?: failure.message.orEmpty(), position, failure)
        }
        if (root == null || root.isMissingNode) fail("reason.empty")
        val pending = ArrayDeque<Pair<JsonNode, Int>>()
        pending.add(root to 0)
        var count = 0
        while (pending.isNotEmpty()) {
            checkCancelled(request)
            val (node, depth) = pending.removeLast()
            if (++count > MAX_NODES) fail("bounded.error.nodes")
            if (depth > MAX_DEPTH) fail("bounded.error.depth")
            if (node.isObject) {
                for ((key, value) in node.properties()) {
                    if (key.codePoints().anyMatch { it in 0xD800..0xDFFF }) fail("bounded.error.unicode")
                    pending.add(value to depth + 1)
                }
            } else if (node.isArray) {
                for (value in node) pending.add(value to depth + 1)
            }
        }
        return root
    }

    fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(JsonFormatterTool.ID)
    }

    private fun fail(key: String): Nothing =
        throw Failure(Messages.text("utility.json-format.$key"), null, null)

    class Failure(message: String, val position: TextPosition?, cause: Throwable?) : Exception(message, cause)
}
