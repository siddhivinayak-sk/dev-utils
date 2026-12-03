package com.sk.devutils.util.http.capture

import com.sk.devutils.util.http.HttpField
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

internal class MessageHead(val startLine: String, val headers: List<HttpField>) {
    fun first(name: String): String? = headers.firstOrNull { it.name.equals(name, ignoreCase = true) }?.value

    fun has(name: String): Boolean = headers.any { it.name.equals(name, ignoreCase = true) }

    fun serialize(): ByteArray {
        val text = StringBuilder(startLine).append("\r\n")
        headers.forEach { text.append(it.name).append(": ").append(it.value).append("\r\n") }
        text.append("\r\n")
        return text.toString().toByteArray(StandardCharsets.ISO_8859_1)
    }
}

internal sealed interface BodyMode {
    data object None : BodyMode
    data class Length(val size: Long) : BodyMode
    data object Chunked : BodyMode
    data object UntilClose : BodyMode
}

internal class BodyCapture(private val limit: Int) {
    private val buffer = ByteArrayOutputStream()
    var total: Long = 0
        private set

    fun write(bytes: ByteArray, offset: Int, length: Int) {
        val room = limit - buffer.size()
        if (room > 0) buffer.write(bytes, offset, minOf(room, length))
        total += length
    }

    fun bytes(): ByteArray = buffer.toByteArray()
}

internal object HttpWire {
    const val MAX_HEAD_BYTES = 64 * 1024
    private const val COPY_BUFFER = 8192
    private const val CRLF = "\r\n"

    fun readHead(input: InputStream): MessageHead? {
        val raw = ByteArrayOutputStream()
        var newlines = 0
        var started = false
        while (true) {
            val value = input.read()
            if (value < 0) {
                if (!started) return null
                throw EOFException("Connection closed inside the message head")
            }
            if (!started && (value == '\r'.code || value == '\n'.code)) continue
            started = true
            raw.write(value)
            if (raw.size() > MAX_HEAD_BYTES) throw IOException("Message head larger than $MAX_HEAD_BYTES bytes")
            when (value) {
                '\n'.code -> if (++newlines == 2) break
                '\r'.code -> Unit
                else -> newlines = 0
            }
        }
        val lines = String(raw.toByteArray(), StandardCharsets.ISO_8859_1).split("\r\n", "\n").filter { it.isNotEmpty() }
        val headers = lines.drop(1).mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) null else HttpField(line.substring(0, colon).trim(), line.substring(colon + 1).trim())
        }
        return MessageHead(lines.first(), headers)
    }

    fun requestMode(head: MessageHead): BodyMode = when {
        isChunked(head) -> BodyMode.Chunked
        head.first("Content-Length")?.trim()?.toLongOrNull()?.let { it > 0 } == true ->
            BodyMode.Length(head.first("Content-Length")!!.trim().toLong())
        else -> BodyMode.None
    }

    fun responseMode(method: String, status: Int, head: MessageHead): BodyMode = when {
        method.equals("HEAD", ignoreCase = true) || status / 100 == 1 || status == 204 || status == 304 -> BodyMode.None
        isChunked(head) -> BodyMode.Chunked
        head.first("Content-Length")?.trim()?.toLongOrNull() != null ->
            head.first("Content-Length")!!.trim().toLong().let { if (it > 0) BodyMode.Length(it) else BodyMode.None }
        else -> BodyMode.UntilClose
    }

    private fun isChunked(head: MessageHead): Boolean =
        head.first("Transfer-Encoding")?.lowercase(Locale.ROOT)?.contains("chunked") == true

    fun relayBody(input: InputStream, output: OutputStream, mode: BodyMode, capture: BodyCapture) {
        when (mode) {
            BodyMode.None -> Unit
            is BodyMode.Length -> copyExactly(input, output, mode.size, capture)
            BodyMode.UntilClose -> copyUntilEnd(input, output, capture)
            BodyMode.Chunked -> relayChunked(input, output, capture)
        }
        output.flush()
    }

    private fun relayChunked(input: InputStream, output: OutputStream, capture: BodyCapture) {
        while (true) {
            val line = readLine(input) ?: throw EOFException("Connection closed inside a chunked body")
            output.write((line + CRLF).toByteArray(StandardCharsets.ISO_8859_1))
            val size = line.substringBefore(';').trim().toLongOrNull(HEX_RADIX)
                ?: throw IOException("Invalid chunk size")
            if (size == 0L) {
                while (true) {
                    val trailer = readLine(input) ?: throw EOFException("Connection closed inside the trailers")
                    output.write((trailer + CRLF).toByteArray(StandardCharsets.ISO_8859_1))
                    if (trailer.isEmpty()) return
                }
            }
            copyExactly(input, output, size, capture)
            readLine(input) ?: throw EOFException("Connection closed after a chunk")
            output.write(CRLF.toByteArray(StandardCharsets.ISO_8859_1))
        }
    }

    private fun copyExactly(input: InputStream, output: OutputStream, size: Long, capture: BodyCapture) {
        val buffer = ByteArray(COPY_BUFFER)
        var left = size
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (read < 0) throw EOFException("Connection closed inside the body")
            output.write(buffer, 0, read)
            capture.write(buffer, 0, read)
            left -= read
        }
    }

    private fun copyUntilEnd(input: InputStream, output: OutputStream, capture: BodyCapture) {
        val buffer = ByteArray(COPY_BUFFER)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            output.write(buffer, 0, read)
            capture.write(buffer, 0, read)
        }
    }

    private fun readLine(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value < 0) return if (line.size() == 0) null else throw EOFException("Truncated line")
            if (value == '\n'.code) break
            line.write(value)
            if (line.size() > MAX_HEAD_BYTES) throw IOException("Line too long")
        }
        return String(line.toByteArray(), StandardCharsets.ISO_8859_1).removeSuffix("\r")
    }

    private const val HEX_RADIX = 16
}

