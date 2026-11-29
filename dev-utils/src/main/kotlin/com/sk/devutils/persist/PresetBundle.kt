package com.sk.devutils.persist

import java.time.Instant

enum class BundleSecretsMode { NONE, ENCRYPTED }

sealed interface SecretsExport {
    data object None : SecretsExport

    class Encrypted(val passphrase: CharArray) : SecretsExport {
        override fun toString(): String = "Encrypted(passphrase=***)"
    }
}

sealed interface SecretsChoice {
    data object Ask : SecretsChoice

    data object Skip : SecretsChoice

    class Open(val passphrase: CharArray) : SecretsChoice {
        override fun toString(): String = "Open(passphrase=***)"
    }
}

data class BundleLocation(val line: Int, val column: Int)

data class BundlePreset(
    val utilityId: String,
    val key: String,
    val description: String?,
    val charset: String,
    val autoRun: Boolean,
    val options: Map<String, String>,
    val inputText: String?,
    val secondaryText: String?,
    val secrets: Map<String, String>,
    val excludedSecretRoles: Set<String>
) {
    override fun toString(): String =
        "BundlePreset(utilityId=$utilityId, key=$key, secretRoles=${secrets.keys}, " +
            "excludedSecretRoles=$excludedSecretRoles)"
}

sealed interface BundlePresetEntry {
    val location: BundleLocation?

    data class Decoded(val preset: BundlePreset, override val location: BundleLocation?) : BundlePresetEntry

    data class Invalid(
        val utilityId: String?,
        val key: String?,
        val reason: String,
        override val location: BundleLocation?
    ) : BundlePresetEntry
}

data class BundleRecipe(val name: String, val steps: List<PipelineStep>)

sealed interface BundleRecipeEntry {
    val location: BundleLocation?

    data class Decoded(val recipe: BundleRecipe, override val location: BundleLocation?) : BundleRecipeEntry

    data class Invalid(val name: String?, val reason: String, override val location: BundleLocation?) : BundleRecipeEntry
}

data class PresetBundle(
    val formatVersion: Int,
    val appVersion: String?,
    val exportedAt: Instant?,
    val secretsMode: BundleSecretsMode,
    val secretsSkipped: Boolean,
    val presets: List<BundlePresetEntry>,
    val recipes: List<BundleRecipeEntry>
) {
    val decodedPresets: List<BundlePreset>
        get() = presets.filterIsInstance<BundlePresetEntry.Decoded>().map { it.preset }

    val decodedRecipes: List<BundleRecipe>
        get() = recipes.filterIsInstance<BundleRecipeEntry.Decoded>().map { it.recipe }

    val excludedSecretCount: Int
        get() = decodedPresets.sumOf { it.excludedSecretRoles.size }
}

sealed interface BundleOutcome {
    data class Ready(val bundle: PresetBundle) : BundleOutcome

    data class Malformed(val line: Int?, val column: Int?, val reason: String) : BundleOutcome

    data class WrongFormat(val found: String?) : BundleOutcome

    data class UnsupportedVersion(val found: Long, val supported: Int) : BundleOutcome

    data class PassphraseRequired(val secretCount: Int) : BundleOutcome

    data object WrongPassphrase : BundleOutcome
}
