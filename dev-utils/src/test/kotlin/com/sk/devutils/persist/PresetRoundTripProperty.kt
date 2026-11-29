package com.sk.devutils.persist

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.util.spi.SecretOptions
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@DisplayName("Feature: dev-utils-polish, Property 3: Preset round-trip (Validates: Requirements 8.12, 9.5)")
class PresetRoundTripProperty {

    class Case(val preset: Preset, val lookupKey: String) {
        override fun toString(): String =
            "Case(utilityId=${preset.utilityId}, key=${escape(preset.key)}, lookup=${escape(lookupKey)}, " +
                "options=${preset.options.size}, secretRoles=${preset.secrets.keys}, " +
                "input=${preset.inputText?.length}, secondary=${preset.secondaryText?.length}, charset=${preset.charset})"
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun savedPresetsLoadByKeyWithEqualValuesWithoutMasterPassword(): Unit = runBlocking {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val store = PresetStore(connection, protection(connection))
            checkAll(PropTestConfig(seed = PLAIN_SEED, iterations = ITERATIONS), cases) { case ->
                assertRoundTrip(connection, store, case, "PLAINTEXT")
            }
        }
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun savedPresetsLoadByKeyWithEqualValuesWithAnUnlockedMasterPassword(): Unit = runBlocking {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val protection = protection(connection)
            protection.enable(MASTER.toCharArray())
            val store = PresetStore(connection, protection)
            checkAll(PropTestConfig(seed = SEALED_SEED, iterations = ITERATIONS), cases) { case ->
                assertRoundTrip(connection, store, case, "AESGCM")
            }
        }
    }

    private fun assertRoundTrip(connection: Connection, store: PresetStore, case: Case, protection: String) {
        val preset = case.preset
        assertIs<PresetSaved>(store.save(preset), case.toString())
        try {
            val load = assertNotNull(store.find(preset.utilityId, case.lookupKey), case.toString())
            assertEquals(preset.id, load.preset.id, case.toString())
            assertEquals(preset.key, load.preset.key, case.toString())
            assertEquals(preset.options, load.preset.options, case.toString())
            assertEquals(preset.inputText, load.preset.inputText, case.toString())
            assertEquals(preset.secondaryText, load.preset.secondaryText, case.toString())
            assertEquals(preset.charset, load.preset.charset, case.toString())
            assertEquals(preset.secrets, load.preset.secrets, case.toString())
            val expected = if (preset.secrets.isEmpty()) PresetSecrets.None else PresetSecrets.Revealed(preset.secrets)
            assertEquals(expected, load.secrets, case.toString())
            val protections = protectionsOf(connection, preset.id)
            assertEquals(preset.secrets.size, protections.size, case.toString())
            assertTrue(protections.all { it == protection }, case.toString())
        } finally {
            assertTrue(store.delete(preset.id), case.toString())
        }
    }

