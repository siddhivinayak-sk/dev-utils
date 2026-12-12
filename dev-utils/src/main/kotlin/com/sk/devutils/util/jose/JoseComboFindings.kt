package com.sk.devutils.util.jose

import com.sk.devutils.i18n.Messages

enum class FindingSeverity { INFO, WARNING, ERROR }

data class JoseFinding(val code: String, val severity: FindingSeverity, val message: String)

enum class SignatureState { VERIFIED, NOT_VERIFIED, FAILED, UNSIGNED, NOT_APPLICABLE }

data class JoseCheck(val name: String, val passed: Boolean, val reason: String)

class JoseStageFailure(
    val stage: String,
    val causeText: String,
    val finding: JoseFinding? = null,
    cause: Throwable? = null
) : RuntimeException(causeText, cause)

object JoseComboFindings {
    const val STAGE_PARSE = "parse"
    const val STAGE_KEY = "key"
    const val STAGE_DECRYPTION = "decryption"
    const val STAGE_VERIFICATION = "verification"
    const val STAGE_SIGNING = "signing"
    const val STAGE_ENCRYPTION = "encryption"

    private const val PREFIX = "utility.jose-combo."

    fun text(suffix: String, vararg args: Any): String = Messages.text(PREFIX + suffix, *args)

    fun stageLabel(stage: String): String = text("stage.$stage")

    fun error(code: String, vararg args: Any): JoseFinding =
        JoseFinding(code, FindingSeverity.ERROR, text("finding.$code", *args))

    fun warning(code: String, vararg args: Any): JoseFinding =
        JoseFinding(code, FindingSeverity.WARNING, text("finding.$code", *args))

    fun info(code: String, vararg args: Any): JoseFinding =
        JoseFinding(code, FindingSeverity.INFO, text("finding.$code", *args))

    fun unsigned(): JoseFinding = error("unsigned")

    fun notVerified(): JoseFinding = warning("notVerified")

    fun algorithmNotAllowed(headerAlgorithm: String, allowed: Collection<String>): JoseFinding =
        error("algNotAllowed", headerAlgorithm, allowed.joinToString(", ").ifEmpty { "-" })

    fun keyTypeMismatch(headerAlgorithm: String, keyType: String): JoseFinding =
        error("keyTypeMismatch", headerAlgorithm, keyType)

    fun pemHmacConfusion(headerAlgorithm: String): JoseFinding = error("pemHmacConfusion", headerAlgorithm)

    fun p2cTooHigh(count: Int, maximum: Int): JoseFinding = error("p2cTooHigh", count, maximum)

    fun inflateTooLarge(maximum: Int): JoseFinding = error("inflateTooLarge", maximum)

    fun unencodedPayload(): JoseFinding = error("b64Unsupported")

    fun legacyRsa15(): JoseFinding = warning("rsa15Legacy")

    fun expectedMismatch(claim: String, expected: String, actual: String): JoseFinding =
        error("expectedMismatch", claim, expected, actual.ifEmpty { "-" })

    fun nestedWithoutContentType(): JoseFinding = info("nestedWithoutCty")

    fun nestedWithoutContentTypeOnWrap(): JoseFinding = warning("nestedWithoutCtyOnWrap")

    fun jweOnlyUnsigned(): JoseFinding = info("jweOnlyUnsigned")

    fun payloadNotJson(): JoseFinding = warning("payloadNotJson")
}
