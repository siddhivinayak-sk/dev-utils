package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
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

class XmlFormatterTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.xml-format.name"),
        category = UtilityCategory.FORMATTING,
        summary = Messages.text("utility.xml-format.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(
                OPTION_MODE,
                Messages.text("utility.xml-format.option.mode"),
                XmlFormatterMode.entries.map { it.name } + listOf(MODE_XPATH, MODE_PATHS, MODE_XSD),
                XmlFormatterMode.FORMAT.name
            ),
            UtilityOption.Choice(
                OPTION_INDENT_STYLE,
                Messages.text("utility.xml-format.option.indentStyle"),
                XmlFormatterIndent.entries.map { it.name },
                XmlFormatterIndent.SPACES.name,
                FORMATTING
            ),
            UtilityOption.IntRange(
                OPTION_INDENT_WIDTH,
                Messages.text("utility.xml-format.option.indentWidth"),
                MIN_INDENT_WIDTH,
                MAX_INDENT_WIDTH,
                DEFAULT_INDENT_WIDTH,
                OptionCondition.All(FORMATTING, OptionCondition.Equals(OPTION_INDENT_STYLE, XmlFormatterIndent.SPACES.name))
            ),
            UtilityOption.Toggle(
                OPTION_ATTRIBUTE_PER_LINE,
                Messages.text("utility.xml-format.option.attributePerLine"),
                false,
                FORMATTING
            ),
            UtilityOption.IntRange(
                OPTION_ATTRIBUTE_THRESHOLD,
                Messages.text("utility.xml-format.option.attributeThreshold"),
                MIN_ATTRIBUTE_THRESHOLD,
                MAX_ATTRIBUTE_THRESHOLD,
                DEFAULT_ATTRIBUTE_THRESHOLD,
                OptionCondition.All(FORMATTING, OptionCondition.IsTrue(OPTION_ATTRIBUTE_PER_LINE))
            ),
            UtilityOption.TextField(
                OPTION_XPATH, Messages.text("utility.xml-format.option.xpath"), "//*", false,
                visibleWhen = OptionCondition.Equals(OPTION_MODE, MODE_XPATH)
            ),
            UtilityOption.TextField(
                OPTION_NAMESPACES, Messages.text("utility.xml-format.option.namespaces"), "", false, rows = 3,
                visibleWhen = OptionCondition.Equals(OPTION_MODE, MODE_XPATH)
            ),
            UtilityOption.Choice(
                OPTION_XPATH_RESULT, Messages.text("utility.xml-format.option.xpathResult"),
                listOf("NODES", "STRING", "NUMBER", "BOOLEAN"), "NODES",
                OptionCondition.Equals(OPTION_MODE, MODE_XPATH)
            )
        ),
        syntaxStyle = SyntaxStyle.XML,
        isSecurityTool = false,
        autoRunDefault = true,
        autoRunWhen = OptionCondition.Equals(OPTION_MODE, XmlFormatterMode.FORMAT.name, XmlFormatterMode.MINIFY.name)
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val text = try {
            decode(request.input, request.charset)
        } catch (malformed: CharacterCodingException) {
            return emptyList()
        }
        val mode = choiceValue(request.options, OPTION_MODE, XmlFormatterMode.FORMAT.name)
        if (mode == MODE_XPATH || mode == MODE_PATHS || mode == MODE_XSD) return XmlXPathTool.validate(text, mode, request)
        return try {
            XmlFormatterParsing.parse(text, request.cancellation)
            emptyList()
        } catch (failure: XmlFormatterParseFailure) {
            listOf(UtilityFinding(null, failure.reason, emptyList(), failure.position))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val text = decode(request.input, request.charset)
        val mode = choiceValue(request.options, OPTION_MODE, XmlFormatterMode.FORMAT.name)
        if (mode == MODE_XPATH || mode == MODE_PATHS || mode == MODE_XSD) return XmlXPathTool.run(text, mode, request)
        val settings = settingsOf(request.options)
        val document = XmlFormatterParsing.parse(text, request.cancellation)
        val output = XmlFormatterWriter(settings, request.cancellation).write(document)
        val details = linkedMapOf(
            DETAIL_MODE to settings.mode.name,
            DETAIL_ELEMENT_COUNT to document.elementCount.toString(),
            DETAIL_INPUT_LENGTH to text.length.toString(),
            DETAIL_OUTPUT_LENGTH to output.length.toString()
        )
        return UtilityResult(encode(output, request.charset), SyntaxStyle.XML, details, emptyList(), null)
    }

    override fun supportsStreaming(): Boolean = false

    fun format(
        xml: String,
        settings: XmlFormatterSettings = XmlFormatterSettings(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ): String = XmlFormatterWriter(settings, cancellation).write(XmlFormatterParsing.parse(xml, cancellation))

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option -> options[option.key]?.let { checkOption(option, it) } }

    private fun checkOption(option: UtilityOption, value: String): UtilityFinding? = when (option) {
        is UtilityOption.Choice -> choiceFinding(option, value)
        is UtilityOption.IntRange -> rangeFinding(option, value)
        is UtilityOption.Toggle -> toggleFinding(option, value)
        else -> null
    }

    private fun choiceFinding(option: UtilityOption.Choice, value: String): UtilityFinding? =
        if (value.trim().uppercase(Locale.ROOT) in option.values) {
            null
        } else {
            UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
        }

    private fun rangeFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
        val number = value.trim().toIntOrNull()
        if (number != null && number in option.min..option.max) return null
        val min = option.min.toString()
        val max = option.max.toString()
        val allowed = listOf(Messages.text("option.allowed.range", min, max))
        return UtilityFinding(option.key, Messages.text("option.invalid.integer", min, max), allowed, null)
    }

    private fun toggleFinding(option: UtilityOption.Toggle, value: String): UtilityFinding? =
        if (value.trim().lowercase(Locale.ROOT) in TOGGLE_VALUES) {
            null
        } else {
            UtilityFinding(option.key, Messages.text("option.invalid.toggle"), TOGGLE_VALUES, null)
        }

    private fun settingsOf(options: Map<String, String>): XmlFormatterSettings = XmlFormatterSettings(
        mode = XmlFormatterMode.valueOf(choiceValue(options, OPTION_MODE, XmlFormatterMode.FORMAT.name)),
        indentStyle = XmlFormatterIndent.valueOf(choiceValue(options, OPTION_INDENT_STYLE, XmlFormatterIndent.SPACES.name)),
        indentWidth = options[OPTION_INDENT_WIDTH]?.trim()?.toInt() ?: DEFAULT_INDENT_WIDTH,
        attributePerLine = options[OPTION_ATTRIBUTE_PER_LINE]?.trim()?.lowercase(Locale.ROOT) == TRUE_VALUE,
        attributeThreshold = options[OPTION_ATTRIBUTE_THRESHOLD]?.trim()?.toInt() ?: DEFAULT_ATTRIBUTE_THRESHOLD
    )

    private fun choiceValue(options: Map<String, String>, key: String, default: String): String =
        options[key]?.trim()?.uppercase(Locale.ROOT) ?: default

    private fun decode(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()

    private fun encode(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        return bytes
    }

    companion object {
        const val ID = "xml-format"
        const val OPTION_MODE = "mode"
        const val OPTION_INDENT_STYLE = "indentStyle"
        const val OPTION_INDENT_WIDTH = "indentWidth"
        const val OPTION_ATTRIBUTE_PER_LINE = "attributePerLine"
        const val OPTION_ATTRIBUTE_THRESHOLD = "attributeThreshold"
        const val OPTION_XPATH = "xpath"
        const val OPTION_NAMESPACES = "namespaces"
        const val OPTION_XPATH_RESULT = "xpathResult"
        const val MODE_XPATH = "XPATH"
        const val MODE_PATHS = "PATHS"
        const val MODE_XSD = "XSD"
        const val DETAIL_MODE = "mode"
        const val DETAIL_ELEMENT_COUNT = "elementCount"
        const val DETAIL_INPUT_LENGTH = "inputLength"
        const val DETAIL_OUTPUT_LENGTH = "outputLength"
        const val MIN_INDENT_WIDTH = 0
        const val MAX_INDENT_WIDTH = 16
        const val DEFAULT_INDENT_WIDTH = 2
        const val MIN_ATTRIBUTE_THRESHOLD = 0
        const val MAX_ATTRIBUTE_THRESHOLD = 64
        const val DEFAULT_ATTRIBUTE_THRESHOLD = 3
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private val TOGGLE_VALUES = listOf(TRUE_VALUE, FALSE_VALUE)
        private val FORMATTING = OptionCondition.Equals(OPTION_MODE, XmlFormatterMode.FORMAT.name)
    }
}