    private fun protectionsOf(connection: Connection, id: UUID): List<String> =
        connection.prepareStatement(
            "SELECT protection FROM utility_preset_secret WHERE configuration_id = CAST(? AS UUID)"
        ).use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows ->
                val values = ArrayList<String>()
                while (rows.next()) values += rows.getString(1)
                values
            }
        }

    private fun protection(connection: Connection): DbSecretProtectionService {
        SessionSchema().apply(connection)
        return DbSecretProtectionService(
            connection,
            sleeper = BackOffSleeper { },
            tables = listOf(SecretTable.CONFIGURATION, SecretTable("utility_preset_secret"))
        )
    }

    private companion object {
        const val PLAIN_SEED = 0x70726573L
        const val SEALED_SEED = 0x7365616CL
        const val ITERATIONS = 200
        const val MASTER = "round-trip-master-password"
        const val MAX_KEY_CODE_POINTS = 64
        val CREATED_AT: Instant = Instant.parse("2026-05-06T07:08:09.123456Z")

        val catalogIds = listOf(
            "jwt", "crypto.hmac", "crypto.keygen", "crypto.password-hash", "crypto.kdf",
            "hash-generator", "base64", "url", "json-formatter", "regex", "cron", "image-convert"
        )
        val charsets = listOf("UTF-8", "UTF-16", "UTF-16LE", "ISO-8859-1", "US-ASCII", "windows-1252", "Shift_JIS")

        val keyCodePoints: IntArray = buildList {
            addAll('a'.code..'z'.code)
            addAll('A'.code..'Z'.code)
            addAll('0'.code..'9'.code)
            "-_.():/#@+&'\"".forEach { add(it.code) }
            addAll(0xC0..0xD6)
            addAll(0xD8..0xDE)
            addAll(0xE0..0xF6)
            addAll(0xF8..0xFE)
            addAll(0x410..0x44F)
            addAll((0x391..0x3A9).filter { it != 0x3A2 && it != 0x3A3 })
            addAll((0x3B1..0x3C9).filter { it != 0x3C2 && it != 0x3C3 })
            addAll(0x4E00..0x4E40)
            addAll(0x1F600..0x1F64F)
            add(0x301)
            add(0x308)
        }.toIntArray()

        val textSpecials: IntArray = intArrayOf(
            '\n'.code, '\r'.code, '\t'.code, ' '.code, '"'.code, '\\'.code, '{'.code, '}'.code, '['.code, ']'.code,
            ':'.code, ','.code, '<'.code, '>'.code, '&'.code, '\''.code, 0x01, 0x07, 0x1B, 0x1F, 0x7F, 0x85, 0xA0,
            0x200B, 0x200E, 0x202E, 0x2028, 0x2029, 0xFEFF, 0x301, 0x1F511, 0x1D11E
        )

        val cases: Arb<Case> = Arb.long().map { seed -> caseOf(Random(seed)) }

        fun caseOf(random: Random): Case {
            val utilityId = if (random.nextInt(4) == 0) syntheticId(random) else catalogIds.random(random)
            val key = keyOf(random)
            val options = LinkedHashMap<String, String>()
            repeat(random.nextInt(0, 9)) { options[identifier(random)] = text(random, random.nextInt(0, 41)) }
            val secrets = LinkedHashMap<String, String>()
            repeat(random.nextInt(0, 4)) {
                val role = identifier(random)
                if (role !in options) secrets[role] = secretValue(random)
            }
            if (random.nextInt(4) == 0) secrets[SecretOptions.INPUT_ROLE] = secretValue(random)
            if (random.nextInt(6) == 0) secrets[SecretOptions.SECONDARY_ROLE] = secretValue(random)
            val preset = Preset(
                id = UUID(random.nextLong(), random.nextLong()),
                utilityId = utilityId,
                key = key,
                description = if (random.nextBoolean()) null else text(random, random.nextInt(0, 30)),
                options = options,
                secrets = secrets,
                inputText = optionalText(random, 2000),
                secondaryText = optionalText(random, 600),
                charset = charsets.random(random),
                autoRun = random.nextBoolean(),
                createdAt = CREATED_AT,
                modifiedAt = CREATED_AT.plusSeconds(random.nextLong(0, 1_000_000)),
                lastUsedAt = null
            )
            return Case(preset, lookupOf(random, key))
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

        fun lookupOf(random: Random, key: String): String {
            val builder = StringBuilder()
            repeat(random.nextInt(0, 3)) { builder.append(if (random.nextBoolean()) ' ' else '\t') }
            key.codePoints().forEach { codePoint ->
                val varied = when (random.nextInt(3)) {
                    0 -> Character.toUpperCase(codePoint)
                    1 -> Character.toLowerCase(codePoint)
                    else -> codePoint
                }
                builder.appendCodePoint(varied)
            }
            repeat(random.nextInt(0, 3)) { builder.append(if (random.nextBoolean()) ' ' else '\n') }
            return builder.toString()
        }

        fun syntheticId(random: Random): String =
            (1..random.nextInt(1, 4)).joinToString(".") {
                (1..random.nextInt(1, 10)).map { "abcdefghijklmnopqrstuvwxyz0123456789-"[random.nextInt(37)] }.joinToString("")
            }

        fun identifier(random: Random): String {
            val first = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
            val rest = first + "0123456789_."
            return first[random.nextInt(first.length)] +
                (0 until random.nextInt(0, 16)).map { rest[random.nextInt(rest.length)] }.joinToString("")
        }

        fun secretValue(random: Random): String = when (random.nextInt(5)) {
            0 -> "-----BEGIN PRIVATE KEY-----\n" +
                (1..random.nextInt(1, 6)).joinToString("\n") { text(random, 64, ascii = true) } +
                "\n-----END PRIVATE KEY-----\n"
            1 -> ""
            else -> text(random, random.nextInt(1, 120))
        }

        fun optionalText(random: Random, maxLength: Int): String? = when (random.nextInt(6)) {
            0, 1 -> null
            2 -> ""
            else -> text(random, random.nextInt(1, maxLength + 1))
        }

        fun text(random: Random, codePoints: Int, ascii: Boolean = false): String {
            val builder = StringBuilder()
            repeat(codePoints) {
                val codePoint = when {
                    ascii -> random.nextInt(0x21, 0x7F)
                    else -> when (random.nextInt(10)) {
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
