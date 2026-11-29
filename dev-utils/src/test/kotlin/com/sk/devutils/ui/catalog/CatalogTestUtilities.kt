package com.sk.devutils.ui.catalog

import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult

internal class CatalogFakeUtility(id: String, name: String, category: UtilityCategory) : Utility {
    override val descriptor = UtilityDescriptor(
        id = id,
        displayName = name,
        category = category,
        summary = "fake $name",
        inputKind = InputKind.TEXT,
        options = emptyList(),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = category == UtilityCategory.SECURITY,
        keywords = emptyList()
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

    override fun run(request: UtilityRequest): UtilityResult =
        UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

    override fun supportsStreaming(): Boolean = false
}

internal object CatalogSamples {
    val base64 = CatalogFakeUtility("base64", "Base64 Encoder", UtilityCategory.ENCODING)
    val url = CatalogFakeUtility("url", "URL Encoder", UtilityCategory.ENCODING)
    val json = CatalogFakeUtility("json", "JSON Formatter", UtilityCategory.FORMATTING)
    val jsonYaml = CatalogFakeUtility("json-yaml", "YAML to JSON", UtilityCategory.CONVERSION)
    val jwt = CatalogFakeUtility("jwt", "JWT Inspector", UtilityCategory.SECURITY)
    val aes = CatalogFakeUtility("aes", "AES Cipher", UtilityCategory.CRYPTO)

    fun registry(): UtilityRegistry = UtilityRegistry(listOf(base64, url, json, jsonYaml, jwt, aes))
}
