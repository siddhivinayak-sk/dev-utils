package com.sk.devutils.util.crypto
import com.sk.cryptoutils.app.ExecutionOutcome
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
class CryptoResultMapperTest {
    private val tool = CryptoUtilityCatalog.specFor(OperationCategory.SYMMETRIC_CIPHER)
    private val algorithm = OperationRegistry.createDefault().algorithmsFor(OperationCategory.SYMMETRIC_CIPHER).first()
    private fun mapped(direction: OperationDirection, encoding: CryptoTextEncoding = CryptoTextEncoding.AUTO) =
        CryptoMapping.Mapped(
            OperationRequest(algorithm.id, direction, ParameterValues.EMPTY, null, ByteArray(0)),
            algorithm,
            encoding
        )
    private fun outcome(
        result: Outcome,
        output: ByteArray = ByteArray(0),
        details: Map<String, String> = emptyMap(),
        failureReason: String? = null,
        exceptionType: String? = null
    ) = ExecutionOutcome(result, output, 1, 0, output.size.toLong(), details, listOf("note"), failureReason, exceptionType)
    private fun map(direction: OperationDirection, executionOutcome: ExecutionOutcome) =
        CryptoResultMapper.toResult(tool, mapped(direction), executionOutcome, Charsets.UTF_8)
    @Test
    fun `succeeded output uses the binary encoding forward and raw text in reverse`() {
        val forward = map(OperationDirection.FORWARD, outcome(Outcome.SUCCEEDED, "hi".toByteArray()))
        assertEquals("aGk=", String(forward.output, Charsets.UTF_8))
        assertEquals(listOf("note"), forward.warnings)
        assertNull(forward.preview)
        val reverse = map(OperationDirection.REVERSE, outcome(Outcome.SUCCEEDED, "hi".toByteArray()))
        assertEquals("hi", String(reverse.output, Charsets.UTF_8))
        assertEquals("RAW", reverse.details[CryptoResultMapper.DETAIL_OUTPUT_ENCODING])
        val binary = map(OperationDirection.REVERSE, outcome(Outcome.SUCCEEDED, byteArrayOf(0, 1, -1)))
        assertEquals("AAH/", String(binary.output, Charsets.UTF_8))
    }
    @Test
    fun `raw output that is not text becomes a binary result and encoded output stays text`() {
        fun raw(bytes: ByteArray) =
            CryptoResultMapper.toResult(tool, mapped(OperationDirection.REVERSE, CryptoTextEncoding.RAW), outcome(Outcome.SUCCEEDED, bytes), Charsets.UTF_8)
        val text = raw("plain\ttext\n".toByteArray())
        assertEquals(OutputKind.TEXT, text.outputKind)
        assertNull(text.fileExtension)
        val bytes = raw(byteArrayOf(0, 1, -1))
        assertEquals(OutputKind.BINARY, bytes.outputKind)
        assertEquals(SyntaxStyle.NONE, bytes.outputSyntax)
        assertEquals("bin" to "application/octet-stream", bytes.fileExtension to bytes.mediaType)
        assertEquals("RAW", bytes.details[CryptoResultMapper.DETAIL_OUTPUT_ENCODING])
        val control = raw("bell\u0007".toByteArray())
        assertEquals(OutputKind.BINARY, control.outputKind)
        val gzip = raw(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00))
        assertEquals("gz" to "application/gzip", gzip.fileExtension to gzip.mediaType)
        val hex = CryptoResultMapper.toResult(
            tool,
            mapped(OperationDirection.REVERSE, CryptoTextEncoding.HEX),
            outcome(Outcome.SUCCEEDED, byteArrayOf(0, 1, -1)),
            Charsets.UTF_8
        )
        assertEquals(OutputKind.TEXT, hex.outputKind)
        assertEquals("0001ff", String(hex.output, Charsets.UTF_8))
        val auto = map(OperationDirection.REVERSE, outcome(Outcome.SUCCEEDED, byteArrayOf(0, 1, -1)))
        assertEquals(OutputKind.TEXT, auto.outputKind)
    }
    @Test
    fun `integrity outcomes and integrity exception types map to the integrity failure`() {
        val direct = assertFailsWith<CryptoIntegrityFailure> {
            map(OperationDirection.REVERSE, outcome(Outcome.INTEGRITY_FAILURE, details = mapOf("mode" to "GCM")))
        }
        assertEquals(mapOf("mode" to "GCM"), direct.details)
        assertEquals(FailureKind.INTEGRITY, RemediationCatalog.kindOf(direct))
        val thrown = outcome(Outcome.FAILED, failureReason = "Tag mismatch", exceptionType = AEADBadTagException::class.java.name)
        assertFailsWith<CryptoIntegrityFailure> { map(OperationDirection.REVERSE, thrown) }
    }
    private fun mapVerify(category: OperationCategory, direction: OperationDirection, executionOutcome: ExecutionOutcome): UtilityResult {
        val verifyTool = CryptoUtilityCatalog.specFor(category)
        val verifyAlgorithm = OperationRegistry.createDefault().algorithmsFor(category).first()
        val verifyMapping = CryptoMapping.Mapped(
            OperationRequest(verifyAlgorithm.id, direction, ParameterValues.EMPTY, null, ByteArray(0)),
            verifyAlgorithm,
            CryptoTextEncoding.AUTO
        )
        return CryptoResultMapper.toResult(verifyTool, verifyMapping, executionOutcome, Charsets.UTF_8)
    }
    @Test
    fun `verify integrity failures become an invalid verdict and successes a valid one`() {
        val invalid = mapVerify(
            OperationCategory.SIGNATURE,
            OperationDirection.REVERSE,
            outcome(Outcome.INTEGRITY_FAILURE, details = mapOf("result" to "Invalid"))
        )
        assertEquals(Verdict(false, Messages.text("crypto.verdict.reason.signature")), invalid.verdict)
        assertEquals("false", invalid.details[CryptoResultMapper.DETAIL_VERIFIED])
        assertEquals("Invalid", invalid.details["result"])
        assertEquals(listOf("note"), invalid.warnings)
        val valid = mapVerify(OperationCategory.MAC, OperationDirection.REVERSE, outcome(Outcome.SUCCEEDED, byteArrayOf(1, 2)))
        assertEquals(Verdict.VALID, valid.verdict)
        assertEquals("true", valid.details[CryptoResultMapper.DETAIL_VERIFIED])
        assertEquals("0102", String(valid.output, Charsets.UTF_8))
        val mismatch = mapVerify(
            OperationCategory.JWS,
            OperationDirection.REVERSE,
            outcome(Outcome.INTEGRITY_FAILURE, details = mapOf("expectedAlgorithm" to "RS256", "headerAlgorithm" to "HS256"))
        )
        assertEquals(Messages.text("crypto.verdict.reason.algorithmMismatch", "HS256", "RS256"), mismatch.verdict?.reason)
        val password = mapVerify(OperationCategory.PASSWORD_HASH, OperationDirection.REVERSE, outcome(Outcome.INTEGRITY_FAILURE))
        assertEquals(Messages.text("crypto.verdict.reason.passwordHash"), password.verdict?.reason)
        val jwt = mapVerify(
            OperationCategory.JWT,
            OperationDirection.REVERSE,
            outcome(Outcome.FAILED, details = mapOf("valid" to "false", "check.exp" to "Failed: The token has expired"))
        )
        assertEquals(Verdict(false, "The token has expired"), jwt.verdict)
    }
    @Test
    fun `non verify results carry no verdict and verify errors stay errors`() {
        val signed = mapVerify(OperationCategory.SIGNATURE, OperationDirection.FORWARD, outcome(Outcome.SUCCEEDED, byteArrayOf(1)))
        assertNull(signed.verdict)
        assertNull(signed.details[CryptoResultMapper.DETAIL_VERIFIED])
        assertFailsWith<CryptoIntegrityFailure> {
            mapVerify(OperationCategory.MAC, OperationDirection.FORWARD, outcome(Outcome.INTEGRITY_FAILURE))
        }
        assertFailsWith<CryptoOperationFailure> {
            mapVerify(OperationCategory.PASSWORD_HASH, OperationDirection.REVERSE, outcome(Outcome.FAILED, details = mapOf("error" to "Unrecognised")))
        }
        assertNull(map(OperationDirection.REVERSE, outcome(Outcome.SUCCEEDED, "hi".toByteArray())).verdict)
    }
    @Test
    fun `cancelled outcome maps to the cancellation exception`() {
        assertFailsWith<CryptoOperationCancelled> { map(OperationDirection.FORWARD, outcome(Outcome.CANCELLED)) }
    }
    @Test
    fun `failed outcome carries the most specific reason available`() {
        val withReason = assertFailsWith<CryptoOperationFailure> {
            map(OperationDirection.FORWARD, outcome(Outcome.FAILED, failureReason = "boom", exceptionType = "java.lang.IllegalStateException"))
        }
        assertEquals("boom", withReason.reason)
        assertEquals("java.lang.IllegalStateException", withReason.causeType)
        val fromDetails = assertFailsWith<CryptoOperationFailure> {
            map(OperationDirection.FORWARD, outcome(Outcome.FAILED, details = mapOf("reason" to "bad padding")))
        }
        assertEquals("bad padding", fromDetails.reason)
        val fromField = assertFailsWith<CryptoOperationFailure> {
            map(OperationDirection.FORWARD, outcome(Outcome.FAILED, details = mapOf("iv" to "wrong length")))
        }
        assertEquals("iv: wrong length", fromField.reason)
        val generic = assertFailsWith<CryptoOperationFailure> { map(OperationDirection.FORWARD, outcome(Outcome.FAILED)) }
        assertTrue(generic.reason.contains(algorithm.id))
    }
    @Test
    fun `text encodings parse decode and detect printable output`() {
        assertEquals(CryptoTextEncoding.BASE32, CryptoTextEncoding.parse(" base32 "))
        assertNull(CryptoTextEncoding.parse("rot13"))
        assertEquals("MZXW6===", String(CryptoTextEncoding.BASE32.encode("foo".toByteArray(), Charsets.UTF_8), Charsets.UTF_8))
        assertEquals("foo", String(CryptoTextEncoding.BASE64URL.decode("Zm9v", Charsets.UTF_8)!!, Charsets.UTF_8))
        assertNull(CryptoTextEncoding.HEX.decode("xyz", Charsets.UTF_8))
        assertTrue(CryptoTextEncoding.isPrintableText("line\nnext\t".toByteArray()))
        assertFalse(CryptoTextEncoding.isPrintableText(byteArrayOf(0x07)))
        assertFalse(CryptoTextEncoding.isPrintableText(byteArrayOf(-61)))
    }
}
