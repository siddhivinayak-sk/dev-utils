package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.convert.ImageCompressTool
import com.sk.devutils.util.convert.FileSplitterTool
import com.sk.devutils.util.convert.ImageConvertTool
import com.sk.devutils.util.convert.TimestampTool
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.encoding.Base64Tool
import com.sk.devutils.util.encoding.EscapeTool
import com.sk.devutils.util.encoding.GzipTool
import com.sk.devutils.util.encoding.HtmlEntityTool
import com.sk.devutils.util.encoding.UrlTool
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.format.JsonYamlTool
import com.sk.devutils.util.format.SqlFormatterTool
import com.sk.devutils.util.format.XmlFormatterTool
import com.sk.devutils.util.generate.LoremTool
import com.sk.devutils.util.generate.PasswordTool
import com.sk.devutils.util.generate.UuidTool
import com.sk.devutils.util.inspect.ChecksumTool
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.inspect.CronTool
import com.sk.devutils.util.inspect.HashGeneratorTool
import com.sk.devutils.util.inspect.JwtTool
import com.sk.devutils.util.inspect.KeystoreTool
import com.sk.devutils.util.inspect.RegexTool
import com.sk.devutils.util.security.JwtInspectorTool
import com.sk.devutils.util.security.MagicDecoderTool
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.isSatisfiedBy
import com.sk.devutils.util.validate.XmlValidatorTool
import com.sk.devutils.util.validate.YamlValidatorTool
import java.util.Locale
import javax.swing.JPasswordField
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VisibilityRulesTest {
    private val base64 = Base64Tool()
    private val url = UrlTool()
    private val htmlEntity = HtmlEntityTool()
    private val escape = EscapeTool()
    private val gzip = GzipTool()
    private val jsonFormat = JsonFormatterTool()
    private val jsonYaml = JsonYamlTool()
    private val xmlFormat = XmlFormatterTool()
    private val sqlFormat = SqlFormatterTool()
    private val encodingAndFormatting = listOf(base64, url, htmlEntity, escape, gzip, jsonFormat, jsonYaml, xmlFormat, sqlFormat)
    private val imageConvert = ImageConvertTool()
    private val imageCompress = ImageCompressTool()
    private val timestamp = TimestampTool()
    private val uuid = UuidTool()
    private val password = PasswordTool()
    private val lorem = LoremTool()
    private val cron = CronTool()
    private val regex = RegexTool()
    private val magicDecoder = MagicDecoderTool()
    private val checksum = ChecksumTool()
    private val xmlValidator = XmlValidatorTool()
    private val yamlValidator = YamlValidatorTool()
    private val conversionAndGeneration: List<Utility>
        get() = listOf(imageConvert, imageCompress, timestamp, uuid, password, lorem, cron, regex, hashGenerator(), magicDecoder, jwt())
    private val allUtilities: List<Utility>
        get() = encodingAndFormatting + conversionAndGeneration

    @Test
    fun base64ShowsEncodeOptionsOnlyWhenEncodingAndWrapSettingsOnlyWhenWrapping() {
        assertEquals(setOf("mode", "variant", "wrapLines", "inputCharset", "dataUri"), visible(base64))
        assertEquals(
            setOf("mode", "variant", "wrapLines", "wrapWidth", "lineSeparator", "inputCharset", "dataUri"),
            visible(base64, "wrapLines" to "true")
        )
        assertEquals(setOf("mode", "variant", "outputCharset"), visible(base64, "mode" to "DECODE", "wrapLines" to "true"))
    }

    @Test
    fun urlShowsScopeOnlyWhenEncodingAndCharsetInEveryMode() {
        assertEquals(setOf("mode", "scope", "charset"), visible(url))
        listOf("decode", "parse", "build-from-pairs", "parse-components").forEach { mode ->
            assertEquals(setOf("mode", "charset"), visible(url, "mode" to mode), mode)
        }
    }

    @Test
    fun keystoreMigrationShowsOnlyRelevantOptionsAndMasksPasswords() {
        val tool = KeystoreTool()
        val common = setOf("action", "type", "password")
        val migration = common + setOf("scope", "destinationType", "sourceKeyPassword", "sourceKeyPasswords",
            "destinationPassword", "destinationKeyPassword")
        assertEquals(common + setOf("chain", "includePem", "includeKeyInfo"), visible(tool))
        assertEquals(common + setOf("chain", "format", "alias"), visible(tool, "action" to "export"))
        assertEquals(common + "includePem", visible(tool, "action" to "inspectBags"))
        assertEquals(migration, visible(tool, "action" to "migrate"))
        assertEquals(migration + "alias", visible(tool, "action" to "migrate", "scope" to "single"))
        assertEquals(common + setOf("alias", "sourceKeyPassword", "confirmExtract", "extractPassword", "repeatExtractPassword"),
            visible(tool, "action" to "extractPrivate"))
        assertFalse(tool.descriptor.autoRunWhen.isSatisfiedBy(mapOf("action" to "extractPrivate")))
        assertFalse(tool.descriptor.autoRunWhen.isSatisfiedBy(mapOf("action" to "createBundle")))
        assertFalse(tool.descriptor.autoRunWhen.isSatisfiedBy(mapOf("action" to "inspectBags")))
        assertTrue(tool.descriptor.autoRunWhen.isSatisfiedBy(mapOf("action" to "list")))
        for (key in listOf("password", "sourceKeyPassword", "sourceKeyPasswords", "destinationPassword", "destinationKeyPassword")) {
            assertTrue(tool.descriptor.options.filterIsInstance<UtilityOption.TextField>().single { it.key == key }.secret)
        }
    }

    @Test
    fun htmlEntityShowsEntitySetAndScopeOnlyWhenEncoding() {
        assertEquals(setOf("mode", "entitySet", "scope", "charset"), visible(htmlEntity))
        assertEquals(setOf("mode", "charset"), visible(htmlEntity, "mode" to "DECODE"))
    }

    @Test
    fun escapeShowsCsvAndUnicodeOptionsOnlyForTheirContext() {
        assertEquals(setOf("context", "direction"), visible(escape))
        val csv = setOf("context", "direction", "csvDelimiter", "csvQuote")
        assertEquals(csv, visible(escape, "context" to "CSV"))
        assertEquals(csv, visible(escape, "context" to "CSV", "direction" to "UNESCAPE"))
        assertEquals(setOf("context", "direction", "unicodeNonAsciiOnly"), visible(escape, "context" to "UNICODE"))
        assertEquals(setOf("context", "direction"), visible(escape, "context" to "UNICODE", "direction" to "UNESCAPE"))
    }

    @Test
    fun gzipShowsLevelWhenCompressingAndInputEncodingWhenDecompressing() {
        assertEquals(setOf("direction", "algorithm", "level"), visible(gzip))
        assertEquals(setOf("direction", "algorithm", "inputEncoding"), visible(gzip, "direction" to "DECOMPRESS"))
    }

    @Test
    fun jsonFormatterShowsLayoutOptionsOnlyForModesThatWriteJson() {
        assertEquals(setOf("mode", "indentWidth", "indentStyle", "sortKeys"), visible(jsonFormat))
        assertEquals(setOf("mode", "indentStyle", "sortKeys"), visible(jsonFormat, "indentStyle" to "TABS"))
        assertEquals(setOf("mode", "sortKeys"), visible(jsonFormat, "mode" to "MINIFY"))
        assertEquals(
            setOf("mode", "indentWidth", "indentStyle", "sortKeys", "jsonPath"),
            visible(jsonFormat, "mode" to "JSONPATH")
        )
        assertEquals(setOf("mode"), visible(jsonFormat, "mode" to "VALIDATE_SCHEMA"))
    }

    @Test
    fun jsonYamlShowsOptionsForTheOutputFormat() {
        assertEquals(setOf("direction", "multiDocument", "documentStartMarker"), visible(jsonYaml))
        assertEquals(setOf("direction", "jsonIndent", "multiDocument"), visible(jsonYaml, "direction" to "YAML_TO_JSON"))
        assertEquals(setOf("direction"), visible(jsonYaml, "direction" to "JSON_TO_TOML"))
        assertEquals(setOf("direction"), visible(jsonYaml, "direction" to "YAML_TO_TOML"))
        assertEquals(setOf("direction", "jsonIndent"), visible(jsonYaml, "direction" to "TOML_TO_JSON"))
        assertEquals(setOf("direction"), visible(jsonYaml, "direction" to "TOML_TO_YAML"))
        assertEquals(setOf("direction", "xmlMapping"), visible(jsonYaml, "direction" to "JSON_TO_XML"))
        assertEquals(setOf("direction", "xmlMapping", "jsonIndent"), visible(jsonYaml, "direction" to "XML_TO_JSON"))
    }

    @Test
    fun fileSplitterShowsPartSizeOnlyWhenSplitting() {
        val utility = FileSplitterTool()
        assertEquals(setOf("action", "partSize"), visible(utility))
        assertEquals(setOf("action"), visible(utility, "action" to "JOIN"))
    }

    @Test
    fun certificateTrustControlsAreLimitedToCertificateMode() {
        val utility = CertificateDecoderTool()
        assertEquals(setOf("documentType", "output", "checkExpiry", "verifyTrust"), visible(utility))
        assertEquals(setOf("documentType", "output", "checkExpiry", "verifyTrust", "trustSource", "trustAnchors"),
            visible(utility, "verifyTrust" to "true"))
        assertEquals(setOf("documentType", "output", "checkExpiry", "verifyTrust", "trustSource", "trustDirectory"),
            visible(utility, "verifyTrust" to "true", "trustSource" to "directory"))
        assertEquals(setOf("documentType", "output", "checkExpiry", "expiryDays", "verifyTrust"), visible(utility, "checkExpiry" to "true"))
        assertEquals(setOf("documentType", "output", "checkExpiry", "verifyTrust", "trustSource", "trustAnchors"),
            visible(utility, "documentType" to "server", "verifyTrust" to "true"))
        assertEquals(setOf("documentType"), visible(utility, "documentType" to "csr", "verifyTrust" to "true"))
    }

    @Test
    fun xmlFormatterShowsLayoutOptionsOnlyWhenFormatting() {
        assertEquals(setOf("mode", "indentStyle", "indentWidth", "attributePerLine"), visible(xmlFormat))
        assertEquals(
            setOf("mode", "indentStyle", "indentWidth", "attributePerLine", "attributeThreshold"),
            visible(xmlFormat, "attributePerLine" to "true")
        )
        assertEquals(
            setOf("mode", "indentStyle", "attributePerLine", "attributeThreshold"),
            visible(xmlFormat, "indentStyle" to "TABS", "attributePerLine" to "true")
        )
        assertEquals(setOf("mode"), visible(xmlFormat, "mode" to "MINIFY", "attributePerLine" to "true"))
    }

    @Test
    fun sqlFormatterShowsIndentWidthOnlyForSpaces() {
        assertEquals(setOf("dialect", "keywordCase", "indentStyle", "indentWidth"), visible(sqlFormat))
        assertEquals(setOf("dialect", "keywordCase", "indentStyle"), visible(sqlFormat, "indentStyle" to "TABS"))
    }

    @Test
    fun imageConvertShowsQualityForLossyTargetsAndSizeOptionsOnlyWhenResizing() {
        assertEquals(setOf("targetFormat", "resize"), visible(imageConvert))
        assertEquals(setOf("targetFormat", "resize"), visible(imageConvert, "lossless" to "true"))
        assertEquals(setOf("targetFormat", "quality", "resize"), visible(imageConvert, "targetFormat" to "JPG", "lossless" to "true"))
        assertEquals(setOf("targetFormat", "quality", "lossless", "resize"), visible(imageConvert, "targetFormat" to "WEBP"))
        assertEquals(setOf("targetFormat", "lossless", "resize"), visible(imageConvert, "targetFormat" to "WEBP", "lossless" to "true"))
        assertEquals(
            setOf("targetFormat", "resize", "width", "height", "keepAspectRatio"),
            visible(imageConvert, "targetFormat" to "GIF", "resize" to "true")
        )
    }

    @Test
    fun imageCompressShowsQualityUnlessTheLoadedImageIsNotJpeg() {
        val state = OptionFormState(imageCompress.descriptor.options)
        assertTrue(state.isVisible("quality"))
        state.setDerived(mapOf(OptionCondition.INPUT_FORMAT to "JPG"))
        assertTrue(state.isVisible("quality"))
        listOf("PNG", "GIF", "BMP", "TIFF", "WEBP").forEach { format ->
            state.setDerived(mapOf(OptionCondition.INPUT_FORMAT to format))
            assertEquals(setOf("stripMetadata", "keepOriginal"), state.visibleKeys(), format)
        }
    }

    @Test
    fun timestampKeepsUnitAndZoneVisibleBecauseEveryDirectionUsesThem() {
        TimestampTool.DIRECTIONS.forEach { direction ->
            assertEquals(setOf("direction", "unit", "zone", "additionalZones"), visible(timestamp, "direction" to direction), direction)
        }
    }

    @Test
    fun uuidShowsNamespaceAndNameOnlyForNameBasedVersions() {
        val always = setOf("version", "count", "uppercase", "hyphens", "urn")
        assertEquals(always, visible(uuid))
        assertEquals(always, visible(uuid, "version" to "7", "namespace" to "custom"))
        assertEquals(always + setOf("namespace", "name"), visible(uuid, "version" to "3"))
        assertEquals(always + setOf("namespace", "namespaceUuid", "name"), visible(uuid, "version" to "5", "namespace" to "custom"))
    }

    @Test
    fun passwordShowsTheOptionsOfTheSelectedMode() {
        val characters = setOf("mode", "length", "lowercase", "uppercase", "digits", "symbols", "symbolSet", "excludeAmbiguous", "count")
        assertEquals(characters, visible(password))
        assertEquals(characters, visible(password, "mode" to "PRONOUNCEABLE"))
        assertEquals(characters - "symbolSet", visible(password, "symbols" to "false"))
        val passphrase = setOf("mode", "wordCount", "separator", "capitalize", "includeNumber", "count")
        assertEquals(passphrase, visible(password, "mode" to "PASSPHRASE", "excludeAmbiguous" to "true"))
        assertEquals(passphrase + "excludeAmbiguous", visible(password, "mode" to "PASSPHRASE", "includeNumber" to "true"))
    }

    @Test
    fun loremShowsSentenceBoundsForParagraphsAndWordBoundsForSentences() {
        val always = setOf("unit", "count", "startWithLorem", "form")
        val words = setOf("minWords", "maxWords")
        assertEquals(always + words + setOf("minSentences", "maxSentences"), visible(lorem))
        assertEquals(always + words, visible(lorem, "unit" to "SENTENCES", "form" to "HTML_PARAGRAPHS"))
        assertEquals(always, visible(lorem, "unit" to "WORDS"))
    }

    @Test
    fun loremIgnoresInvertedBoundsThatTheUnitDoesNotUse() {
        val inverted = mapOf("unit" to "WORDS", "minWords" to "9", "maxWords" to "3", "minSentences" to "9", "maxSentences" to "3")
        assertEquals(emptyList(), lorem.validate(request(inverted)))
        assertTrue(lorem.run(request(inverted)).output.isNotEmpty())
    }

    @Test
    fun cronShowsBuilderFieldsOnlyWhenBuildingAndQuartzFieldsUnlessUnix() {
        val always = setOf("mode", "format", "count", "zone")
        val unix = setOf("minute", "hour", "dayOfMonth", "month", "dayOfWeek")
        CronTool.FORMATS.forEach { format -> assertEquals(always, visible(cron, "format" to format), format) }
        assertEquals(always + unix + setOf("second", "year"), visible(cron, "mode" to "BUILD"))
        assertEquals(always + unix + setOf("second", "year"), visible(cron, "mode" to "BUILD", "format" to "QUARTZ"))
        assertEquals(always + unix, visible(cron, "mode" to "BUILD", "format" to "UNIX"))
    }

    @Test
    fun cronIgnoresQuartzOnlyFieldsWhenBuildingUnixExpressions() {
        val options = mapOf("mode" to "BUILD", "format" to "UNIX", "second" to "1 2", "minute" to "5")
        assertEquals(emptyList(), cron.validate(request(options)))
        assertTrue(String(cron.run(request(options)).output, Charsets.UTF_8).contains("5 * * * *"))
    }

    @Test
    fun regexShowsReplacementOnlyWhenReplacingAndPatternOnlyWithoutALibraryPattern() {
        val flags = setOf("global", "caseInsensitive", "multiline", "dotAll", "comments", "unicodeCase", "unicodeCharacterClass", "literal", "explain")
        assertEquals(setOf("pattern", "library", "mode") + flags, visible(regex))
        assertEquals(setOf("pattern", "library", "mode", "replacement") + flags, visible(regex, "mode" to "REPLACE"))
        assertEquals(setOf("library", "mode") + flags, visible(regex, "library" to "EMAIL"))
    }

    @Test
    fun hashGeneratorShowsOutputLengthForXofSelectionsAndKeyOptionsForHmac() {
        val hash = hashGenerator()
        val xof = hash.extendableAlgorithmIds.first()
        assertEquals(setOf("algorithms", "hmac", "representation"), visible(hash))
        assertEquals(setOf("algorithms", "outputLength", "hmac", "representation"), visible(hash, "algorithms" to "SHA-256,$xof"))
        assertEquals(
            setOf("algorithms", "hmac", "key", "keyEncoding", "representation"),
            visible(hash, "algorithms" to "SHA-256,$xof", "hmac" to "true")
        )
    }

    @Test
    fun hashGeneratorLoadsAndRunsStoredCommaSeparatedAlgorithms() {
        val hash = hashGenerator()
        val algorithms = hash.descriptor.options.single { it.key == HashGeneratorTool.ALGORITHMS }
        assertTrue(assertIs<UtilityOption.MultiChoice>(algorithms).rawLabels)
        listOf("SHA-256,md5", "SHA-256, md5").forEach { stored ->
            val state = OptionFormState(hash.descriptor.options, mapOf(HashGeneratorTool.ALGORITHMS to stored))
            assertNull(state.findingFor(HashGeneratorTool.ALGORITHMS), stored)
            assertEquals(setOf("MD5", "SHA-256"), state.value(HashGeneratorTool.ALGORITHMS)?.split(",")?.toSet(), stored)
            val output = String(hash.run(request(state.requestValues, "abc")).output, Charsets.UTF_8)
            assertTrue(MD5_ABC in output && SHA256_ABC in output, output)
        }
        val unknown = OptionFormState(hash.descriptor.options, mapOf(HashGeneratorTool.ALGORITHMS to "SHA-256,nope"))
        assertNotNull(unknown.findingFor(HashGeneratorTool.ALGORITHMS))
    }

    @Test
    fun hashGeneratorUsesACheckListAndAMaskedKeyAndZonesUseAFilterComboBox() {
        val hash = hashGenerator()
        val form = OptionFormBuilder.build(OptionFormState(hash.descriptor.options), HashGeneratorTool.ID)
        assertIs<CheckListField>(form.componentFor(HashGeneratorTool.ALGORITHMS))
        assertIs<JPasswordField>(form.componentFor(HashGeneratorTool.KEY))
        assertTrue(hash.descriptor.options.filterIsInstance<UtilityOption.TextField>().single { it.key == HashGeneratorTool.KEY }.secret)
        listOf(timestamp, cron).forEach { utility ->
            val zone = utility.descriptor.options.filterIsInstance<UtilityOption.Choice>().single { it.key == "zone" }
            assertTrue(zone.values.size > OptionFormBuilder.FILTER_THRESHOLD)
            assertTrue(zone.rawLabels)
            val zoneForm = OptionFormBuilder.build(OptionFormState(utility.descriptor.options), utility.descriptor.id)
            assertIs<FilterComboBox>(zoneForm.componentFor("zone"))
            assertEquals("America/New_York", OptionLabels.choice(utility.descriptor.id, zone, "America/New_York", Locale.ROOT))
        }
    }

    @Test
    fun multiChoiceRawLabelsKeepTheValueAsIs() {
        val raw = UtilityOption.MultiChoice("algorithms", "Algorithms", listOf("TIGER"), emptyList(), rawLabels = true)
        val humanized = raw.copy(rawLabels = false)
        assertEquals("TIGER", OptionLabels.choice(null, raw, "TIGER", Locale.ROOT))
        assertEquals("Tiger", OptionLabels.choice(null, humanized, "TIGER", Locale.ROOT))
    }

    @Test
    fun jwtShowsKeyOptionsForVerifyAndBuildAndBuildOptionsOnlyWhenBuilding() {
        val jwt = jwt()
        assertEquals(setOf("mode"), visible(jwt))
        assertEquals(setOf("mode"), visible(jwt, "algorithm" to "RS256", "expectedAlgorithm" to "ES256"))
        val verify = setOf("mode", "expectedAlgorithm", "key", "keyFormat", "keyPassword")
        assertEquals(verify, visible(jwt, "mode" to "VERIFY"))
        assertEquals(verify, visible(jwt, "mode" to "VERIFY", "expectedAlgorithm" to "ES256", "algorithm" to "HS256"))
        listOf("HS256", "HS384", "HS512").forEach { secret ->
            assertEquals(verify - "keyPassword", visible(jwt, "mode" to "VERIFY", "expectedAlgorithm" to secret, "algorithm" to "RS256"))
        }
        val build = setOf("mode", "algorithm", "key", "keyFormat", "kid", "typ", "issuedAtNow", "expiresIn", "notBeforeOffset", "generateJti")
        assertEquals(build, visible(jwt, "mode" to "BUILD"))
        assertEquals(build, visible(jwt, "mode" to "BUILD", "algorithm" to "HS512", "expectedAlgorithm" to "RS256"))
        listOf("RS256", "PS384", "ES512", "EdDSA").forEach { algorithm ->
            assertEquals(build + "keyPassword", visible(jwt, "mode" to "BUILD", "algorithm" to algorithm, "expectedAlgorithm" to "HS256"))
        }
    }

    @Test
    fun jwtKeyIsAMaskedKeyBlockWithReadableFormatAndAlgorithmLabels() {
        val jwt = jwt()
        val options = jwt.descriptor.options.associateBy { it.key }
        val key = assertIs<UtilityOption.TextField>(options.getValue("key"))
        assertTrue(key.secret)
        assertEquals(6, key.rows)
        assertEquals(FileLoad.KEY, key.fileLoad)
        assertTrue(assertIs<UtilityOption.TextField>(options.getValue("keyPassword")).secret)
        val keyFormat = assertIs<UtilityOption.Choice>(options.getValue("keyFormat"))
        assertEquals(listOf("AUTO", "RAW", "HEX", "BASE64", "BASE64URL"), keyFormat.values)
        assertEquals("AUTO", keyFormat.default)
        assertEquals("Auto-detect", label(jwt, "keyFormat", "AUTO"))
        assertEquals("Text (UTF-8)", label(jwt, "keyFormat", "RAW"))
        assertEquals("Base64 URL-safe", label(jwt, "keyFormat", "BASE64URL"))
        assertEquals("From token header", label(jwt, "expectedAlgorithm", "HEADER"))
        assertEquals("HS256", label(jwt, "expectedAlgorithm", "HS256"))
        assertEquals("EdDSA", label(jwt, "algorithm", "EdDSA"))
        val expiresIn = assertIs<UtilityOption.IntRange>(options.getValue("expiresIn"))
        assertEquals(listOf(0, 31_536_000, 3_600), listOf(expiresIn.min, expiresIn.max, expiresIn.default))
        val notBefore = assertIs<UtilityOption.IntRange>(options.getValue("notBeforeOffset"))
        assertEquals(listOf(-86_400, 86_400, 0), listOf(notBefore.min, notBefore.max, notBefore.default))
        assertTrue(assertIs<UtilityOption.Toggle>(options.getValue("issuedAtNow")).default)
        assertFalse(assertIs<UtilityOption.Toggle>(options.getValue("generateJti")).default)
    }

    @Test
    fun jwtKeepsStoredRawKeyFormatsAndDefaultsNewTabsToAuto() {
        val jwt = jwt()
        val stored = OptionValidator.resolve(jwt.descriptor.id, jwt.descriptor.options, mapOf("mode" to "VERIFY", "keyFormat" to "RAW"), null)
        assertEquals("RAW", stored.options["keyFormat"])
        assertNull(OptionFormState(jwt.descriptor.options, stored.options).findingFor("keyFormat"))
        assertEquals("AUTO", OptionValidator.defaults(jwt.descriptor.options)["keyFormat"])
    }

    @Test
    fun magicDecoderShowsMaxLayersOnlyWhenPeeling() {
        assertEquals(setOf("candidate", "peel"), visible(magicDecoder))
        assertEquals(setOf("candidate", "peel", "maxLayers"), visible(magicDecoder, "peel" to "true"))
    }

    @Test
    fun hiddenInvalidValuesDoNotBlockRun() {
        val state = OptionFormState(base64.descriptor.options, mapOf("mode" to "DECODE", "wrapLines" to "true", "wrapWidth" to "0"))
        assertNotNull(state.findingFor("wrapWidth"))
        assertFalse(state.runBlocked)
        assertTrue(state.update("mode", "ENCODE"))
        assertTrue(state.runBlocked)
    }

    @Test
    fun checksumShowsEveryOptionInEveryState() {
        val keys = checksum.descriptor.options.mapTo(LinkedHashSet()) { it.key }
        assertTrue(checksum.descriptor.options.all { it.visibleWhen == null })
        assertTrue("expected" in keys)
        assertEquals(keys, visible(checksum))
        val allOff = checksum.descriptor.options.filterIsInstance<UtilityOption.Toggle>().map { it.key to "false" }
        assertEquals(keys, visible(checksum, *allOff.toTypedArray(), "representation" to "BASE64", "expected" to "abc"))
    }

    @Test
    fun schemaValidatorsHaveNoConditionalOptions() {
        assertEquals(listOf("mode"), xmlValidator.descriptor.options.map { it.key })
        XmlValidatorTool.MODES.forEach { mode -> assertEquals(setOf("mode"), visible(xmlValidator, "mode" to mode), mode) }
        assertEquals(emptyList(), yamlValidator.descriptor.options)
        assertEquals(emptySet(), visible(yamlValidator))
    }

    @Test
    fun legacySchemaAndWordlistOptionsMoveIntoTheEmptySecondEditor() {
        val legacy = listOf(
            JsonFormatterTool() to "schema",
            YamlValidatorTool() to "schema",
            XmlValidatorTool() to "schema",
            JwtInspectorTool() to "wordlist"
        )
        legacy.forEach { (utility, key) ->
            val descriptor = utility.descriptor
            val stored = mapOf(key to "stored value")
            assertTrue(descriptor.options.none { it.key == key }, descriptor.id)
            listOf(null, "", " \n").forEach { secondary ->
                val moved = OptionValidator.resolve(descriptor.id, descriptor.options, stored, secondary)
                assertEquals("stored value", moved.secondaryText, descriptor.id)
                assertEquals(OptionValidator.defaults(descriptor.options), moved.options, descriptor.id)
                assertEquals(emptyMap(), moved.discarded, descriptor.id)
            }
            val kept = OptionValidator.resolve(descriptor.id, descriptor.options, stored, "typed")
            assertEquals("typed", kept.secondaryText, descriptor.id)
            assertFalse(key in kept.options, descriptor.id)
            assertEquals(stored, kept.discarded, descriptor.id)
        }
    }

    @Test
    fun everyVisibilityConditionReferencesOptionsOfItsOwnUtility() {
        val utilities = catalog()
        assertTrue(utilities.any { it.descriptor.id.startsWith(CryptoUtilityCatalog.ID_PREFIX) })
        assertTrue(allUtilities.all { tool -> utilities.any { it.descriptor.id == tool.descriptor.id } })
        val problems = utilities.flatMap { utility ->
            val options = utility.descriptor.options.associateBy { it.key }
            utility.descriptor.options.flatMap { option ->
                option.visibleWhen?.let { conditionProblems(it, options) }.orEmpty()
                    .map { "${utility.descriptor.id}.${option.key}: $it" }
            }
        }
        assertEquals(emptyList(), problems)
    }

    @Test
    fun acronymsAndDirectionsHaveReadableLabels() {
        assertEquals("JSON to YAML", label(jsonYaml, "direction", "JSON_TO_YAML"))
        assertEquals("YAML to JSON", label(jsonYaml, "direction", "YAML_TO_JSON"))
        assertEquals("CRLF (Windows)", label(base64, "lineSeparator", "CRLF"))
        assertEquals("URL-safe", label(base64, "variant", "URL_SAFE"))
        assertEquals("MIME", label(base64, "variant", "MIME"))
        assertEquals("JSONPath query", label(jsonFormat, "mode", "JSONPATH"))
        assertEquals("Base64", label(gzip, "inputEncoding", "BASE64"))
        assertEquals("CSV field", label(escape, "context", "CSV"))
        assertEquals("PostgreSQL", label(sqlFormat, "dialect", "POSTGRESQL"))
        assertEquals("Full URL", label(url, "scope", "full-url"))
        assertEquals("Encode", label(base64, "mode", "ENCODE"))
        assertEquals("WebP", label(imageConvert, "targetFormat", "WEBP"))
        assertEquals("Timestamp to date and time", label(timestamp, "direction", "timestampToDateTime"))
        assertEquals("3 (name-based, MD5)", label(uuid, "version", "3"))
        assertEquals("X.500", label(uuid, "namespace", "x500"))
        assertEquals("Random characters", label(password, "mode", "CHARACTERS"))
        assertEquals("HTML ordered list", label(lorem, "form", "HTML_ORDERED_LIST"))
        assertEquals("Quartz (6 or 7 fields)", label(cron, "format", "QUARTZ"))
        assertEquals("IPv4 address", label(regex, "library", "IPV4"))
        assertEquals("UTF-8 text", label(hashGenerator(), "keyEncoding", "UTF8"))
        assertEquals("SHA-256", label(hashGenerator(), "algorithms", "SHA-256"))
        assertEquals("URL percent-encoding", label(magicDecoder, "candidate", "URL_PERCENT"))
    }

    @Test
    fun everyLibraryPatternAndDecodingSchemeHasALabel() {
        RegexTool.LIBRARY_CHOICES.forEach { value ->
            assertTrue(Messages.contains(Locale.ROOT, OptionLabels.valueKey(RegexTool.ID, RegexTool.OPTION_LIBRARY, value)), value)
        }
        MagicDecoderTool.CANDIDATE_VALUES.forEach { value ->
            assertTrue(Messages.contains(Locale.ROOT, OptionLabels.valueKey(MagicDecoderTool.ID, MagicDecoderTool.CANDIDATE, value)), value)
        }
    }

    @Test
    fun everyOptionHasHelpText() {
        allUtilities.forEach { utility ->
            val id = utility.descriptor.id
            utility.descriptor.options
                .forEach { option -> assertNotNull(OptionLabels.help(id, option, Locale.ROOT), "$id.${option.key}") }
        }
    }

    private fun visible(utility: Utility, vararg values: Pair<String, String>): Set<String> {
        val state = OptionFormState(utility.descriptor.options, mapOf(*values))
        val keys = state.visibleKeys()
        utility.descriptor.options.forEach { assertEquals(it.key in keys, state.isVisible(it.key), it.key) }
        return keys
    }

    private fun conditionProblems(condition: OptionCondition, options: Map<String, UtilityOption>): List<String> =
        when (condition) {
            is OptionCondition.All -> condition.conditions.flatMap { conditionProblems(it, options) }
            is OptionCondition.Any -> condition.conditions.flatMap { conditionProblems(it, options) }
            is OptionCondition.Not -> conditionProblems(condition.condition, options)
            is OptionCondition.IsTrue ->
                listOfNotNull("${condition.key} is not a toggle".takeUnless { options[condition.key] is UtilityOption.Toggle })
            is OptionCondition.Equals -> referenceProblems(condition.key, condition.values, options, ignoreCase = false)
            is OptionCondition.Contains -> referenceProblems(condition.key, condition.values, options, ignoreCase = true)
        }

    private fun referenceProblems(
        key: String,
        values: Set<String>,
        options: Map<String, UtilityOption>,
        ignoreCase: Boolean
    ): List<String> {
        if (key == OptionCondition.INPUT_FORMAT) return emptyList()
        val option = options[key] ?: return listOf("unknown option $key")
        val allowed = when (option) {
            is UtilityOption.Choice -> option.values
            is UtilityOption.MultiChoice -> option.values
            is UtilityOption.Toggle -> listOf(OptionValidator.TRUE_VALUE, OptionValidator.FALSE_VALUE)
            else -> return emptyList()
        }
        return values.filter { value -> allowed.none { it.equals(value, ignoreCase) } }.map { "$key has no value $it" }
    }

    private fun label(utility: Utility, key: String, value: String): String {
        val option = utility.descriptor.options.single { it.key == key }
        return OptionLabels.choice(utility.descriptor.id, option, value, Locale.ROOT)
    }

    private fun request(options: Map<String, String>, input: String = ""): UtilityRequest =
        UtilityRequest(input.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    companion object {
        private const val MD5_ABC = "900150983cd24fb0d6963f7d28e17f72"
        private const val SHA256_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        private val registry: OperationRegistry by lazy { OperationRegistry.createDefault() }
        private var engine: ExecutionEngine? = null
        private var hash: HashGeneratorTool? = null
        private var jwtTool: JwtTool? = null
        private var registered: List<Utility>? = null

        @Synchronized
        private fun sharedEngine(): ExecutionEngine = engine ?: ExecutionEngine(registry, 2).also { engine = it }

        @Synchronized
        private fun jwt(): JwtTool = jwtTool ?: JwtTool(registry, sharedEngine()).also { jwtTool = it }

        @Synchronized
        private fun hashGenerator(): HashGeneratorTool = hash ?: HashGeneratorTool(registry, sharedEngine()).also { hash = it }

        @Synchronized
        private fun catalog(): List<Utility> =
            registered ?: UtilityCatalogAssembly(registry, sharedEngine()).assemble().all().also { registered = it }

        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }

        @JvmStatic
        @AfterAll
        fun closeEngine() {
            engine?.close()
            engine = null
            hash = null
            jwtTool = null
            registered = null
        }
    }
}
