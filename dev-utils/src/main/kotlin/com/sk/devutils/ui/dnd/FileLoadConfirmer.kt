package com.sk.devutils.ui.dnd

fun interface FileLoadConfirmer {
    fun confirmLargeFile(fileName: String, sizeBytes: Long, thresholdBytes: Long): Boolean
}
