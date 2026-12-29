package com.sk.devutils.ui.shell

import com.formdev.flatlaf.FlatLightLaf
import com.formdev.flatlaf.FlatDarkLaf
import com.formdev.flatlaf.util.UIScale
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.SessionService
import com.sk.devutils.ui.pipeline.OutputForwarder
import com.sk.devutils.ui.tab.UtilityTabView
import java.awt.Component
import java.awt.Container
import java.awt.FlowLayout
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.AbstractButton
import javax.swing.JButton
import javax.swing.JFrame
import javax.swing.JToolBar
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir

class UtilityScreenReviewTest {
    @TempDir
    lateinit var root: Path

    private fun components(component: Component): List<Component> =
        listOf(component) + if (component is Container) component.components.flatMap(::components) else emptyList()

    private fun capture(view: UtilityTabView, file: Path) {
        val image = BufferedImage(view.width, view.height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            view.printAll(graphics)
        } finally {
            graphics.dispose()
        }
        ImageIO.write(image, "png", file.toFile())
    }

    private fun inspectActions(view: UtilityTabView, id: String, problems: MutableList<String>) {
        val scope = "$id (${view.width}px)"
        components(view).filterIsInstance<Container>().filter {
            it.isShowing && (it is JToolBar || it.layout is FlowLayout)
        }.forEach { row ->
            val buttons = row.components.filterIsInstance<AbstractButton>().filter { it.isShowing }
            buttons.forEachIndexed { index, button ->
                val label = button.accessibleContext.accessibleName ?: button.text
                if (button.x < 0 || button.y < 0 || button.x + button.width > row.width ||
                    button.y + button.height > row.height)
                    problems += "$scope: clipped action row control: $label"
                button.icon?.let { icon ->
                    val insets = button.insets
                    if (icon.iconWidth > button.width - insets.left - insets.right ||
                        icon.iconHeight > button.height - insets.top - insets.bottom)
                        problems += "$scope: clipped action icon: $label"
                }
                buttons.drop(index + 1).filter { button.bounds.intersects(it.bounds) }.forEach {
                    problems += "$scope: overlapping actions: $label / ${it.accessibleContext.accessibleName ?: it.text}"
                }
            }
        }
        components(view).filterIsInstance<JToolBar>()
            .flatMap { it.components.filterIsInstance<AbstractButton>() }
            .filter { it.isShowing }.forEach { button ->
                val label = button.accessibleContext.accessibleName
                if (label.isNullOrBlank()) problems += "$scope: unnamed toolbar action"
                if (button.icon == null) problems += "$scope: toolbar action without an icon: $label"
                if (button.name != "run" && !button.text.isNullOrEmpty())
                    problems += "$scope: secondary toolbar action still has text: $label"
                if (button.toolTipText.isNullOrBlank())
                    problems += "$scope: toolbar action without a tooltip: $label"
                if (button.x + button.width > button.parent.width)
                    problems += "$scope: clipped toolbar action $label"
            }
        components(view).filterIsInstance<JButton>().filter {
            it.accessibleContext.accessibleName?.startsWith("Copy") == true
        }.forEach {
            if (it.icon !in listOf(ActionIcons.COPY, ActionIcons.COPY_BASE64, ActionIcons.COPY_DATA_URI,
                    ActionIcons.COPY_IMAGE, ActionIcons.COPY_PUBLIC, ActionIcons.COPY_PRIVATE).map(ActionIcons::icon))
                problems += "$scope: inconsistent Copy icon: ${it.accessibleContext.accessibleName}"
        }
    }

