package com.sk.devutils.util.validate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.TextPosition
import java.io.IOException
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.Schema
import javax.xml.validation.SchemaFactory
import org.w3c.dom.ls.LSResourceResolver
import org.xml.sax.Attributes
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.Locator
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.XMLReader
import org.xml.sax.ext.EntityResolver2
import org.xml.sax.helpers.DefaultHandler

internal object XmlValidatorParsing {
    const val SUPPLIED_DTD_SYSTEM_ID = "urn:dev-utils:xml-validate:supplied-dtd"
    private const val EXTERNAL_GENERAL_ENTITIES = "http://xml.org/sax/features/external-general-entities"
    private const val EXTERNAL_PARAMETER_ENTITIES = "http://xml.org/sax/features/external-parameter-entities"
    private const val LOAD_EXTERNAL_DTD = "http://apache.org/xml/features/nonvalidating/load-external-dtd"
    private const val USE_ENTITY_RESOLVER2 = "http://xml.org/sax/features/use-entity-resolver2"
    private const val NO_EXTERNAL_ACCESS = ""
    private const val GRAMMAR_PROBE = "<!DOCTYPE probe SYSTEM \"probe.dtd\"><probe/>"

    fun compileSchema(text: String): XmlValidatorSchemaLoad {
        val issues = XmlValidatorSchemaIssues()
        val blocked = mutableListOf<String>()
        val factory = SchemaFactory.newDefaultInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, NO_EXTERNAL_ACCESS)
            setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, NO_EXTERNAL_ACCESS)
            errorHandler = issues
            resourceResolver = LSResourceResolver { _, _, _, systemId, _ ->
                if (systemId != null) blocked += systemId
                null
            }
        }
        val schema = try {
            factory.newSchema(StreamSource(StringReader(text)))
        } catch (failure: SAXException) {
            issues.record(failure)
            null
        }
        val notes = blocked.distinct().map { Messages.text("utility.xml-validate.note.schemaBlocked", it) }
        val first = issues.errors.firstOrNull()
        if (schema == null || first != null) {
            val reason = schemaReason(first)
            return XmlValidatorSchemaLoad.Invalid((listOf(reason) + notes).joinToString(" "))
        }
        return XmlValidatorSchemaLoad.Loaded(schema, notes + issues.warnings)
    }

    fun analyze(
        text: String,
        mode: XmlValidatorMode,
        grammar: String?,
        schema: Schema?,
        cancellation: CancellationToken
    ): XmlValidatorAnalysis {
        val collector = XmlValidatorCollector(cancellation)
        val resolver = XmlValidatorResolver(mode, grammar, collector)
        val reader = newReader(mode, resolver, collector)
        if (schema != null) {
            reader.contentHandler = schema.newValidatorHandler().apply {
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, NO_EXTERNAL_ACCESS)
                setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, NO_EXTERNAL_ACCESS)
                errorHandler = collector
                contentHandler = collector
            }
        } else {
            reader.contentHandler = collector
        }
        try {
            reader.parse(InputSource(StringReader(text)))
        } catch (failure: SAXException) {
            if (cancellation.cancelled) throw XmlValidatorCancelled()
            collector.recordFatal(failure)
        } catch (failure: IOException) {
            collector.recordFatal(SAXException(failure.message, failure))
        }
        if (cancellation.cancelled) throw XmlValidatorCancelled()
        if (grammar != null && !resolver.grammarUsed) collector.note(Messages.text("utility.xml-validate.note.grammarUnused"))
        return collector.analysis(mode)
    }

    fun checkGrammar(dtd: String): XmlValidatorIssue? {
        val fatal = analyze(GRAMMAR_PROBE, XmlValidatorMode.DTD, dtd, null, CancellationToken.NEVER).fatal ?: return null
        return if (fatal.inGrammar) fatal else fatal.copy(position = null, inGrammar = true)
    }

    fun positionOf(failure: SAXParseException): TextPosition? {
        if (failure.lineNumber < 1) return null
        return TextPosition(failure.lineNumber, failure.columnNumber.coerceAtLeast(1))
    }

    fun reasonOf(failure: SAXException): String =
        failure.message?.trim().orEmpty().ifEmpty { Messages.text("utility.xml-validate.reason.unknown") }

    fun isSuppliedGrammar(failure: SAXParseException): Boolean =
        failure.systemId?.endsWith(SUPPLIED_DTD_SYSTEM_ID) == true

    private fun schemaReason(first: SAXException?): String {
        val parse = first as? SAXParseException
        val position = parse?.let(::positionOf)
        val reason = first?.let(::reasonOf) ?: Messages.text("utility.xml-validate.reason.unknown")
        return if (position == null) {
            Messages.text("utility.xml-validate.invalid.schemaNoPosition", reason)
        } else {
            Messages.text(
                "utility.xml-validate.invalid.schema",
                position.line.toString(),
                position.column.toString(),
                reason
            )
        }
    }

    private fun newReader(mode: XmlValidatorMode, resolver: EntityResolver2, handler: ErrorHandler): XMLReader {
        val factory = SAXParserFactory.newDefaultInstance().apply {
            isNamespaceAware = true
            isValidating = mode == XmlValidatorMode.DTD
            isXIncludeAware = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature(EXTERNAL_GENERAL_ENTITIES, false)
            setFeature(EXTERNAL_PARAMETER_ENTITIES, false)
            setFeature(LOAD_EXTERNAL_DTD, mode == XmlValidatorMode.DTD)
        }
        val parser = try {
            factory.newSAXParser()
        } catch (failure: ParserConfigurationException) {
            throw IllegalStateException(failure.message, failure)
        }
        parser.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, NO_EXTERNAL_ACCESS)
        parser.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, NO_EXTERNAL_ACCESS)
        return parser.xmlReader.apply {
            setFeature(USE_ENTITY_RESOLVER2, true)
            entityResolver = resolver
            errorHandler = handler
        }
    }
}

