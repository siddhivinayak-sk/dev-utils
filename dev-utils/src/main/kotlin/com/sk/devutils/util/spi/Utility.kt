package com.sk.devutils.util.spi

interface Utility {

    val descriptor: UtilityDescriptor

    fun validate(request: UtilityRequest): List<UtilityFinding>

    fun run(request: UtilityRequest): UtilityResult

    fun supportsStreaming(): Boolean

    fun readiness(): UtilityReadiness = UtilityReadiness.Ready
}
