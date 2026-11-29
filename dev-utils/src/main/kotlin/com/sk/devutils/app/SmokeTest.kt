package com.sk.devutils.app

import com.formdev.flatlaf.FlatLaf
import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.app.VersionInfo
import com.sk.cryptoutils.persist.store.BootstrapResult
import com.sk.cryptoutils.persist.store.ConfigurationStoreFactory
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.OpenOutcome
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.catalog.StarIcon
import com.sk.devutils.ui.settings.AppearanceSettings
import com.sk.devutils.ui.settings.SyntaxSchemes
import com.sk.devutils.ui.settings.SystemThemeRules
import com.sk.devutils.ui.settings.ThemeCatalog
import com.sk.devutils.util.convert.ImageConvertCodecs
import java.awt.HeadlessException
import java.awt.image.BufferedImage
import java.io.PrintStream
import java.lang.reflect.InvocationTargetException
import java.nio.file.Path
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.LookAndFeel
import javax.swing.SwingUtilities
import javax.swing.UIManager
import org.fife.ui.rsyntaxtextarea.Theme

object SmokeTest {

    const val DATA_DIR_ENV: String = "DEV_UTILS_DATA_DIR"

    const val EXIT_SUCCESS: Int = 0

    const val EXIT_STEP_FAILED: Int = 70

    fun run(): Int = SmokeTestRunner().run()
}

internal class SmokeStep(
    val name: String,
    val failureCode: Int = SmokeTest.EXIT_STEP_FAILED,
    val action: (SmokeSession) -> Unit
)

internal class SmokeStepFailure(val exitCode: Int, override val cause: Throwable) :
    RuntimeException(cause.message, cause)

internal class SmokeSession(private val environment: (String) -> String?) : AutoCloseable {

    private val resources = ArrayList<AutoCloseable>()

    val location: DatabaseLocation by lazy {
        val override = environment(SmokeTest.DATA_DIR_ENV)?.takeIf { it.isNotBlank() }
        if (override == null) StorageDirectory.defaultLocation() else StorageDirectory.locationIn(Path.of(override))
    }

    var bootstrap: BootstrapResult? = null

    var loggerReady: Boolean = false

    fun register(resource: AutoCloseable) {
        resources.add(resource)
    }

    override fun close() {
        resources.asReversed().forEach { resource -> runCatching { resource.close() } }
        resources.clear()
        bootstrap = null
        loggerReady = false
    }
}

internal class SmokeTestRunner(
    private val environment: (String) -> String? = System::getenv,
    private val stderr: PrintStream = System.err,
    private val steps: List<SmokeStep> = SmokeSteps.defaults()
) {

    fun run(): Int =
        SmokeSession(environment).use { session ->
            for (step in steps) {
                val code = attempt(step, session)
                if (code != SmokeTest.EXIT_SUCCESS) return@use code
            }
            if (session.loggerReady) AppLogger.info("component=smoke-test outcome=passed steps=${steps.size}")
            SmokeTest.EXIT_SUCCESS
        }

    private fun attempt(step: SmokeStep, session: SmokeSession): Int =
        try {
            step.action(session)
            SmokeTest.EXIT_SUCCESS
        } catch (failure: Throwable) {
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            val cause = (failure as? SmokeStepFailure)?.cause ?: failure
            val code = when (failure) {
                is SmokeStepFailure -> failure.exitCode
                is HeadlessException -> StartupFailureKind.HEADLESS.exitCode
                else -> step.failureCode
            }
            stderr.println("step=${step.name} cause=${cause.javaClass.name}: ${cause.message.orEmpty()}")
            stderr.flush()
            if (session.loggerReady) {
                AppLogger.error(
                    "component=smoke-test step=${step.name} outcome=failed exit=$code " +
                        "error=${StartupFailure.causeChain(cause)}",
                    cause
                )
            }
            code
        }
}

internal object SmokeSteps {

    const val LOOK_AND_FEEL: String = "look-and-feel"
    const val RESOURCES: String = "resources"
    const val CONFIGURATION_STORE: String = "configuration-store"
    const val DUCKDB_NATIVE: String = "duckdb-native"
    const val WEBP_NATIVE: String = "webp-native"

    private val REQUIRED_MESSAGE_KEYS = listOf("shell.title", "startup.error.title")
    private val REQUIRED_UI_ICONS = listOf("OptionPane.errorIcon", "OptionPane.warningIcon")
    private const val PROBE_QUERY = "SELECT 1"

