package com.sk.devutils.util.crypto
import com.sk.cryptoutils.app.ExecutionOutcome
import com.sk.cryptoutils.crypto.jose.JweIntegrityFailure
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.OutputKinds
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import java.nio.charset.Charset
import java.security.SignatureException
import javax.crypto.AEADBadTagException
internal object CryptoResultMapper {
    const val DETAIL_ALGORITHM_ID = "algorithmId"
    const val DETAIL_OUTPUT_ENCODING = "outputEncoding"
    const val DETAIL_VERIFIED = Verdict.DETAIL_VERIFIED
    private const val REASON_PREFIX = "crypto.verdict.reason"
    private const val JWT_VALID_DETAIL = "valid"
    private const val JWT_CHECK_PREFIX = "check."
    private const val JWT_FAILED_PREFIX = "Failed: "
    private const val EXPECTED_ALGORITHM_DETAIL = "expectedAlgorithm"
    private const val HEADER_ALGORITHM_DETAIL = "headerAlgorithm"
    private val INTEGRITY_EXCEPTION_TYPES = setOf(
        AEADBadTagException::class.java.name,
        SignatureException::class.java.name,
        JweIntegrityFailure::class.java.name
    )
    private val VERIFY_GROUPS: Map<OperationCategory, String> = mapOf(
        OperationCategory.SIGNATURE to "signature",
        OperationCategory.JWS to "signature",
        OperationCategory.MAC to "mac",
        OperationCategory.PASSWORD_HASH to "passwordHash",
        OperationCategory.JWT to "jwt"
    )
    private val FAILURE_DETAIL_KEYS = listOf("error", "reason")
    fun isVerify(tool: CryptoToolSpec, direction: OperationDirection): Boolean =
        direction == OperationDirection.REVERSE && tool.category in VERIFY_GROUPS
    fun toResult(
        tool: CryptoToolSpec,
        mapped: CryptoMapping.Mapped,
        outcome: ExecutionOutcome,
        charset: Charset
    ): UtilityResult {
        val algorithmId = mapped.algorithm.id
        val verify = isVerify(tool, mapped.operation.direction)
        return when (outcome.outcome) {
            Outcome.SUCCEEDED -> success(tool, mapped, outcome, charset, if (verify) Verdict.VALID else null)
            Outcome.INTEGRITY_FAILURE ->
                if (verify) invalid(tool, mapped, outcome, charset) else throw CryptoIntegrityFailure(algorithmId, outcome.details)
            Outcome.CANCELLED -> throw CryptoOperationCancelled(algorithmId)
            Outcome.FAILED ->
                if (verify && verificationFailed(tool, outcome)) invalid(tool, mapped, outcome, charset) else throw failureOf(algorithmId, outcome)
        }
    }
    fun resolveOutputEncoding(
        tool: CryptoToolSpec,
        requested: CryptoTextEncoding,
        direction: OperationDirection,
        output: ByteArray
    ): CryptoTextEncoding {
        if (requested != CryptoTextEncoding.AUTO) {
            return requested
        }
        val binaryEncoding = tool.binaryEncoding
        if (binaryEncoding != null && direction == OperationDirection.FORWARD) {
            return binaryEncoding
        }
        if (CryptoTextEncoding.isPrintableText(output)) {
            return CryptoTextEncoding.RAW
        }
        return binaryEncoding ?: CryptoTextEncoding.HEX
    }
    private fun verificationFailed(tool: CryptoToolSpec, outcome: ExecutionOutcome): Boolean =
        outcome.exceptionType in INTEGRITY_EXCEPTION_TYPES ||
            (tool.category == OperationCategory.JWT && outcome.details[JWT_VALID_DETAIL] == false.toString())
    private fun invalid(
        tool: CryptoToolSpec,
        mapped: CryptoMapping.Mapped,
        outcome: ExecutionOutcome,
        charset: Charset
    ): UtilityResult = success(tool, mapped, outcome, charset, Verdict.invalid(reasonFor(tool, outcome.details)))
    private fun reasonFor(tool: CryptoToolSpec, details: Map<String, String>): String {
        val expected = details[EXPECTED_ALGORITHM_DETAIL]
        val header = details[HEADER_ALGORITHM_DETAIL]
        if (expected != null && header != null) {
            return Messages.text("$REASON_PREFIX.algorithmMismatch", header, expected)
        }
        val failedChecks = details.filterKeys { it.startsWith(JWT_CHECK_PREFIX) }.values
            .filter { it.startsWith(JWT_FAILED_PREFIX) }
            .map { it.removePrefix(JWT_FAILED_PREFIX).trim() }
            .filter { it.isNotEmpty() }
        if (failedChecks.isNotEmpty()) {
            return failedChecks.joinToString("; ")
        }
        return Messages.text("$REASON_PREFIX.${VERIFY_GROUPS[tool.category]}")
    }
    private fun success(
        tool: CryptoToolSpec,
        mapped: CryptoMapping.Mapped,
        outcome: ExecutionOutcome,
        charset: Charset,
        verdict: Verdict?
    ): UtilityResult {
        val encoding = resolveOutputEncoding(tool, mapped.outputEncoding, mapped.operation.direction, outcome.output)
        val details = LinkedHashMap(outcome.details)
        details[DETAIL_ALGORITHM_ID] = mapped.algorithm.id
        details[DETAIL_OUTPUT_ENCODING] = encoding.name
        verdict?.let { details[DETAIL_VERIFIED] = it.valid.toString() }
        val output = encoding.encode(outcome.output, charset)
        val binary = encoding == CryptoTextEncoding.RAW && OutputKinds.classify(output, charset) == OutputKind.BINARY
        val result = UtilityResult(
            output = output,
            outputSyntax = if (binary) SyntaxStyle.NONE else syntaxFor(tool, encoding),
            details = details,
            warnings = outcome.warnings,
            preview = null,
            verdict = verdict
        )
        return if (binary) OutputKinds.asBinary(result) else result
    }
    private fun syntaxFor(tool: CryptoToolSpec, encoding: CryptoTextEncoding): SyntaxStyle = when (encoding) {
        CryptoTextEncoding.HEX -> SyntaxStyle.PLAIN_HEX
        CryptoTextEncoding.BASE64, CryptoTextEncoding.BASE64URL -> SyntaxStyle.BASE64
        CryptoTextEncoding.BASE32 -> SyntaxStyle.NONE
        CryptoTextEncoding.AUTO, CryptoTextEncoding.RAW -> tool.textSyntax
    }
    private fun failureOf(algorithmId: String, outcome: ExecutionOutcome): Exception {
        if (outcome.exceptionType in INTEGRITY_EXCEPTION_TYPES) {
            return CryptoIntegrityFailure(algorithmId, outcome.details)
        }
        return CryptoOperationFailure(algorithmId, reasonOf(algorithmId, outcome), outcome.exceptionType, outcome.details)
    }
    private fun reasonOf(algorithmId: String, outcome: ExecutionOutcome): String =
        outcome.failureReason
            ?: FAILURE_DETAIL_KEYS.firstNotNullOfOrNull { outcome.details[it] }
            ?: outcome.details.entries.firstOrNull()?.let { "${it.key}: ${it.value}" }
            ?: "The $algorithmId operation failed"
}
