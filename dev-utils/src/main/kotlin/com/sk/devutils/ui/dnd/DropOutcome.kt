package com.sk.devutils.ui.dnd

import com.sk.devutils.ui.error.ErrorNotice

sealed interface DropOutcome {
    data class TextLoaded(val text: String, val report: String?) : DropOutcome

    class BinaryLoaded(val bytes: ByteArray, val fileName: String, val report: String?) : DropOutcome

    data class Declined(val fileName: String) : DropOutcome

    data class Failed(val notice: ErrorNotice, val logLine: String) : DropOutcome
}
