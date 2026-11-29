package com.sk.cryptoutils.doc

data class DocumentationEntry(
    val id: String,
    val title: String,
    val toolWindowId: String?,
    val summary: String
)

object DocumentationCatalog {

    const val OVERVIEW_ID: String = "overview"

    val entries: List<DocumentationEntry> = listOf(
        DocumentationEntry(
            OVERVIEW_ID,
            "Overview",
            null,
            "Guided tour of every tool in Crypto Utils and how to reach it."
        ),
        DocumentationEntry(
            "hash",
            "Hash Tool",
            "hash",
            "Compute cryptographic digests such as SHA-256 and SHA-3 over text or files."
        ),
        DocumentationEntry(
            "mac",
            "MAC Tool",
            "mac",
            "Produce and verify keyed message authentication codes such as HMAC."
        ),
        DocumentationEntry(
            "password-hash",
            "Password Hash Tool",
            "password-hash",
            "Hash and verify passwords with bcrypt, scrypt, Argon2, and PBKDF2."
        ),
        DocumentationEntry(
            "kdf",
            "Key Derivation",
            "kdf",
            "Derive key material from secrets with HKDF and PBKDF2."
        ),
        DocumentationEntry(
            "symmetric",
            "Symmetric Tool",
            "symmetric",
            "Encrypt and decrypt data with AES and other symmetric ciphers."
        ),
        DocumentationEntry(
            "asymmetric",
            "Asymmetric Tool",
            "asymmetric",
            "Encrypt and decrypt with RSA and other public-key ciphers."
        ),
        DocumentationEntry(
            "key-agreement",
            "Key Agreement",
            "key-agreement",
            "Derive a shared secret between two parties with ECDH and X25519."
        ),
        DocumentationEntry(
            "key-encapsulation",
            "Key Encapsulation",
            "key-encapsulation",
            "Encapsulate and decapsulate shared secrets with ML-KEM."
        ),
        DocumentationEntry(
            "signature",
            "Signature Tool",
            "signature",
            "Sign data and verify signatures with RSA, ECDSA, EdDSA, and ML-DSA."
        ),
        DocumentationEntry(
            "jwk",
            "JWK Tool",
            "jwk",
            "Generate, inspect, and convert JSON Web Keys and key sets."
        ),
        DocumentationEntry(
            "jwe",
            "JWE Tool",
            "jwe",
            "Encrypt and decrypt JSON Web Encryption tokens."
        ),
        DocumentationEntry(
            "jws",
            "JWS Tool",
            "jws",
            "Sign and verify JSON Web Signature tokens."
        ),
        DocumentationEntry(
            "jwt",
            "JWT Tool",
            "jwt",
            "Build and validate signed or encrypted JSON Web Tokens."
        ),
        DocumentationEntry(
            "jose-decoder",
            "JOSE Decoder",
            "jose-decoder",
            "Decode any JOSE token and inspect its header, payload, and structure."
        ),
        DocumentationEntry(
            "encoding",
            "Encoding Tool",
            "encoding",
            "Convert data between Base64, Base64URL, hex, and other encodings."
        ),
        DocumentationEntry(
            "random-generator",
            "Random Generator",
            "random-generator",
            "Generate cryptographically secure random bytes, keys, and passwords."
        ),
        DocumentationEntry(
            "hash-identifier",
            "Hash Identifier",
            "hash-identifier",
            "Guess the algorithm behind an unknown hash from its format."
        ),
        DocumentationEntry(
            "jwt-analyzer",
            "JWT Analyzer",
            "jwt-analyzer",
            "Inspect a JWT's claims, timing, and signing algorithm for risks."
        ),
        DocumentationEntry(
            "certificate-viewer",
            "Certificate Viewer",
            "certificate-viewer",
            "Display the fields of an X.509 certificate."
        ),
        DocumentationEntry(
            "configuration",
            "Configuration Window",
            null,
            "Create, edit, import, and export saved operation configurations."
        ),
        DocumentationEntry(
            "master-password",
            "Master Password",
            null,
            "Protect stored secrets with a master password that unlocks the vault."
        ),
        DocumentationEntry(
            "mcp-server",
            "MCP Server",
            null,
            "Expose crypto operations to external clients over the optional MCP server."
        ),
        DocumentationEntry(
            "import-export",
            "Import and Export",
            null,
            "Move configurations in and out of the app as JSON or YAML documents."
        )
    )

    fun byId(id: String): DocumentationEntry? = entries.firstOrNull { it.id == id }

    fun byToolWindow(toolWindowId: String): DocumentationEntry? =
        entries.firstOrNull { it.toolWindowId == toolWindowId }
}
