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
import org.apache.pdfbox.pdmodel.PDDocument
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PdfExtractorTool(private val limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT) : Utility {

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = "PDF Extractor",
        category = UtilityCategory.PDF,
        summary = "Extract information, text, images, attachments and structure from a PDF",
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(ACTION, "Extract", ACTIONS, ACTION_INFO, rawLabels = true),
            UtilityOption.TextField(PAGES, "Pages (for example 1-3,5)", "", required = false),
            UtilityOption.TextField(
                ITEM,
                "Item number or all",
                "all",
                required = false,
                visibleWhen = OptionCondition.Equals(ACTION, ACTION_SAVE_IMAGE, ACTION_SAVE_ATTACHMENT)
            ),
            PdfPasswordOption.option("Password")
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = false
    )

    override fun supportsStreaming(): Boolean = false

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        requestFinding(request)?.let { return listOf(it) }
        return when (val opened = PdfPasswordOption.open(request.input, PdfPasswordOption.passwordFrom(request), limits)) {
            is PdfOpenResult.Rejected -> listOf(opened.finding)
            is PdfOpenResult.Opened -> opened.document.use { pagesFinding(it, request) }
        }
    }

    private fun requestFinding(request: UtilityRequest): UtilityFinding? {
        val action = request.options[ACTION] ?: ACTION_INFO
        if (action !in ACTIONS) {
            return UtilityFinding(ACTION, "Unknown action '$action'", ACTIONS, null)
        }
        if (request.input.isEmpty()) return UtilityFinding(null, "No PDF input given", emptyList(), null)
        return null
    }

    private fun pagesFinding(document: PDDocument, request: UtilityRequest): List<UtilityFinding> {
        val error = PdfExtraction.parsePages(request.options[PAGES].orEmpty(), document.numberOfPages).second
        return listOfNotNull(error?.let { UtilityFinding(PAGES, it, emptyList(), null) })
    }

    override fun run(request: UtilityRequest): UtilityResult {
        requestFinding(request)?.let { throw IllegalArgumentException(it.reason) }
        return when (val opened = PdfPasswordOption.open(request.input, PdfPasswordOption.passwordFrom(request), limits)) {
            is PdfOpenResult.Rejected -> throw IllegalArgumentException(opened.finding.reason)
            is PdfOpenResult.Opened -> opened.document.use { document ->
                val findings = pagesFinding(document, request)
                require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
                execute(document, request)
            }
        }
    }

    private fun execute(document: PDDocument, request: UtilityRequest): UtilityResult {
        val action = request.options[ACTION] ?: ACTION_INFO
        val pages = PdfExtraction.parsePages(request.options[PAGES].orEmpty(), document.numberOfPages).first
        request.progress.report(PROGRESS_OPENED)
        val result = when (action) {
            ACTION_INFO -> keyValues(PdfExtraction.info(document))
            ACTION_XMP -> xmp(document)
            ACTION_TEXT -> text(document, pages, request)
            ACTION_IMAGES -> listing(PdfExtraction.imageListing(PdfExtraction.images(document, pages)))
            ACTION_ATTACHMENTS -> listing(PdfExtraction.attachmentListing(PdfExtraction.attachments(document)))
            ACTION_BOOKMARKS -> listing(PdfExtraction.bookmarks(document))
            ACTION_LINKS -> listing(PdfExtraction.links(document))
            ACTION_ANNOTATIONS -> listing(PdfExtraction.annotations(document))
            ACTION_FONTS -> listing(PdfExtraction.fonts(document))
            ACTION_LABELS -> listing(PdfExtraction.labels(document))
            ACTION_JSON -> json(document, pages, request)
            ACTION_SAVE_IMAGE -> saveImages(document, pages, request.options[ITEM])
            else -> saveAttachment(document, request.options[ITEM])
        }
        request.progress.report(PROGRESS_DONE)
        return result
    }

    private fun result(
        text: String,
        style: SyntaxStyle = SyntaxStyle.NONE,
        details: Map<String, String> = emptyMap(),
        warnings: List<String> = emptyList(),
        preview: PreviewModel? = null
    ) = UtilityResult(text.toByteArray(Charsets.UTF_8), style, details, warnings, preview)

    private fun keyValues(rows: List<Pair<String, String>>): UtilityResult =
        result(
            rows.joinToString("\n") { "${it.first}: ${it.second}" },
            details = rows.toMap(),
            preview = PreviewModel.KeyValueTable(rows)
        )

    private fun xmp(document: PDDocument): UtilityResult {
        val xmp = PdfExtraction.xmp(document)
        return if (xmp == null) {
            result("", warnings = listOf("The document has no XMP metadata"), details = mapOf("xmp" to "absent"))
        } else {
            result(xmp, SyntaxStyle.XML, mapOf("xmp" to "present"))
        }
    }

    private fun listing(listing: PdfListing): UtilityResult {
        val text = if (listing.rows.isEmpty()) {
            ""
        } else {
            (listOf(listing.headers) + listing.rows).joinToString("\n") { row -> row.joinToString("\t") { it.replace('\t', ' ') } }
        }
        return result(
            text,
            details = mapOf("count" to listing.rows.size.toString()),
            warnings = if (listing.rows.isEmpty()) listOf("No entries found") else emptyList(),
            preview = PreviewModel.Table(listing.headers, listing.rows)
        )
    }

    private fun text(document: PDDocument, pages: List<Int>, request: UtilityRequest): UtilityResult {
        val texts = PdfExtraction.pageTexts(document, pages) { request.cancellation.cancelled }
        val missing = texts.filter { !it.hasTextLayer }.map { it.page }
        val body = texts.joinToString("\n\n") { "--- Page ${it.page} ---\n${it.text}" }
        return result(body, details = ocrDetails(missing), warnings = ocrWarnings(missing))
    }

    private fun ocrDetails(missing: List<Int>): Map<String, String> =
        if (missing.isEmpty()) {
            emptyMap()
        } else {
            mapOf(DETAIL_NO_TEXT_PAGES to missing.joinToString(","), DETAIL_OCR_PAGES to missing.joinToString(","))
        }

    private fun ocrWarnings(missing: List<Int>): List<String> =
        missing.map { "Page $it has no text layer" } +
            if (missing.isEmpty()) emptyList() else listOf("Open pages ${missing.joinToString(",")} in the PDF OCR tool to recognize their text")

    private fun json(document: PDDocument, pages: List<Int>, request: UtilityRequest): UtilityResult {
        val texts = PdfExtraction.pageTexts(document, pages) { request.cancellation.cancelled }
        val missing = texts.filter { !it.hasTextLayer }.map { it.page }
        val info = PdfExtraction.info(document).joinToString(",", "{", "}") { "${PdfJson.string(it.first)}:${PdfJson.string(it.second)}" }
        val pageJson = texts.joinToString(",", "[", "]") {
            "{\"page\":${it.page},\"hasTextLayer\":${it.hasTextLayer},\"text\":${PdfJson.string(it.text)}}"
        }
        val xmp = PdfExtraction.xmp(document)?.let { PdfJson.string(it) } ?: "null"
        val body = buildString {
            append("{\"info\":").append(info)
            append(",\"xmp\":").append(xmp)
            append(",\"pages\":").append(pageJson)
            append(",\"noTextLayerPages\":").append(missing.joinToString(",", "[", "]"))
            append(",\"images\":").append(PdfJson.objects(PdfExtraction.imageListing(PdfExtraction.images(document, pages))))
            append(",\"attachments\":").append(PdfJson.objects(PdfExtraction.attachmentListing(PdfExtraction.attachments(document))))
            append(",\"bookmarks\":").append(PdfJson.objects(PdfExtraction.bookmarks(document)))
            append(",\"links\":").append(PdfJson.objects(PdfExtraction.links(document)))
            append(",\"annotations\":").append(PdfJson.objects(PdfExtraction.annotations(document)))
            append(",\"fonts\":").append(PdfJson.objects(PdfExtraction.fonts(document)))
            append(",\"pageLabels\":").append(PdfJson.objects(PdfExtraction.labels(document)))
            append('}')
        }
        return result(body, SyntaxStyle.JSON, ocrDetails(missing), ocrWarnings(missing))
    }

    private fun selection(item: String?, count: Int): List<Int>? {
        val value = item?.trim().orEmpty()
        if (value.isEmpty() || value.equals("all", ignoreCase = true)) return (1..count).toList()
        val number = value.toIntOrNull() ?: return null
        return if (number in 1..count) listOf(number) else null
    }

    private fun saveImages(document: PDDocument, pages: List<Int>, item: String?): UtilityResult {
        val entries = PdfExtraction.images(document, pages)
        val chosen = selection(item, entries.size)?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("No image matches '${item.orEmpty()}'; the document has ${entries.size} images")
        val files = chosen.map { index ->
            val entry = entries[index - 1]
            val (bytes, extension) = PdfExtraction.imageBytes(entry)
            Triple("page${entry.page}-image${entry.index}.$extension", bytes, extension)
        }
        return binary(files, "images")
    }

    private fun saveAttachment(document: PDDocument, item: String?): UtilityResult {
        val entries = PdfExtraction.attachments(document)
        val chosen = selection(item, entries.size)?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("No attachment matches '${item.orEmpty()}'; the document has ${entries.size} attachments")
        val files = chosen.map { index ->
            val entry = entries[index - 1]
            val bytes = PdfExtraction.attachmentBytes(entry) ?: ByteArray(0)
            Triple(entry.name.substringAfterLast('/').substringAfterLast('\\').ifEmpty { "attachment$index" }, bytes, entry.name.substringAfterLast('.', "bin"))
        }
        return binary(files, "attachments")
    }

    private fun binary(files: List<Triple<String, ByteArray, String>>, archiveName: String): UtilityResult {
        val details = mapOf("count" to files.size.toString(), "fileNames" to files.joinToString("\n") { it.first })
        if (files.size == 1) {
            val (name, bytes, extension) = files.single()
            return UtilityResult(
                bytes, SyntaxStyle.NONE, details + ("fileName" to name), emptyList(), null,
                OutputKind.BINARY, extension, mediaTypeOf(extension)
            )
        }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            val used = HashSet<String>()
            for ((name, bytes, _) in files) {
                var unique = name
                var counter = 1
                while (!used.add(unique)) unique = "${counter++}-$name"
                zip.putNextEntry(ZipEntry(unique))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return UtilityResult(
            out.toByteArray(), SyntaxStyle.NONE, details + ("fileName" to "$archiveName.zip"), emptyList(), null,
            OutputKind.BINARY, "zip", "application/zip"
        )
    }

    private fun mediaTypeOf(extension: String): String = when (extension.lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "pdf" -> "application/pdf"
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    companion object {
        const val ID = "pdf.extractor"
        const val ACTION = "action"
        const val PAGES = "pages"
        const val ITEM = "item"
        const val ACTION_INFO = "info"
        const val ACTION_XMP = "xmp"
        const val ACTION_TEXT = "text"
        const val ACTION_IMAGES = "images"
        const val ACTION_ATTACHMENTS = "attachments"
        const val ACTION_BOOKMARKS = "bookmarks"
        const val ACTION_LINKS = "links"
        const val ACTION_ANNOTATIONS = "annotations"
        const val ACTION_FONTS = "fonts"
        const val ACTION_LABELS = "labels"
        const val ACTION_JSON = "json"
        const val ACTION_SAVE_IMAGE = "save-image"
        const val ACTION_SAVE_ATTACHMENT = "save-attachment"
        const val DETAIL_NO_TEXT_PAGES = "noTextLayerPages"
        const val DETAIL_OCR_PAGES = "ocrPages"
        const val PROGRESS_OPENED = 10
        const val PROGRESS_DONE = 100

        val ACTIONS = listOf(
            ACTION_INFO, ACTION_XMP, ACTION_TEXT, ACTION_IMAGES, ACTION_ATTACHMENTS, ACTION_BOOKMARKS,
            ACTION_LINKS, ACTION_ANNOTATIONS, ACTION_FONTS, ACTION_LABELS, ACTION_JSON,
            ACTION_SAVE_IMAGE, ACTION_SAVE_ATTACHMENT
        )
    }
}
