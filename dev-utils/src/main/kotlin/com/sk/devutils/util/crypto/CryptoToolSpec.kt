package com.sk.devutils.util.crypto
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
data class CryptoToolSpec(
    val id: String,
    val displayName: String,
    val category: OperationCategory,
    val summary: String,
    val inputKind: InputKind = InputKind.TEXT,
    val binaryEncoding: CryptoTextEncoding? = null,
    val textSyntax: SyntaxStyle = SyntaxStyle.NONE,
    val additionalDataEncoding: CryptoTextEncoding? = null,
    val expectedEncoding: CryptoTextEncoding? = null,
    val preferredAlgorithmId: String? = null,
    val securityTool: Boolean = false,
    val sensitiveInput: Boolean = false,
    val listed: Boolean = true
)
