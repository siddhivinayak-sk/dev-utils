package com.sk.devutils.util.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.text.Normalizer
import java.util.concurrent.CancellationException

class BasicAuthTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.ENCODING,
        summary = text("summary"),
        inputKind = InputKind.NONE,
        options = listOf(
            UtilityOption.TextField(USERNAME, text("option.username"), "", false, secret = true),
            UtilityOption.TextField(PASSWORD, text("option.password"), "", false, secret = true)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = true,
        keywords = listOf("basic auth", "http", "authorization", "base64", "credentials"),
        examples = listOf(UtilityExample("sample", "utility.basic-auth.example.sample.title", "", null,
            mapOf(USERNAME to "demo", PASSWORD to "example")))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        for (key in listOf(USERNAME, PASSWORD)) {
            val value = request.options[key].orEmpty()
            if (value.length > MAX_FIELD_LENGTH || value.codePoints().anyMatch {
                it < 32 || it == 127 || it in 0xD800..0xDFFF
            }) return listOf(UtilityFinding(key, text("error.characters"), emptyList(), null))
        }
        if (':' in request.options[USERNAME].orEmpty()) {
            return listOf(UtilityFinding(USERNAME, text("error.username"), emptyList(), null))
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val username = Normalizer.normalize(request.options[USERNAME].orEmpty(), Normalizer.Form.NFC)
        val password = Normalizer.normalize(request.options[PASSWORD].orEmpty(), Normalizer.Form.NFC)
        val header = "Authorization: " + CurlCodec.basicHeader(username, password)
        return UtilityResult(header.toByteArray(request.charset), SyntaxStyle.NONE, emptyMap(),
            listOf(text("warning")), null)
    }

    override fun supportsStreaming(): Boolean = false

    companion object {
        const val ID = "basic-auth"
        const val USERNAME = "username"
        const val PASSWORD = "password"
        private const val MAX_FIELD_LENGTH = 4096
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
