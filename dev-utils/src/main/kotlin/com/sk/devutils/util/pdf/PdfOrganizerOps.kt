package com.sk.devutils.util.pdf

import org.apache.pdfbox.multipdf.LayerUtility
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDPageLabelRange
import org.apache.pdfbox.pdmodel.common.PDPageLabels
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import org.apache.pdfbox.pdmodel.PDDocumentInformation
import org.apache.pdfbox.util.Matrix
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.math.min

class PdfMark(val title: String, val page: Int?, val children: List<PdfMark>)

class PdfLabelSpec(val startPage: Int, val style: String?, val prefix: String, val first: Int)

class PdfTextSpec(
    val text: String,
    val position: String,
    val size: Float,
    val opacity: Int,
    val angle: Double,
    val gray: Float
)

object PdfOrganizerOps {

    private const val MARGIN = 36f

    val POSITIONS = listOf(
        "center", "top-left", "top-center", "top-right", "bottom-left", "bottom-center", "bottom-right"
    )

    fun subset(source: PDDocument, pages: List<Int>): PDDocument {
        val target = PDDocument()
        try {
            for (page in pages) target.importPage(source.getPage(page - 1))
        } catch (e: Throwable) {
            target.close()
            throw e
        }
        return target
    }

    fun rotate(document: PDDocument, pages: Collection<Int>, degrees: Int) {
        for (page in pages) {
            val target = document.getPage(page - 1)
            target.rotation = ((target.rotation + degrees) % 360 + 360) % 360
        }
    }

    fun delete(document: PDDocument, pages: Collection<Int>) {
        for (page in pages.sortedDescending()) document.removePage(page - 1)
    }

    fun reorder(document: PDDocument, order: List<Int>) {
        val count = document.numberOfPages
        val first = order.distinct()
        val sequence = first + (1..count).filter { it !in first }
        val all = sequence.map { document.getPage(it - 1) }
        for (index in (count - 1) downTo 0) document.removePage(index)
        all.forEach { document.addPage(it) }
    }

    fun insertBlank(document: PDDocument, after: Collection<Int>) {
        for (position in after.sortedDescending()) {
            val reference = document.getPage(if (position == 0) 0 else position - 1)
            val blank = PDPage(PDRectangle(reference.mediaBox.width, reference.mediaBox.height))
            if (position == 0) {
                document.pages.insertBefore(blank, reference)
            } else {
                document.pages.insertAfter(blank, reference)
            }
        }
    }

    fun crop(document: PDDocument, pages: Collection<Int>, margins: FloatArray) {
        for (index in pages) {
            val page = document.getPage(index - 1)
            val box = page.cropBox
            val width = box.width - margins[0] - margins[2]
            val height = box.height - margins[1] - margins[3]
            require(width > 0 && height > 0) { "Crop margins leave nothing of page $index" }
            page.cropBox = PDRectangle(box.lowerLeftX + margins[0], box.lowerLeftY + margins[1], width, height)
        }
    }

    fun nUp(source: PDDocument, columns: Int, rows: Int, cancelled: () -> Boolean): PDDocument {
        val target = PDDocument()
        try {
            val layer = LayerUtility(target)
            val perSheet = columns * rows
            val first = source.getPage(0).cropBox
            val sheetWidth = first.width
            val sheetHeight = first.height
            val cellWidth = sheetWidth / columns
            val cellHeight = sheetHeight / rows
            var start = 0
            while (start < source.numberOfPages) {
                if (cancelled()) throw java.util.concurrent.CancellationException("pdf.organizer")
                val sheet = PDPage(PDRectangle(sheetWidth, sheetHeight))
                target.addPage(sheet)
                PDPageContentStream(target, sheet).use { content ->
                    for (slot in 0 until perSheet) {
                        val index = start + slot
                        if (index >= source.numberOfPages) break
                        val box = source.getPage(index).cropBox
                        val form = layer.importPageAsForm(source, index)
                        val scale = min(cellWidth / box.width, cellHeight / box.height)
                        val column = slot % columns
                        val row = slot / columns
                        val x = column * cellWidth + (cellWidth - box.width * scale) / 2
                        val y = sheetHeight - (row + 1) * cellHeight + (cellHeight - box.height * scale) / 2
                        content.saveGraphicsState()
                        content.transform(Matrix(scale, 0f, 0f, scale, x - box.lowerLeftX * scale, y - box.lowerLeftY * scale))
                        content.drawForm(form)
                        content.restoreGraphicsState()
                    }
                }
                start += perSheet
            }
        } catch (e: Throwable) {
            target.close()
            throw e
        }
        return target
    }