internal class WebSocketFrameParser(private val sink: (opcode: Int, payload: ByteArray, totalSize: Long) -> Unit, private val limit: Int) {
    private var stage = Stage.FIRST
    private var opcode = 0
    private var masked = false
    private var lengthBytes = 0
    private var length = 0L
    private var maskIndex = 0
    private val mask = ByteArray(MASK_BYTES)
    private var position = 0L
    private val payload = ByteArrayOutputStream()

    private enum class Stage { FIRST, SECOND, EXTENDED, MASK, PAYLOAD }

    fun feed(bytes: ByteArray, offset: Int, count: Int) {
        for (i in offset until offset + count) accept(bytes[i].toInt() and BYTE_MASK)
    }

    private fun accept(value: Int) {
        when (stage) {
            Stage.FIRST -> {
                opcode = value and OPCODE_MASK
                stage = Stage.SECOND
            }
            Stage.SECOND -> {
                masked = value and MASK_FLAG != 0
                val short = value and LENGTH_MASK
                length = 0
                when (short) {
                    LENGTH_16 -> beginExtended(2)
                    LENGTH_64 -> beginExtended(8)
                    else -> {
                        length = short.toLong()
                        afterLength()
                    }
                }
            }
            Stage.EXTENDED -> {
                length = (length shl 8) or value.toLong()
                if (--lengthBytes == 0) afterLength()
            }
            Stage.MASK -> {
                mask[maskIndex++] = value.toByte()
                if (maskIndex == MASK_BYTES) beginPayload()
            }
            Stage.PAYLOAD -> {
                val plain = if (masked) value xor (mask[(position % MASK_BYTES).toInt()].toInt() and BYTE_MASK) else value
                if (payload.size() < limit) payload.write(plain)
                position++
                if (position >= length) finish()
            }
        }
    }

    private fun beginExtended(bytes: Int) {
        lengthBytes = bytes
        stage = Stage.EXTENDED
    }

    private fun afterLength() {
        if (masked) {
            maskIndex = 0
            stage = Stage.MASK
        } else {
            beginPayload()
        }
    }

    private fun beginPayload() {
        position = 0
        payload.reset()
        if (length == 0L) finish() else stage = Stage.PAYLOAD
    }

    private fun finish() {
        sink(opcode, payload.toByteArray(), length)
        payload.reset()
        stage = Stage.FIRST
    }

    private companion object {
        const val BYTE_MASK = 0xFF
        const val OPCODE_MASK = 0x0F
        const val MASK_FLAG = 0x80
        const val LENGTH_MASK = 0x7F
        const val LENGTH_16 = 126
        const val LENGTH_64 = 127
        const val MASK_BYTES = 4
    }
}
