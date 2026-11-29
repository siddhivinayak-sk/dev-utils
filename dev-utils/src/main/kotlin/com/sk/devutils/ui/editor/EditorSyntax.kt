package com.sk.devutils.ui.editor

import com.sk.devutils.util.spi.SyntaxStyle
import org.fife.ui.rsyntaxtextarea.AbstractTokenMakerFactory
import org.fife.ui.rsyntaxtextarea.SyntaxConstants
import org.fife.ui.rsyntaxtextarea.TokenMakerFactory

object EditorSyntax {
    const val REGEX_STYLE: String = "text/x-dev-utils-regex"

    private val registered: Boolean by lazy {
        val factory = TokenMakerFactory.getDefaultInstance() as? AbstractTokenMakerFactory
        factory?.putMapping(REGEX_STYLE, RegexTokenMaker::class.java.name, RegexTokenMaker::class.java.classLoader)
        factory != null
    }

    fun editingStyle(style: SyntaxStyle): String = when (style) {
        SyntaxStyle.NONE, SyntaxStyle.PLAIN_HEX, SyntaxStyle.BASE64 -> SyntaxConstants.SYNTAX_STYLE_NONE
        SyntaxStyle.JSON -> SyntaxConstants.SYNTAX_STYLE_JSON
        SyntaxStyle.YAML -> SyntaxConstants.SYNTAX_STYLE_YAML
        SyntaxStyle.XML -> SyntaxConstants.SYNTAX_STYLE_XML
        SyntaxStyle.SQL -> SyntaxConstants.SYNTAX_STYLE_SQL
        SyntaxStyle.MARKDOWN -> SyntaxConstants.SYNTAX_STYLE_MARKDOWN
        SyntaxStyle.HTML -> SyntaxConstants.SYNTAX_STYLE_HTML
        SyntaxStyle.PROPERTIES -> SyntaxConstants.SYNTAX_STYLE_PROPERTIES_FILE
        SyntaxStyle.REGEX -> if (registered) REGEX_STYLE else SyntaxConstants.SYNTAX_STYLE_NONE
    }

    fun foldingSupported(style: SyntaxStyle): Boolean = when (style) {
        SyntaxStyle.JSON, SyntaxStyle.XML, SyntaxStyle.HTML -> true
        else -> false
    }
}
