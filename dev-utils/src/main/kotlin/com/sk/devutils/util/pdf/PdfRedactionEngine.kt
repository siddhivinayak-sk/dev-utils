package com.sk.devutils.util.pdf

import org.apache.pdfbox.contentstream.PDFStreamEngine
import org.apache.pdfbox.contentstream.operator.DrawObject
import org.apache.pdfbox.contentstream.operator.Operator
import org.apache.pdfbox.contentstream.operator.state.Concatenate
import org.apache.pdfbox.contentstream.operator.state.Restore
import org.apache.pdfbox.contentstream.operator.state.Save
import org.apache.pdfbox.contentstream.operator.state.SetGraphicsStateParameters
import org.apache.pdfbox.contentstream.operator.state.SetMatrix
import org.apache.pdfbox.contentstream.operator.text.BeginText
import org.apache.pdfbox.contentstream.operator.text.EndText
import org.apache.pdfbox.contentstream.operator.text.MoveText
import org.apache.pdfbox.contentstream.operator.text.MoveTextSetLeading
import org.apache.pdfbox.contentstream.operator.text.NextLine
import org.apache.pdfbox.contentstream.operator.text.SetCharSpacing
import org.apache.pdfbox.contentstream.operator.text.SetFontAndSize
import org.apache.pdfbox.contentstream.operator.text.SetTextHorizontalScaling
import org.apache.pdfbox.contentstream.operator.text.SetTextLeading
import org.apache.pdfbox.contentstream.operator.text.SetTextRenderingMode
import org.apache.pdfbox.contentstream.operator.text.SetTextRise
import org.apache.pdfbox.contentstream.operator.text.SetWordSpacing
import org.apache.pdfbox.contentstream.operator.text.ShowText
import org.apache.pdfbox.contentstream.operator.text.ShowTextAdjusted
import org.apache.pdfbox.contentstream.operator.text.ShowTextLine
import org.apache.pdfbox.contentstream.operator.text.ShowTextLineAndSpace
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSFloat
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSNumber
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.cos.COSString
import org.apache.pdfbox.pdfparser.PDFStreamParser
import org.apache.pdfbox.pdfwriter.ContentStreamWriter
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.common.PDStream
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentGroup
import org.apache.pdfbox.util.Matrix
import org.apache.pdfbox.util.Vector
import java.awt.Color
import java.awt.Rectangle
import java.awt.geom.NoninvertibleTransformException
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap

internal class RedactionMark(
    val id: Int,
    val page: Int,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val source: String,
    val text: String
) {
    fun contains(x: Float, y: Float): Boolean = x in x0..x1 && y in y0..y1

    fun intersects(a: Float, b: Float, c: Float, d: Float): Boolean = a < x1 && c > x0 && b < y1 && d > y0

    fun covers(a: Float, b: Float, c: Float, d: Float): Boolean =
        a >= x0 - EPS && c <= x1 + EPS && b >= y0 - EPS && d <= y1 + EPS

    private companion object {
        const val EPS = 0.01f
    }
}

internal class GlyphRecord(
    var hit: Boolean,
    val width: Float,
    val charSpacing: Float,
    val wordSpacing: Float,
    val fontSize: Float,
    val scaling: Float,
    val vertical: Boolean
)

internal class CollectedGlyph(
    val text: String,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val run: Int,
    val hasBox: Boolean
) {
    val centerX: Float get() = (x0 + x1) / 2f
    val centerY: Float get() = (y0 + y1) / 2f
}

internal class ScanStats(marks: Int) {
    var characters = 0
    var images = 0
    var others = 0
    var hiddenBlocks = 0
    val glyphsPerMark = IntArray(marks)
    val imagesPerMark = IntArray(marks)
    val othersPerMark = IntArray(marks)
}

internal class StreamContext(val tokens: List<Any>, val write: (List<Any>) -> Unit) {
    val opToken: IntArray
    val opStart: IntArray
    val removed = BooleanArray(tokens.size)
    val overrides = HashMap<Int, Any>()
    val glyphs = HashMap<Int, MutableList<GlyphRecord>>()
    val fonts = HashMap<Int, PDFont>()

