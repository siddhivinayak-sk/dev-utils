package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import org.apache.tika.metadata.Metadata
import org.apache.tika.mime.MimeTypeException
import org.apache.tika.mime.MimeTypes
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.concurrent.CancellationException

class MediaTypeTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID, displayName = text("name"), category = UtilityCategory.INSPECTION,
        summary = text("summary"), inputKind = InputKind.TEXT_OR_FILE,
        options = listOf(UtilityOption.Choice(ACTION, text("option.action"), ACTIONS, DETECT)),
        syntaxStyle = SyntaxStyle.NONE, isSecurityTool = false,
        keywords = listOf("mime", "media type", "extension", "file type", "detect", "magic"),
        examples = listOf(
            UtilityExample("extension", "utility.media-type.example.extension.title", ".pdf", null, mapOf(ACTION to EXTENSION)),
            UtilityExample("type", "utility.media-type.example.type.title", "image/jpeg", null, mapOf(ACTION to TYPE))
        ),
        autoRunDefault = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val action = request.options[ACTION] ?: DETECT
        if (action !in ACTIONS) {
            return listOf(UtilityFinding(ACTION, Messages.text("option.invalid.choice"), ACTIONS, null))
        }
        if (request.input.isEmpty()) return listOf(finding("error.empty"))
        if (action == DETECT) return emptyList()
        if (request.input.size > MAX_QUERY_BYTES) return listOf(finding("error.queryLength"))
        val query = try {
            query(request)
        } catch (_: CharacterCodingException) {
            return listOf(finding("error.encoding"))
        }
        if (query.isBlank() || query.any { it.isISOControl() }) return listOf(finding("error.query"))
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val action = request.options[ACTION] ?: DETECT
        val rows: List<Pair<String, String>>
        val warnings = mutableListOf<String>()
        when (action) {
            EXTENSION -> {
                val value = query(request).lowercase(Locale.ROOT).substringAfterLast('/').substringAfterLast('\\')
                val name = if ('.' in value) value else ".$value"
                val suffix = byExtension.keys.filter { name.endsWith(it) }.maxByOrNull { it.length }
                    ?: throw IllegalArgumentException(text("error.unknownExtension"))
                rows = listOf(text("row.extension") to suffix) +
                    byExtension.getValue(suffix).map { text("row.type") to it }
            }
            TYPE -> {
                val type = try {
                    mimeTypes.getRegisteredMimeType(query(request))
                } catch (_: MimeTypeException) {
                    null
                } ?: throw IllegalArgumentException(text("error.unknownType"))
                rows = listOf(text("row.type") to type.name) +
                    if (type.extensions.isEmpty()) listOf(text("row.extensions") to text("value.none"))
                    else type.extensions.sorted().map { text("row.extension") to it }
            }
            else -> {
                val detected = mimeTypes.detect(ByteArrayInputStream(request.input), Metadata()).toString()
                rows = listOf(text("row.detected") to detected)
                warnings += text("warning.detect")
            }
        }
        if (request.cancellation.cancelled) throw CancellationException(ID)
        return UtilityResult(
            rows.joinToString("\n") { (label, value) -> "$label: $value" }.toByteArray(request.charset),
            SyntaxStyle.NONE,
            mapOf("action" to action, "result" to rows.joinToString("\n") { (label, value) -> "$label: $value" }),
            warnings,
            PreviewModel.KeyValueTable(rows)
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun query(request: UtilityRequest): String = request.charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(request.input)).toString().trim()

    private fun finding(key: String) = UtilityFinding(null, text(key), emptyList(), null)

    companion object {
        const val ID = "media-type"
        const val ACTION = "action"
        const val EXTENSION = "extension"
        const val TYPE = "type"
        const val DETECT = "detect"
        private val ACTIONS = listOf(EXTENSION, TYPE, DETECT)
        private const val MAX_QUERY_BYTES = 4096
        private val mimeTypes: MimeTypes by lazy { MimeTypes.getDefaultMimeTypes() }
        private val byExtension: Map<String, List<String>> by lazy {
            val matches = sortedMapOf<String, MutableSet<String>>()
            for (name in mimeTypes.mediaTypeRegistry.types) {
                val type = mimeTypes.getRegisteredMimeType(name.toString()) ?: continue
                for (extension in type.extensions) {
                    matches.getOrPut(extension.lowercase(Locale.ROOT)) { sortedSetOf() }.add(type.name)
                }
            }
            matches.mapValues { it.value.toList() }
        }
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
