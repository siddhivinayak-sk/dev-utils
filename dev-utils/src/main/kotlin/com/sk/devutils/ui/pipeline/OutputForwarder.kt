package com.sk.devutils.ui.pipeline

import com.sk.devutils.ui.editor.EditorCharsets
import com.sk.devutils.ui.shell.TabManager
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.tab.BinaryInput
import com.sk.devutils.ui.tab.OutputArea
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityResult
import java.nio.charset.Charset
import java.nio.charset.IllegalCharsetNameException
import java.nio.charset.UnsupportedCharsetException

sealed interface ForwardedOutput {
    data class Text(val text: String, val charset: String) : ForwardedOutput

    class Binary(val bytes: ByteArray, val fileName: String) : ForwardedOutput {
        override fun equals(other: Any?): Boolean =
            other is Binary && other.fileName == fileName && other.bytes.contentEquals(bytes)

        override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()

        override fun toString(): String = "Binary(fileName=$fileName, size=${bytes.size})"
    }
}

class OutputForwarder(private val tabManager: TabManager) {

    fun send(output: ForwardedOutput, target: Utility): UtilityTab =
        when (output) {
            is ForwardedOutput.Text -> tabManager.open(target, output.text, output.charset)
            is ForwardedOutput.Binary -> {
                require(accepts(target, output)) { "Utility ${target.descriptor.id} accepts text only" }
                tabManager.open(target, binaryInput = BinaryInput(output.fileName, output.bytes.copyOf()))
            }
        }

    fun sendBytes(output: ByteArray, charset: Charset, target: Utility): UtilityTab =
        send(decode(output, charset), target)

    fun sendResult(source: UtilityTab, target: Utility): UtilityTab? {
        val result = source.output ?: return null
        if (result.outputKind == OutputKind.BINARY) return send(binaryOf(source, result), target)
        return sendBytes(result.output, charsetOrUtf8(source.charset), target)
    }

    private fun binaryOf(source: UtilityTab, result: UtilityResult): ForwardedOutput.Binary {
        val name = OutputArea.suggestedName(source.binaryInput?.fileName, source.utilityId, OutputArea.extensionOf(result))
        return ForwardedOutput.Binary(result.output, name)
    }

    companion object {

        fun accepts(target: Utility, output: ForwardedOutput): Boolean =
            output is ForwardedOutput.Text || target.descriptor.inputKind.acceptsBinary

        fun decode(output: ByteArray, charset: Charset): ForwardedOutput.Text {
            val decoded = EditorCharsets.decode(output, charset)
            return ForwardedOutput.Text(decoded.text, decoded.charset.name())
        }

        fun charsetOrUtf8(name: String): Charset =
            try {
                Charset.forName(name)
            } catch (failure: IllegalCharsetNameException) {
                Charsets.UTF_8
            } catch (failure: UnsupportedCharsetException) {
                Charsets.UTF_8
            }
    }
}
