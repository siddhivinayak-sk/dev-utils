package com.sk.devutils.util.pdf

import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode
import org.apache.pdfbox.pdmodel.common.filespecification.PDFileSpecification
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import org.apache.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.IdentityHashMap
import javax.imageio.ImageIO

class PdfListing(val headers: List<String>, val rows: List<List<String>>)

class PdfPageText(val page: Int, val text: String) {
    val hasTextLayer: Boolean
        get() = text.isNotBlank()
}

class PdfImageEntry(val index: Int, val page: Int, val image: PDImageXObject) {
    val format: String
        get() = image.suffix?.lowercase() ?: "unknown"
}

class PdfAttachmentEntry(val index: Int, val name: String, val spec: PDComplexFileSpecification)

object PdfExtraction {

    fun info(document: PDDocument): List<Pair<String, String>> {
        val information = document.documentInformation
        return listOf(
            "title" to information.title.orEmpty(),
            "author" to information.author.orEmpty(),
            "subject" to information.subject.orEmpty(),
            "keywords" to information.keywords.orEmpty(),
            "creator" to information.creator.orEmpty(),
            "producer" to information.producer.orEmpty(),
            "creationDate" to (information.creationDate?.let { date(it) } ?: ""),
            "modificationDate" to (information.modificationDate?.let { date(it) } ?: ""),
            "pages" to document.numberOfPages.toString(),
            "pdfVersion" to document.version.toString(),
            "encrypted" to document.isEncrypted.toString()
        )
    }

    private fun date(calendar: java.util.Calendar): String =
        calendar.toInstant().atZone(calendar.timeZone.toZoneId()).toOffsetDateTime().toString()

    fun xmp(document: PDDocument): String? =
        document.documentCatalog.metadata?.toByteArray()?.toString(Charsets.UTF_8)

    fun pageTexts(document: PDDocument, pages: List<Int>, cancelled: () -> Boolean): List<PdfPageText> {
        val stripper = PDFTextStripper()
        stripper.sortByPosition = true
        return pages.map { page ->
            if (cancelled()) throw java.util.concurrent.CancellationException(PdfExtractorTool.ID)
            stripper.startPage = page
            stripper.endPage = page
            PdfPageText(page, stripper.getText(document).trim())
        }
    }

    fun images(document: PDDocument, pages: List<Int> = (1..document.numberOfPages).toList()): List<PdfImageEntry> {
        val entries = mutableListOf<PdfImageEntry>()
        for (page in pages) {
            val seen = IdentityHashMap<Any, Boolean>()
            collectImages(document.getPage(page - 1).resources, seen) { entries += PdfImageEntry(entries.size + 1, page, it) }
        }
        return entries
    }

    private fun collectImages(resources: PDResources?, seen: IdentityHashMap<Any, Boolean>, sink: (PDImageXObject) -> Unit) {
        if (resources == null) return
        for (name in resources.xObjectNames) {
            val xObject = try {
                resources.getXObject(name)
            } catch (_: IOException) {
                null
            } ?: continue
            if (seen.put(xObject.cosObject, true) != null) continue
            when (xObject) {
                is PDImageXObject -> sink(xObject)
                is PDFormXObject -> collectImages(xObject.resources, seen, sink)
                else -> Unit
            }
        }
    }

    fun imageListing(entries: List<PdfImageEntry>): PdfListing = PdfListing(
        listOf("index", "page", "width", "height", "format"),
        entries.map { listOf(it.index.toString(), it.page.toString(), it.image.width.toString(), it.image.height.toString(), it.format) }
    )

    fun imageBytes(entry: PdfImageEntry): Pair<ByteArray, String> {
        if (entry.format == "jpg") {
            entry.image.createInputStream(listOf(COSName.DCT_DECODE.name)).use { return it.readAllBytes() to "jpg" }
        }
        val out = ByteArrayOutputStream()
        ImageIO.write(entry.image.image, "png", out)
        return out.toByteArray() to "png"
    }

