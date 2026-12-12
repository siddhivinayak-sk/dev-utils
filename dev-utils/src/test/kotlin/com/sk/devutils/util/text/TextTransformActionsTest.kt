package com.sk.devutils.util.text

import com.sk.devutils.persist.LineEnding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TextTransformActionsTest {

    private val catalog = TextTransformActions.catalog()
    private val runner = TextActionRunner()

    private fun run(
        id: String,
        input: String,
        params: Map<String, String> = emptyMap(),
        selection: IntRange? = null
    ): TextRunOutcome {
        val action = assertNotNull(catalog.find(id), "missing action $id")
        return runner.run(action, input, selection, params)
    }

    private fun output(id: String, input: String, params: Map<String, String> = emptyMap(), selection: IntRange? = null): String =
        assertIs<TextRunOutcome.Completed>(run(id, input, params, selection)).output

    @Test
    fun `all actions have unique stable ids and group coverage`() {
        assertEquals(TextTransformActions.all.size, catalog.actions().size)
        val groups = catalog.groups()
        listOf(
            TextActionGroup.CASE, TextActionGroup.LINES, TextActionGroup.BLANK_AND_WHITESPACE,
            TextActionGroup.SORT_AND_ORDER, TextActionGroup.ENCODE_AND_CONVERT, TextActionGroup.COMMENT_AND_INDENT
        ).forEach { assertTrue(it in groups, it.name) }
        assertNotNull(catalog.find("case.upper"))
        assertNotNull(catalog.find("lines.sort.asc"))
    }

    @Test
    fun `case actions convert text`() {
        assertEquals("HELLO WORLD", output("case.upper", "Hello World"))
        assertEquals("helloWorldFoo", output("case.camel", "hello_world-foo"))
        assertEquals("XmlHttpRequest", output("case.pascal", "XMLHttpRequest"))
        assertEquals("hello_world", output("case.snake", "helloWorld"))
        assertEquals("Hello-World", output("case.train", "hello world"))
        assertEquals("The Lord of the Rings", output("case.title", "the lord OF the rings"))
        assertEquals("Hello world. Next one!", output("case.sentence", "HELLO WORLD. next ONE!"))
        assertEquals("hELLO", output("case.invert", "Hello"))
    }

    @Test
    fun `selection limits the scope of a case action`() {
        assertEquals("abc DEF ghi", output("case.upper", "abc def ghi", selection = 4..6))
    }

    @Test
    fun `slugify normalizes unicode and limits transformations to the selection`() {
        assertEquals("café-42\n東京-a", output("case.slugify", " Café!!! 42 \n 東京,ａ"))
        assertEquals("left hello-world right", output("case.slugify", "left Hello, World right", selection = 5..16))
        assertEquals("", output("case.slugify", "!?"))
        assertTrue(assertNotNull(catalog.find("case.slugify")).removesContent)
    }

    @Test
    fun `obfuscation masks unicode scalars and preserves scope and line endings`() {
        val id = "convert.text.obfuscate"
        assertEquals("** *\r\n*", output(id, "a\uD83D\uDE00 b\r\nC"))
        assertEquals("h**** 1234", output(id, "hello 1234", mapOf("visiblePrefix" to "1", "visibleSuffix" to "4")))
        assertEquals("#####", output(id, "ab cd", mapOf("mask" to "#", "preserveWhitespace" to "no")))
        assertEquals("left *** right", output(id, "left a\uD83D\uDE00b right", selection = 5..8))
        val action = assertNotNull(catalog.find(id))
        assertTrue(runner.requiresWholeTextConfirmation(action, "secret", null))
        assertFalse(runner.requiresWholeTextConfirmation(action, "secret", 1..3))
    }

    @Test
    fun `obfuscation rejects invalid masks reveal counts and split surrogate pairs`() {
        val id = "convert.text.obfuscate"
        for (params in listOf(
            mapOf("mask" to "ab"), mapOf("mask" to "\u200D"), mapOf("mask" to " "),
            mapOf("visiblePrefix" to "3", "visibleSuffix" to "3")
        )) {
            assertIs<TextRunOutcome.InvalidInput>(run(id, "test", params))
        }
        assertIs<TextRunOutcome.InvalidInput>(run(id, "a\uD83D\uDE00b", selection = 2..2))
        assertIs<TextRunOutcome.InvalidInput>(run(id, "a\uD800b"))
    }

    @Test
    fun `line actions work on selected lines and whole text`() {
        assertEquals("a\nb\nb\nc", output("lines.duplicate", "a\nb\nc", mapOf("line" to "2")))
        assertEquals("b\na\nc", output("lines.move.up", "a\nb\nc", mapOf("line" to "2")))
        assertEquals("a\nc\nb", output("lines.move.down", "a\nb\nc", mapOf("line" to "2")))
        assertEquals("a, b, c", output("lines.join.separator", "a\nb\nc"))
        assertEquals("a\nb\nc\n", output("lines.split.delimiter", "a,b,c\n", mapOf("delimiter" to ",")))
        assertEquals("001: a\n002: b", output("lines.number", "a\nb", mapOf("start" to "1", "padding" to "3", "separator" to ": ")))
        assertEquals("a\nb", output("lines.number.remove", "1. a\n2. b"))
        assertEquals("c\nb\na\n", output("lines.reverse", "a\nb\nc\n"))
    }

    @Test
    fun `delete line before and after current remove neighbours`() {
        assertEquals("a\nc", output("lines.delete.before", "a\nb\nc", mapOf("line" to "3")))
        assertEquals("a\nb", output("lines.delete.after", "a\nb\nc", mapOf("line" to "2")))
    }

    @Test
    fun `wrap breaks at spaces and respects the width`() {
        assertEquals("one two\nthree", output("lines.wrap", "one two three", mapOf("width" to "8")))
    }

    @Test
    fun `whitespace actions`() {
        assertEquals("a\n b", output("blank.trim.trailing", "a  \n b \t"))
        assertEquals("a b", output("blank.collapse.spaces", "a    b"))
        assertEquals("a\n\nb", output("blank.collapse.empty", "a\n\n\n\nb"))
        assertEquals("a\nb", output("blank.remove.blank", "a\n  \n\nb"))
        assertEquals("a   b", output("blank.tabs.to.spaces", "a\tb"))
        assertEquals("\t\tx", output("blank.spaces.to.tabs", "        x"))
        assertEquals("a\n", output("blank.final.newline.add", "a"))
        assertEquals("a", output("blank.final.newline.remove", "a\n\n"))
    }

    @Test
    fun `sort and order actions`() {
        assertEquals("a\nb\nc", output("lines.sort.asc", "c\na\nb"))
        assertEquals("file2\nfile10", output("lines.sort.natural", "file10\nfile2"))
        assertEquals("1.2.3.4\n10.0.0.1\n192.168.0.1", output("lines.sort.ip", "192.168.0.1\n10.0.0.1\n1.2.3.4"))
        assertEquals("x\n2,5\n10", output("lines.sort.decimal", "10\nx\n2,5"))
        assertEquals("a\nb", output("lines.unique", "a\nb\na"))
        assertEquals("b", output("lines.duplicates.remove", "a\nb\na"))
        assertEquals("a\na", output("lines.duplicates.keep", "a\nb\na"))
        assertEquals("2\ta\n1\tb", output("lines.count", "a\nb\na"))
        assertEquals("bb\nc\na", output("lines.sort.length.desc", "a\nbb\nc"))
    }

    @Test
    fun `random line selection respects counts duplicates seeds and scope`() {
        val id = "lines.sample"
        val options = mapOf("count" to "3", "seed" to "42")
        val first = output(id, "a\nb\na\nc", options)
        assertEquals(first, output(id, "a\nb\na\nc", options))
        assertEquals(3, first.lines().size)
        assertEquals(listOf("a", "a", "b", "c"), output(id, "a\nb\na\nc", options + ("count" to "4")).lines().sorted())
        assertIs<TextRunOutcome.InvalidInput>(run(id, "", options))
        assertEquals("\n", output(id, "\n"))
        assertEquals("a\r\n", output(id, "a\r\n", mapOf("seed" to "42")))
        assertIs<TextRunOutcome.InvalidInput>(run(id, "a\nb", options))
        assertIs<TextRunOutcome.InvalidInput>(run(id, "a", mapOf("count" to "0")))
        val selected = output(id, "head\na\nb\ntail", mapOf("seed" to "42"), 5..7)
        assertTrue(selected == "head\na\ntail" || selected == "head\nb\ntail")
        val action = assertNotNull(catalog.find(id))
        assertTrue(runner.requiresWholeTextConfirmation(action, "a\nb", null))
        assertFalse(runner.requiresWholeTextConfirmation(action, "a\nb", 0..0))
    }

    @Test
    fun `sort by column compares the chosen field`() {
        val result = output("lines.sort.column", "x 3\ny 1\nz 2", mapOf("column" to "2"))
        assertEquals("y 1\nz 2\nx 3", result)
    }

    @Test
    fun `encode actions round trip with charsets`() {
        assertEquals("48 65 6C 6C 6F", output("convert.text.hex", "Hello"))
        assertEquals("Hello", output("convert.hex.text", "48 65 6C 6C 6F"))
        assertEquals("C3 A9", output("convert.text.hex", "\u00E9"))
        assertEquals("E9", output("convert.text.hex", "\u00E9", mapOf("charset" to "ISO-8859-1")))
        assertEquals("01001000", output("convert.text.binary", "H"))
        assertEquals("H", output("convert.binary.text", "01001000"))
        assertEquals("SGVsbG8=", output("convert.text.base64", "Hello"))
        assertEquals("Hello", output("convert.base64.text", "SGVsbG8="))
        assertEquals("a%20b%26%C3%A9", output("convert.url.encode", "a b&\u00E9"))
        assertEquals("a b&\u00E9", output("convert.url.decode", "a%20b%26%C3%A9"))
        assertEquals("\\u00E9\\u005C", output("convert.text.unicode", "\u00E9\\"))
        assertEquals("\u00E9\\", output("convert.unicode.text", "\\u00E9\\u005C"))
        assertEquals("&lt;a href=&quot;x&quot;&gt;&amp;&lt;/a&gt;", output("convert.text.html", "<a href=\"x\">&</a>"))
        assertEquals("<a>&", output("convert.html.text", "&lt;a&gt;&amp;"))
        assertEquals("... --- ...", output("convert.text.morse", "SOS"))
        assertEquals("SOS", output("convert.morse.text", "... --- ..."))
        assertEquals("Cafe", output("convert.text.ascii", "Caf\u00E9"))
        assertEquals("72 101", output("convert.text.codepoints", "He"))
    }

    @Test
    fun `invalid decode input reports the first bad position and leaves output to the caller`() {
        val odd = assertIs<TextRunOutcome.InvalidInput>(run("convert.hex.text", "48 6"))
        assertEquals(3, odd.position)
        val bad = assertIs<TextRunOutcome.InvalidInput>(run("convert.hex.text", "48 zz"))
        assertEquals(3, bad.position)
        assertEquals(2, assertIs<TextRunOutcome.InvalidInput>(run("convert.binary.text", "012")).position)
        assertEquals(3, assertIs<TextRunOutcome.InvalidInput>(run("convert.base64.text", "SGV*")).position)
        assertEquals(2, assertIs<TextRunOutcome.InvalidInput>(run("convert.url.decode", "a%zz")).position)
        assertEquals(5, assertIs<TextRunOutcome.InvalidInput>(run("convert.unicode.text", "a\\u12")).position)
        assertEquals(0, assertIs<TextRunOutcome.InvalidInput>(run("convert.morse.text", "...-.-.-.-")).position)
        val invalidUtf8 = assertIs<TextRunOutcome.InvalidInput>(run("convert.hex.text", "41 FF"))
        assertEquals(3, invalidUtf8.position)
    }

    @Test
    fun `parameter validation rejects bad values before running`() {
        val width = assertIs<TextRunOutcome.InvalidInput>(run("lines.wrap", "a b", mapOf("width" to "0")))
        assertEquals("width", width.parameter)
        val charset = assertIs<TextRunOutcome.InvalidInput>(run("convert.text.hex", "a", mapOf("charset" to "no-such-set")))
        assertEquals("charset", charset.parameter)
        val delimiter = assertIs<TextRunOutcome.InvalidInput>(run("lines.split.delimiter", "a", mapOf("delimiter" to "")))
        assertEquals("delimiter", delimiter.parameter)
        val syntax = assertIs<TextRunOutcome.InvalidInput>(run("comment.block", "a", mapOf("syntax" to "hash")))
        assertEquals("syntax", syntax.parameter)
    }

    @Test
    fun `escape and unescape pairs`() {
        assertEquals("a\\\"b\\n", output("escape.json", "a\"b\n"))
        assertEquals("a\"b\n", output("unescape.json", "a\\\"b\\n"))
        assertEquals("\\u00E9", output("escape.java", "\u00E9"))
        assertEquals("A", output("unescape.java", "\\101"))
        assertEquals("\"a,b\"", output("escape.csv", "a,b"))
        assertEquals("a,\"b", output("unescape.csv", "\"a,\"\"b\""))
        assertEquals("a\\.b\\*", output("escape.regex", "a.b*"))
        assertEquals("a.b*", output("unescape.regex", "a\\.b\\*"))
        assertEquals("&lt;a&gt; &apos;x&apos;", output("escape.xml", "<a> 'x'"))
        assertEquals("<a>", output("unescape.xml", "&lt;a&gt;"))
        assertEquals(2, assertIs<TextRunOutcome.InvalidInput>(run("unescape.json", "ab\\x")).position)
        assertEquals(0, assertIs<TextRunOutcome.InvalidInput>(run("unescape.xml", "&&")).position)
    }

    @Test
    fun `comment and indent actions`() {
        assertEquals("// a\n// b", output("comment.toggle", "a\nb"))
        assertEquals("a\nb", output("comment.toggle", "// a\n// b"))
        assertEquals("-- a", output("comment.toggle", "a", mapOf("syntax" to "sql")))
        assertEquals("/* a\nb */", output("comment.block", "a\nb"))
        assertEquals("a\nb", output("comment.remove", "/* a\nb */"))
        assertEquals("    a\n\n    b", output("indent.add", "a\n\nb"))
        assertEquals("a\nb", output("indent.remove", "    a\n\tb"))
        assertEquals("{\n    a;\n}", output("indent.auto", "{\na;\n  }"))
    }

    @Test
    fun `line ending conversion changes all endings and reports the detected one`() {
        val outcome = assertIs<TextRunOutcome.Completed>(run("lineending.crlf", "a\nb\nc"))
        assertEquals("a\r\nb\r\nc", outcome.output)
        assertEquals(LineEnding.LF, outcome.lineEnding)
        assertEquals("a\nb", output("lineending.lf", "a\r\nb"))
        assertEquals("a\rb", output("lineending.cr", "a\nb"))
        assertEquals("ASCII", TextInputDetection.charset("abc"))
        assertEquals("UTF-8", TextInputDetection.charset("\u00E9"))
    }

    @Test
    fun `delete class actions require whole text confirmation without a selection`() {
        val removing = listOf(
            "lines.delete", "lines.join", "lines.unique", "lines.duplicates.remove", "blank.remove.empty",
            "blank.remove.blank", "blank.trim.removeempty", "lines.delete.before", "lines.delete.after"
        )
        for (id in removing) {
            val action = catalog.find(id)!!
            assertTrue(runner.requiresWholeTextConfirmation(action, "a\nb", null), id)
            assertFalse(runner.requiresWholeTextConfirmation(action, "a\nb", 0..0), id)
        }
        assertFalse(runner.requiresWholeTextConfirmation(catalog.find("case.upper")!!, "a", null))
    }

    @Test
    fun `sorting keeps the line multiset and trailing newline`() {
        val input = "b\na\nc\na\n"
        val result = output("lines.sort.asc", input)
        assertEquals("a\na\nb\nc\n", result)
        assertEquals(input.lines().sorted(), result.lines().sorted())
    }
}
