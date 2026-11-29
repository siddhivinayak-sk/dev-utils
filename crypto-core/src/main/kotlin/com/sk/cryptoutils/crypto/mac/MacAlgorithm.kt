package com.sk.cryptoutils.crypto.mac

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.Mac
import org.bouncycastle.crypto.digests.Blake2bDigest
import org.bouncycastle.crypto.digests.Blake3Digest
import org.bouncycastle.crypto.digests.MD5Digest
import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.digests.SHA224Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.digests.SHA384Digest
import org.bouncycastle.crypto.digests.SHA3Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.digests.SHA512tDigest
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.macs.Blake3Mac
import org.bouncycastle.crypto.macs.CMac
import org.bouncycastle.crypto.macs.GMac
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.macs.KMAC
import org.bouncycastle.crypto.macs.Poly1305
import org.bouncycastle.crypto.macs.SipHash
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV

internal class MacAlgorithm(
    val id: String,
    val displayName: String,
    val standardReference: String,
    val securityStatus: SecurityStatus,
    val keyRequirement: KeyRequirement,
    val parameterSchema: ParameterSchema,
    val create: (ByteArray, ParameterValues) -> MacComputation
) {

    fun descriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.MAC,
            standardReference = standardReference,
            securityStatus = securityStatus,
            keyRequirement = keyRequirement,
            parameterSchema = parameterSchema,
            supportsDirection = true
        )
}

internal object MacAlgorithms {

    const val PARAM_OUTPUT_LENGTH = "outputLength"
    const val PARAM_NONCE = "nonce"
    const val PARAM_CUSTOMIZATION = "customization"
    const val BLAKE2B_MAC_ID = "BLAKE2b-MAC"

    private const val HMAC_STANDARD = "RFC 2104, FIPS 198-1"

    private val symmetricKey = KeyRequirement(KeyKind.SYMMETRIC, true)

    val all: List<MacAlgorithm> = buildList {
        add(hmac("HmacMD5", "HMAC-MD5", SecurityStatus.LEGACY) { MD5Digest() })
        add(hmac("HmacSHA1", "HMAC-SHA1", SecurityStatus.LEGACY) { SHA1Digest() })
        add(hmac("HmacSHA224", "HMAC-SHA224", SecurityStatus.SECURE) { SHA224Digest() })
        add(hmac("HmacSHA256", "HMAC-SHA256", SecurityStatus.SECURE) { SHA256Digest() })
        add(hmac("HmacSHA384", "HMAC-SHA384", SecurityStatus.SECURE) { SHA384Digest() })
        add(hmac("HmacSHA512", "HMAC-SHA512", SecurityStatus.SECURE) { SHA512Digest() })
        add(hmac("HmacSHA512/256", "HMAC-SHA512/256", SecurityStatus.SECURE) { SHA512tDigest(256) })
        add(hmac("HmacSHA3-256", "HMAC-SHA3-256", SecurityStatus.SECURE) { SHA3Digest(256) })
        add(hmac("HmacSHA3-384", "HMAC-SHA3-384", SecurityStatus.SECURE) { SHA3Digest(384) })
        add(hmac("HmacSHA3-512", "HMAC-SHA3-512", SecurityStatus.SECURE) { SHA3Digest(512) })
        add(cmacAes())
        add(gmacAes())
        add(kmac("KMAC128", "KMAC128", 128, 32))
        add(kmac("KMAC256", "KMAC256", 256, 64))
        add(poly1305())
        add(blake2bMac())
        add(blake3Mac())
        add(sipHash())
    }

    private val byId: Map<String, MacAlgorithm> = all.associateBy { it.id }

    fun find(id: String): MacAlgorithm? = byId[id]

    fun descriptors(): List<AlgorithmDescriptor> = all.map { it.descriptor() }

    private fun aesKey(): KeyRequirement =
        KeyRequirement(KeyKind.SYMMETRIC, true, allowedBitLengths = listOf(128, 192, 256))

    private fun fixedKey(bitLength: Int): KeyRequirement =
        KeyRequirement(KeyKind.SYMMETRIC, true, allowedBitLengths = listOf(bitLength))

    private fun fromMac(mac: Mac, outputLength: Int): MacComputation =
        MacComputation(
            { data, offset, length -> mac.update(data, offset, length) },
            {
                val output = ByteArray(outputLength)
                mac.doFinal(output, 0)
                output
            }
        )

    private fun fromKmac(mac: KMAC, outputLength: Int): MacComputation =
        MacComputation(
            { data, offset, length -> mac.update(data, offset, length) },
            {
                val output = ByteArray(outputLength)
                mac.doFinal(output, 0, outputLength)
                output
            }
        )

    private fun fromDigest(digest: Digest): MacComputation =
        MacComputation(
            { data, offset, length -> digest.update(data, offset, length) },
            {
                val output = ByteArray(digest.digestSize)
                digest.doFinal(output, 0)
                output
            }
        )

