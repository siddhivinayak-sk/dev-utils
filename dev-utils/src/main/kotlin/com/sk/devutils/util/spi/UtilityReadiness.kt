package com.sk.devutils.util.spi

sealed interface UtilityReadiness {

    data object Ready : UtilityReadiness

    data class Unavailable(val reason: String, val remediation: String) : UtilityReadiness
}
