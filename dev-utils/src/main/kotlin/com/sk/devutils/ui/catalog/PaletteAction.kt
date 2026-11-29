package com.sk.devutils.ui.catalog

class PaletteAction(
    val id: String,
    val displayName: String,
    val shortcutText: String? = null,
    private val action: () -> Unit
) {
    init {
        require(id.isNotBlank()) { "A palette action must have an id" }
        require(displayName.isNotBlank()) { "Palette action '$id' must have a display name" }
    }

    fun run() = action()

    override fun equals(other: Any?): Boolean = other is PaletteAction && other.id == id

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = "PaletteAction($id, $displayName)"
}

fun interface PaletteActionSource {
    fun actions(): List<PaletteAction>

    companion object {
        val EMPTY: PaletteActionSource = PaletteActionSource { emptyList() }

        fun of(actions: List<PaletteAction>): PaletteActionSource {
            val snapshot = actions.toList()
            return PaletteActionSource { snapshot }
        }
    }
}
