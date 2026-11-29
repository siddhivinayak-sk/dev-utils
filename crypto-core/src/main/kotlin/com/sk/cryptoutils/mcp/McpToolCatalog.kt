package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection

object McpToolCatalog {

    fun defaults(): List<McpToolDefinition> = listOf(
        McpToolDefinition(
            "hash",
            "Compute a message digest or checksum of the input",
            OperationCategory.HASH,
            OperationDirection.FORWARD
        ),
        McpToolDefinition(
            "mac",
            "Generate or verify a message authentication code",
            OperationCategory.MAC,
            null
        ),
        McpToolDefinition(
            "password_hash",
            "Hash or verify a password, or derive a key",
            OperationCategory.PASSWORD_HASH,
            null
        ),
        McpToolDefinition(
            "symmetric_encrypt",
            "Encrypt input with a symmetric cipher",
            OperationCategory.SYMMETRIC_CIPHER,
            OperationDirection.FORWARD
        ),
        McpToolDefinition(
            "symmetric_decrypt",
            "Decrypt input with a symmetric cipher",
            OperationCategory.SYMMETRIC_CIPHER,
            OperationDirection.REVERSE
        ),
        McpToolDefinition(
            "asymmetric_encrypt",
            "Encrypt input with a public key",
            OperationCategory.ASYMMETRIC_CIPHER,
            OperationDirection.FORWARD
        ),
        McpToolDefinition(
            "asymmetric_decrypt",
            "Decrypt input with a private key",
            OperationCategory.ASYMMETRIC_CIPHER,
            OperationDirection.REVERSE
        ),
        McpToolDefinition(
            "sign",
            "Create a digital signature over the input",
            OperationCategory.SIGNATURE,
            OperationDirection.FORWARD
        ),
        McpToolDefinition(
            "verify",
            "Verify a digital signature over the input",
            OperationCategory.SIGNATURE,
            OperationDirection.REVERSE
        ),
        McpToolDefinition(
            "jwe_encrypt",
            "Encrypt a payload into a JWE",
            OperationCategory.JWE,
            OperationDirection.FORWARD
        ),
        McpToolDefinition(
            "jwe_decrypt",
            "Decrypt a JWE into its payload",
            OperationCategory.JWE,
            OperationDirection.REVERSE
        ),
        McpToolDefinition(
            "jws_sign",
            "Sign a payload into a JWS",
            OperationCategory.JWS,
            OperationDirection.FORWARD
        ),
        McpToolDefinition(
            "jws_verify",
            "Verify a JWS and return its payload",
            OperationCategory.JWS,
            OperationDirection.REVERSE
        ),
        McpToolDefinition(
            "jwt_create",
            "Build and secure a JSON Web Token",
            OperationCategory.JWT,
            OperationDirection.FORWARD
        ),
        McpToolDefinition(
            "jwt_validate",
            "Validate a JSON Web Token",
            OperationCategory.JWT,
            OperationDirection.REVERSE
        ),
        McpToolDefinition(
            "encode",
            "Convert input into the target encoding",
            OperationCategory.ENCODING,
            OperationDirection.FORWARD
        ),
        McpToolDefinition(
            "decode",
            "Convert encoded input back to bytes",
            OperationCategory.ENCODING,
            OperationDirection.REVERSE
        ),
        McpToolDefinition(
            "generate_key",
            "Generate random bytes, keys, UUIDs, or passwords",
            OperationCategory.RANDOM,
            OperationDirection.FORWARD
        )
    )

    fun encodingToken(encoding: DataEncoding): String =
        when (encoding) {
            DataEncoding.UTF_8 -> "utf-8"
            DataEncoding.HEX -> "hex"
            DataEncoding.BASE64 -> "base64"
            DataEncoding.BASE64URL -> "base64url"
            DataEncoding.BASE32 -> "base32"
        }

    fun encodingFor(token: String): DataEncoding? =
        when (token.lowercase()) {
            "utf-8", "utf8" -> DataEncoding.UTF_8
            "hex" -> DataEncoding.HEX
            "base64" -> DataEncoding.BASE64
            "base64url" -> DataEncoding.BASE64URL
            "base32" -> DataEncoding.BASE32
            else -> null
        }

    fun directionToken(direction: OperationDirection): String =
        when (direction) {
            OperationDirection.FORWARD -> "forward"
            OperationDirection.REVERSE -> "reverse"
        }

    fun directionFor(token: String): OperationDirection? =
        when (token.lowercase()) {
            "forward" -> OperationDirection.FORWARD
            "reverse" -> OperationDirection.REVERSE
            else -> null
        }

    fun carriesInput(category: OperationCategory): Boolean =
        category != OperationCategory.RANDOM
}
