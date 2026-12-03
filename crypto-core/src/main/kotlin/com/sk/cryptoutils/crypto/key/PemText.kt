package com.sk.cryptoutils.crypto.key

import java.util.Base64

internal object PemText {
    data class Block(val label: String, val headers: List<String>, val body: String)

    const val OPENSSH_PRIVATE = "OPENSSH PRIVATE KEY"
    const val SSH2_PUBLIC = "SSH2 PUBLIC KEY"
    const val SSH2_ENCRYPTED_PRIVATE = "SSH2 ENCRYPTED PRIVATE KEY"

    val WRAP_LABELS: List<String> = listOf(
        "PRIVATE KEY",
        "RSA PRIVATE KEY",
        "EC PRIVATE KEY",
        "DSA PRIVATE KEY",
        "ENCRYPTED PRIVATE KEY",
        "PUBLIC KEY",
        "RSA PUBLIC KEY",
        "CERTIFICATE",
        "CERTIFICATE REQUEST"
    )

    private val NON_KEY_LABELS = setOf("EC PARAMETERS", "DH PARAMETERS", "DSA PARAMETERS", "X9.42 DH PARAMETERS")
    private val PEM_BLOCK = Regex(
        "-----\\s*BEGIN ([A-Z0-9 .]+?)\\s*-----(.*?)(?:-----\\s*END \\1\\s*-----|(?=-----\\s*BEGIN )|\\z)",
        RegexOption.DOT_MATCHES_ALL
    )
    private val SSH2_BLOCK = Regex(
        "----\\s*BEGIN (SSH2 [A-Z ]+?)\\s*----(.*?)(?:----\\s*END \\1\\s*----|\\z)",
        RegexOption.DOT_MATCHES_ALL
    )
    private val HEADER_LINE = Regex("^[A-Za-z][A-Za-z0-9-]*:.*$")
    private val OPENSSH_ONE_LINE = Regex("^(ssh-[a-z0-9-]+|ecdsa-sha2-[a-z0-9-]+|sk-[a-z0-9@.-]+)\\s+([A-Za-z0-9+/=]+)(\\s.*)?$")
    private const val LINE_WIDTH = 64

    fun hasArmor(text: String): Boolean = text.contains("-----BEGIN") || text.contains("---- BEGIN SSH2")

    fun blocks(text: String): List<Block> {
        val ssh2 = SSH2_BLOCK.findAll(text).map { match -> block(match.groupValues[1], match.groupValues[2], continued = true) }.toList()
        if (ssh2.isNotEmpty()) return ssh2
        return PEM_BLOCK.findAll(text).map { match -> block(match.groupValues[1].trim(), match.groupValues[2], continued = false) }.toList()
    }

    fun keyBlocks(text: String): List<Block> {
        val all = blocks(text)
        val keys = all.filter { it.label !in NON_KEY_LABELS }
        return keys.ifEmpty { all }
    }

    fun render(blocks: List<Block>): String = blocks.joinToString("\n") { render(it.label, it.headers, it.body) }

    fun render(label: String, body: String): String = render(label, emptyList(), body)

    fun openSshPublicBlob(text: String): ByteArray? {
        val line = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return null
        val match = OPENSSH_ONE_LINE.matchEntire(line) ?: return null
        return runCatching { Base64.getDecoder().decode(match.groupValues[2]) }.getOrNull()
    }

    fun decodeBody(body: String): ByteArray? = runCatching { Base64.getMimeDecoder().decode(body) }.getOrNull()
        ?: runCatching { Base64.getUrlDecoder().decode(body.filterNot { it.isWhitespace() }) }.getOrNull()

    private fun block(label: String, raw: String, continued: Boolean): Block {
        val headers = mutableListOf<String>()
        val body = StringBuilder()
        var pending: String? = null
        for (line in raw.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            if (pending != null) {
                pending += line
                if (!line.endsWith("\\")) {
                    headers += pending
                    pending = null
                }
                continue
            }
            if (body.isEmpty() && HEADER_LINE.matches(line)) {
                if (continued && line.endsWith("\\")) pending = line else headers += line
                continue
            }
            body.append(line.filterNot { it.isWhitespace() })
        }
        return Block(label, headers, body.toString())
    }

    private fun render(label: String, headers: List<String>, body: String): String = buildString {
        append("-----BEGIN ").append(label).append("-----\n")
        if (headers.isNotEmpty()) {
            headers.forEach { append(it).append('\n') }
            append('\n')
        }
        body.chunked(LINE_WIDTH).forEach { append(it).append('\n') }
        append("-----END ").append(label).append("-----")
    }
}
