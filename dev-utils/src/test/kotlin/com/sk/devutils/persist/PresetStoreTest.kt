package com.sk.devutils.persist

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.util.spi.SecretOptions
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresetStoreTest {

    @Test
    fun plaintextPresetRoundTripsWithSecrets() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val preset = preset(key = "Staging API")

            val saved = assertIs<PresetSaved>(store.save(preset)).preset

            assertEquals(preset, saved)
            val byKey = assertIs<PresetLoad>(store.find("jwt", "  staging api "))
            assertEquals(preset, byKey.preset)
            assertEquals(PresetSecrets.Revealed(preset.secrets), byKey.secrets)
            assertEquals(byKey, store.findById(preset.id))
            val rows = secretRows(connection)
            assertEquals(setOf("key", SecretOptions.INPUT_ROLE), rows.map { it.role }.toSet())
            rows.forEach { row ->
                assertEquals("PLAINTEXT", row.protection)
                assertEquals("RAW_BASE64", row.format)
                assertContentEquals(preset.secrets.getValue(row.role).toByteArray(Charsets.UTF_8), row.bytes)
            }
            assertFalse(optionsJson(connection).contains(KEY_SECRET))
        }
    }

    @Test
    fun everyFieldIsPersistedAndReturned() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val full = preset(key = "Full").copy(
                description = "All fields \u00E9",
                charset = "ISO-8859-1",
                autoRun = false,
                lastUsedAt = Instant.parse("2026-12-01T10:11:12.345678Z")
            )
            val bare = preset(key = "Bare", secrets = emptyMap()).copy(
                description = null,
                options = emptyMap(),
                inputText = null,
                secondaryText = null,
                charset = "UTF-16",
                autoRun = true,
                lastUsedAt = null
            )
            val empty = preset(key = "Empty", secrets = emptyMap()).copy(inputText = "", secondaryText = "")

            listOf(full, bare, empty).forEach { assertIs<PresetSaved>(store.save(it)) }

            val loadedFull = assertNotNull(store.findById(full.id))
            assertEquals(full, loadedFull.preset)
            assertEquals(PresetSecrets.Revealed(full.secrets), loadedFull.secrets)
            val loadedBare = assertNotNull(store.find("jwt", "bare"))
            assertEquals(bare, loadedBare.preset)
            assertEquals(PresetSecrets.None, loadedBare.secrets)
            assertNull(loadedBare.preset.description)
            assertNull(loadedBare.preset.inputText)
            assertNull(loadedBare.preset.secondaryText)
            assertNull(loadedBare.preset.lastUsedAt)
            val loadedEmpty = assertNotNull(store.find("jwt", "EMPTY")).preset
            assertEquals("", loadedEmpty.inputText)
            assertEquals("", loadedEmpty.secondaryText)
            val summaries = store.list("jwt").associateBy { it.preset.id }
            assertEquals(full.copy(secrets = emptyMap()), summaries.getValue(full.id).preset)
            assertEquals(full.secrets.keys, summaries.getValue(full.id).secretRoles)
            assertFalse(summaries.getValue(bare.id).holdsSecrets)
        }
    }

    @Test
    fun unicodeKeysAndTextsRoundTrip() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val preset = preset(key = UNICODE_KEY).copy(
                description = "\u05E9\u05DC\u05D5\u05DD \u0645\u0631\u062D\u0628\u0627",
                inputText = "line 1\r\nline 2\n\ttabbed \u6771\u4EAC \uD83D\uDE80\n",
                secondaryText = "\u00C5ngstr\u00F6m e\u0301 \uD834\uDD1E"
            )

            assertIs<PresetSaved>(store.save(preset))

            for (variant in listOf(UNICODE_KEY, UNICODE_KEY.lowercase(), UNICODE_KEY.uppercase(), " $UNICODE_KEY\t")) {
                val load = assertNotNull(store.find("jwt", variant), variant)
                assertEquals(preset, load.preset)
                assertEquals(PresetSecrets.Revealed(preset.secrets), load.secrets)
            }
            assertNull(store.find("base64", UNICODE_KEY))
        }
    }

    @Test
    fun inputNearOneMebibyteRoundTrips() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val block = "abc\u00E9\u6771\uD83D\uDE00\n"
            val blockBytes = block.toByteArray(Charsets.UTF_8).size
            val large = block.repeat((ONE_MIB - 64) / blockBytes)
            val second = "\u0416\u00FC\r\n".repeat(ONE_MIB / 12)
            val preset = preset(key = "Large").copy(inputText = large, secondaryText = second)

            assertIs<PresetSaved>(store.save(preset))

            val loaded = assertNotNull(store.find("jwt", "large")).preset
            assertTrue(loaded.inputText!!.toByteArray(Charsets.UTF_8).size in (ONE_MIB - 1024)..ONE_MIB)
            assertEquals(large, loaded.inputText)
            assertEquals(second, loaded.secondaryText)
        }
    }

    @Test
    fun keysAreTrimmedAndLimitedToSixtyFourCodePoints() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val ascii = "k".repeat(64)
            val emoji = "\uD83D\uDE00".repeat(64)
            val combining = "e\u0301".repeat(32)

            assertEquals(InvalidPresetKey(PresetKeyProblem.BLANK), store.save(preset(key = "")))
            assertEquals(InvalidPresetKey(PresetKeyProblem.BLANK), store.save(preset(key = "   ")))
            assertEquals(InvalidPresetKey(PresetKeyProblem.BLANK), store.save(preset(key = "\t\n \r")))
            assertEquals(InvalidPresetKey(PresetKeyProblem.TOO_LONG), store.save(preset(key = ascii + "k")))
            assertEquals(InvalidPresetKey(PresetKeyProblem.TOO_LONG), store.save(preset(key = emoji + "\uD83D\uDE00")))
            assertEquals(InvalidPresetKey(PresetKeyProblem.TOO_LONG), store.save(preset(key = combining + "\u0301")))
            assertTrue(store.list().isEmpty())

            assertEquals(ascii, assertIs<PresetSaved>(store.save(preset(key = "\t $ascii \n"))).preset.key)
            assertEquals(emoji, assertIs<PresetSaved>(store.save(preset(key = " $emoji "))).preset.key)
            assertEquals(combining, assertIs<PresetSaved>(store.save(preset(key = combining))).preset.key)
            assertEquals("inner  spaces", assertIs<PresetSaved>(store.save(preset(key = "  inner  spaces  "))).preset.key)
            assertEquals(ascii, store.find("jwt", ascii.uppercase())?.preset?.key)
            assertEquals(4, store.list("jwt").size)

            val target = assertNotNull(store.find("jwt", "inner  spaces")).preset
            assertEquals(InvalidPresetKey(PresetKeyProblem.TOO_LONG), store.rename(target.id, ascii + "x", RENAMED_AT))
            assertEquals(InvalidPresetKey(PresetKeyProblem.BLANK), store.rename(target.id, "\t", RENAMED_AT))
        }
    }

    @Test
    fun duplicateKeysIgnoringCaseAreTakenPerUtility() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val first = preset(key = "Staging")
            val accented = preset(key = "\u00C9cole \u0416")
            assertIs<PresetSaved>(store.save(first))
            assertIs<PresetSaved>(store.save(accented))

            assertEquals(PresetKeyTaken("staging", first.id), store.save(preset(key = "  staging ")))
            assertEquals(PresetKeyTaken("\u00E9cole \u0436", accented.id), store.save(preset(key = "\u00E9cole \u0436")))
            assertIs<PresetSaved>(store.save(preset(key = "STAGING", utilityId = "base64", secrets = emptyMap())))
            assertIs<PresetSaved>(store.save(preset(key = "\u00E9COLE \u0436", utilityId = "base64", secrets = emptyMap())))
            assertEquals(listOf("Staging", "\u00C9cole \u0416"), store.list("jwt").map { it.preset.key })
            assertEquals(4, store.list().size)
        }
    }

    @Test
    fun saveUpsertsByIdAndReplacesSecrets() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val original = preset(key = "Staging")
            assertIs<PresetSaved>(store.save(original))
            val edited = original.copy(
                key = "staging",
                options = mapOf("mode" to "VERIFY"),
                secrets = mapOf("key" to "next-secret"),
                inputText = null,
                createdAt = Instant.parse("2030-01-01T00:00:00Z"),
                modifiedAt = Instant.parse("2027-01-01T00:00:00Z")
            )

            val saved = assertIs<PresetSaved>(store.save(edited)).preset

            assertEquals(original.createdAt, saved.createdAt)
            assertEquals(edited.copy(createdAt = original.createdAt), store.findById(original.id)?.preset)
            assertEquals(listOf("key"), secretRows(connection).map { it.role })
            assertEquals(1, store.list().size)
        }
    }

    @Test
    fun renameReportsConflictsAndUpdatesTheKey() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val staging = preset(key = "Staging")
            val prod = preset(key = "Prod")
            assertIs<PresetSaved>(store.save(staging))
            assertIs<PresetSaved>(store.save(prod))

            assertEquals(PresetKeyTaken("STAGING", staging.id), store.rename(prod.id, "STAGING", RENAMED_AT))
            assertEquals(InvalidPresetKey(PresetKeyProblem.BLANK), store.rename(prod.id, " ", RENAMED_AT))
            assertEquals(PresetNotFound, store.rename(UUID.randomUUID(), "free", RENAMED_AT))
            val renamed = assertIs<PresetRenamed>(store.rename(prod.id, " PROD ", RENAMED_AT))

            assertEquals("Prod", renamed.previousKey)
            assertEquals("PROD", renamed.summary.preset.key)
            assertEquals(RENAMED_AT, renamed.summary.preset.modifiedAt)
            assertTrue(renamed.summary.holdsSecrets)
            assertEquals(prod.copy(key = "PROD", modifiedAt = RENAMED_AT), store.find("jwt", "prod")?.preset)
            assertEquals(prod.createdAt, store.findById(prod.id)?.preset?.createdAt)
        }
    }

    @Test
    fun listOrdersByUtilityThenFoldedKeyAndFiltersByUtility() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            listOf("gamma" to "jwt", "Alpha" to "jwt", "beta" to "jwt", "zeta" to "base64", "Delta" to "url")
                .forEach { (key, utility) -> assertIs<PresetSaved>(store.save(preset(key = key, utilityId = utility))) }

            assertEquals(
                listOf("base64/zeta", "jwt/Alpha", "jwt/beta", "jwt/gamma", "url/Delta"),
                store.list().map { "${it.preset.utilityId}/${it.preset.key}" }
            )
            assertEquals(listOf("Alpha", "beta", "gamma"), store.list("jwt").map { it.preset.key })
            assertEquals(listOf("zeta"), store.list("base64").map { it.preset.key })
            assertTrue(store.list("unknown").isEmpty())
            assertTrue(store.list().all { it.preset.secrets.isEmpty() && it.holdsSecrets })
        }
    }

    @Test
    fun optionValuesWithSpecialCharactersRoundTrip() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val options = linkedMapOf(
                "quote" to "say \"hi\" and 'bye'",
                "backslash" to "C:\\temp\\new\\file.txt",
                "json" to "{\"a\":[1,2,{\"b\":null}]}",
                "control" to "tab\tnewline\ncr\rbell\u0007unit\u001F",
                "unicode" to "\u6771\u4EAC \uD83D\uDE00 e\u0301 \u202Eltr",
                "markup" to "</script><b>&amp;</b>",
                "empty" to "",
                "spaces" to "  padded  ",
                "dotted.key" to "x",
                "\$dollar" to "y",
                "\u00FCml\u00E4ut" to "z"
            )
            val preset = preset(key = "Special").copy(options = options)

            assertIs<PresetSaved>(store.save(preset))

            val loaded = assertNotNull(store.find("jwt", "special")).preset
            assertEquals(options, loaded.options)
            assertEquals(options.keys.toList(), loaded.options.keys.toList())
        }
    }

    @Test
    fun secretValuesNeverReachThePresetRow() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val preset = preset(key = "Secrets").copy(inputText = null)

            assertIs<PresetSaved>(store.save(preset))

            val row = presetRowText(connection)
            preset.secrets.values.forEach { secret ->
                assertFalse(row.contains(secret), "preset row holds a secret")
                secret.lines().filter { it.length > 4 }.forEach { assertFalse(row.contains(it)) }
            }
            preset.secrets.keys.forEach { assertFalse(optionsJson(connection).contains("\"$it\"")) }
        }
    }

    @Test
    fun deleteRemovesThePresetAndOnlyItsSecrets() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val kept = preset(key = "kept")
            val removed = preset(key = "removed")
            assertIs<PresetSaved>(store.save(kept))
            assertIs<PresetSaved>(store.save(removed))
            assertEquals(4, secretRows(connection).size)

            assertTrue(store.delete(removed.id))

            assertFalse(store.delete(removed.id))
            assertNull(store.findById(removed.id))
            assertNull(store.find("jwt", "removed"))
            assertEquals(listOf(kept.id), store.list().map { it.preset.id })
            assertEquals(setOf(kept.id), secretRows(connection).map { it.ownerId }.toSet())
            assertEquals(PresetSecrets.Revealed(kept.secrets), store.findById(kept.id)?.secrets)
            assertIs<PresetSaved>(store.save(preset(key = "REMOVED")))
        }
    }

    @Test
    fun touchRecordsTheLastUsedTimeOnly() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val preset = preset(key = "used")
            assertIs<PresetSaved>(store.save(preset))
            val at = Instant.parse("2027-05-06T07:08:09.987654Z")
            val later = Instant.parse("2027-06-07T08:09:10.123456789Z")

            assertTrue(store.touch(preset.id, at))

            assertFalse(store.touch(UUID.randomUUID(), at))
            assertEquals(preset.copy(lastUsedAt = at), store.findById(preset.id)?.preset)
            assertTrue(store.touch(preset.id, later))
            assertEquals(Instant.parse("2027-06-07T08:09:10.123456Z"), store.findById(preset.id)?.preset?.lastUsedAt)
        }
    }

    @Test
    fun secretRolesMustNotAlsoBeOptions() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            val preset = preset(key = "overlap")

            assertFailsWith<IllegalArgumentException> {
                store.save(preset.copy(options = preset.options + ("key" to KEY_SECRET)))
            }
            assertTrue(store.list().isEmpty())
        }
    }

    @Test
    fun storeRefusesTheEventDispatchThread() {
        withDatabase { connection ->
            val store = PresetStore(connection, protection(connection))
            var failure: Throwable? = null
            SwingUtilities.invokeAndWait { failure = runCatching { store.list() }.exceptionOrNull() }
            assertIs<IllegalStateException>(failure)
        }
    }

    @Test
    fun schemaMigratesAnExistingSessionTable() {
        withDatabase { connection ->
            connection.createStatement().use { statement ->
                statement.execute(LEGACY_SESSION_TAB)
                statement.execute(
                    "INSERT INTO session_tab VALUES (0, 'base64', 'Base64', '{}', 'STORED', 'abc', NULL, 'UTF-8', 'LF')"
                )
            }

            SessionSchema().apply(connection)
            SessionSchema().apply(connection)

            connection.createStatement().use { statement ->
                statement.executeQuery(
                    "SELECT title, content_text, preset_id, secondary_text, auto_run FROM session_tab"
                ).use { rows ->
                    assertTrue(rows.next())
                    assertEquals("Base64", rows.getString("title"))
                    assertEquals("abc", rows.getString("content_text"))
                    assertNull(rows.getString("preset_id"))
                    assertNull(rows.getString("secondary_text"))
                    assertNull(rows.getObject("auto_run"))
                }
            }
            val store = PresetStore(connection, protection(connection))
            assertIs<PresetSaved>(store.save(preset(key = "after migration")))
            val session = SessionService(connection).load()
            assertEquals(RestoreOutcome.FRESH, session.outcome)
        }
    }

    @Test
    fun uniqueKeysAppendCountersIgnoringCaseAndKeepTheLimit() {
        assertEquals("Staging", PresetKeys.unique(" Staging ", listOf("prod")))
        assertEquals("Staging (3)", PresetKeys.unique("Staging", listOf("staging", "STAGING (2)")))
        val long = "x".repeat(64)
        val next = PresetKeys.unique(long, listOf(long))
        assertEquals("x".repeat(60) + " (2)", next)
        assertNotEquals(long, next)
        assertIs<PresetKeys.Check.Valid>(PresetKeys.check(next))
        val emoji = "\uD83D\uDE00".repeat(64)
        val emojiNext = PresetKeys.unique(emoji, listOf(emoji))
        assertEquals("\uD83D\uDE00".repeat(60) + " (2)", emojiNext)
        assertIs<PresetKeys.Check.Valid>(PresetKeys.check(emojiNext))
    }

    private fun preset(
        key: String,
        utilityId: String = "jwt",
        secrets: Map<String, String> = mapOf("key" to KEY_SECRET, SecretOptions.INPUT_ROLE to INPUT_SECRET)
    ): Preset =
        Preset(
            id = UUID.randomUUID(),
            utilityId = utilityId,
            key = key,
            description = "RS256 token for the staging gateway",
            options = linkedMapOf("mode" to "BUILD", "algorithm" to "RS256", "expiresIn" to "3600"),
            secrets = secrets,
            inputText = "{\"iss\":\"https://auth.example.com\"}",
            secondaryText = "second \uD83D\uDE00",
            charset = "UTF-8",
            autoRun = true,
            createdAt = Instant.parse("2026-11-27T21:30:00.123456Z"),
            modifiedAt = Instant.parse("2026-11-28T08:15:30.654321Z"),
            lastUsedAt = null
        )

    private fun protection(connection: Connection): DbSecretProtectionService {
        SessionSchema().apply(connection)
        return DbSecretProtectionService(
            connection,
            sleeper = BackOffSleeper { },
            tables = listOf(SecretTable.CONFIGURATION, SecretTable("utility_preset_secret"))
        )
    }

    private fun secretRows(connection: Connection): List<SecretRow> =
        connection.createStatement().use { statement ->
            statement.executeQuery(
                "SELECT CAST(configuration_id AS VARCHAR), secret_role, protection, secret_format, secret_bytes " +
                    "FROM utility_preset_secret ORDER BY configuration_id, secret_role"
            ).use { rows ->
                val values = ArrayList<SecretRow>()
                while (rows.next()) {
                    values.add(
                        SecretRow(
                            UUID.fromString(rows.getString(1)),
                            rows.getString(2),
                            rows.getString(3),
                            rows.getString(4),
                            rows.getBytes(5)
                        )
                    )
                }
                values
            }
        }

    private fun optionsJson(connection: Connection): String =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT string_agg(options_json, ' ') FROM utility_preset").use { rows ->
                rows.next()
                rows.getString(1)
            }
        }

    private fun presetRowText(connection: Connection): String =
        connection.createStatement().use { statement ->
            statement.executeQuery(
                "SELECT string_agg(concat_ws('|', utility_id, preset_key, preset_key_folded, description, " +
                    "options_json, input_text, secondary_text, charset), ' ') FROM utility_preset"
            ).use { rows ->
                rows.next()
                rows.getString(1)
            }
        }

    private fun withDatabase(block: (Connection) -> Unit) {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use(block)
    }

    private class SecretRow(
        val ownerId: UUID,
        val role: String,
        val protection: String,
        val format: String,
        val bytes: ByteArray
    )

    companion object {
        private const val ONE_MIB = 1024 * 1024
        private const val KEY_SECRET = "-----BEGIN PRIVATE KEY-----\nMIIEvQ\n-----END PRIVATE KEY-----"
        private const val INPUT_SECRET = "hunter2 \u00E9"
        private const val UNICODE_KEY = "\u041A\u043B\u044E\u0447 \u6771\u4EAC \uD83D\uDD11 \u00C9t\u00E9"
        private val RENAMED_AT: Instant = Instant.parse("2027-02-03T04:05:06.123456Z")
        private const val LEGACY_SESSION_TAB =
            "CREATE TABLE session_tab (ordinal INTEGER PRIMARY KEY, utility_id VARCHAR NOT NULL, " +
                "title VARCHAR NOT NULL, options_json VARCHAR NOT NULL, content_kind VARCHAR NOT NULL, " +
                "content_text VARCHAR, original_bytes BIGINT, charset VARCHAR NOT NULL, line_ending VARCHAR NOT NULL)"
    }
}
