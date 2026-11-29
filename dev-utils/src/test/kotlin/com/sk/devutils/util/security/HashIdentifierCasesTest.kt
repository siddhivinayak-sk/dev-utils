package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.analysis.HashIdentifier
import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.inspect.HashGeneratorTool
import com.sk.devutils.util.security.HashIdentifierTool.Encoding
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.security.MessageDigest
import java.util.Base64
import java.util.HexFormat
import java.util.zip.Adler32
import java.util.zip.CRC32
import java.util.zip.Checksum
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.OpenBSDBCrypt
import org.bouncycastle.crypto.generators.SCrypt
import org.bouncycastle.crypto.params.Argon2Parameters
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class HashIdentifierCasesTest {

    private val tool = HashIdentifierTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("rankingCases")
    fun expectedAlgorithmIsRankedAtItsCryptoCorePosition(case: RankingCase) {
        val result = run(tool, case.digest)
        val core = HashIdentifier.identify(case.digest).candidates
        val names = result.details.getValue("candidates").split(", ")
        assertEquals(core.map { it.name }, names)
        assertEquals(core.map { it.confidence }.sortedDescending(), core.map { it.confidence })
        assertEquals(case.rank, names.indexOf(case.expected), names.toString())
        assertEquals(case.top, result.details["topCandidate"])
        assertEquals(core.size.toString(), result.details["candidateCount"])
        assertEquals(case.bits.toString(), result.details["bitLength"])
        assertEquals(Encoding.HEX_LOWER.name, result.details["encoding"])
        assertEquals("1", result.details["identifiedCount"])
        assertTrue(result.warnings.isEmpty())
        val output = text(result)
        assertTrue(output.contains("${case.rank + 1}. ${case.expected} [${case.group}] - "), output)
        assertTrue(output.contains("1. ${case.top} ["), output)
        val table = assertIs<PreviewModel.KeyValueTable>(result.preview)
        assertTrue(table.rows.any { it.first == "${case.rank + 1}. ${case.expected}" }, table.rows.toString())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("encodingCases")
    fun bitLengthAndEncodingAreReportedForEachRepresentation(case: EncodingCase) {
        val result = run(tool, case.value)
        assertEquals(case.encoding.name, result.details["encoding"])
        assertEquals(case.bits, result.details["bitLength"])
        assertEquals(case.top, result.details["topCandidate"])
        assertNull(result.details["formatPrefix"])
        val output = text(result)
        assertTrue(output.contains("Encoding: ${encodingLabel(case.encoding)}"), output)
        assertTrue(output.contains("Bit length: ${bitLabel(case.bits)}"), output)
        val table = assertIs<PreviewModel.KeyValueTable>(result.preview)
        assertTrue(table.rows.contains("Encoding" to encodingLabel(case.encoding)), table.rows.toString())
        assertTrue(table.rows.contains("Bit length" to bitLabel(case.bits)), table.rows.toString())
        assertEquals(case.top == NONE, result.warnings.isNotEmpty())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("structuredCases")
    fun structuredFormatsReportPrefixAndNoBitLength(case: StructuredCase) {
        val result = run(tool, case.value)
        assertEquals(case.encoding.name, result.details["encoding"])
        assertEquals(case.prefix, result.details["formatPrefix"])
        assertEquals("n/a", result.details["bitLength"])
        assertEquals(case.top, result.details["topCandidate"])
        assertEquals(case.top, result.details["candidates"])
        assertEquals(listOf(case.top), HashIdentifier.identify(case.value).candidates.map { it.name })
        assertNull(result.details["hashGeneratorAlgorithm"])
        assertTrue(result.warnings.isEmpty())
        val output = text(result)
        assertTrue(output.contains("Format prefix: ${case.prefix}"), output)
        assertTrue(output.contains("Bit length: Not applicable"), output)
        assertTrue(output.contains("1. ${case.top} [Encoded format] - "), output)
        val table = assertIs<PreviewModel.KeyValueTable>(result.preview)
        assertTrue(table.rows.contains("Format prefix" to case.prefix), table.rows.toString())
        assertTrue(table.rows.contains("Encoding" to encodingLabel(case.encoding)), table.rows.toString())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("generatorCases")
    fun topCandidatesMapToHashGeneratorAlgorithms(case: GeneratorCase) {
        val subject = case.ids?.let { HashIdentifierTool(it) } ?: tool
        val result = run(subject, case.value)
        val joined = case.expected.joinToString(", ")
        assertEquals(case.expected.firstOrNull(), result.details["hashGeneratorAlgorithm"])
        assertEquals(joined.ifEmpty { null }, result.details["hashGeneratorAlgorithms"])
        val options = HashIdentifierTool.hashGeneratorOptions(result.details)
        val expectedOptions = if (case.expected.isEmpty()) emptyMap() else mapOf(HashGeneratorTool.ALGORITHMS to joined)
        assertEquals(expectedOptions, options)
        assertTrue(case.expected.all { it in subject.hashGeneratorAlgorithmIds }, subject.hashGeneratorAlgorithmIds.toString())
        val output = text(result)
        val generatorLine = "Hash Generator algorithm: ${case.expected.firstOrNull()}"
        assertEquals(case.expected.isNotEmpty(), output.contains(generatorLine), output)
        val table = assertIs<PreviewModel.KeyValueTable>(result.preview)
        assertEquals(case.expected.firstOrNull(), table.rows.firstOrNull { it.first == "Hash Generator algorithm" }?.second)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("multiLineCases")
    fun eachNonBlankTrimmedLineIsIdentifiedIndividually(case: MultiLineCase) {
        val result = run(tool, case.input)
        val count = case.digests.size
        assertEquals(count.toString(), result.details["lineCount"])
        assertEquals(case.tops.count { it != NONE }.toString(), result.details["identifiedCount"])
        assertEquals(case.digests.first(), result.details["digest"])
        assertEquals(case.tops.first(), result.details["topCandidate"])
        val unmatched = case.tops.indices.filter { case.tops[it] == NONE }.map { it + 1 }
        if (count == 1) {
            assertNull(result.details["line.1.digest"])
            assertIs<PreviewModel.KeyValueTable>(result.preview)
            assertEquals(unmatched.map { Messages.text("$KEY.warning.noMatch") }, result.warnings)
            return
        }
        case.digests.forEachIndexed { index, digest ->
            val single = run(tool, digest).details
            LINE_KEYS.forEach { key ->
                assertEquals(single[key], result.details["line.${index + 1}.$key"], "line ${index + 1} $key")
            }
            assertEquals(case.tops[index], result.details["line.${index + 1}.topCandidate"])
        }
        assertEquals(unmatched.map { Messages.text("$KEY.warning.noMatchLine", it.toString()) }, result.warnings)
        val groups = assertIs<PreviewModel.GroupedLists>(result.preview).groups
        assertEquals(count, groups.size)
        groups.keys.forEachIndexed { index, label ->
            assertTrue(label.startsWith("Line ${index + 1}: ${case.digests[index].take(32)}"), label)
        }
        val output = text(result)
        case.digests.forEachIndexed { index, digest -> assertTrue(output.contains("Line ${index + 1}: $digest"), output) }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("noMatchCases")
    fun unmatchedShapesReportNoAlgorithmWithRemediation(case: NoMatchCase) {
        assertTrue(tool.validate(request(case.value)).isEmpty())
        val result = run(tool, case.value)
        assertTrue(HashIdentifier.identify(case.value).candidates.isEmpty())
        assertEquals(NONE, result.details["topCandidate"])
        assertEquals("0", result.details["candidateCount"])
        assertEquals("", result.details["candidates"])
        assertEquals("0", result.details["identifiedCount"])
        assertEquals(case.encoding.name, result.details["encoding"])
        assertEquals(case.bits, result.details["bitLength"])
        assertNull(result.details["formatPrefix"])
        assertNull(result.details["hashGeneratorAlgorithm"])
        assertEquals(emptyMap(), HashIdentifierTool.hashGeneratorOptions(result.details))
        val warning = result.warnings.single()
        assertEquals(Messages.text("$KEY.warning.noMatch"), warning)
        assertTrue(warning.contains("Check that the value is complete and not truncated"), warning)
        assertTrue(text(result).contains("No algorithm identified."))
        val table = assertIs<PreviewModel.KeyValueTable>(result.preview)
        assertTrue(table.rows.contains("Result" to "No algorithm identified."), table.rows.toString())
        assertFalse(table.rows.any { it.first == "Format prefix" })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("emptyCases")
    fun blankInputYieldsTheEmptyInputFinding(case: EmptyCase) {
        val expected = Messages.text("$KEY.input.empty")
        val finding = tool.validate(request(case.input)).single()
        assertNull(finding.optionKey)
        assertEquals(expected, finding.reason)
        val failure = assertFailsWith<IllegalArgumentException> { run(tool, case.input) }
        assertEquals(expected, failure.message)
    }

    data class RankingCase(
        val label: String,
        val digest: String,
        val expected: String,
        val rank: Int,
        val top: String,
        val group: String,
        val bits: Int
    ) {
        override fun toString(): String = label
    }

    data class EncodingCase(val label: String, val value: String, val encoding: Encoding, val bits: String, val top: String) {
        override fun toString(): String = label
    }

    data class StructuredCase(val label: String, val value: String, val encoding: Encoding, val prefix: String, val top: String) {
        override fun toString(): String = label
    }

    data class GeneratorCase(val label: String, val value: String, val ids: List<String>?, val expected: List<String>) {
        override fun toString(): String = label
    }

    data class MultiLineCase(val label: String, val input: String, val digests: List<String>, val tops: List<String>) {
        override fun toString(): String = label
    }

    data class NoMatchCase(val label: String, val value: String, val encoding: Encoding, val bits: String) {
        override fun toString(): String = label
    }

    data class EmptyCase(val label: String, val input: String) {
        override fun toString(): String = label
    }

    companion object {
        private const val KEY = "utility.hash-identifier"
        private const val NONE = "none"
        private const val RAW = "Raw digest"
        private const val CHECKSUM = "Checksum"
        private const val MESSAGE = "abc"
        private const val PASSWORD = "password"
        private val LINE_KEYS = listOf(
            "digest", "bitLength", "encoding", "formatPrefix", "topCandidate",
            "candidateCount", "candidates", "hashGeneratorAlgorithm", "hashGeneratorAlgorithms"
        )
        private val hexFormat = HexFormat.of()
        private val salt = ByteArray(16) { (it * 7 + 3).toByte() }

        private fun request(input: String) = UtilityRequest(
            input.toByteArray(Charsets.UTF_8), null, emptyMap(), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED
        )

        private fun run(subject: HashIdentifierTool, input: String): UtilityResult = subject.run(request(input))

        private fun text(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

        private fun encodingLabel(encoding: Encoding): String = Messages.text("$KEY.encoding.${encoding.name}")

        private fun bitLabel(bits: String): String = if (bits == "n/a") "Not applicable" else bits

        private fun digest(algorithm: String, data: ByteArray = MESSAGE.toByteArray()): ByteArray =
            MessageDigest.getInstance(algorithm, CryptoProviderRegistry.provider()).digest(data)

        private fun hex(algorithm: String): String = hexFormat.formatHex(digest(algorithm))

        private fun checksum(checksum: Checksum): String {
            checksum.update(MESSAGE.toByteArray())
            return "%08x".format(checksum.value)
        }

        private fun ntlm(): String = hexFormat.formatHex(digest("MD4", PASSWORD.toByteArray(Charsets.UTF_16LE)))

        private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

        private fun b64Unpadded(bytes: ByteArray): String = Base64.getEncoder().withoutPadding().encodeToString(bytes)

        private fun b64Url(bytes: ByteArray, padded: Boolean): String {
            val encoder = Base64.getUrlEncoder()
            return (if (padded) encoder else encoder.withoutPadding()).encodeToString(bytes)
        }

        private fun mixedCase(value: String): String =
            value.mapIndexed { index, char -> if (index % 2 == 0) char.uppercaseChar() else char }.joinToString("")

        private fun bcrypt(version: String): String = OpenBSDBCrypt.generate(version, PASSWORD.toCharArray(), salt, 4)

        private fun argon2(type: Int, name: String): String {
            val parameters = Argon2Parameters.Builder(type)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(64)
                .withIterations(1)
                .withParallelism(1)
                .build()
            val output = ByteArray(32)
            Argon2BytesGenerator().apply { init(parameters) }.generateBytes(PASSWORD.toCharArray(), output)
            return "\$$name\$v=19\$m=64,t=1,p=1\$${b64Unpadded(salt)}\$${b64Unpadded(output)}"
        }

        private fun scrypt(): String {
            val output = SCrypt.generate(PASSWORD.toByteArray(), salt, 16, 8, 1, 32)
            return "\$scrypt\$ln=4,r=8,p=1\$${b64Unpadded(salt)}\$${b64Unpadded(output)}"
        }

        private fun pbkdf2(algorithm: String, bits: Int): ByteArray =
            SecretKeyFactory.getInstance(algorithm).generateSecret(PBEKeySpec(PASSWORD.toCharArray(), salt, 1000, bits)).encoded

        private fun ab64(bytes: ByteArray): String = b64Unpadded(bytes).replace('+', '.')

        private fun passlib(scheme: String, algorithm: String, bits: Int): String =
            "\$$scheme\$1000\$${ab64(salt)}\$${ab64(pbkdf2(algorithm, bits))}"

        private fun ldap(scheme: String, algorithm: String, saltBytes: ByteArray = ByteArray(0)): String =
            "{$scheme}" + b64(digest(algorithm, PASSWORD.toByteArray() + saltBytes) + saltBytes)

        private val md5 = hex("MD5")
        private val sha1 = hex("SHA-1")
        private val sha256 = hex("SHA-256")
        private val sha384 = hex("SHA-384")
        private val sha512 = hex("SHA-512")
        private val crc32 = checksum(CRC32())
        private val ldapSha1 = ldap("SHA", "SHA-1")
        private val bcrypt2b = bcrypt("2b")

        @JvmStatic
        fun rankingCases(): List<RankingCase> = listOf(
            RankingCase("MD5", md5, "MD5", 0, "MD5", RAW, 128),
            RankingCase("SHA-1", sha1, "SHA-1", 0, "SHA-1", RAW, 160),
            RankingCase("SHA-224", hex("SHA-224"), "SHA-224", 0, "SHA-224", RAW, 224),
            RankingCase("SHA-256", sha256, "SHA-256", 0, "SHA-256", RAW, 256),
            RankingCase("SHA-384", sha384, "SHA-384", 0, "SHA-384", RAW, 384),
            RankingCase("SHA-512", sha512, "SHA-512", 0, "SHA-512", RAW, 512),
            RankingCase("SHA3-224", hex("SHA3-224"), "SHA3-224", 1, "SHA-224", RAW, 224),
            RankingCase("SHA3-256", hex("SHA3-256"), "SHA3-256", 1, "SHA-256", RAW, 256),
            RankingCase("SHA3-384", hex("SHA3-384"), "SHA3-384", 1, "SHA-384", RAW, 384),
            RankingCase("SHA3-512", hex("SHA3-512"), "SHA3-512", 1, "SHA-512", RAW, 512),
            RankingCase("RIPEMD-160", hex("RIPEMD160"), "RIPEMD-160", 1, "SHA-1", RAW, 160),
            RankingCase("RIPEMD-320", hex("RIPEMD320"), "RIPEMD-320", 0, "RIPEMD-320", RAW, 320),
            RankingCase("BLAKE2b-512", hex("BLAKE2B-512"), "BLAKE2b-512", 3, "SHA-512", RAW, 512),
            RankingCase("Whirlpool", hex("WHIRLPOOL"), "Whirlpool", 2, "SHA-512", RAW, 512),
            RankingCase("Tiger", hex("TIGER"), "Tiger-192", 0, "Tiger-192", RAW, 192),
            RankingCase("NTLM length", ntlm(), "NTLM", 1, "MD5", RAW, 128),
            RankingCase("MD4", hex("MD4"), "MD4", 2, "MD5", RAW, 128),
            RankingCase("CRC-32 length", crc32, "CRC-32", 0, "CRC-32", CHECKSUM, 32),
            RankingCase("Adler-32", checksum(Adler32()), "Adler-32", 2, "CRC-32", CHECKSUM, 32)
        )

        @JvmStatic
        fun encodingCases(): List<EncodingCase> {
            val sha256Bytes = digest("SHA-256")
            val sha512Bytes = digest("SHA-512")
            return listOf(
                EncodingCase("hex lowercase SHA-256", sha256, Encoding.HEX_LOWER, "256", "SHA-256"),
                EncodingCase("hex uppercase SHA-256", sha256.uppercase(), Encoding.HEX_UPPER, "256", "SHA-256"),
                EncodingCase("hex mixed SHA-256", mixedCase(sha256), Encoding.HEX_MIXED, "256", "SHA-256"),
                EncodingCase("hex uppercase MD5", md5.uppercase(), Encoding.HEX_UPPER, "128", "MD5"),
                EncodingCase("hex mixed SHA-1", mixedCase(sha1), Encoding.HEX_MIXED, "160", "SHA-1"),
                EncodingCase("hex digits only CRC-32", "12345678", Encoding.HEX_LOWER, "32", "CRC-32"),
                EncodingCase("Base64 padded MD5", b64(digest("MD5")), Encoding.BASE64, "128", "MD5"),
                EncodingCase("Base64 padded SHA-1", b64(digest("SHA-1")), Encoding.BASE64, "160", "SHA-1"),
                EncodingCase("Base64 unpadded SHA-1", b64Unpadded(digest("SHA-1")), Encoding.BASE64, "160", "SHA-1"),
                EncodingCase("Base64 SHA-384", b64(digest("SHA-384")), Encoding.BASE64, "384", "SHA-384"),
                EncodingCase("Base64 padded SHA-512", b64(sha512Bytes), Encoding.BASE64, "512", "SHA-512"),
                EncodingCase("Base64 padded CRC-32", b64(hexFormat.parseHex(crc32)), Encoding.BASE64, "32", "CRC-32"),
                EncodingCase("Base64URL unpadded SHA-256", b64Url(sha256Bytes, false), Encoding.BASE64URL, "256", "SHA-256"),
                EncodingCase("Base64URL padded SHA-512", b64Url(sha512Bytes, true), Encoding.BASE64URL, "512", "SHA-512"),
                EncodingCase("Base64 wrong final unit", "abcd+", Encoding.UNKNOWN, "n/a", NONE),
                EncodingCase("Base64 mixed alphabets", "ab+-", Encoding.UNKNOWN, "n/a", NONE),
                EncodingCase("Base64 padding inside", "ab==cd", Encoding.UNKNOWN, "n/a", NONE),
                EncodingCase("Base64URL invalid length", b64Url(sha256Bytes, false).dropLast(2), Encoding.UNKNOWN, "n/a", NONE)
            )
        }

        @JvmStatic
        fun structuredCases(): List<StructuredCase> {
            val crypt = Encoding.MODULAR_CRYPT
            val sha512Crypt = "\$6\$saltstring\$svn8UoSVapNtMuq1ukKS4tPQd8iKwSMHWjl/O817G3uBnIFNjnQJuesI68u4OTLiBFdcbYEdFCoEOfaS35inz1"
            val django = "pbkdf2_sha256\$1000\$saltsalt\$" + b64(pbkdf2("PBKDF2WithHmacSHA256", 256))
            return listOf(
                StructuredCase("bcrypt 2a", bcrypt("2a"), crypt, "\$2a\$", "bcrypt (2a)"),
                StructuredCase("bcrypt 2b", bcrypt2b, crypt, "\$2b\$", "bcrypt (2b)"),
                StructuredCase("bcrypt 2y", bcrypt("2y"), crypt, "\$2y\$", "bcrypt (2y)"),
                StructuredCase("bcrypt 2x", "\$2x\$" + bcrypt("2a").drop(4), crypt, "\$2x\$", "bcrypt (2x)"),
                StructuredCase("Argon2id", argon2(Argon2Parameters.ARGON2_id, "argon2id"), crypt, "\$argon2id\$", "Argon2id"),
                StructuredCase("Argon2i", argon2(Argon2Parameters.ARGON2_i, "argon2i"), crypt, "\$argon2i\$", "Argon2i"),
                StructuredCase("Argon2d", argon2(Argon2Parameters.ARGON2_d, "argon2d"), crypt, "\$argon2d\$", "Argon2d"),
                StructuredCase("scrypt", scrypt(), crypt, "\$scrypt\$", "scrypt"),
                StructuredCase(
                    "scrypt crypt",
                    "\$7\$C6..../....SodiumChloride\$kBGj9fHznVYFQMEn/qDCfrDevf9YDtcDdKvEqHJLV8D",
                    crypt,
                    "\$7\$",
                    "scrypt (crypt)"
                ),
                StructuredCase("MD5-crypt", "\$1\$saltsalt\$qjXMvbEw8oaL.CzflDugX/", crypt, "\$1\$", "MD5-crypt"),
                StructuredCase(
                    "SHA-256-crypt",
                    "\$5\$saltstring\$5B8vYYiY.CVt1RlTTf8KbXBH3hsxY/GNooZF.ePpb4D",
                    crypt,
                    "\$5\$",
                    "SHA-256-crypt"
                ),
                StructuredCase("SHA-512-crypt", sha512Crypt, crypt, "\$6\$", "SHA-512-crypt"),
                StructuredCase(
                    "PBKDF2 passlib sha256",
                    passlib("pbkdf2-sha256", "PBKDF2WithHmacSHA256", 256),
                    crypt,
                    "\$pbkdf2-sha256\$",
                    "PBKDF2-HMAC-SHA256"
                ),
                StructuredCase(
                    "PBKDF2 passlib sha512",
                    passlib("pbkdf2-sha512", "PBKDF2WithHmacSHA512", 512),
                    crypt,
                    "\$pbkdf2-sha512\$",
                    "PBKDF2-HMAC-SHA512"
                ),
                StructuredCase("PBKDF2 passlib sha1", passlib("pbkdf2", "PBKDF2WithHmacSHA1", 160), crypt, "\$pbkdf2\$", "PBKDF2-HMAC-SHA1"),
                StructuredCase("PBKDF2 Django", django, crypt, "pbkdf2_sha256\$", "PBKDF2-HMAC-SHA256 (Django)"),
                StructuredCase("LDAP SHA", ldapSha1, Encoding.LDAP, "{SHA}", "LDAP SHA-1"),
                StructuredCase("LDAP SSHA", ldap("SSHA", "SHA-1", salt.copyOf(4)), Encoding.LDAP, "{SSHA}", "LDAP salted SHA-1"),
                StructuredCase("LDAP SSHA256", ldap("SSHA256", "SHA-256", salt), Encoding.LDAP, "{SSHA256}", "LDAP salted SHA-256"),
                StructuredCase("LDAP MD5", ldap("MD5", "MD5"), Encoding.LDAP, "{MD5}", "LDAP MD5")
            )
        }

        @JvmStatic
        fun generatorCases(): List<GeneratorCase> = listOf(
            GeneratorCase("MD5", md5, null, listOf("MD5", "MD4", "MD2", "RIPEMD-128")),
            GeneratorCase("SHA-1", sha1, null, listOf("SHA-1", "RIPEMD-160")),
            GeneratorCase("Tiger-192 retries without its size", hex("TIGER"), null, listOf("TIGER")),
            GeneratorCase("SHA-224", hex("SHA-224"), null, listOf("SHA-224", "SHA3-224", "SHA-512/224")),
            GeneratorCase(
                "SHA-256",
                sha256,
                null,
                listOf("SHA-256", "SHA3-256", "BLAKE2S-256", "SM3", "KECCAK-256", "RIPEMD-256", "SHA-512/256", "GOST3411")
            ),
            GeneratorCase("RIPEMD-320", hex("RIPEMD320"), null, listOf("RIPEMD-320")),
            GeneratorCase("SHA-384", sha384, null, listOf("SHA-384", "SHA3-384")),
            GeneratorCase("SHA-512", sha512, null, listOf("SHA-512", "SHA3-512", "WHIRLPOOL", "BLAKE2B-512", "KECCAK-512")),
            GeneratorCase("CRC-32", crc32, null, listOf("CRC-32", "CRC-32C", "ADLER-32")),
            GeneratorCase("CRC-64 has no generator", sha256.take(16), null, emptyList()),
            GeneratorCase("bcrypt has no generator", bcrypt2b, null, emptyList()),
            GeneratorCase("LDAP SHA-1 has no generator", ldapSha1, null, emptyList()),
            GeneratorCase("custom family ids via retry", sha512, listOf("SHA3", "KECCAK", "BLAKE2B"), listOf("SHA3", "BLAKE2B", "KECCAK")),
            GeneratorCase("custom exact id before retry", sha256, listOf("SHA3", "SHA3-256"), listOf("SHA3-256")),
            GeneratorCase("custom id ignores punctuation", md5, listOf("md_5"), listOf("md_5")),
            GeneratorCase("custom ids without match", sha256, listOf("FOO"), emptyList())
        )

        @JvmStatic
        fun multiLineCases(): List<MultiLineCase> {
            val sha3 = hex("SHA3-256")
            return listOf(
                MultiLineCase("blank lines between", "$md5\n\n\n$sha1", listOf(md5, sha1), listOf("MD5", "SHA-1")),
                MultiLineCase("CRLF and padding", "  $sha256 \r\n\t$crc32\t\r\n", listOf(sha256, crc32), listOf("SHA-256", "CRC-32")),
                MultiLineCase("single line among blanks", "\n\n  $bcrypt2b\n  \n", listOf(bcrypt2b), listOf("bcrypt (2b)")),
                MultiLineCase(
                    "identified and unmatched",
                    "$md5\nnot a hash\n $ldapSha1 \nzz",
                    listOf(md5, "not a hash", ldapSha1, "zz"),
                    listOf("MD5", NONE, "LDAP SHA-1", NONE)
                ),
                MultiLineCase(
                    "carriage return separators",
                    "$md5\r$sha1\r$sha512",
                    listOf(md5, sha1, sha512),
                    listOf("MD5", "SHA-1", "SHA-512")
                ),
                MultiLineCase("whitespace-only lines", "   \n$sha384\n \t \n$sha3", listOf(sha384, sha3), listOf("SHA-384", "SHA-256")),
                MultiLineCase("all unmatched", "hello world\n\n#!", listOf("hello world", "#!"), listOf(NONE, NONE))
            )
        }

        @JvmStatic
        fun noMatchCases(): List<NoMatchCase> {
            val sha256Bytes = digest("SHA-256")
            return listOf(
                NoMatchCase("prose", "hello world", Encoding.UNKNOWN, "n/a"),
                NoMatchCase("punctuation", "#!@%^&*()", Encoding.UNKNOWN, "n/a"),
                NoMatchCase("colon separated MD5", md5.chunked(2).joinToString(":"), Encoding.UNKNOWN, "n/a"),
                NoMatchCase("quoted SHA-1", "\"$sha1\"", Encoding.UNKNOWN, "n/a"),
                NoMatchCase("internal space", sha256.take(32) + " " + sha256.drop(32), Encoding.UNKNOWN, "n/a"),
                NoMatchCase("MD5 with appended non-hex letter", md5 + "z", Encoding.UNKNOWN, "n/a"),
                NoMatchCase("short hex", "abcdef", Encoding.HEX_LOWER, "24"),
                NoMatchCase("single hex digit", "7", Encoding.HEX_LOWER, "4"),
                NoMatchCase("truncated MD5", md5.take(30), Encoding.HEX_LOWER, "120"),
                NoMatchCase("odd-length truncated SHA-256", sha256.dropLast(1), Encoding.HEX_LOWER, "252"),
                NoMatchCase("extended SHA-1", sha1 + "ab", Encoding.HEX_LOWER, "168"),
                NoMatchCase("uppercase truncated SHA-512", sha512.uppercase().take(100), Encoding.HEX_UPPER, "400"),
                NoMatchCase("Base64 of 10 bytes", b64(sha256Bytes.copyOf(10)), Encoding.BASE64, "80"),
                NoMatchCase("truncated Base64 SHA-256", b64(sha256Bytes).dropLast(4), Encoding.BASE64, "240"),
                NoMatchCase("Base64 wrong final unit", "abcd+", Encoding.UNKNOWN, "n/a"),
                NoMatchCase("single Base64 letter", "z", Encoding.UNKNOWN, "n/a"),
                NoMatchCase("unknown modular prefix", "\$9\$abc", Encoding.UNKNOWN, "n/a"),
                NoMatchCase("unknown LDAP scheme", "{CRYPT}abc", Encoding.UNKNOWN, "n/a")
            )
        }

        @JvmStatic
        fun emptyCases(): List<EmptyCase> = listOf(
            EmptyCase("empty", ""),
            EmptyCase("single space", " "),
            EmptyCase("newlines", "\n\n\n"),
            EmptyCase("tabs and CRLF", "\t \r\n  \r"),
            EmptyCase("unicode spaces", "\u00A0\u2003\n\u3000")
        )
    }
}
