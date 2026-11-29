package com.sk.cryptoutils.crypto.symmetric

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.SecurityStatus

internal enum class CipherKind {
    BLOCK_PADDED,
    BLOCK_STREAM,
    AEAD,
    STREAM,
    WRAP
}

internal class SymmetricAlgorithm(
    val id: String,
    val displayName: String,
    val standardReference: String,
    val securityStatus: SecurityStatus,
    val cipherTag: String,
    val modeTag: String,
    val kind: CipherKind,
    val keyBitLengths: List<Int>,
    val minimumKeyBits: Int?,
    val maximumKeyBits: Int?,
    val blockSizeBytes: Int,
    val ivLengthBytes: Int,
    val supportsPadding: Boolean,
    val defaultTagBits: Int,
    val allowedTagBits: List<Int>,
    val nonceReuseSensitive: Boolean
) {

    val ivRequired: Boolean = ivLengthBytes > 0

    val authenticated: Boolean = kind == CipherKind.AEAD

    val defaultKeyBits: Int = keyBitLengths.maxOrNull() ?: (maximumKeyBits ?: 256)

    fun supportsKeyBits(bits: Int): Boolean =
        if (keyBitLengths.isNotEmpty()) {
            bits in keyBitLengths
        } else {
            val low = minimumKeyBits ?: 0
            val high = maximumKeyBits ?: Int.MAX_VALUE
            bits in low..high && bits % 8 == 0
        }

    fun descriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.SYMMETRIC_CIPHER,
            standardReference = standardReference,
            securityStatus = securityStatus,
            keyRequirement = keyRequirement(),
            parameterSchema = parameterSchema(),
            supportsDirection = true
        )

    private fun keyRequirement(): KeyRequirement =
        KeyRequirement(
            keyKind = KeyKind.SYMMETRIC,
            keyRequired = true,
            allowedBitLengths = keyBitLengths,
            minimumBitLength = minimumKeyBits
        )

    private fun parameterSchema(): ParameterSchema = SymmetricParameters.schemaFor(this)
}

internal object SymmetricAlgorithms {

    private val blockKeyBits = listOf(128, 192, 256)
    private val gcmTagBits = listOf(128, 120, 112, 104, 96)
    private val ccmTagBits = listOf(128, 112, 96, 80, 64, 48, 32)

    val all: List<SymmetricAlgorithm> = buildList {
        addAll(aesFamily())
        addAll(chachaFamily())
        addAll(modernBlockFamily("Camellia", "Camellia", "RFC 3713", blockKeyBits))
        addAll(modernBlockFamily("ARIA", "ARIA", "RFC 5794", blockKeyBits))
        addAll(modernBlockFamily("SM4", "SM4", "RFC 8998", listOf(128)))
        addAll(modernBlockFamily("Twofish", "Twofish", "Twofish specification", blockKeyBits))
        addAll(modernBlockFamily("Serpent", "Serpent", "Serpent specification", blockKeyBits))
        addAll(legacyFamily())
    }

    private val byId: Map<String, SymmetricAlgorithm> = all.associateBy { it.id }

    fun find(id: String): SymmetricAlgorithm? = byId[id]

    fun descriptors(): List<AlgorithmDescriptor> = all.map { it.descriptor() }

    private fun aesFamily(): List<SymmetricAlgorithm> = buildList {
        add(gcm("AES", "AES-GCM", "NIST SP 800-38D", blockKeyBits))
        add(gcmSiv("AES", "AES-GCM-SIV", "RFC 8452", blockKeyBits))
        add(ccm("AES", "AES-CCM", "NIST SP 800-38C", blockKeyBits))
        add(cbc("AES", "AES-CBC", "NIST SP 800-38A", blockKeyBits, 16))
        add(ctr("AES", "AES-CTR", "NIST SP 800-38A", blockKeyBits, 16))
        add(cfb("AES", "AES-CFB", "NIST SP 800-38A", blockKeyBits, 16))
        add(ofb("AES", "AES-OFB", "NIST SP 800-38A", blockKeyBits, 16))
        add(ecb("AES", "AES-ECB", "NIST SP 800-38A", blockKeyBits, 16))
        add(keyWrap("AES/KW", "AES-KW", "RFC 3394", "KW"))
        add(keyWrap("AES/KWP", "AES-KWP", "RFC 5649", "KWP"))
    }

    private fun modernBlockFamily(
        cipherTag: String,
        display: String,
        standard: String,
        keyBits: List<Int>
    ): List<SymmetricAlgorithm> = buildList {
        add(gcm(cipherTag, "$display-GCM", standard, keyBits))
        add(cbc(cipherTag, "$display-CBC", standard, keyBits, 16))
        add(ctr(cipherTag, "$display-CTR", standard, keyBits, 16))
    }

    private fun legacyFamily(): List<SymmetricAlgorithm> = buildList {
        add(cbc("DES", "DES-CBC", "FIPS 46-3", listOf(64), 8, SecurityStatus.INSECURE))
        add(ecb("DES", "DES-ECB", "FIPS 46-3", listOf(64), 8, SecurityStatus.INSECURE))
        add(cbc("DESede", "3DES-CBC", "NIST SP 800-67", listOf(128, 192), 8, SecurityStatus.LEGACY))
        add(ecb("DESede", "3DES-ECB", "NIST SP 800-67", listOf(128, 192), 8, SecurityStatus.LEGACY))
        add(variableCbc("Blowfish", "Blowfish-CBC", "Blowfish specification", 32, 448))
        add(variableEcb("Blowfish", "Blowfish-ECB", "Blowfish specification", 32, 448))
        add(rc4())
    }

