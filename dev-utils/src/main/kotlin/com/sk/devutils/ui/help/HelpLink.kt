package com.sk.devutils.ui.help

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

sealed interface HelpLink {
    data class Example(val utilityId: String?, val exampleId: String) : HelpLink
    data class Open(val utilityId: String) : HelpLink
    data class Option(val utilityId: String?, val optionKey: String) : HelpLink
    data class Page(val pageId: String, val anchor: String?) : HelpLink
    data class Anchor(val anchor: String) : HelpLink
    data class External(val uri: URI) : HelpLink
    data object Blocked : HelpLink

    companion object {
        const val SCHEME = "devutils:"
        const val EXAMPLE = "example"
        const val OPEN = "open"
        const val OPTION = "option"
        private const val UTILITY_PREFIX = "utility:"
        private const val MARKDOWN_SUFFIX = ".md"

        fun example(exampleId: String): String = "$SCHEME$EXAMPLE/$exampleId"

        fun open(utilityId: String): String = "$SCHEME$OPEN/$utilityId"

        fun option(optionKey: String): String = "$SCHEME$OPTION/$optionKey"

        fun parse(target: String): HelpLink {
            val text = target.trim()
            val lower = text.lowercase(Locale.ROOT)
            return when {
                text.isEmpty() -> Blocked
                lower.startsWith(SCHEME) -> parseDevUtils(text.substring(SCHEME.length))
                lower.startsWith(UTILITY_PREFIX) -> pageOf(text.substring(UTILITY_PREFIX.length))
                text.startsWith("#") -> text.substring(1).takeIf { it.isNotEmpty() }?.let(::Anchor) ?: Blocked
                lower.startsWith("http://") || lower.startsWith("https://") -> external(text)
                lower.contains(":") -> Blocked
                else -> relative(text)
            }
        }

        private fun parseDevUtils(rest: String): HelpLink {
            val parts = rest.trimStart('/').split('/').filter { it.isNotEmpty() }
            val kind = parts.firstOrNull()?.lowercase(Locale.ROOT)
            val args = parts.drop(1)
            return when {
                kind == EXAMPLE && args.size == 1 -> Example(null, args[0])
                kind == EXAMPLE && args.size == 2 -> Example(args[0], args[1])
                kind == OPEN && args.size == 1 -> Open(args[0])
                kind == OPTION && args.size == 1 -> Option(null, args[0])
                kind == OPTION && args.size == 2 -> Option(args[0], args[1])
                else -> Blocked
            }
        }

        private fun pageOf(rest: String): HelpLink {
            val id = rest.substringBefore('#').trim('/')
            if (id.isEmpty()) return Blocked
            val anchor = rest.substringAfter('#', "").takeIf { it.isNotEmpty() }
            return Page(id, anchor)
        }

        private fun relative(text: String): HelpLink {
            val path = text.substringBefore('#')
            val anchor = text.substringAfter('#', "").takeIf { it.isNotEmpty() }
            if (!path.endsWith(MARKDOWN_SUFFIX)) return Blocked
            val id = path.substringAfterLast('/').removeSuffix(MARKDOWN_SUFFIX)
            return if (id.isEmpty()) Blocked else Page(id, anchor)
        }

        private fun external(text: String): HelpLink =
            try {
                val uri = URI(text)
                if (uri.host.isNullOrEmpty()) Blocked else External(uri)
            } catch (failure: URISyntaxException) {
                Blocked
            }
    }
}
