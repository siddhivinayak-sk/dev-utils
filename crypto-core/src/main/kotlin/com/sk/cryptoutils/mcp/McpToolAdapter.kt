package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.ExecutionOutcome
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.PublicKeyData
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import java.security.MessageDigest
import tools.jackson.databind.JsonNode

class McpToolAdapter(
    private val operations: OperationRegistry,
    private val engine: ExecutionEngine
) {

    fun run(definition: McpToolDefinition, arguments: JsonNode): McpToolResult {
        val prepared = prepare(definition, arguments)
        val outcome = engine.run(prepared.request)
        return toResult(outcome, prepared.outputEncoding)
    }

    fun prepare(definition: McpToolDefinition, arguments: JsonNode): PreparedCall {
        val tool = definition.name
        if (!arguments.isObject) {
            fail(tool, "arguments", "must be an object")
        }
        val descriptor = resolveAlgorithm(tool, definition.category, arguments)
        val direction = resolveDirection(tool, definition, arguments)
        val inputEncoding = readEncoding(tool, arguments, "inputEncoding", DataEncoding.UTF_8)
        val outputEncoding = readEncoding(tool, arguments, "outputEncoding", DataEncoding.BASE64)
        val input = readInput(tool, definition.category, arguments, inputEncoding)
        val additionalData = readOptionalBytes(tool, arguments, "additionalData", inputEncoding)
        val expectedEncoding = readEncoding(tool, arguments, "expectedEncoding", DataEncoding.BASE64)
        val expectedValue = readOptionalBytes(tool, arguments, "expectedValue", expectedEncoding)
        val keyMaterial = buildKeyMaterial(tool, descriptor, definition.category, direction, arguments)
        val parameters = buildParameters(tool, descriptor, arguments, inputEncoding)
        val request = OperationRequest(
            algorithmId = descriptor.id,
            direction = direction,
            parameters = parameters,
            keyMaterial = keyMaterial,
            input = input,
            additionalData = additionalData,
            expectedValue = expectedValue
        )
        return PreparedCall(request, outputEncoding)
    }

    private fun resolveAlgorithm(
        tool: String,
        category: OperationCategory,
        arguments: JsonNode
    ): AlgorithmDescriptor {
        val node = child(arguments, "algorithm") ?: fail(tool, "algorithm", "is required")
        if (!node.isString) {
            fail(tool, "algorithm", "must be a string")
        }
        val id = node.stringValue()
        val descriptor = operations.algorithmsFor(category).firstOrNull { it.id == id }
        return descriptor ?: fail(tool, "algorithm", "is not a known algorithm for this tool")
    }

    private fun resolveDirection(
        tool: String,
        definition: McpToolDefinition,
        arguments: JsonNode
    ): OperationDirection {
        definition.fixedDirection?.let { return it }
        val node = child(arguments, "direction") ?: return OperationDirection.FORWARD
        if (!node.isString) {
            fail(tool, "direction", "must be a string")
        }
        return McpToolCatalog.directionFor(node.stringValue())
            ?: fail(tool, "direction", "must be forward or reverse")
    }

    private fun readInput(
        tool: String,
        category: OperationCategory,
        arguments: JsonNode,
        encoding: DataEncoding
    ): ByteArray {
        if (!McpToolCatalog.carriesInput(category)) {
            return EMPTY_INPUT
        }
        val node = child(arguments, "input") ?: fail(tool, "input", "is required")
        if (!node.isString) {
            fail(tool, "input", "must be a string")
        }
        return decode(tool, "input", node.stringValue(), encoding)
    }

    private fun readOptionalBytes(
        tool: String,
        arguments: JsonNode,
        field: String,
        encoding: DataEncoding
    ): ByteArray? {
        val node = child(arguments, field) ?: return null
        if (!node.isString) {
            fail(tool, field, "must be a string")
        }
        return decode(tool, field, node.stringValue(), encoding)
    }

    private fun readEncoding(
        tool: String,
        node: JsonNode,
        field: String,
        fallback: DataEncoding
    ): DataEncoding {
        val value = child(node, field) ?: return fallback
        if (!value.isString) {
            fail(tool, field, "must be a string")
        }
        return McpToolCatalog.encodingFor(value.stringValue())
            ?: fail(tool, field, "is not a supported encoding")
    }

    private fun buildKeyMaterial(
        tool: String,
        descriptor: AlgorithmDescriptor,
        category: OperationCategory,
        direction: OperationDirection,
        arguments: JsonNode
    ): KeyMaterial? {
        val requirement = descriptor.keyRequirement
        val node = child(arguments, "key")
        if (node == null) {
            if (requirement.requiredFor(direction)) {
                fail(tool, "key", "is required")
            }
            return null
        }
        if (!node.isObject) {
            fail(tool, "key", "must be an object")
        }
        val dataNode = child(node, "data") ?: fail(tool, "key.data", "is required")
        if (!dataNode.isString) {
            fail(tool, "key.data", "must be a string")
        }
        val encoding = readEncoding(tool, node, "encoding", DataEncoding.BASE64)
        val bytes = decode(tool, "key.data", dataNode.stringValue(), encoding)
        val format = resolveKeyFormat(tool, node, encoding)
        return materialFor(requirement.keyKind, category, direction, bytes, format)
    }

    private fun materialFor(
        keyKind: KeyKind,
        category: OperationCategory,
        direction: OperationDirection,
        bytes: ByteArray,
        format: KeyFormat
    ): KeyMaterial? =
        when (keyKind) {
            KeyKind.NONE -> null
            KeyKind.SYMMETRIC -> KeyMaterial.Symmetric(SecretMaterial(bytes, format), bytes.size * 8)
            KeyKind.PASSWORD -> KeyMaterial.Password(SecretMaterial(bytes, format))
            else -> asymmetricMaterial(category, direction, bytes, format)
        }

    private fun asymmetricMaterial(
        category: OperationCategory,
        direction: OperationDirection,
        bytes: ByteArray,
        format: KeyFormat
    ): KeyMaterial =
        if (usesPrivateKey(category, direction)) {
            KeyMaterial.PrivateOnly(SecretMaterial(bytes, format))
        } else {
            KeyMaterial.PublicOnly(PublicKeyData(bytes, format, fingerprint(bytes)))
        }

    private fun usesPrivateKey(category: OperationCategory, direction: OperationDirection): Boolean =
        when (category) {
            OperationCategory.SIGNATURE,
            OperationCategory.JWS,
            OperationCategory.JWT -> direction == OperationDirection.FORWARD
            else -> direction == OperationDirection.REVERSE
        }

    private fun resolveKeyFormat(tool: String, node: JsonNode, encoding: DataEncoding): KeyFormat {
        val formatNode = child(node, "format") ?: return defaultKeyFormat(encoding)
        if (!formatNode.isString) {
            fail(tool, "key.format", "must be a string")
        }
        return parseKeyFormat(formatNode.stringValue())
            ?: fail(tool, "key.format", "is not a known key format")
    }

    private fun defaultKeyFormat(encoding: DataEncoding): KeyFormat =
        when (encoding) {
            DataEncoding.HEX -> KeyFormat.RAW_HEX
            DataEncoding.BASE64, DataEncoding.BASE64URL -> KeyFormat.RAW_BASE64
            else -> KeyFormat.DER
        }

    private fun parseKeyFormat(token: String): KeyFormat? =
        when (token.lowercase()) {
            "pem" -> KeyFormat.PEM
            "der" -> KeyFormat.DER
            "jwk" -> KeyFormat.JWK
            "jwk_set" -> KeyFormat.JWK_SET
            "pkcs12" -> KeyFormat.PKCS12
            "jks" -> KeyFormat.JKS
            "raw_hex" -> KeyFormat.RAW_HEX
            "raw_base64" -> KeyFormat.RAW_BASE64
            else -> null
        }

    private fun buildParameters(
        tool: String,
        descriptor: AlgorithmDescriptor,
        arguments: JsonNode,
        inputEncoding: DataEncoding
    ): ParameterValues {
        val schema = descriptor.parameterSchema
        val resolved = LinkedHashMap<String, ParameterValue>()
        val provided = child(arguments, "parameters")
        if (provided != null) {
            if (!provided.isObject) {
                fail(tool, "parameters", "must be an object")
            }
            for (entry in provided.properties()) {
                val definition = schema.definition(entry.key) ?: continue
                resolved[entry.key] = coerce(tool, definition, entry.value, inputEncoding)
            }
        }
        for (definition in schema.definitions) {
            if (resolved.containsKey(definition.name)) {
                continue
            }
            val fallback = definition.defaultValue
            if (fallback != null) {
                resolved[definition.name] = fallback
            } else if (definition.required) {
                fail(tool, "parameters.${definition.name}", "is required")
            }
        }
        return ParameterValues(resolved)
    }

    private fun coerce(
        tool: String,
        definition: ParameterDefinition,
        node: JsonNode,
        inputEncoding: DataEncoding
    ): ParameterValue {
        val field = "parameters.${definition.name}"
        return when (definition.kind) {
            ParameterKind.TEXT -> ParameterValue.Text(requireString(tool, field, node))
            ParameterKind.CHOICE -> coerceChoice(tool, field, definition, node)
            ParameterKind.BOOLEAN -> ParameterValue.Bool(requireBoolean(tool, field, node))
            ParameterKind.INTEGER -> coerceInteger(tool, field, definition, node)
            ParameterKind.BYTES -> coerceBytes(tool, field, definition, node, inputEncoding)
        }
    }

    private fun coerceChoice(
        tool: String,
        field: String,
        definition: ParameterDefinition,
        node: JsonNode
    ): ParameterValue {
        val value = requireString(tool, field, node)
        if (definition.choices.isNotEmpty() && value !in definition.choices) {
            fail(tool, field, "must be one of ${definition.choices.joinToString(", ")}")
        }
        return ParameterValue.Choice(value)
    }

    private fun coerceInteger(
        tool: String,
        field: String,
        definition: ParameterDefinition,
        node: JsonNode
    ): ParameterValue {
        val value = when {
            node.isIntegralNumber -> node.longValue()
            node.isString -> node.stringValue().toLongOrNull() ?: fail(tool, field, "must be an integer")
            else -> fail(tool, field, "must be an integer")
        }
        definition.minimum?.let { if (value < it) fail(tool, field, "must be at least $it") }
        definition.maximum?.let { if (value > it) fail(tool, field, "must be at most $it") }
        return ParameterValue.Integer(value)
    }

    private fun coerceBytes(
        tool: String,
        field: String,
        definition: ParameterDefinition,
        node: JsonNode,
        inputEncoding: DataEncoding
    ): ParameterValue {
        val text = requireString(tool, field, node)
        val bytes = decode(tool, field, text, inputEncoding)
        if (definition.allowedByteLengths.isNotEmpty() && bytes.size !in definition.allowedByteLengths) {
            fail(tool, field, "must be ${definition.allowedByteLengths.joinToString(", ")} bytes")
        }
        return ParameterValue.Bytes(bytes, inputEncoding)
    }

    private fun requireString(tool: String, field: String, node: JsonNode): String {
        if (!node.isString) {
            fail(tool, field, "must be a string")
        }
        return node.stringValue()
    }

    private fun requireBoolean(tool: String, field: String, node: JsonNode): Boolean =
        when {
            node.isBoolean -> node.booleanValue()
            node.isString && node.stringValue().equals("true", true) -> true
            node.isString && node.stringValue().equals("false", true) -> false
            else -> fail(tool, field, "must be a boolean")
        }

    private fun toResult(outcome: ExecutionOutcome, outputEncoding: DataEncoding): McpToolResult =
        when (outcome.outcome) {
            Outcome.SUCCEEDED -> successResult(outcome, outputEncoding)
            Outcome.INTEGRITY_FAILURE -> errorResult("integrity verification failed")
            Outcome.CANCELLED -> errorResult("operation was cancelled")
            Outcome.FAILED -> errorResult(outcome.failureReason ?: "operation failed")
        }

    private fun successResult(outcome: ExecutionOutcome, outputEncoding: DataEncoding): McpToolResult {
        val scheme = EncodingScheme.fromDataEncoding(outputEncoding)
        val contents = mutableListOf(McpToolContent.text(EncodingCodec.encode(outcome.output, scheme)))
        for (warning in outcome.warnings) {
            contents.add(McpToolContent.text("warning: $warning"))
        }
        return McpToolResult(contents, false)
    }

    private fun errorResult(message: String): McpToolResult =
        McpToolResult(listOf(McpToolContent.text(message)), true)

    private fun decode(tool: String, field: String, text: String, encoding: DataEncoding): ByteArray {
        val scheme = EncodingScheme.fromDataEncoding(encoding)
        return when (val result = EncodingCodec.decode(text, scheme)) {
            is DecodeResult.Success -> result.bytes
            is DecodeResult.Failure ->
                fail(tool, field, "is not valid ${McpToolCatalog.encodingToken(encoding)}")
        }
    }

    private fun child(node: JsonNode, field: String): JsonNode? =
        node.get(field)?.takeUnless { it.isNull }

    private fun fingerprint(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val builder = StringBuilder(digest.size * 2)
        for (value in digest) {
            builder.append(HEX_DIGITS[(value.toInt() ushr 4) and 0x0F])
            builder.append(HEX_DIGITS[value.toInt() and 0x0F])
        }
        return builder.toString()
    }

    private fun fail(tool: String, argument: String, reason: String): Nothing {
        throw McpToolCallException(
            JsonRpcError(JsonRpcErrorCode.INVALID_PARAMS, "tool '$tool': $argument $reason")
        )
    }

    private companion object {
        val EMPTY_INPUT = ByteArray(0)
        const val HEX_DIGITS = "0123456789abcdef"
    }
}

data class PreparedCall(
    val request: OperationRequest,
    val outputEncoding: DataEncoding
)
