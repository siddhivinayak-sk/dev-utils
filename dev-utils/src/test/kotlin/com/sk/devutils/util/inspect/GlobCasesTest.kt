package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import java.io.File
import java.nio.file.FileSystem
import java.nio.file.FileSystems
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

class GlobCasesTest {
    private val tool = GlobTool()

    @TempDir
    lateinit var tempDir: Path

    @ParameterizedTest(name = "{0}")
    @MethodSource("wildcardCases")
    fun wildcardTokensMatchOnlyTheirCandidates(case: TokenCase) {
        assertTokenCase(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("classCases")
    fun characterClassesMatchOnlyTheirCandidates(case: TokenCase) {
        assertTokenCase(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("groupAndEscapeCases")
    fun groupsAndEscapesMatchOnlyTheirCandidates(case: TokenCase) {
        assertTokenCase(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("windowsCases")
    fun windowsSemanticsMatchOnlyTheirCandidates(case: TokenCase) {
        assertTokenCase(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("semanticsCases")
    fun unixAndWindowsSemanticsDecideEachCandidate(case: SemanticsCase) {
        for (semantics in GlobSemantics.entries) {
            val expected = case.expectedFor(semantics)
            val result = tool.run(request(case.candidate, case.glob, semantics))
            assertEquals(semantics.name, result.details[GlobTool.DETAIL_SEMANTICS])
            assertEquals((semantics == GlobSemantics.UNIX).toString(), result.details[GlobTool.DETAIL_CASE_SENSITIVE])
            assertEquals(if (expected) "1" else "0", result.details[GlobTool.DETAIL_MATCHED], "$semantics")
            assertEquals(if (expected) "0" else "1", result.details[GlobTool.DETAIL_UNMATCHED], "$semantics")
            withJdk(semantics) { systems ->
                jdkVerdicts(systems, semantics, case.glob, case.candidate)
                    .forEach { assertEquals(expected, it, "JDK $semantics") }
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("regexCases")
    fun globTranslatesToTheExactRegexPerFlavour(case: RegexCase) {
        for (semantics in GlobSemantics.entries) {
            val expected = case.regexFor(semantics)
            assertEquals(expected, GlobTranslator.toRegex(case.glob, semantics), "$semantics")
            val compiled = GlobTranslator.compile(case.glob, semantics)
            assertEquals(expected, compiled.pattern())
            assertEquals(semantics.regexFlags, compiled.flags())
            assertTrue(tool.validate(request("a", case.glob, semantics)).isEmpty())
            assertEquals(expected, tool.run(request("a", case.glob, semantics)).details[GlobTool.DETAIL_REGEX])
            val pattern = Pattern.compile(expected, semantics.regexFlags)
            withJdk(semantics) { systems ->
                for (probe in PROBES) {
                    val ours = pattern.matcher(semantics.normalize(probe)).matches()
                    jdkVerdicts(systems, semantics, case.glob, probe)
                        .forEach { assertEquals(it, ours, "$semantics $probe") }
                }
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidCases")
    fun invalidGlobReportsReasonPositionAndThrows(case: InvalidCase) {
        val finding = tool.validate(request("a", case.glob, case.semantics)).single()
        assertEquals(GlobTool.OPTION_GLOB, finding.optionKey)
        assertEquals(case.position, finding.position)
        val failure = assertFailsWith<GlobSyntaxException> { tool.run(request("a", case.glob, case.semantics)) }
        assertEquals(case.glob, failure.glob)
        assertEquals(case.glob, failure.pattern)
        assertEquals(finding.reason, failure.reason)
        assertEquals(failure.reason, failure.description)
        if (case.position == null) {
            assertEquals(-1, failure.index)
            val cause = assertIs<PatternSyntaxException>(failure.cause)
            assertEquals(Messages.text(case.reasonKey, cause.description), failure.reason)
        } else {
            assertEquals(case.position, RemediationCatalog.positionAt(case.glob, failure.index))
            assertEquals(Messages.text(case.reasonKey, *case.args.toTypedArray()), failure.reason)
        }
        val notice = RemediationCatalog.noticeFor(GlobTool.ID, failure, null)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(case.position, notice.position)
        assertTrue(notice.remediation.contains("glob pattern"), notice.remediation)
        assertEquals(case.position, RemediationCatalog.noticeFor(GlobTool.ID, finding).position)
        withJdk(case.semantics) { systems ->
            systems.forEach { assertFailsWith<PatternSyntaxException> { it.getPathMatcher("glob:${case.glob}") } }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("inputCases")
    fun candidateLinesAreMarkedCountedAndGrouped(case: InputCase) {
        val result = tool.run(request(case.text, case.glob, case.semantics))
        val expectedOutput = case.lines.joinToString("\n") { (candidate, isMatch) ->
            (if (isMatch) "[match]   " else "[no match]") + " " + candidate
        }
        assertEquals(expectedOutput, String(result.output, Charsets.UTF_8))
        val matched = case.lines.filter { it.second }.map { it.first }
        val unmatched = case.lines.filterNot { it.second }.map { it.first }
        val preview = assertIs<PreviewModel.GroupedLists>(result.preview)
        assertEquals(
            listOf(Messages.text("utility.glob.group.matched"), Messages.text("utility.glob.group.unmatched")),
            preview.groups.keys.toList()
        )
        assertEquals(listOf(matched, unmatched), preview.groups.values.toList())
        val expectedDetails = linkedMapOf(
            GlobTool.DETAIL_GLOB to case.glob,
            GlobTool.DETAIL_SEMANTICS to case.semantics.name,
            GlobTool.DETAIL_REGEX to GlobTranslator.toRegex(case.glob, case.semantics),
            GlobTool.DETAIL_CASE_SENSITIVE to case.semantics.caseSensitive.toString(),
            GlobTool.DETAIL_CANDIDATES to case.lines.size.toString(),
            GlobTool.DETAIL_MATCHED to matched.size.toString(),
            GlobTool.DETAIL_UNMATCHED to unmatched.size.toString()
        )
        assertEquals(expectedDetails.toList(), result.details.toList())
        val warnings = if (case.lines.isEmpty()) listOf(Messages.text("utility.glob.warning.noCandidates")) else emptyList()
        assertEquals(warnings, result.warnings)
    }

    @ParameterizedTest(name = "cancelled at check {0}")
    @ValueSource(ints = [1, 2, 3, 4, 5])
    fun cancellationIsCheckedBeforeEachCandidateAndAtTheEnd(cancelAt: Int) {
        val token = CountingToken(cancelAt)
        val request = request("a\n\nb\r\nc\n", "*", cancellation = token)
        if (cancelAt <= 4) {
            val failure = assertFailsWith<CancellationException> { tool.run(request) }
            assertEquals(GlobTool.ID, failure.message)
            assertEquals(cancelAt, token.reads)
        } else {
            assertEquals("3", tool.run(request).details[GlobTool.DETAIL_CANDIDATES])
            assertEquals(4, token.reads)
        }
    }

    private fun assertTokenCase(case: TokenCase) {
        val text = (case.matching + case.unmatched).joinToString("\n")
        val result = tool.run(request(text, case.glob, case.semantics))
        val groups = assertIs<PreviewModel.GroupedLists>(result.preview).groups.values.toList()
        assertEquals(listOf(case.matching, case.unmatched), groups)
        val pattern = GlobTranslator.compile(case.glob, case.semantics)
        val expectations = case.matching.map { it to true } + case.unmatched.map { it to false }
        withJdk(case.semantics) { systems ->
            for ((candidate, expected) in expectations) {
                assertEquals(expected, GlobTranslator.matches(pattern, candidate, case.semantics), candidate)
                jdkVerdicts(systems, case.semantics, case.glob, candidate)
                    .forEach { assertEquals(expected, it, "JDK $candidate") }
            }
        }
    }

    private fun withJdk(semantics: GlobSemantics, block: (List<FileSystem>) -> Unit) {
        val host = FileSystems.getDefault().takeIf { HOST_SEMANTICS == semantics }
        if (semantics != GlobSemantics.UNIX) {
            block(listOfNotNull(host))
            return
        }
        val archive = tempDir.resolve("glob-${System.nanoTime()}.zip")
        FileSystems.newFileSystem(archive, mapOf("create" to "true")).use { zip ->
            block(listOfNotNull(host, zip))
        }
    }

    private fun jdkVerdicts(
        systems: List<FileSystem>,
        semantics: GlobSemantics,
        glob: String,
        candidate: String
    ): List<Boolean> =
        systems.mapNotNull { fileSystem ->
            val path = try {
                fileSystem.getPath(candidate)
            } catch (invalid: InvalidPathException) {
                null
            }
            path?.takeIf { it.toString() == semantics.normalize(candidate) }
                ?.let { fileSystem.getPathMatcher("glob:$glob").matches(it) }
        }

    private fun request(
        text: String,
        glob: String,
        semantics: GlobSemantics = GlobSemantics.UNIX,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): UtilityRequest = UtilityRequest(
        text.toByteArray(Charsets.UTF_8),
        null,
        mapOf(GlobTool.OPTION_GLOB to glob, GlobTool.OPTION_SEMANTICS to semantics.name),
        Charsets.UTF_8,
        cancellation,
        ProgressSink.IGNORED
    )

    private class CountingToken(private val cancelAt: Int) : CancellationToken {
        var reads = 0

        override val cancelled: Boolean
            get() = ++reads >= cancelAt
    }

    class TokenCase(
        private val label: String,
        val glob: String,
        val matching: List<String>,
        val unmatched: List<String>,
        val semantics: GlobSemantics = GlobSemantics.UNIX
    ) {
        override fun toString(): String = "$label: $glob"
    }

    class SemanticsCase(
        private val label: String,
        val glob: String,
        val candidate: String,
        private val unix: Boolean,
        private val windows: Boolean
    ) {
        fun expectedFor(semantics: GlobSemantics): Boolean = if (semantics == GlobSemantics.UNIX) unix else windows

        override fun toString(): String = label
    }

    class RegexCase(val glob: String, private val unix: String, private val windows: String = unix) {
        fun regexFor(semantics: GlobSemantics): String = if (semantics == GlobSemantics.UNIX) unix else windows

        override fun toString(): String = glob
    }

    class InvalidCase(
        private val label: String,
        val glob: String,
        val position: TextPosition?,
        val reasonKey: String,
        val args: List<String> = emptyList(),
        val semantics: GlobSemantics = GlobSemantics.UNIX
    ) {
        override fun toString(): String = label
    }

    class InputCase(
        private val label: String,
        val text: String,
        val glob: String,
        val lines: List<Pair<String, Boolean>>,
        val semantics: GlobSemantics = GlobSemantics.UNIX
    ) {
        override fun toString(): String = label
    }

    companion object {
        private val HOST_SEMANTICS = if (File.separatorChar == '\\') GlobSemantics.WINDOWS else GlobSemantics.UNIX
        private const val UNCLOSED_CLASS = "utility.glob.reason.unclosedClass"
        private const val UNCLOSED_GROUP = "utility.glob.reason.unclosedGroup"
        private const val NESTED_GROUP = "utility.glob.reason.nestedGroup"
        private const val NO_ESCAPE = "utility.glob.reason.noEscape"
        private const val SEPARATOR_IN_CLASS = "utility.glob.reason.separatorInClass"
        private const val INVALID_RANGE = "utility.glob.reason.invalidRange"
        private const val REGEX = "utility.glob.reason.regex"
        private val PROBES = listOf(
            "a.txt", ".txt", "src/a.kt", "a/b/c.kt", "a", "b", "-", "^", "[", "&", "x", "xa", "ab", "a{b", "*",
            "a+b(c)|d$", "a}b,c", "/etc/hosts", "Éa", "éa", """a\b.txt"""
        )

        @JvmStatic
        fun wildcardCases(): List<TokenCase> = listOf(
            TokenCase("star stays within a segment", "*.txt", listOf("a.txt", ".txt", "a.b.txt"), listOf("src/a.txt", "a.txt.bak", "a.TXT")),
            TokenCase("star after a directory", "src/*", listOf("src/a", "src/.hidden"), listOf("src/a/b", "src", "lib/src/a")),
            TokenCase("double star crosses segments", "src/**", listOf("src/a", "src/a/b/c"), listOf("src", "lib/src/a")),
            TokenCase("double star slash needs a separator", "**/*.kt", listOf("a/b.kt", "a/b/c.kt", "/b.kt"), listOf("b.kt", "a/b.kts")),
            TokenCase("double star without slash", "**.kt", listOf("b.kt", "a/b/c.kt", ".kt"), listOf("a/b.kts")),
            TokenCase("double star alone", "**", listOf("a", "a/b/c", "/x"), emptyList()),
            TokenCase("question mark is one character", "file?.log", listOf("file1.log", "fileA.log", "file..log"), listOf("file.log", "file12.log", "file/.log")),
            TokenCase("question marks count characters", "??", listOf("ab", "é1"), listOf("a", "abc", "/a")),
            TokenCase("star matches dot files", ".*", listOf(".git", ".bashrc"), listOf("git", "a/.git")),
            TokenCase("hidden directory contents", ".git/**", listOf(".git/config", ".git/a/b"), listOf("git/config", ".gitignore")),
            TokenCase("leading slash is the root", "/*", listOf("/etc", "/a.txt"), listOf("etc", "/etc/x")),
            TokenCase("rooted double star", "/**", listOf("/etc/x", "/a"), listOf("etc/x")),
            TokenCase("unix is case sensitive", "*.TXT", listOf("a.TXT"), listOf("a.txt", "a.Txt")),
            TokenCase("unix non-ascii is case sensitive", "É*", listOf("École"), listOf("école"))
        )

        @JvmStatic
        fun classCases(): List<TokenCase> = listOf(
            TokenCase("listed characters", "[abc].md", listOf("a.md", "c.md"), listOf("d.md", "ab.md", "A.md")),
            TokenCase("ranges", "v[0-9][a-z]", listOf("v1a", "v9z"), listOf("v1A", "va1", "v10")),
            TokenCase("multiple ranges", "[a-cx-z]", listOf("b", "y"), listOf("d", "w")),
            TokenCase("negated class", "[!a]*", listOf("b", "bab", ".a"), listOf("a", "abc", "/x")),
            TokenCase("negated range", "[!0-9]", listOf("x", "-"), listOf("5", "/")),
            TokenCase("leading dash is literal", "[-a]", listOf("-", "a"), listOf("b", "--")),
            TokenCase("trailing dash is literal", "[a-]", listOf("a", "-"), listOf("b", "a-")),
            TokenCase("lone dash", "[-]", listOf("-"), listOf("a")),
            TokenCase("negated leading dash", "[!-a]", listOf("b"), listOf("-", "a")),
            TokenCase("caret is literal", "[^a]", listOf("^", "a"), listOf("b")),
            TokenCase("open bracket inside a class", "[[]x", listOf("[x"), listOf("x", "]x")),
            TokenCase("double ampersand is literal", "[a&&b]", listOf("a", "&", "b"), listOf("c")),
            TokenCase("class never matches a separator", "a[!b]c", listOf("axc"), listOf("a/c", "abc")),
            TokenCase("unix class backslash is literal", """[\]""", listOf("""\"""), listOf("a"))
        )

        @JvmStatic
        fun groupAndEscapeCases(): List<TokenCase> = listOf(
            TokenCase("alternatives", "*.{kt,kts}", listOf("a.kt", "b.kts"), listOf("a.k", "a.ktss", "a/b.kt")),
            TokenCase("alternatives with wildcards", "{*.kt,src/**}", listOf("a.kt", "src/x/y"), listOf("a/b.kt", "lib/x")),
            TokenCase("empty group", "a{}b", listOf("ab"), listOf("a{}b", "a b")),
            TokenCase("trailing empty alternative", "log{.old,}", listOf("log", "log.old"), listOf("log.", "logold")),
            TokenCase("leading empty alternative", "{,x}y", listOf("y", "xy"), listOf("xxy")),
            TokenCase("group before double star", "{src,test}/**", listOf("src/a/b", "test/x"), listOf("lib/a", "src")),
            TokenCase("comma outside a group", "*,*", listOf("a,b", ","), listOf("ab")),
            TokenCase("closing brace outside a group", "a}b", listOf("a}b"), listOf("ab")),
            TokenCase("escaped star", """a\*b""", listOf("a*b"), listOf("axb", "ab")),
            TokenCase("escaped question mark", """a\?""", listOf("a?"), listOf("ab")),
            TokenCase("escaped open brace", """a\{b""", listOf("a{b"), listOf("ab")),
            TokenCase("escaped brace pair", """\{a,b\}""", listOf("{a,b}"), listOf("a", "b")),
            TokenCase("escaped bracket", """\[a]""", listOf("[a]"), listOf("a")),
            TokenCase("escaped ordinary characters", """\a\b""", listOf("ab"), listOf("""\a\b""")),
            TokenCase("regex metacharacters are literal", "a+b(c)|d$", listOf("a+b(c)|d$"), listOf("aab(c)|d", "aabcd")),
            TokenCase("dot is literal", "a.b", listOf("a.b"), listOf("axb"))
        )

        @JvmStatic
        fun windowsCases(): List<TokenCase> = listOf(
            TokenCase("windows star ignores case", "*.TXT", listOf("a.txt", "B.Txt"), listOf("""a\b.txt""", "a.txt.bak"), GlobSemantics.WINDOWS),
            TokenCase("windows non-ascii case folding", "É*", listOf("é.txt", "ÉCOLE"), listOf("e.txt", "E"), GlobSemantics.WINDOWS),
            TokenCase("windows slash glob takes both separators", "src/*.kt", listOf("""src\a.kt""", "SRC/b.KT"), listOf("""src\x\c.kt""", "src.kt"), GlobSemantics.WINDOWS),
            TokenCase("windows escaped backslash separator", """**\\*.txt""", listOf("""a\b.txt""", "a/b/c.txt"), listOf("b.txt"), GlobSemantics.WINDOWS),
            TokenCase("windows backslash escapes next char", """src\a.kt""", listOf("srca.kt", "SRCA.KT"), listOf("""src\a.kt"""), GlobSemantics.WINDOWS),
            TokenCase("windows question mark skips separators", "a?c", listOf("abc", "ABC"), listOf("""a\c""", "a/c"), GlobSemantics.WINDOWS),
            TokenCase("windows class ignores case", "[a-c]*", listOf("B.txt", "a"), listOf("d.txt"), GlobSemantics.WINDOWS),
            TokenCase("windows negated class", "x[!a]y", listOf("xby", "XBY"), listOf("xAy", """x\y""", "x/y"), GlobSemantics.WINDOWS),
            TokenCase("windows rooted glob", "/etc/*", listOf("""\etc\hosts""", "/etc/hosts"), listOf("""etc\hosts""", """\etc\a\b"""), GlobSemantics.WINDOWS),
            TokenCase("windows group before double star", "{src,test}/**", listOf("""SRC\a""", "Test/b/c"), listOf("""lib\a""", "src"), GlobSemantics.WINDOWS),
            TokenCase("windows double star alone", "**", listOf("a", """a\b\c"""), emptyList(), GlobSemantics.WINDOWS),
            TokenCase("windows dot files", ".*", listOf(".git", ".Bashrc"), listOf("git", """a\.git"""), GlobSemantics.WINDOWS)
        )

        @JvmStatic
        fun semanticsCases(): List<SemanticsCase> = listOf(
            SemanticsCase("ascii case", "*.txt", "A.TXT", unix = false, windows = true),
            SemanticsCase("latin non-ascii case", "é*", "Éa", unix = false, windows = true),
            SemanticsCase("greek case", "σ*", "Σx", unix = false, windows = true),
            SemanticsCase("class case", "[a]", "A", unix = false, windows = true),
            SemanticsCase("question mark over backslash", "a?b", """a\b""", unix = true, windows = false),
            SemanticsCase("question mark over slash", "a?b", "a/b", unix = false, windows = false),
            SemanticsCase("star over backslash", "*", """a\b""", unix = true, windows = false),
            SemanticsCase("escaped backslash glob, backslash path", """**\\*.txt""", """a\b.txt""", unix = true, windows = true),
            SemanticsCase("escaped backslash glob, slash path", """**\\*.txt""", "a/b.txt", unix = false, windows = true),
            SemanticsCase("slash glob, backslash path", "src/*", """src\x""", unix = false, windows = true),
            SemanticsCase("slash glob, slash path", "src/*", "src/x", unix = true, windows = true),
            SemanticsCase("single backslash escape", """src\x""", "srcx", unix = true, windows = true),
            SemanticsCase("rooted glob, backslash path", "/etc/*", """\etc\hosts""", unix = false, windows = true)
        )

        @JvmStatic
        fun regexCases(): List<RegexCase> = listOf(
            RegexCase("*.txt", """^[^/]*\.txt$""", """^[^\\]*\.txt$"""),
            RegexCase("**/*.kt", """^.*/[^/]*\.kt$""", """^.*\\[^\\]*\.kt$"""),
            RegexCase("src/?.kt", """^src/[^/]\.kt$""", """^src\\[^\\]\.kt$"""),
            RegexCase("[a-c]x", """^[[^/]&&[a-c]]x$""", """^[[^\\]&&[a-c]]x$"""),
            RegexCase("[!a]", """^[[^/]&&[^a]]$""", """^[[^\\]&&[^a]]$"""),
            RegexCase("[-a]", """^[[^/]&&[-a]]$""", """^[[^\\]&&[-a]]$"""),
            RegexCase("[a-]", """^[[^/]&&[a-]]$""", """^[[^\\]&&[a-]]$"""),
            RegexCase("[^a]", """^[[^/]&&[\^a]]$""", """^[[^\\]&&[\^a]]$"""),
            RegexCase("[[]", """^[[^/]&&[\[]]$""", """^[[^\\]&&[\[]]$"""),
            RegexCase("[a&&b]", """^[[^/]&&[a\&&b]]$""", """^[[^\\]&&[a\&&b]]$"""),
            RegexCase("{a,b}", "^(?:(?:a)|(?:b))$"),
            RegexCase("x{}", "^x(?:(?:))$"),
            RegexCase("x{a,}", "^x(?:(?:a)|(?:))$"),
            RegexCase("""a\{b""", """^a\{b$"""),
            RegexCase("""\*""", """^\*$"""),
            RegexCase("a+b(c)|d$", """^a\+b\(c\)\|d\$$"""),
            RegexCase("a}b,c", "^a}b,c$"),
            RegexCase("""**\\*.txt""", """^.*\\[^/]*\.txt$""", """^.*\\[^\\]*\.txt$"""),
            RegexCase("/etc/*", """^/etc/[^/]*$""", """^\\etc\\[^\\]*$"""),
            RegexCase("É*", """^É[^/]*$""", """^É[^\\]*$""")
        )

        @JvmStatic
        fun invalidCases(): List<InvalidCase> = listOf(
            InvalidCase("unclosed class", "[abc", TextPosition(1, 1), UNCLOSED_CLASS),
            InvalidCase("unclosed class after a prefix", "a[b", TextPosition(1, 2), UNCLOSED_CLASS),
            InvalidCase("open bracket at the end", "abc[", TextPosition(1, 4), UNCLOSED_CLASS),
            InvalidCase("unclosed negated class", "[!", TextPosition(1, 1), UNCLOSED_CLASS),
            InvalidCase("unclosed range", "[a-", TextPosition(1, 1), UNCLOSED_CLASS),
            InvalidCase("unclosed group", "{a,b", TextPosition(1, 1), UNCLOSED_GROUP),
            InvalidCase("unclosed group after a prefix", "x/{a", TextPosition(1, 3), UNCLOSED_GROUP),
            InvalidCase("nested group", "{a,{b}}", TextPosition(1, 4), NESTED_GROUP),
            InvalidCase("nested group at the start", "{{a}}", TextPosition(1, 2), NESTED_GROUP),
            InvalidCase("lone backslash", """\""", TextPosition(1, 1), NO_ESCAPE),
            InvalidCase("trailing backslash", """ab\""", TextPosition(1, 3), NO_ESCAPE),
            InvalidCase("slash in a class", "[/]", TextPosition(1, 2), SEPARATOR_IN_CLASS, listOf("/")),
            InvalidCase("reversed range", "[z-a]", TextPosition(1, 2), INVALID_RANGE),
            InvalidCase("dash without a range start", "[--a]", TextPosition(1, 3), INVALID_RANGE),
            InvalidCase("explicit empty class", "[]", null, REGEX),
            InvalidCase("empty negated class", "[!]", null, REGEX),
            InvalidCase("invalid glob on the second line", "a\n[b", TextPosition(2, 1), UNCLOSED_CLASS),
            InvalidCase(
                "windows backslash in a class",
                """[\]""",
                TextPosition(1, 2),
                SEPARATOR_IN_CLASS,
                listOf("""\"""),
                GlobSemantics.WINDOWS
            ),
            InvalidCase("windows slash in a class", "[a/b]", TextPosition(1, 3), SEPARATOR_IN_CLASS, listOf("/"), GlobSemantics.WINDOWS),
            InvalidCase("windows unclosed group", "{a", TextPosition(1, 1), UNCLOSED_GROUP, emptyList(), GlobSemantics.WINDOWS)
        )

        @JvmStatic
        fun inputCases(): List<InputCase> = listOf(
            InputCase("single candidate", "a.kt", "*.kt", listOf("a.kt" to true)),
            InputCase("line feed separated", "a.kt\nb.md", "*.kt", listOf("a.kt" to true, "b.md" to false)),
            InputCase("crlf with trailing newline", "a.kt\r\nb.md\r\n", "*.kt", listOf("a.kt" to true, "b.md" to false)),
            InputCase("blank lines are skipped", "\n\na.kt\n\n\nb.md\n\n", "*.kt", listOf("a.kt" to true, "b.md" to false)),
            InputCase("blank crlf lines are skipped", "\r\n\r\na.kt\r\n\r\n", "*.kt", listOf("a.kt" to true)),
            InputCase("whitespace-only line is a candidate", "  \na.kt", "*", listOf("  " to true, "a.kt" to true)),
            InputCase("surrounding spaces are kept", " a.kt\na.kt ", "*.kt", listOf(" a.kt" to true, "a.kt " to false)),
            InputCase("byte order mark is removed", "\uFEFFa.kt\nb.kt", "*.kt", listOf("a.kt" to true, "b.kt" to true)),
            InputCase("duplicates keep their order", "b.md\na.kt\nb.md", "*.kt", listOf("b.md" to false, "a.kt" to true, "b.md" to false)),
            InputCase(
                "windows candidates keep their spelling",
                "SRC/A.KT\nsrc\\b.kt\nsrc\\c\\d.kt",
                "src/*.kt",
                listOf("SRC/A.KT" to true, "src\\b.kt" to true, "src\\c\\d.kt" to false),
                GlobSemantics.WINDOWS
            ),
            InputCase("nothing matches", "a\nb", "*.kt", listOf("a" to false, "b" to false)),
            InputCase("empty input", "", "*", emptyList()),
            InputCase("only blank lines", "\n\r\n\n", "*", emptyList())
        )
    }
}
