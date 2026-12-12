package com.sk.devutils.util.format
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.spi.TextPosition
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.exceptions.Mark
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonParser
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory
import tools.jackson.core.util.DefaultIndenter
import tools.jackson.core.util.DefaultPrettyPrinter
import tools.jackson.core.util.Separators
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.MissingNode
import tools.jackson.databind.node.NullNode
import tools.jackson.dataformat.yaml.YAMLFactory
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.dataformat.yaml.YAMLWriteFeature
import tools.jackson.dataformat.yaml.util.StringQuotingChecker
import java.util.Collections
import java.util.IdentityHashMap
object JsonYamlDocuments {
    const val MAX_CODE_POINTS: Int = 10 * 1024 * 1024
    const val MAX_ALIASES_FOR_COLLECTIONS: Int = 50
    const val MAX_NESTING_DEPTH: Int = 500
    const val MAX_TOKEN_COUNT: Long = 5_000_000L
    const val DOCUMENT_SEPARATOR: String = "---\n"
    private const val MAX_CAUSE_DEPTH = 16
    private const val LINE_FEED = "\n"
    data class SyntaxError(val position: TextPosition?, val detail: String)
    class SyntaxFailure(val error: SyntaxError, cause: Throwable?) : RuntimeException(error.detail, cause)
    class Cancelled : InterruptedException("The JSON and YAML conversion was cancelled")
    private object MergeKeyQuotingChecker : StringQuotingChecker.Default() {
        private fun readResolve(): Any = MergeKeyQuotingChecker
        override fun needToQuoteName(name: String): Boolean =
            name == MergeKeyYamlParser.MERGE_KEY || super.needToQuoteName(name)
        override fun needToQuoteValue(value: String): Boolean =
            value == MergeKeyYamlParser.MERGE_KEY || super.needToQuoteValue(value)
    }
    private val readConstraints: StreamReadConstraints = StreamReadConstraints.builder()
        .maxNestingDepth(MAX_NESTING_DEPTH)
        .maxDocumentLength(MAX_CODE_POINTS.toLong())
        .maxTokenCount(MAX_TOKEN_COUNT)
        .build()
    private val jsonMapper: JsonMapper = JsonMapper.builder(
        JsonFactory.builder().streamReadConstraints(readConstraints).build()
    )
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build()
    private val plainYamlMapper: YAMLMapper = yamlMapper(false)
    private val markedYamlMapper: YAMLMapper = yamlMapper(true)
    private val exactJsonMapper: JsonMapper = jsonMapper.rebuild()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .build()
    private val exactYamlMapper: YAMLMapper = plainYamlMapper.rebuild()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .build()
    fun readJson(text: String): JsonNode {
        val node = parse { jsonMapper.readTree(text) }
        if (node == null || node is MissingNode) throw SyntaxFailure(SyntaxError(TextPosition(1, 1), "No JSON content"), null)
        return node
    }
    fun readJsonExact(text: String): JsonNode {
        val node = parse { exactJsonMapper.readTree(text) }
        if (node == null || node is MissingNode) throw SyntaxFailure(SyntaxError(TextPosition(1, 1), "No JSON content"), null)
        return node
    }
    fun readYaml(text: String, cancellation: CancellationToken = CancellationToken.NEVER): List<JsonNode> =
        readYamlWith(plainYamlMapper, text, cancellation)
    fun readYamlExact(text: String, cancellation: CancellationToken = CancellationToken.NEVER): List<JsonNode> =
        readYamlWith(exactYamlMapper, text, cancellation)
    private fun readYamlWith(mapper: YAMLMapper, text: String, cancellation: CancellationToken): List<JsonNode> = parse {
        val documents = ArrayList<JsonNode>()
        mapper.createParser(text).use { parser ->
            mapper.readerFor(JsonNode::class.java).readValues<JsonNode>(parser).use { iterator ->
                while (iterator.hasNextValue()) {
                    checkCancelled(cancellation)
                    documents.add(iterator.nextValue() ?: NullNode.instance)
                }
            }
        }
        documents
    }
    internal fun createYamlParser(text: String): JsonParser = parse { plainYamlMapper.createParser(text) }
    fun writeJson(node: JsonNode, indent: Int): String {
        require(indent >= 0) { "indent must not be negative" }
        if (indent == 0) return jsonMapper.writeValueAsString(node)
        return jsonMapper.writer().with(prettyPrinter(indent)).writeValueAsString(node)
    }
    fun writeYaml(
        documents: List<JsonNode>,
        startMarker: Boolean,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): String {
        val mapper = if (startMarker) markedYamlMapper else plainYamlMapper
        val output = StringBuilder()
        documents.forEachIndexed { index, document ->
            checkCancelled(cancellation)
            val text = mapper.writeValueAsString(document)
            if (index > 0 && !text.startsWith(DOCUMENT_SEPARATOR.trimEnd())) output.append(DOCUMENT_SEPARATOR)
            output.append(text)
        }
        return output.toString()
    }
    fun syntaxErrorOf(error: Throwable): SyntaxError {
        if (error is SyntaxFailure) return error.error
        val marked = markedCause(error)
        val jackson = error as? JacksonException
        val detail = marked?.let(::yamlDetail) ?: jackson?.originalMessage ?: error.message.orEmpty()
        val position = marked?.let(::markedPosition) ?: jackson?.let(::jacksonPosition)
        return SyntaxError(position, firstLine(detail))
    }
    private inline fun <T> parse(block: () -> T): T =
        try {
            block()
        } catch (failure: JacksonException) {
            throw SyntaxFailure(syntaxErrorOf(failure), failure)
        }
    private fun yamlMapper(startMarker: Boolean): YAMLMapper {
        val loadSettings = LoadSettings.builder()
            .setCodePointLimit(MAX_CODE_POINTS)
            .setMaxAliasesForCollections(MAX_ALIASES_FOR_COLLECTIONS)
            .setAllowRecursiveKeys(false)
            .setAllowDuplicateKeys(false)
            .build()
        val factory = YAMLFactory.builder()
            .loadSettings(loadSettings)
            .streamReadConstraints(readConstraints)
            .stringQuotingChecker(MergeKeyQuotingChecker)
            .configure(YAMLWriteFeature.WRITE_DOC_START_MARKER, startMarker)
            .enable(YAMLWriteFeature.MINIMIZE_QUOTES)
            .enable(YAMLWriteFeature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
            .disable(YAMLWriteFeature.SPLIT_LINES)
            .disable(YAMLWriteFeature.USE_NATIVE_TYPE_ID)
            .disable(YAMLWriteFeature.USE_NATIVE_OBJECT_ID)
            .build()
        return YAMLMapper.builder(MergeKeyYamlFactory(factory))
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build()
    }
    private fun prettyPrinter(indent: Int): DefaultPrettyPrinter {
        val indenter = DefaultIndenter(" ".repeat(indent), LINE_FEED)
        val separators = Separators.createDefaultInstance()
            .withObjectNameValueSpacing(Separators.Spacing.AFTER)
            .withObjectEmptySeparator("")
            .withArrayEmptySeparator("")
        return DefaultPrettyPrinter(separators)
            .withObjectIndenter(indenter)
            .withArrayIndenter(indenter)
    }
    private fun markedCause(error: Throwable): MarkedYamlEngineException? {
        val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH && visited.add(current)) {
            if (current is MarkedYamlEngineException) return current
            current = current.cause
            depth++
        }
        return null
    }
    private fun yamlDetail(error: MarkedYamlEngineException): String? {
        val parts = listOfNotNull(error.context, error.problem).map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.isEmpty()) null else parts.joinToString(": ")
    }
    private fun markedPosition(error: MarkedYamlEngineException): TextPosition? {
        val mark: Mark = error.problemMark.or { error.contextMark }.orElse(null) ?: return null
        return TextPosition(mark.line + 1, mark.column + 1)
    }
    private fun jacksonPosition(error: JacksonException): TextPosition? {
        val location = error.location ?: return null
        if (location.lineNr <= 0) return null
        return TextPosition(location.lineNr, location.columnNr.coerceAtLeast(1))
    }
    private fun firstLine(text: String): String = text.trim().lineSequence().firstOrNull()?.trim().orEmpty()
    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw Cancelled()
    }
}
