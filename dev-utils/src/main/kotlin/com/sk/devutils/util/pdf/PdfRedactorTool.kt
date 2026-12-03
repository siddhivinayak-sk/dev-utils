package com.sk.devutils.util.pdf

import com.sk.devutils.util.inspect.RegexCancelledException
import com.sk.devutils.util.inspect.RegexGuard
import com.sk.devutils.util.inspect.RegexTimeoutException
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
import com.sk.devutils.util.spi.Verdict
import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentInformation
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.Color
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CancellationException
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import javax.imageio.ImageIO

class PdfRedactorTool(private val limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT) : Utility {

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = "PDF Redactor",
        category = UtilityCategory.PDF,
        summary = "Permanently remove text, images and graphics from areas of a PDF and verify that they are gone",
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(ACTION, "Action", ACTIONS, ACTION_PREVIEW, rawLabels = true),
            UtilityOption.TextField(
                REGIONS, "Regions, one per line as page|x|y|width|height in points from the lower left corner (page may be all)",
                "", required = false, rows = 4
            ),
            UtilityOption.TextField(SEARCH_TEXT, "Search text or regular expression, one per line", "", required = false, rows = 3),
            UtilityOption.Choice(SEARCH_MODE, "Search mode", SEARCH_MODES, MODE_LITERAL, rawLabels = true),
            UtilityOption.Toggle(MATCH_CASE, "Match case", false),
            UtilityOption.Toggle(WHOLE_WORD, "Whole word", false),
            UtilityOption.TextField(FILL_COLOR, "Fill colour (hex RRGGBB)", DEFAULT_FILL, required = false),
            UtilityOption.TextField(OVERLAY_TEXT, "Overlay text (optional)", "", required = false),
            UtilityOption.Toggle(RASTERIZE, "Rasterize redacted pages", false),
            UtilityOption.IntRange(DPI, "Rasterize resolution (dpi)", MIN_DPI, MAX_DPI, DEFAULT_DPI, OptionCondition.IsTrue(RASTERIZE)),
            UtilityOption.Toggle(REMOVE_HIDDEN, "Remove hidden data", false),
            UtilityOption.MultiChoice(
                HIDDEN_DATA, "Hidden data to remove", HIDDEN_ITEMS, emptyList(),
                visibleWhen = OptionCondition.IsTrue(REMOVE_HIDDEN), rawLabels = true
            ),
            UtilityOption.Toggle(
                CONFIRM, "I understand that the removal is irreversible", false,
                OptionCondition.Equals(ACTION, ACTION_APPLY)
            ),
            PdfPasswordOption.option("Password"),
            UtilityOption.TextField(SOURCE_PATH, "Input file path (optional, protects the input from being overwritten)", "", required = false),
            UtilityOption.TextField(TARGET, "Output file path (optional)", "", required = false),
            UtilityOption.Toggle(OVERWRITE, "Overwrite an existing output file", false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = false
    )

    override fun supportsStreaming(): Boolean = false

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        if (request.input.isEmpty()) return listOf(UtilityFinding(null, "No PDF input given", emptyList(), null))
        return try {
            val settings = parseSettings(request)
            when (val opened = PdfPasswordOption.open(request.input, settings.password, limits)) {
                is PdfOpenResult.Rejected -> listOf(opened.finding)
                is PdfOpenResult.Opened -> opened.document.use { checkRegions(settings, it.numberOfPages) }
            }
        } catch (e: OptionProblem) {
            listOf(UtilityFinding(e.key, e.message.orEmpty(), emptyList(), null))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val settings = parseSettings(request)
        val opened = PdfPasswordOption.open(request.input, settings.password, limits) as PdfOpenResult.Opened
        val result = opened.document.use { work(request, settings, it) }
        if (settings.action == ACTION_APPLY) settings.target?.let { Files.write(it, result.output) }
        request.progress.report(PROGRESS_DONE)
        return result
    }

    private fun checkRegions(settings: Settings, pages: Int): List<UtilityFinding> {
        val bad = settings.regions.firstOrNull { it.page != null && it.page !in 1..pages } ?: return emptyList()
        return listOf(UtilityFinding(REGIONS, "Page ${bad.page} is outside the document, which has $pages pages", emptyList(), null))
    }

