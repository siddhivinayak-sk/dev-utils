package com.sk.devutils.util.format

import com.fasterxml.jackson.core.JsonLocation
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.networknt.schema.InputFormat
import com.networknt.schema.JsonSchema
import com.networknt.schema.JsonSchemaException
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.PathType
import com.networknt.schema.SchemaValidatorsConfig
import com.networknt.schema.SpecVersion
import com.networknt.schema.SpecVersionDetector
import com.networknt.schema.ValidationMessage
import com.networknt.schema.resource.AllowSchemaLoader
import com.networknt.schema.serialization.JsonNodeReader
import com.networknt.schema.serialization.node.JsonLocationAware
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.TextPosition
import java.io.IOException

internal data class JsonFormatterSchemaError(
    val pointer: String,
    val position: TextPosition?,
    val message: String
)

internal sealed interface JsonFormatterSchemaLoad {
    class Loaded(val schema: JsonSchema, val version: SpecVersion.VersionFlag) : JsonFormatterSchemaLoad
    class Invalid(val reason: String) : JsonFormatterSchemaLoad
}

internal object JsonFormatterSchema {
    private const val CLASSPATH_SCHEME = "classpath:"
    private const val POINTER_SEPARATOR = ": "
    private const val MAX_CAUSE_DEPTH = 8

    private val reader: JsonNodeReader = JsonNodeReader.builder().locationAware().build()

    fun load(schemaText: String): JsonFormatterSchemaLoad {
        val schemaNode = try {
            reader.readTree(schemaText, InputFormat.JSON)
        } catch (invalid: IOException) {
            return JsonFormatterSchemaLoad.Invalid(schemaJsonReason(invalid))
        } catch (wrapped: IllegalArgumentException) {
            return JsonFormatterSchemaLoad.Invalid(schemaJsonReason(wrapped))
        }
        if (schemaNode == null || schemaNode.isMissingNode) {
            return JsonFormatterSchemaLoad.Invalid(Messages.text("utility.json-format.invalid.schemaEmpty"))
        }
        return try {
            val version = SpecVersionDetector.detectOptionalVersion(schemaNode, false)
                .orElse(SpecVersion.VersionFlag.V202012)
            val factory = JsonSchemaFactory.getInstance(version) { builder ->
                builder.jsonNodeReader(reader)
                builder.schemaLoaders { loaders ->
                    loaders.add(AllowSchemaLoader { iri -> iri.toString().startsWith(CLASSPATH_SCHEME) })
                }
            }
            val schema = factory.getSchema(schemaNode, validatorsConfig())
            schema.initializeValidators()
            JsonFormatterSchemaLoad.Loaded(schema, version)
        } catch (unusable: JsonSchemaException) {
            JsonFormatterSchemaLoad.Invalid(schemaReason(unusable))
        }
    }

    fun readDocument(text: String): JsonNode =
        try {
            reader.readTree(text, InputFormat.JSON)
        } catch (invalid: IOException) {
            throw documentFailure(invalid)
        } catch (wrapped: IllegalArgumentException) {
            throw documentFailure(wrapped)
        }

    private fun documentFailure(failure: Exception): JsonFormatterParseException {
        val processing = processingCause(failure)
        val location = processing?.location
        val position = positionOf(location) ?: TextPosition(1, 1)
        val offset = location?.charOffset?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: 0
        val reason = processing?.originalMessage ?: failure.message.orEmpty()
        return JsonFormatterParseException(position, offset, reason, failure)
    }

    private fun processingCause(failure: Throwable): JsonProcessingException? {
        var current: Throwable? = failure
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (current is JsonProcessingException) return current
            current = current.cause
            depth++
        }
        return null
    }

    fun validate(schema: JsonSchema, document: JsonNode): List<JsonFormatterSchemaError> {
        val messages = try {
            schema.validate(document)
        } catch (unusable: JsonSchemaException) {
            throw IllegalArgumentException(schemaReason(unusable), unusable)
        }
        return messages.map(::errorOf).sortedWith(
            compareBy<JsonFormatterSchemaError>(
                { it.position?.line ?: Int.MAX_VALUE },
                { it.position?.column ?: Int.MAX_VALUE },
                { it.pointer }
            )
        )
    }

    private fun validatorsConfig(): SchemaValidatorsConfig =
        SchemaValidatorsConfig.builder()
            .pathType(PathType.JSON_POINTER)
            .locale(Messages.activeLocale)
            .build()

    private fun errorOf(message: ValidationMessage): JsonFormatterSchemaError {
        val pointer = message.instanceLocation?.toString().orEmpty()
        val full = message.message.orEmpty()
        val prefix = pointer + POINTER_SEPARATOR
        val text = if (full.startsWith(prefix)) full.substring(prefix.length) else full
        val location = (message.instanceNode as? JsonLocationAware)?.tokenLocation()
        return JsonFormatterSchemaError(pointer, positionOf(location), text)
    }

    private fun positionOf(location: JsonLocation?): TextPosition? {
        if (location == null || location.lineNr <= 0 || location.columnNr <= 0) return null
        return TextPosition(location.lineNr, location.columnNr)
    }

    private fun schemaJsonReason(invalid: Exception): String {
        val processing = processingCause(invalid)
        val position = positionOf(processing?.location)
        val reason = processing?.originalMessage ?: invalid.message.orEmpty()
        return if (position == null) {
            Messages.text("utility.json-format.invalid.schemaJson", reason)
        } else {
            Messages.text(
                "utility.json-format.invalid.schemaJsonAt",
                position.line.toString(),
                position.column.toString(),
                reason
            )
        }
    }

    private fun schemaReason(unusable: JsonSchemaException): String =
        Messages.text("utility.json-format.invalid.schema", unusable.message.orEmpty())
}
