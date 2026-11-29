package com.sk.cryptoutils.doc

class DocumentationLoader(
    private val entries: List<DocumentationEntry> = DocumentationCatalog.entries,
    private val resourceReader: (String) -> String? = ::readBundledResource
) {

    private val sectionsById: Map<String, DocumentationSection> by lazy { loadAll() }

    fun sections(): List<DocumentationSection> = entries.mapNotNull { sectionsById[it.id] }

    fun overview(): DocumentationSection? = sectionsById[DocumentationCatalog.OVERVIEW_ID]

    fun sectionById(id: String): DocumentationSection? = sectionsById[id]

    fun sectionForToolWindow(toolWindowId: String): DocumentationSection? =
        DocumentationCatalog.byToolWindow(toolWindowId)?.let { sectionsById[it.id] }

    fun search(query: String): List<DocumentationSection> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) {
            return sections()
        }
        return sections().filter { section ->
            section.title.lowercase().contains(needle) ||
                section.body.lowercase().contains(needle)
        }
    }

    private fun loadAll(): Map<String, DocumentationSection> {
        val loaded = LinkedHashMap<String, DocumentationSection>()
        for (entry in entries) {
            val path = "$RESOURCE_PREFIX${entry.id}$RESOURCE_SUFFIX"
            val body = resourceReader(path)
                ?: throw IllegalStateException("Missing documentation resource $path")
            loaded[entry.id] = DocumentationSection(
                entry.id,
                entry.title,
                entry.toolWindowId,
                entry.summary,
                body
            )
        }
        return loaded
    }

    companion object {
        private const val RESOURCE_PREFIX = "/docs/"
        private const val RESOURCE_SUFFIX = ".md"

        private fun readBundledResource(path: String): String? =
            DocumentationLoader::class.java.getResourceAsStream(path)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
