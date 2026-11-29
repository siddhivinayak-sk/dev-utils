package com.sk.devutils.ui.settings

import com.sk.cryptoutils.app.AppLogger
import java.awt.Font
import java.awt.FontFormatException
import java.awt.GraphicsEnvironment
import java.awt.font.FontRenderContext
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.FileSystem
import java.nio.file.FileSystemAlreadyExistsException
import java.nio.file.FileSystemNotFoundException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.name

object MonospaceRule {
    const val PROBE_CHARACTERS: String = "iW.m0_"
    const val RELATIVE_TOLERANCE: Float = 0.01f

    fun isMonospaced(advances: List<Float>): Boolean {
        if (advances.size < 2 || advances.any { it <= 0f || it.isNaN() }) return false
        val widest = advances.max()
        return widest - advances.min() <= widest * RELATIVE_TOLERANCE
    }
}

object EditorFontChoices {

    fun compose(bundled: List<String>, systemMonospaced: List<String>): List<String> {
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        fun add(family: String) {
            val trimmed = family.trim()
            if (trimmed.isNotEmpty() && seen.add(trimmed.lowercase(Locale.ROOT))) result.add(trimmed)
        }
        bundled.forEach(::add)
        add(AppearanceSettings.DEFAULT_EDITOR_FONT_FAMILY)
        systemMonospaced.sortedWith(String.CASE_INSENSITIVE_ORDER).forEach(::add)
        return result
    }

    fun isFontResource(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.endsWith(".ttf") || lower.endsWith(".otf")
    }
}

data class BundledFont(val family: String, val resourcePath: String)

object BundledFonts {
    const val RESOURCE_ROOT: String = "/fonts/"

    val registered: List<BundledFont> by lazy { registerAll(RESOURCE_ROOT) }

    val families: List<String>
        get() = registered.map { it.family }.distinct()

    fun ensureRegistered(): List<BundledFont> = registered

    fun registerAll(root: String): List<BundledFont> {
        val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        return resourcePaths(root).mapNotNull { path ->
            load(path)?.let { font ->
                environment.registerFont(font)
                BundledFont(font.family, path)
            }
        }
    }

    fun resourcePaths(root: String): List<String> {
        val url = BundledFonts::class.java.getResource(root) ?: return emptyList()
        val uri = try {
            url.toURI()
        } catch (invalid: URISyntaxException) {
            return emptyList()
        }
        return try {
            when (uri.scheme) {
                "file" -> listFonts(Path.of(uri), root)
                "jar" -> listJarFonts(uri, root)
                else -> emptyList()
            }
        } catch (failure: IOException) {
            AppLogger.warn("Bundled fonts could not be listed (${failure.javaClass.simpleName})")
            emptyList()
        }
    }

    private fun listJarFonts(uri: URI, root: String): List<String> {
        val (fileSystem, owned) = jarFileSystem(uri)
        try {
            return listFonts(fileSystem.getPath(root), root)
        } finally {
            if (owned) fileSystem.close()
        }
    }

    private fun jarFileSystem(uri: URI): Pair<FileSystem, Boolean> =
        try {
            FileSystems.newFileSystem(uri, emptyMap<String, Any>()) to true
        } catch (exists: FileSystemAlreadyExistsException) {
            try {
                FileSystems.getFileSystem(uri) to false
            } catch (missing: FileSystemNotFoundException) {
                throw IOException("Jar file system for bundled fonts is unavailable", missing)
            }
        }

    private fun listFonts(directory: Path, root: String): List<String> {
        if (!Files.isDirectory(directory)) return emptyList()
        Files.list(directory).use { stream ->
            return stream
                .filter { Files.isRegularFile(it) && EditorFontChoices.isFontResource(it.name) }
                .map { root + it.name }
                .sorted()
                .toList()
        }
    }

    private fun load(path: String): Font? =
        try {
            BundledFonts::class.java.getResourceAsStream(path)?.use { stream ->
                Font.createFont(Font.TRUETYPE_FONT, stream)
            }
        } catch (failure: FontFormatException) {
            AppLogger.warn("Bundled font $path is not a supported TrueType or OpenType font")
            null
        } catch (failure: IOException) {
            AppLogger.warn("Bundled font $path could not be read")
            null
        }
}

object EditorFontCatalog {
    private const val PROBE_SIZE = 24f
    private val renderContext = FontRenderContext(null, false, true)

    val families: List<String> by lazy { EditorFontChoices.compose(BundledFonts.families, systemMonospacedFamilies()) }

    val allFamilies: List<String> by lazy {
        BundledFonts.ensureRegistered()
        GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    fun isMonospaced(font: Font): Boolean {
        val probe = MonospaceRule.PROBE_CHARACTERS
        if (font.canDisplayUpTo(probe) != -1) return false
        val sized = font.deriveFont(PROBE_SIZE)
        val advances = probe.map { character ->
            sized.createGlyphVector(renderContext, character.toString()).getGlyphMetrics(0).advance
        }
        return MonospaceRule.isMonospaced(advances)
    }

    fun isMonospacedFamily(family: String): Boolean = isMonospaced(Font(family, Font.PLAIN, 1))

    private fun systemMonospacedFamilies(): List<String> {
        val bundled = BundledFonts.families.map { it.lowercase(Locale.ROOT) }.toSet()
        return allFamilies.filter { family ->
            family.lowercase(Locale.ROOT) !in bundled && isMonospacedFamily(family)
        }
    }
}
