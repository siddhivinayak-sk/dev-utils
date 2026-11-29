package com.sk.devutils.ui.settings

import com.formdev.flatlaf.FlatLaf
import com.formdev.flatlaf.FlatLightLaf
import com.formdev.flatlaf.util.UIScale
import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.persist.PersistedAppearance
import com.sk.devutils.persist.SessionService
import java.awt.Font
import java.awt.font.TextAttribute
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.swing.LookAndFeel
import javax.swing.SwingUtilities

data class EditorAppearance(
    val font: Font,
    val ligatures: Boolean,
    val syntaxScheme: SyntaxSchemeEntry,
    val darkTheme: Boolean
)

fun interface EditorAppearanceListener {
    fun editorAppearanceChanged(appearance: EditorAppearance)
}

fun interface AppearanceListener {
    fun appearanceChanged(settings: AppearanceSettings)
}

class AppearanceService(
    private val sessionService: SessionService,
    private val detector: SystemThemeDetector = SystemThemeDetector()
) {

    @Volatile
    private var settings: AppearanceSettings = AppearanceSettings.DEFAULT

    @Volatile
    private var applied: AppliedAppearance? = null

    @Volatile
    private var persisted: AppearanceSettings? = null

    private val editorListeners = CopyOnWriteArrayList<EditorAppearanceListener>()
    private val appearanceListeners = CopyOnWriteArrayList<AppearanceListener>()
    private val pendingPersist = AtomicReference<AppearanceSettings?>()
    private val persistExecutor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, PERSIST_THREAD_NAME).apply { isDaemon = true }
    }

    fun current(): AppearanceSettings = settings

    fun persistedAppearance(): PersistedAppearance = AppearanceCodec.encode(settings)

    fun restore(): AppearanceSettings {
        BundledFonts.ensureRegistered()
        val stored = AppearanceCodec.decode(sessionService.load().state.appearance)
        persisted = stored
        settings = stored
        if (stored.theme == ThemeChoice.FollowSystem) detector.detectDark()
        runOnEdtAndWait { applyOnEdt(stored, persist = false) }
        return settings
    }

    fun apply(next: AppearanceSettings) {
        settings = next
        runOnEdt { applyOnEdt(next, persist = true) }
    }

    fun update(transform: (AppearanceSettings) -> AppearanceSettings) {
        apply(transform(settings))
    }

    fun editorAppearance(): EditorAppearance =
        editorAppearanceFor(applied ?: appliedFor(settings))

    fun addEditorListener(listener: EditorAppearanceListener): AutoCloseable {
        editorListeners.add(listener)
        return AutoCloseable { editorListeners.remove(listener) }
    }

    fun addAppearanceListener(listener: AppearanceListener): AutoCloseable {
        appearanceListeners.add(listener)
        return AutoCloseable { appearanceListeners.remove(listener) }
    }

    fun shutdown() {
        detector.shutdown()
        persistExecutor.shutdown()
        try {
            if (!persistExecutor.awaitTermination(SHUTDOWN_WAIT_MILLIS, TimeUnit.MILLISECONDS)) {
                AppLogger.warn("Appearance settings persistence did not finish before shutdown")
            }
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun applyOnEdt(requested: AppearanceSettings, persist: Boolean) {
        val next = appliedFor(requested)
        val effective = next.settings
        val plan = AppearancePlan.between(applied, next)
        if (plan.changeZoom) UIScale.setZoomFactor(effective.density.zoomFactor)
        if (plan.resetLookAndFeel) installLookAndFeel(next)
        if (plan.refreshWindows) FlatLaf.updateUI()
        applied = next
        settings = effective
        if (plan.watchSystemTheme) detector.startWatching(::systemThemeChanged) else detector.stopWatching()
        if (plan.notifyEditors) notifyEditors(editorAppearanceFor(next))
        if (plan.changesAnything) notifyAppearance(effective)
        if (persist && effective != persisted) schedulePersist(effective)
    }

    private fun appliedFor(requested: AppearanceSettings): AppliedAppearance {
        val systemDark = detector.lastKnownDark ?: SystemThemeRules.FALLBACK_DARK
        val theme = ThemeCatalog.resolve(requested.theme, systemDark)
        val effective = if (theme.choice == requested.theme) requested else requested.copy(theme = theme.choice)
        return AppliedAppearance(effective, theme)
    }

    private fun installLookAndFeel(next: AppliedAppearance) {
        FlatLaf.setPreferredFontFamily(next.settings.uiFontFamily.ifBlank { null })
        FlatLaf.setGlobalExtraDefaults(next.extraDefaults)
        val lookAndFeel = instantiate(next.theme.lafClassName)
        if (lookAndFeel == null || !FlatLaf.setup(lookAndFeel)) {
            AppLogger.warn("Theme ${next.theme.choice.key} could not be installed; using the light theme")
            FlatLaf.setup(FlatLightLaf())
        }
    }

    private fun instantiate(className: String): LookAndFeel? =
        try {
            Class.forName(className).getDeclaredConstructor().newInstance() as? LookAndFeel
        } catch (failure: ReflectiveOperationException) {
            null
        } catch (failure: LinkageError) {
            null
        }

    private fun editorAppearanceFor(appearance: AppliedAppearance): EditorAppearance {
        val current = appearance.settings
        val unscaled = Font(current.editorFontFamily, Font.PLAIN, current.editorFontSize)
        val factor = UIScale.computeFontScaleFactor(unscaled) * UIScale.getZoomFactor()
        val base = unscaled.deriveFont(Math.round(current.editorFontSize * factor).toFloat().coerceAtLeast(1f))
        val font = if (current.ligatures) base.deriveFont(LIGATURE_ATTRIBUTES) else base
        return EditorAppearance(font, current.ligatures, appearance.syntaxScheme, appearance.theme.dark)
    }

    private fun systemThemeChanged(dark: Boolean) {
        SwingUtilities.invokeLater {
            if (settings.theme == ThemeChoice.FollowSystem && applied?.theme?.dark != dark) {
                applyOnEdt(settings, persist = false)
            }
        }
    }

    private fun notifyEditors(appearance: EditorAppearance) {
        editorListeners.forEach { listener ->
            try {
                listener.editorAppearanceChanged(appearance)
            } catch (failure: RuntimeException) {
                AppLogger.warn("Editor appearance listener failed (${failure.javaClass.simpleName})")
            }
        }
    }

    private fun notifyAppearance(current: AppearanceSettings) {
        appearanceListeners.forEach { listener ->
            try {
                listener.appearanceChanged(current)
            } catch (failure: RuntimeException) {
                AppLogger.warn("Appearance listener failed (${failure.javaClass.simpleName})")
            }
        }
    }

    private fun schedulePersist(value: AppearanceSettings) {
        persisted = value
        if (pendingPersist.getAndSet(value) == null) {
            persistExecutor.execute { flushPersist() }
        }
    }

    private fun flushPersist() {
        val value = pendingPersist.getAndSet(null) ?: return
        val encoded = AppearanceCodec.encode(value)
        if (!sessionService.update { state -> state.copy(appearance = encoded) }) {
            AppLogger.warn("Appearance settings could not be persisted")
        }
    }

    private fun runOnEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
    }

    private fun runOnEdtAndWait(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            block()
            return
        }
        try {
            SwingUtilities.invokeAndWait(block)
        } catch (failure: InvocationTargetException) {
            AppLogger.error("Appearance settings could not be applied", failure.targetException ?: failure)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private companion object {
        const val PERSIST_THREAD_NAME = "dev-utils-appearance-persist"
        const val SHUTDOWN_WAIT_MILLIS = 2_000L
        val LIGATURE_ATTRIBUTES: Map<TextAttribute, Any> = mapOf(TextAttribute.LIGATURES to TextAttribute.LIGATURES_ON)
    }
}
