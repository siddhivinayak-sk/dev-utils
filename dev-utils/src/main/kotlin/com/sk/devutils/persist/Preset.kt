package com.sk.devutils.persist

import java.time.Instant
import java.util.UUID

data class Preset(
    val id: UUID,
    val utilityId: String,
    val key: String,
    val description: String?,
    val options: Map<String, String>,
    val secrets: Map<String, String>,
    val inputText: String?,
    val secondaryText: String?,
    val charset: String,
    val autoRun: Boolean,
    val createdAt: Instant,
    val modifiedAt: Instant,
    val lastUsedAt: Instant?
) {
    override fun toString(): String =
        "Preset(id=$id, utilityId=$utilityId, key=$key, secretRoles=${secrets.keys})"
}

sealed interface PresetSecrets {
    data object None : PresetSecrets

    data class Revealed(val values: Map<String, String>) : PresetSecrets {
        override fun toString(): String = "Revealed(roles=${values.keys})"
    }

    data class Locked(val roles: Set<String>) : PresetSecrets
}

data class PresetSummary(val preset: Preset, val secretRoles: Set<String>) {
    val holdsSecrets: Boolean get() = secretRoles.isNotEmpty()
}

data class PresetLoad(val preset: Preset, val secrets: PresetSecrets) {
    val secretRoles: Set<String>
        get() = when (secrets) {
            PresetSecrets.None -> emptySet()
            is PresetSecrets.Revealed -> secrets.values.keys
            is PresetSecrets.Locked -> secrets.roles
        }
}

enum class PresetKeyProblem { BLANK, TOO_LONG }

sealed interface PresetSaveOutcome

sealed interface PresetRenameOutcome

data class PresetSaved(val preset: Preset) : PresetSaveOutcome

data class PresetRenamed(val summary: PresetSummary, val previousKey: String) : PresetRenameOutcome

data class InvalidPresetKey(val problem: PresetKeyProblem) : PresetSaveOutcome, PresetRenameOutcome

data class PresetKeyTaken(val key: String, val holderId: UUID) : PresetSaveOutcome, PresetRenameOutcome

data object PresetSecretsLocked : PresetSaveOutcome

data object PresetNotFound : PresetRenameOutcome

sealed interface PresetBatchOutcome

data class PresetBatchSaved(val presets: List<Preset>) : PresetBatchOutcome

data class PresetBatchRejected(val index: Int, val outcome: PresetSaveOutcome) : PresetBatchOutcome
