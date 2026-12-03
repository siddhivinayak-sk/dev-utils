package com.sk.devutils.util.pdf

import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.CancellationException
import javax.imageio.ImageIO

class PdfCreatorTool(
    private val limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT,
    private val fontResolver: PdfFontResolver = PdfFontResolver()
) : Utility {

    private val createModes = setOf(MODE_TEXT, MODE_IMAGES, MODE_MARKDOWN, MODE_HTML)
    private val renderModes = setOf(MODE_RENDER, MODE_RENDER_ALL)

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = "PDF Creator",
        category = UtilityCategory.PDF,
        summary = "Create a PDF from text, images, Markdown or HTML, and render PDF pages to PNG or JPEG",
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(MODE, "Mode", MODES, MODE_TEXT, rawLabels = true),
            UtilityOption.Choice(PAGE_SIZE, "Page size", PAGE_SIZES.keys.toList(), "A4", visibleWhen = OptionCondition.Equals(MODE, *CREATE_MODES), rawLabels = true),
            UtilityOption.IntRange(MARGIN, "Margin (pt)", 0, 200, 36, OptionCondition.Equals(MODE, MODE_TEXT, MODE_MARKDOWN, MODE_HTML, MODE_IMAGES)),
            UtilityOption.TextField(FONT, "Font", "Helvetica", required = false, visibleWhen = OptionCondition.Equals(MODE, MODE_TEXT, MODE_MARKDOWN, MODE_HTML)),
            UtilityOption.IntRange(FONT_SIZE, "Font size (pt)", 4, 72, 11, OptionCondition.Equals(MODE, MODE_TEXT, MODE_MARKDOWN, MODE_HTML)),
            UtilityOption.TextField(IMAGE_PATHS, "Image files (one path per line, in page order)", "", required = false, rows = 4, visibleWhen = OptionCondition.Equals(MODE, MODE_IMAGES)),
            UtilityOption.TextField(TITLE, "Title", "", required = false, visibleWhen = OptionCondition.Equals(MODE, *CREATE_MODES)),
            UtilityOption.TextField(AUTHOR, "Author", "", required = false, visibleWhen = OptionCondition.Equals(MODE, *CREATE_MODES)),
            UtilityOption.TextField(SUBJECT, "Subject", "", required = false, visibleWhen = OptionCondition.Equals(MODE, *CREATE_MODES)),
            UtilityOption.TextField(KEYWORDS, "Keywords", "", required = false, visibleWhen = OptionCondition.Equals(MODE, *CREATE_MODES)),
            UtilityOption.IntRange(PAGE, "Page", 1, PdfDocumentLimits.DEFAULT_MAX_PAGES, 1, OptionCondition.Equals(MODE, MODE_RENDER)),
            UtilityOption.IntRange(DPI, "Resolution (dpi)", MIN_DPI, MAX_DPI, DEFAULT_DPI, OptionCondition.Equals(MODE, *RENDER_MODES)),
            UtilityOption.Choice(IMAGE_FORMAT, "Image format", listOf(FORMAT_PNG, FORMAT_JPEG), FORMAT_PNG, OptionCondition.Equals(MODE, *RENDER_MODES), rawLabels = true),
            UtilityOption.TextField(OUTPUT_FOLDER, "Output folder", "", required = false, visibleWhen = OptionCondition.Equals(MODE, MODE_RENDER_ALL)),
            PdfPasswordOption.option("Password")
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = false
    )

    override fun supportsStreaming(): Boolean = false

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val mode = request.options[MODE] ?: MODE_TEXT
        if (mode !in MODES) return listOf(UtilityFinding(MODE, "Unknown mode '$mode'", MODES, null))
        return when (mode) {
            MODE_IMAGES -> validateImages(request)
            in createModes -> validateText(request)
            else -> validateRender(request, mode)
        }
    }

    private fun validateText(request: UtilityRequest): List<UtilityFinding> {
        limits.checkSize(request.input.size.toLong())?.let { return listOf(it) }
        if (request.input.isEmpty()) return listOf(UtilityFinding(null, "No input text given", emptyList(), null))
        return commonCreateFindings(request)
    }

    private fun commonCreateFindings(request: UtilityRequest): List<UtilityFinding> {
        val findings = ArrayList<UtilityFinding>()
        val size = request.options[PAGE_SIZE] ?: "A4"
        if (size !in PAGE_SIZES) findings += UtilityFinding(PAGE_SIZE, "Unknown page size '$size'", PAGE_SIZES.keys.toList(), null)
        val margin = intOption(request, MARGIN, 36)
        if (margin == null || margin !in 0..200) {
            findings += UtilityFinding(MARGIN, "Margin must be 0 to 200 points", emptyList(), null)
        }
        val fontSize = intOption(request, FONT_SIZE, 11)
        if (fontSize == null || fontSize !in 4..72) {
            findings += UtilityFinding(FONT_SIZE, "Font size must be 4 to 72 points", emptyList(), null)
        }
        return findings
    }

    private fun validateImages(request: UtilityRequest): List<UtilityFinding> {
        val findings = ArrayList<UtilityFinding>(commonCreateFindings(request))
        val paths = imagePaths(request)
        if (paths.isEmpty()) {
            return findings + UtilityFinding(IMAGE_PATHS, "List at least one image file", emptyList(), null)
        }
        var total = 0L
        for (name in paths) {
            val path = try {
                Path.of(name)
            } catch (_: InvalidPathException) {
                findings += UtilityFinding(IMAGE_PATHS, "Invalid path: $name", emptyList(), null)
                continue
            }
            if (!Files.isRegularFile(path)) {
                findings += UtilityFinding(IMAGE_PATHS, "Image file not found: $name", emptyList(), null)
                continue
            }
            total += Files.size(path)
        }
        limits.checkSize(total)?.let { findings += it }
        limits.checkPages(paths.size)?.let { findings += it }
        return findings
    }

    private fun validateRender(request: UtilityRequest, mode: String): List<UtilityFinding> {
        val findings = ArrayList<UtilityFinding>()
        val dpi = intOption(request, DPI, DEFAULT_DPI)
        if (dpi == null || dpi !in MIN_DPI..MAX_DPI) {
            findings += UtilityFinding(DPI, "Resolution must be $MIN_DPI to $MAX_DPI dpi", emptyList(), null)
        }
        val format = request.options[IMAGE_FORMAT] ?: FORMAT_PNG
        if (format !in listOf(FORMAT_PNG, FORMAT_JPEG)) {
            findings += UtilityFinding(IMAGE_FORMAT, "Unknown image format '$format'", listOf(FORMAT_PNG, FORMAT_JPEG), null)
        }
        if (mode == MODE_RENDER_ALL && request.options[OUTPUT_FOLDER].orEmpty().isBlank()) {
            findings += UtilityFinding(OUTPUT_FOLDER, "Choose an output folder", emptyList(), null)
        }
        if (request.input.isEmpty()) return findings + UtilityFinding(null, "No PDF input given", emptyList(), null)
        when (val opened = open(request)) {
            is PdfOpenResult.Rejected -> findings += opened.finding
            is PdfOpenResult.Opened -> opened.document.use {
                if (mode == MODE_RENDER) {
                    val page = intOption(request, PAGE, 1)
                    if (page == null || page !in 1..it.numberOfPages) {
                        findings += UtilityFinding(PAGE, "Page must be 1 to ${it.numberOfPages}", emptyList(), null)
                    }
                }
            }
        }
        return findings
    }

    private fun open(request: UtilityRequest): PdfOpenResult {
        val opened = PdfPasswordOption.open(request.input, PdfPasswordOption.passwordFrom(request), limits)
        if (opened is PdfOpenResult.Rejected && opened.finding.optionKey == null && opened.finding.reason.startsWith("Not a readable PDF")) {
            val name = request.options[SOURCE_NAME]?.takeIf { it.isNotBlank() } ?: "The input file"
            return PdfOpenResult.Rejected(UtilityFinding(null, "$name is not a valid PDF (${opened.finding.reason.removePrefix("Not a readable PDF: ")})", emptyList(), null))
        }
        return opened
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        return when (request.options[MODE] ?: MODE_TEXT) {
            MODE_TEXT -> createText(request)
            MODE_IMAGES -> createImages(request)
            MODE_MARKDOWN -> createHtml(request, markdown = true)
            MODE_HTML -> createHtml(request, markdown = false)
            MODE_RENDER -> renderPage(request)
            else -> renderAll(request)
        }
    }

    private fun pageSize(request: UtilityRequest): PDRectangle = PAGE_SIZES.getValue(request.options[PAGE_SIZE] ?: "A4")

    private fun margin(request: UtilityRequest): Float = (intOption(request, MARGIN, 36) ?: 36).toFloat()

    private fun fontSize(request: UtilityRequest): Float = (intOption(request, FONT_SIZE, 11) ?: 11).toFloat()

    private fun family(request: UtilityRequest): String = request.options[FONT]?.takeIf { it.isNotBlank() } ?: "Helvetica"

    private fun createText(request: UtilityRequest): UtilityResult {
        PDDocument().use { document ->
            val writer = PdfTextWriter(
                document, fontResolver, family(request), fontSize(request), pageSize(request), margin(request)
            ) { request.cancellation.cancelled }
            val outcome = writer.write(String(request.input, request.charset))
            request.progress.report(PROGRESS_BUILT)
            applyMetadata(document, request)
            return pdfResult(document, outcome.uncovered, document.numberOfPages)
        }
    }

    private fun createImages(request: UtilityRequest): UtilityResult {
        val paths = imagePaths(request)
        val size = pageSize(request)
        val margin = margin(request)
        PDDocument().use { document ->
            paths.forEachIndexed { index, name ->
                if (request.cancellation.cancelled) throw CancellationException(ID)
                val image = try {
                    PDImageXObject.createFromFile(name, document)
                } catch (e: IOException) {
                    throw IllegalArgumentException("$name is not a supported image: ${e.message}", e)
                }
                val page = PDPage(size)
                document.addPage(page)
                val boxWidth = maxOf(1f, size.width - 2 * margin)
                val boxHeight = maxOf(1f, size.height - 2 * margin)
                val scale = minOf(boxWidth / image.width, boxHeight / image.height)
                val width = image.width * scale
                val height = image.height * scale
                PDPageContentStream(document, page).use {
                    it.drawImage(image, (size.width - width) / 2, (size.height - height) / 2, width, height)
                }
                request.progress.report(PROGRESS_BUILT * (index + 1) / paths.size)
            }
            applyMetadata(document, request)
            return pdfResult(document, emptyList(), document.numberOfPages)
        }
    }

    private fun createHtml(request: UtilityRequest, markdown: Boolean): UtilityResult {
        val source = String(request.input, request.charset)
        val html = if (markdown) PdfHtmlRendering.markdownToHtml(source) else source
        val bytes = try {
            PdfHtmlRendering.render(
                html,
                request.options[PAGE_SIZE] ?: "A4",
                pageSize(request),
                margin(request),
                family(request),
                fontSize(request),
                PdfFallbackFonts.firstAvailable(fontResolver)
            )
        } catch (e: RuntimeException) {
            throw IllegalArgumentException("The ${if (markdown) "Markdown" else "HTML"} could not be rendered: ${e.message}", e)
        }
        request.progress.report(PROGRESS_BUILT)
        Loader.loadPDF(bytes).use { document ->
            applyMetadata(document, request)
            return pdfResult(document, emptyList(), document.numberOfPages)
        }
    }

    private fun applyMetadata(document: PDDocument, request: UtilityRequest) {
        val info = document.documentInformation
        request.options[TITLE]?.takeIf { it.isNotBlank() }?.let { info.title = it }
        request.options[AUTHOR]?.takeIf { it.isNotBlank() }?.let { info.author = it }
        request.options[SUBJECT]?.takeIf { it.isNotBlank() }?.let { info.subject = it }
        request.options[KEYWORDS]?.takeIf { it.isNotBlank() }?.let { info.keywords = it }
    }

    private fun pdfResult(document: PDDocument, uncovered: List<Int>, pages: Int): UtilityResult {
        val out = ByteArrayOutputStream()
        document.save(out)
        val listed = uncovered.joinToString(", ") { "U+%04X".format(it) }
        val details = LinkedHashMap<String, String>()
        details[DETAIL_PAGES] = pages.toString()
        val warnings = ArrayList<String>()
        if (uncovered.isNotEmpty()) {
            details[DETAIL_UNCOVERED] = listed
            warnings += "No available font covers $listed; they are drawn as a replacement glyph"
        }
        return UtilityResult(out.toByteArray(), SyntaxStyle.NONE, details, warnings, null, OutputKind.BINARY, "pdf", "application/pdf")
    }

    private fun renderPage(request: UtilityRequest): UtilityResult {
        val document = (open(request) as PdfOpenResult.Opened).document
        document.use {
            val pageNumber = intOption(request, PAGE, 1) ?: 1
            val dpi = intOption(request, DPI, DEFAULT_DPI) ?: DEFAULT_DPI
            val format = request.options[IMAGE_FORMAT] ?: FORMAT_PNG
            val image = PDFRenderer(it).renderImageWithDPI(pageNumber - 1, dpi.toFloat())
            val encoded = encode(image, format)
            val noText = !hasTextLayer(it, pageNumber)
            val details = linkedMapOf(
                DETAIL_WIDTH to image.width.toString(),
                DETAIL_HEIGHT to image.height.toString(),
                DETAIL_PAGE_COUNT to it.numberOfPages.toString(),
                DETAIL_OCR_SUGGESTED to noText.toString()
            )
            val warnings = if (noText) listOf("Page $pageNumber has no text layer; open the PDF in the PDF OCR tool to recognize its text") else emptyList()
            val preview = PreviewModel.Image(encode(image, FORMAT_PNG), image.width, image.height, FORMAT_PNG)
            val extension = if (format == FORMAT_JPEG) "jpg" else "png"
            request.progress.report(PROGRESS_DONE)
            return UtilityResult(
                encoded, SyntaxStyle.NONE, details, warnings, preview, OutputKind.BINARY, extension, mediaTypeOf(format)
            )
        }
    }

    private fun renderAll(request: UtilityRequest): UtilityResult {
        val document = (open(request) as PdfOpenResult.Opened).document
        document.use {
            val folder = Path.of(request.options.getValue(OUTPUT_FOLDER).trim())
            Files.createDirectories(folder)
            val dpi = intOption(request, DPI, DEFAULT_DPI) ?: DEFAULT_DPI
            val format = request.options[IMAGE_FORMAT] ?: FORMAT_PNG
            val extension = if (format == FORMAT_JPEG) "jpg" else "png"
            val count = it.numberOfPages
            val digits = maxOf(MIN_PAD, count.toString().length)
            val renderer = PDFRenderer(it)
            val written = ArrayList<String>()
            val missing = ArrayList<Int>()
            for (index in 0 until count) {
                if (request.cancellation.cancelled) throw CancellationException(ID)
                val number = index + 1
                val name = "page-${number.toString().padStart(digits, '0')}.$extension"
                Files.write(folder.resolve(name), encode(renderer.renderImageWithDPI(index, dpi.toFloat()), format))
                if (!hasTextLayer(it, number)) missing += number
                written += name
                request.progress.report(number * PROGRESS_DONE / count)
            }
            val details = linkedMapOf(
                DETAIL_PAGE_COUNT to count.toString(),
                DETAIL_FOLDER to folder.toString(),
                DETAIL_OCR_SUGGESTED to missing.isNotEmpty().toString()
            )
            val warnings = if (missing.isEmpty()) emptyList() else listOf(
                "Pages ${missing.joinToString(",")} have no text layer; open the PDF in the PDF OCR tool to recognize their text"
            )
            return UtilityResult(written.joinToString("\n").toByteArray(Charsets.UTF_8), SyntaxStyle.NONE, details, warnings, null)
        }
    }

    private fun hasTextLayer(document: PDDocument, page: Int): Boolean {
        val stripper = PDFTextStripper()
        stripper.startPage = page
        stripper.endPage = page
        return stripper.getText(document).isNotBlank()
    }

    private fun encode(image: BufferedImage, format: String): ByteArray {
        val out = ByteArrayOutputStream()
        val source = if (format == FORMAT_JPEG && image.type != BufferedImage.TYPE_INT_RGB) {
            BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).also {
                val graphics = it.createGraphics()
                graphics.drawImage(image, 0, 0, null)
                graphics.dispose()
            }
        } else {
            image
        }
        ImageIO.write(source, if (format == FORMAT_JPEG) "jpg" else "png", out)
        return out.toByteArray()
    }

    private fun mediaTypeOf(format: String): String = if (format == FORMAT_JPEG) "image/jpeg" else "image/png"

    private fun imagePaths(request: UtilityRequest): List<String> =
        request.options[IMAGE_PATHS].orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun intOption(request: UtilityRequest, key: String, default: Int): Int? {
        val value = request.options[key]?.trim()
        return if (value.isNullOrEmpty()) default else value.toIntOrNull()
    }

    companion object {
        const val ID = "pdf.creator"
        const val MODE = "mode"
        const val MODE_TEXT = "text"
        const val MODE_IMAGES = "images"
        const val MODE_MARKDOWN = "markdown"
        const val MODE_HTML = "html"
        const val MODE_RENDER = "render"
        const val MODE_RENDER_ALL = "render-all"
        const val PAGE_SIZE = "pageSize"
        const val MARGIN = "margin"
        const val FONT = "font"
        const val FONT_SIZE = "fontSize"
        const val IMAGE_PATHS = "imagePaths"
        const val TITLE = "title"
        const val AUTHOR = "author"
        const val SUBJECT = "subject"
        const val KEYWORDS = "keywords"
        const val PAGE = "page"
        const val DPI = "dpi"
        const val IMAGE_FORMAT = "imageFormat"
        const val FORMAT_PNG = "png"
        const val FORMAT_JPEG = "jpeg"
        const val OUTPUT_FOLDER = "outputFolder"
        const val SOURCE_NAME = "sourceName"
        const val DETAIL_UNCOVERED = "uncoveredCodePoints"
        const val DETAIL_OCR_SUGGESTED = "ocrSuggested"
        const val DETAIL_WIDTH = "width"
        const val DETAIL_HEIGHT = "height"
        const val DETAIL_PAGES = "pages"
        const val DETAIL_PAGE_COUNT = "pageCount"
        const val DETAIL_FOLDER = "folder"
        const val MIN_DPI = 36
        const val MAX_DPI = 600
        const val DEFAULT_DPI = 150
        const val PROGRESS_BUILT = 90
        const val PROGRESS_DONE = 100
        const val MIN_PAD = 4

        val MODES = listOf(MODE_TEXT, MODE_IMAGES, MODE_MARKDOWN, MODE_HTML, MODE_RENDER, MODE_RENDER_ALL)
        private val CREATE_MODES = arrayOf(MODE_TEXT, MODE_IMAGES, MODE_MARKDOWN, MODE_HTML)
        private val RENDER_MODES = arrayOf(MODE_RENDER, MODE_RENDER_ALL)

        val PAGE_SIZES: Map<String, PDRectangle> = linkedMapOf(
            "A3" to PDRectangle.A3,
            "A4" to PDRectangle.A4,
            "A5" to PDRectangle.A5,
            "Letter" to PDRectangle.LETTER,
            "Legal" to PDRectangle.LEGAL
        )
    }
}
