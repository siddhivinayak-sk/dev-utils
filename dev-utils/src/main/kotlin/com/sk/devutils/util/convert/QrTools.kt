package com.sk.devutils.util.convert

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.WriterException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.ExampleBinary
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.ReverseRule
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException
import javax.imageio.ImageIO

class QrGeneratorTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID, displayName = text("name"), category = UtilityCategory.GENERATION,
        summary = text("summary"), inputKind = InputKind.TEXT_OR_FILE,
        options = listOf(
            UtilityOption.Choice(ACTION, text("option.action"), listOf(GENERATE, READ), GENERATE),
            UtilityOption.IntRange(SIZE, text("option.size"), 256, 2048, 512, OptionCondition.Equals(ACTION, GENERATE)),
            UtilityOption.Choice(CORRECTION, text("option.correction"), LEVELS, "M", OptionCondition.Equals(ACTION, GENERATE))
        ),
        syntaxStyle = SyntaxStyle.NONE, isSecurityTool = false,
        inputCaptions = InputCaptions.forUtility(ID),
        keywords = listOf("qr", "qrcode", "barcode", "reader", "scan", "decode"),
        reverse = ReverseRule(ACTION, mapOf(GENERATE to READ, READ to GENERATE)),
        examples = listOf(UtilityExample("hello", "utility.qr-generator.example.hello.title", "Hello, world!", null, emptyMap()))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val action = request.options[ACTION] ?: GENERATE
        if (action !in listOf(GENERATE, READ)) {
            return listOf(UtilityFinding(ACTION, Messages.text("option.invalid.choice"), listOf(GENERATE, READ), null))
        }
        if (action == READ) return QrReaderTool().validate(request)
        val size = request.options[SIZE]
        if (size != null && size.trim().toIntOrNull() !in 256..2048) {
            return listOf(UtilityFinding(SIZE, Messages.text("option.invalid.integer", "256", "2048"),
                listOf(Messages.text("option.allowed.range", "256", "2048")), null))
        }
        val level = request.options[CORRECTION]
        if (level != null && level !in LEVELS) {
            return listOf(UtilityFinding(CORRECTION, Messages.text("option.invalid.choice"), LEVELS, null))
        }
        if (request.input.isEmpty()) return listOf(UtilityFinding(null, text("error.empty"), emptyList(), null))
        if (request.input.size > MAX_INPUT_BYTES) return listOf(UtilityFinding(null, text("error.capacity"), emptyList(), null))
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        if (request.options[ACTION] == READ) return QrReaderTool().run(request)
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val input = request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString()
        val size = request.options[SIZE]?.trim()?.toInt() ?: 512
        val correction = ErrorCorrectionLevel.valueOf(request.options[CORRECTION] ?: "M")
        val matrix = try {
            QRCodeWriter().encode(input, BarcodeFormat.QR_CODE, size, size, mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.ERROR_CORRECTION to correction,
                EncodeHintType.MARGIN to 4
            ))
        } catch (failure: WriterException) {
            throw IllegalArgumentException(text("error.capacity"), failure)
        }
        val image = BufferedImage(matrix.width, matrix.height, BufferedImage.TYPE_BYTE_BINARY)
        for (y in 0 until matrix.height) {
            if (request.cancellation.cancelled) throw CancellationException(ID)
            for (x in 0 until matrix.width) image.setRGB(x, y, if (matrix[x, y]) Color.BLACK.rgb else Color.WHITE.rgb)
        }
        val output = ByteArrayOutputStream()
        check(ImageIO.write(image, "png", output)) { text("error.png") }
        val bytes = output.toByteArray()
        return UtilityResult(bytes, SyntaxStyle.NONE, mapOf("size" to "${matrix.width} x ${matrix.height}", "correction" to correction.name),
            emptyList(), PreviewModel.Image(bytes, matrix.width, matrix.height, "PNG"), OutputKind.BINARY, "png", "image/png")
    }

    override fun supportsStreaming(): Boolean = false

    companion object {
        const val ID = "qr-generator"
        const val ACTION = "action"
        const val GENERATE = "generate"
        const val READ = "read"
        const val SIZE = "size"
        const val CORRECTION = "correction"
        private const val MAX_INPUT_BYTES = 30_000
        private val LEVELS = listOf("L", "M", "Q", "H")
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}

class QrReaderTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID, displayName = text("name"), category = UtilityCategory.INSPECTION,
        summary = text("summary"), inputKind = InputKind.IMAGE, options = emptyList(),
        syntaxStyle = SyntaxStyle.NONE, isSecurityTool = false, listed = false,
        keywords = listOf("qr", "qrcode", "barcode", "scan", "decode"),
        examples = listOf(UtilityExample("hello", "utility.qr-reader.example.hello.title", "", null, emptyMap(),
            ExampleBinary("sample-qr.png", sampleImage.copyOf())))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> = when {
        request.input.isEmpty() -> listOf(UtilityFinding(null, text("error.empty"), emptyList(), null))
        request.input.size > MAX_INPUT_BYTES -> listOf(UtilityFinding(null, text("error.size"), emptyList(), null))
        else -> emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val decoded = ImageConvertCodecs.decode(request.input, MAX_PIXELS)
        val source = decoded.image
        val image = BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, image.width, image.height)
            graphics.drawImage(source, 0, 0, null)
        } finally {
            graphics.dispose()
        }
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(image.width, image.height, pixels)))
        val result = try {
            QRCodeReader().decode(bitmap, mapOf(DecodeHintType.TRY_HARDER to true))
        } catch (failure: ReaderException) {
            throw IllegalArgumentException(text("error.notFound"), failure)
        }
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val warnings = if (decoded.frames > 1) listOf(text("warning.firstFrame")) else emptyList()
        val buffer = request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(result.text))
        val output = ByteArray(buffer.remaining()).also { buffer.get(it) }
        return UtilityResult(output, SyntaxStyle.NONE,
            mapOf("format" to "QR_CODE"), warnings, null)
    }

    override fun supportsStreaming(): Boolean = false

    companion object {
        const val ID = "qr-reader"
        private const val MAX_PIXELS = 20_000_000L
        private const val MAX_INPUT_BYTES = 20_000_000
        private fun text(key: String) = Messages.text("utility.$ID.$key")
        private val sampleImage: ByteArray by lazy {
            QrGeneratorTool().run(
                UtilityRequest("Hello, world!".toByteArray(Charsets.UTF_8), null, emptyMap(), Charsets.UTF_8,
                    CancellationToken.NEVER, ProgressSink.IGNORED)
            ).output
        }
    }
}
