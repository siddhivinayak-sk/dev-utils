package com.sk.devutils.persist

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@DisplayName("Feature: dev-utils-polish, Property 4: Preset bundle round-trip (Validates: Requirements 10.2-10.4, 10.10)")
class BundleRoundTripProperty {

    class Case(val presets: List<Preset>, val recipes: List<Recipe>, val encrypted: Boolean, val passphrase: String) {
        override fun toString(): String =
            "Case(encrypted=$encrypted, presets=${presets.map { "${it.utilityId}/${escape(it.key)}" }}, " +
                "secretRoles=${presets.map { it.secrets.keys }}, recipes=${recipes.size}, passphrase=${passphrase.length})"
    }

    private val codec = PresetBundleCodec(appVersion = "prop", clock = Clock.fixed(EXPORTED_AT, ZoneOffset.UTC))

    @Test
    @OptIn(ExperimentalKotest::class)
    fun exportedBundlesDecodeToEqualPresetsAndRecipes(): Unit = runBlocking {
        var encryptedCases = 0
        val started = System.nanoTime()
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), cases) { case ->
            if (case.encrypted) encryptedCases++
            val text = codec.encode(
                case.presets,
                case.recipes,
                if (case.encrypted) SecretsExport.Encrypted(case.passphrase.toCharArray()) else SecretsExport.None
            )
            val outcome = if (case.encrypted) codec.decode(text, case.passphrase.toCharArray()) else codec.decode(text)
            val bundle = assertIs<BundleOutcome.Ready>(outcome, case.toString()).bundle
            assertEquals(1, bundle.formatVersion, case.toString())
            assertEquals(EXPORTED_AT, bundle.exportedAt, case.toString())
            assertEquals(if (case.encrypted) BundleSecretsMode.ENCRYPTED else BundleSecretsMode.NONE, bundle.secretsMode)
            assertEquals(case.presets.size, bundle.presets.size, case.toString())
            case.presets.zip(bundle.decodedPresets).forEach { (original, decoded) ->
                assertSameFields(expected(original, case.encrypted), decoded, case.toString())
            }
            assertEquals(case.recipes.map { BundleRecipe(it.name, it.steps) }, bundle.decodedRecipes, case.toString())
            assertEquals(case.recipes.size, bundle.recipes.size, case.toString())
            val secretCount = case.presets.sumOf { it.secrets.size }
            assertEquals(if (case.encrypted) 0 else secretCount, bundle.excludedSecretCount, case.toString())
            if (case.encrypted && secretCount > 0) {
                assertEquals(BundleOutcome.PassphraseRequired(secretCount), codec.decode(text), case.toString())
            }
        }
        val millis = (System.nanoTime() - started) / NANOS_PER_MILLI
        println("BundleRoundTripProperty codec: encryptedCases=$encryptedCases iterations=$ITERATIONS elapsedMs=$millis")
        assertTrue(encryptedCases > 0)
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun importingAnEncryptedExportIntoAnEmptyStoreYieldsTheOriginalPresets(): Unit = runBlocking {
        val started = System.nanoTime()
        var encryptedCases = 0
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            SessionSchema().apply(connection)
            val protection = DbSecretProtectionService(
                connection,
                sleeper = BackOffSleeper { },
                tables = listOf(SecretTable.CONFIGURATION, SecretTable("utility_preset_secret"))
            )
            val store = PresetStore(connection, protection)
            checkAll(PropTestConfig(seed = IMPORT_SEED, iterations = ITERATIONS), cases) { case ->
                if (case.encrypted) encryptedCases++
                val text = codec.encode(
                    case.presets,
                    emptyList(),
                    if (case.encrypted) SecretsExport.Encrypted(case.passphrase.toCharArray()) else SecretsExport.None
                )
                val outcome = if (case.encrypted) codec.decode(text, case.passphrase.toCharArray()) else codec.decode(text)
                val imported = assertIs<BundleOutcome.Ready>(outcome, case.toString()).bundle.decodedPresets
                val saved = imported.map { source ->
                    val preset = Preset(
                        UUID.randomUUID(), source.utilityId, source.key, source.description, source.options, source.secrets,
                        source.inputText, source.secondaryText, source.charset, source.autoRun, EXPORTED_AT, EXPORTED_AT, null
                    )
                    assertIs<PresetSaved>(store.save(preset), case.toString()).preset
                }
                try {
                    assertEquals(case.presets.size, saved.size, case.toString())
                    case.presets.forEach { original ->
                        val load = assertNotNull(store.find(original.utilityId, original.key), case.toString())
                        val stored = load.preset
                        val kept = if (case.encrypted) original.secrets else emptyMap()
                        assertEquals(original.copy(id = stored.id, secrets = kept, createdAt = stored.createdAt,
                            modifiedAt = stored.modifiedAt, lastUsedAt = null), stored, case.toString())
                        assertEquals(kept, stored.secrets, case.toString())
                        assertEquals(original.options, stored.options, case.toString())
                        assertEquals(original.inputText, stored.inputText, case.toString())
                        assertEquals(original.secondaryText, stored.secondaryText, case.toString())
                        assertEquals(original.description, stored.description, case.toString())
                        assertEquals(original.charset, stored.charset, case.toString())
                        assertEquals(original.autoRun, stored.autoRun, case.toString())
                    }
                } finally {
                    saved.forEach { assertTrue(store.delete(it.id), case.toString()) }
                }
            }
        }
        val millis = (System.nanoTime() - started) / NANOS_PER_MILLI
        println("BundleRoundTripProperty import: encryptedCases=$encryptedCases iterations=$ITERATIONS elapsedMs=$millis")
        assertTrue(encryptedCases > 0)
    }

    private fun assertSameFields(expected: BundlePreset, actual: BundlePreset, context: String) {
        assertEquals(expected.utilityId, actual.utilityId, context)
        assertEquals(escape(expected.key), escape(actual.key), context)
        assertEquals(expected.description?.let(::escape), actual.description?.let(::escape), context)
        assertEquals(expected.charset, actual.charset, context)
        assertEquals(expected.autoRun, actual.autoRun, context)
        assertEquals(expected.options.mapValues { escape(it.value) }, actual.options.mapValues { escape(it.value) }, context)
        assertEquals(expected.inputText?.let(::escape), actual.inputText?.let(::escape), context)
        assertEquals(expected.secondaryText?.let(::escape), actual.secondaryText?.let(::escape), context)
        assertEquals(expected.secrets.mapValues { escape(it.value) }, actual.secrets.mapValues { escape(it.value) }, context)
        assertEquals(expected.excludedSecretRoles, actual.excludedSecretRoles, context)
        assertEquals(expected, actual, context)
    }

    private fun expected(preset: Preset, encrypted: Boolean): BundlePreset =
        BundlePreset(
            utilityId = preset.utilityId,
            key = preset.key,
            description = preset.description,
            charset = preset.charset,
            autoRun = preset.autoRun,
            options = preset.options,
            inputText = preset.inputText,
            secondaryText = preset.secondaryText,
            secrets = if (encrypted) preset.secrets else emptyMap(),
            excludedSecretRoles = if (encrypted) emptySet() else preset.secrets.keys
        )

    private companion object {
        const val SEED = 0x62756E64L
        const val IMPORT_SEED = 0x696D7074L
        const val ITERATIONS = 200
        const val NANOS_PER_MILLI = 1_000_000L
        const val ENCRYPTED_EVERY = 10
        const val MAX_KEY_CODE_POINTS = 64
        val EXPORTED_AT: Instant = Instant.parse("2026-05-06T07:08:09Z")

        val utilityIds = listOf("jwt", "crypto.hmac", "base64", "url", "json-formatter", "regex", "cron", "x-1")
        val charsets = listOf("UTF-8", "UTF-16", "ISO-8859-1", "US-ASCII", "windows-1252", "Shift_JIS")
        val identifierStart = ('a'..'z') + ('A'..'Z')
        val identifierRest = identifierStart + ('0'..'9') + listOf('_', '.', '-')

        val keyCodePoints: IntArray = buildList {
            addAll('a'.code..'z'.code)
            addAll('A'.code..'Z'.code)
            addAll('0'.code..'9'.code)
            "-_.():/#@+&'\"%!?*,;=<>[]{}|~`^\\".forEach { add(it.code) }
            addAll(0xC0..0xD6)
            addAll(0xE0..0xF6)
            addAll(0x410..0x44F)
            addAll(0x3B1..0x3C1)
            addAll(0x4E00..0x4E40)
            addAll(0x1F600..0x1F64F)
            add(0x301)
        }.toIntArray()

        val textSpecials: IntArray = intArrayOf(
            '\n'.code, '\r'.code, '\t'.code, ' '.code, '"'.code, '\\'.code, '{'.code, '}'.code, '['.code, ']'.code,
            ':'.code, ','.code, '#'.code, '|'.code, '>'.code, '&'.code, '*'.code, '!'.code, '%'.code, '@'.code,
            '`'.code, '\''.code, 0x01, 0x07, 0x1B, 0x1F, 0x7F, 0x85, 0xA0, 0x200B, 0x202E, 0x2028, 0x2029, 0xFEFF,
            0x301, 0x1F511, 0x1D11E
        )

        val cases: Arb<Case> = Arb.long().map { seed -> caseOf(Random(seed)) }

        fun caseOf(random: Random): Case {
            val used = HashSet<String>()
            val presets = (0 until random.nextInt(1, 5)).map { presetOf(random, used) }
            val recipes = (0 until random.nextInt(0, 3)).map { recipeOf(random, it) }
            val encrypted = random.nextInt(ENCRYPTED_EVERY) == 0
            return Case(presets, recipes, encrypted, passphraseOf(random))
        }

        fun presetOf(random: Random, used: MutableSet<String>): Preset {
            val utilityId = utilityIds[random.nextInt(utilityIds.size)]
            var key = keyOf(random)
            while (!used.add(utilityId + "\u0000" + PresetKeys.fold(key))) key = keyOf(random)
            val options = LinkedHashMap<String, String>()
            repeat(random.nextInt(0, 7)) { options[identifier(random)] = text(random, random.nextInt(0, 40)) }
            val secrets = LinkedHashMap<String, String>()
            repeat(random.nextInt(0, 4)) { secrets[identifier(random)] = secretValue(random) }
            if (random.nextInt(4) == 0) secrets["\$input"] = secretValue(random)
            if (random.nextInt(6) == 0) secrets["\$secondary"] = secretValue(random)
            return Preset(
                id = UUID(random.nextLong(), random.nextLong()),
                utilityId = utilityId,
                key = key,
                description = if (random.nextBoolean()) null else text(random, random.nextInt(0, 30)),
                options = options,
                secrets = secrets,
                inputText = optionalText(random, 1500),
                secondaryText = optionalText(random, 400),
                charset = charsets[random.nextInt(charsets.size)],
                autoRun = random.nextBoolean(),
                createdAt = EXPORTED_AT,
                modifiedAt = EXPORTED_AT,
                lastUsedAt = null
            )
        }

        fun recipeOf(random: Random, index: Int): Recipe {
            val steps = (0 until random.nextInt(0, 4)).map {
                val options = LinkedHashMap<String, String>()
                repeat(random.nextInt(0, 4)) { options[identifier(random)] = text(random, random.nextInt(0, 20)) }
                PipelineStep(utilityIds[random.nextInt(utilityIds.size)], options)
            }
            return Recipe("id$index", "recipe $index ${keyOf(random)}", steps)
        }

        fun passphraseOf(random: Random): String {
            val length = random.nextInt(PresetBundleCodec.MIN_PASSPHRASE_LENGTH, 40)
            return String(CharArray(length) { (random.nextInt(0x20, 0x7F)).toChar() })
        }

        fun keyOf(random: Random): String {
            val length = random.nextInt(1, MAX_KEY_CODE_POINTS + 1)
            val builder = StringBuilder()
            for (index in 0 until length) {
                val inner = index in 1 until length - 1
                val codePoint = if (inner && random.nextInt(8) == 0) ' '.code else keyCodePoints[random.nextInt(keyCodePoints.size)]
                builder.appendCodePoint(codePoint)
            }
            return builder.toString()
        }

        fun identifier(random: Random): String =
            identifierStart[random.nextInt(identifierStart.size)].toString() +
                (0 until random.nextInt(0, 12)).map { identifierRest[random.nextInt(identifierRest.size)] }.joinToString("")

        fun secretValue(random: Random): String = when (random.nextInt(5)) {
            0 -> "-----BEGIN PRIVATE KEY-----\n" +
                (1..random.nextInt(1, 6)).joinToString("\n") { text(random, 64, ascii = true) } +
                "\n-----END PRIVATE KEY-----\n"
            1 -> ""
            else -> text(random, random.nextInt(1, 100))
        }

        fun optionalText(random: Random, maxLength: Int): String? = when (random.nextInt(6)) {
            0, 1 -> null
            2 -> ""
            else -> text(random, random.nextInt(1, maxLength + 1))
        }

        fun text(random: Random, codePoints: Int, ascii: Boolean = false): String {
            val builder = StringBuilder()
            repeat(codePoints) {
                val codePoint = if (ascii) {
                    random.nextInt(0x21, 0x7F)
                } else {
                    when (random.nextInt(10)) {
                        0, 1, 2, 3 -> random.nextInt(0x20, 0x7F)
                        4 -> textSpecials[random.nextInt(textSpecials.size)]
                        5 -> keyCodePoints[random.nextInt(keyCodePoints.size)]
                        6 -> random.nextInt(0xA0, 0xD800)
                        7 -> random.nextInt(0xE000, 0xFFFE)
                        8 -> random.nextInt(0x10000, 0x110000)
                        else -> '\n'.code
                    }
                }
                builder.appendCodePoint(codePoint)
            }
            return builder.toString()
        }

        fun escape(text: String): String =
            text.codePoints().toArray().joinToString("") { codePoint ->
                if (codePoint in 0x20..0x7E) String(Character.toChars(codePoint)) else "\\u{%X}".format(codePoint)
            }
    }
}
