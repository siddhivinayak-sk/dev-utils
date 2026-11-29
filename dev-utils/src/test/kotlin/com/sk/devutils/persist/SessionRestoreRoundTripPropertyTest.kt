package com.sk.devutils.persist

import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.StorageDirectory
import java.sql.Connection
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 14: Session state restore round-trip (Validates: Requirements 4.2, 4.3, 4.4)")
class SessionRestoreRoundTripPropertyTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun persistThenLoadReproducesCappedState(case: RoundTripCase) {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            assertTrue(service.save(case.state))
            val restore = service.load()
            assertEquals(RestoreOutcome.RESTORED, restore.outcome)
            assertEquals(codec.capState(case.state), restore.state)
            assertEquals(case.expectedTruncated, restore.state.truncatedTabIndices)
            assertTabsWithinCapAreUnchanged(case.state, restore.state)
            assertTabsBeyondCapCarryMarker(case.state, restore.state)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun restoredStateSavesAndLoadsUnchanged(case: RoundTripCase) {
        withConnection { connection ->
            val service = SessionService(connection, policy)
            assertTrue(service.save(case.state))
            val first = service.load().state
            assertTrue(service.save(first))
            assertEquals(first, service.load().state)
        }
    }

    private fun assertTabsWithinCapAreUnchanged(original: SessionState, restored: SessionState) {
        assertEquals(original.tabs.size, restored.tabs.size)
        original.tabs.forEachIndexed { index, tab ->
            val restoredTab = restored.tabs[index]
            assertEquals(tab.utilityId, restoredTab.utilityId)
            assertEquals(tab.title, restoredTab.title)
            assertEquals(tab.options, restoredTab.options)
            assertEquals(tab.charset, restoredTab.charset)
            assertEquals(tab.lineEnding, restoredTab.lineEnding)
            if (!exceedsCap(tab.inputContent)) {
                assertEquals(tab, restoredTab)
            }
        }
    }

    private fun assertTabsBeyondCapCarryMarker(original: SessionState, restored: SessionState) {
        original.tabs.forEachIndexed { index, tab ->
            val content = tab.inputContent
            if (content is TabContent.Stored && exceedsCap(content)) {
                val size = content.text.toByteArray(Charsets.UTF_8).size.toLong()
                assertEquals(TabContent.Truncated(size), restored.tabs[index].inputContent)
            }
        }
    }

    private fun exceedsCap(content: TabContent): Boolean =
        content is TabContent.Stored && content.text.toByteArray(Charsets.UTF_8).size > CAP_BYTES

    private fun withConnection(block: (Connection) -> Unit) {
        val location = StorageDirectory.locationIn(createTempDirectory("dev-utils-roundtrip").resolve("store"))
        DatabaseBootstrap(appVersion = "test").open(location).connection.use(block)
    }

    data class RoundTripCase(val label: String, val state: SessionState, val expectedTruncated: List<Int>) {
        override fun toString(): String = label
    }