    init {
        val indices = tokens.indices.filter { tokens[it] is Operator }
        opToken = indices.toIntArray()
        opStart = IntArray(indices.size) { n -> if (n == 0) 0 else indices[n - 1] + 1 }
    }

    fun dirty(): Boolean = removed.any { it } || overrides.isNotEmpty() || glyphs.values.any { list -> list.any { it.hit } }
}

internal class RedactionScan(
    private val document: PDDocument,
    private val marks: List<RedactionMark>,
    private val fill: Color,
    private val removeHiddenLayers: Boolean,
    private val collect: Boolean,
    private val apply: Boolean
) : PDFStreamEngine() {

    private class MarkedEntry(val removeFrom: Int, val overlay: Boolean)

    private class Frame(val ctx: StreamContext) {
        var cursor = 0
        val glyphCursor = HashMap<Int, Int>()
        val marked = ArrayList<MarkedEntry>()
        var pathStart = -1
        var clip = false
        var minX = 0f
        var minY = 0f
        var maxX = 0f
        var maxY = 0f
    }

    val stats = ScanStats(marks.size)
    val collected = ArrayList<CollectedGlyph>()

    private val contexts = IdentityHashMap<COSStream, StreamContext>()
    private val frames = ArrayList<Frame>()
    private var pageContext: StreamContext? = null
    private var currentFrame: Frame? = null
    private var currentOp = -1
    private var serial = 0
    private val properties = document.documentCatalog.ocProperties

    init {
        addOperator(Concatenate(this))
        addOperator(DrawObject(this))
        addOperator(SetGraphicsStateParameters(this))
        addOperator(Save(this))
        addOperator(Restore(this))
        addOperator(SetMatrix(this))
        addOperator(BeginText(this))
        addOperator(EndText(this))
        addOperator(MoveText(this))
        addOperator(MoveTextSetLeading(this))
        addOperator(NextLine(this))
        addOperator(SetCharSpacing(this))
        addOperator(SetFontAndSize(this))
        addOperator(SetTextHorizontalScaling(this))
        addOperator(SetTextLeading(this))
        addOperator(SetTextRenderingMode(this))
        addOperator(SetTextRise(this))
        addOperator(SetWordSpacing(this))
        addOperator(ShowText(this))
        addOperator(ShowTextAdjusted(this))
        addOperator(ShowTextLine(this))
        addOperator(ShowTextLineAndSpace(this))
    }

    fun scan(page: PDPage) {
        val tokens = PDFStreamParser(page).parse()
        val ctx = StreamContext(tokens) { rewritten ->
            val stream = PDStream(document)
            stream.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(rewritten) }
            page.setContents(stream)
        }
        pageContext = ctx
        frames.clear()
        frames += Frame(ctx)
        processPage(page)
    }

    fun rewrite(): Boolean {
        var changed = false
        val all = contexts.values.toMutableList()
        pageContext?.let { all += it }
        for (ctx in all) {
            if (!ctx.dirty()) continue
            ctx.write(build(ctx))
            changed = true
        }
        return changed
    }

    override fun showForm(form: PDFormXObject) {
        val key = form.cosObject
        val ctx = contexts.getOrPut(key) {
            StreamContext(PDFStreamParser(form).parse()) { rewritten ->
                key.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(rewritten) }
            }
        }
        frames += Frame(ctx)
        try {
            super.showForm(form)
        } finally {
            frames.removeAt(frames.size - 1)
        }
    }

    override fun processOperator(operator: Operator, operands: List<COSBase>) {
        serial++
        val frame = frames.lastOrNull()
        currentFrame = frame
        if (frame != null) {
            currentOp = frame.cursor++
            if (currentOp < frame.ctx.opToken.size) observe(frame, currentOp, operator, operands)
        }
        super.processOperator(operator, operands)
    }

    override fun showGlyph(textRenderingMatrix: Matrix, font: PDFont, code: Int, displacement: Vector) {
        val frame = currentFrame ?: return
        val vertical = font.isVertical
        val lx0 = if (vertical) -0.5f else 0f
        val lx1 = if (vertical) 0.5f else displacement.x
        val ly0 = if (vertical) displacement.y else -0.2f
        val ly1 = if (vertical) 0f else 0.8f
        val corners = listOf(
            textRenderingMatrix.transformPoint(lx0, ly0), textRenderingMatrix.transformPoint(lx1, ly0),
            textRenderingMatrix.transformPoint(lx1, ly1), textRenderingMatrix.transformPoint(lx0, ly1)
        )
        val minX = corners.minOf { it.x }
        val maxX = corners.maxOf { it.x }
        val minY = corners.minOf { it.y }
        val maxY = corners.maxOf { it.y }
        val center = textRenderingMatrix.transformPoint((lx0 + lx1) / 2f, (ly0 + ly1) / 2f)
        if (collect) {
            if (frame.marked.none { it.overlay }) {
                val text = try { font.toUnicode(code) } catch (e: Exception) { null }
                collected += CollectedGlyph(text.orEmpty(), minX, minY, maxX, maxY, serial, true)
            }
            return
        }
        if (marks.isEmpty()) return
        val hitMarks = marks.indices.filter { marks[it].contains(center.x, center.y) }
        val state = graphicsState.textState
        val record = GlyphRecord(
            false, displacement.x, state.characterSpacing, state.wordSpacing,
            state.fontSize, state.horizontalScaling / PERCENT, vertical
        )
        val ctx = frame.ctx
        val list = ctx.glyphs.getOrPut(currentOp) { ArrayList() }
        ctx.fonts[currentOp] = font
        val index = frame.glyphCursor.merge(currentOp, 1) { a, b -> a + b }!! - 1
        val target = if (index < list.size) list[index] else record.also { list += it }
        if (hitMarks.isNotEmpty()) {
            if (!target.hit) {
                target.hit = true
                stats.characters++
            }
            hitMarks.forEach { stats.glyphsPerMark[it]++ }
        }
    }

    private fun observe(frame: Frame, opNo: Int, operator: Operator, operands: List<COSBase>) {
        val name = operator.name ?: return
        val ctx = frame.ctx
        val tokenIndex = ctx.opToken[opNo]
        val start = ctx.opStart[opNo]
        when (name) {
            "BMC", "BDC" -> frame.marked += markedEntry(name, operands, start)
            "EMC" -> if (frame.marked.isNotEmpty()) {
                val entry = frame.marked.removeAt(frame.marked.size - 1)
                if (entry.removeFrom >= 0 && apply) {
                    for (i in entry.removeFrom..tokenIndex) ctx.removed[i] = true
                    stats.hiddenBlocks++
                }
            }
            "m", "l" -> extend(frame, start, operands, 0, 1)
            "c" -> extend(frame, start, operands, 0, 1, 2, 3, 4, 5)
            "v", "y" -> extend(frame, start, operands, 0, 1, 2, 3)
            "re" -> {
                val values = operands.mapNotNull { (it as? COSNumber)?.floatValue() }
                if (values.size == RE_OPERANDS) {
                    extend(frame, start, listOf(operands[0], operands[1]), 0, 1)
                    val x = values[0]
                    val y = values[1]
                    val w = values[2]
                    val h = values[3]
                    extend(frame, start, listOf(COSFloat(x + w), COSFloat(y + h)), 0, 1)
                }
            }
            "W", "W*" -> frame.clip = true
            "S", "s", "f", "F", "f*", "B", "B*", "b", "b*", "n" -> paint(frame, tokenIndex)
            "Do" -> image(frame, opNo, operands)
            "BI" -> inlineImage(frame, tokenIndex, start)
            else -> Unit
        }
    }

    private fun markedEntry(name: String, operands: List<COSBase>, start: Int): MarkedEntry {
        val tag = (operands.firstOrNull() as? COSName)?.name
        val overlay = tag == OVERLAY_TAG
        if (!removeHiddenLayers || name != "BDC" || tag != "OC" || properties == null) return MarkedEntry(-1, overlay)
        val propertyName = operands.getOrNull(1) as? COSName ?: return MarkedEntry(-1, overlay)
        val group = try { resources?.getProperties(propertyName) } catch (e: Exception) { null }
        val hidden = group is PDOptionalContentGroup && !properties.isGroupEnabled(group)
        return MarkedEntry(if (hidden) start else -1, overlay)
    }

    private fun extend(frame: Frame, start: Int, operands: List<COSBase>, vararg positions: Int) {
        if (marks.isEmpty()) return
        val ctm = graphicsState.currentTransformationMatrix
        if (frame.pathStart < 0) {
            frame.pathStart = start
            frame.clip = false
            frame.minX = Float.MAX_VALUE
            frame.minY = Float.MAX_VALUE
            frame.maxX = -Float.MAX_VALUE
            frame.maxY = -Float.MAX_VALUE
        }
        var i = 0
        while (i + 1 < positions.size) {
            val x = (operands.getOrNull(positions[i]) as? COSNumber)?.floatValue()
            val y = (operands.getOrNull(positions[i + 1]) as? COSNumber)?.floatValue()
            if (x != null && y != null) {
                val p = ctm.transformPoint(x, y)
                frame.minX = minOf(frame.minX, p.x)
                frame.minY = minOf(frame.minY, p.y)
                frame.maxX = maxOf(frame.maxX, p.x)
                frame.maxY = maxOf(frame.maxY, p.y)
            }
            i += 2
        }
    }

    private fun paint(frame: Frame, tokenIndex: Int) {
        val start = frame.pathStart
        frame.pathStart = -1
        if (start < 0 || frame.clip || marks.isEmpty()) return
        val covering = marks.indices.filter { marks[it].covers(frame.minX, frame.minY, frame.maxX, frame.maxY) }
        if (covering.isEmpty()) return
        if (apply) for (i in start..tokenIndex) frame.ctx.removed[i] = true
        stats.others++
        covering.forEach { stats.othersPerMark[it]++ }
    }

    private fun bounds(): FloatArray {
        val ctm = graphicsState.currentTransformationMatrix
        val points = listOf(ctm.transformPoint(0f, 0f), ctm.transformPoint(1f, 0f), ctm.transformPoint(1f, 1f), ctm.transformPoint(0f, 1f))
        return floatArrayOf(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
    }

    private fun inlineImage(frame: Frame, tokenIndex: Int, start: Int) {
        if (marks.isEmpty()) return
        val b = bounds()
        val hit = marks.indices.filter { marks[it].intersects(b[0], b[1], b[2], b[3]) }
        if (hit.isEmpty()) return
        if (apply) for (i in start..tokenIndex) frame.ctx.removed[i] = true
        stats.images++
        hit.forEach { stats.imagesPerMark[it]++ }
    }

    private fun image(frame: Frame, opNo: Int, operands: List<COSBase>) {
        if (marks.isEmpty()) return
        val name = operands.lastOrNull() as? COSName ?: return
        val xobject = try { resources?.getXObject(name) } catch (e: Exception) { null }
        if (xobject !is PDImageXObject) return
        val b = bounds()
        val hit = marks.indices.filter { marks[it].intersects(b[0], b[1], b[2], b[3]) }
        if (hit.isEmpty()) return
        stats.images++
        hit.forEach { stats.imagesPerMark[it]++ }
        if (!apply) return
        val ctx = frame.ctx
        val tokenIndex = ctx.opToken[opNo]
        val masked = try { mask(xobject, hit.map { marks[it] }) } catch (e: Exception) { null }
        if (masked == null) {
            for (i in ctx.opStart[opNo]..tokenIndex) ctx.removed[i] = true
        } else {
            ctx.overrides[tokenIndex - 1] = resources.add(masked)
        }
    }

    private fun mask(source: PDImageXObject, hit: List<RedactionMark>): PDImageXObject? {
        if (source.isStencil) return null
        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_IMAGE_PIXELS) return null
        val inverse = try {
            graphicsState.currentTransformationMatrix.createAffineTransform().createInverse()
        } catch (e: NoninvertibleTransformException) {
            return null
        }
        val canvas = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = canvas.createGraphics()
        try {
            g.drawImage(source.image, 0, 0, width, height, null)
            g.color = fill
            for (mark in hit) {
                val xs = DoubleArray(RECT_CORNERS)
                val ys = DoubleArray(RECT_CORNERS)
                val corners = arrayOf(mark.x0 to mark.y0, mark.x1 to mark.y0, mark.x1 to mark.y1, mark.x0 to mark.y1)
                corners.forEachIndexed { i, (x, y) ->
                    val p = java.awt.geom.Point2D.Double()
                    inverse.transform(java.awt.geom.Point2D.Double(x.toDouble(), y.toDouble()), p)
                    xs[i] = p.x * width
                    ys[i] = (1.0 - p.y) * height
                }
                val left = Math.floor(xs.min()).toInt()
                val top = Math.floor(ys.min()).toInt()
                val right = Math.ceil(xs.max()).toInt()
                val bottom = Math.ceil(ys.max()).toInt()
                g.fill(Rectangle(left, top, right - left, bottom - top))
            }
        } finally {
            g.dispose()
        }
        return org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(document, canvas)
    }

    private fun build(ctx: StreamContext): List<Any> {
        val replacements = HashMap<Int, List<Any>>()
        for ((opNo, records) in ctx.glyphs) {
            if (records.none { it.hit }) continue
            val index = ctx.opToken[opNo]
            if (ctx.removed[index]) continue
            val font = ctx.fonts[opNo] ?: continue
            val operator = ctx.tokens[index] as Operator
            val operands = ctx.tokens.subList(ctx.opStart[opNo], index)
            val rewritten = rewriteShow(operator, operands, records, font) ?: continue
            for (i in ctx.opStart[opNo] until index) ctx.removed[i] = true
            replacements[index] = rewritten
        }
        val out = ArrayList<Any>(ctx.tokens.size)
        for (i in ctx.tokens.indices) {
            if (ctx.removed[i]) continue
            val replacement = replacements[i]
            if (replacement != null) out.addAll(replacement) else out.add(ctx.overrides[i] ?: ctx.tokens[i])
        }
        return out
    }

    private fun rewriteShow(operator: Operator, operands: List<Any>, records: List<GlyphRecord>, font: PDFont): List<Any>? {
        val name = operator.name
        val last = operands.lastOrNull() ?: return null
        val items: List<COSBase> = when (name) {
            "Tj", "'", "\"" -> listOf(last as? COSString ?: return null)
            "TJ" -> (last as? COSArray)?.toList() ?: return null
            else -> return null
        }
        val array = COSArray()
        val keep = ByteArrayOutputStream()
        var pending = 0f
        var next = 0
        fun flushKeep() {
            if (keep.size() > 0) {
                array.add(COSString(keep.toByteArray()))
                keep.reset()
            }
        }
        fun flushPending() {
            if (pending != 0f) {
                array.add(COSFloat(pending))
                pending = 0f
            }
        }
        for (item in items) {
            when (item) {
                is COSNumber -> {
                    flushKeep()
                    pending += item.floatValue()
                }
                is COSString -> {
                    val bytes = item.bytes
                    val input = ByteArrayInputStream(bytes)
                    while (input.available() > 0) {
                        val before = bytes.size - input.available()
                        val code = font.readCode(input)
                        val length = bytes.size - input.available() - before
                        val record = records.getOrNull(next++)
                        if (record != null && record.hit) {
                            flushKeep()
                            pending += compensation(record, code == SPACE_CODE && length == 1)
                        } else {
                            flushPending()
                            keep.write(bytes, before, length)
                        }
                    }
                }
                else -> Unit
            }
        }
        flushKeep()
        flushPending()
        val show = Operator.getOperator("TJ")
        return when (name) {
            "'" -> listOf(Operator.getOperator("T*"), array, show)
            "\"" -> listOf(operands[0], Operator.getOperator("Tw"), operands[1], Operator.getOperator("Tc"), Operator.getOperator("T*"), array, show)
            else -> listOf(array, show)
        }
    }

    private fun compensation(record: GlyphRecord, space: Boolean): Float {
        if (record.vertical || record.fontSize == 0f) return 0f
        val spacing = record.charSpacing + if (space) record.wordSpacing else 0f
        return -(record.width * THOUSAND + spacing * THOUSAND / record.fontSize)
    }

    companion object {
        const val OVERLAY_TAG = "RedactionOverlay"
        private const val PERCENT = 100f
        private const val THOUSAND = 1000f
        private const val SPACE_CODE = 32
        private const val RE_OPERANDS = 4
        private const val RECT_CORNERS = 4
        private const val MAX_IMAGE_PIXELS = 50_000_000L
    }
}
