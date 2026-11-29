package com.sk.devutils.ui.dnd

import java.nio.file.Path

sealed interface DroppedItem {
    data class Text(val text: String) : DroppedItem
    data class Files(val paths: List<Path>) : DroppedItem
    data class Unsupported(val name: String?) : DroppedItem
    data class Unreadable(val name: String?, val error: Throwable) : DroppedItem
}
