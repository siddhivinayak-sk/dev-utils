package com.sk.devutils.app

import com.sk.devutils.util.spi.UtilityDescriptor
import java.util.UUID

interface PresetTarget {
    val descriptor: UtilityDescriptor

    val titleRenamed: Boolean

    fun readFields(): PresetFields

    fun applyFields(application: PresetApplication)

    fun presetApplied(presetId: UUID)
}

data class PresetFields(
    val options: Map<String, String>,
    val inputText: String,
    val secondaryText: String?,
    val charset: String
) {
    override fun toString(): String = "PresetFields(optionKeys=${options.keys}, charset=$charset)"
}

data class PresetApplication(
    val options: Map<String, String>,
    val inputText: String?,
    val secondaryText: String?,
    val charset: String?
) {
    override fun toString(): String = "PresetApplication(optionKeys=${options.keys}, charset=$charset)"
}

data class PresetCapture(
    val utilityId: String,
    val options: Map<String, String>,
    val secrets: Map<String, String>,
    val inputText: String?,
    val secondaryText: String?,
    val charset: String
) {
    override fun toString(): String =
        "PresetCapture(utilityId=$utilityId, optionKeys=${options.keys}, secretRoles=${secrets.keys}, charset=$charset)"
}

enum class SkipReason { UNKNOWN_OPTION, INVALID_VALUE, LEGACY_DISCARDED }

data class ScreenedValues(
    val options: Map<String, String>,
    val secrets: Map<String, String>,
    val secondaryText: String?,
    val skipped: List<SkippedOption>
) {
    override fun toString(): String =
        "ScreenedValues(optionKeys=${options.keys}, secretRoles=${secrets.keys}, skipped=$skipped)"
}

data class SkippedOption(val key: String, val label: String, val reason: SkipReason, val value: String?) {
    override fun toString(): String = "SkippedOption(key=$key, reason=$reason)"
}

data class ApplyReport(
    val presetId: UUID,
    val utilityId: String,
    val title: String?,
    val skipped: List<SkippedOption>,
    val lockedRoles: Set<String>,
    val replacedUtilityId: String?,
    val notices: List<String>
) {
    val secretsLocked: Boolean get() = lockedRoles.isNotEmpty()
}
