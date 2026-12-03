package com.sk.devutils.util.pdf

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import java.io.File
import java.nio.file.Path
import java.util.Locale

sealed interface ResolvedPdfFont {
    data class Standard(val name: Standard14Fonts.FontName) : ResolvedPdfFont
    data class Embedded(val file: Path) : ResolvedPdfFont
}

class PdfFontResolver(
    private val searchDirectories: List<Path> = defaultDirectories()
) {
    private val index: Map<String, Path> by lazy { buildIndex() }

    fun resolve(family: String, bold: Boolean = false, italic: Boolean = false): ResolvedPdfFont {
        val normalized = normalize(family)
        val styled = normalized + styleSuffix(bold, italic)
        index[styled]?.let { return ResolvedPdfFont.Embedded(it) }
        standardFor(normalized, bold, italic)?.let { return ResolvedPdfFont.Standard(it) }
        index[normalized]?.let { return ResolvedPdfFont.Embedded(it) }
        return ResolvedPdfFont.Standard(standardFor("helvetica", bold, italic)!!)
    }

    fun embeddedFile(family: String, bold: Boolean = false, italic: Boolean = false): Path? {
        val normalized = normalize(family)
        return index[normalized + styleSuffix(bold, italic)] ?: index[normalized]
    }

    fun load(document: PDDocument, family: String, bold: Boolean = false, italic: Boolean = false): PDFont =
        when (val font = resolve(family, bold, italic)) {
            is ResolvedPdfFont.Standard -> PDType1Font(font.name)
            is ResolvedPdfFont.Embedded -> PDType0Font.load(document, font.file.toFile())
        }

    private fun buildIndex(): Map<String, Path> {
        val found = LinkedHashMap<String, Path>()
        for (directory in searchDirectories) {
            val root = directory.toFile()
            if (!root.isDirectory) continue
            root.walkTopDown()
                .maxDepth(MAX_DEPTH)
                .filter { it.isFile && it.extension.lowercase(Locale.ROOT) in EXTENSIONS }
                .forEach { file -> found.putIfAbsent(normalize(file.nameWithoutExtension), file.toPath()) }
        }
        return found
    }

    private fun standardFor(normalized: String, bold: Boolean, italic: Boolean): Standard14Fonts.FontName? {
        val family = when {
            normalized in SANS -> Family.SANS
            normalized in SERIF -> Family.SERIF
            normalized in MONO -> Family.MONO
            else -> return null
        }
        return when (family) {
            Family.SANS -> pick(bold, italic, HELVETICA)
            Family.SERIF -> pick(bold, italic, TIMES)
            Family.MONO -> pick(bold, italic, COURIER)
        }
    }

    private fun pick(bold: Boolean, italic: Boolean, variants: List<Standard14Fonts.FontName>): Standard14Fonts.FontName =
        variants[(if (bold) 1 else 0) + (if (italic) 2 else 0)]

    private enum class Family { SANS, SERIF, MONO }

    companion object {
        private const val MAX_DEPTH = 4
        private val EXTENSIONS = setOf("ttf", "otf")
        private val SANS = setOf("helvetica", "arial", "sansserif", "sans")
        private val SERIF = setOf("times", "timesnewroman", "serif")
        private val MONO = setOf("courier", "couriernew", "monospace", "mono")
        private val HELVETICA = listOf(
            Standard14Fonts.FontName.HELVETICA,
            Standard14Fonts.FontName.HELVETICA_BOLD,
            Standard14Fonts.FontName.HELVETICA_OBLIQUE,
            Standard14Fonts.FontName.HELVETICA_BOLD_OBLIQUE
        )
        private val TIMES = listOf(
            Standard14Fonts.FontName.TIMES_ROMAN,
            Standard14Fonts.FontName.TIMES_BOLD,
            Standard14Fonts.FontName.TIMES_ITALIC,
            Standard14Fonts.FontName.TIMES_BOLD_ITALIC
        )
        private val COURIER = listOf(
            Standard14Fonts.FontName.COURIER,
            Standard14Fonts.FontName.COURIER_BOLD,
            Standard14Fonts.FontName.COURIER_OBLIQUE,
            Standard14Fonts.FontName.COURIER_BOLD_OBLIQUE
        )

        fun normalize(name: String): String =
            name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

        private fun styleSuffix(bold: Boolean, italic: Boolean): String =
            when {
                bold && italic -> "bolditalic"
                bold -> "bold"
                italic -> "italic"
                else -> ""
            }

        fun defaultDirectories(): List<Path> {
            val home = System.getProperty("user.home").orEmpty()
            val windir = System.getenv("WINDIR")
            return listOfNotNull(
                windir?.let { File(it, "Fonts").toPath() },
                Path.of("/usr/share/fonts"),
                Path.of("/usr/local/share/fonts"),
                Path.of("/System/Library/Fonts"),
                Path.of("/Library/Fonts"),
                if (home.isEmpty()) null else Path.of(home, ".fonts"),
                if (home.isEmpty()) null else Path.of(home, "Library", "Fonts")
            )
        }
    }
}
