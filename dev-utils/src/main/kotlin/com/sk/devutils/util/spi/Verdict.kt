package com.sk.devutils.util.spi
data class Verdict(val valid: Boolean, val reason: String? = null) {
    companion object {
        const val DETAIL_VERIFIED = "verified"
        val VALID = Verdict(true)
        fun invalid(reason: String?): Verdict = Verdict(false, reason?.takeIf { it.isNotBlank() })
    }
}
