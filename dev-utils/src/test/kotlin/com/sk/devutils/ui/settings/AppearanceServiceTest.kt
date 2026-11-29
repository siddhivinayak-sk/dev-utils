package com.sk.devutils.ui.settings

import com.formdev.flatlaf.FlatDarkLaf
import com.formdev.flatlaf.FlatLaf
import com.formdev.flatlaf.FlatLightLaf
import com.formdev.flatlaf.util.UIScale
import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.persist.SessionService
import java.sql.Connection
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.LookAndFeel
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach

class AppearanceServiceTest {

    private var originalLookAndFeel: LookAndFeel? = null

    @BeforeEach
    fun rememberLookAndFeel() {
        onEdt { originalLookAndFeel = UIManager.getLookAndFeel() }
    }

    @AfterEach
    fun restoreLookAndFeel() {
        onEdt {
            FlatLaf.setGlobalExtraDefaults(null)
            FlatLaf.setPreferredFontFamily(null)
            UIScale.setZoomFactor(1f)
            originalLookAndFeel?.let { UIManager.setLookAndFeel(it) }
        }
    }

    @Test
    fun appliedSettingsPersistAndAreRestoredAtNextStart() {
        val location = newLocation()
        open(location).use { connection ->
            val service = AppearanceService(SessionService(connection), detector(dark = false))
            service.apply(sample)
            onEdt { }
            assertEquals(sample, service.current())
            assertEquals(FlatDarkLaf::class.java.name, installedLookAndFeel())
            assertEquals(1.1f, UIScale.getZoomFactor(), 0.001f)
            service.shutdown()
            assertEquals(AppearanceCodec.encode(sample), SessionService(connection).load().state.appearance)
        }
        open(location).use { connection ->
            val service = AppearanceService(SessionService(connection), detector(dark = false))
            try {
                assertEquals(sample, service.restore())
                val editor = service.editorAppearance()
                assertEquals("monokai", editor.syntaxScheme.id)
                assertTrue(editor.darkTheme)
                assertTrue(editor.ligatures)
            } finally {
                service.shutdown()
            }
        }
    }

    @Test
    fun unknownIntelliJThemeIsAppliedAndPersistedAsLight() {
        open(newLocation()).use { connection ->
            val sessions = SessionService(connection)
            val service = AppearanceService(sessions, detector(dark = true))
            service.apply(AppearanceSettings.DEFAULT.copy(theme = ThemeChoice.IntelliJTheme("MissingTheme")))
            onEdt { }
            service.shutdown()
            assertEquals(ThemeChoice.Light, service.current().theme)
            assertEquals(FlatLightLaf::class.java.name, installedLookAndFeel())
            val stored = sessions.load().state.appearance.value(AppearanceCodec.KEY_THEME)
            assertEquals(ThemeChoice.Light.key, stored)
        }
    }

    @Test
    fun followSystemRestoreUsesTheDetectedDarkPreference() {
        open(newLocation()).use { connection ->
            val sessions = SessionService(connection)
            assertTrue(sessions.update { it.copy(appearance = AppearanceCodec.encode(AppearanceSettings.DEFAULT)) })
            val service = AppearanceService(sessions, detector(dark = true))
            try {
                val restored = service.restore()
                assertEquals(ThemeChoice.FollowSystem, restored.theme)
                val editor = service.editorAppearance()
                assertTrue(editor.darkTheme)
                assertEquals(SyntaxSchemes.DARK_DEFAULT_ID, editor.syntaxScheme.id)
                assertEquals(FlatDarkLaf::class.java.name, installedLookAndFeel())
            } finally {
                service.shutdown()
            }
        }
    }

    @Test
    fun editorOnlyChangeNotifiesListenersAndPersists() {
        open(newLocation()).use { connection ->
            val sessions = SessionService(connection)
            val service = AppearanceService(sessions, detector(dark = false))
            val light = AppearanceSettings.DEFAULT.copy(theme = ThemeChoice.Light)
            service.apply(light)
            onEdt { }
            val editors = CopyOnWriteArrayList<EditorAppearance>()
            val appearances = CopyOnWriteArrayList<AppearanceSettings>()
            service.addEditorListener { editors.add(it) }
            service.addAppearanceListener { appearances.add(it) }
            service.update { it.copy(ligatures = true) }
            onEdt { }
            service.shutdown()
            assertEquals(listOf(true), editors.map { it.ligatures })
            assertEquals(listOf(light.copy(ligatures = true)), appearances)
            assertEquals("true", sessions.load().state.appearance.value(AppearanceCodec.KEY_LIGATURES))
        }
    }

    private fun detector(dark: Boolean): SystemThemeDetector =
        SystemThemeDetector(
            listOf(ThemeProbe.MAC_DEFAULTS),
            { CommandOutput(0, if (dark) "Dark" else "Light") },
            pollMillis = 1_000
        )

    private fun installedLookAndFeel(): String? = UIManager.getLookAndFeel()?.javaClass?.name

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    private fun open(location: DatabaseLocation): Connection =
        DatabaseBootstrap(appVersion = "test").open(location).connection

    private fun newLocation(): DatabaseLocation =
        StorageDirectory.locationIn(createTempDirectory("dev-utils-appearance").resolve("store"))

    companion object {

        private val sample = AppearanceSettings(
            theme = ThemeChoice.Dark,
            uiFontFamily = "",
            uiFontSize = 14,
            editorFontFamily = "Monospaced",
            editorFontSize = 15,
            accentColor = "#3366FF",
            syntaxScheme = "idea",
            ligatures = true,
            density = Density(Compactness.COMPACT, 110),
            darkSyntaxScheme = "monokai"
        )

        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
