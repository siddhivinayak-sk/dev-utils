package com.sk.devutils.util.validate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import javax.xml.validation.Schema

class XmlValidatorTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.xml-validate.name"),
        category = UtilityCategory.INSPECTION,
        summary = Messages.text("utility.xml-validate.summary"),
        inputKind = InputKind.DUAL_TEXT,
        options = listOf(
            UtilityOption.Choice(OPTION_MODE, label(OPTION_MODE), MODES, MODE_WELL_FORMED)
        ),
        syntaxStyle = SyntaxStyle.XML,
        isSecurityTool = false,
        autoRunDefault = true,
        inputCaptions = InputCaptions.forUtility(ID),
        secondaryInputOptional = true
    )

    private class Prepared(val schema: Schema?, val grammar: String?, val notes: List<String>)

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val mode = modeOf(request.options)
        val text: String
        val grammar: String?
        try {
            text = decode(request.input, request.charset)
            grammar = grammarOf(request)
        } catch (undecodable: CharacterCodingException) {
            return emptyList()
        }
        val prepared = try {
            prepare(mode, grammar)
        } catch (invalid: IllegalArgumentException) {
            return listOf(UtilityFinding(FINDING_SCHEMA, invalid.message.orEmpty(), emptyList(), null))
        }
        val analysis = analyze(text, mode, prepared, request.cancellation)
        return findingsOf(analysis)
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val mode = modeOf(request.options)
        checkCancelled(request.cancellation)
        val text = decode(request.input, request.charset)
        val prepared = prepare(mode, grammarOf(request))
        val analysis = analyze(text, mode, prepared, request.cancellation)
        val fatal = analysis.fatal
        if (fatal != null) {
            require(!fatal.inGrammar) { grammarFailure(fatal) }
            throw XmlValidatorParseFailure(fatal.message, fatal.position, null)
        }
        val warnings = prepared.notes + analysis.notes + analysis.warnings.map(::issueLine)
        val report = report(analysis, warnings)
        checkCancelled(request.cancellation)
        val details = linkedMapOf(
            DETAIL_MODE to mode.name,
            DETAIL_WELL_FORMED to analysis.wellFormed.toString(),
            DETAIL_VALID to analysis.valid.toString(),
            DETAIL_ERROR_COUNT to analysis.errors.size.toString(),
            DETAIL_WARNING_COUNT to warnings.size.toString(),
            DETAIL_NAMESPACE_COUNT to analysis.namespaces.size.toString(),
            DETAIL_ELEMENT_COUNT to analysis.elementCount.toString()
        )
        val preview = PreviewModel.GroupedLists(
            linkedMapOf(
                Messages.text("utility.xml-validate.preview.errors") to analysis.errors.map(::issueLine),
                Messages.text("utility.xml-validate.preview.namespaces") to analysis.namespaces.map(::namespaceLine),
                Messages.text("utility.xml-validate.preview.warnings") to warnings
            )
        )
        return UtilityResult(encode(report, request.charset), SyntaxStyle.NONE, details, warnings, preview)
    }

    override fun supportsStreaming(): Boolean = false

    fun analyze(
        xml: String,
        mode: XmlValidatorMode = XmlValidatorMode.WELL_FORMED,
        grammar: String? = null,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): XmlValidatorAnalysis = analyze(xml.removePrefix(BYTE_ORDER_MARK), mode, prepare(mode, grammar), cancellation)

    private fun analyze(
        text: String,
        mode: XmlValidatorMode,
        prepared: Prepared,
        cancellation: CancellationToken
    ): XmlValidatorAnalysis = XmlValidatorParsing.analyze(text, mode, prepared.grammar, prepared.schema, cancellation)

    private fun prepare(mode: XmlValidatorMode, grammar: String?): Prepared = when (mode) {
        XmlValidatorMode.WELL_FORMED -> Prepared(null, null, emptyList())
        XmlValidatorMode.DTD -> {
            val broken = grammar?.let(XmlValidatorParsing::checkGrammar)
            if (broken != null) throw IllegalArgumentException(grammarFailure(broken))
            Prepared(null, grammar, listOf(Messages.text("utility.xml-validate.note.dtdLimit")))
        }
        XmlValidatorMode.XSD -> {
            val schemaText = grammar ?: throw IllegalArgumentException(Messages.text("utility.xml-validate.invalid.schemaMissing"))
            when (val load = XmlValidatorParsing.compileSchema(schemaText)) {
                is XmlValidatorSchemaLoad.Invalid -> throw IllegalArgumentException(load.reason)
                is XmlValidatorSchemaLoad.Loaded ->
                    Prepared(load.schema, null, listOf(Messages.text("utility.xml-validate.note.xsdLimit")) + load.warnings)
            }
        }
    }

    private fun findingsOf(analysis: XmlValidatorAnalysis): List<UtilityFinding> {
        val fatal = analysis.fatal
        if (fatal != null) {
            if (fatal.inGrammar) return listOf(UtilityFinding(FINDING_SCHEMA, grammarFailure(fatal), emptyList(), null))
            return listOf(UtilityFinding(null, fatal.message, emptyList(), fatal.position))
        }
        val errors = analysis.errors
        if (errors.isEmpty()) return emptyList()
        val position = errors.firstOrNull { !it.inGrammar && it.position != null }?.position
        val reason = Messages.text(
            "utility.xml-validate.invalid.errors",
            errors.size.toString(),
            errors.joinToString("; ") { issueLine(it) }
        )
        return listOf(UtilityFinding(null, reason, emptyList(), position))
    }

    private fun report(analysis: XmlValidatorAnalysis, warnings: List<String>): String {
        val lines = mutableListOf(Messages.text("utility.xml-validate.report.mode", analysis.mode.name))
        lines += Messages.text("utility.xml-validate.report.wellFormed")
        val errors = analysis.errors
        if (errors.isEmpty()) {
            lines += Messages.text("utility.xml-validate.report.valid.${analysis.mode.name}")
        } else {
            lines += Messages.text("utility.xml-validate.report.invalid", errors.size.toString())
            errors.forEach { lines += INDENT + issueLine(it) }
        }
        val namespaces = analysis.namespaces
        if (namespaces.isEmpty()) {
            lines += Messages.text("utility.xml-validate.report.noNamespaces")
        } else {
            lines += Messages.text("utility.xml-validate.report.namespaces", namespaces.size.toString())
            namespaces.forEach { lines += INDENT + namespaceLine(it) }
        }
        if (warnings.isNotEmpty()) {
            lines += Messages.text("utility.xml-validate.report.warnings", warnings.size.toString())
            warnings.forEach { lines += INDENT + it }
        }
        return lines.joinToString(LINE_FEED)
    }

    private fun issueLine(issue: XmlValidatorIssue): String {
        val position = issue.position ?: return issue.message
        val key = if (issue.inGrammar) "utility.xml-validate.report.issueInGrammar" else "utility.xml-validate.report.issueAt"
        return Messages.text(key, position.line.toString(), position.column.toString(), issue.message)
    }

    private fun grammarFailure(issue: XmlValidatorIssue): String =
        Messages.text("utility.xml-validate.invalid.grammar", issueLine(issue))

    private fun namespaceLine(namespace: XmlValidatorNamespace): String {
        val prefix = namespace.prefix.ifEmpty { Messages.text("utility.xml-validate.report.defaultPrefix") }
        val uri = namespace.uri.ifEmpty { Messages.text("utility.xml-validate.report.undeclared") }
        val position = namespace.position
            ?: return Messages.text("utility.xml-validate.report.namespaceOn", prefix, uri, namespace.element)
        return Messages.text(
            "utility.xml-validate.report.namespaceAt",
            prefix,
            uri,
            namespace.element,
            position.line.toString(),
            position.column.toString()
        )
    }

    private fun grammarOf(request: UtilityRequest): String? =
        request.secondaryInput?.let { decode(it, request.charset) }?.ifBlank { null }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> {
        val value = options[OPTION_MODE] ?: return emptyList()
        if (value.trim().uppercase(Locale.ROOT) in MODES) return emptyList()
        return listOf(UtilityFinding(OPTION_MODE, Messages.text("option.invalid.choice"), MODES, null))
    }

    private fun modeOf(options: Map<String, String>): XmlValidatorMode =
        XmlValidatorMode.valueOf(options[OPTION_MODE]?.trim()?.uppercase(Locale.ROOT) ?: MODE_WELL_FORMED)

    private fun decode(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
            .removePrefix(BYTE_ORDER_MARK)

    private fun encode(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
            .encode(CharBuffer.wrap(text))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw XmlValidatorCancelled()
    }

    companion object {
        const val ID = "xml-validate"
        const val OPTION_MODE = "mode"
        const val FINDING_SCHEMA = "schema"
        const val MODE_WELL_FORMED = "WELL_FORMED"
        const val MODE_XSD = "XSD"
        const val MODE_DTD = "DTD"
        const val DETAIL_MODE = "mode"
        const val DETAIL_WELL_FORMED = "wellFormed"
        const val DETAIL_VALID = "valid"
        const val DETAIL_ERROR_COUNT = "errorCount"
        const val DETAIL_WARNING_COUNT = "warningCount"
        const val DETAIL_NAMESPACE_COUNT = "namespaceCount"
        const val DETAIL_ELEMENT_COUNT = "elementCount"
        val MODES: List<String> = listOf(MODE_WELL_FORMED, MODE_XSD, MODE_DTD)
        private const val LINE_FEED = "\n"
        private const val INDENT = "  "
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private fun label(optionKey: String): String = Messages.text("utility.xml-validate.option.$optionKey")
    }
}
