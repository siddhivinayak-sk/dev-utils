package com.sk.devutils.util.inspect

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.security.MessageDigest
import java.util.Base64
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.digests.Blake2bDigest
import org.bouncycastle.crypto.digests.RIPEMD160Digest
import org.bouncycastle.crypto.digests.SHAKEDigest
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class HashGeneratorCasesTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("sha2Cases")
    fun sha1AndSha2MatchPublishedVectors(case: DigestCase) {
        assertDigest(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("sha3Cases")
    fun sha3MatchesPublishedVectors(case: DigestCase) {
        assertDigest(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("otherFamilyCases")
    fun mdRipemdAndBlakeMatchPublishedVectors(case: DigestCase) {
        assertDigest(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("xofCases")
    fun xofOutputHasTheRequestedLengthAndSharesItsPrefix(case: XofCase) {
        val options = mapOf(HashGeneratorTool.ALGORITHMS to case.algorithm)
        val result = tool.run(request(EMPTY, options + (HashGeneratorTool.OUTPUT_LENGTH to case.length.toString())))
        val value = text(result)
        assertEquals(case.length * 2, value.length)
        assertEquals(case.length.toString(), result.details[HashGeneratorTool.DETAIL_OUTPUT_LENGTH])
        assertEquals(hex(shake(case.strength, EMPTY, case.length)), value)
        val known = minOf(value.length, case.published.length)
        assertEquals(case.published.take(known), value.take(known))
        val longer = text(tool.run(request(EMPTY, options + (HashGeneratorTool.OUTPUT_LENGTH to "128"))))
        assertTrue(longer.startsWith(value))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validLengthCases")
    fun outputLengthWithinBoundsIsAccepted(case: LengthCase) {
        val request = request(EMPTY, shakeOptions(case.raw))
        assertTrue(tool.validate(request).isEmpty())
        val result = tool.run(request)
        assertEquals(case.expectedBytes * 2, text(result).length)
        assertEquals(case.expectedBytes.toString(), result.details[HashGeneratorTool.DETAIL_OUTPUT_LENGTH])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidLengthCases")
    fun outputLengthOutOfRangeIsAFinding(case: LengthCase) {
        val request = request(EMPTY, shakeOptions(case.raw))
        val finding = tool.validate(request).single()
        assertEquals(HashGeneratorTool.OUTPUT_LENGTH, finding.optionKey)
        assertTrue(finding.allowedValues.single().contains("1024"))
        assertFailsWith<IllegalArgumentException> { tool.run(request) }
    }

    @Test
    fun outputLengthIsOnlyReportedForExtendableAlgorithms() {
        val digest = tool.run(request(ABC, mapOf(HashGeneratorTool.ALGORITHMS to "SHA-256")))
        assertNull(digest.details[HashGeneratorTool.DETAIL_OUTPUT_LENGTH])
        val mixed = tool.run(request(EMPTY, mapOf(HashGeneratorTool.ALGORITHMS to "SHA-256,SHAKE128,SHAKE256") + length(16)))
        assertEquals("16", mixed.details[HashGeneratorTool.DETAIL_OUTPUT_LENGTH])
        assertEquals(64, mixed.details.getValue(resultKey("SHA-256")).length)
        assertEquals(SHAKE128_EMPTY.take(32), mixed.details[resultKey("SHAKE128")])
        assertEquals(SHAKE256_EMPTY.take(32), mixed.details[resultKey("SHAKE256")])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("hmacCases")
    fun hmacMatchesRfc4231WithHexAndBase64Keys(case: HmacCase) {
        assertEquals(case.expected, hex(jdkMac(case)))
        val keys = mapOf("HEX" to HexFormat.of().formatHex(case.key), "BASE64" to Base64.getEncoder().encodeToString(case.key))
        for ((encoding, key) in keys) {
            assertHmac(case, encoding, key)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("printableHmacCases")
    fun hmacMatchesRfc4231WithPrintableUtf8Keys(case: HmacCase) {
        assertHmac(case, "UTF8", String(case.key, Charsets.UTF_8))
        assertHmac(case, "utf8", String(case.key, Charsets.UTF_8))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidKeyCases")
    fun keyInvalidInTheChosenEncodingIsReadAnotherWayWithAWarning(case: InvalidKeyCase) {
        val request = request(ABC, hmacOptions(case.key, case.encoding))
        assertEquals(emptyList(), tool.validate(request))
        val result = tool.run(request)
        assertTrue(text(result).isNotEmpty())
        assertTrue(result.warnings.any { it.contains("not valid") }, result.warnings.toString())
        val reading = com.sk.devutils.util.crypto.KeyTextReadings.of(case.key).first()
        val direct = tool.run(request(ABC, hmacOptions(case.key, if (reading.encoding.name == "RAW") "UTF8" else reading.encoding.name)))
        assertEquals(text(direct), text(result))
    }

    @Test
    fun hmacSkipsEveryAlgorithmWithoutAVariantWithAWarning() {
        val options = hmacOptions("Jefe", "UTF8") + (HashGeneratorTool.ALGORITHMS to "SHA3-224,SHA-256,BLAKE2B-512,SHAKE256")
        val result = tool.run(request(JEFE_DATA, options))
        assertEquals(HMAC_SHA256_JEFE, text(result))
        assertEquals(HashGeneratorTool.Mode.HMAC.name, result.details[HashGeneratorTool.DETAIL_MODE])
        assertEquals("HmacSHA256", result.details[HashGeneratorTool.DETAIL_ALGORITHMS])
        assertEquals("SHA3-224, BLAKE2B-512, SHAKE256", result.details[HashGeneratorTool.DETAIL_SKIPPED])
        listOf("SHA3-224", "BLAKE2B-512", "SHAKE256").forEach { skipped ->
            assertTrue(result.warnings.any { skipped in it }, skipped)
        }
        val unavailable = options + (HashGeneratorTool.ALGORITHMS to "SHA3-224,RIPEMD-160")
        val finding = tool.validate(request(JEFE_DATA, unavailable)).single()
        assertEquals(HashGeneratorTool.ALGORITHMS, finding.optionKey)
        assertEquals(tool.hmacAlgorithmIds, finding.allowedValues)
        assertFailsWith<IllegalArgumentException> { tool.run(request(JEFE_DATA, unavailable)) }
        val variants = listOf("MD5", "SHA-1", "SHA-224", "SHA-256", "SHA-384", "SHA-512", "SHA-512/256", "SHA3-256")
        assertTrue(tool.hmacAlgorithmIds.containsAll(variants))
        assertTrue(listOf("SHA3-224", "SHAKE128", "BLAKE2B-512").none { it in tool.hmacAlgorithmIds })
    }

    @Test
    fun hmacOverSeveralDigestsListsEachVariant() {
        val options = hmacOptions("Jefe", "UTF8") + (HashGeneratorTool.ALGORITHMS to "sha-512,SHA-224 ;SHA-384 sha-256")
        val result = tool.run(request(JEFE_DATA, options))
        val expected = listOf("HmacSHA512", "HmacSHA224", "HmacSHA384", "HmacSHA256")
            .zip(listOf(HMAC_SHA512_JEFE, HMAC_SHA224_JEFE, HMAC_SHA384_JEFE, HMAC_SHA256_JEFE))
        assertEquals(expected.joinToString("\n") { (label, value) -> label + HashGeneratorTool.LABEL_GAP + value }, text(result))
        assertEquals("HmacSHA512, HmacSHA224, HmacSHA384, HmacSHA256", result.details[HashGeneratorTool.DETAIL_ALGORITHMS])
        expected.forEach { (label, value) -> assertEquals(value, result.details[resultKey(label)]) }
        assertNull(result.details[HashGeneratorTool.DETAIL_SKIPPED])
    }

    @Test
    fun severalAlgorithmsKeepTheirOrderAndArePaddedToTheWidestLabel() {
        val result = tool.run(request(ABC, mapOf(HashGeneratorTool.ALGORITHMS to "SHA-1, md5 ;sha3-256  ripemd-160")))
        val expected = listOf("SHA-1" to SHA1_ABC, "MD5" to MD5_ABC, "SHA3-256" to SHA3_256_ABC, "RIPEMD-160" to RIPEMD160_ABC)
        val lines = expected.joinToString("\n") { (label, value) -> label.padEnd(10) + HashGeneratorTool.LABEL_GAP + value }
        assertEquals(lines, text(result))
        assertEquals(SyntaxStyle.NONE, result.outputSyntax)
        assertEquals(expected.joinToString(", ") { it.first }, result.details[HashGeneratorTool.DETAIL_ALGORITHMS])
        assertEquals(expected, (result.preview as PreviewModel.KeyValueTable).rows)
        expected.forEach { (label, value) -> assertEquals(value, result.details[resultKey(label)]) }
        assertEquals(HashGeneratorTool.Mode.DIGEST.name, result.details[HashGeneratorTool.DETAIL_MODE])
    }

    @Test
    fun duplicateAndDifferentlyCasedNamesAreComputedOnce() {
        val single = tool.run(request(ABC, mapOf(HashGeneratorTool.ALGORITHMS to "sha-256,SHA-256 , Sha-256")))
        assertEquals(SHA256_ABC, text(single))
        assertEquals(SyntaxStyle.PLAIN_HEX, single.outputSyntax)
        assertEquals("SHA-256", single.details[HashGeneratorTool.DETAIL_ALGORITHMS])
        val pair = tool.run(request(ABC, mapOf(HashGeneratorTool.ALGORITHMS to "MD5,sha-1,md5,SHA-1")))
        assertEquals("MD5  " + HashGeneratorTool.LABEL_GAP + MD5_ABC + "\nSHA-1" + HashGeneratorTool.LABEL_GAP + SHA1_ABC, text(pair))
    }

    @Test
    fun unknownOrMissingAlgorithmNamesAreFindings() {
        val unknown = request(ABC, mapOf(HashGeneratorTool.ALGORITHMS to "SHA-256, nope ,SHA-999"))
        val finding = tool.validate(unknown).single()
        assertEquals(HashGeneratorTool.ALGORITHMS, finding.optionKey)
        assertTrue("nope, SHA-999" in finding.reason, finding.reason)
        assertTrue("SHA-256" !in finding.reason.substringAfter(":"), finding.reason)
        assertEquals(tool.algorithmIds, finding.allowedValues)
        assertFailsWith<IllegalArgumentException> { tool.run(unknown) }
        val missing = tool.validate(request(ABC, mapOf(HashGeneratorTool.ALGORITHMS to " , ;"))).single()
        assertEquals(HashGeneratorTool.ALGORITHMS, missing.optionKey)
        assertEquals(tool.algorithmIds, missing.allowedValues)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("representationAlgorithms")
    fun representationsEncodeTheSameDigestBytes(algorithm: String) {
        val options = mapOf(HashGeneratorTool.ALGORITHMS to algorithm)
        val lower = tool.run(request(ABC, options))
        val upper = tool.run(request(ABC, options + (HashGeneratorTool.REPRESENTATION to "hex_upper")))
        val base64 = tool.run(request(ABC, options + (HashGeneratorTool.REPRESENTATION to "BASE64")))
        assertTrue(text(lower).matches(Regex("[0-9a-f]+")), text(lower))
        assertEquals(text(lower).uppercase(), text(upper))
        assertEquals(text(lower), hex(Base64.getDecoder().decode(text(base64))))
        assertEquals(SyntaxStyle.PLAIN_HEX, upper.outputSyntax)
        assertEquals(SyntaxStyle.BASE64, base64.outputSyntax)
        assertEquals("HEX_UPPER", upper.details[HashGeneratorTool.DETAIL_REPRESENTATION])
        assertEquals("BASE64", base64.details[HashGeneratorTool.DETAIL_REPRESENTATION])
    }

    @Test
    fun representationAppliesToEveryLineOfAMultiAlgorithmResult() {
        val options = mapOf(HashGeneratorTool.ALGORITHMS to "MD5,SHA-256", HashGeneratorTool.REPRESENTATION to "BASE64")
        val result = tool.run(request(ABC, options))
        val md5 = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(MD5_ABC))
        val sha256 = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(SHA256_ABC))
        assertEquals("MD5    " + HashGeneratorTool.LABEL_GAP + md5 + "\nSHA-256" + HashGeneratorTool.LABEL_GAP + sha256, text(result))
        assertEquals(SyntaxStyle.NONE, result.outputSyntax)
        val upper = tool.run(request(ABC, options + (HashGeneratorTool.REPRESENTATION to "HEX_UPPER")))
        assertEquals(MD5_ABC.uppercase(), upper.details[resultKey("MD5")])
        assertEquals(SHA256_ABC.uppercase(), upper.details[resultKey("SHA-256")])
    }

    private fun assertDigest(case: DigestCase) {
        val input = case.input.toByteArray(Charsets.UTF_8)
        assertEquals(case.expected, hex(case.reference(input)), "reference")
        val result = tool.run(request(input, mapOf(HashGeneratorTool.ALGORITHMS to case.algorithm)))
        assertEquals(case.expected, text(result))
        assertEquals(case.expected, result.details[resultKey(case.algorithm)])
    }

    private fun assertHmac(case: HmacCase, encoding: String, key: String) {
        val request = request(case.data, hmacOptions(key, encoding) + (HashGeneratorTool.ALGORITHMS to case.digest))
        assertTrue(tool.validate(request).isEmpty(), encoding)
        val result = tool.run(request)
        assertEquals(case.expected, text(result), encoding)
        assertEquals(case.expected, result.details[resultKey(case.macId)], encoding)
        assertEquals(case.macId, result.details[HashGeneratorTool.DETAIL_ALGORITHMS])
    }

    private fun jdkMac(case: HmacCase): ByteArray =
        Mac.getInstance(case.macId).apply { init(SecretKeySpec(case.key, case.macId)) }.doFinal(case.data)

    private fun shakeOptions(raw: String): Map<String, String> =
        mapOf(HashGeneratorTool.ALGORITHMS to "SHAKE256", HashGeneratorTool.OUTPUT_LENGTH to raw)

    private fun length(bytes: Int): Map<String, String> = mapOf(HashGeneratorTool.OUTPUT_LENGTH to bytes.toString())

    private fun hmacOptions(key: String, encoding: String): Map<String, String> = mapOf(
        HashGeneratorTool.HMAC to "true",
        HashGeneratorTool.KEY to key,
        HashGeneratorTool.KEY_ENCODING to encoding
    )

    private fun resultKey(label: String): String = HashGeneratorTool.DETAIL_RESULT_PREFIX + label

    private fun request(input: String, options: Map<String, String>): UtilityRequest =
        request(input.toByteArray(Charsets.UTF_8), options)

    private fun request(input: ByteArray, options: Map<String, String>): UtilityRequest =
        UtilityRequest(input, null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun text(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    class DigestCase(
        val algorithm: String,
        private val label: String,
        val input: String,
        val expected: String,
        val reference: (ByteArray) -> ByteArray
    ) {
        override fun toString(): String = "$algorithm($label)"
    }

    data class XofCase(val algorithm: String, val strength: Int, val length: Int, val published: String)

    data class LengthCase(val raw: String, val expectedBytes: Int)

    class HmacCase(val number: Int, val digest: String, val key: ByteArray, val data: ByteArray, val expected: String) {
        val macId: String = "Hmac" + digest.replace("-", "")

        override fun toString(): String = "RFC 4231 case $number $macId"
    }

    data class InvalidKeyCase(val encoding: String, val key: String, val position: TextPosition)

    companion object {
        private const val EMPTY = ""
        private const val ABC = "abc"
        private const val LONG = "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"
        private const val JEFE_DATA = "what do ya want for nothing?"
        private const val SHA1_ABC = "a9993e364706816aba3e25717850c26c9cd0d89d"
        private const val SHA256_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        private const val SHA3_256_ABC = "3a985da74fe225b2045c172d6bd390bd855f086e3e9d525b46bfe24511431532"
        private const val MD5_ABC = "900150983cd24fb0d6963f7d28e17f72"
        private const val RIPEMD160_ABC = "8eb208f7e05d987a9b044a8e98c6b087f15a0bfc"
        private const val SHAKE128_EMPTY = "7f9c2ba4e88f827d616045507605853ed73b8093f6efbc88eb1a6eacfa66ef26"
        private const val SHAKE256_EMPTY = "46b9dd2b0ba88d13233b3feb743eeb243fcd52ea62b81b82b50c27646ed5762f" +
            "d75dc4ddd8c0f200cb05019d67b592f6fc821c49479ab48640292eacb3b7c4be"
        private const val HMAC_SHA224_JEFE = "a30e01098bc6dbbf45690f3a7e9e6d0f8bbea2a39e6148008fd05e44"
        private const val HMAC_SHA256_JEFE = "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
        private const val HMAC_SHA384_JEFE = "af45d2e376484031617f78d2b58a6b1b9c7ef464f5a01b47e42ec3736322445e" +
            "8e2240ca5e69e2c78b3239ecfab21649"
        private const val HMAC_SHA512_JEFE = "164b7a7bfcf819e2e395fbe73b56e0a387bd64222e831fd610270cd7ea250554" +
            "9758bf75c05a994a6d034f65f8f0e6fdcaeab1a34d4a6b4b636e070a38bce737"

        private val registry = OperationRegistry.createDefault()
        private val engine = ExecutionEngine(registry, 2)
        private val tool = HashGeneratorTool(registry, engine)

        @JvmStatic
        @AfterAll
        fun closeEngine() {
            engine.close()
        }

        private fun hex(bytes: ByteArray): String = HexFormat.of().formatHex(bytes)

        private fun jdk(name: String): (ByteArray) -> ByteArray = { MessageDigest.getInstance(name).digest(it) }

        private fun bc(factory: () -> Digest): (ByteArray) -> ByteArray = { input ->
            val digest = factory()
            digest.update(input, 0, input.size)
            ByteArray(digest.digestSize).also { digest.doFinal(it, 0) }
        }

        private fun shake(strength: Int, input: String, length: Int): ByteArray {
            val digest = SHAKEDigest(strength)
            val bytes = input.toByteArray(Charsets.UTF_8)
            digest.update(bytes, 0, bytes.size)
            return ByteArray(length).also { digest.doFinal(it, 0, length) }
        }

        private fun vectors(algorithm: String, empty: String, abc: String, long: String): List<DigestCase> = listOf(
            DigestCase(algorithm, "empty", EMPTY, empty, jdk(algorithm)),
            DigestCase(algorithm, "abc", ABC, abc, jdk(algorithm)),
            DigestCase(algorithm, "448-bit", LONG, long, jdk(algorithm))
        )

        @JvmStatic
        fun sha2Cases(): List<DigestCase> = listOf(
            vectors(
                "SHA-1",
                "da39a3ee5e6b4b0d3255bfef95601890afd80709",
                SHA1_ABC,
                "84983e441c3bd26ebaae4aa1f95129e5e54670f1"
            ),
            vectors(
                "SHA-224",
                "d14a028c2a3a2bc9476102bb288234c415a2b01f828ea62ac5b3e42f",
                "23097d223405d8228642a477bda255b32aadbce4bda0b3f7e36c9da7",
                "75388b16512776cc5dba5da1fd890150b0c6455cb4f58b1952522525"
            ),
            vectors(
                "SHA-256",
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                SHA256_ABC,
                "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"
            ),
            vectors(
                "SHA-384",
                "38b060a751ac96384cd9327eb1b1e36a21fdb71114be07434c0cc7bf63f6e1da274edebfe76f65fbd51ad2f14898b95b",
                "cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7",
                "3391fdddfc8dc7393707a65b1b4709397cf8b1d162af05abfe8f450de5f36bc6b0455a8520bc4e6f5fe95b1fe3c8452b"
            ),
            vectors(
                "SHA-512",
                "cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce" +
                    "47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e",
                "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a" +
                    "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
                "204a8fc6dda82f0a0ced7beb8e08a41657c16ef468b228a8279be331a703c335" +
                    "96fd15c13b1b07f9aa1d3bea57789ca031ad85c7a71dd70354ec631238ca3445"
            ),
            vectors(
                "SHA-512/256",
                "c672b8d1ef56ed28ab87c3622c5114069bdd3ad7b8f9737498d0c01ecef0967a",
                "53048e2681941ef99b2e29b76b4c7dabe4c2d0c634fc6d46e0e2f13107e7af23",
                "bde8e1f9f19bb9fd3406c90ec6bc47bd36d8ada9f11880dbc8a22a7078b6a461"
            )
        ).flatten()

        @JvmStatic
        fun sha3Cases(): List<DigestCase> = listOf(
            vectors(
                "SHA3-224",
                "6b4e03423667dbb73b6e15454f0eb1abd4597f9a1b078e3f5b5a6bc7",
                "e642824c3f8cf24ad09234ee7d3c766fc9a3a5168d0c94ad73b46fdf",
                "8a24108b154ada21c9fd5574494479ba5c7e7ab76ef264ead0fcce33"
            ),
            vectors(
                "SHA3-256",
                "a7ffc6f8bf1ed76651c14756a061d662f580ff4de43b49fa82d80a4b80f8434a",
                SHA3_256_ABC,
                "41c0dba2a9d6240849100376a8235e2c82e1b9998a999e21db32dd97496d3376"
            ),
            vectors(
                "SHA3-384",
                "0c63a75b845e4f7d01107d852e4c2485c51a50aaaa94fc61995e71bbee983a2ac3713831264adb47fb6bd1e058d5f004",
                "ec01498288516fc926459f58e2c6ad8df9b473cb0fc08c2596da7cf0e49be4b298d88cea927ac7f539f1edf228376d25",
                "991c665755eb3a4b6bbdfb75c78a492e8c56a22c5c4d7e429bfdbc32b9d4ad5aa04a1f076e62fea19eef51acd0657c22"
            ),
            vectors(
                "SHA3-512",
                "a69f73cca23a9ac5c8b567dc185a756e97c982164fe25859e0d1dcc1475c80a6" +
                    "15b2123af1f5f94c11e3e9402c3ac558f500199d95b6d3e301758586281dcd26",
                "b751850b1a57168a5693cd924b6b096e08f621827444f70d884f5d0240d2712e" +
                    "10e116e9192af3c91a7ec57647e3934057340b4cf408d5a56592f8274eec53f0",
                "04a371e84ecfb5b8b77cb48610fca8182dd457ce6f326a0fd3d7ec2f1e91636d" +
                    "ee691fbe0c985302ba1b0d8dc78c086346b533b49c030d99a27daf1139d6e75e"
            )
        ).flatten()

        @JvmStatic
        fun otherFamilyCases(): List<DigestCase> = listOf(
            DigestCase("MD5", "abc", ABC, MD5_ABC, jdk("MD5")),
            DigestCase("RIPEMD-160", "abc", ABC, RIPEMD160_ABC, bc { RIPEMD160Digest() }),
            DigestCase(
                "BLAKE2B-512",
                "abc",
                ABC,
                "ba80a53f981c4d0d6a2797b69f12f6e94c212f14685ac4b74b12bb6fdbffa2d1" +
                    "7d87c5392aab792dc252d5de4533cc9518d38aa8dbf1925ab92386edd4009923",
                bc { Blake2bDigest(512) }
            )
        )

        @JvmStatic
        fun xofCases(): List<XofCase> = listOf(1, 16, 32, 64, 128).flatMap { length ->
            listOf(XofCase("SHAKE128", 128, length, SHAKE128_EMPTY), XofCase("SHAKE256", 256, length, SHAKE256_EMPTY))
        }

        @JvmStatic
        fun validLengthCases(): List<LengthCase> = listOf(
            LengthCase("1", 1),
            LengthCase("1024", 1024),
            LengthCase(" 48 ", 48),
            LengthCase("", 32)
        )

        @JvmStatic
        fun invalidLengthCases(): List<LengthCase> = listOf(
            LengthCase("0", 0),
            LengthCase("1025", 0),
            LengthCase("-8", 0),
            LengthCase("sixteen", 0),
            LengthCase("2.5", 0)
        )

        private val CASE_1_KEY = ByteArray(20) { 0x0b }
        private val CASE_2_KEY = "Jefe".toByteArray(Charsets.UTF_8)
        private val CASE_3_KEY = ByteArray(20) { 0xaa.toByte() }
        private val CASE_4_KEY = ByteArray(25) { (it + 1).toByte() }
        private val CASE_6_KEY = ByteArray(131) { 0xaa.toByte() }
        private val CASE_1_DATA = "Hi There".toByteArray(Charsets.UTF_8)
        private val CASE_2_DATA = JEFE_DATA.toByteArray(Charsets.UTF_8)
        private val CASE_3_DATA = ByteArray(50) { 0xdd.toByte() }
        private val CASE_4_DATA = ByteArray(50) { 0xcd.toByte() }
        private val CASE_6_DATA = "Test Using Larger Than Block-Size Key - Hash Key First".toByteArray(Charsets.UTF_8)

        private fun rfc4231(number: Int, key: ByteArray, data: ByteArray, vararg expected: String): List<HmacCase> =
            listOf("SHA-224", "SHA-256", "SHA-384", "SHA-512").zip(expected).map { (digest, value) ->
                HmacCase(number, digest, key, data, value)
            }

        @JvmStatic
        fun hmacCases(): List<HmacCase> = listOf(
            rfc4231(
                1,
                CASE_1_KEY,
                CASE_1_DATA,
                "896fb1128abbdf196832107cd49df33f47b4b1169912ba4f53684b22",
                "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7",
                "afd03944d84895626b0825f4ab46907f15f9dadbe4101ec682aa034c7cebc59c" +
                    "faea9ea9076ede7f4af152e8b2fa9cb6",
                "87aa7cdea5ef619d4ff0b4241a1d6cb02379f4e2ce4ec2787ad0b30545e17cde" +
                    "daa833b7d6b8a702038b274eaea3f4e4be9d914eeb61f1702e696c203a126854"
            ),
            rfc4231(2, CASE_2_KEY, CASE_2_DATA, HMAC_SHA224_JEFE, HMAC_SHA256_JEFE, HMAC_SHA384_JEFE, HMAC_SHA512_JEFE),
            rfc4231(
                3,
                CASE_3_KEY,
                CASE_3_DATA,
                "7fb3cb3588c6c1f6ffa9694d7d6ad2649365b0c1f65d69d1ec8333ea",
                "773ea91e36800e46854db8ebd09181a72959098b3ef8c122d9635514ced565fe",
                "88062608d3e6ad8a0aa2ace014c8a86f0aa635d947ac9febe83ef4e55966144b" +
                    "2a5ab39dc13814b94e3ab6e101a34f27",
                "fa73b0089d56a284efb0f0756c890be9b1b5dbdd8ee81a3655f83e33b2279d39" +
                    "bf3e848279a722c806b485a47e67c807b946a337bee8942674278859e13292fb"
            ),
            rfc4231(
                4,
                CASE_4_KEY,
                CASE_4_DATA,
                "6c11506874013cac6a2abc1bb382627cec6a90d86efc012de7afec5a",
                "82558a389a443c0ea4cc819899f2083a85f0faa3e578f8077a2e3ff46729665b",
                "3e8a69b7783c25851933ab6290af6ca77a9981480850009cc5577c6e1f573b4e" +
                    "6801dd23c4a7d679ccf8a386c674cffb",
                "b0ba465637458c6990e5a8c5f61d4af7e576d97ff94b872de76f8050361ee3db" +
                    "a91ca5c11aa25eb4d679275cc5788063a5f19741120c4f2de2adebeb10a298dd"
            ),
            rfc4231(
                6,
                CASE_6_KEY,
                CASE_6_DATA,
                "95e9a0db962095adaebe9b2d6f0dbce2d499f112f2d2b7273fa6870e",
                "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54",
                "4ece084485813e9088d2c63a041bc5b44f9ef1012a2b588f3cd11f05033ac4c6" +
                    "0c2ef6ab4030fe8296248df163f44952",
                "80b24263c7c1a3ebb71493c1dd7be8b49b46d1f41b4aeec1121b013783f8f352" +
                    "6b56d037e05f2598bd0fd2215d6a1e5295e64f73f63f0aec8b915a985d786598"
            )
        ).flatten()

        @JvmStatic
        fun printableHmacCases(): List<HmacCase> =
            hmacCases().filter { case -> case.key.all { it in 0x20..0x7e } }

        @JvmStatic
        fun invalidKeyCases(): List<InvalidKeyCase> = listOf(
            InvalidKeyCase("HEX", "zz", TextPosition(1, 1)),
            InvalidKeyCase("HEX", "4a6g", TextPosition(1, 4)),
            InvalidKeyCase("HEX", "4a656", TextPosition(1, 5)),
            InvalidKeyCase("HEX", "4a 65\n6x", TextPosition(2, 2)),
            InvalidKeyCase("BASE64", "SmVm*Q==", TextPosition(1, 5)),
            InvalidKeyCase("BASE64", "SmVmZQ==Zg", TextPosition(1, 9)),
            InvalidKeyCase("BASE64", "Sm\nV!mZQ", TextPosition(2, 2))
        )

        @JvmStatic
        fun representationAlgorithms(): List<String> =
            listOf("MD5", "SHA-1", "SHA-256", "SHA-512", "SHA3-384", "BLAKE2B-512", "RIPEMD-160", "SHAKE256")
    }
}
