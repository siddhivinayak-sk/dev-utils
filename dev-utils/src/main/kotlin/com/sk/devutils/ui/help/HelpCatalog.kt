package com.sk.devutils.ui.help

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.UtilityRegistry
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class HelpCatalog(
    private val registry: UtilityRegistry,
    private val loader: (String) -> String? = { path -> loadResource(path) }
) {
    private val pages = ConcurrentHashMap<String, HelpPage>()
    private val warned = ConcurrentHashMap.newKeySet<String>()

    fun pageIdFor(id: String): String {
        if (id == GETTING_STARTED_ID) return id
        val utility = registry.find(id)
        if (utility != null && utility.descriptor.listed) return id
        return registry.replacementFor(id) ?: id
    }

    fun page(id: String): HelpPage {
        val pageId = pageIdFor(id)
        return pages.computeIfAbsent(pageId) { load(it) }
    }

    fun gettingStarted(): HelpPage = page(GETTING_STARTED_ID)

    fun listedIds(): List<String> = registry.listed().map { it.descriptor.id }

    fun hasPage(id: String): Boolean = page(id).available

    fun optionLabel(utilityId: String, optionKey: String): String? =
        registry.find(pageIdFor(utilityId))?.descriptor?.options?.firstOrNull { it.key == optionKey }?.label

    fun optionAnchor(utilityId: String, optionKey: String): String =
        HelpAnchors.slug(optionLabel(utilityId, optionKey) ?: optionKey)

    fun search(query: String, limit: Int = DEFAULT_LIMIT): List<HelpHit> {
        val tokens = query.lowercase(Locale.ROOT).split(WHITESPACE).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val hits = ArrayList<HelpHit>()
        (listOf(GETTING_STARTED_ID) + listedIds()).forEach { id ->
            val page = page(id)
            if (page.available) hits += hitsIn(page, tokens)
        }
        return hits.sortedByDescending { it.score }.take(limit)
    }

    private fun hitsIn(page: HelpPage, tokens: List<String>): List<HelpHit> {
        val result = ArrayList<HelpHit>()
        val titleMatches = containsAll(page.title, tokens)
        page.sections.forEach { section ->
            val body = section.paragraphs.firstOrNull { containsAll(it, tokens) }
            val headingMatch = containsAll(section.heading, tokens)
            val anchor = if (section.level == 1) null else section.anchor
            val snippetSource = body ?: section.paragraphs.firstOrNull().orEmpty()
            when {
                section.level == 1 && (titleMatches || headingMatch) ->
                    result += HelpHit(page.id, page.title, section.heading, null, snippet(snippetSource, tokens), TITLE_SCORE)
                headingMatch ->
                    result += HelpHit(page.id, page.title, section.heading, anchor, snippet(snippetSource, tokens), HEADING_SCORE)
                body != null ->
                    result += HelpHit(page.id, page.title, section.heading, anchor, snippet(body, tokens), BODY_SCORE)
            }
        }
        if (result.isEmpty() && titleMatches) {
            result += HelpHit(page.id, page.title, page.title, null, "", TITLE_SCORE)
        }
        return result
    }

    private fun containsAll(text: String, tokens: List<String>): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return tokens.all { lower.contains(it) }
    }

    private fun snippet(text: String, tokens: List<String>): String {
        val plain = text.replace(MARKUP, "").trim()
        if (plain.length <= SNIPPET_LENGTH) return plain
        val index = tokens.map { plain.lowercase(Locale.ROOT).indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
        val start = (index - SNIPPET_LENGTH / 4).coerceAtLeast(0)
        val end = (start + SNIPPET_LENGTH).coerceAtMost(plain.length)
        return plain.substring(start, end).trim()
    }

    private fun load(pageId: String): HelpPage {
        val fallbackTitle = titleOf(pageId)
        val markdown = try {
            loader(resourcePath(pageId))
        } catch (failure: IOException) {
            null
        }
        if (markdown != null) return HelpPageParser.parse(pageId, fallbackTitle, markdown, true)
        if (warned.add(pageId)) AppLogger.warn("component=help stage=load-page page=$pageId outcome=missing")
        val placeholder = "# $fallbackTitle\n\n" + Messages.text("help.page.missing", fallbackTitle) + "\n"
        return HelpPageParser.parse(pageId, fallbackTitle, placeholder, false)
    }

    private fun titleOf(pageId: String): String =
        if (pageId == GETTING_STARTED_ID) Messages.text("help.gettingStarted.title")
        else registry.find(pageId)?.descriptor?.displayName ?: pageId

    companion object {
        const val GETTING_STARTED_ID = "getting-started"
        const val MCP_TOOL_SELECTOR_ID = "mcp-tool-selector"
        const val DEFAULT_LIMIT = 50
        private const val TITLE_SCORE = 100
        private const val HEADING_SCORE = 50
        private const val BODY_SCORE = 10
        private const val SNIPPET_LENGTH = 120
        private const val DOCS_ROOT = "docs/"
        private val WHITESPACE = Regex("\\s+")
        private val MARKUP = Regex("[`*_\\[\\]]|\\(devutils:[^)]*\\)")

        fun resourcePath(pageId: String): String =
            if (pageId == GETTING_STARTED_ID) "${DOCS_ROOT}getting-started.md" else "${DOCS_ROOT}utilities/$pageId.md"

        fun loadResource(path: String): String? =
            HelpCatalog::class.java.classLoader.getResourceAsStream(path)?.use { String(it.readBytes(), Charsets.UTF_8) }
    }
}
