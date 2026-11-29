package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.OutputKinds
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.ParseException

enum class MagicDecoderStop { SINGLE, NO_CANDIDATE, CYCLE, LIMIT, BINARY }

class MagicDecoderSchemeException(
    val scheme: MagicDecoderScheme,
    reason: String
) : ParseException(reason, 0)

class MagicDecoderTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("$KEY_PREFIX.name"),
        category = UtilityCategory.SECURITY,
        summary = Messages.text("$KEY_PREFIX.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(CANDIDATE, label(CANDIDATE), CANDIDATE_VALUES, AUTO),
            UtilityOption.Toggle(PEEL, label(PEEL), false),
            UtilityOption.IntRange(MAX_LAYERS, label(MAX_LAYERS), MIN_LAYERS, LAYER_LIMIT, LAYER_LIMIT, OptionCondition.IsTrue(PEEL))
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = true,
        autoRunDefault = true
    )

    private class Settings(val scheme: MagicDecoderScheme?, val peel: Boolean, val maxLayers: Int)

    override fun validate(request: UtilityRequest): List<UtilityFinding> = optionFindings(request.options)

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val cancellation = request.cancellation
        val text = String(request.input, request.charset)
        val candidates = MagicDecoderDetector.detect(text, cancellation)
        val first = settings.scheme?.let { selected(text, it, cancellation) } ?: candidates.firstOrNull()
            ?: return plainText(request)
        val layers = mutableListOf(first)
        val stop = if (settings.peel) peel(layers, text, settings.maxLayers, cancellation) else MagicDecoderStop.SINGLE
        val last = layers.last()
        val next = if (stop == MagicDecoderStop.SINGLE || stop == MagicDecoderStop.LIMIT) {
            last.text?.let { MagicDecoderDetector.best(it, MagicDecoderDetector.PEEL_CONFIDENCE, cancellation) }
        } else {
            null
        }
        val details = summaryDetails(candidates, layers, stop)
        val warnings = mutableListOf<String>()
        if (first.confidence < MagicDecoderDetector.MIN_CONFIDENCE) {
            warnings += Messages.text("$KEY_PREFIX.warning.lowConfidence", schemeName(first.scheme), first.confidence.toString())
        }
        if (stop == MagicDecoderStop.LIMIT) warnings += Messages.text("$KEY_PREFIX.warning.limit", settings.maxLayers.toString())
        if (stop == MagicDecoderStop.CYCLE) warnings += Messages.text("$KEY_PREFIX.warning.cycle")
        if (next != null) {
            details[DETAIL_NEXT_CANDIDATE] = next.scheme.name
            details[DETAIL_NEXT_CONFIDENCE] = next.confidence.toString()
            warnings += Messages.text("$KEY_PREFIX.warning.rerun", schemeName(next.scheme), next.confidence.toString())
        }
        val decodedText = last.text
        val output = decodedText?.let { encodeStrict(it, request.charset) } ?: last.bytes
        val binary = decodedText == null || OutputKinds.classify(output, request.charset) == OutputKind.BINARY
        details[DETAIL_OUTPUT_KIND] = if (binary) OUTPUT_BINARY else OUTPUT_TEXT
        if (decodedText == null) {
            val hex = hexPreview(last.bytes)
            details[DETAIL_HEX_PREVIEW] = hex
            warnings += Messages.text("$KEY_PREFIX.warning.binary", last.bytes.size.toString(), hex)
        }
        details[DETAIL_DECODED_BYTES] = last.bytes.size.toString()
        val result = UtilityResult(output, SyntaxStyle.NONE, details, warnings, preview(candidates, layers))
        return if (binary) OutputKinds.asBinary(result) else result
    }

    override fun supportsStreaming(): Boolean = false

    private fun selected(text: String, scheme: MagicDecoderScheme, cancellation: CancellationToken): MagicDecoderCandidate =
        MagicDecoderDetector.evaluate(text, scheme, cancellation)
            ?: throw MagicDecoderSchemeException(scheme, Messages.text("$KEY_PREFIX.invalid.scheme", schemeName(scheme)))

    private fun peel(
        layers: MutableList<MagicDecoderCandidate>,
        input: String,
        maxLayers: Int,
        cancellation: CancellationToken
    ): MagicDecoderStop {
        val seen = mutableSetOf(input)
        layers.last().text?.let { seen += it }
        while (true) {
            val current = layers.last().text ?: return MagicDecoderStop.BINARY
            val next = MagicDecoderDetector.best(current, MagicDecoderDetector.PEEL_CONFIDENCE, cancellation)
                ?: return MagicDecoderStop.NO_CANDIDATE
            val nextText = next.text
            if (nextText != null && nextText in seen) return MagicDecoderStop.CYCLE
            if (layers.size >= maxLayers) return MagicDecoderStop.LIMIT
            layers += next
            if (nextText != null) seen += nextText
        }
    }

    private fun plainText(request: UtilityRequest): UtilityResult {
        val details = linkedMapOf(
            DETAIL_BEST_CANDIDATE to PLAIN_TEXT,
            DETAIL_CONFIDENCE to "0",
            DETAIL_CANDIDATES to "0",
            DETAIL_LAYERS to "0",
            DETAIL_APPLIED to "",
            DETAIL_STOP_REASON to MagicDecoderStop.NO_CANDIDATE.name,
            DETAIL_OUTPUT_KIND to OUTPUT_TEXT
        )
        val report = Messages.text("$KEY_PREFIX.warning.plainText")
        val preview = PreviewModel.GroupedLists(linkedMapOf(Messages.text("$KEY_PREFIX.group.candidates") to listOf(report)))
        return UtilityResult(request.input.copyOf(), SyntaxStyle.NONE, details, listOf(report), preview)
    }

    private fun summaryDetails(
        candidates: List<MagicDecoderCandidate>,
        layers: List<MagicDecoderCandidate>,
        stop: MagicDecoderStop
    ): MutableMap<String, String> {
        val best = candidates.firstOrNull()
        return linkedMapOf(
            DETAIL_BEST_CANDIDATE to (best?.scheme?.name ?: PLAIN_TEXT),
            DETAIL_CONFIDENCE to (best?.confidence ?: 0).toString(),
            DETAIL_CANDIDATES to candidates.size.toString(),
            DETAIL_LAYERS to layers.size.toString(),
            DETAIL_APPLIED to layers.joinToString(LAYER_SEPARATOR) { it.scheme.name },
            DETAIL_STOP_REASON to stop.name
        )
    }

    private fun preview(candidates: List<MagicDecoderCandidate>, layers: List<MagicDecoderCandidate>): PreviewModel {
        val candidateLines = candidates.map {
            Messages.text("$KEY_PREFIX.preview.candidate", schemeName(it.scheme), it.confidence.toString(), sample(it))
        }
        val layerLines = layers.mapIndexed { index, layer ->
            Messages.text(
                "$KEY_PREFIX.preview.layer",
                (index + 1).toString(),
                schemeName(layer.scheme),
                layer.confidence.toString(),
                sample(layer)
            )
        }
        return PreviewModel.GroupedLists(
            linkedMapOf(
                Messages.text("$KEY_PREFIX.group.candidates") to candidateLines,
                Messages.text("$KEY_PREFIX.group.layers") to layerLines
            )
        )
    }

    private fun sample(candidate: MagicDecoderCandidate): String {
        val text = candidate.text ?: return Messages.text("$KEY_PREFIX.preview.hex", hexPreview(candidate.bytes))
        val flat = text.map { if (Character.isISOControl(it)) ' ' else it }.joinToString("")
        return if (flat.length <= SAMPLE_LENGTH) flat else flat.take(SAMPLE_LENGTH) + ELLIPSIS
    }

    private fun hexPreview(bytes: ByteArray): String {
        val shown = EncodingCodec.encode(bytes.copyOf(minOf(bytes.size, HEX_PREVIEW_BYTES)), EncodingScheme.HEX)
        return if (bytes.size > HEX_PREVIEW_BYTES) shown + ELLIPSIS else shown
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> {
        val findings = mutableListOf<UtilityFinding>()
        options[CANDIDATE]?.let {
            if (it.trim() !in CANDIDATE_VALUES) {
                findings += UtilityFinding(CANDIDATE, Messages.text("option.invalid.choice"), CANDIDATE_VALUES, null)
            }
        }
        options[PEEL]?.let {
            if (it.trim() != TRUE_VALUE && it.trim() != FALSE_VALUE) {
                findings += UtilityFinding(PEEL, Messages.text("option.invalid.toggle"), listOf(TRUE_VALUE, FALSE_VALUE), null)
            }
        }
        options[MAX_LAYERS]?.let {
            val number = it.trim().toIntOrNull()
            if (number == null || number !in MIN_LAYERS..LAYER_LIMIT) {
                val minimum = MIN_LAYERS.toString()
                val maximum = LAYER_LIMIT.toString()
                findings += UtilityFinding(
                    MAX_LAYERS,
                    Messages.text("option.invalid.integer", minimum, maximum),
                    listOf(Messages.text("option.allowed.range", minimum, maximum)),
                    null
                )
            }
        }
        return findings
    }

    private fun settingsOf(options: Map<String, String>): Settings {
        val choice = options[CANDIDATE]?.trim() ?: AUTO
        return Settings(
            scheme = MagicDecoderScheme.entries.firstOrNull { it.name == choice },
            peel = options[PEEL]?.trim() == TRUE_VALUE,
            maxLayers = options[MAX_LAYERS]?.trim()?.toIntOrNull() ?: LAYER_LIMIT
        )
    }

    private fun encodeStrict(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }

    companion object {
        const val ID = "magic-decoder"
        const val CANDIDATE = "candidate"
        const val PEEL = "peel"
        const val MAX_LAYERS = "maxLayers"
        const val AUTO = "AUTO"
        const val PLAIN_TEXT = "PLAIN_TEXT"
        const val MIN_LAYERS = 1
        const val LAYER_LIMIT = 10
        const val DETAIL_BEST_CANDIDATE = "bestCandidate"
        const val DETAIL_CONFIDENCE = "confidence"
        const val DETAIL_CANDIDATES = "candidates"
        const val DETAIL_LAYERS = "layers"
        const val DETAIL_APPLIED = "applied"
        const val DETAIL_STOP_REASON = "stopReason"
        const val DETAIL_NEXT_CANDIDATE = "nextCandidate"
        const val DETAIL_NEXT_CONFIDENCE = "nextConfidence"
        const val DETAIL_OUTPUT_KIND = "outputKind"
        const val DETAIL_HEX_PREVIEW = "hexPreview"
        const val DETAIL_DECODED_BYTES = "decodedBytes"
        const val OUTPUT_TEXT = "TEXT"
        const val OUTPUT_BINARY = "BINARY"
        const val LAYER_SEPARATOR = " > "
        val CANDIDATE_VALUES: List<String> = listOf(AUTO) + MagicDecoderScheme.entries.map { it.name }
        private const val KEY_PREFIX = "utility.$ID"
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private const val SAMPLE_LENGTH = 48
        private const val HEX_PREVIEW_BYTES = 32
        private const val ELLIPSIS = "\u2026"

        private fun label(optionKey: String): String = Messages.text("$KEY_PREFIX.option.$optionKey")

        private fun schemeName(scheme: MagicDecoderScheme): String = Messages.text("$KEY_PREFIX.scheme.${scheme.name}")
    }
}