    companion object {

        private const val CAP_BYTES: Long = 64
        private val policy = SessionPolicy(maxTabContentBytes = CAP_BYTES)
        private val codec = SessionCodec(CAP_BYTES)
        private val base = policy.emptySession()

        private fun tab(
            title: String,
            text: String,
            utilityId: String = "base64",
            options: Map<String, String> = emptyMap(),
            charset: String = "UTF-8",
            lineEnding: LineEnding = LineEnding.LF
        ): PersistedTab = PersistedTab(utilityId, title, options, TabContent.Stored(text), charset, lineEnding)

        private fun tabs(vararg values: PersistedTab, active: Int = 0): SessionState =
            base.copy(tabs = values.toList(), activeTabIndex = active)

        private fun case(label: String, state: SessionState, vararg truncated: Int): RoundTripCase =
            RoundTripCase(label, state, truncated.toList())

        @JvmStatic
        fun cases(): List<RoundTripCase> = listOf(
            case("default empty session", base),
            case(
                "no open tabs",
                base.copy(tabs = emptyList(), activeTabIndex = SessionState.NO_ACTIVE_TAB)
            ),
            case("single tab with short text", tabs(tab("Base64", "aGVsbG8="))),
            case(
                "many reordered tabs with custom names",
                tabs(
                    tab("Zeta", "3", utilityId = "uuid"),
                    tab("Alpha \"quoted\" & <b>", "1", utilityId = "json-formatter"),
                    tab("Mittel ä ö ü", "2", utilityId = "url-encoder"),
                    tab("Same name", "4", utilityId = "base64"),
                    tab("Same name", "5", utilityId = "base64"),
                    active = 3
                )
            ),
            case("unicode multibyte within cap", tabs(tab("Unicode", "日本語 Ελληνικά \uD83D\uDE00"))),
            case("ascii exactly at cap", tabs(tab("Edge", "a".repeat(64)))),
            case("ascii one byte over cap", tabs(tab("Over", "a".repeat(65))), 0),
            case("two-byte chars exactly at cap", tabs(tab("Latin", "é".repeat(32)))),
            case("three-byte chars just over cap", tabs(tab("Kanji", "日".repeat(22))), 0),
            case("emoji exactly at cap", tabs(tab("Emoji", "\uD83D\uDE00".repeat(16)))),
            case("emoji one code point over cap", tabs(tab("Emoji+", "\uD83D\uDE00".repeat(17))), 0),
            case(
                "mixed stored and truncated tabs",
                tabs(
                    tab("Small", "{}", utilityId = "json-formatter"),
                    tab("Large", "x".repeat(500)),
                    tab("Empty", ""),
                    PersistedTab(
                        "gzip",
                        "Pre-truncated",
                        emptyMap(),
                        TabContent.Truncated(5_000_000),
                        "UTF-8",
                        LineEnding.CR
                    ),
                    tab("Huge", "z".repeat(4096), utilityId = "hash"),
                    active = 1
                ),
                1,
                3,
                4
            ),
            case(
                "varied options maps",
                tabs(
                    tab(
                        "Options",
                        "data",
                        options = linkedMapOf(
                            "indent" to "2",
                            "empty" to "",
                            "quote\"key" to "back\\slash",
                            "ключ" to "значение",
                            "newline" to "a\nb"
                        )
                    ),
                    tab("None", "data", options = emptyMap())
                )
            ),
            case(
                "line endings in content and per tab",
                tabs(
                    tab("LF", "a\nb\n", lineEnding = LineEnding.LF),
                    tab("CRLF", "a\r\nb\r\n", lineEnding = LineEnding.CRLF),
                    tab("CR", "a\rb\r", lineEnding = LineEnding.CR),
                    active = 2
                )
            ),
            case(
                "various charsets",
                tabs(
                    tab("Latin1", "caf\u00e9", charset = "ISO-8859-1"),
                    tab("UTF16", "text", charset = "UTF-16LE"),
                    tab("Windows", "text", charset = "windows-1252")
                )
            ),
            case(
                "window bounds and maximized",
                base.copy(windowBounds = WindowBounds(-8, -8, 1920, 1080), windowMaximized = true)
            ),
            case(
                "window bounds restored size",
                base.copy(windowBounds = WindowBounds(100, 200, 800, 600), windowMaximized = false)
            ),
            case(
                "appearance entries",
                base.copy(
                    appearance = PersistedAppearance(
                        linkedMapOf(
                            "theme" to "intellij:one-dark",
                            "uiFontSize" to "13",
                            "editorFont" to "JetBrains Mono",
                            "syntaxScheme" to "monokai"
                        )
                    )
                )
            ),
            case(
                "favorites recent files and notices",
                base.copy(
                    favorites = listOf("base64", "uuid", "jwt-inspector"),
                    recentFiles = listOf(
                        RecentFile("C:\\data\\ä.json", "UTF-8", Instant.parse("2024-01-02T03:04:05.678901234Z")),
                        RecentFile("/tmp/b.txt", "ISO-8859-1", Instant.EPOCH)
                    ),
                    dismissedSecurityNotices = listOf("jwt-inspector", "magic-decoder")
                )
            ),
            case(
                "recipes with ordered steps",
                base.copy(
                    recipes = listOf(
                        Recipe(
                            "r-1",
                            "Decode then pretty",
                            listOf(
                                PipelineStep("base64", mapOf("mode" to "decode")),
                                PipelineStep("json-formatter", linkedMapOf("indent" to "4", "sortKeys" to "false"))
                            )
                        ),
                        Recipe("r-2", "Без шагов", emptyList()),
                        Recipe("r-3", "Single", listOf(PipelineStep("hash", emptyMap())))
                    )
                )
            )
        )
    }
}
