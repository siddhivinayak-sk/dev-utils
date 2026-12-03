package com.sk.devutils.util.pdf

import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import org.apache.pdfbox.multipdf.PDFMergerUtility
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentInformation
import org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.pdfwriter.compress.CompressParameters
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class PdfOrganizerTool(
    private val limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT,
    private val qpdf: QpdfEngineProvider = QpdfProvider()
) : Utility {

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = "PDF Organizer",
        category = UtilityCategory.PDF,
        summary = "Merge, split, rotate, reorder, stamp, number, edit bookmarks and metadata, and optimize PDFs",
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(ACTION, "Action", ACTIONS, ACTION_MERGE, rawLabels = true),
            UtilityOption.TextField(PAGES, "Pages (for example 1-3,5,8-)", "", required = false),
            UtilityOption.Choice(
                DEGREES, "Rotate by degrees", listOf("90", "180", "270"), "90",
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_ROTATE)
            ),
            UtilityOption.TextField(
                ORDER, "New page order (for example 3,1,2)", "", required = false,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_REORDER)
            ),
            UtilityOption.IntRange(
                EVERY, "Pages per file", 1, MAX_EVERY, 1,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_SPLIT_EVERY)
            ),
            UtilityOption.TextField(
                MARGINS, "Crop margins in points (left,bottom,right,top)", "0,0,0,0", required = false,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_CROP)
            ),
            UtilityOption.IntRange(
                COLUMNS, "Columns per sheet", 1, MAX_GRID, 2,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_N_UP)
            ),
            UtilityOption.IntRange(
                ROWS, "Rows per sheet", 1, MAX_GRID, 1,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_N_UP)
            ),
            UtilityOption.TextField(
                TEXT, "Text or template ({page}, {pages}, {file})", "", required = false,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_STAMP, ACTION_WATERMARK, ACTION_HEADER_FOOTER, ACTION_PAGE_NUMBERS)
            ),
            UtilityOption.Choice(
                POSITION, "Position", OrganizerPositions.ALL, OrganizerPositions.CENTER,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_STAMP, ACTION_WATERMARK, ACTION_HEADER_FOOTER, ACTION_PAGE_NUMBERS),
                rawLabels = true
            ),
            UtilityOption.IntRange(
                SIZE, "Font size", 4, 400, DEFAULT_SIZE,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_STAMP, ACTION_WATERMARK, ACTION_HEADER_FOOTER, ACTION_PAGE_NUMBERS)
            ),
            UtilityOption.IntRange(
                OPACITY, "Opacity (percent)", 1, 100, DEFAULT_OPACITY,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_STAMP, ACTION_WATERMARK)
            ),
            UtilityOption.IntRange(
                IMAGE_WIDTH, "Image width in points", 1, 2000, DEFAULT_IMAGE_WIDTH,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_STAMP, ACTION_WATERMARK)
            ),
            UtilityOption.TextField(
                BOOKMARKS, "Bookmarks, one per line as title|page (prefix title with - per nesting level)", "",
                required = false, rows = 6, visibleWhen = OptionCondition.Equals(ACTION, ACTION_BOOKMARKS)
            ),
            UtilityOption.TextField(
                LABELS, "Page labels, one per line as startPage|style|prefix|firstNumber (style D r R a A or empty)", "",
                required = false, rows = 4, visibleWhen = OptionCondition.Equals(ACTION, ACTION_LABELS)
            ),
            UtilityOption.TextField(
                METADATA, "Metadata, one per line as key=value (title, author, subject, keywords, creator, producer)", "",
                required = false, rows = 5, visibleWhen = OptionCondition.Equals(ACTION, ACTION_METADATA)
            ),
            UtilityOption.TextField(
                ATTACHMENT_NAME, "Attachment name (comma-separated, or all)", "",
                required = false,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_ATTACH, ACTION_DETACH, ACTION_REMOVE_METADATA)
            ),
            UtilityOption.Toggle(PER_FILE_RANGES, "Per-file page ranges", false, OptionCondition.Equals(ACTION, ACTION_MERGE)),
            UtilityOption.TextField(
                FILE_RANGES, "Page range of each file, one per line in file order", "", required = false, rows = 4,
                visibleWhen = OptionCondition.All(OptionCondition.Equals(ACTION, ACTION_MERGE), OptionCondition.IsTrue(PER_FILE_RANGES))
            ),
            UtilityOption.Toggle(ADD_BOOKMARKS, "Add bookmarks per file", false, OptionCondition.Equals(ACTION, ACTION_MERGE)),
            UtilityOption.TextField(
                FILE_PASSWORDS, "Password of each file, one per line in file order", "", required = false, secret = false,
                rows = 3, visibleWhen = OptionCondition.Equals(ACTION, ACTION_MERGE)
            ),
            UtilityOption.TextField(FILE_NAME, "File name used for output and {file}", "document", required = false),
            UtilityOption.TextField(
                QPDF_PATH, "qpdf executable path (optional; searched automatically when empty)", "", required = false,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_LINEARIZE)
            ),
            PdfPasswordOption.option("Password"),
            UtilityOption.TextField(TARGET, "Output file path (optional)", "", required = false),
            UtilityOption.Toggle(OVERWRITE, "Overwrite an existing output file", false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = false,
        secondaryInputOptional = true
    )

    override fun supportsStreaming(): Boolean = false

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val action = request.options[ACTION] ?: ACTION_MERGE
        if (action !in ACTIONS) return listOf(UtilityFinding(ACTION, "Unknown action '$action'", ACTIONS, null))
        if (request.input.isEmpty()) return listOf(UtilityFinding(null, "No PDF input given", emptyList(), null))
        return try {
            Closer().use { plan(request, action, it) }
            emptyList()
        } catch (e: OptionProblem) {
            listOf(UtilityFinding(e.key, e.message.orEmpty(), emptyList(), null))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val action = request.options[ACTION] ?: ACTION_MERGE
        val result = Closer().use { closer ->
            request.progress.report(PROGRESS_OPENED)
            plan(request, action, closer).invoke()
        }
        writeTarget(request, result)
        request.progress.report(PROGRESS_DONE)
        return result
    }

    private fun writeTarget(request: UtilityRequest, result: UtilityResult) {
        val target = targetOf(request) ?: return
        Files.write(target, result.output)
    }

    private fun targetOf(request: UtilityRequest): Path? {
        val raw = request.options[TARGET].orEmpty().trim()
        return if (raw.isEmpty()) null else Paths.get(raw)
    }

    private fun plan(request: UtilityRequest, action: String, closer: Closer): () -> UtilityResult {
        targetOf(request)?.let { target ->
            if (Files.exists(target) && request.options[OVERWRITE] != "true") {
                throw OptionProblem(TARGET, "Output file '$target' already exists; choose another name or enable overwrite")
            }
        }
        if (action == ACTION_MERGE) return planMerge(request, closer)
        val document = closer.add(open(request.input, PdfPasswordOption.passwordFrom(request), PdfPasswordOption.KEY, null))
        return planSingle(request, action, document, closer)
    }

    private fun open(bytes: ByteArray, password: String, key: String, label: String?): PDDocument =
        when (val opened = PdfPasswordOption.open(bytes, password, limits)) {
            is PdfOpenResult.Opened -> opened.document
            is PdfOpenResult.Rejected -> {
                val reason = opened.finding.reason
                throw OptionProblem(if (label == null) opened.finding.optionKey else key, if (label == null) reason else "$label: $reason")
            }
        }

    private fun planSingle(request: UtilityRequest, action: String, document: PDDocument, closer: Closer): () -> UtilityResult {
        val options = request.options
        val count = document.numberOfPages
        val base = baseName(request)
        val cancelled = { request.cancellation.cancelled }
        return when (action) {
            ACTION_SPLIT_RANGES -> {
                val spec = options[PAGES].orEmpty().trim()
                if (spec.isEmpty()) throw OptionProblem(PAGES, "Enter the page ranges to split, for example 1-3,5,8-")
                val parts = spec.split(',').map { OrganizerPages.parse(it.trim(), count, PAGES) }
                val named = parts.mapIndexed { i, pages -> "$base-part-${i + 1}.pdf" to pages }
                return { zip(document, named, "split-ranges", cancelled) }
            }
            ACTION_SPLIT_EVERY -> {
                val every = options[EVERY]?.trim()?.toIntOrNull() ?: 1
                if (every < 1) throw OptionProblem(EVERY, "Pages per file must be at least 1")
                val groups = (1..count).chunked(every)
                val named = groups.mapIndexed { i, pages -> "$base-part-${i + 1}.pdf" to pages }
                return { zip(document, named, "split-every", cancelled) }
            }
            ACTION_SPLIT_BOOKMARKS -> {
                val starts = PdfOrganizerOps.topLevelStarts(document).sortedBy { it.second }
                if (starts.isEmpty()) throw OptionProblem(null, "The document has no top-level bookmarks that point to a page")
                val named = starts.mapIndexed { i, (title, start) ->
                    val end = if (i + 1 < starts.size) maxOf(start, starts[i + 1].second - 1) else count
                    "$base-${i + 1}-${safeName(title)}.pdf" to (start..end).toList()
                }
                return { zip(document, named, "split-bookmarks", cancelled) }
            }
            ACTION_ROTATE -> {
                val pages = OrganizerPages.parse(options[PAGES].orEmpty(), count, PAGES).distinct()
                val degrees = options[DEGREES]?.trim()?.toIntOrNull()
                if (degrees == null || degrees !in listOf(90, 180, 270)) {
                    throw OptionProblem(DEGREES, "Rotation must be 90, 180 or 270 degrees")
                }
                return { edited(document, "rotated" to pages.size.toString()) { PdfOrganizerOps.rotate(document, pages, degrees) } }
            }
            ACTION_DELETE -> {
                val pages = OrganizerPages.parse(options[PAGES].orEmpty(), count, PAGES).distinct()
                if (options[PAGES].orEmpty().isBlank()) throw OptionProblem(PAGES, "Enter the pages to delete")
                if (pages.size >= count) throw OptionProblem(PAGES, "Deleting these pages would leave the document empty")
                return { edited(document, "deleted" to pages.size.toString()) { PdfOrganizerOps.delete(document, pages) } }
            }
            ACTION_REORDER -> {
                val spec = options[ORDER].orEmpty().ifBlank { options[PAGES].orEmpty() }
                if (spec.isBlank()) throw OptionProblem(ORDER, "Enter the new page order, for example 3,1,2")
                val order = OrganizerPages.parse(spec, count, ORDER)
                return { edited(document, "pages" to count.toString()) { PdfOrganizerOps.reorder(document, order) } }
            }
            ACTION_EXTRACT -> {
                val spec = options[PAGES].orEmpty()
                if (spec.isBlank()) throw OptionProblem(PAGES, "Enter the pages to extract")
                val pages = OrganizerPages.parse(spec, count, PAGES)
                return {
                    val result = PdfOrganizerOps.subset(document, pages)
                    result.use { pdf(save(it), mapOf("pages" to pages.size.toString())) }
                }
            }
            ACTION_INSERT_BLANK -> {
                val spec = options[PAGES].orEmpty().trim()
                if (spec.isEmpty()) throw OptionProblem(PAGES, "Enter the page numbers after which to insert a blank page (0 for the start)")
                val after = spec.split(',').map { token ->
                    token.trim().toIntOrNull()?.takeIf { it in 0..count }
                        ?: throw OptionProblem(PAGES, "Page ${token.trim()} is outside the document, which has $count pages")
                }.distinct()
                return { edited(document, "inserted" to after.size.toString()) { PdfOrganizerOps.insertBlank(document, after) } }
            }
            ACTION_CROP -> {
                val pages = OrganizerPages.parse(options[PAGES].orEmpty(), count, PAGES).distinct()
                val margins = parseMargins(options[MARGINS].orEmpty())
                pages.forEach { index ->
                    val box = document.getPage(index - 1).cropBox
                    if (box.width - margins[0] - margins[2] <= 0 || box.height - margins[1] - margins[3] <= 0) {
                        throw OptionProblem(MARGINS, "Crop margins leave nothing of page $index")
                    }
                }
                return { edited(document, "cropped" to pages.size.toString()) { PdfOrganizerOps.crop(document, pages, margins) } }
            }
            ACTION_N_UP -> {
                val columns = options[COLUMNS]?.trim()?.toIntOrNull() ?: 2
                val rows = options[ROWS]?.trim()?.toIntOrNull() ?: 1
                if (columns !in 1..MAX_GRID || rows !in 1..MAX_GRID) throw OptionProblem(COLUMNS, "Columns and rows must be 1 to $MAX_GRID")
                return {
                    val result = PdfOrganizerOps.nUp(document, columns, rows, cancelled)
                    result.use { pdf(save(it), mapOf("sheets" to it.numberOfPages.toString())) }
                }
            }
            ACTION_STAMP, ACTION_WATERMARK -> planStamp(request, action, document, base)
            ACTION_HEADER_FOOTER, ACTION_PAGE_NUMBERS -> planNumbers(request, action, document, base)
            ACTION_BOOKMARKS -> {
                val marks = parseBookmarks(options[BOOKMARKS].orEmpty(), count)
                return { edited(document, "bookmarks" to marks.size.toString()) { PdfOrganizerOps.replaceBookmarks(document, marks) } }
            }
            ACTION_LABELS -> {
                val labels = parseLabels(options[LABELS].orEmpty(), count)
                return { edited(document, "labelRanges" to labels.size.toString()) { PdfOrganizerOps.replaceLabels(document, labels) } }
            }
            ACTION_METADATA -> {
                val entries = parseMetadata(options[METADATA].orEmpty())
                return { edited(document, "fields" to entries.keys.joinToString(",")) { applyMetadata(document.documentInformation, entries) } }
            }
            ACTION_REMOVE_METADATA -> return { removeMetadata(document, options[ATTACHMENT_NAME].orEmpty()) }
            ACTION_OPTIMIZE, ACTION_COMPRESS -> return { optimize(document, request.input.size) }
            ACTION_FLATTEN -> return { flatten(document) }
            ACTION_ATTACH -> planAttach(request, document)
            ACTION_LINEARIZE -> planLinearize(request, document)
            else -> return { detach(document, options[ATTACHMENT_NAME].orEmpty()) }
        }
    }

    private fun planStamp(request: UtilityRequest, action: String, document: PDDocument, base: String): () -> UtilityResult {
        val options = request.options
        val pages = OrganizerPages.parse(options[PAGES].orEmpty(), document.numberOfPages, PAGES).distinct()
        val text = options[TEXT].orEmpty()
        val image = request.secondaryInput?.takeIf { it.isNotEmpty() && text.isBlank() }
        if (text.isBlank() && image == null) {
            throw OptionProblem(TEXT, "Enter the text to stamp, or supply an image as the second input")
        }
        val position = if (action == ACTION_WATERMARK) OrganizerPositions.CENTER else positionOf(options)
        val opacity = (options[OPACITY]?.trim()?.toIntOrNull() ?: DEFAULT_OPACITY).coerceIn(1, 100)
        val size = (options[SIZE]?.trim()?.toIntOrNull() ?: DEFAULT_SIZE).coerceIn(4, 400)
        if (image != null) {
            val width = (options[IMAGE_WIDTH]?.trim()?.toIntOrNull() ?: DEFAULT_IMAGE_WIDTH).coerceIn(1, 2000).toFloat()
            try {
                org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject.createFromByteArray(document, image, "stamp")
            } catch (e: Exception) {
                throw OptionProblem(null, "The second input is not a readable image: ${e.message}")
            }
            return {
                edited(document, "stamped" to pages.size.toString()) {
                    PdfOrganizerOps.stampImage(document, pages, image, position, width, opacity)
                }
            }
        }
        encodable(TEXT, text)
        val spec = PdfTextSpec(
            text, position, size.toFloat(), opacity,
            if (action == ACTION_WATERMARK) WATERMARK_ANGLE else 0.0,
            if (action == ACTION_WATERMARK) WATERMARK_GRAY else 0f
        )
        val total = document.numberOfPages
        return {
            edited(document, "stamped" to pages.size.toString()) {
                PdfOrganizerOps.stampText(document, pages, spec) { OrganizerTemplate.expand(text, it, total, base) }
            }
        }
    }

    private fun planNumbers(request: UtilityRequest, action: String, document: PDDocument, base: String): () -> UtilityResult {
        val options = request.options
        val pages = OrganizerPages.parse(options[PAGES].orEmpty(), document.numberOfPages, PAGES).distinct()
        val template = options[TEXT].orEmpty().ifBlank {
            if (action == ACTION_PAGE_NUMBERS) DEFAULT_NUMBER_TEMPLATE else ""
        }
        if (template.isBlank()) throw OptionProblem(TEXT, "Enter a template such as {file} - {page} of {pages}")
        val position = options[POSITION]?.takeIf { it in OrganizerPositions.ALL && it != OrganizerPositions.CENTER }
            ?: if (action == ACTION_PAGE_NUMBERS) OrganizerPositions.BOTTOM_CENTER else OrganizerPositions.TOP_CENTER
        val size = (options[SIZE]?.trim()?.toIntOrNull() ?: DEFAULT_NUMBER_SIZE).coerceIn(4, 400)
        encodable(TEXT, OrganizerTemplate.expand(template, 1, document.numberOfPages, base))
        val spec = PdfTextSpec(template, position, size.toFloat(), 100, 0.0, 0f)
        val total = document.numberOfPages
        return {
            edited(document, "pagesMarked" to pages.size.toString()) {
                PdfOrganizerOps.stampText(document, pages, spec) { OrganizerTemplate.expand(template, it, total, base) }
            }
        }
    }

    private fun positionOf(options: Map<String, String>): String =
        options[POSITION]?.takeIf { it in OrganizerPositions.ALL } ?: OrganizerPositions.CENTER

    private fun encodable(key: String, text: String) {
        try {
            PdfOrganizerOps.requireEncodable(text)
        } catch (e: IllegalArgumentException) {
            throw OptionProblem(key, "The text contains characters the built-in Helvetica font cannot draw: ${e.message}")
        }
    }

    private fun planAttach(request: UtilityRequest, document: PDDocument): () -> UtilityResult {
        val secondary = request.secondaryInput
        if (secondary == null || secondary.isEmpty()) {
            throw OptionProblem(null, "Supply the files to attach as the second input (a ZIP archive, or one file)")
        }
        val files: List<Pair<String, ByteArray>> = if (Zips.looksLikeZip(secondary)) {
            Zips.entries(secondary, limits.maxBytes, null)
        } else {
            listOf(request.options[ATTACHMENT_NAME].orEmpty().trim().ifEmpty { "attachment.bin" } to secondary)
        }
        if (files.isEmpty()) throw OptionProblem(null, "The second input holds no files to attach")
        return {
            val existing = PdfOrganizerOps.embeddedFiles(document)
            files.forEach { (name, bytes) -> existing[name] = PdfOrganizerOps.attach(document, name, bytes) }
            PdfOrganizerOps.writeEmbeddedFiles(document, existing)
            pdf(save(document), mapOf("attached" to files.joinToString(",") { it.first }))
        }
    }

    private fun planLinearize(request: UtilityRequest, document: PDDocument): () -> UtilityResult {
        val password = PdfPasswordOption.passwordFrom(request).takeIf { document.isEncrypted }.orEmpty()
        if (password.any { it == '\n' || it == '\r' }) {
            throw OptionProblem(PdfPasswordOption.KEY, "The password cannot contain line breaks when linearizing")
        }
        val engine = qpdfEngine(request)
        val signed = runCatching { document.signatureDictionaries.isNotEmpty() }.getOrDefault(false)
        return { linearize(request, engine, password, signed) }
    }

    private fun qpdfEngine(request: UtilityRequest): QpdfEngine =
        when (val resolution = qpdf.resolve(request.options[QPDF_PATH].orEmpty().trim().ifEmpty { null })) {
            is QpdfResolution.Found -> resolution.engine
            is QpdfResolution.Missing -> throw OptionProblem(QPDF_PATH, "${resolution.reason}. ${resolution.remediation}")
        }

    private fun linearize(request: UtilityRequest, engine: QpdfEngine, password: String, signed: Boolean): UtilityResult {
        val result = PdfLinearizer.linearize(engine, request.input, password, limits.timeoutMillis) { request.cancellation.cancelled }
        val details = mapOf(
            "sizeBefore" to request.input.size.toString(),
            "sizeAfter" to result.bytes.size.toString(),
            "linearized" to result.linearized.toString(),
            "engine" to result.engineVersion
        )
        val warnings = result.warnings + if (signed) listOf(SIGNED_WARNING) else emptyList()
        return pdf(result.bytes, details, warnings)
    }

    private fun detach(document: PDDocument, spec: String): UtilityResult {
        val existing = PdfOrganizerOps.embeddedFiles(document)
        val wanted = spec.split(',').map { it.trim() }.filter { it.isNotEmpty() && !it.equals("all", true) }
        val removing = if (wanted.isEmpty()) existing.keys.toList() else wanted.filter { it in existing }
        val missing = wanted.filter { it !in existing }
        removing.forEach { existing.remove(it) }
        PdfOrganizerOps.writeEmbeddedFiles(document, existing)
        return pdf(
            save(document),
            mapOf("detached" to removing.joinToString(",")),
            missing.map { "No attachment named '$it'" } +
                if (removing.isEmpty() && missing.isEmpty()) listOf("The document has no attachments") else emptyList()
        )
    }

    private fun removeMetadata(document: PDDocument, attachmentSpec: String): UtilityResult {
        val removed = mutableListOf<String>()
        val keys = PdfOrganizerOps.clearInformation(document)
        if (keys.isNotEmpty()) removed += "document information: ${keys.joinToString(",")}"
        if (document.documentCatalog.metadata != null) {
            document.documentCatalog.metadata = null
            removed += "XMP metadata"
        }
        val wanted = attachmentSpec.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (wanted.isNotEmpty()) {
            val existing = PdfOrganizerOps.embeddedFiles(document)
            val everything = wanted.any { it.equals("all", true) }
            val names = if (everything) existing.keys.toList() else wanted.filter { it in existing }
            names.forEach { existing.remove(it) }
            PdfOrganizerOps.writeEmbeddedFiles(document, existing)
            if (names.isNotEmpty()) removed += "attachments: ${names.joinToString(",")}"
        }
        return pdf(
            save(document),
            mapOf("removed" to removed.joinToString("; ")),
            if (removed.isEmpty()) listOf("The document had no metadata to remove") else emptyList()
        )
    }

    private fun optimize(document: PDDocument, before: Int): UtilityResult {
        val out = ByteArrayOutputStream()
        document.save(out, CompressParameters.DEFAULT_COMPRESSION)
        val bytes = out.toByteArray()
        return pdf(bytes, mapOf("sizeBefore" to before.toString(), "sizeAfter" to bytes.size.toString()))
    }

    private fun flatten(document: PDDocument): UtilityResult {
        val form = document.documentCatalog.acroForm
        if (form == null) return pdf(save(document), emptyMap(), listOf("The document has no form fields to flatten"))
        val fields = form.fields.size
        form.flatten()
        return pdf(save(document), mapOf("flattenedFields" to fields.toString()))
    }

    private fun edited(document: PDDocument, detail: Pair<String, String>, change: () -> Unit): UtilityResult {
        change()
        return pdf(save(document), mapOf(detail, "pages" to document.numberOfPages.toString()))
    }

    private fun save(document: PDDocument): ByteArray {
        val out = ByteArrayOutputStream()
        document.save(out, CompressParameters.NO_COMPRESSION)
        return out.toByteArray()
    }

    private fun pdf(bytes: ByteArray, details: Map<String, String> = emptyMap(), warnings: List<String> = emptyList()) =
        UtilityResult(
            bytes, SyntaxStyle.NONE, details + ("fileName" to "organized.pdf"), warnings, null,
            OutputKind.BINARY, "pdf", "application/pdf"
        )

    private fun zip(
        document: PDDocument,
        parts: List<Pair<String, List<Int>>>,
        label: String,
        cancelled: () -> Boolean
    ): UtilityResult {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { archive ->
            for ((name, pages) in parts) {
                if (cancelled()) throw java.util.concurrent.CancellationException(ID)
                PdfOrganizerOps.subset(document, pages).use { part ->
                    archive.putNextEntry(ZipEntry(name))
                    archive.write(save(part))
                    archive.closeEntry()
                }
            }
        }
        return UtilityResult(
            out.toByteArray(), SyntaxStyle.NONE,
            mapOf("count" to parts.size.toString(), "fileName" to "$label.zip", "fileNames" to parts.joinToString("\n") { it.first }),
            emptyList(), null, OutputKind.BINARY, "zip", "application/zip"
        )
    }

    private fun planMerge(request: UtilityRequest, closer: Closer): () -> UtilityResult {
        val options = request.options
        val extra = request.secondaryInput?.takeIf { it.isNotEmpty() }
            ?.let { Zips.entries(it, limits.maxBytes, limits) }.orEmpty()
        if (extra.isEmpty()) {
            throw OptionProblem(null, "Merge needs the other PDF files in the second input as a ZIP archive")
        }
        val names = listOf(baseName(request)) + extra.map { it.first.substringAfterLast('/').substringAfterLast('\\') }
        val inputs = listOf(request.input) + extra.map { it.second }
        val passwords = options[FILE_PASSWORDS].orEmpty().lines()
        val documents = inputs.mapIndexed { i, bytes ->
            val password = passwords.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() }
                ?: if (i == 0) PdfPasswordOption.passwordFrom(request) else ""
            closer.add(open(bytes, password, if (i == 0) PdfPasswordOption.KEY else FILE_PASSWORDS, names[i]))
        }
        limits.checkPages(documents.sumOf { it.numberOfPages })?.let { throw OptionProblem(null, it.reason) }
        val perFile = options[PER_FILE_RANGES] == "true"
        val ranges = options[FILE_RANGES].orEmpty().lines()
        val selections = documents.mapIndexed { i, document ->
            if (perFile) {
                OrganizerPages.parse(ranges.getOrElse(i) { "" }, document.numberOfPages, FILE_RANGES).distinct().sorted()
            } else {
                (1..document.numberOfPages).toList()
            }
        }
        val addBookmarks = options[ADD_BOOKMARKS] == "true"
        return { merge(request, documents, selections, names, addBookmarks, closer) }
    }

    private fun merge(
        request: UtilityRequest,
        documents: List<PDDocument>,
        selections: List<List<Int>>,
        names: List<String>,
        addBookmarks: Boolean,
        closer: Closer
    ): UtilityResult {
        val target = closer.add(PDDocument())
        target.isAllSecurityToBeRemoved = true
        val merger = PDFMergerUtility()
        val seen = LinkedHashSet<String>()
        val duplicates = linkedSetOf<String>()
        val sources = mutableListOf<Triple<String, Int, List<PdfMark>>>()
        documents.forEachIndexed { i, source ->
            if (request.cancellation.cancelled) throw java.util.concurrent.CancellationException(ID)
            val keep = selections[i]
            val marks = PdfOrganizerOps.marksOf(source, keep)
            source.documentCatalog.documentOutline = null
            renameFields(source, seen, duplicates)
            for (index in (source.numberOfPages - 1) downTo 0) if (index + 1 !in keep) source.removePage(index)
            sources += Triple(names[i], target.numberOfPages, marks)
            merger.appendDocument(target, source)
            request.progress.report(PROGRESS_OPENED + (PROGRESS_DONE - PROGRESS_OPENED) * (i + 1) / documents.size / 2)
        }
        val outline = org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline()
        for ((name, offset, marks) in sources) {
            if (addBookmarks) {
                val top = PDOutlineItem()
                top.title = name.substringBeforeLast('.')
                top.destination = PdfOrganizerOps.destinationTo(target.getPage(offset))
                outline.addLast(top)
                marks.forEach { PdfOrganizerOps.addMark(top, it, target, offset) }
            } else {
                marks.forEach { PdfOrganizerOps.addMark(outline, it, target, offset) }
            }
        }
        if (outline.hasChildren()) {
            outline.openNode()
            target.documentCatalog.documentOutline = outline
        }
        val details = mapOf("files" to documents.size.toString(), "pages" to target.numberOfPages.toString())
        val warnings = if (duplicates.isEmpty()) emptyList() else listOf("Duplicate form field names renamed with a numeric suffix: ${duplicates.joinToString(", ")}")
        return pdf(save(target), details + ("duplicateFields" to duplicates.joinToString(",")), warnings)
    }

    private fun renameFields(source: PDDocument, seen: MutableSet<String>, duplicates: MutableSet<String>) {
        val form = source.documentCatalog.acroForm ?: return
        val before = seen.toSet()
        val fields = form.fieldTree.filter { it !is PDNonTerminalField }.toList()
        for (field in fields) {
            val name = field.fullyQualifiedName
            if (name in before) {
                duplicates += name
                val original = field.partialName
                var suffix = 1
                do {
                    field.partialName = "${original}_$suffix"
                    suffix++
                } while (field.fullyQualifiedName in before)
            }
        }
        fields.forEach { seen += it.fullyQualifiedName }
    }

    private fun baseName(request: UtilityRequest): String =
        safeName(request.options[FILE_NAME].orEmpty().trim().ifEmpty { "document" })

    private fun safeName(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifEmpty { "item" }.take(MAX_NAME)

    private fun parseMargins(spec: String): FloatArray {
        val values = spec.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map {
            it.toFloatOrNull()?.takeIf { v -> v >= 0f } ?: throw OptionProblem(MARGINS, "Invalid crop margin '$it'")
        }
        return when (values.size) {
            1 -> floatArrayOf(values[0], values[0], values[0], values[0])
            4 -> values.toFloatArray()
            else -> throw OptionProblem(MARGINS, "Give one margin or four margins: left,bottom,right,top")
        }
    }

    private fun parseBookmarks(spec: String, count: Int): List<PdfMark> {
        val roots = mutableListOf<MutableMark>()
        val stack = mutableListOf<MutableMark>()
        spec.lines().filter { it.isNotBlank() }.forEach { line ->
            val depth = line.takeWhile { it == '-' }.length
            val body = line.drop(depth)
            val title = body.substringBeforeLast('|').trim()
            val page = body.substringAfterLast('|', "").trim().toIntOrNull()
            if (title.isEmpty() || !body.contains('|') || page == null) {
                throw OptionProblem(BOOKMARKS, "Invalid bookmark line '$line'; use title|page")
            }
            if (page !in 1..count) throw OptionProblem(BOOKMARKS, "Page $page is outside the document, which has $count pages")
            if (depth > stack.size) throw OptionProblem(BOOKMARKS, "Bookmark '$title' is nested too deeply")
            while (stack.size > depth) stack.removeAt(stack.size - 1)
            val mark = MutableMark(title, page - 1)
            if (stack.isEmpty()) roots += mark else stack.last().children += mark
            stack += mark
        }
        return roots.map { it.freeze() }
    }

    private fun parseLabels(spec: String, count: Int): List<PdfLabelSpec> =
        spec.lines().filter { it.isNotBlank() }.map { line ->
            val parts = line.split('|').map { it.trim() }
            val start = parts[0].toIntOrNull()
            if (start == null || start !in 1..count) {
                throw OptionProblem(LABELS, "Label start page '${parts[0]}' is outside the document, which has $count pages")
            }
            val style = parts.getOrElse(1) { "" }.ifEmpty { null }
            if (style != null && style !in LABEL_STYLES) throw OptionProblem(LABELS, "Unknown label style '$style'; use D, r, R, a or A")
            val first = parts.getOrElse(3) { "1" }.ifEmpty { "1" }.toIntOrNull()?.takeIf { it >= 1 }
                ?: throw OptionProblem(LABELS, "Invalid first number in '$line'")
            PdfLabelSpec(start, style, parts.getOrElse(2) { "" }, first)
        }

    private fun parseMetadata(spec: String): Map<String, String> {
        val entries = linkedMapOf<String, String>()
        spec.lines().filter { it.isNotBlank() }.forEach { line ->
            val key = line.substringBefore('=').trim().lowercase()
            if (!line.contains('=') || key !in METADATA_KEYS) {
                throw OptionProblem(METADATA, "Invalid metadata line '$line'; use key=value with key one of ${METADATA_KEYS.joinToString(", ")}")
            }
            entries[key] = line.substringAfter('=').trim()
        }
        if (entries.isEmpty()) throw OptionProblem(METADATA, "Enter at least one key=value line")
        return entries
    }

    private fun applyMetadata(information: PDDocumentInformation, entries: Map<String, String>) {
        for ((key, value) in entries) {
            val text = value.ifEmpty { null }
            when (key) {
                "title" -> information.title = text
                "author" -> information.author = text
                "subject" -> information.subject = text
                "keywords" -> information.keywords = text
                "creator" -> information.creator = text
                else -> information.producer = text
            }
        }
    }

    private class MutableMark(val title: String, val page: Int, val children: MutableList<MutableMark> = mutableListOf()) {
        fun freeze(): PdfMark = PdfMark(title, page, children.map { it.freeze() })
    }

    private class OptionProblem(val key: String?, message: String) : RuntimeException(message)

    private class Closer : AutoCloseable {
        private val items = mutableListOf<AutoCloseable>()

        fun <T : AutoCloseable> add(item: T): T {
            items += item
            return item
        }

        override fun close() {
            items.asReversed().forEach { runCatching { it.close() } }
        }
    }

    private object OrganizerPages {
        private fun outside(page: Int, count: Int) =
            "Page $page is outside the document, which has $count ${if (count == 1) "page" else "pages"}"

        fun parse(spec: String, count: Int, key: String): List<Int> {
            val text = spec.trim()
            if (text.isEmpty() || text.equals("all", ignoreCase = true)) return (1..count).toList()
            return text.split(',').flatMap { token -> tokenPages(token.trim(), count, key) }
        }

        private fun tokenPages(token: String, count: Int, key: String): List<Int> {
            val invalid = { OptionProblem(key, "Invalid page range: '$token'") }
            val first: Int
            val last: Int
            if ('-' !in token) {
                first = token.toIntOrNull() ?: throw invalid()
                last = first
            } else {
                val parts = token.split('-').map { it.trim() }
                if (parts.size != 2 || (parts[0].isEmpty() && parts[1].isEmpty())) throw invalid()
                first = if (parts[0].isEmpty()) 1 else parts[0].toIntOrNull() ?: throw invalid()
                last = if (parts[1].isEmpty()) count else parts[1].toIntOrNull() ?: throw invalid()
            }
            if (first !in 1..count) throw OptionProblem(key, outside(first, count))
            if (last !in 1..count) throw OptionProblem(key, outside(last, count))
            if (first > last) throw invalid()
            return (first..last).toList()
        }
    }

    private object Zips {
        fun looksLikeZip(bytes: ByteArray): Boolean =
            bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

        fun entries(bytes: ByteArray, maxBytes: Long, limits: PdfDocumentLimits?): List<Pair<String, ByteArray>> {
            limits?.checkSize(bytes.size.toLong())?.let { throw OptionProblem(null, it.reason) }
            val found = mutableListOf<Pair<String, ByteArray>>()
            var total = 0L
            try {
                ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory) continue
                        val data = zip.readNBytes((maxBytes - total + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                        total += data.size
                        if (total > maxBytes) {
                            throw OptionProblem(null, "The second input expands beyond the limit of $maxBytes bytes")
                        }
                        found += entry.name to data
                    }
                }
            } catch (e: java.io.IOException) {
                throw OptionProblem(null, "The second input is not a readable ZIP archive: ${e.message}")
            }
            return found
        }
    }

    companion object {
        const val ID = "pdf.organizer"
        const val ACTION = "action"
        const val PAGES = "pages"
        const val DEGREES = "degrees"
        const val ORDER = "order"
        const val EVERY = "every"
        const val MARGINS = "margins"
        const val COLUMNS = "columns"
        const val ROWS = "rows"
        const val TEXT = "text"
        const val POSITION = "position"
        const val SIZE = "size"
        const val OPACITY = "opacity"
        const val IMAGE_WIDTH = "imageWidth"
        const val BOOKMARKS = "bookmarks"
        const val LABELS = "labels"
        const val METADATA = "metadata"
        const val ATTACHMENT_NAME = "attachmentName"
        const val PER_FILE_RANGES = "perFileRanges"
        const val FILE_RANGES = "fileRanges"
        const val ADD_BOOKMARKS = "addBookmarks"
        const val FILE_PASSWORDS = "filePasswords"
        const val FILE_NAME = "fileName"
        const val TARGET = "target"
        const val OVERWRITE = "overwrite"
        const val QPDF_PATH = "qpdfPath"

        const val ACTION_MERGE = "merge"
        const val ACTION_SPLIT_RANGES = "split-ranges"
        const val ACTION_SPLIT_EVERY = "split-every"
        const val ACTION_SPLIT_BOOKMARKS = "split-bookmarks"
        const val ACTION_ROTATE = "rotate"
        const val ACTION_REORDER = "reorder"
        const val ACTION_DELETE = "delete"
        const val ACTION_EXTRACT = "extract"
        const val ACTION_INSERT_BLANK = "insert-blank"
        const val ACTION_CROP = "crop"
        const val ACTION_N_UP = "n-up"
        const val ACTION_STAMP = "stamp"
        const val ACTION_WATERMARK = "watermark"
        const val ACTION_HEADER_FOOTER = "header-footer"
        const val ACTION_PAGE_NUMBERS = "page-numbers"
        const val ACTION_BOOKMARKS = "bookmarks"
        const val ACTION_LABELS = "labels"
        const val ACTION_METADATA = "metadata"
        const val ACTION_REMOVE_METADATA = "remove-metadata"
        const val ACTION_OPTIMIZE = "optimize"
        const val ACTION_COMPRESS = "compress"
        const val ACTION_FLATTEN = "flatten"
        const val ACTION_ATTACH = "attach"
        const val ACTION_DETACH = "detach"
        const val ACTION_LINEARIZE = "linearize"

        const val PROGRESS_OPENED = 10
        const val PROGRESS_DONE = 100
        private const val MAX_EVERY = 5000
        private const val MAX_GRID = 6
        private const val MAX_NAME = 60
        private const val DEFAULT_SIZE = 48
        private const val DEFAULT_NUMBER_SIZE = 10
        private const val DEFAULT_OPACITY = 50
        private const val DEFAULT_IMAGE_WIDTH = 200
        private const val WATERMARK_ANGLE = 45.0
        private const val WATERMARK_GRAY = 0.6f
        private const val DEFAULT_NUMBER_TEMPLATE = "{page} / {pages}"
        private const val SIGNED_WARNING = "The document is signed; linearization rewrites the file and invalidates its signatures"
        private val LABEL_STYLES = listOf("D", "r", "R", "a", "A")
        private val METADATA_KEYS = listOf("title", "author", "subject", "keywords", "creator", "producer")

        val ACTIONS = listOf(
            ACTION_MERGE, ACTION_SPLIT_RANGES, ACTION_SPLIT_EVERY, ACTION_SPLIT_BOOKMARKS, ACTION_ROTATE,
            ACTION_REORDER, ACTION_DELETE, ACTION_EXTRACT, ACTION_INSERT_BLANK, ACTION_CROP, ACTION_N_UP,
            ACTION_STAMP, ACTION_WATERMARK, ACTION_HEADER_FOOTER, ACTION_PAGE_NUMBERS, ACTION_BOOKMARKS,
            ACTION_LABELS, ACTION_METADATA, ACTION_REMOVE_METADATA, ACTION_OPTIMIZE, ACTION_COMPRESS,
            ACTION_FLATTEN, ACTION_ATTACH, ACTION_DETACH, ACTION_LINEARIZE
        )
    }
}

object OrganizerPositions {
    const val CENTER = "center"
    const val BOTTOM_CENTER = "bottom-center"
    const val TOP_CENTER = "top-center"
    val ALL = PdfOrganizerOps.POSITIONS
}

object OrganizerTemplate {
    fun expand(template: String, page: Int, pages: Int, file: String): String =
        template.replace("{page}", page.toString()).replace("{pages}", pages.toString()).replace("{file}", file)
}
