package com.sk.cryptoutils.persist.store

import java.nio.file.Path
import java.sql.Connection
import kotlin.io.path.createTempDirectory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class UiSettingsStoreTest {

    @Test
    fun loadReturnsDefaultsWhenNothingPersisted() {
        withConnection { connection ->
            val settings = UiSettingsStore(connection).load()
            assertEquals(UiSettings.DEFAULT, settings)
            assertEquals("system", settings.themeKey)
            assertFalse(settings.hasWindowBounds)
            assertFalse(settings.windowMaximized)
            assertNull(settings.lastToolWindowId)
            assertFalse(settings.wordWrap)
            assertTrue(settings.showLogPanel)
        }
    }

    @Test
    fun savingSettingsAgainReplacesSingleRow() {
        withConnection { connection ->
            val store = UiSettingsStore(connection)
            store.save(UiSettings(themeKey = "dark", windowMaximized = true))
            store.save(UiSettings(themeKey = "light", windowMaximized = false))

            val settings = store.load()
            assertEquals("light", settings.themeKey)
            assertFalse(settings.windowMaximized)
        }
    }

    @Test
    fun granularSaversPreserveOtherFields() {
        withConnection { connection ->
            val store = UiSettingsStore(connection)
            store.saveWindowBounds(10, 20, 800, 600)
            store.saveTheme("dark")
            store.saveLastToolWindowId("hash-tool")
            store.saveWordWrap(true)
            store.saveShowLogPanel(false)
            store.saveWindowMaximized(true)

            val settings = store.load()
            assertEquals("dark", settings.themeKey)
            assertEquals(10, settings.windowX)
            assertEquals(20, settings.windowY)
            assertEquals(800, settings.windowWidth)
            assertEquals(600, settings.windowHeight)
            assertTrue(settings.hasWindowBounds)
            assertTrue(settings.windowMaximized)
            assertEquals("hash-tool", settings.lastToolWindowId)
            assertTrue(settings.wordWrap)
            assertFalse(settings.showLogPanel)
        }
    }

    @Test
    fun clearingLastToolWindowPersistsNull() {
        withConnection { connection ->
            val store = UiSettingsStore(connection)
            store.saveLastToolWindowId("hash-tool")
            store.saveLastToolWindowId(null)

            assertNull(store.load().lastToolWindowId)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("settingsExamples")
    fun savedSettingsRoundTrip(label: String, original: UiSettings) {
        withConnection { connection ->
            val store = UiSettingsStore(connection)
            store.save(original)
            assertEquals(original, store.load())
        }
    }

    private fun withConnection(block: (Connection) -> Unit) {
        val location = StorageDirectory.locationIn(tempDirectory())
        val bootstrap = DatabaseBootstrap(appVersion = "test")
        bootstrap.open(location).connection.use(block)
    }

    private fun tempDirectory(): Path =
        createTempDirectory("crypto-utils-ui-store").resolve("store")

    companion object {
        @JvmStatic
        fun settingsExamples(): List<org.junit.jupiter.params.provider.Arguments> =
            listOf(
                example("defaults", UiSettings.DEFAULT),
                example("light-no-bounds", UiSettings(themeKey = "light")),
                example(
                    "dark-with-bounds",
                    UiSettings(
                        themeKey = "dark",
                        windowX = 0,
                        windowY = 0,
                        windowWidth = 1280,
                        windowHeight = 720,
                        windowMaximized = false,
                        lastToolWindowId = "jwt-tool",
                        wordWrap = true,
                        showLogPanel = false
                    )
                ),
                example(
                    "maximized-negative-origin",
                    UiSettings(
                        themeKey = "system",
                        windowX = -8,
                        windowY = -8,
                        windowWidth = 1920,
                        windowHeight = 1080,
                        windowMaximized = true,
                        lastToolWindowId = "symmetric-tool",
                        wordWrap = false,
                        showLogPanel = true
                    )
                )
            )

        private fun example(
            label: String,
            settings: UiSettings
        ): org.junit.jupiter.params.provider.Arguments =
            org.junit.jupiter.params.provider.Arguments.of(label, settings)
    }
}
