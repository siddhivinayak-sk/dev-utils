package com.sk.cryptoutils.crypto.symmetric

import org.bouncycastle.crypto.BlockCipher
import org.bouncycastle.crypto.BufferedBlockCipher
import org.bouncycastle.crypto.DefaultBufferedBlockCipher
import org.bouncycastle.crypto.StreamCipher
import org.bouncycastle.crypto.Wrapper
import org.bouncycastle.crypto.engines.ARIAEngine
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.engines.BlowfishEngine
import org.bouncycastle.crypto.engines.CamelliaEngine
import org.bouncycastle.crypto.engines.ChaCha7539Engine
import org.bouncycastle.crypto.engines.DESEngine
import org.bouncycastle.crypto.engines.DESedeEngine
import org.bouncycastle.crypto.engines.RC4Engine
import org.bouncycastle.crypto.engines.RFC3394WrapEngine
import org.bouncycastle.crypto.engines.RFC5649WrapEngine
import org.bouncycastle.crypto.engines.SM4Engine
import org.bouncycastle.crypto.engines.SerpentEngine
import org.bouncycastle.crypto.engines.TwofishEngine
import org.bouncycastle.crypto.modes.AEADCipher
import org.bouncycastle.crypto.modes.CBCBlockCipher
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.modes.CFBBlockCipher
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.modes.GCMSIVBlockCipher
import org.bouncycastle.crypto.modes.OFBBlockCipher
import org.bouncycastle.crypto.modes.SICBlockCipher
import org.bouncycastle.crypto.modes.XChaCha20Poly1305
import org.bouncycastle.crypto.paddings.BlockCipherPadding
import org.bouncycastle.crypto.paddings.PaddedBufferedBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV

internal sealed interface CipherUnit {
    class Buffered(val cipher: BufferedBlockCipher, val needsIv: Boolean) : CipherUnit
    class Aead(val cipher: AEADCipher) : CipherUnit
    class Stream(val cipher: StreamCipher, val needsIv: Boolean) : CipherUnit
    class Wrap(val cipher: Wrapper) : CipherUnit
}

internal object SymmetricCipherFactory {

    fun create(cipherTag: String, modeTag: String, padding: BlockCipherPadding?): CipherUnit =
        when (modeTag) {
            "CBC" -> buffered(CBCBlockCipher.newInstance(engine(cipherTag)), padding, true)
            "ECB" -> buffered(engine(cipherTag), padding, false)
            "CTR" -> buffered(SICBlockCipher.newInstance(engine(cipherTag)), null, true)
            "CFB" -> {
                val base = engine(cipherTag)
                buffered(CFBBlockCipher.newInstance(base, base.blockSize * 8), null, true)
            }
            "OFB" -> {
                val base = engine(cipherTag)
                buffered(OFBBlockCipher(base, base.blockSize * 8), null, true)
            }
            "GCM" -> CipherUnit.Aead(GCMBlockCipher.newInstance(engine(cipherTag)))
            "GCM-SIV" -> CipherUnit.Aead(GCMSIVBlockCipher(engine(cipherTag)))
            "CCM" -> CipherUnit.Aead(CCMBlockCipher.newInstance(engine(cipherTag)))
            "CHACHA20-POLY1305" -> CipherUnit.Aead(ChaCha20Poly1305())
            "XCHACHA20-POLY1305" -> CipherUnit.Aead(XChaCha20Poly1305())
            "CHACHA20" -> CipherUnit.Stream(ChaCha7539Engine(), true)
            "RC4" -> CipherUnit.Stream(RC4Engine(), false)
            "KW" -> CipherUnit.Wrap(RFC3394WrapEngine(engine("AES")))
            "KWP" -> CipherUnit.Wrap(RFC5649WrapEngine(engine("AES")))
            else -> throw IllegalArgumentException("Unsupported mode '$modeTag'")
        }

    private fun buffered(
        cipher: BlockCipher,
        padding: BlockCipherPadding?,
        needsIv: Boolean
    ): CipherUnit {
        val buffered =
            if (padding != null) PaddedBufferedBlockCipher(cipher, padding)
            else DefaultBufferedBlockCipher(cipher)
        return CipherUnit.Buffered(buffered, needsIv)
    }

    private fun engine(cipherTag: String): BlockCipher =
        when (cipherTag) {
            "AES" -> AESEngine.newInstance()
            "Camellia" -> CamelliaEngine()
            "ARIA" -> ARIAEngine()
            "SM4" -> SM4Engine()
            "Twofish" -> TwofishEngine()
            "Serpent" -> SerpentEngine()
            "DES" -> DESEngine()
            "DESede" -> DESedeEngine()
            "Blowfish" -> BlowfishEngine()
            else -> throw IllegalArgumentException("Unsupported cipher '$cipherTag'")
        }
}

internal object SymmetricCipherRunner {

    fun process(
        unit: CipherUnit,
        forEncryption: Boolean,
        key: ByteArray,
        iv: ByteArray,
        tagBits: Int,
        additionalData: ByteArray?,
        input: ByteArray
    ): ByteArray =
        when (unit) {
            is CipherUnit.Buffered -> runBuffered(unit, forEncryption, key, iv, input)
            is CipherUnit.Aead -> runAead(unit, forEncryption, key, iv, tagBits, additionalData, input)
            is CipherUnit.Stream -> runStream(unit, forEncryption, key, iv, input)
            is CipherUnit.Wrap -> runWrap(unit, forEncryption, key, input)
        }

    private fun runBuffered(
        unit: CipherUnit.Buffered,
        forEncryption: Boolean,
        key: ByteArray,
        iv: ByteArray,
        input: ByteArray
    ): ByteArray {
        val parameters =
            if (unit.needsIv) ParametersWithIV(KeyParameter(key), iv) else KeyParameter(key)
        unit.cipher.init(forEncryption, parameters)
        val output = ByteArray(unit.cipher.getOutputSize(input.size))
        var length = unit.cipher.processBytes(input, 0, input.size, output, 0)
        length += unit.cipher.doFinal(output, length)
        return output.copyOf(length)
    }

    private fun runAead(
        unit: CipherUnit.Aead,
        forEncryption: Boolean,
        key: ByteArray,
        iv: ByteArray,
        tagBits: Int,
        additionalData: ByteArray?,
        input: ByteArray
    ): ByteArray {
        val parameters = AEADParameters(KeyParameter(key), tagBits, iv, additionalData)
        unit.cipher.init(forEncryption, parameters)
        val output = ByteArray(unit.cipher.getOutputSize(input.size))
        var length = unit.cipher.processBytes(input, 0, input.size, output, 0)
        length += unit.cipher.doFinal(output, length)
        return output.copyOf(length)
    }

    private fun runStream(
        unit: CipherUnit.Stream,
        forEncryption: Boolean,
        key: ByteArray,
        iv: ByteArray,
        input: ByteArray
    ): ByteArray {
        val parameters =
            if (unit.needsIv) ParametersWithIV(KeyParameter(key), iv) else KeyParameter(key)
        unit.cipher.init(forEncryption, parameters)
        val output = ByteArray(input.size)
        unit.cipher.processBytes(input, 0, input.size, output, 0)
        return output
    }

    private fun runWrap(
        unit: CipherUnit.Wrap,
        forEncryption: Boolean,
        key: ByteArray,
        input: ByteArray
    ): ByteArray {
        unit.cipher.init(forEncryption, KeyParameter(key))
        return if (forEncryption) {
            unit.cipher.wrap(input, 0, input.size)
        } else {
            unit.cipher.unwrap(input, 0, input.size)
        }
    }
}