    private fun parseSettings(request: UtilityRequest): Settings {
        val options = request.options
        val action = options[ACTION] ?: ACTION_PREVIEW
        if (action !in ACTIONS) throw OptionProblem(ACTION, "Unknown action '$action'")
        val regions = options[REGIONS].orEmpty().lines().filter { it.isNotBlank() }.map { parseRegion(it) }
        val terms = options[SEARCH_TEXT].orEmpty().lines().filter { it.isNotEmpty() }
        val regex = options[SEARCH_MODE] == MODE_REGEX
        val matchCase = options[MATCH_CASE] == "true"
        val wholeWord = options[WHOLE_WORD] == "true"
        val patterns = terms.map { compile(it, regex, matchCase, wholeWord) }
        val fill = parseColor(options[FILL_COLOR].orEmpty().ifBlank { DEFAULT_FILL })
        val overlay = options[OVERLAY_TEXT].orEmpty()
        if (overlay.isNotEmpty()) {
            try {
                PDType1Font(Standard14Fonts.FontName.HELVETICA).encode(overlay)
            } catch (e: IllegalArgumentException) {
                throw OptionProblem(OVERLAY_TEXT, "The overlay text contains characters the built-in Helvetica font cannot draw")
            }
        }
        val dpi = (options[DPI]?.trim()?.toIntOrNull() ?: DEFAULT_DPI)
        if (dpi !in MIN_DPI..MAX_DPI) throw OptionProblem(DPI, "Resolution must be $MIN_DPI to $MAX_DPI dpi")
        val hidden = if (options[REMOVE_HIDDEN] == "true") {
            val multi = descriptor.options.filterIsInstance<UtilityOption.MultiChoice>().first { it.key == HIDDEN_DATA }
            val unknown = multi.unknownEntries(options[HIDDEN_DATA])
            if (unknown.isNotEmpty()) throw OptionProblem(HIDDEN_DATA, "Unknown hidden data item '${unknown.first()}'")
            multi.selectionOf(options[HIDDEN_DATA])
        } else {
            emptyList()
        }
        val source = options[SOURCE_PATH].orEmpty().trim().takeIf { it.isNotEmpty() }?.let { Paths.get(it) }
        val target = options[TARGET].orEmpty().trim().takeIf { it.isNotEmpty() }?.let { Paths.get(it) }
        val confirm = options[CONFIRM] == "true"
        if (action == ACTION_APPLY) {
            if (!confirm) throw OptionProblem(CONFIRM, "Redaction is irreversible; confirm that you want to apply it")
            if (target != null) {
                if (source != null && samePath(source, target)) {
                    throw OptionProblem(TARGET, "The output path equals the input path; redaction always writes a new file")
                }
                if (Files.exists(target) && options[OVERWRITE] != "true") {
                    throw OptionProblem(TARGET, "Output file '$target' already exists; choose another name or enable overwrite")
                }
            }
        }
        if (regions.isEmpty() && terms.isEmpty() && hidden.isEmpty()) {
            throw OptionProblem(REGIONS, "Add a region or a search text to redact")
        }
        return Settings(
            action, regions, terms, patterns, fill, overlay, options[RASTERIZE] == "true", dpi, hidden,
            target, PdfPasswordOption.passwordFrom(request)
        )
    }

    private fun samePath(a: Path, b: Path): Boolean =
        try {
            if (Files.exists(a) && Files.exists(b)) Files.isSameFile(a, b)
            else a.toAbsolutePath().normalize() == b.toAbsolutePath().normalize()
        } catch (e: IOException) {
            a.toAbsolutePath().normalize() == b.toAbsolutePath().normalize()
        }

    private fun parseRegion(line: String): RegionSpec {
        val parts = line.split('|', ',').map { it.trim() }
        val invalid = OptionProblem(REGIONS, "Invalid region '$line'; use page|x|y|width|height")
        if (parts.size != REGION_PARTS) throw invalid
        val page = if (parts[0].equals("all", true)) null else parts[0].toIntOrNull() ?: throw invalid
        val numbers = parts.drop(1).map { it.toFloatOrNull() ?: throw invalid }
        if (numbers[2] <= 0f || numbers[3] <= 0f) throw OptionProblem(REGIONS, "Region '$line' needs a positive width and height")
        return RegionSpec(page, numbers[0], numbers[1], numbers[2], numbers[3])
    }

    private fun parseColor(text: String): Color {
        val hex = text.trim().removePrefix("#")
        val value = if (hex.length == HEX_LENGTH) hex.toIntOrNull(HEX_RADIX) else null
        return Color(value ?: throw OptionProblem(FILL_COLOR, "Fill colour must be six hex digits such as 000000"))
    }

