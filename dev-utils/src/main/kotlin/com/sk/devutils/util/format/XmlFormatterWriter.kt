package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken

internal class XmlFormatterWriter(
    private val settings: XmlFormatterSettings,
    private val cancellation: CancellationToken
) {
    private class Frame(val element: XmlFormatterNode.Element, val depth: Int, val inline: Boolean) {
        val children: List<XmlFormatterNode> =
            if (inline) element.children else element.children.filterNot { it is XmlFormatterNode.Text }
        var index = 0
    }

    private val out = StringBuilder()
    private val pretty = settings.mode == XmlFormatterMode.FORMAT
    private val unit = if (settings.indentStyle == XmlFormatterIndent.TABS) "\t" else " ".repeat(settings.indentWidth)

    fun write(document: XmlFormatterDocument): String {
        out.setLength(0)
        var first = true
        document.declaration?.let {
            out.append(it)
            first = false
        }
        for (node in document.prolog + document.root + document.epilog) {
            if (!first) newline(0)
            first = false
            writeLeaf(node)
        }
        return out.toString()
    }

    private fun writeElement(root: XmlFormatterNode.Element) {
        val stack = ArrayDeque<Frame>()
        open(root, 0, false, stack)
        while (stack.isNotEmpty()) {
            if (cancellation.cancelled) throw XmlFormatterCancelled()
            val frame = stack.last()
            if (frame.index < frame.children.size) {
                val child = frame.children[frame.index++]
                if (!frame.inline) newline(frame.depth + 1)
                if (child is XmlFormatterNode.Element) open(child, frame.depth + 1, frame.inline, stack) else writeLeaf(child)
            } else {
                stack.removeLast()
                if (!frame.inline) newline(frame.depth)
                out.append("</").append(frame.element.name).append('>')
            }
        }
    }

    private fun open(element: XmlFormatterNode.Element, depth: Int, inlineContext: Boolean, stack: ArrayDeque<Frame>) {
        out.append('<').append(element.name)
        val wrap = pretty && !inlineContext && settings.attributePerLine &&
            element.attributes.size > settings.attributeThreshold
        for ((name, value) in element.attributes) {
            if (wrap) newline(depth + 1) else out.append(' ')
            out.append(name).append("=\"")
            escapeAttribute(value)
            out.append('"')
        }
        if (element.children.isEmpty()) {
            out.append("/>")
            return
        }
        out.append('>')
        stack.addLast(Frame(element, depth, inlineContext || !element.block))
    }

    private fun writeLeaf(node: XmlFormatterNode) {
        when (node) {
            is XmlFormatterNode.Text -> escapeText(node.value)
            is XmlFormatterNode.CData ->
                out.append("<![CDATA[").append(node.value.replace("]]>", "]]]]><![CDATA[>")).append("]]>")
            is XmlFormatterNode.Comment -> out.append("<!--").append(node.value).append("-->")
            is XmlFormatterNode.Instruction -> {
                out.append("<?").append(node.target)
                if (node.data.isNotEmpty()) out.append(' ').append(node.data)
                out.append("?>")
            }
            is XmlFormatterNode.EntityReference -> out.append('&').append(node.name).append(';')
            is XmlFormatterNode.Doctype -> out.append(node.declaration)
            is XmlFormatterNode.Element -> writeElement(node)
        }
    }

    private fun newline(depth: Int) {
        if (!pretty) return
        out.append('\n')
        repeat(depth) { out.append(unit) }
    }

    private fun escapeText(value: String) {
        for (character in value) {
            when (character) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '\r' -> out.append("&#13;")
                else -> out.append(character)
            }
        }
    }

    private fun escapeAttribute(value: String) {
        for (character in value) {
            when (character) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '"' -> out.append("&quot;")
                '\t' -> out.append("&#9;")
                '\n' -> out.append("&#10;")
                '\r' -> out.append("&#13;")
                else -> out.append(character)
            }
        }
    }
}
