package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.security.MagicDecoderScheme.BASE32
import com.sk.devutils.util.security.MagicDecoderScheme.BASE64
import com.sk.devutils.util.security.MagicDecoderScheme.BASE64URL
import com.sk.devutils.util.security.MagicDecoderScheme.HEX
import com.sk.devutils.util.security.MagicDecoderScheme.HTML_ENTITY
import com.sk.devutils.util.security.MagicDecoderScheme.UNICODE_ESCAPE
import com.sk.devutils.util.security.MagicDecoderScheme.URL_PERCENT
import com.sk.devutils.util.security.MagicDecoderSignal.LENGTH
import com.sk.devutils.util.security.MagicDecoderSignal.MARKERS
import com.sk.devutils.util.security.MagicDecoderSignal.MOSTLY_TEXT
import com.sk.devutils.util.security.MagicDecoderSignal.NESTED
import com.sk.devutils.util.security.MagicDecoderSignal.PLAIN_WORD
import com.sk.devutils.util.security.MagicDecoderSignal.SHAPE
import com.sk.devutils.util.security.MagicDecoderSignal.SHORT
import com.sk.devutils.util.security.MagicDecoderSignal.SPACES
import com.sk.devutils.util.security.MagicDecoderSignal.STRUCTURE
import com.sk.devutils.util.security.MagicDecoderSignal.TEXT
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class MagicDecoderCasesTest {
    private val tool = MagicDecoderTool()

    @Test
    fun signalWeightsAndThresholdsMatchTheDesign() {
        val weights = MagicDecoderSignal.entries.associate { it.name to it.weight }
        val expected = mapOf(
            "SHAPE" to 35, "STRUCTURE" to 15, "TEXT" to 30, "MOSTLY_TEXT" to 15, "NESTED" to 10,
            "LENGTH" to 10, "MARKERS" to 10, "SHORT" to -20, "PLAIN_WORD" to -25, "SPACES" to -15
        )
        assertEquals(expected, weights)
        assertEquals(30, MagicDecoderDetector.MIN_CONFIDENCE)
        assertEquals(50, MagicDecoderDetector.PEEL_CONFIDENCE)
        assertEquals(
            listOf("BASE64", "BASE64URL", "BASE32", "HEX", "URL_PERCENT", "HTML_ENTITY", "UNICODE_ESCAPE"),
            MagicDecoderScheme.entries.map { it.name }
        )
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("baseFamilyCases")
    fun baseFamilyInputsScoreExactSignalsAndConfidence(case: DetectCase) {
        assertDetected(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("markerFamilyCases")
    fun markerInputsScoreExactSignalsAndConfidence(case: DetectCase) {
        assertDetected(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rankingCases")
    fun candidatesAreRankedByConfidenceThenSchemeOrder(case: RankCase) {
        val candidates = MagicDecoderDetector.detect(case.input)
        assertEquals(case.ranking, candidates.map { it.scheme to it.confidence })
        assertEquals(case.ranking.first().first, MagicDecoderDetector.best(case.input, 0)?.scheme)
        val result = run(case.input)
        assertEquals(case.ranking.first().first.name, result.details[MagicDecoderTool.DETAIL_BEST_CANDIDATE])
        assertEquals(case.ranking.first().second.toString(), result.details[MagicDecoderTool.DETAIL_CONFIDENCE])
        assertEquals(case.ranking.size.toString(), result.details[MagicDecoderTool.DETAIL_CANDIDATES])
        assertEquals(case.ranking.first().first.name, result.details[MagicDecoderTool.DETAIL_APPLIED])
        val lines = (result.preview as PreviewModel.GroupedLists).groups.getValue(CANDIDATES_GROUP)
        assertEquals(case.ranking.map { "${schemeName(it.first)} (${it.second}% confidence)" }, lines.map { it.substringBefore(": ") })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("negativeCases")
    fun plainInputsScoreBelowThresholdAndAreReportedUnchanged(case: NegativeCase) {
        val scores = MagicDecoderScheme.entries.mapNotNull { MagicDecoderDetector.evaluate(case.input, it)?.confidence }
        assertEquals(case.highest, scores.maxOrNull())
        assertTrue(MagicDecoderDetector.detect(case.input).isEmpty())
        assertNull(MagicDecoderDetector.best(case.input, 0))
        for (peel in listOf("false", "true")) {
            val result = run(case.input, mapOf(MagicDecoderTool.PEEL to peel))
            assertContentEquals(case.input.toByteArray(Charsets.UTF_8), result.output)
            assertEquals(PLAIN_TEXT_DETAILS, result.details)
            assertEquals(listOf(PLAIN_TEXT_REPORT), result.warnings)
            assertEquals(PreviewModel.GroupedLists(mapOf(CANDIDATES_GROUP to listOf(PLAIN_TEXT_REPORT))), result.preview)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mixedCaseBase32Cases")
    fun base32RequiresASingleLetterCase(case: CasePair) {
        assertNotNull(MagicDecoderDetector.evaluate(case.uniform, BASE32)?.text)
        assertNull(MagicDecoderDetector.evaluate(case.mixed, BASE32))
        assertTrue(MagicDecoderDetector.detect(case.mixed).none { it.scheme == BASE32 })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("peelCases")
    fun peelingAppliesLayersAndStopsForTheExpectedReason(case: PeelCase) {
        val options = mapOf(MagicDecoderTool.PEEL to case.peel.toString(), MagicDecoderTool.MAX_LAYERS to case.maxLayers.toString())
        val result = run(case.input, options)
        assertEquals(case.applied.joinToString(" > ") { it.name }, result.details[MagicDecoderTool.DETAIL_APPLIED])
        assertEquals(case.applied.size.toString(), result.details[MagicDecoderTool.DETAIL_LAYERS])
        assertEquals(case.stop.name, result.details[MagicDecoderTool.DETAIL_STOP_REASON])
        assertEquals(case.applied.first().name, result.details[MagicDecoderTool.DETAIL_BEST_CANDIDATE])
        assertEquals(case.output, rendered(result, case.binary))
        assertEquals(if (case.binary) "BINARY" else "TEXT", result.details[MagicDecoderTool.DETAIL_OUTPUT_KIND])
        assertEquals(if (case.binary) case.output else null, result.details[MagicDecoderTool.DETAIL_HEX_PREVIEW])
        assertEquals(result.output.size.toString(), result.details[MagicDecoderTool.DETAIL_DECODED_BYTES])
        assertEquals(case.next?.first?.name, result.details[MagicDecoderTool.DETAIL_NEXT_CANDIDATE])
        assertEquals(case.next?.second?.toString(), result.details[MagicDecoderTool.DETAIL_NEXT_CONFIDENCE])
        assertEquals(case.warnings, result.warnings)
        val layers = (result.preview as PreviewModel.GroupedLists).groups.getValue(LAYERS_GROUP)
        assertEquals(case.applied.mapIndexed { index, scheme -> "${index + 1}. ${schemeName(scheme)} (" }, layers.map { it.substringBefore("(") + "(" })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forcedFailureCases")
    fun forcedCandidateThatCannotDecodeFailsAsFormat(case: ForcedFailureCase) {
        assertNull(MagicDecoderDetector.evaluate(case.input, case.scheme))
        val error = assertFailsWith<MagicDecoderSchemeException> {
            run(case.input, mapOf(MagicDecoderTool.CANDIDATE to case.scheme.name))
        }
        assertEquals(case.scheme, error.scheme)
        assertEquals(Messages.text("$KEY.invalid.scheme", schemeName(case.scheme)), error.message)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(error))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forcedSuccessCases")
    fun forcedCandidateIsAppliedWithConfidenceWarnings(case: ForcedCase) {
        val result = run(case.input, mapOf(MagicDecoderTool.CANDIDATE to case.scheme.name))
        assertEquals(case.confidence, MagicDecoderDetector.evaluate(case.input, case.scheme)?.confidence)
        assertEquals(case.scheme.name, result.details[MagicDecoderTool.DETAIL_APPLIED])
        assertEquals("1", result.details[MagicDecoderTool.DETAIL_LAYERS])
        assertEquals(MagicDecoderStop.SINGLE.name, result.details[MagicDecoderTool.DETAIL_STOP_REASON])
        assertEquals(case.best, result.details[MagicDecoderTool.DETAIL_BEST_CANDIDATE])
        assertEquals(case.bestConfidence.toString(), result.details[MagicDecoderTool.DETAIL_CONFIDENCE])
        assertEquals(case.output, rendered(result, case.binary))
        assertEquals(if (case.binary) "BINARY" else "TEXT", result.details[MagicDecoderTool.DETAIL_OUTPUT_KIND])
        assertEquals(case.warnings, result.warnings)
        val layers = (result.preview as PreviewModel.GroupedLists).groups.getValue(LAYERS_GROUP)
        assertEquals(1, layers.size)
        assertTrue(layers.single().startsWith("1. ${schemeName(case.scheme)} (${case.confidence}% confidence): "))
    }

    @Test
    fun longBinaryOutputShowsATruncatedHexPreview() {
        val bytes = ByteArray(40) { (0x80 + it).toByte() }
        val input = EncodingCodec.encode(bytes, EncodingScheme.BASE64)
        val result = run(input, mapOf(MagicDecoderTool.PEEL to "true"))
        val preview = hex(bytes.copyOf(32)) + "\u2026"
        assertEquals("BASE64", result.details[MagicDecoderTool.DETAIL_APPLIED])
        assertEquals(MagicDecoderStop.BINARY.name, result.details[MagicDecoderTool.DETAIL_STOP_REASON])
        assertEquals("BINARY", result.details[MagicDecoderTool.DETAIL_OUTPUT_KIND])
        assertEquals(preview, result.details[MagicDecoderTool.DETAIL_HEX_PREVIEW])
        assertEquals("40", result.details[MagicDecoderTool.DETAIL_DECODED_BYTES])
        assertContentEquals(bytes, result.output)
        assertEquals(listOf(binaryWarning(40, preview)), result.warnings)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("determinismInputs")
    fun detectionAndPeelingAreDeterministic(input: String) {
        assertEquals(MagicDecoderDetector.detect(input), MagicDecoderDetector.detect(input))
        val options = mapOf(MagicDecoderTool.PEEL to "true")
        val first = run(input, options)
        val second = run(input, options)
        assertContentEquals(first.output, second.output)
        assertEquals(first.details, second.details)
        assertEquals(first.warnings, second.warnings)
        assertEquals(first.preview, second.preview)
    }

    private fun assertDetected(case: DetectCase) {
        val candidate = assertNotNull(MagicDecoderDetector.evaluate(case.input, case.scheme))
        assertEquals(case.signals, candidate.signals)
        assertEquals(case.confidence, candidate.confidence)
        assertEquals(case.signals.sumOf { it.weight }.coerceIn(0, 100), candidate.confidence)
        assertEquals(case.text, candidate.text)
        assertContentEquals(case.text.toByteArray(Charsets.UTF_8), candidate.bytes)
        assertEquals(candidate, MagicDecoderDetector.detect(case.input).first())
    }

    private fun run(text: String, options: Map<String, String> = emptyMap()): UtilityResult =
        tool.run(
            UtilityRequest(
                text.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
            )
        )

    private fun rendered(result: UtilityResult, binary: Boolean): String =
        if (binary) hex(result.output) else result.output.toString(Charsets.UTF_8)

    data class DetectCase(
        val name: String,
        val input: String,
        val scheme: MagicDecoderScheme,
        val confidence: Int,
        val signals: List<MagicDecoderSignal>,
        val text: String
    ) {
        override fun toString(): String = name
    }

    data class RankCase(val name: String, val input: String, val ranking: List<Pair<MagicDecoderScheme, Int>>) {
        override fun toString(): String = name
    }

    data class NegativeCase(val input: String, val highest: Int?) {
        override fun toString(): String = input
    }

    data class CasePair(val uniform: String, val mixed: String) {
        override fun toString(): String = mixed
    }

    data class PeelCase(
        val name: String,
        val input: String,
        val peel: Boolean,
        val maxLayers: Int,
        val applied: List<MagicDecoderScheme>,
        val stop: MagicDecoderStop,
        val output: String,
        val binary: Boolean,
        val next: Pair<MagicDecoderScheme, Int>?,
        val warnings: List<String>
    ) {
        override fun toString(): String = name
    }

    data class ForcedFailureCase(val name: String, val input: String, val scheme: MagicDecoderScheme) {
        override fun toString(): String = name
    }

    data class ForcedCase(
        val name: String,
        val input: String,
        val scheme: MagicDecoderScheme,
        val confidence: Int,
        val best: String,
        val bestConfidence: Int,
        val output: String,
        val binary: Boolean,
        val warnings: List<String>
    ) {
        override fun toString(): String = name
    }

    companion object {
        private const val KEY = "utility.magic-decoder"
        private val CANDIDATES_GROUP = Messages.text("$KEY.group.candidates")
        private val LAYERS_GROUP = Messages.text("$KEY.group.layers")
        private val PLAIN_TEXT_REPORT = Messages.text("$KEY.warning.plainText")
        private val PLAIN_TEXT_DETAILS = mapOf(
            MagicDecoderTool.DETAIL_BEST_CANDIDATE to MagicDecoderTool.PLAIN_TEXT,
            MagicDecoderTool.DETAIL_CONFIDENCE to "0",
            MagicDecoderTool.DETAIL_CANDIDATES to "0",
            MagicDecoderTool.DETAIL_LAYERS to "0",
            MagicDecoderTool.DETAIL_APPLIED to "",
            MagicDecoderTool.DETAIL_STOP_REASON to MagicDecoderStop.NO_CANDIDATE.name,
            MagicDecoderTool.DETAIL_OUTPUT_KIND to MagicDecoderTool.OUTPUT_TEXT
        )
        private const val BIN_6 = "001083db7e39"
        private val FOUR_LAYERS = layered("a b&c", EncodingScheme.URL_PERCENT, EncodingScheme.BASE64, EncodingScheme.BASE32, EncodingScheme.HEX)
        private val THREE_LAYERS = layered("Hello World", EncodingScheme.BASE64, EncodingScheme.URL_PERCENT, EncodingScheme.BASE64)

        private fun layered(text: String, vararg schemes: EncodingScheme): String =
            schemes.fold(text) { current, scheme -> EncodingCodec.encode(current.toByteArray(Charsets.UTF_8), scheme) }

        private fun hex(bytes: ByteArray): String = EncodingCodec.encode(bytes, EncodingScheme.HEX)

        private fun schemeName(scheme: MagicDecoderScheme): String = Messages.text("$KEY.scheme.${scheme.name}")

        private fun lowWarning(scheme: MagicDecoderScheme, confidence: Int): String =
            Messages.text("$KEY.warning.lowConfidence", schemeName(scheme), confidence.toString())

        private fun rerunWarning(scheme: MagicDecoderScheme, confidence: Int): String =
            Messages.text("$KEY.warning.rerun", schemeName(scheme), confidence.toString())

        private fun limitWarning(layers: Int): String = Messages.text("$KEY.warning.limit", layers.toString())

        private fun binaryWarning(size: Int, preview: String): String =
            Messages.text("$KEY.warning.binary", size.toString(), preview)

        @JvmStatic
        fun baseFamilyCases(): List<DetectCase> = listOf(
            DetectCase("base64 padded", "SGVsbG8gV29ybGQ=", BASE64, 90, listOf(SHAPE, STRUCTURE, LENGTH, TEXT), "Hello World"),
            DetectCase("base64 unpadded", "SGVsbG8gV29ybGQ", BASE64, 65, listOf(SHAPE, TEXT), "Hello World"),
            DetectCase("base64 short", "aGV5", BASE64, 60, listOf(SHAPE, STRUCTURE, SHORT, TEXT), "hey"),
            DetectCase("base64 with space", "SGVsbG8g V29ybGQ=", BASE64, 75, listOf(SHAPE, STRUCTURE, LENGTH, SPACES, TEXT), "Hello World"),
            DetectCase("base64 full quartets", "SGVsbG8gV29ybGQh", BASE64, 90, listOf(SHAPE, STRUCTURE, LENGTH, TEXT), "Hello World!"),
            DetectCase(
                "base64 nested capped at 100", "U0dWc2JHOGdWMjl5YkdRPQ==", BASE64, 100,
                listOf(SHAPE, STRUCTURE, LENGTH, TEXT, NESTED), "SGVsbG8gV29ybGQ="
            ),
            DetectCase("base64url underscore", "V2hvPz8_", BASE64URL, 80, listOf(SHAPE, STRUCTURE, TEXT), "Who???"),
            DetectCase(
                "base64url unpadded long", "c3ViamVjdHM_Pm9rPz8", BASE64URL, 90,
                listOf(SHAPE, STRUCTURE, LENGTH, TEXT), "subjects?>ok??"
            ),
            DetectCase("base64url symbols only", "PDw_Pz4-", BASE64URL, 50, listOf(SHAPE, STRUCTURE), "<<??>>"),
            DetectCase("base32 padded", "JBSWY3DPEBLW64TMMQ======", BASE32, 90, listOf(SHAPE, STRUCTURE, LENGTH, TEXT), "Hello World"),
            DetectCase("base32 short padded", "JBSWY3DPEE======", BASE32, 90, listOf(SHAPE, STRUCTURE, LENGTH, TEXT), "Hello!"),
            DetectCase("base32 lower case", "jbswy3dp", BASE32, 80, listOf(SHAPE, STRUCTURE, TEXT), "Hello"),
            DetectCase("hex lower", "48656c6c6f20576f726c64", HEX, 90, listOf(SHAPE, STRUCTURE, LENGTH, TEXT), "Hello World"),
            DetectCase("hex upper", "48656C6C6F20576F726C64", HEX, 90, listOf(SHAPE, STRUCTURE, LENGTH, TEXT), "Hello World"),
            DetectCase("hex digits only", "4869", HEX, 35, listOf(SHAPE, STRUCTURE, SHORT, PLAIN_WORD, TEXT), "Hi"),
            DetectCase("hex mostly text", "4f6b617901", HEX, 65, listOf(SHAPE, STRUCTURE, MOSTLY_TEXT), "Okay\u0001")
        )

        @JvmStatic
        fun markerFamilyCases(): List<DetectCase> = listOf(
            DetectCase("url two escapes", "Hello%20World%21", URL_PERCENT, 90, listOf(SHAPE, STRUCTURE, MARKERS, TEXT), "Hello World!"),
            DetectCase("url one escape", "a%2Fb", URL_PERCENT, 80, listOf(SHAPE, STRUCTURE, TEXT), "a/b"),
            DetectCase("url with raw space", "a b%21", URL_PERCENT, 65, listOf(SHAPE, TEXT), "a b!"),
            DetectCase("url non-ascii input", "caf\u00e9%20au%20lait", URL_PERCENT, 90, listOf(SHAPE, STRUCTURE, MARKERS, TEXT), "caf\u00e9 au lait"),
            DetectCase("url utf-8 escapes", "%E2%9C%93%20ok", URL_PERCENT, 90, listOf(SHAPE, STRUCTURE, MARKERS, TEXT), "\u2713 ok"),
            DetectCase("html named", "&lt;b&gt;bold&lt;/b&gt;", HTML_ENTITY, 90, listOf(SHAPE, STRUCTURE, MARKERS, TEXT), "<b>bold</b>"),
            DetectCase("html decimal", "&#72;&#105;", HTML_ENTITY, 90, listOf(SHAPE, STRUCTURE, MARKERS, TEXT), "Hi"),
            DetectCase("html hexadecimal", "&#x48;&#x69;", HTML_ENTITY, 90, listOf(SHAPE, STRUCTURE, MARKERS, TEXT), "Hi"),
            DetectCase("html single named", "caf&eacute;", HTML_ENTITY, 80, listOf(SHAPE, STRUCTURE, TEXT), "caf\u00e9"),
            DetectCase("html with unknown entity", "&bogus; &amp;", HTML_ENTITY, 65, listOf(SHAPE, TEXT), "&bogus; &"),
            DetectCase("unicode two escapes", "\\u0048\\u0069 there", UNICODE_ESCAPE, 90, listOf(SHAPE, STRUCTURE, MARKERS, TEXT), "Hi there"),
            DetectCase("unicode one escape", "caf\\u00e9", UNICODE_ESCAPE, 80, listOf(SHAPE, STRUCTURE, TEXT), "caf\u00e9"),
            DetectCase("unicode with stray backslash", "a\\\\b\\u0041", UNICODE_ESCAPE, 65, listOf(SHAPE, TEXT), "a\\\\bA")
        )

        @JvmStatic
        fun rankingCases(): List<RankCase> = listOf(
            RankCase("hex lower beats base64", "48656c6c6f20576f726c64", listOf(HEX to 90, BASE64 to 45)),
            RankCase("hex upper beats base64", "48656C6C6F20576F726C64", listOf(HEX to 90, BASE64 to 45)),
            RankCase("base32 beats base64", "JBSWY3DP", listOf(BASE32 to 80, BASE64 to 50)),
            RankCase("lower base32 beats base64", "jbswy3dp", listOf(BASE32 to 80, BASE64 to 50)),
            RankCase("short hex beats base64 at threshold", "4869", listOf(HEX to 35, BASE64 to 30)),
            RankCase("binary base64 beats mostly-text hex", "12345678", listOf(BASE64 to 50, HEX to 40)),
            RankCase("three-way tie follows scheme order", "ABCD2345", listOf(BASE64 to 50, BASE32 to 50, HEX to 50)),
            RankCase("only base64 reaches threshold", "1234", listOf(BASE64 to 30)),
            RankCase("nested hex beats base64", FOUR_LAYERS, listOf(HEX to 100, BASE64 to 60)),
            RankCase(
                "nested hex of html beats base64",
                layered("<b>hi</b>", EncodingScheme.HTML_ENTITIES, EncodingScheme.BASE64, EncodingScheme.HEX),
                listOf(HEX to 100, BASE64 to 60)
            )
        )

        @JvmStatic
        fun negativeCases(): List<NegativeCase> = listOf(
            NegativeCase("deadbeef", 25),
            NegativeCase("test", 5),
            NegativeCase("password", 25),
            NegativeCase("cafe", 5),
            NegativeCase("abcd", 5),
            NegativeCase("decade", 5),
            NegativeCase("facade", 5),
            NegativeCase("AAAAAAAA", 25),
            NegativeCase("hello world", 0),
            NegativeCase("The quick brown fox jumps over the lazy dog", 5),
            NegativeCase("JbSwY3dPEBLW64TMMQ======", null),
            NegativeCase("Hi", null),
            NegativeCase("100% sure", null),
            NegativeCase("Tom & Jerry", null)
        )

        @JvmStatic
        fun mixedCaseBase32Cases(): List<CasePair> = listOf(
            CasePair("JBSWY3DP", "JbSWY3DP"),
            CasePair("jbswy3dp", "jbSWY3DP"),
            CasePair("JBSWY3DPEBLW64TMMQ======", "JbSwY3dPEBLW64TMMQ======")
        )

        @JvmStatic
        fun peelCases(): List<PeelCase> = listOf(
            PeelCase(
                "two base64 layers", "U0dWc2JHOGdWMjl5YkdRaA==", true, 10, listOf(BASE64, BASE64),
                MagicDecoderStop.NO_CANDIDATE, "Hello World!", false, null, emptyList()
            ),
            PeelCase(
                "base64 url base64", THREE_LAYERS, true, 10, listOf(BASE64, URL_PERCENT, BASE64),
                MagicDecoderStop.NO_CANDIDATE, "Hello World", false, null, emptyList()
            ),
            PeelCase(
                "hex base64 html",
                layered("<b>hi</b>", EncodingScheme.HTML_ENTITIES, EncodingScheme.BASE64, EncodingScheme.HEX),
                true, 10, listOf(HEX, BASE64, HTML_ENTITY), MagicDecoderStop.NO_CANDIDATE, "<b>hi</b>", false, null, emptyList()
            ),
            PeelCase(
                "hex base32 base64 url", FOUR_LAYERS, true, 10, listOf(HEX, BASE32, BASE64, URL_PERCENT),
                MagicDecoderStop.NO_CANDIDATE, "a b&c", false, null, emptyList()
            ),
            PeelCase(
                "base64 unicode", layered("caf\u00e9 \u2713", EncodingScheme.UNICODE_ESCAPE, EncodingScheme.BASE64), true, 10,
                listOf(BASE64, UNICODE_ESCAPE), MagicDecoderStop.NO_CANDIDATE, "caf\u00e9 \u2713", false, null, emptyList()
            ),
            PeelCase(
                "inner layer below peel threshold", "NDg2OQ==", true, 10, listOf(BASE64),
                MagicDecoderStop.NO_CANDIDATE, "4869", false, null, emptyList()
            ),
            PeelCase(
                "binary inner layer", "QUJDRDIzNDU=", true, 10, listOf(BASE64, BASE64),
                MagicDecoderStop.BINARY, BIN_6, true, null, listOf(binaryWarning(6, BIN_6))
            ),
            PeelCase(
                "binary first layer", "ABCD2345", true, 10, listOf(BASE64),
                MagicDecoderStop.BINARY, BIN_6, true, null, listOf(binaryWarning(6, BIN_6))
            ),
            PeelCase(
                "limit one of four", FOUR_LAYERS, true, 1, listOf(HEX), MagicDecoderStop.LIMIT,
                layered("a b&c", EncodingScheme.URL_PERCENT, EncodingScheme.BASE64, EncodingScheme.BASE32), false,
                BASE32 to 100, listOf(limitWarning(1), rerunWarning(BASE32, 100))
            ),
            PeelCase(
                "limit two of four", FOUR_LAYERS, true, 2, listOf(HEX, BASE32), MagicDecoderStop.LIMIT,
                "YSUyMGIlMjZj", false, BASE64 to 65, listOf(limitWarning(2), rerunWarning(BASE64, 65))
            ),
            PeelCase(
                "limit three of four", FOUR_LAYERS, true, 3, listOf(HEX, BASE32, BASE64), MagicDecoderStop.LIMIT,
                "a%20b%26c", false, URL_PERCENT to 90, listOf(limitWarning(3), rerunWarning(URL_PERCENT, 90))
            ),
            PeelCase(
                "limit equal to depth", FOUR_LAYERS, true, 4, listOf(HEX, BASE32, BASE64, URL_PERCENT),
                MagicDecoderStop.NO_CANDIDATE, "a b&c", false, null, emptyList()
            ),
            PeelCase(
                "limit two of three", THREE_LAYERS, true, 2, listOf(BASE64, URL_PERCENT), MagicDecoderStop.LIMIT,
                "SGVsbG8gV29ybGQ=", false, BASE64 to 90, listOf(limitWarning(2), rerunWarning(BASE64, 90))
            ),
            PeelCase(
                "peel off applies one layer", FOUR_LAYERS, false, 10, listOf(HEX), MagicDecoderStop.SINGLE,
                layered("a b&c", EncodingScheme.URL_PERCENT, EncodingScheme.BASE64, EncodingScheme.BASE32), false,
                BASE32 to 100, listOf(rerunWarning(BASE32, 100))
            ),
            PeelCase(
                "peel off binary", "ABCD2345", false, 10, listOf(BASE64), MagicDecoderStop.SINGLE,
                BIN_6, true, null, listOf(binaryWarning(6, BIN_6))
            )
        )

        @JvmStatic
        fun forcedFailureCases(): List<ForcedFailureCase> = listOf(
            ForcedFailureCase("hex odd length", "abc", HEX),
            ForcedFailureCase("hex non digit", "hello!", HEX),
            ForcedFailureCase("base64 invalid character", "SGVsbG8@", BASE64),
            ForcedFailureCase("base64 too short", "SGV", BASE64),
            ForcedFailureCase("base64 three padding", "SGVsbG8===", BASE64),
            ForcedFailureCase("base64url without url characters", "SGVsbG8gV29ybGQ=", BASE64URL),
            ForcedFailureCase("base32 mixed case", "JbSwY3dP", BASE32),
            ForcedFailureCase("base32 misaligned padding", "JBSWY3DP=", BASE32),
            ForcedFailureCase("base32 digit outside alphabet", "JBSWY1DP", BASE32),
            ForcedFailureCase("url without escapes", "100% sure", URL_PERCENT),
            ForcedFailureCase("html bare ampersand", "Tom & Jerry", HTML_ENTITY),
            ForcedFailureCase("html unknown entity only", "&bogus;", HTML_ENTITY),
            ForcedFailureCase("unicode without escapes", "plain text", UNICODE_ESCAPE),
            ForcedFailureCase("unicode truncated escape", "\\u12", UNICODE_ESCAPE)
        )

        @JvmStatic
        fun forcedSuccessCases(): List<ForcedCase> = listOf(
            ForcedCase(
                "base32 on password is low confidence", "password", BASE32, 25, MagicDecoderTool.PLAIN_TEXT, 0,
                "x%+:#", false, listOf(lowWarning(BASE32, 25))
            ),
            ForcedCase(
                "base64 on deadbeef is low confidence binary", "deadbeef", BASE64, 25, MagicDecoderTool.PLAIN_TEXT, 0,
                "75e69d6de79f", true, listOf(lowWarning(BASE64, 25), binaryWarning(6, "75e69d6de79f"))
            ),
            ForcedCase(
                "base64 on test is low confidence binary", "test", BASE64, 5, MagicDecoderTool.PLAIN_TEXT, 0,
                "b5eb2d", true, listOf(lowWarning(BASE64, 5), binaryWarning(3, "b5eb2d"))
            ),
            ForcedCase(
                "base32 on test scores zero", "test", BASE32, 0, MagicDecoderTool.PLAIN_TEXT, 0,
                "9925", true, listOf(lowWarning(BASE32, 0), binaryWarning(2, "9925"))
            ),
            ForcedCase("hex on digits matches auto", "4869", HEX, 35, "HEX", 35, "Hi", false, emptyList()),
            ForcedCase(
                "base64 at threshold has no low warning", "4869", BASE64, 30, "HEX", 35,
                "e3cebd", true, listOf(binaryWarning(3, "e3cebd"))
            ),
            ForcedCase(
                "base64 under base32", "JBSWY3DP", BASE64, 50, "BASE32", 80,
                "2414966370cf", true, listOf(binaryWarning(6, "2414966370cf"))
            ),
            ForcedCase("hex under base64 with a control character", "12345678", HEX, 40, "BASE64", 50, "12345678", true, emptyList())
        )

        @JvmStatic
        fun determinismInputs(): List<String> = listOf(
            "SGVsbG8gV29ybGQ=", "ABCD2345", "QUJDRDIzNDU=", FOUR_LAYERS, THREE_LAYERS, "&lt;b&gt;", "password"
        )
    }
}
