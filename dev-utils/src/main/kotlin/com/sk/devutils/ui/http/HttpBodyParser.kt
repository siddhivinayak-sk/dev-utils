package com.sk.devutils.ui.http

import com.fasterxml.jackson.core.JsonProcessingException
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.http.HttpModelJson
import com.sk.devutils.util.validate.XmlValidatorTool
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument
import org.fife.ui.rsyntaxtextarea.parser.AbstractParser
import org.fife.ui.rsyntaxtextarea.parser.DefaultParseResult
import org.fife.ui.rsyntaxtextarea.parser.DefaultParserNotice
import org.fife.ui.rsyntaxtextarea.parser.ParseResult
import org.fife.ui.rsyntaxtextarea.parser.ParserNotice

internal data class BodyDiagnostic(val line: Int, val column: Int, val message: String)

internal class HttpBodyParser : AbstractParser() {
    var contentType: String = "text/plain"
    private val xml = XmlValidatorTool()

    fun diagnostic(text: String): BodyDiagnostic? {
        val mime = contentType.substringBefore(';').trim().lowercase()
        if (mime == "application/json" || mime.endsWith("+json")) {
            try {
                HttpModelJson.mapper.factory.createParser(text).use {
                    if (HttpModelJson.mapper.readTree<com.fasterxml.jackson.databind.JsonNode>(it) == null) {
                        return BodyDiagnostic(1, 1, Messages.text("http.body.emptyJson"))
                    }
                    if (it.nextToken() != null) {
                        return BodyDiagnostic(it.currentTokenLocation().lineNr, it.currentTokenLocation().columnNr, Messages.text("http.body.trailingJson"))
                    }
                }
            } catch (failure: JsonProcessingException) {
                return BodyDiagnostic(failure.location?.lineNr ?: 1, failure.location?.columnNr ?: 1, failure.originalMessage)
            }
        } else if (mime == "application/xml" || mime == "text/xml" || mime.endsWith("+xml")) {
            val issue = xml.analyze(text).errors.firstOrNull() ?: return null
            return BodyDiagnostic(issue.position?.line ?: 1, issue.position?.column ?: 1, issue.message)
        }
        return null
    }

    override fun parse(document: RSyntaxDocument, style: String): ParseResult {
        val result = DefaultParseResult(this)
        result.setParsedLines(0, document.defaultRootElement.elementCount - 1)
        val issue = diagnostic(document.getText(0, document.length)) ?: return result
        val line = (issue.line - 1).coerceIn(0, document.defaultRootElement.elementCount - 1)
        val element = document.defaultRootElement.getElement(line)
        val offset = (element.startOffset + issue.column - 1).coerceIn(element.startOffset, document.length)
        val notice = DefaultParserNotice(this, Messages.text("http.body.invalid", issue.line, issue.column, issue.message), line,
            offset, if (offset < document.length) 1 else 0)
        notice.level = ParserNotice.Level.WARNING
        result.addNotice(notice)
        return result
    }
}
