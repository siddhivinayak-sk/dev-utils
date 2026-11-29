package com.sk.cryptoutils.crypto.hash

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import java.util.zip.Adler32
import java.util.zip.CRC32
import java.util.zip.CRC32C
import java.util.zip.Checksum
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.Xof
import org.bouncycastle.crypto.digests.Blake2bDigest
import org.bouncycastle.crypto.digests.Blake2sDigest
import org.bouncycastle.crypto.digests.Blake3Digest
import org.bouncycastle.crypto.digests.GOST3411Digest
import org.bouncycastle.crypto.digests.GOST3411_2012_256Digest
import org.bouncycastle.crypto.digests.GOST3411_2012_512Digest
import org.bouncycastle.crypto.digests.KeccakDigest
import org.bouncycastle.crypto.digests.MD2Digest
import org.bouncycastle.crypto.digests.MD4Digest
import org.bouncycastle.crypto.digests.MD5Digest
import org.bouncycastle.crypto.digests.RIPEMD128Digest
import org.bouncycastle.crypto.digests.RIPEMD160Digest
import org.bouncycastle.crypto.digests.RIPEMD256Digest
import org.bouncycastle.crypto.digests.RIPEMD320Digest
import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.digests.SHA224Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.digests.SHA384Digest
import org.bouncycastle.crypto.digests.SHA3Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.digests.SHA512tDigest
import org.bouncycastle.crypto.digests.SHAKEDigest
import org.bouncycastle.crypto.digests.SM3Digest
import org.bouncycastle.crypto.digests.TigerDigest
import org.bouncycastle.crypto.digests.WhirlpoolDigest

internal const val OUTPUT_LENGTH_PARAMETER = "outputLength"
internal const val DEFAULT_XOF_OUTPUT_BYTES = 32
internal const val MIN_XOF_OUTPUT_BYTES = 1
internal const val MAX_XOF_OUTPUT_BYTES = 1024

internal class HashSpec(
    val descriptor: AlgorithmDescriptor,
    val extendableOutput: Boolean,
    val engineFactory: (Int) -> HashEngine
)

internal object HashCatalog {

    private val xofSchema = ParameterSchema(
        listOf(
            ParameterDefinition(
                name = OUTPUT_LENGTH_PARAMETER,
                displayName = "Output length (bytes)",
                kind = ParameterKind.INTEGER,
                required = false,
                defaultValue = ParameterValue.Integer(DEFAULT_XOF_OUTPUT_BYTES.toLong()),
                minimum = MIN_XOF_OUTPUT_BYTES.toLong(),
                maximum = MAX_XOF_OUTPUT_BYTES.toLong(),
                description = "Chosen output length between 1 and 1024 bytes"
            )
        )
    )

    val specs: List<HashSpec> = buildSpecs()

    private fun buildSpecs(): List<HashSpec> =
        buildDigestSpecs() + buildXofSpecs() + buildChecksumSpecs()