    private fun compile(term: String, regex: Boolean, matchCase: Boolean, wholeWord: Boolean): Pattern {
        var body = if (regex) term else Pattern.quote(term)
        if (wholeWord) body = "(?<![\\p{L}\\p{N}_])(?:$body)(?![\\p{L}\\p{N}_])"
        val flags = if (matchCase) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        return try {
            Pattern.compile(body, flags)
        } catch (e: PatternSyntaxException) {
            throw OptionProblem(SEARCH_TEXT, "Invalid regular expression: ${e.description}")
        }
    }

    private fun work(request: UtilityRequest, settings: Settings, document: PDDocument): UtilityResult {
        request.progress.report(PROGRESS_OPENED)
        val marks = buildMarks(request, settings, document)
        return if (settings.action == ACTION_PREVIEW) preview(settings, document, marks) else apply(request, settings, document, marks)
    }

    private fun buildMarks(request: UtilityRequest, settings: Settings, document: PDDocument): List<RedactionMark> {
        val marks = ArrayList<RedactionMark>()
        val pages = document.numberOfPages
        for (region in settings.regions) {
            val targets = if (region.page == null) (0 until pages) else listOf(region.page - 1)
            for (index in targets) {
                marks += RedactionMark(
                    marks.size, index, region.x, region.y, region.x + region.width, region.y + region.height,
                    "region", ""
                )
            }
        }
        if (settings.patterns.isEmpty()) return marks
        for (index in 0 until pages) {
            if (request.cancellation.cancelled) throw CancellationException(ID)
            val scan = RedactionScan(document, emptyList(), settings.fill, false, collect = true, apply = false)
            scan.scan(document.getPage(index))
            val text = PageText(scan.collected)
            for ((n, pattern) in settings.patterns.withIndex()) {
                searchPage(request, text, pattern, index, "search '${settings.terms[n]}'", marks)
            }
        }
        return marks
    }

    private fun searchPage(
        request: UtilityRequest,
        text: PageText,
        pattern: Pattern,
        page: Int,
        source: String,
        marks: MutableList<RedactionMark>
    ) {
        val guarded = RegexGuard.guard(text.text, RegexGuard.deadlineAfter(REGEX_TIMEOUT_MILLIS), request.cancellation)
        try {
            val matcher = pattern.matcher(guarded)
            while (matcher.find()) {
                if (matcher.end() == matcher.start()) continue
                val glyphs = (matcher.start() until matcher.end()).map { text.glyphOf[it] }.filter { it >= 0 }.distinct()
                    .map { text.glyphs[it] }.filter { it.hasBox }
                for (line in lines(glyphs)) {
                    val mark = RedactionMark(
                        marks.size, page, line.minOf { it.x0 }, line.minOf { it.y0 }, line.maxOf { it.x1 }, line.maxOf { it.y1 },
                        source, matcher.group()
                    )
                    val duplicate = marks.any {
                        it.page == page && it.x0 == mark.x0 && it.y0 == mark.y0 && it.x1 == mark.x1 && it.y1 == mark.y1
                    }
                    if (!duplicate) marks += mark
                }
            }
        } catch (e: RegexTimeoutException) {
            throw OptionProblem(SEARCH_TEXT, "The regular expression exceeded the time limit of 5 seconds")
        } catch (e: RegexCancelledException) {
            throw CancellationException(ID)
        } catch (e: StackOverflowError) {
            throw OptionProblem(SEARCH_TEXT, "The regular expression recursed too deeply for this input")
        }
    }

    private fun lines(glyphs: List<CollectedGlyph>): List<List<CollectedGlyph>> {
        val result = ArrayList<MutableList<CollectedGlyph>>()
        for (glyph in glyphs) {
            val current = result.lastOrNull()
            val height = (glyph.y1 - glyph.y0).coerceAtLeast(1f)
            if (current != null && Math.abs(glyph.centerY - current.last().centerY) <= height * LINE_TOLERANCE) {
                current += glyph
            } else {
                result += mutableListOf(glyph)
            }
        }
        return result
    }

