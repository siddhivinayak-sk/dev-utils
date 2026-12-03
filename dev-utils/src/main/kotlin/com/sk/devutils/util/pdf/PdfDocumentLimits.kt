package com.sk.devutils.util.pdf

import com.sk.devutils.app.UtilityLimits
import com.sk.devutils.util.spi.UtilityFinding

data class PdfDocumentLimits(
    val maxBytes: Long = DEFAULT_MAX_BYTES,
    val maxPages: Int = DEFAULT_MAX_PAGES,
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS
) {
    init {
        require(maxBytes > 0) { "maxBytes must be positive" }
        require(maxPages > 0) { "maxPages must be positive" }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
    }

    fun checkSize(sizeBytes: Long): UtilityFinding? =
        if (sizeBytes > maxBytes) {
            UtilityFinding(null, "PDF input is $sizeBytes bytes, which exceeds the limit of $maxBytes bytes", emptyList(), null)
        } else {
            null
        }

    fun checkPages(pageCount: Int): UtilityFinding? =
        if (pageCount > maxPages) {
            UtilityFinding(null, "PDF has $pageCount pages, which exceeds the limit of $maxPages pages", emptyList(), null)
        } else {
            null
        }

    fun toUtilityLimits(): UtilityLimits = UtilityLimits(maxBytes, timeoutMillis)

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 200L * 1024 * 1024
        const val DEFAULT_MAX_PAGES: Int = 5000
        const val DEFAULT_TIMEOUT_MILLIS: Long = 120_000L

        val DEFAULT: PdfDocumentLimits = PdfDocumentLimits()
    }
}

class PdfLimitPolicy(
    val defaults: PdfDocumentLimits = PdfDocumentLimits.DEFAULT,
    private val overrides: Map<String, PdfDocumentLimits> = emptyMap()
) {
    fun limitsFor(utilityId: String): PdfDocumentLimits = overrides[utilityId] ?: defaults

    fun withOverride(utilityId: String, limits: PdfDocumentLimits): PdfLimitPolicy =
        PdfLimitPolicy(defaults, overrides + (utilityId to limits))
}
