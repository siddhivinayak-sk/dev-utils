package com.sk.devutils.quality

import org.fife.ui.rsyntaxtextarea.SyntaxConstants
import org.fife.ui.rsyntaxtextarea.Token
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class NoCommentsTest {

    @Test
    fun `main sources of both modules contain no comments`() {
        val roots = sourceRoots()
        val findings = roots.flatMap { root ->
            val files = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            assertTrue(files.isNotEmpty(), "no Kotlin files under $root")
            files.flatMap { file ->
                findCommentLines(file.readText()).map { "${file.relativeTo(root.parentFile.parentFile.parentFile)}:$it" }
            }
        }
        if (findings.isNotEmpty()) fail("comments found:\n" + findings.joinToString("\n"))
    }

    @Test
    fun `scanner ignores comment markers inside literals`() {
        val snippets = listOf(
            "val a = \"// not a comment\"\n",
            "val b = \"https://example.com/path\"\n",
            "val c = \"\"\"\n/* raw */\n// raw\n\"\"\"\n",
            "val d = '/'\n",
            "val e = \"\${'$'}{x} // text\"\n",
            "val f = \"a\" + \"/*\"\n"
        )
        for (snippet in snippets) assertEquals(emptyList(), findCommentLines(snippet), snippet)
    }

    @Test
    fun `scanner flags real comments`() {
        assertEquals(listOf(2), findCommentLines("val a = 1\nval b = 2 // tail\n"))
        assertEquals(listOf(1), findCommentLines("/* block */\nval a = 1\n"))
        assertEquals(listOf(1, 2, 3), findCommentLines("/**\n * doc\n */\nval a = 1\n"))
        assertEquals(listOf(2), findCommentLines("val a = 1\n// line\n"))
    }

    private fun sourceRoots(): List<File> {
        val moduleDir = File(System.getProperty("user.dir")).absoluteFile
        val roots = listOf(
            File(moduleDir, "src/main/kotlin"),
            File(moduleDir.parentFile, "crypto-core/src/main/kotlin")
        )
        for (root in roots) assertTrue(root.isDirectory, "source root missing: $root")
        return roots.map { it.canonicalFile }
    }

    private fun maskRawStrings(source: String): String {
        val out = StringBuilder(source.length)
        var index = 0
        while (index < source.length) {
            if (source.startsWith("\"\"\"", index)) {
                var end = source.indexOf("\"\"\"", index + 3)
                if (end < 0) end = source.length
                while (end + 3 < source.length && source[end + 3] == '"') end++
                val close = minOf(end + 3, source.length)
                out.append("\"\"\"")
                for (i in index + 3 until close - 3) out.append(if (source[i] == '\n') '\n' else ' ')
                if (close - index >= 6) out.append("\"\"\"")
                index = close
            } else {
                out.append(source[index])
                index++
            }
        }
        return out.toString()
    }

    private fun findCommentLines(source: String): List<Int> {
        val document = RSyntaxDocument(SyntaxConstants.SYNTAX_STYLE_KOTLIN)
        document.insertString(0, maskRawStrings(source), null)
        val lines = mutableListOf<Int>()
        val root = document.defaultRootElement
        for (index in 0 until root.elementCount) {
            var token: Token? = document.getTokenListForLine(index)
            while (token != null && token.isPaintable) {
                if (token.isComment) {
                    lines += index + 1
                    break
                }
                token = token.nextToken
            }
        }
        return lines
    }
}