    private fun preview(settings: Settings, document: PDDocument, marks: List<RedactionMark>): UtilityResult {
        val totals = Totals(marks.size)
        for (index in marks.map { it.page }.distinct().sorted()) {
            val pageMarks = marks.filter { it.page == index }
            val scan = RedactionScan(document, pageMarks, settings.fill, false, collect = false, apply = false)
            scan.scan(document.getPage(index))
            totals.absorb(scan.stats, pageMarks)
        }
        val report = StringBuilder("Redaction marks: ${marks.size}\n")
        marks.forEach { mark ->
            report.append("Mark ${mark.id + 1} (${mark.source}) page ${mark.page + 1} at (${fmt(mark.x0)}, ${fmt(mark.y0)})")
                .append(" size ${fmt(mark.x1 - mark.x0)} x ${fmt(mark.y1 - mark.y0)}")
                .append(": ${totals.glyphs[mark.id]} characters, ${totals.images[mark.id]} images, ${totals.others[mark.id]} other objects")
            if (mark.text.isNotEmpty()) report.append(", text '${mark.text}'")
            report.append('\n')
        }
        val details = mapOf(
            "marks" to marks.size.toString(),
            "characters" to totals.glyphs.sum().toString(),
            "images" to totals.images.sum().toString(),
            "otherObjects" to totals.others.sum().toString()
        )
        return UtilityResult(
            report.toString().toByteArray(Charsets.UTF_8), SyntaxStyle.NONE, details, emptyList(),
            previewImage(document, marks), OutputKind.TEXT, "txt", "text/plain"
        )
    }

    private fun previewImage(document: PDDocument, marks: List<RedactionMark>): PreviewModel? {
        val first = marks.firstOrNull()?.page ?: return null
        return try {
            val page = document.getPage(first)
            val image = PDFRenderer(document).renderImageWithDPI(first, PREVIEW_DPI, ImageType.RGB)
            val g = image.createGraphics()
            g.color = Color(PREVIEW_RED, 0, 0, PREVIEW_ALPHA)
            for (mark in marks.filter { it.page == first }) {
                val box = pixelBox(page, mark, PREVIEW_DPI / POINTS_PER_INCH)
                g.fillRect(box[0], box[1], box[2], box[3])
            }
            g.dispose()
            val out = ByteArrayOutputStream()
            ImageIO.write(image, "png", out)
            PreviewModel.Image(out.toByteArray(), image.width, image.height, "PNG")
        } catch (e: IOException) {
            null
        }
    }

    private fun pixelBox(page: PDPage, mark: RedactionMark, scale: Float): IntArray {
        val box = page.cropBox
        val w = box.width
        val h = box.height
        val corners = listOf(mark.x0 to mark.y0, mark.x1 to mark.y0, mark.x1 to mark.y1, mark.x0 to mark.y1).map { (x, y) ->
            val u = x - box.lowerLeftX
            val v = y - box.lowerLeftY
            when (((page.rotation % FULL_TURN) + FULL_TURN) % FULL_TURN) {
                QUARTER -> v to u
                HALF -> (w - u) to v
                THREE_QUARTERS -> (h - v) to (w - u)
                else -> u to (h - v)
            }
        }
        val left = corners.minOf { it.first } * scale
        val top = corners.minOf { it.second } * scale
        val right = corners.maxOf { it.first } * scale
        val bottom = corners.maxOf { it.second } * scale
        return intArrayOf(left.toInt(), top.toInt(), (right - left).toInt().coerceAtLeast(1), (bottom - top).toInt().coerceAtLeast(1))
    }

    private fun apply(request: UtilityRequest, settings: Settings, document: PDDocument, marks: List<RedactionMark>): UtilityResult {
        if (marks.isEmpty() && settings.hidden.isEmpty()) {
            throw IllegalArgumentException("No redaction marks were found; nothing to redact")
        }
        val warnings = mutableListOf("Redaction is irreversible: the removed content cannot be recovered")
        if (document.signatureDictionaries.isNotEmpty()) {
            warnings += "The input has digital signatures; the redaction invalidates them"
        }
        val markedPages = marks.map { it.page }.distinct().sorted()
        if (settings.rasterize) checkRasterSize(document, markedPages, settings.dpi)
        val layers = "hidden-layers" in settings.hidden
        val totals = Totals(marks.size)
        var annotationsRemoved = 0
        var hiddenBlocks = 0
        val pages = document.numberOfPages
        for (index in 0 until pages) {
            if (request.cancellation.cancelled) throw CancellationException(ID)
            val pageMarks = marks.filter { it.page == index }
            if (pageMarks.isEmpty() && !layers) continue
            val page = document.getPage(index)
            val scan = RedactionScan(document, pageMarks, settings.fill, layers, collect = false, apply = true)
            scan.scan(page)
            scan.rewrite()
            totals.absorb(scan.stats, pageMarks)
            hiddenBlocks += scan.stats.hiddenBlocks
            if (pageMarks.isNotEmpty()) {
                annotationsRemoved += removeAnnotations(document, page, pageMarks)
                overlay(document, page, pageMarks, settings)
            }
            request.progress.report(PROGRESS_OPENED + (PROGRESS_APPLIED - PROGRESS_OPENED) * (index + 1) / pages)
        }
        if (settings.rasterize) markedPages.forEach { rasterize(document, it, settings.dpi) }
        val hiddenRemoved = removeHidden(document, settings.hidden, marks, hiddenBlocks)
        val saved = ByteArrayOutputStream()
        document.save(saved)
        val bytes = saved.toByteArray()
        request.progress.report(PROGRESS_SAVED)
        val remaining = verify(bytes, settings, marks, markedPages)
        val verified = remaining.isEmpty()
        val others = totals.others.sum() + annotationsRemoved
        if (!verified) {
            warnings += "Remaining content found after redaction; enable \"Rasterize redacted pages\" and run again"
            warnings += remaining.map { "Remaining content: $it" }
        }
        val details = mapOf(
            "marks" to marks.size.toString(),
            "charactersRemoved" to totals.characters.toString(),
            "imagesChanged" to totals.images.sum().toString(),
            "otherObjectsRemoved" to others.toString(),
            "hiddenDataRemoved" to hiddenRemoved.joinToString("; "),
            "verification" to if (verified) Verdict.DETAIL_VERIFIED else "remaining content found",
            "fileName" to "redacted.pdf"
        )
        val rows = details.entries.filter { it.key != "fileName" }.map { it.key to it.value }
        return UtilityResult(
            bytes, SyntaxStyle.NONE, details, warnings, PreviewModel.KeyValueTable(rows),
            OutputKind.BINARY, "pdf", "application/pdf",
            if (verified) Verdict.VALID else Verdict.invalid("remaining content found: ${remaining.joinToString("; ")}")
        )
    }

