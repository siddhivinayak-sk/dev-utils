package com.sk.devutils.ui.dnd

interface DropInputSink {
    fun onText(text: String)

    fun onBinary(bytes: ByteArray, fileName: String)

    fun onReport(message: String)
}