    fun attachments(document: PDDocument): List<PdfAttachmentEntry> {
        val found = mutableListOf<Pair<String, PDComplexFileSpecification>>()
        document.documentCatalog.names?.embeddedFiles?.let { collectNames(it, found) }
        for (page in document.pages) {
            for (annotation in page.annotations) {
                if (annotation is PDAnnotationFileAttachment) {
                    val spec: PDFileSpecification? = annotation.file
                    if (spec is PDComplexFileSpecification) found += (spec.filenameOrPath()) to spec
                }
            }
        }
        return found.mapIndexed { index, (name, spec) -> PdfAttachmentEntry(index + 1, name, spec) }
    }

    private fun PDComplexFileSpecification.filenameOrPath(): String =
        fileUnicode ?: file ?: filename ?: "attachment"

    private fun collectNames(node: PDNameTreeNode<PDComplexFileSpecification>, sink: MutableList<Pair<String, PDComplexFileSpecification>>) {
        node.names?.forEach { (key, value) -> sink += (value.fileUnicode ?: value.file ?: key) to value }
        node.kids?.forEach { collectNames(it, sink) }
    }

    fun attachmentListing(entries: List<PdfAttachmentEntry>): PdfListing = PdfListing(
        listOf("index", "name", "size", "type"),
        entries.map {
            val embedded = it.spec.embeddedFile
            listOf(it.index.toString(), it.name, (embedded?.size ?: -1).toString(), embedded?.subtype.orEmpty())
        }
    )

    fun attachmentBytes(entry: PdfAttachmentEntry): ByteArray? = entry.spec.embeddedFile?.toByteArray()

    fun bookmarks(document: PDDocument): PdfListing {
        val rows = mutableListOf<List<String>>()
        document.documentCatalog.documentOutline?.let { walk(document, it, 0, rows, IdentityHashMap()) }
        return PdfListing(listOf("level", "title", "page"), rows)
    }

    private fun walk(
        document: PDDocument,
        node: PDOutlineNode,
        level: Int,
        rows: MutableList<List<String>>,
        seen: IdentityHashMap<Any, Boolean>
    ) {
        for (item in node.children()) {
            if (seen.put(item.cosObject, true) != null) continue
            rows += listOf(level.toString(), item.title.orEmpty(), pageOf(document, item))
            walk(document, item, level + 1, rows, seen)
        }
    }

    private fun pageOf(document: PDDocument, item: PDOutlineItem): String = try {
        val page = item.findDestinationPage(document)
        if (page == null) "" else (document.pages.indexOf(page) + 1).takeIf { it > 0 }?.toString().orEmpty()
    } catch (_: IOException) {
        ""
    }

    fun links(document: PDDocument): PdfListing {
        val rows = mutableListOf<List<String>>()
        document.pages.forEachIndexed { index, page ->
            for (annotation in page.annotations) {
                if (annotation !is PDAnnotationLink) continue
                val target = when (val action = annotation.action) {
                    is PDActionURI -> action.uri.orEmpty()
                    is PDActionGoTo -> destinationText(document, action.destination)
                    else -> destinationText(document, annotation.destination)
                }
                rows += listOf((index + 1).toString(), rectangle(annotation.rectangle), target)
            }
        }
        return PdfListing(listOf("page", "rect", "target"), rows)
    }

    private fun destinationText(document: PDDocument, destination: Any?): String =
        if (destination is PDPageDestination) {
            val page = destination.page
            val number = if (page != null) document.pages.indexOf(page) + 1 else destination.pageNumber + 1
            if (number > 0) "page $number" else ""
        } else {
            ""
        }

    fun annotations(document: PDDocument): PdfListing {
        val rows = mutableListOf<List<String>>()
        document.pages.forEachIndexed { index, page ->
            for (annotation in page.annotations) {
                rows += listOf(
                    (index + 1).toString(),
                    annotation.subtype.orEmpty(),
                    annotation.contents.orEmpty().replace('\n', ' '),
                    rectangle(annotation.rectangle)
                )
            }
        }
        return PdfListing(listOf("page", "subtype", "contents", "rect"), rows)
    }