    fun requireEncodable(text: String) {
        PDType1Font(Standard14Fonts.FontName.HELVETICA).encode(text)
    }

    fun stampText(document: PDDocument, pages: Collection<Int>, spec: PdfTextSpec, templateFor: (Int) -> String) {
        val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
        for (index in pages) {
            val page = document.getPage(index - 1)
            val text = templateFor(index)
            val width = font.getStringWidth(text) / 1000f * spec.size
            val box = pageBox(page)
            val (x, y) = anchor(box, spec.position, width, spec.size)
            PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
                applyOpacity(content, spec.opacity)
                content.setNonStrokingColor(spec.gray)
                content.transform(Matrix.getTranslateInstance(x + width / 2, y + spec.size / 2))
                if (spec.angle != 0.0) content.transform(Matrix.getRotateInstance(Math.toRadians(spec.angle), 0f, 0f))
                content.beginText()
                content.setFont(font, spec.size)
                content.newLineAtOffset(-width / 2, -spec.size / 2)
                content.showText(text)
                content.endText()
            }
        }
    }

    fun stampImage(
        document: PDDocument,
        pages: Collection<Int>,
        image: ByteArray,
        position: String,
        width: Float,
        opacity: Int
    ) {
        val picture = PDImageXObject.createFromByteArray(document, image, "stamp")
        val height = width * picture.height / picture.width
        for (index in pages) {
            val page = document.getPage(index - 1)
            val (x, y) = anchor(pageBox(page), position, width, height)
            PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
                applyOpacity(content, opacity)
                content.drawImage(picture, x, y, width, height)
            }
        }
    }

    private fun applyOpacity(content: PDPageContentStream, opacity: Int) {
        if (opacity >= 100) return
        val state = PDExtendedGraphicsState()
        state.nonStrokingAlphaConstant = opacity / 100f
        state.strokingAlphaConstant = opacity / 100f
        content.setGraphicsStateParameters(state)
    }

    private fun pageBox(page: PDPage): PDRectangle = page.cropBox ?: page.mediaBox

    private fun anchor(box: PDRectangle, position: String, width: Float, height: Float): Pair<Float, Float> {
        val x = when {
            position.endsWith("left") -> box.lowerLeftX + MARGIN
            position.endsWith("right") -> box.upperRightX - MARGIN - width
            else -> box.lowerLeftX + (box.width - width) / 2
        }
        val y = when {
            position.startsWith("top") -> box.upperRightY - MARGIN - height
            position.startsWith("bottom") -> box.lowerLeftY + MARGIN
            else -> box.lowerLeftY + (box.height - height) / 2
        }
        return x to y
    }

    fun marksOf(document: PDDocument, keep: List<Int>): List<PdfMark> {
        val outline = document.documentCatalog.documentOutline ?: return emptyList()
        return marksUnder(outline, document, keep)
    }

    private fun marksUnder(node: PDOutlineNode, document: PDDocument, keep: List<Int>): List<PdfMark> =
        node.children().map { PdfMark(it.title.orEmpty(), pageIndex(it, document, keep), marksUnder(it, document, keep)) }

    private fun pageIndex(item: PDOutlineItem, document: PDDocument, keep: List<Int>): Int? {
        val page = try {
            item.findDestinationPage(document)
        } catch (_: IOException) {
            null
        } ?: return null
        val index = document.pages.indexOf(page)
        if (index < 0) return null
        return keep.indexOf(index + 1).takeIf { it >= 0 }
    }

    fun topLevelStarts(document: PDDocument): List<Pair<String, Int>> {
        val outline = document.documentCatalog.documentOutline ?: return emptyList()
        val all = (1..document.numberOfPages).toList()
        return outline.children().mapNotNull { item ->
            pageIndex(item, document, all)?.let { item.title.orEmpty() to it + 1 }
        }
    }

    fun addMark(parent: PDOutlineNode, mark: PdfMark, target: PDDocument, offset: Int) {
        val item = PDOutlineItem()
        item.title = mark.title
        mark.page?.let { item.destination = destinationTo(target.getPage(offset + it)) }
        parent.addLast(item)
        mark.children.forEach { addMark(item, it, target, offset) }
    }

    fun destinationTo(page: PDPage): PDPageFitDestination {
        val destination = PDPageFitDestination()
        destination.page = page
        return destination
    }

    fun newOutline(document: PDDocument): PDDocumentOutline {
        val outline = PDDocumentOutline()
        document.documentCatalog.documentOutline = outline
        return outline
    }

    fun replaceBookmarks(document: PDDocument, marks: List<PdfMark>) {
        if (marks.isEmpty()) {
            document.documentCatalog.documentOutline = null
            return
        }
        val outline = newOutline(document)
        marks.forEach { addMark(outline, it, document, 0) }
        outline.openNode()
    }

    fun replaceLabels(document: PDDocument, specs: List<PdfLabelSpec>) {
        if (specs.isEmpty()) {
            document.documentCatalog.cosObject.removeItem(org.apache.pdfbox.cos.COSName.PAGE_LABELS)
            return
        }
        val labels = PDPageLabels(document)
        for (spec in specs.sortedBy { it.startPage }) {
            val range = PDPageLabelRange()
            range.style = spec.style
            range.prefix = spec.prefix.ifEmpty { null }
            range.start = spec.first
            labels.setLabelItem(spec.startPage - 1, range)
        }
        if (specs.none { it.startPage == 1 }) labels.setLabelItem(0, PDPageLabelRange())
        document.documentCatalog.pageLabels = labels
    }

    fun embeddedFiles(document: PDDocument): MutableMap<String, PDComplexFileSpecification> {
        val root = document.documentCatalog.names?.embeddedFiles ?: return linkedMapOf()
        val found = linkedMapOf<String, PDComplexFileSpecification>()
        collect(root, found)
        return found
    }

    private fun collect(node: PDEmbeddedFilesNameTreeNode, found: MutableMap<String, PDComplexFileSpecification>) {
        node.names?.let { found.putAll(it) }
        node.kids?.forEach { collect(it as PDEmbeddedFilesNameTreeNode, found) }
    }

    fun writeEmbeddedFiles(document: PDDocument, files: Map<String, PDComplexFileSpecification>) {
        val catalog = document.documentCatalog
        val dictionary = catalog.names ?: PDDocumentNameDictionary(catalog)
        if (files.isEmpty()) {
            dictionary.embeddedFiles = null
        } else {
            val tree = PDEmbeddedFilesNameTreeNode()
            tree.names = files
            dictionary.embeddedFiles = tree
        }
        catalog.names = dictionary
    }

    fun attach(document: PDDocument, name: String, bytes: ByteArray): PDComplexFileSpecification {
        val spec = PDComplexFileSpecification()
        spec.file = name
        spec.fileUnicode = name
        val embedded = PDEmbeddedFile(document, ByteArrayInputStream(bytes))
        embedded.size = bytes.size
        spec.embeddedFile = embedded
        spec.embeddedFileUnicode = embedded
        return spec
    }

    fun clearInformation(document: PDDocument): List<String> {
        val information = document.documentInformation
        val keys = information.metadataKeys.sorted()
        document.documentInformation = PDDocumentInformation()
        return keys
    }
}