    private fun checkRasterSize(document: PDDocument, pages: List<Int>, dpi: Int) {
        for (index in pages) {
            val box = document.getPage(index).cropBox
            val pixels = (box.width * dpi / POINTS_PER_INCH).toDouble() * (box.height * dpi / POINTS_PER_INCH).toDouble()
            if (pixels > MAX_RASTER_PIXELS) {
                throw OptionProblem(DPI, "Page ${index + 1} would need more than $MAX_RASTER_PIXELS pixels at $dpi dpi; lower the resolution")
            }
        }
    }

    private fun removeAnnotations(document: PDDocument, page: PDPage, marks: List<RedactionMark>): Int {
        val annotations = page.annotations
        val kept = ArrayList<PDAnnotation>()
        val widgets = ArrayList<PDAnnotationWidget>()
        var removed = 0
        for (annotation in annotations) {
            val rect = annotation.rectangle
            val hit = rect != null && marks.any { it.intersects(rect.lowerLeftX, rect.lowerLeftY, rect.upperRightX, rect.upperRightY) }
            if (hit) {
                removed++
                if (annotation is PDAnnotationWidget) widgets += annotation
            } else {
                kept += annotation
            }
        }
        if (removed > 0) {
            page.annotations = kept
            removeFields(document, widgets)
        }
        return removed
    }

    private fun removeFields(document: PDDocument, widgets: List<PDAnnotationWidget>) {
        val form = document.documentCatalog.acroForm ?: return
        if (widgets.isEmpty()) return
        val gone = { w: PDAnnotationWidget -> widgets.any { it.cosObject === w.cosObject } }
        for (field in form.fieldTree.filterIsInstance<PDTerminalField>().toList()) {
            val own = field.widgets
            if (own.none(gone)) continue
            val remaining = own.filterNot(gone)
            if (remaining.isNotEmpty()) {
                field.widgets = remaining
                continue
            }
            val parent = field.parent
            if (parent != null) {
                parent.children = parent.children.filter { it.cosObject !== field.cosObject }
            } else {
                form.fields = form.fields.filter { it.cosObject !== field.cosObject }
            }
        }
    }

