package com.sk.devutils.util.validate

import com.fasterxml.jackson.core.JsonLocation
import com.fasterxml.jackson.core.io.ContentReference
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ContainerNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import com.networknt.schema.serialization.node.JsonLocationAwareArrayNode
import com.networknt.schema.serialization.node.JsonLocationAwareBigIntegerNode
import com.networknt.schema.serialization.node.JsonLocationAwareBinaryNode
import com.networknt.schema.serialization.node.JsonLocationAwareBooleanNode
import com.networknt.schema.serialization.node.JsonLocationAwareDoubleNode
import com.networknt.schema.serialization.node.JsonLocationAwareIntNode
import com.networknt.schema.serialization.node.JsonLocationAwareLongNode
import com.networknt.schema.serialization.node.JsonLocationAwareNullNode
import com.networknt.schema.serialization.node.JsonLocationAwareObjectNode
import com.networknt.schema.serialization.node.JsonLocationAwarePOJONode
import com.networknt.schema.serialization.node.JsonLocationAwareTextNode
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.format.JsonYamlDocuments
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.TokenStreamLocation

internal object YamlValidatorDocuments {
    private const val CANCELLATION_INTERVAL = 4096
    private const val TRUNCATED_INPUT = "unexpected end of the YAML stream"
    private val factory: JsonNodeFactory = JsonNodeFactory.instance

    fun readLocated(text: String, cancellation: CancellationToken): List<JsonNode> {
        val documents = ArrayList<JsonNode>()
        try {
            JsonYamlDocuments.createYamlParser(text).use { parser ->
                var token = parser.nextToken()
                while (token != null) {
                    checkCancelled(cancellation)
                    documents.add(readValue(parser, token, cancellation))
                    token = parser.nextToken()
                }
            }
        } catch (failure: JacksonException) {
            throw JsonYamlDocuments.SyntaxFailure(JsonYamlDocuments.syntaxErrorOf(failure), failure)
        }
        return documents
    }

    private fun readValue(parser: JsonParser, first: JsonToken, cancellation: CancellationToken): JsonNode {
        val open = ArrayDeque<ContainerNode<*>>()
        var name: String? = null
        var token: JsonToken? = first
        var count = 0
        while (token != null) {
            count++
            if (count % CANCELLATION_INTERVAL == 0) checkCancelled(cancellation)
            when (token) {
                JsonToken.PROPERTY_NAME -> name = parser.currentName()
                JsonToken.END_OBJECT, JsonToken.END_ARRAY -> {
                    val closed = open.removeLast()
                    if (open.isEmpty()) return closed
                }
                else -> {
                    val node = nodeOf(parser, token)
                    attach(open.lastOrNull(), name, node)
                    if (node is ContainerNode<*>) open.addLast(node) else if (open.isEmpty()) return node
                }
            }
            token = parser.nextToken()
        }
        throw JsonYamlDocuments.SyntaxFailure(JsonYamlDocuments.SyntaxError(null, TRUNCATED_INPUT), null)
    }

    private fun attach(parent: ContainerNode<*>?, name: String?, node: JsonNode) {
        when (parent) {
            is ObjectNode -> parent.set<JsonNode>(name.orEmpty(), node)
            is ArrayNode -> parent.add(node)
            else -> Unit
        }
    }

    private fun nodeOf(parser: JsonParser, token: JsonToken): JsonNode {
        val location = locationOf(parser.currentTokenLocation())
        return when (token) {
            JsonToken.START_OBJECT -> JsonLocationAwareObjectNode(factory, location)
            JsonToken.START_ARRAY -> JsonLocationAwareArrayNode(factory, location)
            JsonToken.VALUE_STRING -> JsonLocationAwareTextNode(parser.string, location)
            JsonToken.VALUE_NUMBER_INT -> integerNode(parser, location)
            JsonToken.VALUE_NUMBER_FLOAT -> JsonLocationAwareDoubleNode(parser.doubleValue, location)
            JsonToken.VALUE_TRUE -> JsonLocationAwareBooleanNode(true, location)
            JsonToken.VALUE_FALSE -> JsonLocationAwareBooleanNode(false, location)
            JsonToken.VALUE_NULL -> JsonLocationAwareNullNode(location)
            else -> embeddedNode(parser.embeddedObject, location)
        }
    }

    private fun integerNode(parser: JsonParser, location: JsonLocation): JsonNode =
        when (parser.numberType) {
            JsonParser.NumberType.INT -> JsonLocationAwareIntNode(parser.intValue, location)
            JsonParser.NumberType.LONG -> JsonLocationAwareLongNode(parser.longValue, location)
            else -> JsonLocationAwareBigIntegerNode(parser.bigIntegerValue, location)
        }

    private fun embeddedNode(value: Any?, location: JsonLocation): JsonNode =
        when (value) {
            null -> JsonLocationAwareNullNode(location)
            is ByteArray -> JsonLocationAwareBinaryNode(value, location)
            else -> JsonLocationAwarePOJONode(value, location)
        }

    private fun locationOf(location: TokenStreamLocation?): JsonLocation {
        if (location == null || location.lineNr <= 0) return JsonLocation.NA
        return JsonLocation(ContentReference.unknown(), -1L, location.charOffset, location.lineNr, location.columnNr)
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw JsonYamlDocuments.Cancelled()
    }
}
