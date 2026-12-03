package com.sk.devutils.util.pdf

import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CancellationException
import javax.imageio.ImageIO

class PdfOcrTool(
    private val limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT,
    private val provider: OcrEngineProvider = TesseractProvider()
) : Utility {

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = "PDF OCR",
        category = UtilityCategory.PDF,
        summary = "Recognize text in scanned PDFs and images with Tesseract and write a searchable PDF or plain text",
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(OUTPUT, "Output", OUTPUTS, OUTPUT_PDF, rawLabels = true),
            UtilityOption.TextField(LANGUAGES, "Languages (installed Tesseract codes separated by + or comma, for example eng+deu)", DEFAULT_LANGUAGE, required = true),
            UtilityOption.TextField(PAGES, "Pages (for example 1-3,5; empty for all)", "", required = false),
            UtilityOption.IntRange(DPI, "Resolution (dpi)", MIN_DPI, MAX_DPI, DEFAULT_DPI),
            UtilityOption.Toggle(DESKEW, "Deskew pages before recognition", false),
            UtilityOption.Toggle(SKIP_TEXT, "Skip pages that already have text", true),
            UtilityOption.IntRange(PAGE_TIMEOUT, "Timeout per page (seconds)", MIN_TIMEOUT, MAX_TIMEOUT, DEFAULT_TIMEOUT),
            UtilityOption.TextField(ENGINE_PATH, "Tesseract executable path (optional; searched automatically when empty)", "", required = false),
            PdfPasswordOption.option("Password")
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = false
    )

    override fun supportsStreaming(): Boolean = false

    override fun readiness(): UtilityReadiness =
        when (val resolution = provider.resolve(null)) {
            is OcrEngineResolution.Found -> UtilityReadiness.Ready
            is OcrEngineResolution.Missing -> UtilityReadiness.Unavailable(resolution.reason, resolution.remediation)
        }

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        if (request.input.isEmpty()) return listOf(UtilityFinding(null, "No PDF or image input given", emptyList(), null))
        return try {
            val settings = parseSettings(request)
            val engine = engineOf(settings)
            checkLanguages(settings, engine)
            val source = openSource(request, settings)
            source.use { checkPages(settings, it.document.numberOfPages) }
            emptyList()
        } catch (e: OptionProblem) {
            listOf(UtilityFinding(e.key, e.message.orEmpty(), emptyList(), null))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val settings = parseSettings(request)
        val engine = engineOf(settings)
        val temp = createTempFolder()
        try {
            return openSource(request, settings).use { recognize(request, settings, engine, it.document, temp) }
        } finally {
            deleteTree(temp)
        }
    }

    private fun engineOf(settings: Settings): OcrEngine =
        when (val resolution = provider.resolve(settings.enginePath)) {
            is OcrEngineResolution.Found -> resolution.engine
            is OcrEngineResolution.Missing -> throw OptionProblem(ENGINE_PATH, "${resolution.reason}. ${resolution.remediation}")
        }

    private fun checkLanguages(settings: Settings, engine: OcrEngine) {
        val unknown = settings.languages.filter { it !in engine.languages }
        if (unknown.isNotEmpty()) {
            throw OptionProblem(
                LANGUAGES,
                "Language '${unknown.first()}' is not installed; installed languages are ${engine.languages.joinToString(", ")}"
            )
        }
    }

    private fun checkPages(settings: Settings, count: Int) {
        val error = PdfExtraction.parsePages(settings.pages, count).second
        if (error != null) throw OptionProblem(PAGES, error)
    }

    private fun parseSettings(request: UtilityRequest): Settings {
        val options = request.options
        val output = options[OUTPUT] ?: OUTPUT_PDF
        if (output !in OUTPUTS) throw OptionProblem(OUTPUT, "Unknown output '$output'")
        val languages = (options[LANGUAGES] ?: DEFAULT_LANGUAGE).split('+', ',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (languages.isEmpty()) throw OptionProblem(LANGUAGES, "Select at least one language")
        languages.firstOrNull { !LANGUAGE_CODE.matches(it) }?.let { throw OptionProblem(LANGUAGES, "Invalid language code '$it'") }
        val dpi = options[DPI]?.trim()?.toIntOrNull() ?: DEFAULT_DPI
        if (dpi !in MIN_DPI..MAX_DPI) throw OptionProblem(DPI, "Resolution must be $MIN_DPI to $MAX_DPI dpi")
        val timeout = options[PAGE_TIMEOUT]?.trim()?.toIntOrNull() ?: DEFAULT_TIMEOUT
        if (timeout !in MIN_TIMEOUT..MAX_TIMEOUT) throw OptionProblem(PAGE_TIMEOUT, "Timeout must be $MIN_TIMEOUT to $MAX_TIMEOUT seconds")
        return Settings(
            output, languages, options[PAGES].orEmpty(), dpi, options[DESKEW] == "true", options[SKIP_TEXT] != "false",
            timeout * MILLIS_PER_SECOND, options[ENGINE_PATH].orEmpty().trim().ifEmpty { null }, PdfPasswordOption.passwordFrom(request)
        )
    }

    private class Source(val document: PDDocument) : AutoCloseable {
        override fun close() = document.close()
    }

    private fun openSource(request: UtilityRequest, settings: Settings): Source {
        val input = request.input
        val isPdf = input.size >= PDF_MAGIC.size && (0 until minOf(input.size - PDF_MAGIC.size, MAGIC_WINDOW) + 1).any { offset ->
            PDF_MAGIC.indices.all { input[offset + it] == PDF_MAGIC[it] }
        }
        if (isPdf) {
            return when (val opened = PdfPasswordOption.open(input, settings.password, limits)) {
                is PdfOpenResult.Rejected -> throw OptionProblem(opened.finding.optionKey, opened.finding.reason)
                is PdfOpenResult.Opened -> Source(opened.document)
            }
        }
        limits.checkSize(input.size.toLong())?.let { throw OptionProblem(null, it.reason) }
        return Source(imageDocument(input, settings.dpi))
    }

    private fun imageDocument(bytes: ByteArray, dpi: Int): PDDocument {
        val document = PDDocument()
        try {
            val stream = ImageIO.createImageInputStream(ByteArrayInputStream(bytes))
                ?: throw OptionProblem(null, "The input is neither a PDF nor a supported image (PNG, JPEG, TIFF, BMP, GIF)")
            stream.use {
                val readers = ImageIO.getImageReaders(stream)
                if (!readers.hasNext()) throw OptionProblem(null, "The input is neither a PDF nor a supported image (PNG, JPEG, TIFF, BMP, GIF)")
                val reader = readers.next()
                try {
                    reader.input = stream
                    val frames = reader.getNumImages(true)
                    limits.checkPages(frames)?.let { throw OptionProblem(null, it.reason) }
                    val jpeg = reader.formatName.equals("jpeg", true) && frames == 1
                    for (index in 0 until frames) {
                        val image = reader.read(index)
                        val width = (image.width * POINTS_PER_INCH / dpi).toFloat()
                        val height = (image.height * POINTS_PER_INCH / dpi).toFloat()
                        val page = PDPage(PDRectangle(width, height))
                        document.addPage(page)
                        val picture = if (jpeg) JPEGFactory.createFromByteArray(document, bytes) else LosslessFactory.createFromImage(document, image)
                        PDPageContentStream(document, page).use { it.drawImage(picture, 0f, 0f, width, height) }
                    }
                } finally {
                    reader.dispose()
                }
            }
            return document
        } catch (e: IOException) {
            document.close()
            throw OptionProblem(null, "The image could not be read: ${e.message}")
        } catch (e: RuntimeException) {
            document.close()
            throw e
        }
    }

    private class PageOutcome(val page: Int, val status: String, val words: List<OcrWord>, val text: String, val confidence: Double?, val failure: String?)

    private fun recognize(request: UtilityRequest, settings: Settings, engine: OcrEngine, document: PDDocument, temp: Path): UtilityResult {
        val pages = PdfExtraction.parsePages(settings.pages, document.numberOfPages).first
        val renderer = PDFRenderer(document)
        val outcomes = ArrayList<PageOutcome>()
        val languages = settings.languages.joinToString("+")
        val cancelled = { request.cancellation.cancelled }
        request.progress.report(PROGRESS_OPENED)
        for ((position, number) in pages.withIndex()) {
            if (cancelled()) throw CancellationException(ID)
            val index = number - 1
            val outcome = try {
                val existing = if (settings.skipText) pageText(document, number) else ""
                if (existing.isNotBlank()) {
                    PageOutcome(number, STATUS_SKIPPED, emptyList(), existing.trim(), null, null)
                } else {
                    ocrPage(document, renderer, index, number, settings, engine, languages, temp, cancelled)
                }
            } catch (e: OcrCancelled) {
                throw CancellationException(ID)
            } catch (e: OcrFailure) {
                PageOutcome(number, STATUS_FAILED, emptyList(), "", null, e.message.orEmpty())
            } catch (e: IOException) {
                PageOutcome(number, STATUS_FAILED, emptyList(), "", null, e.message.orEmpty())
            }
            outcomes += outcome
            request.progress.report(PROGRESS_OPENED + (PROGRESS_DONE - PROGRESS_OPENED - 1) * (position + 1) / pages.size)
        }
        val bytes = if (settings.output == OUTPUT_PDF) {
            for (outcome in outcomes) {
                if (outcome.words.isNotEmpty()) PdfOcrTextLayer.add(document, document.getPage(outcome.page - 1), outcome.words, settings.dpi)
            }
            val out = ByteArrayOutputStream()
            document.save(out)
            out.toByteArray()
        } else {
            outcomes.joinToString("\n") { "--- Page ${it.page} ---\n${it.text}\n" }.toByteArray(Charsets.UTF_8)
        }
        request.progress.report(PROGRESS_DONE)
        return result(settings, engine, outcomes, bytes)
    }

    private fun pageText(document: PDDocument, number: Int): String {
        val stripper = PDFTextStripper()
        stripper.startPage = number
        stripper.endPage = number
        return stripper.getText(document)
    }

    private fun ocrPage(
        document: PDDocument,
        renderer: PDFRenderer,
        index: Int,
        number: Int,
        settings: Settings,
        engine: OcrEngine,
        languages: String,
        temp: Path,
        cancelled: () -> Boolean
    ): PageOutcome {
        val box = document.getPage(index).cropBox
        val pixels = box.width.toDouble() * settings.dpi / POINTS_PER_INCH * (box.height.toDouble() * settings.dpi / POINTS_PER_INCH)
        if (pixels > MAX_PIXELS) throw OcrFailure("page would need more than $MAX_PIXELS pixels at ${settings.dpi} dpi; lower the resolution")
        var image = renderer.renderImageWithDPI(index, settings.dpi.toFloat(), ImageType.RGB)
        var angle = 0.0
        if (settings.deskew) {
            angle = Deskew.estimate(image)
            if (angle != 0.0) image = Deskew.rotate(image, angle)
        }
        val file = temp.resolve("page-$number.png")
        if (!ImageIO.write(image, "png", file.toFile())) throw OcrFailure("the page image could not be written")
        val raw = engine.recognize(file, languages, settings.dpi, settings.timeoutMillis.toLong(), cancelled)
        Files.deleteIfExists(file)
        val words = if (angle == 0.0) raw else raw.map { Deskew.unrotate(it, angle, image.width, image.height) }
        val confident = words.filter { it.confidence >= 0 }
        val mean = if (confident.isEmpty()) null else confident.sumOf { it.confidence } / confident.size
        return PageOutcome(number, STATUS_RECOGNIZED, words, textOf(words), mean, null)
    }

    private fun textOf(words: List<OcrWord>): String {
        val lines = LinkedHashMap<String, MutableList<String>>()
        words.forEach { lines.getOrPut(it.lineKey) { ArrayList() } += it.text }
        return lines.values.joinToString("\n") { it.joinToString(" ") }
    }

    private fun result(settings: Settings, engine: OcrEngine, outcomes: List<PageOutcome>, bytes: ByteArray): UtilityResult {
        val failed = outcomes.filter { it.failure != null }
        val skipped = outcomes.filter { it.status == STATUS_SKIPPED }
        val warnings = failed.map { "Page ${it.page} failed: ${it.failure}" } +
            skipped.map { "Page ${it.page} already has text and was left unchanged" }
        val details = LinkedHashMap<String, String>()
        details["engine"] = engine.version
        details["languages"] = settings.languages.joinToString("+")
        details["pagesRecognized"] = outcomes.count { it.status == STATUS_RECOGNIZED }.toString()
        details["pagesSkipped"] = skipped.joinToString(",") { it.page.toString() }
        details["failedPages"] = failed.joinToString(",") { "${it.page}: ${it.failure}" }
        val scored = outcomes.mapNotNull { it.confidence }
        details["meanConfidence"] = if (scored.isEmpty()) "" else "%.1f".format(scored.average())
        outcomes.forEach { outcome ->
            outcome.confidence?.let { details["page.${outcome.page}.confidence"] = "%.1f".format(it) }
            details["page.${outcome.page}.words"] = outcome.words.size.toString()
        }
        details["fileName"] = if (settings.output == OUTPUT_PDF) "searchable.pdf" else "ocr.txt"
        val rows = outcomes.map { outcome ->
            val value = when {
                outcome.failure != null -> "failed: ${outcome.failure}"
                outcome.status == STATUS_SKIPPED -> "skipped (has text)"
                else -> "${outcome.words.size} words" + (outcome.confidence?.let { ", confidence ${"%.1f".format(it)}" } ?: "")
            }
            "Page ${outcome.page}" to value
        }
        val pdf = settings.output == OUTPUT_PDF
        return UtilityResult(
            bytes, SyntaxStyle.NONE, details, warnings, PreviewModel.KeyValueTable(rows),
            if (pdf) OutputKind.BINARY else OutputKind.TEXT, if (pdf) "pdf" else "txt", if (pdf) "application/pdf" else "text/plain"
        )
    }

    private fun createTempFolder(): Path =
        try {
            Files.createTempDirectory("devutils-ocr-", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
        } catch (e: UnsupportedOperationException) {
            Files.createTempDirectory("devutils-ocr-")
        }

    private fun deleteTree(folder: Path) {
        try {
            Files.walk(folder).use { stream -> stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        } catch (e: IOException) {
        }
    }

    private class Settings(
        val output: String,
        val languages: List<String>,
        val pages: String,
        val dpi: Int,
        val deskew: Boolean,
        val skipText: Boolean,
        val timeoutMillis: Int,
        val enginePath: String?,
        val password: String
    )

    private class OptionProblem(val key: String?, message: String) : RuntimeException(message)

    private object Deskew {
        private const val MAX_ANGLE = 5.0
        private const val STEP = 0.5
        private const val SAMPLE_WIDTH = 800
        private const val DARK = 128
        private const val MIN_SAMPLES = 50

        fun estimate(image: BufferedImage): Double {
            val factor = if (image.width > SAMPLE_WIDTH) SAMPLE_WIDTH.toDouble() / image.width else 1.0
            val width = (image.width * factor).toInt().coerceAtLeast(1)
            val height = (image.height * factor).toInt().coerceAtLeast(1)
            val small = BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY)
            val g = small.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(image, 0, 0, width, height, null)
            g.dispose()
            val xs = ArrayList<Int>()
            val ys = ArrayList<Int>()
            for (y in 0 until height) for (x in 0 until width) {
                if (small.raster.getSample(x, y, 0) < DARK) {
                    xs += x
                    ys += y
                }
            }
            if (xs.size < MIN_SAMPLES) return 0.0
            var best = 0.0
            var bestScore = -1.0
            var angle = -MAX_ANGLE
            while (angle <= MAX_ANGLE + 1e-9) {
                val radians = Math.toRadians(angle)
                val sin = Math.sin(radians)
                val cos = Math.cos(radians)
                val bins = DoubleArray(height + width + 2)
                val offset = width / 2 + 1
                for (i in xs.indices) {
                    val row = (xs[i] * sin + ys[i] * cos).toInt() + offset
                    if (row in bins.indices) bins[row] += 1.0
                }
                val score = bins.sumOf { it * it }
                if (score > bestScore + 1e-9) {
                    bestScore = score
                    best = angle
                }
                angle += STEP
            }
            return if (Math.abs(best) < STEP) 0.0 else best
        }

        fun rotate(image: BufferedImage, degrees: Double): BufferedImage {
            val out = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
            val g = out.createGraphics()
            g.color = Color.WHITE
            g.fillRect(0, 0, out.width, out.height)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(image, AffineTransform.getRotateInstance(Math.toRadians(degrees), image.width / 2.0, image.height / 2.0), null)
            g.dispose()
            return out
        }

        fun unrotate(word: OcrWord, degrees: Double, width: Int, height: Int): OcrWord {
            val transform = AffineTransform.getRotateInstance(-Math.toRadians(degrees), width / 2.0, height / 2.0)
            val point = doubleArrayOf(word.left + word.width / 2, word.top + word.height / 2)
            transform.transform(point, 0, point, 0, 1)
            return word.copy(left = point[0] - word.width / 2, top = point[1] - word.height / 2)
        }
    }

    companion object {
        const val ID = "pdf.ocr"
        const val OUTPUT = "output"
        const val LANGUAGES = "languages"
        const val PAGES = "pages"
        const val DPI = "dpi"
        const val DESKEW = "deskew"
        const val SKIP_TEXT = "skipTextPages"
        const val PAGE_TIMEOUT = "pageTimeoutSeconds"
        const val ENGINE_PATH = "tesseractPath"
        const val OUTPUT_PDF = "Searchable PDF"
        const val OUTPUT_TEXT = "Plain text"
        val OUTPUTS: List<String> = listOf(OUTPUT_PDF, OUTPUT_TEXT)
        const val DEFAULT_LANGUAGE = "eng"
        const val MIN_DPI = 72
        const val MAX_DPI = 600
        const val DEFAULT_DPI = 300
        const val MIN_TIMEOUT = 5
        const val MAX_TIMEOUT = 3600
        const val DEFAULT_TIMEOUT = 120
        const val STATUS_RECOGNIZED = "recognized"
        const val STATUS_SKIPPED = "skipped"
        const val STATUS_FAILED = "failed"

        private const val PROGRESS_OPENED = 5
        private const val PROGRESS_DONE = 100
        private const val MILLIS_PER_SECOND = 1000
        private const val POINTS_PER_INCH = 72.0
        private const val MAX_PIXELS = 150_000_000.0
        private const val MAGIC_WINDOW = 1024
        private val PDF_MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)
        private val LANGUAGE_CODE = Regex("[A-Za-z0-9_]{2,40}")
    }
}
