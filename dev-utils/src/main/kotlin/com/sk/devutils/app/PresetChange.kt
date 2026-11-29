package com.sk.devutils.app

import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetSummary
import java.util.UUID

sealed interface PresetChange {
    val presetId: UUID

    data class Saved(val preset: Preset) : PresetChange {
        override val presetId: UUID get() = preset.id
    }

    data class Renamed(val summary: PresetSummary, val previousKey: String) : PresetChange {
        override val presetId: UUID get() = summary.preset.id
    }

    data class Deleted(override val presetId: UUID) : PresetChange
}
