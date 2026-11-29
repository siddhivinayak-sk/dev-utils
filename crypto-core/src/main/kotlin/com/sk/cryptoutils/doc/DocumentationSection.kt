package com.sk.cryptoutils.doc

data class DocumentationSection(
    val id: String,
    val title: String,
    val toolWindowId: String?,
    val summary: String,
    val body: String
)
