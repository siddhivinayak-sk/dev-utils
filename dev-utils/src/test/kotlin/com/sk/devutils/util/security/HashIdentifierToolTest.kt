package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.crypto.CryptoOperationCancelled
import com.sk.devutils.util.inspect.HashGeneratorTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HashIdentifierToolTest {
    private val tool = HashIdentifierTool()
    private val abcSha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val abcMd5Upper = "900150983CD24FB0D6963F7D28E17F72"
    private val abcSha1Base64 = "qZk+NkcGgWq6PiVxeFDCbJzQ2J0="
    private val bcrypt = "\$2b\$12\$R9h/cIPz0gi.URNNX3kh2OPST9/PgBkqquzi.Ss7KIUgO2t0jWMUW"

    private fun request(input: String, cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(input.toByteArray(Charsets.UTF_8), null, emptyMap(), Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun run(input: String) = tool.run(request(input))

    @Test
    fun `descriptor is a text security tool without options`() {
        val descriptor = tool.descriptor
        assertEquals("hash-identifier", descriptor.id)
        assertEquals(UtilityCategory.SECURITY, descriptor.category)
        assertEquals(InputKind.TEXT, descriptor.inputKind)
        assertTrue(descriptor.isSecurityTool)
        assertTrue(descriptor.options.isEmpty())
        assertEquals("Hash Identifier", descriptor.displayName)
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun `lowercase hex SHA-256 ranks SHA-256 first with bit length and encoding`() {
        val result = run("  $abcSha256\n")
        assertEquals("1", result.details["lineCount"])
        assertEquals("256", result.details["bitLength"])
        assertEquals("HEX_LOWER", result.details["encoding"])
        assertEquals("SHA-256", result.details["topCandidate"])
        assertEquals("8", result.details["candidateCount"])
        assertEquals("SHA-256", result.details["hashGeneratorAlgorithm"])
        assertEquals(abcSha256, result.details["digest"])
        assertTrue(result.warnings.isEmpty())
        val output = String(result.output, Charsets.UTF_8)
        assertTrue(output.contains("1. SHA-256 [Raw digest] - 90%"), output)
        assertTrue(output.contains("Hexadecimal (lowercase)"), output)
        val table = assertIs<PreviewModel.KeyValueTable>(result.preview)
        assertTrue(table.rows.contains("Bit length" to "256"))
        assertEquals("1. SHA-256", table.rows.first { it.first.startsWith("1.") }.first)
    }

    @Test
    fun `uppercase hex MD5 and Base64 SHA-1 are detected`() {
        val md5 = run(abcMd5Upper)
        assertEquals("HEX_UPPER", md5.details["encoding"])
        assertEquals("128", md5.details["bitLength"])
        assertEquals("MD5", md5.details["topCandidate"])
        val sha1 = run(abcSha1Base64)
        assertEquals("BASE64", sha1.details["encoding"])
        assertEquals("160", sha1.details["bitLength"])
        assertEquals("SHA-1", sha1.details["topCandidate"])
        assertEquals("HEX_MIXED", run("aB" + abcSha256.drop(2)).details["encoding"])
    }

    @Test
    fun `Base64URL digest is reported as Base64URL`() {
        val value = Base64.getUrlEncoder().encodeToString(ByteArray(32) { 0xFF.toByte() })
        val result = run(value)
        assertEquals("BASE64URL", result.details["encoding"])
        assertEquals("256", result.details["bitLength"])
        assertEquals("SHA-256", result.details["topCandidate"])
    }

    @Test
    fun `modular crypt and LDAP formats report their prefix`() {
        val result = run(bcrypt)
        assertEquals("MODULAR_CRYPT", result.details["encoding"])
        assertEquals("\$2b\$", result.details["formatPrefix"])
        assertEquals("n/a", result.details["bitLength"])
        assertEquals("bcrypt (2b)", result.details["topCandidate"])
        assertNull(result.details["hashGeneratorAlgorithm"])
        val ldap = run("{SSHA}W6ph5Mm5Pz8GgiULbPgzG37mj9g=")
        assertEquals("LDAP", ldap.details["encoding"])
        assertEquals("{SSHA}", ldap.details["formatPrefix"])
        assertEquals("LDAP salted SHA-1", ldap.details["topCandidate"])
    }

    @Test
    fun `unmatched input succeeds with a no-match result and remediation warning`() {
        val result = run("not a hash value")
        assertEquals("none", result.details["topCandidate"])
        assertEquals("0", result.details["candidateCount"])
        assertEquals("UNKNOWN", result.details["encoding"])
        assertEquals("0", result.details["identifiedCount"])
        assertTrue(String(result.output, Charsets.UTF_8).contains("No algorithm identified."))
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings.single().contains("truncated"))
        val table = assertIs<PreviewModel.KeyValueTable>(result.preview)
        assertTrue(table.rows.contains("Result" to "No algorithm identified."))
        assertEquals(emptyMap(), HashIdentifierTool.hashGeneratorOptions(result.details))
    }

    @Test
    fun `multiple lines are identified individually`() {
        val result = run("$abcSha256\r\n\nzz\n")
        assertEquals("2", result.details["lineCount"])
        assertEquals("1", result.details["identifiedCount"])
        assertEquals("SHA-256", result.details["line.1.topCandidate"])
        assertEquals("none", result.details["line.2.topCandidate"])
        assertEquals("8", result.details["line.2.bitLength"])
        val groups = assertIs<PreviewModel.GroupedLists>(result.preview).groups
        assertEquals(2, groups.size)
        assertTrue(groups.getValue("Line 2: zz").contains("No algorithm identified."))
        assertTrue(result.warnings.single().contains("line 2"))
    }

    @Test
    fun `hash generator options select the matching generator algorithms`() {
        val result = run(abcSha256)
        val options = HashIdentifierTool.hashGeneratorOptions(result.details)
        val ids = options.getValue(HashGeneratorTool.ALGORITHMS).split(", ")
        assertEquals("SHA-256", ids.first())
        assertTrue(ids.all { it in tool.hashGeneratorAlgorithmIds }, ids.toString())
        assertEquals("TIGER", run("a".repeat(48)).details["hashGeneratorAlgorithm"])
    }

    @Test
    fun `empty input yields a finding and run rejects it`() {
        val findings = tool.validate(request(" \n\t"))
        assertEquals(1, findings.size)
        assertNull(findings.single().optionKey)
        assertTrue(tool.validate(request(abcSha256)).isEmpty())
        assertFailsWith<IllegalArgumentException> { run("") }
        val notice = RemediationCatalog.noticeFor(HashIdentifierTool.ID, findings.single())
        assertEquals(FailureKind.VALIDATION, notice.kind)
        assertTrue(notice.remediation.contains("\$2b\$"), notice.remediation)
    }

    @Test
    fun `cancelled request stops identification`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CryptoOperationCancelled> { tool.run(request(abcSha256, cancelled)) }
    }
}
