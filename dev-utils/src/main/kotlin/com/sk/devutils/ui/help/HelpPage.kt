package com.sk.devutils.ui.help

import java.util.Locale

data class HelpSection(val heading: String, val level: Int, val anchor: String, val paragraphs: List<String>)

data class HelpPage(
    val id: String,
    val title: String,
    val markdown: String,
    val sections: List<HelpSection>,
    val available: Boolean
) {
    fun headings(level: Int): List<String> = sections.filter { it.level == level }.map { it.heading }
}

data class HelpHit(
    val pageId: String,
    val pageTitle: String,
    val section: String,
    val anchor: String?,
    val snippet: String,
    val score: Int
)

object HelpAnchors {
    private const val FALLBACK = "section"
    private val NON_WORD = Regex("[^\\p{L}\\p{Nd}]+")

    fun slug(text: String): String {
        val slug = NON_WORD.replace(text.lowercase(Locale.ROOT), "-").trim('-')
        return slug.ifEmpty { FALLBACK }
    }
}

object HelpPageParser {
    private val HEADING = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private const val FENCE = "```"
    private const val TILDE_FENCE = "~~~"

    fun parse(id: String, fallbackTitle: String, markdown: String, available: Boolean): HelpPage {
        val sections = ArrayList<HelpSection>()
        var heading: String? = null
        var level = 0
        var paragraphs = ArrayList<String>()
        val current = StringBuilder()
        var fenced = false

        fun flushParagraph() {
            val text = current.toString().trim()
            if (text.isNotEmpty()) paragraphs.add(text)
            current.setLength(0)
        }

        fun flushSection() {
            flushParagraph()
            val name = heading
            if (name != null) sections.add(HelpSection(name, level, HelpAnchors.slug(name), paragraphs))
            paragraphs = ArrayList()
        }

        markdown.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith(FENCE) || trimmed.startsWith(TILDE_FENCE)) {
                fenced = !fenced
                return@forEach
            }
            val match = if (fenced) null else HEADING.matchEntire(line.trimEnd())
            when {
                match != null -> {
                    flushSection()
                    heading = match.groupValues[2]
                    level = match.groupValues[1].length
                }
                trimmed.isEmpty() && !fenced -> flushParagraph()
                else -> {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(trimmed)
                }
            }
        }
        flushSection()
        val title = sections.firstOrNull { it.level == 1 }?.heading ?: fallbackTitle
        return HelpPage(id, title, markdown, sections, available)
    }
}