    @Test
    fun `every utility screen renders with usable accessible toolbars`() {
        assumeTrue(System.getProperty("devutils.uiTests") == "true")
        val operations = OperationRegistry.createDefault()
        val database = DatabaseBootstrap().open(StorageDirectory.locationIn(root))
        val protection = DbSecretProtectionService(database.connection, sleeper = BackOffSleeper { },
            tables = listOf(SecretTable.CONFIGURATION, SecretTable.NOTE))
        NotesRepository(database.connection, protection).use { notes ->
            ExecutionEngine(operations, 1).use { engine ->
                UtilityExecutor(workerCount = 1).use { executor ->
                    val assembly = UtilityCatalogAssembly(operations, engine, notesRepository = { notes })
                    val registry = assembly.assemble()
                    val sessions = SessionService(null)
                    val panels = ShellPanels(registry, OutputForwarder(TabManager(sessions, false)), sessions, notes, assembly.httpSession)
                    val directory = Path.of("build", "reports", "utility-screen-review")
                    Files.createDirectories(directory)
                    val cards = mutableListOf<String>()
                    val problems = mutableListOf<String>()
                    val previousLookAndFeel = UIManager.getLookAndFeel()
                    val previousZoom = UIScale.getZoomFactor()
                    lateinit var frame: JFrame
                    SwingUtilities.invokeAndWait {
                        UIManager.setLookAndFeel(FlatLightLaf())
                        frame = JFrame("Utility screen review")
                        frame.setSize(1100, 850)
                        frame.isVisible = true
                    }
                    try {
                        listOf(false, true).forEach { scaledDark ->
                            SwingUtilities.invokeAndWait {
                                UIScale.setZoomFactor(if (scaledDark) 1.25f else 1f)
                                UIManager.setLookAndFeel(if (scaledDark) FlatDarkLaf() else FlatLightLaf())
                                SwingUtilities.updateComponentTreeUI(frame)
                            }
                            registry.all().forEach { utility ->
                                lateinit var view: UtilityTabView
                                SwingUtilities.invokeAndWait {
                                    view = UtilityTabView(UtilityTab(1, utility, utility.descriptor.displayName, "",
                                        emptyMap(), "UTF-8", LineEnding.LF), executor, panels = panels)
                                    frame.setSize(1100, 850)
                                    frame.contentPane = view
                                    frame.validate()
                                }
                                val id = utility.descriptor.id + if (scaledDark) "-dark-125" else ""
                                val compact = utility.descriptor.id in setOf("text-suite", "text-compare", "http-client", "notes", "color")
                                try {
                                    SwingUtilities.invokeAndWait {
                                        inspectActions(view, id, problems)
                                        capture(view, directory.resolve("$id.png"))
                                        val title = utility.descriptor.displayName.replace("&", "&amp;").replace("<", "&lt;")
                                        val compactLink = if (compact) "<p><a href=\"$id-compact.png\">Compact layout</a></p>" else ""
                                        cards += "<section><h2>$title</h2><p>$id</p>$compactLink<a href=\"$id.png\"><img src=\"$id.png\" alt=\"$title\"></a></section>"
                                        frame.setSize(800, 850)
                                        frame.validate()
                                    }
                                    SwingUtilities.invokeAndWait { frame.validate() }
                                    SwingUtilities.invokeAndWait {
                                        inspectActions(view, id, problems)
                                        if (compact) capture(view, directory.resolve("$id-compact.png"))
                                    }
                                } finally {
                                    SwingUtilities.invokeAndWait { view.close() }
                                }
                            }
                        }
                    } finally {
                        SwingUtilities.invokeAndWait {
                            frame.dispose()
                            UIScale.setZoomFactor(previousZoom)
                            UIManager.setLookAndFeel(previousLookAndFeel)
                        }
                    }
                    Files.writeString(directory.resolve("index.html"),
                        "<!doctype html><meta charset=\"utf-8\"><title>Utility screen review</title>" +
                            "<style>body{font:14px sans-serif;margin:24px}main{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:24px}" +
                            "section{border:1px solid #aaa;padding:12px}img{width:100%}h2{margin:0}</style>" +
                            "<h1>Utility screen review: ${registry.all().size} utilities, ${cards.size} views</h1>" +
                            "<p>1100 x 850, light theme at 100% and dark theme at 125% zoom. " +
                            "Action rows also checked at 800 x 850 for clipping, overlap and icon fit. " +
                            "Screens opened without executing utilities or making network requests.</p>" +
                            "<main>${cards.joinToString("")}</main>")
                    println("Reviewed ${cards.size} utility screens; report: ${directory.resolve("index.html")}")
                    assertTrue(problems.isEmpty(), problems.joinToString("\n"))
                }
            }
        }
    }
}