    private fun chachaFamily(): List<SymmetricAlgorithm> = buildList {
        add(
            SymmetricAlgorithm(
                "ChaCha20", "ChaCha20", "RFC 8439", SecurityStatus.SECURE,
                "ChaCha20", "CHACHA20", CipherKind.STREAM,
                listOf(256), null, null, 0, 12, false, 0, emptyList(), false
            )
        )
        add(
            SymmetricAlgorithm(
                "ChaCha20-Poly1305", "ChaCha20-Poly1305", "RFC 8439", SecurityStatus.SECURE,
                "ChaCha20", "CHACHA20-POLY1305", CipherKind.AEAD,
                listOf(256), null, null, 0, 12, false, 128, listOf(128), true
            )
        )
        add(
            SymmetricAlgorithm(
                "XChaCha20-Poly1305", "XChaCha20-Poly1305", "draft-irtf-cfrg-xchacha",
                SecurityStatus.SECURE, "XChaCha20", "XCHACHA20-POLY1305", CipherKind.AEAD,
                listOf(256), null, null, 0, 24, false, 128, listOf(128), true
            )
        )
    }

    private fun gcm(
        cipherTag: String,
        display: String,
        standard: String,
        keyBits: List<Int>
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/GCM", display, standard, SecurityStatus.SECURE,
            cipherTag, "GCM", CipherKind.AEAD,
            keyBits, null, null, 16, 12, false, 128, gcmTagBits, true
        )

    private fun gcmSiv(
        cipherTag: String,
        display: String,
        standard: String,
        keyBits: List<Int>
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/GCM-SIV", display, standard, SecurityStatus.SECURE,
            cipherTag, "GCM-SIV", CipherKind.AEAD,
            keyBits, null, null, 16, 12, false, 128, listOf(128), false
        )

    private fun ccm(
        cipherTag: String,
        display: String,
        standard: String,
        keyBits: List<Int>
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/CCM", display, standard, SecurityStatus.SECURE,
            cipherTag, "CCM", CipherKind.AEAD,
            keyBits, null, null, 16, 12, false, 128, ccmTagBits, true
        )

    private fun cbc(
        cipherTag: String,
        display: String,
        standard: String,
        keyBits: List<Int>,
        blockBytes: Int,
        status: SecurityStatus = SecurityStatus.SECURE
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/CBC", display, standard, status,
            cipherTag, "CBC", CipherKind.BLOCK_PADDED,
            keyBits, null, null, blockBytes, blockBytes, true, 0, emptyList(), false
        )

    private fun ecb(
        cipherTag: String,
        display: String,
        standard: String,
        keyBits: List<Int>,
        blockBytes: Int,
        status: SecurityStatus = SecurityStatus.LEGACY
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/ECB", display, standard, status,
            cipherTag, "ECB", CipherKind.BLOCK_PADDED,
            keyBits, null, null, blockBytes, 0, true, 0, emptyList(), false
        )

    private fun ctr(
        cipherTag: String,
        display: String,
        standard: String,
        keyBits: List<Int>,
        blockBytes: Int
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/CTR", display, standard, SecurityStatus.SECURE,
            cipherTag, "CTR", CipherKind.BLOCK_STREAM,
            keyBits, null, null, blockBytes, blockBytes, false, 0, emptyList(), false
        )

    private fun cfb(
        cipherTag: String,
        display: String,
        standard: String,
        keyBits: List<Int>,
        blockBytes: Int
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/CFB", display, standard, SecurityStatus.SECURE,
            cipherTag, "CFB", CipherKind.BLOCK_STREAM,
            keyBits, null, null, blockBytes, blockBytes, false, 0, emptyList(), false
        )

    private fun ofb(
        cipherTag: String,
        display: String,
        standard: String,
        keyBits: List<Int>,
        blockBytes: Int
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/OFB", display, standard, SecurityStatus.SECURE,
            cipherTag, "OFB", CipherKind.BLOCK_STREAM,
            keyBits, null, null, blockBytes, blockBytes, false, 0, emptyList(), false
        )

    private fun variableCbc(
        cipherTag: String,
        display: String,
        standard: String,
        minBits: Int,
        maxBits: Int
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/CBC", display, standard, SecurityStatus.LEGACY,
            cipherTag, "CBC", CipherKind.BLOCK_PADDED,
            emptyList(), minBits, maxBits, 8, 8, true, 0, emptyList(), false
        )

    private fun variableEcb(
        cipherTag: String,
        display: String,
        standard: String,
        minBits: Int,
        maxBits: Int
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "$cipherTag/ECB", display, standard, SecurityStatus.LEGACY,
            cipherTag, "ECB", CipherKind.BLOCK_PADDED,
            emptyList(), minBits, maxBits, 8, 0, true, 0, emptyList(), false
        )

    private fun rc4(): SymmetricAlgorithm =
        SymmetricAlgorithm(
            "RC4", "RC4 (ARC4)", "RC4 specification", SecurityStatus.INSECURE,
            "RC4", "RC4", CipherKind.STREAM,
            emptyList(), 40, 2048, 0, 0, false, 0, emptyList(), false
        )

    private fun keyWrap(
        id: String,
        display: String,
        standard: String,
        modeTag: String
    ): SymmetricAlgorithm =
        SymmetricAlgorithm(
            id, display, standard, SecurityStatus.SECURE,
            "AES", modeTag, CipherKind.WRAP,
            blockKeyBits, null, null, 16, 0, false, 0, emptyList(), false
        )
}
