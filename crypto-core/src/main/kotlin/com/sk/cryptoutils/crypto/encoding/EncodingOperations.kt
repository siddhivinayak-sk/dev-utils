package com.sk.cryptoutils.crypto.encoding

object EncodingOperations {

    enum class StepDirection { ENCODE, DECODE }

    data class ChainStep(val direction: StepDirection, val scheme: EncodingScheme)

    data class ChainStepResult(
        val index: Int,
        val direction: StepDirection,
        val scheme: EncodingScheme,
        val outputBytes: ByteArray,
        val outputText: String
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ChainStepResult) return false
            return index == other.index &&
                direction == other.direction &&
                scheme == other.scheme &&
                outputBytes.contentEquals(other.outputBytes) &&
                outputText == other.outputText
        }

        override fun hashCode(): Int {
            var result = index
            result = 31 * result + direction.hashCode()
            result = 31 * result + scheme.hashCode()
            result = 31 * result + outputBytes.contentHashCode()
            result = 31 * result + outputText.hashCode()
            return result
        }
    }

    sealed interface ChainOutcome {
        data class Completed(
            val output: ByteArray,
            val steps: List<ChainStepResult>
        ) : ChainOutcome

        data class Failed(
            val failedStepIndex: Int,
            val scheme: EncodingScheme,
            val error: InvalidCharacter,
            val completedSteps: List<ChainStepResult>
        ) : ChainOutcome
    }

    sealed interface ChainParse {
        data class Parsed(val steps: List<ChainStep>) : ChainParse
        data class Invalid(val position: Int, val reason: String) : ChainParse
    }

    data class DetectionCandidate(
        val scheme: EncodingScheme,
        val score: Double,
        val rule: String
    )

    private val passThroughSchemes = setOf(
        EncodingScheme.URL_PERCENT,
        EncodingScheme.HTML_ENTITIES,
        EncodingScheme.UNICODE_ESCAPE,
        EncodingScheme.QUOTED_PRINTABLE
    )

    private val caseInsensitiveSchemes = setOf(EncodingScheme.HEX, EncodingScheme.BASE32)

    fun schemeForName(name: String): EncodingScheme? {
        val trimmed = name.trim()
        return EncodingScheme.entries.firstOrNull {
            it.name.equals(trimmed, ignoreCase = true) ||
                it.displayName.equals(trimmed, ignoreCase = true)
        }
    }

    fun parseChain(specification: String): ChainParse {
        val steps = mutableListOf<ChainStep>()
        var cursor = 0
        while (cursor < specification.length) {
            val tokenStart = cursor
            val separatorIndex = findSeparator(specification, cursor)
            val tokenEnd = if (separatorIndex < 0) specification.length else separatorIndex
            val token = specification.substring(tokenStart, tokenEnd)
            cursor = if (separatorIndex < 0) specification.length else separatorIndex + 1
            if (token.isBlank()) {
                continue
            }
            val colonIndex = token.indexOf(':')
            if (colonIndex < 0) {
                return ChainParse.Invalid(tokenStart, "step must be written as direction:encoding")
            }
            val directionText = token.substring(0, colonIndex).trim()
            val schemeText = token.substring(colonIndex + 1).trim()
            val direction = directionForName(directionText)
                ?: return ChainParse.Invalid(tokenStart, "direction must be encode or decode")
            val scheme = schemeForName(schemeText)
                ?: return ChainParse.Invalid(tokenStart + colonIndex + 1, "unknown encoding $schemeText")
            steps.add(ChainStep(direction, scheme))
        }
        return ChainParse.Parsed(steps)
    }

    fun runChain(input: ByteArray, steps: List<ChainStep>): ChainOutcome {
        var running = input
        val results = mutableListOf<ChainStepResult>()
        for (index in steps.indices) {
            val step = steps[index]
            when (step.direction) {
                StepDirection.ENCODE -> {
                    val text = EncodingCodec.encode(running, step.scheme)
                    running = text.toByteArray(Charsets.UTF_8)
                    results.add(ChainStepResult(index, step.direction, step.scheme, running, text))
                }

                StepDirection.DECODE -> {
                    val text = String(running, Charsets.UTF_8)
                    when (val decoded = EncodingCodec.decode(text, step.scheme)) {
                        is DecodeResult.Success -> {
                            running = decoded.bytes
                            val display = EncodingCodec.encode(running, EncodingScheme.HEX)
                            results.add(
                                ChainStepResult(index, step.direction, step.scheme, running, display)
                            )
                        }

                        is DecodeResult.Failure ->
                            return ChainOutcome.Failed(index, step.scheme, decoded.error, results)
                    }
                }
            }
        }
        return ChainOutcome.Completed(running, results)
    }

    fun autoDetect(text: String): List<DetectionCandidate> {
        val candidates = mutableListOf<DetectionCandidate>()
        for (scheme in EncodingScheme.entries) {
            val decoded = EncodingCodec.decode(text, scheme)
            if (decoded is DecodeResult.Success) {
                candidates.add(
                    DetectionCandidate(scheme, scoreCandidate(text, scheme, decoded.bytes), ruleFor(scheme))
                )
            }
        }
        return candidates.sortedWith(
            compareByDescending<DetectionCandidate> { it.score }.thenBy { it.scheme.ordinal }
        )
    }

    private fun findSeparator(specification: String, from: Int): Int {
        for (index in from until specification.length) {
            val character = specification[index]
            if (character == ',' || character == '\n' || character == ';') {
                return index
            }
        }
        return -1
    }

    private fun directionForName(name: String): StepDirection? =
        when (name.lowercase()) {
            "encode", "enc", "e" -> StepDirection.ENCODE
            "decode", "dec", "d" -> StepDirection.DECODE
            else -> null
        }

    private fun scoreCandidate(text: String, scheme: EncodingScheme, decoded: ByteArray): Double {
        if (text.isEmpty()) {
            return 0.0
        }
        var score = baseWeight(scheme)
        if (scheme in passThroughSchemes) {
            if (hasMarker(scheme, text)) {
                score += 20.0
            } else {
                score -= 60.0
            }
        }
        if (roundTrips(text, scheme, decoded)) {
            score += 15.0
        }
        if (scheme == EncodingScheme.UTF_8 && isPrintableText(text)) {
            score += 30.0
        }
        return score
    }

    private fun baseWeight(scheme: EncodingScheme): Double =
        when (scheme) {
            EncodingScheme.BINARY_STRING -> 90.0
            EncodingScheme.HEX -> 78.0
            EncodingScheme.BASE32 -> 70.0
            EncodingScheme.BASE58 -> 62.0
            EncodingScheme.BASE64 -> 55.0
            EncodingScheme.BASE64URL -> 54.0
            EncodingScheme.BASE64_MIME -> 53.0
            EncodingScheme.BASE64URL_NO_PADDING -> 52.0
            EncodingScheme.URL_PERCENT -> 40.0
            EncodingScheme.QUOTED_PRINTABLE -> 38.0
            EncodingScheme.HTML_ENTITIES -> 36.0
            EncodingScheme.UNICODE_ESCAPE -> 34.0
            EncodingScheme.UTF_8 -> 10.0
        }

    private fun hasMarker(scheme: EncodingScheme, text: String): Boolean =
        when (scheme) {
            EncodingScheme.URL_PERCENT -> text.contains('%')
            EncodingScheme.HTML_ENTITIES -> text.contains('&') && text.contains(';')
            EncodingScheme.UNICODE_ESCAPE -> text.contains("\\u") || text.contains("\\U") || text.contains("\\\\")
            EncodingScheme.QUOTED_PRINTABLE -> text.contains('=')
            else -> false
        }

    private fun roundTrips(text: String, scheme: EncodingScheme, decoded: ByteArray): Boolean {
        val reencoded = EncodingCodec.encode(decoded, scheme)
        return normalizeForCompare(reencoded, scheme) == normalizeForCompare(text, scheme)
    }

    private fun normalizeForCompare(value: String, scheme: EncodingScheme): String {
        val withoutWhitespace = value.filterNot { it.isWhitespace() }
        val withoutPadding = withoutWhitespace.trimEnd('=')
        return if (scheme in caseInsensitiveSchemes) withoutPadding.uppercase() else withoutPadding
    }

    private fun isPrintableText(text: String): Boolean =
        text.all { it.code in 0x20..0x7E || it == '\n' || it == '\r' || it == '\t' }

    private fun ruleFor(scheme: EncodingScheme): String =
        when (scheme) {
            EncodingScheme.BINARY_STRING -> "only binary digits in groups of eight"
            EncodingScheme.HEX -> "only hexadecimal digits in byte pairs"
            EncodingScheme.BASE32 -> "only Base32 alphabet characters"
            EncodingScheme.BASE58 -> "only Base58 alphabet characters"
            EncodingScheme.BASE64 -> "only Base64 alphabet characters"
            EncodingScheme.BASE64URL -> "only Base64URL alphabet characters"
            EncodingScheme.BASE64_MIME -> "only Base64 MIME alphabet characters"
            EncodingScheme.BASE64URL_NO_PADDING -> "only Base64URL characters without padding"
            EncodingScheme.URL_PERCENT -> "contains percent escapes"
            EncodingScheme.QUOTED_PRINTABLE -> "contains quoted-printable escapes"
            EncodingScheme.HTML_ENTITIES -> "contains HTML entity references"
            EncodingScheme.UNICODE_ESCAPE -> "contains Unicode escape sequences"
            EncodingScheme.UTF_8 -> "valid UTF-8 text"
        }
}
