package com.sk.devutils.util.format

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

internal object JsonPathBuilder {
    private const val MAX_PATH_LENGTH = 2048
    internal const val MAX_PATHS = 200
    private val mapper = JsonMapper()

    fun validate(text: String, request: UtilityRequest): List<UtilityFinding> =
        try {
            BoundedJsonDocument.parse(text, request)
            emptyList()
        } catch (failure: BoundedJsonDocument.Failure) {
            listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), failure.position))
        }

    fun run(text: String, request: UtilityRequest): UtilityResult =
        try {
            val root = BoundedJsonDocument.parse(text, request)
            generate(root, request)
        } catch (failure: BoundedJsonDocument.Failure) {
            throw IllegalArgumentException(failure.message, failure)
        }

    private fun generate(root: JsonNode, request: UtilityRequest): UtilityResult {
        val pending = ArrayDeque<Pair<JsonNode, String>>()
        pending.add(root to "$")
        val paths = mutableListOf<String>()
        while (pending.isNotEmpty() && paths.size < MAX_PATHS) {
            checkCancelled(request)
            val (node, path) = pending.removeLast()
            if (path.length > MAX_PATH_LENGTH) fail("pathBuilder.error.pathLength")
            paths += path
            if (node.isObject) {
                val entries = node.properties().toList()
                for ((key, value) in entries.asReversed()) {
                    pending.add(value to "$path[${mapper.writeValueAsString(key)}]")
                }
            } else if (node.isArray) {
                for (index in node.size() - 1 downTo 0) pending.add(node[index] to "$path[$index]")
            }
        }
        val truncated = pending.isNotEmpty()
        val warnings = if (truncated) listOf(text("pathBuilder.warning.truncated", MAX_PATHS.toString())) else emptyList()
        val output = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(mapOf("paths" to paths, "truncated" to truncated))
        val encoded = request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(output))
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        return UtilityResult(bytes, SyntaxStyle.JSON,
            mapOf("mode" to JsonFormatterTool.MODE_GENERATE_PATHS, "pathCount" to paths.size.toString(),
                "truncated" to truncated.toString()), warnings,
            PreviewModel.KeyValueTable(listOf(text("pathBuilder.row.count") to paths.size.toString())))
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(JsonFormatterTool.ID)
    }

    private fun fail(key: String): Nothing = throw BoundedJsonDocument.Failure(text(key), null, null)

    private fun text(key: String, vararg args: String): String = Messages.text("utility.json-format.$key", *args)

}