    private fun overlay(document: PDDocument, page: PDPage, marks: List<RedactionMark>, settings: Settings) {
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.setNonStrokingColor(settings.fill)
            for (mark in marks) {
                cs.addRect(mark.x0, mark.y0, mark.x1 - mark.x0, mark.y1 - mark.y0)
                cs.fill()
            }
            if (settings.overlay.isEmpty()) return@use
            val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
            val luminance = (settings.fill.red * LUMA_R + settings.fill.green * LUMA_G + settings.fill.blue * LUMA_B) / MAX_CHANNEL
            val textColor = if (luminance < LUMA_THRESHOLD) Color.WHITE else Color.BLACK
            val unit = font.getStringWidth(settings.overlay) / THOUSAND
            for (mark in marks) {
                val width = mark.x1 - mark.x0
                val height = mark.y1 - mark.y0
                val size = minOf(height * TEXT_FILL, if (unit > 0f) width / unit else height)
                if (size < MIN_OVERLAY_SIZE) continue
                cs.beginMarkedContent(COSName.getPDFName(RedactionScan.OVERLAY_TAG))
                cs.beginText()
                cs.setFont(font, size)
                cs.setNonStrokingColor(textColor)
                cs.newLineAtOffset(mark.x0 + (width - unit * size) / 2f, mark.y0 + (height - size) / 2f + size * BASELINE_SHIFT)
                cs.showText(settings.overlay)
                cs.endText()
                cs.endMarkedContent()
            }
        }
    }

    private fun rasterize(document: PDDocument, index: Int, dpi: Int) {
        val page = document.getPage(index)
        val image = PDFRenderer(document).renderImageWithDPI(index, dpi.toFloat(), ImageType.RGB)
        removeFields(document, page.annotations.filterIsInstance<PDAnnotationWidget>())
        val dictionary = page.cosObject
        RASTER_RESET_KEYS.forEach { dictionary.removeItem(COSName.getPDFName(it)) }
        page.mediaBox = PDRectangle(image.width * POINTS_PER_INCH / dpi, image.height * POINTS_PER_INCH / dpi)
        page.resources = PDResources()
        val picture = LosslessFactory.createFromImage(document, image)
        PDPageContentStream(document, page).use {
            it.drawImage(picture, 0f, 0f, page.mediaBox.width, page.mediaBox.height)
        }
    }

    private fun removeHidden(document: PDDocument, selected: List<String>, marks: List<RedactionMark>, hiddenBlocks: Int): List<String> {
        val removed = mutableListOf<String>()
        val catalog = document.documentCatalog
        if ("document-information" in selected) {
            if (document.documentInformation.metadataKeys.isNotEmpty()) {
                document.documentInformation = PDDocumentInformation()
                removed += "document information"
            }
        }
        if ("xmp-metadata" in selected && catalog.metadata != null) {
            catalog.metadata = null
            removed += "XMP metadata"
        }
        if ("attachments" in selected) {
            var count = 0
            val names = catalog.names
            if (names != null && names.embeddedFiles != null) {
                names.embeddedFiles = null
                count++
            }
            if (catalog.cosObject.getDictionaryObject(COSName.getPDFName("AF")) != null) {
                catalog.cosObject.removeItem(COSName.getPDFName("AF"))
                count++
            }
            count += removeAnnotationsWhere(document) { it.subtype == "FileAttachment" }
            if (count > 0) removed += "attachments ($count)"
        }
        if ("hidden-layers" in selected && hiddenBlocks > 0) removed += "hidden layer content ($hiddenBlocks blocks)"
        if ("javascript" in selected) {
            val count = removeJavaScript(document)
            if (count > 0) removed += "JavaScript ($count)"
        }
        if ("comments" in selected) {
            val count = removeAnnotationsWhere(document) { it.subtype != "Link" && it.subtype != "Widget" }
            if (count > 0) removed += "comments ($count)"
        }
        if ("thumbnails" in selected) {
            var count = 0
            for (page in document.pages) {
                if (page.cosObject.getDictionaryObject(COSName.getPDFName("Thumb")) != null) {
                    page.cosObject.removeItem(COSName.getPDFName("Thumb"))
                    count++
                }
            }
            if (count > 0) removed += "thumbnails ($count)"
        }
        if ("bookmarks" in selected) {
            val count = removeBookmarks(document, marks)
            if (count > 0) removed += "bookmarks ($count)"
        }
        return removed
    }

    private fun removeAnnotationsWhere(document: PDDocument, predicate: (PDAnnotation) -> Boolean): Int {
        var count = 0
        for (page in document.pages) {
            val annotations = page.annotations
            val kept = annotations.filterNot(predicate)
            if (kept.size != annotations.size) {
                count += annotations.size - kept.size
                page.annotations = kept
            }
        }
        return count
    }

    private fun removeJavaScript(document: PDDocument): Int {
        var count = 0
        val catalog = document.documentCatalog
        val names = catalog.names
        if (names != null && names.cosObject.getDictionaryObject(COSName.getPDFName("JavaScript")) != null) {
            names.cosObject.removeItem(COSName.getPDFName("JavaScript"))
            count++
        }
        val root = catalog.cosObject
        if (root.getDictionaryObject(COSName.getPDFName("AA")) != null) {
            root.removeItem(COSName.getPDFName("AA"))
            count++
        }
        val open = root.getDictionaryObject(COSName.getPDFName("OpenAction"))
        if (open is COSDictionary && isJavaScript(open)) {
            root.removeItem(COSName.getPDFName("OpenAction"))
            count++
        }
        for (page in document.pages) {
            if (page.cosObject.getDictionaryObject(COSName.getPDFName("AA")) != null) {
                page.cosObject.removeItem(COSName.getPDFName("AA"))
                count++
            }
            for (annotation in page.annotations) {
                val dictionary = annotation.cosObject
                if (dictionary.getDictionaryObject(COSName.getPDFName("AA")) != null) {
                    dictionary.removeItem(COSName.getPDFName("AA"))
                    count++
                }
                val action = dictionary.getDictionaryObject(COSName.getPDFName("A"))
                if (action is COSDictionary && isJavaScript(action)) {
                    dictionary.removeItem(COSName.getPDFName("A"))
                    count++
                }
            }
        }
        return count
    }

    private fun isJavaScript(action: COSDictionary): Boolean =
        action.getNameAsString(COSName.getPDFName("S")) == "JavaScript"

    private fun removeBookmarks(document: PDDocument, marks: List<RedactionMark>): Int {
        val outline = document.documentCatalog.documentOutline ?: return 0
        val texts = marks.map { it.text }.filter { it.isNotBlank() }
        var dropped = 0
        fun doomed(item: PDOutlineItem): Boolean {
            val title = item.title.orEmpty()
            if (texts.any { title.contains(it, ignoreCase = true) }) return true
            val destination = try { item.destination ?: (item.action as? org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo)?.destination } catch (e: IOException) { null }
            val xyz = destination as? PDPageXYZDestination ?: return false
            val page = try { xyz.page } catch (e: Exception) { null } ?: return false
            val index = document.pages.indexOf(page)
            if (xyz.left < 0 || xyz.top < 0) return false
            return marks.any { it.page == index && it.contains(xyz.left.toFloat(), xyz.top.toFloat()) }
        }
        fun copy(from: PDOutlineNode, to: PDOutlineNode) {
            var child = from.firstChild
            while (child != null) {
                if (doomed(child)) {
                    dropped++
                } else {
                    val item = PDOutlineItem()
                    item.title = child.title
                    item.destination = child.destination
                    item.action = child.action
                    item.textColor = child.textColor
                    item.setBold(child.isBold)
                    item.setItalic(child.isItalic)
                    copy(child, item)
                    to.addLast(item)
                    if (child.isNodeOpen) item.openNode()
                }
                child = child.nextSibling
            }
        }
        val rebuilt = PDDocumentOutline()
        copy(outline, rebuilt)
        if (dropped > 0) {
            rebuilt.openNode()
            document.documentCatalog.documentOutline = rebuilt
        }
        return dropped
    }

    private fun verify(bytes: ByteArray, settings: Settings, marks: List<RedactionMark>, markedPages: List<Int>): List<String> {
        val remaining = mutableListOf<String>()
        Loader.loadPDF(bytes, settings.password).use { output ->
            for (index in markedPages) {
                val scan = RedactionScan(output, emptyList(), settings.fill, false, collect = true, apply = false)
                scan.scan(output.getPage(index))
                for (mark in marks.filter { it.page == index }) {
                    val text = scan.collected.filter { mark.contains(it.centerX, it.centerY) }.joinToString("") { it.text }.trim()
                    if (text.isNotBlank()) remaining += "page ${index + 1}: '$text'"
                }
            }
            if (settings.patterns.isNotEmpty()) {
                for (index in 0 until output.numberOfPages) {
                    val stripper = PDFTextStripper().also { it.startPage = index + 1; it.endPage = index + 1 }
                    var pageText = stripper.getText(output)
                    if (settings.overlay.isNotEmpty()) pageText = pageText.replace(settings.overlay, "")
                    for (pattern in settings.patterns) {
                        val matcher = pattern.matcher(RegexGuard.guard(pageText, RegexGuard.deadlineAfter(REGEX_TIMEOUT_MILLIS)))
                        try {
                            while (matcher.find()) {
                                if (matcher.end() > matcher.start()) remaining += "page ${index + 1}: '${matcher.group()}'"
                            }
                        } catch (e: RegexTimeoutException) {
                            remaining += "page ${index + 1}: search timed out"
                        }
                    }
                }
            }
        }
        return remaining.distinct()
    }

    private fun fmt(value: Float): String = String.format(java.util.Locale.ROOT, "%.1f", value)

    private class PageText(val glyphs: List<CollectedGlyph>) {
        val text: String
        val glyphOf: IntArray

        init {
            val builder = StringBuilder()
            val map = ArrayList<Int>()
            var run = -1
            glyphs.forEachIndexed { i, glyph ->
                if (run != -1 && glyph.run != run) {
                    builder.append('\n')
                    map += -1
                }
                run = glyph.run
                glyph.text.forEach {
                    builder.append(it)
                    map += i
                }
            }
            text = builder.toString()
            glyphOf = map.toIntArray()
        }
    }

    private class Totals(count: Int) {
        val glyphs = IntArray(count)
        val images = IntArray(count)
        val others = IntArray(count)
        var characters = 0

        fun absorb(stats: ScanStats, pageMarks: List<RedactionMark>) {
            characters += stats.characters
            pageMarks.forEachIndexed { i, mark ->
                glyphs[mark.id] += stats.glyphsPerMark[i]
                images[mark.id] += stats.imagesPerMark[i]
                others[mark.id] += stats.othersPerMark[i]
            }
        }
    }

    private class RegionSpec(val page: Int?, val x: Float, val y: Float, val width: Float, val height: Float)

    private class Settings(
        val action: String,
        val regions: List<RegionSpec>,
        val terms: List<String>,
        val patterns: List<Pattern>,
        val fill: Color,
        val overlay: String,
        val rasterize: Boolean,
        val dpi: Int,
        val hidden: List<String>,
        val target: Path?,
        val password: String
    )

    private class OptionProblem(val key: String?, message: String) : RuntimeException(message)

    companion object {
        const val ID = "pdf.redactor"
        const val ACTION = "action"
        const val REGIONS = "regions"
        const val SEARCH_TEXT = "searchText"
        const val SEARCH_MODE = "searchMode"
        const val MATCH_CASE = "matchCase"
        const val WHOLE_WORD = "wholeWord"
        const val FILL_COLOR = "fillColor"
        const val OVERLAY_TEXT = "overlayText"
        const val RASTERIZE = "rasterize"
        const val DPI = "dpi"
        const val REMOVE_HIDDEN = "removeHidden"
        const val HIDDEN_DATA = "hiddenData"
        const val CONFIRM = "confirm"
        const val SOURCE_PATH = "sourcePath"
        const val TARGET = "target"
        const val OVERWRITE = "overwrite"

        const val ACTION_PREVIEW = "preview"
        const val ACTION_APPLY = "apply"
        const val MODE_LITERAL = "literal"
        const val MODE_REGEX = "regex"

        const val PROGRESS_OPENED = 10
        const val PROGRESS_APPLIED = 80
        const val PROGRESS_SAVED = 90
        const val PROGRESS_DONE = 100

        private const val DEFAULT_FILL = "000000"
        private const val DEFAULT_DPI = 200
        private const val MIN_DPI = 72
        private const val MAX_DPI = 600
        private const val REGION_PARTS = 5
        private const val HEX_LENGTH = 6
        private const val HEX_RADIX = 16
        private const val REGEX_TIMEOUT_MILLIS = 5000L
        private const val LINE_TOLERANCE = 0.5f
        private const val PREVIEW_DPI = 100f
        private const val POINTS_PER_INCH = 72f
        private const val PREVIEW_RED = 255
        private const val PREVIEW_ALPHA = 110
        private const val FULL_TURN = 360
        private const val QUARTER = 90
        private const val HALF = 180
        private const val THREE_QUARTERS = 270
        private const val MAX_RASTER_PIXELS = 100_000_000.0
        private const val LUMA_R = 0.299f
        private const val LUMA_G = 0.587f
        private const val LUMA_B = 0.114f
        private const val MAX_CHANNEL = 255f
        private const val LUMA_THRESHOLD = 0.5f
        private const val THOUSAND = 1000f
        private const val TEXT_FILL = 0.7f
        private const val MIN_OVERLAY_SIZE = 4f
        private const val BASELINE_SHIFT = 0.2f
        private val RASTER_RESET_KEYS = listOf(
            "CropBox", "TrimBox", "BleedBox", "ArtBox", "Annots", "AA", "Thumb", "StructParents", "Group", "Rotate",
            "PieceInfo", "Metadata"
        )

        val ACTIONS = listOf(ACTION_PREVIEW, ACTION_APPLY)
        val SEARCH_MODES = listOf(MODE_LITERAL, MODE_REGEX)
        val HIDDEN_ITEMS = listOf(
            "document-information", "xmp-metadata", "attachments", "hidden-layers", "javascript", "comments", "thumbnails",
            "bookmarks"
        )
    }
}