private class XmlValidatorSchemaIssues : ErrorHandler {
    val errors = mutableListOf<SAXException>()
    val warnings = mutableListOf<String>()

    fun record(failure: SAXException) {
        if (errors.none { it === failure }) errors += failure
    }

    override fun warning(exception: SAXParseException) {
        val position = XmlValidatorParsing.positionOf(exception)
        val reason = XmlValidatorParsing.reasonOf(exception)
        warnings += if (position == null) {
            reason
        } else {
            Messages.text(
                "utility.xml-validate.report.issueAt",
                position.line.toString(),
                position.column.toString(),
                reason
            )
        }
    }

    override fun error(exception: SAXParseException) {
        record(exception)
    }

    override fun fatalError(exception: SAXParseException) {
        record(exception)
        throw exception
    }
}

private class XmlValidatorResolver(
    private val mode: XmlValidatorMode,
    private val grammar: String?,
    private val collector: XmlValidatorCollector
) : EntityResolver2 {
    var grammarUsed: Boolean = false
        private set

    override fun getExternalSubset(name: String?, baseURI: String?): InputSource? = null

    override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?): InputSource {
        val subset = name == null || name == DTD_ENTITY_NAME
        if (subset && mode == XmlValidatorMode.DTD && grammar != null) return suppliedGrammar()
        val target = systemId ?: publicId ?: name.orEmpty()
        val key = if (subset) "utility.xml-validate.note.dtdBlocked" else "utility.xml-validate.note.entityBlocked"
        collector.note(Messages.text(key, target))
        return InputSource(StringReader("")).apply { this.systemId = systemId }
    }

    override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
        resolveEntity(null, publicId, null, systemId)

    private fun suppliedGrammar(): InputSource {
        grammarUsed = true
        return InputSource(StringReader(grammar.orEmpty())).apply {
            systemId = XmlValidatorParsing.SUPPLIED_DTD_SYSTEM_ID
        }
    }

    private companion object {
        const val DTD_ENTITY_NAME = "[dtd]"
    }
}

private class XmlValidatorCollector(private val cancellation: CancellationToken) : DefaultHandler() {
    private val issues = mutableListOf<XmlValidatorIssue>()
    private val recorded = mutableListOf<SAXException>()
    private val namespaces = mutableListOf<XmlValidatorNamespace>()
    private val pending = mutableListOf<Triple<String, String, TextPosition?>>()
    private val notes = LinkedHashSet<String>()
    private var locator: Locator? = null
    private var elementCount = 0

    fun note(text: String) {
        notes += text
    }

    fun recordFatal(failure: SAXException) {
        if (recorded.any { it === failure }) return
        add(XmlValidatorSeverity.FATAL, failure)
    }

    fun analysis(mode: XmlValidatorMode): XmlValidatorAnalysis =
        XmlValidatorAnalysis(mode, issues.toList(), namespaces.toList(), notes.toList(), elementCount)

    override fun setDocumentLocator(locator: Locator) {
        this.locator = locator
    }

    override fun startPrefixMapping(prefix: String?, uri: String?) {
        checkCancelled()
        pending += Triple(prefix.orEmpty(), uri.orEmpty(), currentPosition())
    }

    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
        checkCancelled()
        elementCount++
        val element = qName?.ifEmpty { null } ?: localName.orEmpty()
        pending.forEach { (prefix, namespace, position) ->
            namespaces += XmlValidatorNamespace(prefix, namespace, element, position)
        }
        pending.clear()
    }

    override fun endElement(uri: String?, localName: String?, qName: String?) {
        checkCancelled()
    }

    override fun characters(ch: CharArray?, start: Int, length: Int) {
        checkCancelled()
    }

    override fun skippedEntity(name: String?) {
        notes += Messages.text("utility.xml-validate.note.entitySkipped", name.orEmpty())
    }

    override fun warning(exception: SAXParseException) {
        add(XmlValidatorSeverity.WARNING, exception)
    }

    override fun error(exception: SAXParseException) {
        add(XmlValidatorSeverity.ERROR, exception)
    }

    override fun fatalError(exception: SAXParseException) {
        add(XmlValidatorSeverity.FATAL, exception)
        throw exception
    }

    private fun add(severity: XmlValidatorSeverity, failure: SAXException) {
        recorded += failure
        val parse = failure as? SAXParseException
        val position = parse?.let(XmlValidatorParsing::positionOf)
        val inGrammar = parse != null && XmlValidatorParsing.isSuppliedGrammar(parse)
        issues += XmlValidatorIssue(severity, XmlValidatorParsing.reasonOf(failure), position, inGrammar)
    }

    private fun currentPosition(): TextPosition? {
        val current = locator ?: return null
        if (current.lineNumber < 1) return null
        return TextPosition(current.lineNumber, current.columnNumber.coerceAtLeast(1))
    }

    private fun checkCancelled() {
        if (cancellation.cancelled) throw XmlValidatorCancelled()
    }
}
