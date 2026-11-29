package com.sk.devutils.ui.error

import com.sk.devutils.util.spi.TextPosition

data class ErrorNotice(
    val message: String,
    val remediation: String,
    val position: TextPosition?,
    val kind: FailureKind
)
