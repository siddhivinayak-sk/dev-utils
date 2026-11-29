package com.sk.devutils.util.crypto
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import java.util.Locale
object CryptoUtilityCatalog {
    const val ID_PREFIX = "crypto."
    val tools: List<CryptoToolSpec> = listOf(
        CryptoToolSpec(
            "crypto.hash", "Hash (Crypto Core)", OperationCategory.HASH,
            "Single digest with full algorithm list and encodings: compute one message digest or checksum of text or a file with any Crypto Core hash algorithm",
            inputKind = InputKind.TEXT_OR_FILE, binaryEncoding = CryptoTextEncoding.HEX,
            preferredAlgorithmId = "SHA-256"
        ),
        CryptoToolSpec(
            "crypto.mac", "MAC", OperationCategory.MAC,
            "Generate or verify message authentication codes",
            inputKind = InputKind.TEXT_OR_FILE, binaryEncoding = CryptoTextEncoding.HEX,
            expectedEncoding = CryptoTextEncoding.HEX, preferredAlgorithmId = "HmacSHA256"
        ),
        CryptoToolSpec(
            "crypto.password-hash", "Password Hashing", OperationCategory.PASSWORD_HASH,
            "Hash a password or verify it against an encoded password hash",
            expectedEncoding = CryptoTextEncoding.RAW, sensitiveInput = true
        ),
        CryptoToolSpec(
            "crypto.kdf", "Key Derivation", OperationCategory.KDF,
            "Derive key material with a key derivation function",
            binaryEncoding = CryptoTextEncoding.HEX, sensitiveInput = true
        ),
        CryptoToolSpec(
            "crypto.symmetric", "Symmetric Encryption", OperationCategory.SYMMETRIC_CIPHER,
            "Encrypt or decrypt with a symmetric cipher",
            inputKind = InputKind.TEXT_OR_FILE, binaryEncoding = CryptoTextEncoding.BASE64,
            additionalDataEncoding = CryptoTextEncoding.RAW
        ),
        CryptoToolSpec(
            "crypto.asymmetric", "Asymmetric Encryption", OperationCategory.ASYMMETRIC_CIPHER,
            "Encrypt with a public key or decrypt with a private key",
            inputKind = InputKind.TEXT_OR_FILE, binaryEncoding = CryptoTextEncoding.BASE64,
            additionalDataEncoding = CryptoTextEncoding.RAW
        ),
        CryptoToolSpec(
            "crypto.key-agreement", "Key Agreement", OperationCategory.KEY_AGREEMENT,
            "Derive a shared secret from a private key and a peer public key",
            binaryEncoding = CryptoTextEncoding.HEX
        ),
        CryptoToolSpec(
            "crypto.key-encapsulation", "Key Encapsulation", OperationCategory.KEY_ENCAPSULATION,
            "Encapsulate or decapsulate a shared secret with a KEM",
            binaryEncoding = CryptoTextEncoding.BASE64
        ),
        CryptoToolSpec(
            "crypto.signature", "Digital Signatures", OperationCategory.SIGNATURE,
            "Sign input with a private key or verify a signature with a public key",
            inputKind = InputKind.TEXT_OR_FILE, binaryEncoding = CryptoTextEncoding.BASE64,
            expectedEncoding = CryptoTextEncoding.BASE64
        ),
        CryptoToolSpec(
            "crypto.jwe", "JWE", OperationCategory.JWE,
            "Encrypt a payload into a JWE or decrypt a JWE"
        ),
        CryptoToolSpec(
            "crypto.jws", "JWS", OperationCategory.JWS,
            "Sign a payload into a JWS or verify a JWS",
            additionalDataEncoding = CryptoTextEncoding.RAW
        ),
        CryptoToolSpec(
            "crypto.jwt", "JWT (Crypto Core)", OperationCategory.JWT,
            "Advanced JWT claims validation: build, sign, and validate JSON Web Tokens with the full Crypto Core algorithm and key set"
        ),
        CryptoToolSpec(
            "crypto.jwk", "JWK", OperationCategory.JWK,
            "Generate, convert, and inspect JSON Web Keys",
            textSyntax = SyntaxStyle.JSON
        ),
        CryptoToolSpec(
            "crypto.jose-decode", "JOSE Decoder", OperationCategory.JOSE_DECODE,
            "Decode the segments of a JWS, JWE, or JWT without a key"
        ),
        CryptoToolSpec(
            "crypto.encoding", "Binary Encodings", OperationCategory.ENCODING,
            "Hex, Base32, Base58, quoted-printable, and more: encode and decode data in binary-to-text schemes",
            inputKind = InputKind.TEXT_OR_FILE
        ),
        CryptoToolSpec(
            "crypto.hash-identifier", "Hash Identifier", OperationCategory.HASH_ID,
            "Identify the likely algorithm of a hash value",
            securityTool = true, listed = false
        ),
        CryptoToolSpec(
            "crypto.jwt-analyzer", "JWT Analyzer", OperationCategory.JWT_ANALYSIS,
            "Analyze a JWT for weaknesses and misconfigurations",
            securityTool = true, listed = false
        ),
        CryptoToolSpec(
            "crypto.certificate-viewer", "Certificate Viewer", OperationCategory.CERTIFICATE,
            "Inspect X.509 certificates and certificate chains",
            inputKind = InputKind.TEXT_OR_FILE, listed = false
        ),
        CryptoToolSpec(
            "crypto.random", "Random Bytes and Keys", OperationCategory.RANDOM,
            "Raw random bytes and key material: generate random bytes, keys, UUIDs, and passwords",
            inputKind = InputKind.NONE
        )
    )
    fun specFor(category: OperationCategory): CryptoToolSpec =
        tools.firstOrNull { it.category == category } ?: fallbackSpec(category)
    fun utilities(
        registry: OperationRegistry,
        engine: ExecutionEngine
    ): List<CryptoOperationUtility> = backedCategories(registry).map {
        CryptoOperationUtility(specFor(it), registry, engine)
    }
    val standaloneIds: List<String> = listOf(KeyGeneratorTool.ID)
    fun standaloneUtilities(): List<Utility> = listOf(KeyGeneratorTool())
    fun registerAll(
        target: UtilityRegistry,
        registry: OperationRegistry,
        engine: ExecutionEngine
    ): List<Utility> = (utilities(registry, engine) + standaloneUtilities()).onEach(target::register)
    fun missingTools(registry: OperationRegistry): List<CryptoToolSpec> {
        val backed = backedCategories(registry).toSet()
        return tools.filter { it.category !in backed }
    }
    private fun backedCategories(registry: OperationRegistry): List<OperationCategory> {
        val registered = registry.categories().filter { registry.algorithmsFor(it).isNotEmpty() }
        val known = tools.map { it.category }.filter { it in registered }
        return known + registered.filter { it !in known }
    }
    internal fun fallbackSpec(category: OperationCategory): CryptoToolSpec {
        val words = category.name.lowercase(Locale.ROOT).split('_')
        return CryptoToolSpec(
            id = ID_PREFIX + words.joinToString("-"),
            displayName = words.joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(Locale.ROOT) } },
            category = category,
            summary = "Run ${words.joinToString(" ")} operations"
        )
    }
}
