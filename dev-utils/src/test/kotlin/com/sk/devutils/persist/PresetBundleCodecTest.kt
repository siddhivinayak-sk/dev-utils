package com.sk.devutils.persist

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PresetBundleCodecTest {

    private val now: Instant = Instant.parse("2026-11-27T21:30:00Z")
    private val codec = PresetBundleCodec(appVersion = "1.2.3", clock = Clock.fixed(now, ZoneOffset.UTC))
    private val passphrase = "correct horse".toCharArray()

    @Test
    fun encodesHeaderAndPresetFieldsInTheDocumentedShape() {
        val text = codec.encode(listOf(jwtPreset()), listOf(recipe()), SecretsExport.Encrypted(passphrase))
        assertTrue(text.startsWith("format: dev-utils-presets\nformatVersion: 1\n"), text)
        assertTrue(text.contains("appVersion: \"1.2.3\""), text)
        assertTrue(text.contains("exportedAt: \"2026-11-27T21:30:00Z\""), text)
        assertTrue(text.contains("mode: ENCRYPTED"), text)
        assertTrue(text.contains("kdf: argon2id"), text)
        assertTrue(text.contains("issuedAtNow: \"true\""), text)
        assertTrue(text.contains("expiresIn: \"3600\""), text)
        assertTrue(text.contains("input: |"), text)
        assertFalse(text.contains("s3cr3t-signing-key"), text)
    }

    @Test
    fun encryptedBundleRoundTripsPresetsSecretsAndRecipes() {
        val preset = jwtPreset()
        val text = codec.encode(listOf(preset, plainPreset()), listOf(recipe()), SecretsExport.Encrypted(passphrase))
        val bundle = ready(codec.decode(text, passphrase))
        assertEquals(1, bundle.formatVersion)
        assertEquals("1.2.3", bundle.appVersion)
        assertEquals(now, bundle.exportedAt)
        assertEquals(BundleSecretsMode.ENCRYPTED, bundle.secretsMode)
        assertFalse(bundle.secretsSkipped)
        assertEquals(listOf(expected(preset), expected(plainPreset())), bundle.decodedPresets)
        assertEquals(listOf(BundleRecipe(recipe().name, recipe().steps)), bundle.decodedRecipes)
        assertEquals(0, bundle.excludedSecretCount)
    }

    @Test
    fun bundleWithoutSecretsMarksEachSecretExcluded() {
        val text = codec.encode(listOf(jwtPreset()), emptyList(), SecretsExport.None)
        assertTrue(text.contains("mode: NONE"), text)
        assertTrue(text.contains("excluded: true"), text)
        assertFalse(text.contains("salt"), text)
        assertFalse(text.contains("s3cr3t-signing-key"), text)
        val bundle = ready(codec.decode(text))
        val preset = bundle.decodedPresets.single()
        assertEquals(emptyMap(), preset.secrets)
        assertEquals(setOf("key", "\$input"), preset.excludedSecretRoles)
        assertEquals(2, bundle.excludedSecretCount)
        assertEquals(BundleSecretsMode.NONE, bundle.secretsMode)
    }

    @Test
    fun encryptedBundleWithoutPassphraseAsksForIt() {
        val text = codec.encode(listOf(jwtPreset()), emptyList(), SecretsExport.Encrypted(passphrase))
        assertEquals(BundleOutcome.PassphraseRequired(2), codec.decode(text))
    }

    @Test
    fun wrongPassphraseFailsTheWholeDecode() {
        val text = codec.encode(listOf(jwtPreset()), emptyList(), SecretsExport.Encrypted(passphrase))
        assertEquals(BundleOutcome.WrongPassphrase, codec.decode(text, "wrong passphrase".toCharArray()))
    }

    @Test
    fun skippingSecretsReportsEverySealedSecretAsNotImported() {
        val text = codec.encode(listOf(jwtPreset()), emptyList(), SecretsExport.Encrypted(passphrase))
        val bundle = ready(codec.decode(text, SecretsChoice.Skip))
        assertTrue(bundle.secretsSkipped)
        val preset = bundle.decodedPresets.single()
        assertEquals(emptyMap(), preset.secrets)
        assertEquals(setOf("key", "\$input"), preset.excludedSecretRoles)
        assertEquals(jwtPreset().options, preset.options)
    }

    @Test
    fun shortPassphraseIsRejectedOnExport() {
        assertFailsWith<IllegalArgumentException> {
            codec.encode(listOf(jwtPreset()), emptyList(), SecretsExport.Encrypted("short".toCharArray()))
        }
    }

    @Test
    fun awkwardTextValuesSurviveExactly() {
        val values = listOf("", " lead", "trail ", "a\r\nb", "line\n", "two\n\n", "\ttab", "null", "~", "yes", "N",
            "0x1F", "1e5", "1.50", "-", "a: b", "#hash", "\u00e9\u4e2d\ud83d\ude00", "  indented\nnext", "[x]")
        val presets = values.mapIndexed { index, value ->
            plainPreset().copy(
                key = "k$index",
                options = linkedMapOf("v" to value, "\$odd key" to value),
                inputText = value,
                secondaryText = value,
                description = value
            )
        }
        val bundle = ready(codec.decode(codec.encode(presets, emptyList(), SecretsExport.None)))
        assertEquals(presets.map(::expected), bundle.decodedPresets)
    }

    @Test
    fun invalidYamlReportsLineAndColumn() {
        val outcome = codec.decode("format: dev-utils-presets\nformatVersion: 1\npresets: [\n  { utility: a\n")
        val malformed = assertIs<BundleOutcome.Malformed>(outcome)
        assertNotNull(malformed.line)
        assertNotNull(malformed.column)
        assertTrue(malformed.reason.isNotBlank())
    }

    @Test
    fun duplicateKeysAreMalformed() {
        val outcome = codec.decode("format: dev-utils-presets\nformatVersion: 1\nformatVersion: 1\n")
        val malformed = assertIs<BundleOutcome.Malformed>(outcome)
        assertEquals(3, malformed.line)
    }

    @Test
    fun otherFormatNameIsWrongFormat() {
        assertEquals(BundleOutcome.WrongFormat("other"), codec.decode("format: other\nformatVersion: 1\n"))
        assertEquals(BundleOutcome.WrongFormat(null), codec.decode("formatVersion: 1\n"))
        assertEquals(BundleOutcome.WrongFormat(null), codec.decode("- a\n- b\n"))
        assertEquals(BundleOutcome.WrongFormat(null), codec.decode(""))
    }

    @Test
    fun newerFormatVersionIsUnsupported() {
        assertEquals(
            BundleOutcome.UnsupportedVersion(2, 1),
            codec.decode("format: dev-utils-presets\nformatVersion: 2\npresets: []\n")
        )
    }

    @Test
    fun structuralProblemInOneEntryMarksOnlyThatEntryInvalid() {
        val text = """
            format: dev-utils-presets
            formatVersion: 1
            presets:
              - utility: base64
                key: good
                options: { mode: ENCODE }
              - utility: base64
                autoRun: maybe
              - just text
            recipes:
              - name: broken
                steps: nope
        """.trimIndent()
        val bundle = ready(codec.decode(text))
        assertEquals(3, bundle.presets.size)
        assertIs<BundlePresetEntry.Decoded>(bundle.presets[0])
        val second = assertIs<BundlePresetEntry.Invalid>(bundle.presets[1])
        assertEquals("base64", second.utilityId)
        assertEquals(BundleLocation(7, 5), second.location)
        assertIs<BundlePresetEntry.Invalid>(bundle.presets[2])
        val recipe = assertIs<BundleRecipeEntry.Invalid>(bundle.recipes.single())
        assertEquals("broken", recipe.name)
    }

    @Test
    fun presetsThatAreNotAListAreMalformedWithLocation() {
        val outcome = codec.decode("format: dev-utils-presets\nformatVersion: 1\npresets: 5\n")
        assertEquals(BundleOutcome.Malformed(3, 10, "presets must be a list"), outcome)
    }

    @Test
    fun oversizedInputIsRejectedBeforeParsing() {
        val outcome = codec.decode(" ".repeat(PresetBundleCodec.MAX_BUNDLE_CHARS + 1))
        assertIs<BundleOutcome.Malformed>(outcome)
    }

    @Test
    fun defaultFileNameUsesTheExportDate() {
        assertEquals(
            "dev-utils-presets-20261127.yaml",
            PresetBundleCodec.defaultFileName(LocalDate.of(2026, 11, 27))
        )
    }

    @Test
    fun headerCarriesFormatVersionApplicationVersionAndExportTime() {
        val text = codec.encode(emptyList(), emptyList(), SecretsExport.None)
        val lines = text.lines()
        assertEquals("format: dev-utils-presets", lines[0])
        assertEquals("formatVersion: 1", lines[1])
        assertTrue(lines.contains("appVersion: \"1.2.3\""), text)
        assertTrue(lines.contains("exportedAt: \"2026-11-27T21:30:00Z\""), text)
        val later = Instant.parse("2027-01-02T03:04:05.987Z")
        val bundle = ready(codec.decode(codec.encode(emptyList(), emptyList(), SecretsExport.None, later)))
        assertEquals(Instant.parse("2027-01-02T03:04:05Z"), bundle.exportedAt)
        assertEquals(emptyList(), bundle.presets)
        assertEquals(emptyList(), bundle.recipes)
    }

    @Test
    fun defaultFileNamePadsMonthAndDay() {
        assertEquals("dev-utils-presets-20260105.yaml", PresetBundleCodec.defaultFileName(LocalDate.of(2026, 1, 5)))
    }

    @Test
    fun everySecretGetsItsOwnNonceUnderOneSalt() {
        val presets = (1..4).map { index ->
            plainPreset().copy(
                key = "p$index",
                secrets = (1..3).associate { "role$it" to "same-secret-value" }
            )
        }
        val first = codec.encode(presets, emptyList(), SecretsExport.Encrypted(passphrase))
        val second = codec.encode(presets, emptyList(), SecretsExport.Encrypted(passphrase))
        val nonces = Regex("nonce: (\\S+)").findAll(first).map { it.groupValues[1] }.toList()
        val values = Regex("value: (\\S+)").findAll(first).map { it.groupValues[1] }.toList()
        assertEquals(12, nonces.size)
        assertEquals(12, nonces.toSet().size)
        assertEquals(12, values.toSet().size)
        val salts = Regex("salt: (\\S+)").findAll(first).map { it.groupValues[1].trim('"') }.toList()
        assertEquals(1, salts.size)
        assertEquals(16, java.util.Base64.getDecoder().decode(salts.single()).size)
        val otherSalt = Regex("salt: (\\S+)").find(second)!!.groupValues[1].trim('"')
        assertTrue(otherSalt != salts.single())
        val bundle = ready(codec.decode(first, passphrase))
        assertEquals(presets.map(::expected), bundle.decodedPresets)
    }

    @Test
    fun bundleWithoutSecretsListsOneMarkerPerSecretAndNoCipherText() {
        val presets = listOf(jwtPreset(), plainPreset().copy(key = "other", secrets = mapOf("a" to "x", "b" to "y", "c" to "z")))
        val text = codec.encode(presets, emptyList(), SecretsExport.None)
        assertEquals(5, Regex("excluded: true").findAll(text).count())
        assertFalse(text.contains("nonce"), text)
        assertFalse(text.contains("kdf"), text)
        val bundle = ready(codec.decode(text))
        assertEquals(5, bundle.excludedSecretCount)
        assertEquals(listOf(setOf("key", "\$input"), setOf("a", "b", "c")), bundle.decodedPresets.map { it.excludedSecretRoles })
        assertFalse(bundle.secretsSkipped)
        assertEquals(BundleOutcome.Ready(bundle), codec.decode(text, passphrase))
    }

    @Test
    fun passphraseOfEightCharactersIsAcceptedAndSevenIsRejected() {
        val preset = listOf(jwtPreset())
        assertFailsWith<IllegalArgumentException> {
            codec.encode(preset, emptyList(), SecretsExport.Encrypted("1234567".toCharArray()))
        }
        assertFailsWith<IllegalArgumentException> {
            codec.encode(preset, emptyList(), SecretsExport.Encrypted(CharArray(0)))
        }
        val text = codec.encode(preset, emptyList(), SecretsExport.Encrypted("12345678".toCharArray()))
        assertEquals(listOf(expected(jwtPreset())), ready(codec.decode(text, "12345678".toCharArray())).decodedPresets)
    }

    @Test
    fun wrongPassphraseYieldsNothingAndTheRightOneThenSucceeds() {
        val presets = listOf(jwtPreset(), jwtPreset().copy(key = "second"))
        val text = codec.encode(presets, emptyList(), SecretsExport.Encrypted(passphrase))
        assertEquals(BundleOutcome.PassphraseRequired(4), codec.decode(text))
        assertEquals(BundleOutcome.WrongPassphrase, codec.decode(text, "correct horsE".toCharArray()))
        assertEquals(BundleOutcome.WrongPassphrase, codec.decode(text, SecretsChoice.Open("another phrase".toCharArray())))
        val bundle = ready(codec.decode(text, passphrase))
        assertEquals(presets.map(::expected), bundle.decodedPresets)
    }

    @Test
    fun encryptedBundleWithoutSealedSecretsNeedsNoPassphrase() {
        val text = codec.encode(listOf(plainPreset()), emptyList(), SecretsExport.Encrypted(passphrase))
        val bundle = ready(codec.decode(text))
        assertEquals(BundleSecretsMode.ENCRYPTED, bundle.secretsMode)
        assertEquals(listOf(expected(plainPreset())), bundle.decodedPresets)
        assertFalse(bundle.secretsSkipped)
    }

    @Test
    fun skippingKeepsEverythingButTheSecrets() {
        val presets = listOf(jwtPreset(), plainPreset())
        val text = codec.encode(presets, listOf(recipe()), SecretsExport.Encrypted(passphrase))
        val bundle = ready(codec.decode(text, SecretsChoice.Skip))
        assertTrue(bundle.secretsSkipped)
        assertEquals(2, bundle.excludedSecretCount)
        assertEquals(presets.map { expected(it).copy(secrets = emptyMap(), excludedSecretRoles = it.secrets.keys) }, bundle.decodedPresets)
        assertEquals(1, bundle.decodedRecipes.size)
    }

    @Test
    fun tamperedCipherTextFailsAsWrongPassphrase() {
        val text = codec.encode(listOf(jwtPreset()), emptyList(), SecretsExport.Encrypted(passphrase))
        val value = Regex("value: (\\S+)").find(text)!!.groupValues[1].trim('"')
        val bytes = java.util.Base64.getDecoder().decode(value)
        bytes[0] = (bytes[0].toInt() xor 1).toByte()
        val tampered = text.replace(value, java.util.Base64.getEncoder().encodeToString(bytes))
        assertEquals(BundleOutcome.WrongPassphrase, codec.decode(tampered, passphrase))
    }

    @Test
    fun yamlSyntaxErrorsReportALineAndColumn() {
        val head = "format: dev-utils-presets\nformatVersion: 1\n"
        val broken = mapOf(
            "tab indentation" to head + "presets:\n\t- utility: a\n",
            "bad indentation" to head + "presets:\n  - utility: a\n   key: b\n",
            "unclosed quote" to head + "appVersion: \"1.0\npresets: []\n",
            "unclosed flow" to head + "presets: [ { utility: a\n",
            "duplicate keys" to head + "formatVersion: 1\n",
            "second document" to head + "---\nformat: dev-utils-presets\nformatVersion: 1\n",
            "stray colon" to head + "presets: a: b\n"
        )
        for ((name, text) in broken) {
            val malformed = assertIs<BundleOutcome.Malformed>(codec.decode(text), name)
            assertNotNull(malformed.line, name)
            assertNotNull(malformed.column, name)
            assertTrue(malformed.line >= 1 && malformed.column >= 1, name)
            assertTrue(malformed.reason.isNotBlank(), name)
        }
        assertEquals(3, assertIs<BundleOutcome.Malformed>(codec.decode(broken.getValue("duplicate keys"))).line)
        assertEquals(
            BundleOutcome.Malformed(4, 1, "The file holds more than one YAML document"),
            codec.decode(broken.getValue("second document"))
        )
    }

    @Test
    fun otherDocumentShapesAreWrongFormat() {
        assertEquals(BundleOutcome.WrongFormat("other-format"), codec.decode("format: other-format\nformatVersion: 1\n"))
        assertEquals(BundleOutcome.WrongFormat("DEV-UTILS-PRESETS"), codec.decode("format: DEV-UTILS-PRESETS\nformatVersion: 1\n"))
        assertEquals(BundleOutcome.WrongFormat(null), codec.decode(""))
        assertEquals(BundleOutcome.WrongFormat(null), codec.decode("\n\n  \n"))
        assertEquals(BundleOutcome.WrongFormat(null), codec.decode("# only a comment\n"))
        assertEquals(BundleOutcome.WrongFormat(null), codec.decode("- format: dev-utils-presets\n"))
        assertEquals(BundleOutcome.WrongFormat(null), codec.decode("just text"))
        assertEquals(BundleOutcome.WrongFormat(null), codec.decode("format: [dev-utils-presets]\nformatVersion: 1\n"))
    }

    @Test
    fun newerFormatVersionsAreUnsupportedBeforeAnythingElseIsRead() {
        val head = "format: dev-utils-presets\n"
        assertEquals(BundleOutcome.UnsupportedVersion(2, 1), codec.decode(head + "formatVersion: 2\n"))
        assertEquals(BundleOutcome.UnsupportedVersion(99, 1), codec.decode(head + "formatVersion: 99\npresets: []\n"))
        assertEquals(
            BundleOutcome.UnsupportedVersion(3, 1),
            codec.decode(head + "formatVersion: 3\nsecrets: 5\npresets: nonsense\n")
        )
        assertEquals(
            BundleOutcome.UnsupportedVersion(9_999_999_999L, 1),
            codec.decode(head + "formatVersion: 9999999999\n")
        )
    }

    @Test
    fun missingZeroNegativeOrNonIntegerVersionsAreMalformed() {
        val head = "format: dev-utils-presets\n"
        val missing = assertIs<BundleOutcome.Malformed>(codec.decode(head))
        assertEquals(null, missing.line)
        val cases = listOf("0", "-1", "abc", "1.5", "\"1\"", "true", "[1]", "null", "99999999999999999999999")
        for (version in cases) {
            val malformed = assertIs<BundleOutcome.Malformed>(codec.decode(head + "formatVersion: $version\n"), version)
            assertEquals(2, malformed.line, version)
            assertTrue(malformed.reason.contains("formatVersion"), version)
        }
    }

    @Test
    fun recipesRoundTripWithOptionsAndWithoutSteps() {
        val recipes = listOf(
            Recipe("1", "decode and format", listOf(
                PipelineStep("base64", linkedMapOf("mode" to "DECODE", "weird key" to "a: b\n#c")),
                PipelineStep("json-format", emptyMap())
            )),
            Recipe("2", "empty", emptyList()),
            Recipe("3", "\u00e9\u4e2d\ud83d\ude00 yes", listOf(PipelineStep("url", linkedMapOf("v" to ""))))
        )
        for (secrets in listOf(SecretsExport.None, SecretsExport.Encrypted(passphrase))) {
            val bundle = ready(codec.decode(codec.encode(emptyList(), recipes, secrets), passphrase))
            assertEquals(recipes.map { BundleRecipe(it.name, it.steps) }, bundle.decodedRecipes)
            assertEquals(emptyList(), bundle.presets)
        }
    }

    @Test
    fun controlCharactersAndLineBreaksSurviveExactly() {
        val values = listOf("a\u0001b", "x\u001by", "\u007f", "\u0085", "\u2028x\u2029", "\ufeffbom", "\u200b", "a\rb",
            "\n", "\n\n\n", " \n ", "line1\nline2\n", "tab\tinside", "\"quoted\"", "'single'", "back\\slash", "\ud834\udd1e")
        val presets = values.mapIndexed { index, value ->
            plainPreset().copy(key = "k$index", inputText = value, secondaryText = value, options = mapOf("o" to value),
                secrets = mapOf("s" to value))
        }
        val bundle = ready(codec.decode(codec.encode(presets, emptyList(), SecretsExport.Encrypted(passphrase)), passphrase))
        assertEquals(presets.map(::expected), bundle.decodedPresets)
    }

    @Test
    fun multiLineValuesWithUnicodeLineSeparatorsSurviveExactly() {
        val values = listOf("a\n\u0085\nb", "x\u2028y\nz", "p\nq\u2029", "r\r\ns\n", "\ufeff\nt", "plain\nlines\n")
        val presets = values.mapIndexed { index, value ->
            plainPreset().copy(key = "m$index", inputText = value, description = value, options = mapOf("o" to value))
        }
        val text = codec.encode(presets, emptyList(), SecretsExport.None)
        assertTrue(text.contains("input: |"), text)
        assertEquals(presets.map(::expected), ready(codec.decode(text)).decodedPresets)
    }

    @Test
    fun surrogatePairsOnTheParserBufferBoundaryDecode() {
        for (padding in 980..1060) {
            val preset = plainPreset().copy(inputText = "x".repeat(padding) + "\ud83d\ude00\ud83d\ude00 end")
            val text = codec.encode(listOf(preset), emptyList(), SecretsExport.None)
            assertEquals(listOf(expected(preset)), ready(codec.decode(text)).decodedPresets, "padding $padding")
        }
    }

    @Test
    fun oversizedFilesAreRejectedWithTheLimitInTheReason() {
        val malformed = assertIs<BundleOutcome.Malformed>(codec.decode("x".repeat(PresetBundleCodec.MAX_BUNDLE_CHARS + 1)))
        assertEquals(null, malformed.line)
        assertTrue(malformed.reason.contains(PresetBundleCodec.MAX_BUNDLE_MIB.toString()), malformed.reason)
    }

    @Test
    fun entriesWithBadFieldsAreInvalidWhileTheRestImports() {
        val text = """
            format: dev-utils-presets
            formatVersion: 1
            presets:
              - utility: base64
                key: ok
              - utility: base64
                key: bad-secret
                secrets:
                  token: { nonce: "AAAA", value: "AAAA" }
              - utility: ""
                key: blank-utility
              - key: no-utility
              - utility: base64
                key: bad-options
                options: [1, 2]
        """.trimIndent()
        val bundle = ready(codec.decode(text))
        assertIs<BundlePresetEntry.Decoded>(bundle.presets[0])
        assertEquals(4, bundle.presets.drop(1).count { it is BundlePresetEntry.Invalid })
        assertEquals(listOf("ok"), bundle.decodedPresets.map { it.key })
    }

    private fun ready(outcome: BundleOutcome): PresetBundle = assertIs<BundleOutcome.Ready>(outcome).bundle

    private fun expected(preset: Preset): BundlePreset =
        BundlePreset(
            utilityId = preset.utilityId,
            key = preset.key,
            description = preset.description,
            charset = preset.charset,
            autoRun = preset.autoRun,
            options = preset.options,
            inputText = preset.inputText,
            secondaryText = preset.secondaryText,
            secrets = preset.secrets,
            excludedSecretRoles = emptySet()
        )

    private fun jwtPreset(): Preset =
        Preset(
            id = UUID.randomUUID(),
            utilityId = "jwt",
            key = "staging-api",
            description = "RS256 token for the staging gateway",
            options = linkedMapOf(
                "mode" to "BUILD",
                "algorithm" to "RS256",
                "issuedAtNow" to "true",
                "expiresIn" to "3600"
            ),
            secrets = linkedMapOf("key" to "s3cr3t-signing-key", "\$input" to "{\"sub\":\"tester\"}\n"),
            inputText = "{\"iss\":\"https://auth.example.com\"}\n{\"aud\":\"api\"}",
            secondaryText = null,
            charset = "UTF-8",
            autoRun = false,
            createdAt = now,
            modifiedAt = now,
            lastUsedAt = null
        )

    private fun plainPreset(): Preset =
        Preset(
            id = UUID.randomUUID(),
            utilityId = "base64",
            key = "decode",
            description = null,
            options = linkedMapOf("mode" to "DECODE"),
            secrets = emptyMap(),
            inputText = null,
            secondaryText = "second",
            charset = "ISO-8859-1",
            autoRun = true,
            createdAt = now,
            modifiedAt = now,
            lastUsedAt = now
        )

    private fun recipe(): Recipe =
        Recipe(
            "r1",
            "decode-and-format",
            listOf(
                PipelineStep("base64", linkedMapOf("mode" to "DECODE")),
                PipelineStep("json-format", emptyMap())
            )
        )
}
