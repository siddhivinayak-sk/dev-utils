package com.sk.devutils.ui.help

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.ui.tab.OptionValidator
import com.sk.devutils.ui.tab.OptionLabels
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.vladsch.flexmark.ast.Heading
import com.vladsch.flexmark.ast.Link
import com.vladsch.flexmark.ast.OrderedList
import com.vladsch.flexmark.ext.tables.TablesExtension
import com.vladsch.flexmark.parser.Parser
import com.vladsch.flexmark.util.ast.Document
import com.vladsch.flexmark.util.data.MutableDataSet
import com.vladsch.flexmark.util.misc.Extension
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HelpCoverageTest {

    private class Parsed(val document: Document, val source: String) {
        val title: List<String> = headings(1)
        val sectionNames: List<String> = headings(2)
        val h3: Set<String> = headings(3).toSet()
        val links: List<String> = document.descendants.filterIsInstance<Link>().map { it.url.toString() }

        private fun headings(level: Int): List<String> =
            document.children.filterIsInstance<Heading>().filter { it.level == level }.map { it.text.toString() }

        fun section(name: String): String {
            val nodes = document.children.toList()
            val start = nodes.indexOfFirst { it is Heading && it.level == 2 && it.text.toString() == name }
            if (start < 0) return ""
            val end = nodes.drop(start + 1).indexOfFirst { it is Heading && it.level <= 2 }
                .let { if (it < 0) nodes.size else start + 1 + it }
            return source.substring(nodes[start].endOffset, if (end == nodes.size) source.length else nodes[end].startOffset)
        }

        fun optionEntry(label: String): String {
            val nodes = document.children.toList()
            val start = nodes.indexOfFirst { it is Heading && it.level == 3 && it.text.toString() == label }
            if (start < 0) return ""
            val end = nodes.drop(start + 1).indexOfFirst { it is Heading && it.level <= 3 }
                .let { if (it < 0) nodes.size else start + 1 + it }
            return source.substring(nodes[start].endOffset, if (end == nodes.size) source.length else nodes[end].startOffset)
        }

        fun sectionHasOrderedList(name: String): Boolean {
            val nodes = document.children.toList()
            val start = nodes.indexOfFirst { it is Heading && it.level == 2 && it.text.toString() == name }
            if (start < 0) return false
            return nodes.drop(start + 1).takeWhile { !(it is Heading && it.level <= 2) }.any { it is OrderedList }
        }
    }

    private val operations = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(operations, 1)
    private val registry: UtilityRegistry = UtilityCatalogAssembly(operations, engine).assemble()
    private val catalog = HelpCatalog(registry)
    private val listed: List<Utility> = registry.listed()
    private val parser = Parser.builder(
        MutableDataSet().set(Parser.EXTENSIONS, listOf<Extension>(TablesExtension.create()))
    ).build()

    @AfterTest
    fun closeEngine() {
        engine.close()
    }

    private fun parse(id: String): Parsed {
        val markdown = HelpCatalog.loadResource(HelpCatalog.resourcePath(id))
        assertNotNull(markdown, "$id has no help page")
        return Parsed(parser.parse(markdown), markdown)
    }

    private fun forEachListed(check: (Utility, Parsed) -> Unit) {
        val failures = mutableListOf<String>()
        listed.forEach { utility ->
            val id = utility.descriptor.id
            try {
                check(utility, parse(id))
            } catch (failure: AssertionError) {
                failures += "$id: ${failure.message}"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun everyListedUtilityHasAnAvailablePageWithoutPlaceholders() {
        assertTrue(listed.size >= 63, "listed ${listed.size}")
        forEachListed { utility, page ->
            val id = utility.descriptor.id
            assertTrue(catalog.hasPage(id), "catalog has no page")
            assertEquals(1, page.title.size, "expected exactly one level-1 heading, found ${page.title}")
            PLACEHOLDERS.forEach { placeholder ->
                assertTrue(!placeholder.containsMatchIn(page.source), "contains placeholder text ${placeholder.pattern}")
            }
        }
    }

    @Test
    fun gettingStartedPageExistsAndItsLinksResolve() {
        assertTrue(catalog.gettingStarted().available)
        val page = parse(HelpCatalog.GETTING_STARTED_ID)
        PLACEHOLDERS.forEach { placeholder ->
            assertTrue(!placeholder.containsMatchIn(page.source), "contains placeholder text ${placeholder.pattern}")
        }
        val problems = page.links.mapNotNull { problemWith(it, null) }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun hiddenUtilitiesHaveNoPageAndResolveToAListedReplacement() {
        val listedIds = listed.map { it.descriptor.id }.toSet()
        registry.all().filter { !it.descriptor.listed }.forEach { utility ->
            val id = utility.descriptor.id
            assertEquals(null, HelpCatalog.loadResource(HelpCatalog.resourcePath(id)), "$id is hidden but has a page")
            assertTrue(catalog.pageIdFor(id) in listedIds, "$id does not resolve to a listed page")
        }
    }

    @Test
    fun everyPageHasTheTemplateHeadingsInOrder() = forEachListed { _, page ->
        assertEquals(SECTIONS, page.sectionNames, "level-2 headings")
        assertTrue(page.sectionHasOrderedList("How to use it"), "How to use it has no numbered steps")
        val output = page.section("Output")
        OUTPUT_TABS.forEach { tab -> assertTrue(output.contains(tab), "Output section does not mention the $tab tab") }
        assertTrue(page.section("Using the output").isNotBlank(), "Using the output is empty")
    }

    @Test
    fun optionsSectionNamesEveryOptionLabel() = forEachListed { utility, page ->
        val options = page.section("Options")
        assertTrue(options.isNotBlank(), "Options section is empty")
        val missing = utility.descriptor.options.map { it.label }.distinct().filter { !options.contains(it) }
        assertTrue(missing.isEmpty(), "Options section does not name $missing")
    }

    @Test
    fun everyOptionLabelHasItsOwnHeadingSoOptionLinksCanScroll() = forEachListed { utility, page ->
        val missing = utility.descriptor.options.map { it.label }.distinct().filter { it !in page.h3 }
        assertTrue(missing.isEmpty(), "no level-3 heading for $missing")
    }

    @Test
    fun optionEntriesNameTheValueLabelsTheFormShows() {
        val failures = mutableListOf<String>()
        listed.filter { !it.descriptor.id.startsWith("crypto.") }.forEach { utility ->
            val id = utility.descriptor.id
            val page = parse(id)
            utility.descriptor.options.forEach { option ->
                val values = when (option) {
                    is UtilityOption.Choice -> option.values
                    is UtilityOption.MultiChoice -> option.values
                    else -> emptyList()
                }
                if (values.isEmpty() || values.size > MAX_ENUMERATED_VALUES) return@forEach
                val entry = page.optionEntry(option.label).replace("`", "")
                val missing = values.map { OptionLabels.choice(id, option, it) }.filter { !entry.contains(it) }
                if (missing.isNotEmpty()) failures += "$id/${option.label}: entry does not name $missing"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun everyPageLinksOnlyToExistingTargets() = forEachListed { utility, page ->
        val problems = page.links.mapNotNull { problemWith(it, utility.descriptor.id) }
        assertTrue(problems.isEmpty(), problems.joinToString("; "))
    }

    @Test
    fun everyPageHasAnExampleLinkAndEveryLinkedExampleRunsThroughTheExecutor() {
        val failures = mutableListOf<String>()
        UtilityExecutor(workerCount = 2).use { executor ->
            forEachListed { utility, page ->
                val id = utility.descriptor.id
                val linked = page.links.mapNotNull { HelpLink.parse(it) as? HelpLink.Example }
                assertTrue(linked.isNotEmpty(), "no devutils:example link")
                assertTrue(page.section("Examples").contains("Try this example"), "Examples has no Try this example link")
                linked.forEach { link ->
                    assertTrue(link.utilityId == null || link.utilityId == id, "example link names ${link.utilityId}")
                    val example = utility.descriptor.examples.firstOrNull { it.id == link.exampleId }
                    assertNotNull(example, "example ${link.exampleId} does not exist")
                    if (id in EXTERNAL_INPUT_UTILITIES || utility.readiness() is UtilityReadiness.Unavailable) return@forEach
                    val options = OptionValidator.requestValues(utility.descriptor.options, example.options)
                    val request = UtilityRequest(
                        input = example.binaryInput?.bytes ?: example.input.toByteArray(Charsets.UTF_8),
                        secondaryInput = example.secondary?.toByteArray(Charsets.UTF_8),
                        options = options,
                        charset = Charsets.UTF_8,
                        cancellation = CancellationToken.NEVER,
                        progress = ProgressSink.IGNORED
                    )
                    val outcome = executor.run(utility, request)
                    if (outcome !is UtilityOutcome.Succeeded) {
                        failures += "$id/${example.id}: $outcome"
                    } else if (outcome.result.verdict?.valid == false) {
                        failures += "$id/${example.id}: verdict ${outcome.result.verdict.reason}"
                    }
                }
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun problemWith(target: String, pageUtilityId: String?): String? {
        val listedIds = listed.map { it.descriptor.id }.toSet()
        return when (val link = HelpLink.parse(target)) {
            is HelpLink.Open -> "open link to unknown utility ${link.utilityId}".takeIf { link.utilityId !in listedIds }
            is HelpLink.Page ->
                "page link to unknown page ${link.pageId}".takeIf {
                    link.pageId !in listedIds && link.pageId != HelpCatalog.GETTING_STARTED_ID
                }
            is HelpLink.Example ->
                "example link to unknown utility ${link.utilityId}".takeIf {
                    link.utilityId != null && link.utilityId !in listedIds
                }
            is HelpLink.Option -> {
                val owner = link.utilityId ?: pageUtilityId
                val descriptor = owner?.let { registry.find(it)?.descriptor }
                "option link to unknown option ${link.optionKey}".takeIf {
                    descriptor == null || descriptor.options.none { it.key == link.optionKey }
                }
            }
            is HelpLink.Anchor, is HelpLink.External -> null
            HelpLink.Blocked -> "blocked link $target"
        }
    }

    private companion object {
        val SECTIONS = listOf(
            "What it does",
            "When to use it",
            "How to use it",
            "Inputs",
            "Options",
            "Output",
            "Using the output",
            "Examples",
            "Limits and errors",
            "Related utilities"
        )
        const val MAX_ENUMERATED_VALUES = 12
        val EXTERNAL_INPUT_UTILITIES = setOf("http-client", "duplicate-files")
        val OUTPUT_TABS = listOf("Output", "Preview", "Details", "History")
        val PLACEHOLDERS = listOf(
            Regex("No help page is available"),
            Regex("\\bTODO\\b"),
            Regex("\\bTBD\\b"),
            Regex("\\bFIXME\\b")
        )
    }
}