    private fun buildDigestSpecs(): List<HashSpec> = listOf(
        digest("MD2", "MD2", "RFC 1319", SecurityStatus.INSECURE) { MD2Digest() },
        digest("MD4", "MD4", "RFC 1320", SecurityStatus.INSECURE) { MD4Digest() },
        digest("MD5", "MD5", "RFC 1321", SecurityStatus.INSECURE) { MD5Digest() },
        digest("SHA-1", "SHA-1", "FIPS 180-4", SecurityStatus.INSECURE) { SHA1Digest() },
        digest("SHA-224", "SHA-224", "FIPS 180-4", SecurityStatus.SECURE) { SHA224Digest() },
        digest("SHA-256", "SHA-256", "FIPS 180-4", SecurityStatus.SECURE) { SHA256Digest() },
        digest("SHA-384", "SHA-384", "FIPS 180-4", SecurityStatus.SECURE) { SHA384Digest() },
        digest("SHA-512", "SHA-512", "FIPS 180-4", SecurityStatus.SECURE) { SHA512Digest() },
        digest("SHA-512/224", "SHA-512/224", "FIPS 180-4", SecurityStatus.SECURE) { SHA512tDigest(224) },
        digest("SHA-512/256", "SHA-512/256", "FIPS 180-4", SecurityStatus.SECURE) { SHA512tDigest(256) },
        digest("SHA3-224", "SHA3-224", "FIPS 202", SecurityStatus.SECURE) { SHA3Digest(224) },
        digest("SHA3-256", "SHA3-256", "FIPS 202", SecurityStatus.SECURE) { SHA3Digest(256) },
        digest("SHA3-384", "SHA3-384", "FIPS 202", SecurityStatus.SECURE) { SHA3Digest(384) },
        digest("SHA3-512", "SHA3-512", "FIPS 202", SecurityStatus.SECURE) { SHA3Digest(512) },
        digest("KECCAK-256", "Keccak-256", "Keccak submission", SecurityStatus.SECURE) { KeccakDigest(256) },
        digest("KECCAK-512", "Keccak-512", "Keccak submission", SecurityStatus.SECURE) { KeccakDigest(512) },
        digest("BLAKE2B-256", "BLAKE2b-256", "RFC 7693", SecurityStatus.SECURE) { Blake2bDigest(256) },
        digest("BLAKE2B-512", "BLAKE2b-512", "RFC 7693", SecurityStatus.SECURE) { Blake2bDigest(512) },
        digest("BLAKE2S-256", "BLAKE2s-256", "RFC 7693", SecurityStatus.SECURE) { Blake2sDigest(256) },
        digest("BLAKE3-256", "BLAKE3-256", "BLAKE3 specification", SecurityStatus.SECURE) { Blake3Digest(32) },
        digest("RIPEMD-128", "RIPEMD-128", "ISO/IEC 10118-3", SecurityStatus.INSECURE) { RIPEMD128Digest() },
        digest("RIPEMD-160", "RIPEMD-160", "ISO/IEC 10118-3", SecurityStatus.LEGACY) { RIPEMD160Digest() },
        digest("RIPEMD-256", "RIPEMD-256", "ISO/IEC 10118-3", SecurityStatus.LEGACY) { RIPEMD256Digest() },
        digest("RIPEMD-320", "RIPEMD-320", "ISO/IEC 10118-3", SecurityStatus.LEGACY) { RIPEMD320Digest() },
        digest("WHIRLPOOL", "Whirlpool", "ISO/IEC 10118-3", SecurityStatus.SECURE) { WhirlpoolDigest() },
        digest("TIGER", "Tiger", "Tiger specification", SecurityStatus.LEGACY) { TigerDigest() },
        digest("SM3", "SM3", "GM/T 0004-2012", SecurityStatus.SECURE) { SM3Digest() },
        digest("GOST3411-2012-256", "Streebog (GOST R 34.11-2012, 256)", "GOST R 34.11-2012", SecurityStatus.SECURE) { GOST3411_2012_256Digest() },
        digest("GOST3411-2012-512", "Streebog (GOST R 34.11-2012, 512)", "GOST R 34.11-2012", SecurityStatus.SECURE) { GOST3411_2012_512Digest() },
        digest("GOST3411", "GOST R 34.11-94", "GOST R 34.11-94", SecurityStatus.LEGACY) { GOST3411Digest() }
    )

    private fun buildXofSpecs(): List<HashSpec> = listOf(
        xof("SHAKE128", "SHAKE128", "FIPS 202") { SHAKEDigest(128) },
        xof("SHAKE256", "SHAKE256", "FIPS 202") { SHAKEDigest(256) },
        xof("BLAKE3", "BLAKE3", "BLAKE3 specification") { Blake3Digest(DEFAULT_XOF_OUTPUT_BYTES) }
    )

    private fun buildChecksumSpecs(): List<HashSpec> = listOf(
        checksum("CRC-16", "CRC-16", "CRC-16/ARC", 2) { Crc16() },
        checksum("CRC-32", "CRC-32", "ISO 3309", 4) { CRC32() },
        checksum("CRC-32C", "CRC-32C", "RFC 3720", 4) { CRC32C() },
        checksum("ADLER-32", "Adler-32", "RFC 1950", 4) { Adler32() }
    )

    private fun digest(
        id: String,
        displayName: String,
        standardReference: String,
        securityStatus: SecurityStatus,
        factory: () -> Digest
    ): HashSpec = HashSpec(
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.HASH,
            standardReference = standardReference,
            securityStatus = securityStatus,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema.EMPTY,
            supportsDirection = false
        ),
        extendableOutput = false
    ) { DigestHashEngine(factory()) }

    private fun xof(
        id: String,
        displayName: String,
        standardReference: String,
        factory: () -> Xof
    ): HashSpec = HashSpec(
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.HASH,
            standardReference = standardReference,
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = xofSchema,
            supportsDirection = false
        ),
        extendableOutput = true
    ) { length -> XofHashEngine(factory(), length) }

    private fun checksum(
        id: String,
        displayName: String,
        standardReference: String,
        outputBytes: Int,
        factory: () -> Checksum
    ): HashSpec = HashSpec(
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.HASH,
            standardReference = standardReference,
            securityStatus = SecurityStatus.LEGACY,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema.EMPTY,
            supportsDirection = false
        ),
        extendableOutput = false
    ) { ChecksumHashEngine(factory(), outputBytes) }
}