    private fun outputLengthOrDefault(parameters: ParameterValues, fallback: Int): Int =
        parameters.integerValue(PARAM_OUTPUT_LENGTH)?.toInt() ?: fallback

    private fun hmac(
        id: String,
        displayName: String,
        securityStatus: SecurityStatus,
        digestSupplier: () -> Digest
    ): MacAlgorithm =
        MacAlgorithm(
            id,
            displayName,
            HMAC_STANDARD,
            securityStatus,
            symmetricKey,
            ParameterSchema.EMPTY
        ) { key, _ ->
            val mac = HMac(digestSupplier())
            mac.init(KeyParameter(key))
            fromMac(mac, mac.macSize)
        }

    private fun cmacAes(): MacAlgorithm =
        MacAlgorithm(
            "AES-CMAC",
            "CMAC-AES",
            "NIST SP 800-38B",
            SecurityStatus.SECURE,
            aesKey(),
            ParameterSchema.EMPTY
        ) { key, _ ->
            val mac = CMac(AESEngine.newInstance())
            mac.init(KeyParameter(key))
            fromMac(mac, mac.macSize)
        }

    private fun gmacAes(): MacAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_NONCE,
                    "Nonce",
                    ParameterKind.BYTES,
                    true,
                    description = "Unique nonce per key, 12 bytes recommended"
                )
            )
        )
        return MacAlgorithm(
            "AES-GMAC",
            "GMAC-AES",
            "NIST SP 800-38D",
            SecurityStatus.SECURE,
            aesKey(),
            schema
        ) { key, parameters ->
            val nonce = parameters.bytesValue(PARAM_NONCE)?.value ?: ByteArray(12)
            val mac = GMac(GCMBlockCipher.newInstance(AESEngine.newInstance()), 128)
            mac.init(ParametersWithIV(KeyParameter(key), nonce))
            fromMac(mac, mac.macSize)
        }
    }

    private fun kmac(
        id: String,
        displayName: String,
        strengthBits: Int,
        defaultOutputBytes: Int
    ): MacAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_OUTPUT_LENGTH,
                    "Output length (bytes)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(defaultOutputBytes.toLong()),
                    minimum = 1,
                    maximum = 512,
                    description = "MAC output length in bytes"
                ),
                ParameterDefinition(
                    PARAM_CUSTOMIZATION,
                    "Customization",
                    ParameterKind.TEXT,
                    false,
                    description = "Optional customization string"
                )
            )
        )
        return MacAlgorithm(
            id,
            displayName,
            "NIST SP 800-185",
            SecurityStatus.SECURE,
            symmetricKey,
            schema
        ) { key, parameters ->
            val customization =
                parameters.textValue(PARAM_CUSTOMIZATION)?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val outputLength = outputLengthOrDefault(parameters, defaultOutputBytes)
            val mac = KMAC(strengthBits, customization)
            mac.init(KeyParameter(key))
            fromKmac(mac, outputLength)
        }
    }

    private fun poly1305(): MacAlgorithm =
        MacAlgorithm(
            "Poly1305",
            "Poly1305",
            "RFC 8439",
            SecurityStatus.SECURE,
            fixedKey(256),
            ParameterSchema.EMPTY
        ) { key, _ ->
            val mac = Poly1305()
            mac.init(KeyParameter(key))
            fromMac(mac, mac.macSize)
        }

    private fun blake2bMac(): MacAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_OUTPUT_LENGTH,
                    "Output length (bytes)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(64),
                    minimum = 1,
                    maximum = 64,
                    description = "MAC output length in bytes, 1 to 64"
                )
            )
        )
        return MacAlgorithm(
            BLAKE2B_MAC_ID,
            "Keyed BLAKE2b",
            "RFC 7693",
            SecurityStatus.SECURE,
            symmetricKey,
            schema
        ) { key, parameters ->
            val outputLength = outputLengthOrDefault(parameters, 64)
            val digest = Blake2bDigest(key, outputLength, null, null)
            fromDigest(digest)
        }
    }

    private fun blake3Mac(): MacAlgorithm =
        MacAlgorithm(
            "BLAKE3-MAC",
            "Keyed BLAKE3",
            "BLAKE3 specification",
            SecurityStatus.SECURE,
            fixedKey(256),
            ParameterSchema.EMPTY
        ) { key, _ ->
            val mac = Blake3Mac(Blake3Digest(32))
            mac.init(KeyParameter(key))
            fromMac(mac, mac.macSize)
        }

    private fun sipHash(): MacAlgorithm =
        MacAlgorithm(
            "SipHash-2-4",
            "SipHash-2-4",
            "SipHash specification",
            SecurityStatus.SECURE,
            fixedKey(128),
            ParameterSchema.EMPTY
        ) { key, _ ->
            val mac = SipHash()
            mac.init(KeyParameter(key))
            fromMac(mac, mac.macSize)
        }
}
