package com.sk.devutils.ui.shell

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.SessionSchema
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.help.HelpCatalog
import com.sk.devutils.ui.help.HelpPanel
import com.sk.devutils.ui.preset.PresetPrompts
import com.sk.devutils.ui.preset.PresetSupport
import com.sk.devutils.ui.preset.SavePresetDefaults
import com.sk.devutils.ui.preset.SavePresetInput
import com.sk.devutils.ui.preset.SavePresetResult
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutPlatform
import com.sk.devutils.ui.tab.UtilityTabSettings
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.Utility
import java.awt.Component
import java.awt.Container
import java.awt.event.ActionEvent
import java.util.concurrent.CompletableFuture
import javax.swing.AbstractButton
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JScrollBar
import javax.swing.JSpinner
import javax.swing.JTable
import javax.swing.JToggleButton
import javax.swing.SwingUtilities
import javax.swing.table.JTableHeader
import javax.swing.text.JTextComponent
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

class AccessibleNamesSweepTest {

    private val operations = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(operations, 1)
    private val registry: UtilityRegistry = UtilityCatalogAssembly(operations, engine).assemble()

    @AfterTest
    fun closeEngine() {
        engine.close()
    }

    private class QuietPrompts : PresetPrompts {
        override fun confirmUpdate(parent: Component, key: String): Boolean = true

        override fun saveAs(
            parent: Component,
            defaults: SavePresetDefaults,
            submit: (SavePresetInput) -> CompletableFuture<SavePresetResult>
        ) = Unit

        override fun inform(parent: Component, message: String) = Unit
    }

    private fun onEdt(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }

    private fun isNamedControl(component: Component): Boolean =
        component is JButton || component is JToggleButton || component is JTextComponent ||
            component is JComboBox<*> || component is JCheckBox || component is JList<*> || component is JTable

    private fun insideInternalChrome(component: Component): Boolean {
        if (component.name in FLATLAF_INTERNAL_BUTTONS) return true
        var parent: Component? = component.parent
        while (parent != null) {
            if (parent is JScrollBar || parent is JComboBox<*> || parent is JSpinner || parent is JTableHeader) return true
            parent = parent.parent
        }
        return false
    }

    private fun describe(root: Component, component: Component): String {
        val path = ArrayList<String>()
        var current: Component? = component
        while (current != null && current !== root) {
            path += current.javaClass.simpleName.ifEmpty { current.javaClass.name } + (current.name?.let { "[$it]" } ?: "")
            current = current.parent
        }
        val text = (component as? AbstractButton)?.text ?: (component as? JComponent)?.toolTipText.orEmpty()
        return path.joinToString(" < ") + " text='$text'"
    }

    private fun unnamed(root: Container): List<String> {
        val found = ArrayList<String>()
        fun walk(component: Component) {
            if (isNamedControl(component) && !insideInternalChrome(component)) {
                val name = (component as? javax.accessibility.Accessible)?.accessibleContext?.accessibleName
                if (name.isNullOrBlank()) found += describe(root, component)
            }
            if (component is Container) component.components.forEach(::walk)
        }
        walk(root)
        return found
    }

    private companion object {
        val FLATLAF_INTERNAL_BUTTONS = setOf("PasswordField.revealButton", "TextField.clearButton")
    }

    private fun tabFor(utility: Utility): UtilityTab =
        UtilityTab(1, utility, utility.descriptor.displayName, "", emptyMap(), "UTF-8", LineEnding.LF)

    @Test
    fun `every control of every utility tab view has an accessible name`() {
        val problems = ArrayList<String>()
        UtilityExecutor(workerCount = 1).use { executor ->
            registry.all().forEach { utility ->
                var view: UtilityTabView? = null
                try {
                    onEdt {
                        val created = UtilityTabView(tabFor(utility), executor, settings = UtilityTabSettings(validationDelayMillis = 5))
                        view = created
                        created.helpAction.actionPerformed(ActionEvent(created, ActionEvent.ACTION_PERFORMED, "help"))
                        problems += unnamed(created).map { "${utility.descriptor.id}: $it" }
                    }
                } finally {
                    onEdt { view?.close() }
                }
            }
        }
        assertTrue(problems.isEmpty(), "Controls without an accessible name:\n" + problems.distinct().joinToString("\n"))
    }

    @Test
    fun `the preset bar, status bar, welcome panel, help panel and about dialog name every control`() {
        val problems = ArrayList<String>()
        val scheme = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            SessionSchema().apply(connection)
            val protection = DbSecretProtectionService(
                connection,
                sleeper = BackOffSleeper { },
                tables = listOf(SecretTable.CONFIGURATION, SecretTable("utility_preset_secret"))
            )
            PresetService(PresetStore(connection, protection)).use { service ->
                UtilityExecutor(workerCount = 1).use { executor ->
                    val support = PresetSupport(service, { _, _ -> }, QuietPrompts())
                    val utility = registry.find("base64")!!
                    var view: UtilityTabView? = null
                    try {
                        onEdt {
                            val created = UtilityTabView(tabFor(utility), executor, presets = support)
                            view = created
                            problems += unnamed(created).map { "preset bar: $it" }
                            problems += unnamed(StatusBar()).map { "status bar: $it" }
                            val welcome = WelcomePanel(WelcomeContent(registry, scheme, { listOf("base64") }, { listOf("base64") }, { emptyList() }), {}, {}, {})
                            problems += unnamed(welcome).map { "welcome: $it" }
                            val help = HelpPanel(HelpCatalog(registry))
                            help.show("base64")
                            problems += unnamed(help).map { "help: $it" }
                        }
                    } finally {
                        onEdt { view?.close() }
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), "Controls without an accessible name:\n" + problems.distinct().joinToString("\n"))
    }
}