    fun defaults(storeFactory: ConfigurationStoreFactory = ConfigurationStoreFactory()): List<SmokeStep> = listOf(
        SmokeStep(LOOK_AND_FEEL) { installLookAndFeel() },
        SmokeStep(RESOURCES) { loadResources() },
        SmokeStep(CONFIGURATION_STORE) { session -> openConfigurationStore(session, storeFactory) },
        SmokeStep(DUCKDB_NATIVE, StartupFailureKind.DATABASE_FAILED.exitCode) { session -> probeDuckDb(session) },
        SmokeStep(WEBP_NATIVE) { probeWebp() }
    )

    private fun installLookAndFeel() {
        val theme = ThemeCatalog.resolve(AppearanceSettings.DEFAULT.theme, SystemThemeRules.FALLBACK_DARK)
        onEventThread {
            val lookAndFeel = Class.forName(theme.lafClassName).getDeclaredConstructor().newInstance() as? LookAndFeel
                ?: throw IllegalStateException("${theme.lafClassName} is not a look and feel")
            check(FlatLaf.setup(lookAndFeel)) { "FlatLaf could not install ${theme.lafClassName}" }
        }
    }

    private fun loadResources() {
        REQUIRED_MESSAGE_KEYS.forEach { key ->
            check(Messages.contains(key)) { "Message bundle ${Messages.BUNDLE_BASE_NAME} has no key $key" }
        }
        onEventThread {
            val icons = REQUIRED_UI_ICONS.map { key ->
                key to (UIManager.getIcon(key) ?: throw IllegalStateException("Look and feel provides no icon $key"))
            } + ("StarIcon" to StarIcon())
            val host = JLabel()
            icons.forEach { (name, icon) -> paint(name, icon, host) }
        }
        SyntaxSchemes.entries.forEach { scheme ->
            val path = scheme.resourcePath ?: return@forEach
            val stream = SmokeSteps::class.java.getResourceAsStream(path)
                ?: throw IllegalStateException("Syntax theme ${scheme.id} is not bundled at $path")
            stream.use { Theme.load(it) }
        }
    }

    private fun paint(name: String, icon: Icon, host: JLabel) {
        check(icon.iconWidth > 0 && icon.iconHeight > 0) { "Icon $name has no size" }
        val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            icon.paintIcon(host, graphics, 0, 0)
        } finally {
            graphics.dispose()
        }
    }

    private fun openConfigurationStore(session: SmokeSession, storeFactory: ConfigurationStoreFactory) {
        val location = session.location
        StorageDirectory.prepare(location.directory)
        AppLogger.init(location.directory)
        session.register(AutoCloseable { AppLogger.shutdown() })
        session.loggerReady = true
        AppLogger.info(
            "component=smoke-test stage=start version=${VersionInfo.applicationVersion} " +
                "directory=${location.directory.toAbsolutePath()}"
        )
        when (val outcome = storeFactory.open(location)) {
            is OpenOutcome.Opened -> {
                session.register(outcome.store)
                session.bootstrap = outcome.bootstrap
            }
            is OpenOutcome.NativeLibraryUnavailable -> throw storeFailure(outcome, location, outcome.cause)
            is OpenOutcome.Failed -> throw storeFailure(outcome, location, outcome.cause)
            is OpenOutcome.LockConflict -> throw storeFailure(outcome, location, IllegalStateException(outcome.message))
            is OpenOutcome.Corrupt -> throw storeFailure(outcome, location, IllegalStateException(outcome.message))
        }
    }

    private fun storeFailure(outcome: OpenOutcome, location: DatabaseLocation, cause: Throwable): SmokeStepFailure =
        SmokeStepFailure(StartupFailure.database(outcome, location).exitCode, cause)

    private fun probeDuckDb(session: SmokeSession) {
        val connection = session.bootstrap?.connection
            ?: throw IllegalStateException("The configuration store is not open")
        connection.createStatement().use { statement ->
            statement.executeQuery(PROBE_QUERY).use { result ->
                check(result.next() && result.getInt(1) == 1) { "DuckDB probe query returned no result" }
            }
        }
    }

    private fun probeWebp() {
        if (ImageConvertCodecs.webpNativeAvailable()) return
        throw ImageConvertCodecs.webpNativeFailure() ?: IllegalStateException("The webp-imageio writer is unavailable")
    }

    private fun onEventThread(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            block()
            return
        }
        try {
            SwingUtilities.invokeAndWait(block)
        } catch (failure: InvocationTargetException) {
            throw failure.targetException ?: failure
        }
    }
}
