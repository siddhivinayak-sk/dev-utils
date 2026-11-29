package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.io.File
import java.nio.file.FileSystem
import java.nio.file.FileSystems
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.regex.PatternSyntaxException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class GlobToolTest {
    private val tool = GlobTool()

    @TempDir
    lateinit var tempDir: Path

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

    private fun matchedOf(text: String, glob: String, semantics: GlobSemantics): List<String> {
        val preview = tool.run(request(text, glob, semantics)).preview as PreviewModel.GroupedLists
        return preview.groups.values.first()
    }

    @Test
    fun descriptorDeclaresTheGlobUtility() {
        val descriptor = tool.descriptor
        assertEquals("glob", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.TEXT, descriptor.inputKind)
        assertEquals(listOf("glob", "semantics"), descriptor.options.map { it.key })
        assertTrue(descriptor.displayName.isNotBlank())
        assertEquals(false, tool.supportsStreaming())
    }

    @Test
    fun unixRunMarksEachCandidateAndShowsTheRegex() {
        val result = tool.run(request("src/a.kt\r\nsrc/b/c.kt\n\nREADME.md\n", "src/*.kt"))
        val output = String(result.output, Charsets.UTF_8).lines()
        assertEquals(3, output.size)
        assertTrue(output[0].startsWith("[match]") && output[0].endsWith(" src/a.kt"))
        assertTrue(output[1].startsWith("[no match]") && output[1].endsWith(" src/b/c.kt"))
        assertEquals("^src/[^/]*\\.kt$", result.details[GlobTool.DETAIL_REGEX])
        assertEquals("3", result.details[GlobTool.DETAIL_CANDIDATES])
        assertEquals("1", result.details[GlobTool.DETAIL_MATCHED])
        assertEquals("2", result.details[GlobTool.DETAIL_UNMATCHED])
        assertEquals("true", result.details[GlobTool.DETAIL_CASE_SENSITIVE])
        val groups = (result.preview as PreviewModel.GroupedLists).groups.values.toList()
        assertEquals(listOf(listOf("src/a.kt"), listOf("src/b/c.kt", "README.md")), groups)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun tokensFollowUnixSemantics() {
        val paths = "a.txt\nsrc/a.txt\nsrc/b/c.txt\nsrc/ab.kt\nsrc/d.kt\ntest/x/y.kts\nA.TXT\na{b"
        assertEquals(listOf("a.txt"), matchedOf(paths, "*.txt", GlobSemantics.UNIX))
        assertEquals(listOf("src/a.txt", "src/b/c.txt"), matchedOf(paths, "**/*.txt", GlobSemantics.UNIX))
        assertEquals(listOf("src/d.kt"), matchedOf(paths, "src/?.kt", GlobSemantics.UNIX))
        assertEquals(listOf("src/ab.kt"), matchedOf(paths, "src/[a-c]*.kt", GlobSemantics.UNIX))
        assertEquals(listOf("src/d.kt"), matchedOf(paths, "src/[!a]*", GlobSemantics.UNIX))
        assertEquals(listOf("src/ab.kt", "src/d.kt", "test/x/y.kts"), matchedOf(paths, "**.{kt,kts}", GlobSemantics.UNIX))
        assertEquals(listOf("a{b"), matchedOf(paths, "a\\{b", GlobSemantics.UNIX))
    }

    @Test
    fun windowsSemanticsAcceptBothSeparatorsAndIgnoreCase() {
        val result = tool.run(request("SRC\\A.KT\nsrc/b.kt\nsrc\\x\\c.kt", "src/*.kt", GlobSemantics.WINDOWS))
        assertEquals("^src\\\\[^\\\\]*\\.kt$", result.details[GlobTool.DETAIL_REGEX])
        assertEquals("false", result.details[GlobTool.DETAIL_CASE_SENSITIVE])
        assertEquals("2", result.details[GlobTool.DETAIL_MATCHED])
        assertEquals(listOf("SRC\\A.KT", "src/b.kt"), (result.preview as PreviewModel.GroupedLists).groups.values.first())
    }

    @Test
    fun translatorAgreesWithTheJdkPathMatchers() {
        val globs = listOf(
            "*.txt", "**/*.txt", "src/?.kt", "src/[a-c]*.kt", "src/[!a]*", "{src,test}/**",
            "**.{kt,kts}", "SRC/*.KT", "a\\{b", "[-a]*", "src/[a-]*", "*,*", "a}b"
        )
        val candidates = listOf(
            "a.txt", "src/a.txt", "src/b/c.txt", "src/ab.kt", "src/d.kt", "src/-x", "test/x/y.kts",
            "build.gradle.kts", "SRC/A.KT", "a{b", "a}b", "x,y", "-q", "src"
        )
        val hostSemantics = if (File.separatorChar == '\\') GlobSemantics.WINDOWS else GlobSemantics.UNIX
        assertAgrees(FileSystems.getDefault(), hostSemantics, globs, candidates)
        FileSystems.newFileSystem(tempDir.resolve("glob.zip"), mapOf("create" to "true")).use { zip ->
            assertAgrees(zip, GlobSemantics.UNIX, globs, candidates)
        }
    }

    private fun assertAgrees(fileSystem: FileSystem, semantics: GlobSemantics, globs: List<String>, candidates: List<String>) {
        for (glob in globs) {
            val jdk = fileSystem.getPathMatcher("glob:$glob")
            val pattern = GlobTranslator.compile(glob, semantics)
            for (candidate in candidates) {
                val expected = jdk.matches(fileSystem.getPath(candidate))
                assertEquals(expected, GlobTranslator.matches(pattern, candidate, semantics), "$semantics $glob $candidate")
            }
        }
    }

    @Test
    fun invalidGlobsAreReportedWithTheirPosition() {
        val cases = mapOf(
            "src/[abc" to 5,
            "{a,{b}}" to 4,
            "x{a,b" to 2,
            "a\\" to 2,
            "[a/b]" to 3,
            "[z-a]" to 2,
            "[a-b-c]" to 5
        )
        for ((glob, column) in cases) {
            val findings = tool.validate(request("a", glob))
            assertEquals(1, findings.size, glob)
            assertEquals(GlobTool.OPTION_GLOB, findings[0].optionKey)
            assertEquals(TextPosition(1, column), findings[0].position, glob)
            assertTrue(findings[0].reason.isNotBlank())
            assertFailsWith<PatternSyntaxException>(glob) { FileSystems.getDefault().getPathMatcher("glob:$glob") }
            val failure = assertFailsWith<PatternSyntaxException>(glob) { tool.run(request("a", glob)) }
            val notice = RemediationCatalog.noticeFor(GlobTool.ID, failure, null)
            assertEquals(TextPosition(1, column), notice.position, glob)
            assertTrue(notice.remediation.contains("glob pattern"))
        }
        val windows = tool.validate(request("a", "[a\\b]", GlobSemantics.WINDOWS))
        assertEquals(TextPosition(1, 3), windows.single().position)
    }

    @Test
    fun invalidOptionsAndEmptyInputAreHandled() {
        assertEquals(GlobTool.OPTION_GLOB, tool.validate(request("a", "")).single().optionKey)
        val badChoice = tool.validate(
            UtilityRequest(
                "a".toByteArray(),
                null,
                mapOf(GlobTool.OPTION_SEMANTICS to "MAC"),
                Charsets.UTF_8,
                CancellationToken.NEVER,
                ProgressSink.IGNORED
            )
        )
        assertEquals(GlobTool.SEMANTICS, badChoice.single().allowedValues)
        assertFailsWith<IllegalArgumentException> { tool.run(request("a", "")) }
        val empty = tool.run(request("", "*"))
        assertEquals("0", empty.details[GlobTool.DETAIL_CANDIDATES])
        assertEquals(1, empty.warnings.size)
        assertTrue(tool.validate(request("a", "**/*.kt")).isEmpty())
    }

    @Test
    fun runStopsWhenCancelled() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request("a\nb", "*", cancellation = cancelled)) }
    }
}
