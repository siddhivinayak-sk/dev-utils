package com.sk.devutils.persist

import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.StorageDirectory
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionServiceTest {

    private val policy = SessionPolicy(maxTabContentBytes = 64)

    @Test
    fun freshStoreStartsWithSingleEmptyTab() {
        withConnection { connection ->
            val restore = SessionService(connection, policy).load()
            assertEquals(RestoreOutcome.FRESH, restore.outcome)
            assertEquals(policy.emptySession(), restore.state)
        }
    }

    @Test
    fun savedStatesRoundTripExactly() {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            for (state in sampleStates()) {
                assertTrue(service.save(state))
                val restore = service.load()
                assertEquals(RestoreOutcome.RESTORED, restore.outcome)
                assertEquals(state, restore.state)
            }
        }
    }

    @Test
    fun stateSurvivesReopeningTheDatabaseFile() {
        val location = newLocation()
        val state = sampleStates().last()
        open(location).use { assertTrue(SessionService(it, policy).save(state)) }
        open(location).use { connection ->
            val restore = SessionService(connection, policy).load()
            assertEquals(RestoreOutcome.RESTORED, restore.outcome)
            assertEquals(state, restore.state)
        }
    }

    @Test
    fun contentBeyondCapIsRestoredAsTruncationMarker() {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            val large = "x".repeat(65)
            val tabs = listOf(
                tab("json-formatter", "Small", TabContent.Stored("{}")),
                tab("base64", "Large", TabContent.Stored(large))
            )
            val state = policy.emptySession().copy(tabs = tabs, activeTabIndex = 1)
            assertTrue(service.save(state))
            val restored = service.load().state
            assertEquals(TabContent.Stored("{}"), restored.tabs[0].inputContent)
            assertEquals(TabContent.Truncated(65), restored.tabs[1].inputContent)
            assertEquals(listOf(1), restored.truncatedTabIndices)
            assertEquals("Large", restored.tabs[1].title)
            assertEquals(1, restored.activeTabIndex)
        }
    }

    @Test
    fun savingAgainReplacesPreviousTabsAndLists() {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            assertTrue(service.save(sampleStates().last()))
            val smaller = policy.emptySession().copy(favorites = listOf("uuid"))
            assertTrue(service.save(smaller))
            assertEquals(smaller, service.load().state)
        }
    }

    @Test
    fun updateTransformsCurrentState() {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            assertTrue(service.save(sampleStates().last()))
            val appearance = PersistedAppearance(mapOf("theme" to "light"))
            assertTrue(service.update { it.copy(appearance = appearance) })
            val restored = service.load().state
            assertEquals(appearance, restored.appearance)
            assertEquals(sampleStates().last().tabs, restored.tabs)
        }
    }

    @Test
    fun unreadableRowFallsBackToSingleEmptyTab() {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            assertTrue(service.save(sampleStates().last()))
            connection.createStatement().use { it.execute("UPDATE session_tab SET line_ending = 'BOGUS'") }
            val restore = service.load()
            assertEquals(RestoreOutcome.FALLBACK, restore.outcome)
            assertEquals(policy.emptySession(), restore.state)
        }
    }

    @Test
    fun inconsistentActiveIndexFallsBackToSingleEmptyTab() {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            assertTrue(service.save(policy.emptySession()))
            connection.createStatement().use { it.execute("UPDATE session_state SET active_tab_index = 7") }
            assertEquals(RestoreOutcome.FALLBACK, service.load().outcome)
        }
    }

    @Test
    fun closedConnectionNeverThrows() {
        val connection = open(newLocation())
        val service = SessionService(connection, policy)
        connection.close()
        val restore = service.load()
        assertEquals(RestoreOutcome.FALLBACK, restore.outcome)
        assertEquals(policy.emptySession(), restore.state)
        assertFalse(service.save(policy.emptySession()))
    }

    @Test
    fun missingSchemaResourceFallsBack() {
        withConnection { connection ->
            val service = SessionService(connection, policy, SessionSchema("/db/missing-schema.sql"))
            assertEquals(RestoreOutcome.FALLBACK, service.load().outcome)
            assertFalse(service.save(policy.emptySession()))
        }
    }

    @Test
    fun failedSaveRollsBackAndKeepsPreviousState() {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            val original = sampleStates().last()
            assertTrue(service.save(original))
            connection.createStatement().use { it.execute("DROP TABLE session_dismissed_notice") }
            assertFalse(service.save(policy.emptySession()))
            SessionSchema().apply(connection)
            assertEquals(original.copy(dismissedSecurityNotices = emptyList()), service.load().state)
        }
    }

    @Test
    fun schemaDefinesEverySessionTable() {
        val statements = SessionSchema().statements()
        val tables = listOf(
            "session_state",
            "session_tab",
            "session_favorite",
            "session_recent_file",
            "session_dismissed_notice",
            "session_recipe",
            "session_recipe_step"
        )
        tables.forEach { table -> assertTrue(statements.any { it.contains("EXISTS $table (") }) }
    }

    @Test
    fun applicationPreferencesSurviveSessionSaves() {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            assertTrue(service.savePreference("updates.suppressAutomaticPopup", "true"))
            assertTrue(service.save(policy.emptySession()))
            assertEquals("true", SessionService(connection, policy).preference("updates.suppressAutomaticPopup"))
        }
        assertFalse(SessionService(null, policy).savePreference("updates.suppressAutomaticPopup", "true"))
    }

    private fun sampleStates(): List<SessionState> {
        val empty = policy.emptySession()
        val closedAll = empty.copy(tabs = emptyList(), activeTabIndex = SessionState.NO_ACTIVE_TAB)
        val multiTab = SessionState(
            windowBounds = WindowBounds(-8, -8, 1920, 1080),
            windowMaximized = true,
            appearance = PersistedAppearance(linkedMapOf("theme" to "intellij:one-dark", "uiFontSize" to "13")),
            tabs = listOf(
                tab("base64", "Base64 \"quoted\"", TabContent.Stored("line1\r\nline2\n日本語 \uD83D\uDE00")).copy(
                    presetId = UUID.fromString("12345678-1234-1234-1234-123456789abc"),
                    secondaryText = "secondary",
                    autoRun = true
                ),
                tab("json-formatter", "JSON", TabContent.Stored(""), mapOf("indent" to "2", "sortKeys" to "true"))
                    .copy(autoRun = false),
                tab("gzip", "Gzip", TabContent.Truncated(5_000_000), lineEnding = LineEnding.CR)
            ),
            activeTabIndex = 2,
            favorites = listOf("base64", "uuid", "base64"),
            recentFiles = listOf(
                RecentFile("C:\\data\\a.json", "UTF-8", Instant.parse("2024-01-02T03:04:05.678901234Z")),
                RecentFile("/tmp/b.txt", "ISO-8859-1", Instant.EPOCH)
            ),
            dismissedSecurityNotices = listOf("jwt-inspector", "magic-decoder"),
            recipes = listOf(
                Recipe(
                    "r-1",
                    "Decode then pretty",
                    listOf(
                        PipelineStep("base64", mapOf("mode" to "decode")),
                        PipelineStep("json-formatter", linkedMapOf("indent" to "4", "sortKeys" to "false"))
                    )
                ),
                Recipe("r-2", "Empty", emptyList()),
                Recipe("r-3", "Single step", listOf(PipelineStep("gzip", emptyMap())))
            )
        )
        return listOf(empty, closedAll, multiTab)
    }

    private fun tab(
        utilityId: String,
        title: String,
        content: TabContent,
        options: Map<String, String> = emptyMap(),
        lineEnding: LineEnding = LineEnding.CRLF
    ): PersistedTab = PersistedTab(utilityId, title, options, content, "UTF-8", lineEnding)

    private fun withConnection(block: (Connection) -> Unit) {
        open(newLocation()).use(block)
    }

    private fun open(location: DatabaseLocation): Connection =
        DatabaseBootstrap(appVersion = "test").open(location).connection

    private fun newLocation(): DatabaseLocation =
        StorageDirectory.locationIn(createTempDirectory("dev-utils-session").resolve("store"))
}
