package com.sk.devutils.persist

import com.sk.cryptoutils.app.VersionInfo
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.persist.secret.PassphraseSealer
import com.sk.cryptoutils.persist.secret.WrongPassphraseException
import com.sk.devutils.util.format.JsonYamlDocuments
import java.io.Reader
import java.io.StringReader
import java.io.Writer
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Locale
import org.snakeyaml.engine.v2.api.DumpSettings
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.common.ScalarStyle
import org.snakeyaml.engine.v2.common.SpecVersion
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.core.ObjectWriteContext
import tools.jackson.core.io.IOContext
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.NullNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.dataformat.yaml.YAMLFactory
import tools.jackson.dataformat.yaml.YAMLFactoryBuilder
import tools.jackson.dataformat.yaml.YAMLGenerator
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.dataformat.yaml.YAMLWriteFeature
import tools.jackson.dataformat.yaml.util.StringQuotingChecker

class PresetBundleCodec(
    private val appVersion: String = VersionInfo.applicationVersion,
    private val clock: Clock = Clock.systemUTC(),
    private val random: SecureRandom = SecureRandomFactory.shared()
) {

    private val mapper: YAMLMapper = buildMapper()
    private val nodes: JsonNodeFactory = JsonNodeFactory.instance
    private val encoder: Base64.Encoder = Base64.getEncoder()
    private val decoder: Base64.Decoder = Base64.getDecoder()

    fun encode(
        presets: List<Preset>,
        recipes: List<Recipe>,
        secrets: SecretsExport,
        now: Instant = clock.instant()
    ): String {
        val passphrase = (secrets as? SecretsExport.Encrypted)?.passphrase
        if (passphrase != null) {
            require(passphrase.size >= MIN_PASSPHRASE_LENGTH) {
                "The bundle passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
            }
        }
        val salt = passphrase?.let { PassphraseSealer.newSalt(random) }
        val key = if (passphrase != null && salt != null) PassphraseSealer.deriveKey(passphrase, salt) else null
        try {
            val root = nodes.objectNode()
            root.put(FIELD_FORMAT, FORMAT_NAME)
            root.put(FIELD_FORMAT_VERSION, FORMAT_VERSION)
            root.put(FIELD_APP_VERSION, appVersion)
            root.put(FIELD_EXPORTED_AT, now.truncatedTo(ChronoUnit.SECONDS).toString())
            writeSecretsHeader(root.putObject(FIELD_SECRETS), salt)
            val presetArray = root.putArray(FIELD_PRESETS)
            for (preset in presets) writePreset(presetArray, preset, key)
            val recipeArray = root.putArray(FIELD_RECIPES)
            for (recipe in recipes) writeRecipe(recipeArray, recipe)
            return mapper.writeValueAsString(root)
        } finally {
            key?.fill(0)
        }
    }

    fun decode(text: String, passphrase: CharArray? = null): BundleOutcome =
        decode(text, if (passphrase == null) SecretsChoice.Ask else SecretsChoice.Open(passphrase))

    fun decode(text: String, choice: SecretsChoice): BundleOutcome {
        if (text.length > MAX_BUNDLE_CHARS) {
            return BundleOutcome.Malformed(null, null, "The file is larger than $MAX_BUNDLE_MIB MiB")
        }
        val document = try {
            read(text)
        } catch (failure: JacksonException) {
            val error = JsonYamlDocuments.syntaxErrorOf(failure)
            return BundleOutcome.Malformed(error.position?.line, error.position?.column, error.detail)
        } catch (failure: BundleProblem) {
            return failure.outcome()
        }
        val formatName = document?.fields?.get(FIELD_FORMAT)?.node?.let(::scalarOrNull)
        if (document == null || formatName != FORMAT_NAME) return BundleOutcome.WrongFormat(formatName)
        return try {
            decodeDocument(document, choice)
        } catch (failure: BundleProblem) {
            failure.outcome()
        }
    }

    private fun decodeDocument(document: RawDocument, choice: SecretsChoice): BundleOutcome {
        val version = readVersion(document)
        if (version > FORMAT_VERSION) return BundleOutcome.UnsupportedVersion(version, FORMAT_VERSION)
        val appVersionText = document.fields[FIELD_APP_VERSION]?.let { headerText(it, FIELD_APP_VERSION) }
        val exportedAt = document.fields[FIELD_EXPORTED_AT]?.let(::readExportedAt)
        val header = readSecretsHeader(document.fields[FIELD_SECRETS])
        val parsed = elementsOf(document, FIELD_PRESETS).map { parsePresetEntry(it, header.mode) }
        val recipes = elementsOf(document, FIELD_RECIPES).map(::parseRecipeEntry)
        val sealedCount = parsed.sumOf { (it as? ParsedEntry.Ok)?.preset?.sealed?.size ?: 0 }
        val opened = when {
            sealedCount == 0 -> openAll(parsed, null)
            choice is SecretsChoice.Ask -> return BundleOutcome.PassphraseRequired(sealedCount)
            choice is SecretsChoice.Skip -> openAll(parsed, null)
            choice is SecretsChoice.Open -> {
                val key = PassphraseSealer.deriveKey(choice.passphrase, header.salt!!)
                try {
                    openAll(parsed, key)
                } catch (failure: WrongPassphraseException) {
                    return BundleOutcome.WrongPassphrase
                } finally {
                    key.fill(0)
                }
            }
            else -> openAll(parsed, null)
        }
        return BundleOutcome.Ready(
            PresetBundle(
                formatVersion = version.toInt(),
                appVersion = appVersionText,
                exportedAt = exportedAt,
                secretsMode = header.mode,
                secretsSkipped = sealedCount > 0 && choice is SecretsChoice.Skip,
                presets = opened,
                recipes = recipes
            )
        )
    }

    private fun writeSecretsHeader(target: ObjectNode, salt: ByteArray?) {
        if (salt == null) {
            target.put(FIELD_MODE, BundleSecretsMode.NONE.name)
            return
        }
        target.put(FIELD_MODE, BundleSecretsMode.ENCRYPTED.name)
        target.put(FIELD_KDF, KDF_ARGON2ID)
        target.put(FIELD_SALT, encoder.encodeToString(salt))
    }

    private fun writePreset(target: ArrayNode, preset: Preset, key: ByteArray?) {
        val node = target.addObject()
        node.put(FIELD_UTILITY, preset.utilityId)
        node.put(FIELD_KEY, preset.key)
        preset.description?.let { node.put(FIELD_DESCRIPTION, it) }
        node.put(FIELD_CHARSET, preset.charset)
        node.put(FIELD_AUTO_RUN, preset.autoRun)
        if (preset.options.isNotEmpty()) writeStringMap(node.putObject(FIELD_OPTIONS), preset.options)
        if (preset.secrets.isNotEmpty()) {
            val secretsNode = node.putObject(FIELD_SECRETS)
            for ((role, value) in preset.secrets) writeSecret(secretsNode.putObject(role), value, key)
        }
        preset.inputText?.let { node.put(FIELD_INPUT, it) }
        preset.secondaryText?.let { node.put(FIELD_SECONDARY, it) }
    }

    private fun writeSecret(target: ObjectNode, value: String, key: ByteArray?) {
        if (key == null) {
            target.put(FIELD_EXCLUDED, true)
            return
        }
        val plaintext = value.toByteArray(Charsets.UTF_8)
        try {
            val sealed = PassphraseSealer.seal(key, plaintext, random)
            target.put(FIELD_NONCE, encoder.encodeToString(sealed.nonce))
            target.put(FIELD_VALUE, encoder.encodeToString(sealed.bytes))
        } finally {
            plaintext.fill(0)
        }
    }

    private fun writeRecipe(target: ArrayNode, recipe: Recipe) {
        val node = target.addObject()
        node.put(FIELD_NAME, recipe.name)
        val steps = node.putArray(FIELD_STEPS)
        for (step in recipe.steps) {
            val stepNode = steps.addObject()
            stepNode.put(FIELD_UTILITY, step.utilityId)
            writeStringMap(stepNode.putObject(FIELD_OPTIONS), step.options)
        }
    }

    private fun writeStringMap(target: ObjectNode, values: Map<String, String>) {
        for ((name, value) in values) target.put(name, value)
    }

    private fun read(text: String): RawDocument? =
        mapper.createParser(SpareSlotReader(StringReader(text))).use { parser ->
            val first = parser.nextToken() ?: return null
            if (first != JsonToken.START_OBJECT) {
                parser.readValueAsTree<JsonNode>()
                return null
            }
            val fields = LinkedHashMap<String, RawField>()
            while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                val name = parser.currentName()
                val token = parser.nextToken()
                val location = locationOf(parser)
                fields[name] = if (token == JsonToken.START_ARRAY && name in LISTED_FIELDS) {
                    RawField(null, location, readElements(parser))
                } else {
                    RawField(readTree(parser), location, null)
                }
            }
            if (parser.nextToken() != null) {
                throw BundleProblem(locationOf(parser), "The file holds more than one YAML document")
            }
            RawDocument(fields)
        }

    private fun readElements(parser: JsonParser): List<Located> {
        val elements = ArrayList<Located>()
        while (true) {
            val token = parser.nextToken()
            if (token == null || token == JsonToken.END_ARRAY) break
            val location = locationOf(parser)
            elements.add(Located(readTree(parser), location))
        }
        return elements
    }

    private fun readTree(parser: JsonParser): JsonNode = parser.readValueAsTree<JsonNode>() ?: NullNode.instance

    private fun locationOf(parser: JsonParser): BundleLocation? {
        val location = parser.currentTokenLocation() ?: return null
        if (location.lineNr <= 0) return null
        return BundleLocation(location.lineNr, location.columnNr.coerceAtLeast(1))
    }

    private fun readVersion(document: RawDocument): Long {
        val field = document.fields[FIELD_FORMAT_VERSION]
            ?: throw BundleProblem(null, "The file has no $FIELD_FORMAT_VERSION")
        val node = field.node
        if (node == null || !node.isIntegralNumber || !node.canConvertToLong()) {
            throw BundleProblem(field.location, "$FIELD_FORMAT_VERSION must be a whole number")
        }
        val version = node.longValue()
        if (version < 1) throw BundleProblem(field.location, "$FIELD_FORMAT_VERSION must be at least 1")
        return version
    }

    private fun readExportedAt(field: RawField): Instant? {
        val text = headerText(field, FIELD_EXPORTED_AT) ?: return null
        return try {
            Instant.parse(text)
        } catch (failure: DateTimeParseException) {
            throw BundleProblem(field.location, "$FIELD_EXPORTED_AT is not a valid timestamp")
        }
    }

    private fun readSecretsHeader(field: RawField?): SecretsHeader {
        val node = field?.node
        if (field == null || node == null || node.isNull) return SecretsHeader(BundleSecretsMode.NONE, null)
        if (!node.isObject) throw BundleProblem(field.location, "$FIELD_SECRETS must be a mapping")
        val modeText = node.get(FIELD_MODE)?.let(::scalarOrNull)
            ?: throw BundleProblem(field.location, "$FIELD_SECRETS.$FIELD_MODE is missing")
        val mode = BundleSecretsMode.entries.firstOrNull { it.name == modeText }
            ?: throw BundleProblem(field.location, "Unknown secrets mode '$modeText'")
        if (mode == BundleSecretsMode.NONE) return SecretsHeader(mode, null)
        val kdf = node.get(FIELD_KDF)?.let(::scalarOrNull)
        if (kdf != KDF_ARGON2ID) {
            throw BundleProblem(field.location, "Unsupported key derivation '${kdf.orEmpty()}'")
        }
        val salt = node.get(FIELD_SALT)?.let(::scalarOrNull)?.let(::decodeBase64)
        if (salt == null || salt.size != PassphraseSealer.SALT_LENGTH) {
            throw BundleProblem(field.location, "$FIELD_SECRETS.$FIELD_SALT is missing or invalid")
        }
        return SecretsHeader(mode, salt)
    }

    private fun elementsOf(document: RawDocument, name: String): List<Located> {
        val field = document.fields[name] ?: return emptyList()
        field.elements?.let { return it }
        if (field.node == null || field.node.isNull) return emptyList()
        throw BundleProblem(field.location, "$name must be a list")
    }

    private fun headerText(field: RawField, name: String): String? {
        val node = field.node ?: return null
        if (node.isNull) return null
        return scalarOrNull(node) ?: throw BundleProblem(field.location, "$name must be a single value")
    }

    private fun parsePresetEntry(element: Located, mode: BundleSecretsMode): ParsedEntry {
        val node = element.node
        return try {
            if (!node.isObject) throw EntryProblem("A preset entry must be a mapping")
            ParsedEntry.Ok(parsePreset(node, mode), element.location)
        } catch (failure: EntryProblem) {
            ParsedEntry.Bad(
                BundlePresetEntry.Invalid(
                    utilityId = node.get(FIELD_UTILITY)?.let(::scalarOrNull),
                    key = node.get(FIELD_KEY)?.let(::scalarOrNull),
                    reason = failure.message.orEmpty(),
                    location = element.location
                )
            )
        }
    }

    private fun parsePreset(node: JsonNode, mode: BundleSecretsMode): ParsedPreset {
        val sealed = LinkedHashMap<String, PassphraseSealer.Sealed>()
        val excluded = LinkedHashSet<String>()
        val secretsNode = node.get(FIELD_SECRETS)
        if (secretsNode != null && !secretsNode.isNull) {
            if (!secretsNode.isObject) throw EntryProblem("$FIELD_SECRETS must be a mapping")
            for ((role, secret) in secretsNode.properties()) {
                when (val parsed = parseSecret(role, secret, mode)) {
                    null -> excluded.add(role)
                    else -> sealed[role] = parsed
                }
            }
        }
        return ParsedPreset(
            utilityId = requiredText(node, FIELD_UTILITY),
            key = requiredText(node, FIELD_KEY),
            description = optionalText(node, FIELD_DESCRIPTION),
            charset = optionalText(node, FIELD_CHARSET) ?: DEFAULT_CHARSET,
            autoRun = optionalBoolean(node, FIELD_AUTO_RUN),
            options = optionalStringMap(node, FIELD_OPTIONS),
            inputText = optionalText(node, FIELD_INPUT),
            secondaryText = optionalText(node, FIELD_SECONDARY),
            sealed = sealed,
            excluded = excluded
        )
    }

    private fun parseSecret(role: String, node: JsonNode, mode: BundleSecretsMode): PassphraseSealer.Sealed? {
        if (!node.isObject) throw EntryProblem("Secret '$role' must be a mapping")
        val excluded = node.get(FIELD_EXCLUDED)
        if (excluded != null) {
            if (!excluded.isBoolean || !excluded.booleanValue()) {
                throw EntryProblem("Secret '$role' has an invalid $FIELD_EXCLUDED marker")
            }
            return null
        }
        if (mode != BundleSecretsMode.ENCRYPTED) {
            throw EntryProblem("Secret '$role' is encrypted, but the bundle does not use encryption")
        }
        val nonce = node.get(FIELD_NONCE)?.let(::scalarOrNull)?.let(::decodeBase64)
        val value = node.get(FIELD_VALUE)?.let(::scalarOrNull)?.let(::decodeBase64)
        if (nonce == null || nonce.size != NONCE_LENGTH || value == null || value.size < TAG_LENGTH) {
            throw EntryProblem("Secret '$role' must hold a valid $FIELD_NONCE and $FIELD_VALUE")
        }
        return PassphraseSealer.Sealed(nonce, value)
    }

    private fun openAll(entries: List<ParsedEntry>, key: ByteArray?): List<BundlePresetEntry> =
        entries.map { entry ->
            when (entry) {
                is ParsedEntry.Bad -> entry.invalid
                is ParsedEntry.Ok -> BundlePresetEntry.Decoded(open(entry.preset, key), entry.location)
            }
        }

    private fun open(parsed: ParsedPreset, key: ByteArray?): BundlePreset {
        val revealed = LinkedHashMap<String, String>()
        val excluded = LinkedHashSet(parsed.excluded)
        for ((role, sealed) in parsed.sealed) {
            if (key == null) {
                excluded.add(role)
                continue
            }
            val plaintext = PassphraseSealer.open(key, sealed)
            try {
                revealed[role] = String(plaintext, Charsets.UTF_8)
            } finally {
                plaintext.fill(0)
            }
        }
        return BundlePreset(
            utilityId = parsed.utilityId,
            key = parsed.key,
            description = parsed.description,
            charset = parsed.charset,
            autoRun = parsed.autoRun,
            options = parsed.options,
            inputText = parsed.inputText,
            secondaryText = parsed.secondaryText,
            secrets = revealed,
            excludedSecretRoles = excluded
        )
    }

    private fun parseRecipeEntry(element: Located): BundleRecipeEntry {
        val node = element.node
        return try {
            if (!node.isObject) throw EntryProblem("A recipe entry must be a mapping")
            BundleRecipeEntry.Decoded(BundleRecipe(requiredText(node, FIELD_NAME), parseSteps(node)), element.location)
        } catch (failure: EntryProblem) {
            BundleRecipeEntry.Invalid(node.get(FIELD_NAME)?.let(::scalarOrNull), failure.message.orEmpty(), element.location)
        }
    }

    private fun parseSteps(node: JsonNode): List<PipelineStep> {
        val steps = node.get(FIELD_STEPS)
        if (steps == null || steps.isNull) return emptyList()
        if (!steps.isArray) throw EntryProblem("$FIELD_STEPS must be a list")
        val result = ArrayList<PipelineStep>()
        for (step in steps) {
            if (!step.isObject) throw EntryProblem("A recipe step must be a mapping")
            result.add(PipelineStep(requiredText(step, FIELD_UTILITY), optionalStringMap(step, FIELD_OPTIONS)))
        }
        return result
    }

    private fun requiredText(node: JsonNode, name: String): String {
        val text = optionalText(node, name)
        if (text.isNullOrBlank()) throw EntryProblem("$name is missing or blank")
        return text
    }

    private fun optionalText(node: JsonNode, name: String): String? {
        val value = node.get(name) ?: return null
        if (value.isNull) return null
        return scalarOrNull(value) ?: throw EntryProblem("$name must be a single value")
    }

    private fun optionalBoolean(node: JsonNode, name: String): Boolean {
        val value = node.get(name) ?: return false
        if (value.isNull) return false
        if (!value.isBoolean) throw EntryProblem("$name must be true or false")
        return value.booleanValue()
    }

    private fun optionalStringMap(node: JsonNode, name: String): Map<String, String> {
        val value = node.get(name) ?: return emptyMap()
        if (value.isNull) return emptyMap()
        if (!value.isObject) throw EntryProblem("$name must be a mapping")
        val result = LinkedHashMap<String, String>()
        for ((key, entry) in value.properties()) {
            result[key] = scalarOrNull(entry) ?: throw EntryProblem("$name.$key must be a single value")
        }
        return result
    }

    private fun scalarOrNull(node: JsonNode): String? =
        when {
            node.isString -> node.stringValue()
            node.isNumber || node.isBoolean -> node.asString()
            else -> null
        }

    private fun decodeBase64(text: String): ByteArray? =
        try {
            decoder.decode(text)
        } catch (failure: IllegalArgumentException) {
            null
        }

    private class RawDocument(val fields: Map<String, RawField>)

    private class RawField(val node: JsonNode?, val location: BundleLocation?, val elements: List<Located>?)

    private class Located(val node: JsonNode, val location: BundleLocation?)

    private class SecretsHeader(val mode: BundleSecretsMode, val salt: ByteArray?)

    private class ParsedPreset(
        val utilityId: String,
        val key: String,
        val description: String?,
        val charset: String,
        val autoRun: Boolean,
        val options: Map<String, String>,
        val inputText: String?,
        val secondaryText: String?,
        val sealed: Map<String, PassphraseSealer.Sealed>,
        val excluded: Set<String>
    )

    private sealed interface ParsedEntry {
        class Ok(val preset: ParsedPreset, val location: BundleLocation?) : ParsedEntry
        class Bad(val invalid: BundlePresetEntry.Invalid) : ParsedEntry
    }

    private class BundleProblem(val location: BundleLocation?, reason: String) : RuntimeException(reason) {
        fun outcome(): BundleOutcome.Malformed =
            BundleOutcome.Malformed(location?.line, location?.column, message.orEmpty())
    }

    private class EntryProblem(reason: String) : RuntimeException(reason)

    private class BundleYamlFactory(builder: YAMLFactoryBuilder) : YAMLFactory(builder) {
        override fun _createGenerator(context: ObjectWriteContext, io: IOContext, out: Writer): YAMLGenerator =
            BundleYamlGenerator(
                context,
                io,
                context.getStreamWriteFeatures(_streamWriteFeatures),
                context.getFormatWriteFeatures(_formatWriteFeatures),
                _quotingChecker,
                out,
                _version,
                _dumpSettings
            )
    }

    private class BundleYamlGenerator(
        context: ObjectWriteContext,
        io: IOContext,
        streamFeatures: Int,
        formatFeatures: Int,
        quoting: StringQuotingChecker,
        out: Writer,
        version: SpecVersion?,
        dump: DumpSettings?
    ) : YAMLGenerator(context, io, streamFeatures, formatFeatures, quoting, out, version, dump) {
        override fun writeString(text: String?): JsonGenerator {
            if (text == null || text.indexOf('\n') < 0 || text.none { it in BLOCK_UNSAFE }) return super.writeString(text)
            _verifyValueWrite("write String value")
            _writeScalar(text, "string", ScalarStyle.DOUBLE_QUOTED)
            return this
        }
    }

    private class SpareSlotReader(private val delegate: Reader) : Reader() {
        override fun read(buffer: CharArray, offset: Int, length: Int): Int =
            delegate.read(buffer, offset, if (length > 1) length - 1 else length)

        override fun close() = delegate.close()
    }

    private object BundleQuoting : StringQuotingChecker() {
        private fun readResolve(): Any = BundleQuoting

        private val plainValue = Regex("[A-Za-z][A-Za-z0-9_.+/=-]*")
        private val plainName = Regex("[A-Za-z$][A-Za-z0-9_$.-]*")
        private val reserved = setOf("true", "false", "yes", "no", "on", "off", "y", "n", "null")

        override fun needToQuoteName(name: String): Boolean = !plainName.matches(name) || isReserved(name)

        override fun needToQuoteValue(value: String): Boolean = !plainValue.matches(value) || isReserved(value)

        private fun isReserved(text: String): Boolean = text.lowercase(Locale.ROOT) in reserved
    }

    companion object {
        const val FORMAT_NAME: String = "dev-utils-presets"
        const val FORMAT_VERSION: Int = 1
        const val MIN_PASSPHRASE_LENGTH: Int = 8
        const val MAX_BUNDLE_MIB: Int = 16
        const val MAX_BUNDLE_CHARS: Int = MAX_BUNDLE_MIB * 1024 * 1024
        const val KDF_ARGON2ID: String = "argon2id"
        const val DEFAULT_CHARSET: String = "UTF-8"
        private const val MAX_ALIASES_FOR_COLLECTIONS = 50
        private const val MAX_NESTING_DEPTH = 64
        private const val NONCE_LENGTH = 12
        private const val TAG_LENGTH = 16
        private const val FILE_PREFIX = "dev-utils-presets-"
        private const val FILE_SUFFIX = ".yaml"

        private const val FIELD_FORMAT = "format"
        private const val FIELD_FORMAT_VERSION = "formatVersion"
        private const val FIELD_APP_VERSION = "appVersion"
        private const val FIELD_EXPORTED_AT = "exportedAt"
        private const val FIELD_SECRETS = "secrets"
        private const val FIELD_MODE = "mode"
        private const val FIELD_KDF = "kdf"
        private const val FIELD_SALT = "salt"
        private const val FIELD_PRESETS = "presets"
        private const val FIELD_RECIPES = "recipes"
        private const val FIELD_UTILITY = "utility"
        private const val FIELD_KEY = "key"
        private const val FIELD_DESCRIPTION = "description"
        private const val FIELD_CHARSET = "charset"
        private const val FIELD_AUTO_RUN = "autoRun"
        private const val FIELD_OPTIONS = "options"
        private const val FIELD_INPUT = "input"
        private const val FIELD_SECONDARY = "secondary"
        private const val FIELD_EXCLUDED = "excluded"
        private const val FIELD_NONCE = "nonce"
        private const val FIELD_VALUE = "value"
        private const val FIELD_NAME = "name"
        private const val FIELD_STEPS = "steps"

        private val LISTED_FIELDS = setOf(FIELD_PRESETS, FIELD_RECIPES)
        private const val BLOCK_UNSAFE = "\r\u0085\u2028\u2029\uFEFF"

        fun defaultFileName(date: LocalDate): String =
            FILE_PREFIX + date.format(DateTimeFormatter.BASIC_ISO_DATE) + FILE_SUFFIX

        private fun buildMapper(): YAMLMapper {
            val constraints = StreamReadConstraints.builder()
                .maxNestingDepth(MAX_NESTING_DEPTH)
                .maxDocumentLength(MAX_BUNDLE_CHARS.toLong())
                .build()
            val loadSettings = LoadSettings.builder()
                .setCodePointLimit(MAX_BUNDLE_CHARS)
                .setMaxAliasesForCollections(MAX_ALIASES_FOR_COLLECTIONS)
                .setAllowRecursiveKeys(false)
                .setAllowDuplicateKeys(false)
                .build()
            val builder = YAMLFactory.builder()
                .loadSettings(loadSettings)
                .streamReadConstraints(constraints)
                .stringQuotingChecker(BundleQuoting)
                .disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
                .enable(YAMLWriteFeature.MINIMIZE_QUOTES)
                .enable(YAMLWriteFeature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
                .enable(YAMLWriteFeature.LITERAL_BLOCK_STYLE)
                .disable(YAMLWriteFeature.SPLIT_LINES)
                .disable(YAMLWriteFeature.USE_NATIVE_TYPE_ID)
                .disable(YAMLWriteFeature.USE_NATIVE_OBJECT_ID)
            return YAMLMapper.builder(BundleYamlFactory(builder))
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build()
        }
    }
}
