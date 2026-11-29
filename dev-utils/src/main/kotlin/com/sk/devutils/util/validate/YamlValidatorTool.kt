package com.sk.devutils.util.validate

import com.networknt.schema.JsonSchema
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.format.JsonFormatterSchema
import com.sk.devutils.util.format.JsonFormatterSchemaError
import com.sk.devutils.util.format.JsonFormatterSchemaLoad
import com.sk.devutils.util.format.JsonYamlDocuments
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult

class YamlValidatorTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.yaml-validate.name"),
        category = UtilityCategory.INSPECTION,
        summary = Messages.text("utility.yaml-validate.summary"),
        inputKind = InputKind.DUAL_TEXT,
        options = emptyList(),
        syntaxStyle = SyntaxStyle.YAML,
        isSecurityTool = false,
        autoRunDefault = true,
        inputCaptions = InputCaptions.forUtility(ID),
        secondaryInputOptional = true
    )

    private class DocumentErrors(val index: Int, val errors: List<JsonFormatterSchemaError>)

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val text = textOf(request.input, request)
        try {
            JsonYamlDocuments.readYaml(text, request.cancellation)
        } catch (failure: JsonYamlDocuments.SyntaxFailure) {
            return listOf(syntaxFinding(failure.error))
        }
        val schemaText = schemaTextOf(request) ?: return emptyList()
        return when (val load = JsonFormatterSchema.load(schemaText)) {
            is JsonFormatterSchemaLoad.Invalid -> listOf(UtilityFinding(FINDING_SCHEMA, load.reason, emptyList(), null))
            is JsonFormatterSchemaLoad.Loaded -> emptyList()
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        checkCancelled(request.cancellation)
        val text = textOf(request.input, request)
        val documents = try {
            JsonYamlDocuments.readYaml(text, request.cancellation)
        } catch (failure: JsonYamlDocuments.SyntaxFailure) {
            throw YamlValidatorParseException(failure.error.position, failure.error.detail, failure)
        }
        checkCancelled(request.cancellation)
        val lines = mutableListOf(Messages.text("utility.yaml-validate.report.wellFormed", documents.size.toString()))
        val details = linkedMapOf(
            DETAIL_WELL_FORMED to true.toString(),
            DETAIL_DOCUMENTS to documents.size.toString()
        )
        val schemaText = schemaTextOf(request)
        var errorCount = 0
        if (schemaText != null) {
            val loaded = when (val load = JsonFormatterSchema.load(schemaText)) {
                is JsonFormatterSchemaLoad.Invalid -> throw IllegalArgumentException(load.reason)
                is JsonFormatterSchemaLoad.Loaded -> load
            }
            checkCancelled(request.cancellation)
            val results = schemaResults(text, loaded.schema, request.cancellation)
            errorCount = results.sumOf { it.errors.size }
            lines += schemaLines(results, errorCount)
            details[DETAIL_SCHEMA_VERSION] = loaded.version.name
            details[DETAIL_INVALID_DOCUMENTS] = results.count { it.errors.isNotEmpty() }.toString()
        }
        details[DETAIL_VALID] = (errorCount == 0).toString()
        details[DETAIL_ERROR_COUNT] = errorCount.toString()
        val output = lines.joinToString(LINE_FEED)
        return UtilityResult(output.toByteArray(request.charset), SyntaxStyle.NONE, details, emptyList(), null)
    }

    override fun supportsStreaming(): Boolean = false

    private fun schemaResults(text: String, schema: JsonSchema, cancellation: CancellationToken): List<DocumentErrors> {
        val located = try {
            YamlValidatorDocuments.readLocated(text, cancellation)
        } catch (failure: JsonYamlDocuments.SyntaxFailure) {
            throw YamlValidatorParseException(failure.error.position, failure.error.detail, failure)
        }
        return located.mapIndexed { index, document ->
            checkCancelled(cancellation)
            DocumentErrors(index + 1, JsonFormatterSchema.validate(schema, document))
        }
    }

    private fun schemaLines(results: List<DocumentErrors>, errorCount: Int): List<String> {
        val lines = mutableListOf<String>()
        results.forEach { result ->
            val number = result.index.toString()
            if (result.errors.isEmpty()) {
                lines += Messages.text("utility.yaml-validate.report.documentValid", number)
            } else {
                lines += Messages.text("utility.yaml-validate.report.documentInvalid", number, result.errors.size.toString())
                result.errors.forEach { lines += INDENT + errorLine(it) }
            }
        }
        val invalid = results.count { it.errors.isNotEmpty() }
        lines += if (errorCount == 0) {
            Messages.text("utility.yaml-validate.report.schemaValid")
        } else {
            Messages.text("utility.yaml-validate.report.schemaInvalid", errorCount.toString(), invalid.toString())
        }
        return lines
    }

    private fun errorLine(error: JsonFormatterSchemaError): String {
        val pointer = error.pointer.ifEmpty { Messages.text("utility.yaml-validate.report.root") }
        val position = error.position
            ?: return Messages.text("utility.yaml-validate.report.errorAtPath", pointer, error.message)
        return Messages.text(
            "utility.yaml-validate.report.errorAt",
            position.line.toString(),
            position.column.toString(),
            pointer,
            error.message
        )
    }

    private fun syntaxFinding(error: JsonYamlDocuments.SyntaxError): UtilityFinding =
        UtilityFinding(null, Messages.text("utility.yaml-validate.reason.syntax", error.detail), emptyList(), error.position)

    private fun schemaTextOf(request: UtilityRequest): String? =
        request.secondaryInput?.let { textOf(it, request) }?.ifBlank { null }

    private fun textOf(bytes: ByteArray, request: UtilityRequest): String =
        String(bytes, request.charset).removePrefix(BYTE_ORDER_MARK)

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw JsonYamlDocuments.Cancelled()
    }

    companion object {
        const val ID = "yaml-validate"
        const val FINDING_SCHEMA = "schema"
        const val DETAIL_WELL_FORMED = "wellFormed"
        const val DETAIL_DOCUMENTS = "documents"
        const val DETAIL_VALID = "valid"
        const val DETAIL_ERROR_COUNT = "errorCount"
        const val DETAIL_INVALID_DOCUMENTS = "invalidDocuments"
        const val DETAIL_SCHEMA_VERSION = "schemaVersion"
        private const val LINE_FEED = "\n"
        private const val INDENT = "  "
        private const val BYTE_ORDER_MARK = "\uFEFF"
    }
}
