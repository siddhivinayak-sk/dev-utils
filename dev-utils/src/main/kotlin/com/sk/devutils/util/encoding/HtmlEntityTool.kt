package com.sk.devutils.util.encoding
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.ReverseRule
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
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.IllegalCharsetNameException
class HtmlEntityTool : Utility {
    private data class Settings(
        val mode: HtmlEntityMode,
        val entitySet: HtmlEntitySet,
        val scope: HtmlEntityScope,
        val target: Charset
    )
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("$KEY_PREFIX.name"),
        category = UtilityCategory.ENCODING,
        summary = Messages.text("$KEY_PREFIX.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            choice(MODE, HtmlEntityMode.entries, HtmlEntityMode.ENCODE),
            choice(ENTITY_SET, HtmlEntitySet.entries, HtmlEntitySet.NAMED, ENCODING),
            choice(SCOPE, HtmlEntityScope.entries, HtmlEntityScope.RESERVED, ENCODING),
            UtilityOption.Charset(CHARSET, Messages.text("$KEY_PREFIX.option.$CHARSET"), DEFAULT_CHARSET)
        ),
        syntaxStyle = SyntaxStyle.HTML,
        isSecurityTool = false,
        autoRunDefault = true,
        reverse = ReverseRule(MODE, mapOf(HtmlEntityMode.ENCODE.name to HtmlEntityMode.DECODE.name, HtmlEntityMode.DECODE.name to HtmlEntityMode.ENCODE.name))
    )
    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = mutableListOf<UtilityFinding>()
        settingsOf(request.options, findings)
        return findings
    }
    override fun run(request: UtilityRequest): UtilityResult {
        val findings = mutableListOf<UtilityFinding>()
        val settings = settingsOf(request.options, findings)
        require(findings.isEmpty() && settings != null) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val text = decodeStrict(request.input, request.charset)
        val details = linkedMapOf(
            MODE to settings.mode.name,
            ENTITY_SET to settings.entitySet.name,
            SCOPE to settings.scope.name,
            CHARSET to settings.target.name()
        )
        val warnings = mutableListOf<String>()
        val output = when (settings.mode) {
            HtmlEntityMode.ENCODE -> {
                val encoded = HtmlEntityCodec.encode(
                    text, settings.entitySet, settings.scope, settings.target, request.cancellation, request.progress
                )
                details[DETAIL_ENTITIES] = encoded.entities.toString()
                details[DETAIL_FALLBACKS] = encoded.numericFallbacks.toString()
                encoded.text
            }
            HtmlEntityMode.DECODE -> {
                val decoded = HtmlEntityCodec.decode(text, request.cancellation, request.progress)
                details[DETAIL_RESOLVED] = decoded.resolved.toString()
                details[DETAIL_UNRESOLVED] = decoded.unresolved.toString()
                if (decoded.unresolved > 0) {
                    warnings += Messages.text("$KEY_PREFIX.warning.unresolved", decoded.unresolved.toString())
                }
                val unrepresentable = HtmlEntityCodec.unrepresentableCount(decoded.text, settings.target, request.cancellation)
                if (unrepresentable > 0) {
                    warnings += Messages.text(
                        "$KEY_PREFIX.warning.unrepresentable",
                        unrepresentable.toString(),
                        settings.target.name()
                    )
                }
                decoded.text
            }
        }
        request.progress.report(COMPLETE)
        return UtilityResult(encodeStrict(output, request.charset), SyntaxStyle.HTML, details, warnings, null)
    }
    override fun supportsStreaming(): Boolean = false
    private fun settingsOf(options: Map<String, String>, findings: MutableList<UtilityFinding>): Settings? {
        val mode = choiceValue(options, MODE, HtmlEntityMode.entries, HtmlEntityMode.ENCODE, findings)
        val entitySet = choiceValue(options, ENTITY_SET, HtmlEntitySet.entries, HtmlEntitySet.NAMED, findings)
        val scope = choiceValue(options, SCOPE, HtmlEntityScope.entries, HtmlEntityScope.RESERVED, findings)
        val target = charsetValue(options, findings)
        if (mode == null || entitySet == null || scope == null || target == null) return null
        return Settings(mode, entitySet, scope, target)
    }
    private fun <E : Enum<E>> choiceValue(
        options: Map<String, String>,
        key: String,
        values: List<E>,
        default: E,
        findings: MutableList<UtilityFinding>
    ): E? {
        val raw = options[key] ?: return default
        val match = values.firstOrNull { it.name == raw.trim() }
        if (match == null) {
            findings += UtilityFinding(key, Messages.text("option.invalid.choice"), values.map { it.name }, null)
        }
        return match
    }
    private fun charsetValue(options: Map<String, String>, findings: MutableList<UtilityFinding>): Charset? {
        val name = options[CHARSET]?.trim() ?: DEFAULT_CHARSET
        val charset = try {
            if (name.isNotEmpty() && Charset.isSupported(name)) Charset.forName(name) else null
        } catch (illegal: IllegalCharsetNameException) {
            null
        }
        if (charset == null || !charset.canEncode()) {
            findings += UtilityFinding(CHARSET, Messages.text("option.invalid.charset", name), emptyList(), null)
            return null
        }
        return charset
    }
    private fun decodeStrict(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    private fun encodeStrict(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }
    companion object {
        const val ID = "html-entity"
        const val MODE = "mode"
        const val ENTITY_SET = "entitySet"
        const val SCOPE = "scope"
        const val CHARSET = "charset"
        const val DETAIL_ENTITIES = "entitiesWritten"
        const val DETAIL_FALLBACKS = "numericFallbacks"
        const val DETAIL_RESOLVED = "entitiesResolved"
        const val DETAIL_UNRESOLVED = "entitiesUnresolved"
        private const val DEFAULT_CHARSET = "UTF-8"
        private const val KEY_PREFIX = "utility.$ID"
        private const val COMPLETE = 100
        private val ENCODING = OptionCondition.Equals(MODE, HtmlEntityMode.ENCODE.name)
        private fun <E : Enum<E>> choice(
            key: String,
            values: List<E>,
            default: E,
            visibleWhen: OptionCondition? = null
        ): UtilityOption.Choice =
            UtilityOption.Choice(key, Messages.text("$KEY_PREFIX.option.$key"), values.map { it.name }, default.name, visibleWhen)
    }
}
