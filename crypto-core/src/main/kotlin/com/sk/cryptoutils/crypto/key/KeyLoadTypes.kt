package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.nio.file.Path

sealed interface KeySource {
    data class File(val path: Path) : KeySource
    data class Text(val content: String) : KeySource
}

data class KeyLoadHints(
    val password: CharArray? = null,
    val alias: String? = null,
    val selectedKid: String? = null,
    val preservePrivateEncoding: Boolean = false
)

enum class InteractionKind { PASSWORD, ALIAS, KID }

data class RequiredInteraction(
    val kind: InteractionKind,
    val format: KeyFormat,
    val choices: List<String> = emptyList()
)

data class FormatAttempt(val format: KeyFormat, val reason: String)

data class KeyDescription(
    val keyKind: KeyKind,
    val algorithmName: String,
    val bitLength: Int?,
    val curve: String?,
    val publicFingerprintSha256: String?,
    val detectedFormat: KeyFormat
)

data class KeyLoadResult(
    val material: KeyMaterial?,
    val description: KeyDescription?,
    val attemptsOnFailure: List<FormatAttempt>,
    val requiredInteraction: RequiredInteraction? = null
) {
    val succeeded: Boolean get() = material != null
}