    private fun rectangle(rect: org.apache.pdfbox.pdmodel.common.PDRectangle?): String =
        if (rect == null) "" else "${rect.lowerLeftX},${rect.lowerLeftY},${rect.upperRightX},${rect.upperRightY}"

    fun fonts(document: PDDocument): PdfListing {
        val rows = linkedMapOf<String, MutableList<String>>()
        document.pages.forEachIndexed { index, page ->
            collectFonts(page, index + 1, rows, IdentityHashMap())
        }
        return PdfListing(listOf("name", "type", "embedded", "pages"), rows.values.toList())
    }

    private fun collectFonts(page: PDPage, number: Int, rows: MutableMap<String, MutableList<String>>, seen: IdentityHashMap<Any, Boolean>) {
        collectFonts(page.resources, number, rows, seen)
    }

    private fun collectFonts(resources: PDResources?, number: Int, rows: MutableMap<String, MutableList<String>>, seen: IdentityHashMap<Any, Boolean>) {
        if (resources == null) return
        for (name in resources.fontNames) {
            val font = try {
                resources.getFont(name)
            } catch (_: IOException) {
                null
            } ?: continue
            val key = "${font.name}|${font.subType}"
            val row = rows.getOrPut(key) { mutableListOf(font.name.orEmpty(), font.subType.orEmpty(), font.isEmbedded.toString(), "") }
            val pages = row[3].split(',').filter { it.isNotEmpty() }
            if (number.toString() !in pages) row[3] = (pages + number.toString()).joinToString(",")
        }
        for (name in resources.xObjectNames) {
            val xObject = try {
                resources.getXObject(name)
            } catch (_: IOException) {
                null
            }
            if (xObject is PDFormXObject && seen.put(xObject.cosObject, true) == null) {
                collectFonts(xObject.resources, number, rows, seen)
            }
        }
    }

    fun labels(document: PDDocument): PdfListing {
        val labels = try {
            document.documentCatalog.pageLabels?.labelsByPageIndices
        } catch (_: IOException) {
            null
        } ?: return PdfListing(listOf("page", "label"), emptyList())
        return PdfListing(listOf("page", "label"), labels.mapIndexed { index, label -> listOf((index + 1).toString(), label.orEmpty()) })
    }

    fun parsePages(spec: String, pageCount: Int): Pair<List<Int>, String?> {
        val text = spec.trim()
        if (text.isEmpty() || text.equals("all", ignoreCase = true)) return (1..pageCount).toList() to null
        val pages = sortedSetOf<Int>()
        for (token in text.split(',').map { it.trim() }) {
            val bounds = rangeOf(token, pageCount) ?: return emptyList<Int>() to "Invalid page range: '$token'"
            if (bounds.first < 1 || bounds.last > pageCount || bounds.first > bounds.last) {
                return emptyList<Int>() to "Page range '$token' is outside 1-$pageCount"
            }
            pages.addAll(bounds)
        }
        return pages.toList() to null
    }

    private fun rangeOf(token: String, pageCount: Int): IntRange? {
        val parts = token.split('-').map { it.trim() }
        return when {
            parts.size == 1 -> parts[0].toIntOrNull()?.let { it..it }
            parts.size == 2 && parts[0].isEmpty() && parts[1].isNotEmpty() -> parts[1].toIntOrNull()?.let { 1..it }
            parts.size == 2 && parts[1].isEmpty() && parts[0].isNotEmpty() -> parts[0].toIntOrNull()?.let { it..pageCount }
            parts.size == 2 -> {
                val from = parts[0].toIntOrNull()
                val to = parts[1].toIntOrNull()
                if (from != null && to != null) from..to else null
            }
            else -> null
        }
    }
}

object PdfJson {

    fun string(value: String): String {
        val out = StringBuilder("\"")
        for (c in value) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append(String.format("\\u%04x", c.code))
                else -> out.append(c)
            }
        }
        return out.append('"').toString()
    }

    fun objects(listing: PdfListing): String =
        listing.rows.joinToString(",", "[", "]") { row ->
            listing.headers.indices.joinToString(",", "{", "}") { "${string(listing.headers[it])}:${string(row[it])}" }
        }
}
