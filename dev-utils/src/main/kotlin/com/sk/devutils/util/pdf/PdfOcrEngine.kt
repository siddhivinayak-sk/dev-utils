package com.sk.devutils.util.pdf

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode
import org.apache.pdfbox.util.Matrix
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit

data class OcrWord(
    val text: String,
    val left: Double,
    val top: Double,
    val width: Double,
    val height: Double,
    val confidence: Double,
    val lineKey: String = "0"
)

class OcrFailure(message: String, val timedOut: Boolean = false) : IOException(message)

class OcrCancelled : RuntimeException("OCR cancelled")

interface OcrEngine {
    val path: String
    val version: String
    val languages: List<String>

    fun recognize(image: Path, languages: String, dpi: Int, timeoutMillis: Long, cancelled: () -> Boolean): List<OcrWord>
}

sealed interface OcrEngineResolution {
    data class Found(val engine: OcrEngine) : OcrEngineResolution
    data class Missing(val reason: String, val remediation: String) : OcrEngineResolution
}

fun interface OcrEngineProvider {
    fun resolve(configuredPath: String?): OcrEngineResolution
}

class TesseractProvider(private val cacheMillis: Long = CACHE_MILLIS) : OcrEngineProvider {
    private class Entry(val at: Long, val resolution: OcrEngineResolution)

    private val cache = HashMap<String, Entry>()

    @Synchronized
    override fun resolve(configuredPath: String?): OcrEngineResolution {
        val key = configuredPath.orEmpty().trim()
        val now = System.nanoTime() / NANOS_PER_MILLI
        cache[key]?.takeIf { now - it.at < cacheMillis }?.let { return it.resolution }
        val resolution = TesseractLocator.locate(key.ifEmpty { null })
        cache[key] = Entry(now, resolution)
        return resolution
    }

    private companion object {
        const val CACHE_MILLIS = 30_000L
        const val NANOS_PER_MILLI = 1_000_000L
    }
}

object TesseractLocator {
    const val PROBE_TIMEOUT_MILLIS: Long = 10_000L

    fun remediation(): String {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val install = when {
            os.contains("win") -> "Install Tesseract (for example the UB Mannheim installer, or 'winget install UB-Mannheim.TesseractOCR') and select the language data you need"
            os.contains("mac") -> "Install Tesseract with 'brew install tesseract' (add 'tesseract-lang' for more languages)"
            else -> "Install Tesseract with your package manager (for example 'sudo apt install tesseract-ocr' plus 'tesseract-ocr-<lang>' packages)"
        }
        return "$install, or enter the path of the tesseract executable in the Tesseract path option"
    }

    fun locate(configured: String?): OcrEngineResolution {
        if (configured != null) {
            return when (val probe = probe(Paths.get(configured))) {
                is Probe.Ok -> OcrEngineResolution.Found(probe.engine)
                is Probe.Bad -> OcrEngineResolution.Missing("Tesseract path '$configured' is not usable: ${probe.cause}", remediation())
            }
        }
        val failures = ArrayList<String>()
        for (candidate in candidates()) {
            when (val probe = probe(candidate)) {
                is Probe.Ok -> return OcrEngineResolution.Found(probe.engine)
                is Probe.Bad -> failures += "${candidate}: ${probe.cause}"
            }
        }
        val detail = if (failures.isEmpty()) "No tesseract executable was found on the PATH or in the standard installation folders"
        else "No working tesseract executable was found (${failures.joinToString("; ")})"
        return OcrEngineResolution.Missing(detail, remediation())
    }

    fun candidates(): List<Path> {
        val windows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
        val names = if (windows) listOf("tesseract.exe") else listOf("tesseract")
        val folders = LinkedHashSet<String>()
        System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }.forEach { folders += it.trim('"') }
        if (windows) {
            listOf("ProgramFiles", "ProgramFiles(x86)").forEach { variable ->
                System.getenv(variable)?.let { folders += "$it\\Tesseract-OCR" }
            }
            System.getenv("LOCALAPPDATA")?.let { folders += "$it\\Programs\\Tesseract-OCR" }
        } else {
            folders += listOf("/usr/bin", "/usr/local/bin", "/opt/homebrew/bin", "/opt/local/bin", "/snap/bin")
        }
        return folders.flatMap { folder -> names.map { runCatching { Paths.get(folder, it) }.getOrNull() } }
            .filterNotNull().filter { Files.isRegularFile(it) }.distinct()
    }

    sealed interface Probe {
        data class Ok(val engine: OcrEngine) : Probe
        data class Bad(val cause: String) : Probe
    }

    fun probe(path: Path): Probe {
        if (!Files.exists(path)) return Probe.Bad("the file does not exist")
        if (!Files.isRegularFile(path)) return Probe.Bad("it is not a file")
        if (!Files.isExecutable(path)) return Probe.Bad("it is not executable")
        val version = try {
            ProcessRunner.run(listOf(path.toString(), "--version"), PROBE_TIMEOUT_MILLIS) { false }
        } catch (e: OcrFailure) {
            return Probe.Bad(if (e.timedOut) "it did not answer within 10 seconds" else e.message.orEmpty())
        }
        val first = version.output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        if (!first.lowercase().startsWith("tesseract")) return Probe.Bad("it does not answer as Tesseract")
        val listing = try {
            ProcessRunner.run(listOf(path.toString(), "--list-langs"), PROBE_TIMEOUT_MILLIS) { false }
        } catch (e: OcrFailure) {
            return Probe.Bad("the installed languages could not be listed: ${e.message}")
        }
        val languages = listing.output.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("List of", ignoreCase = true) && !it.contains(' ') && !it.contains(':') }
            .filter { it != "osd" }.toList()
        if (languages.isEmpty()) return Probe.Bad("no language data (tessdata) is installed or TESSDATA_PREFIX points to a folder without .traineddata files")
        return Probe.Ok(TesseractEngine(path.toString(), first, languages))
    }
}

class ProcessResult(val exitCode: Int, val output: String)

object ProcessRunner {
    fun run(command: List<String>, timeoutMillis: Long, cancelled: () -> Boolean): ProcessResult {
        val out = Files.createTempFile("ocr-out", ".txt")
        try {
            val builder = ProcessBuilder(command)
            builder.redirectErrorStream(true)
            builder.redirectOutput(out.toFile())
            builder.redirectInput(ProcessBuilder.Redirect.from(nullDevice()))
            val process = try {
                builder.start()
            } catch (e: IOException) {
                throw OcrFailure("could not start '${command.first()}': ${e.message}")
            }
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            try {
                while (!process.waitFor(POLL_MILLIS, TimeUnit.MILLISECONDS)) {
                    if (cancelled()) {
                        process.destroyForcibly()
                        process.waitFor(WAIT_KILL_MILLIS, TimeUnit.MILLISECONDS)
                        throw OcrCancelled()
                    }
                    if (System.nanoTime() > deadline) {
                        process.destroyForcibly()
                        process.waitFor(WAIT_KILL_MILLIS, TimeUnit.MILLISECONDS)
                        throw OcrFailure("timed out after ${timeoutMillis / MILLIS_PER_SECOND} seconds", timedOut = true)
                    }
                }
            } catch (e: InterruptedException) {
                process.destroyForcibly()
                Thread.currentThread().interrupt()
                throw OcrCancelled()
            }
            return ProcessResult(process.exitValue(), String(Files.readAllBytes(out), Charsets.UTF_8))
        } finally {
            Files.deleteIfExists(out)
        }
    }

    private fun nullDevice(): File =
        File(if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) "NUL" else "/dev/null")

    private const val POLL_MILLIS = 50L
    private const val WAIT_KILL_MILLIS = 2_000L
    private const val MILLIS_PER_SECOND = 1000
}

class TesseractEngine(
    override val path: String,
    override val version: String,
    override val languages: List<String>
) : OcrEngine {

    override fun recognize(image: Path, languages: String, dpi: Int, timeoutMillis: Long, cancelled: () -> Boolean): List<OcrWord> {
        val command = listOf(path, image.toString(), "stdout", "-l", languages, "--dpi", dpi.toString(), "tsv")
        val result = ProcessRunner.run(command, timeoutMillis, cancelled)
        if (result.exitCode != 0) {
            throw OcrFailure("Tesseract exited with code ${result.exitCode}: ${result.output.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()}")
        }
        return parseTsv(result.output)
    }

    companion object {
        private const val COLUMNS = 12
        private const val WORD_LEVEL = "5"

        fun parseTsv(tsv: String): List<OcrWord> {
            val words = ArrayList<OcrWord>()
            for (line in tsv.lineSequence()) {
                val cells = line.trimEnd('\r').split('\t', limit = COLUMNS)
                if (cells.size < COLUMNS || cells[0] != WORD_LEVEL) continue
                val text = cells[11].trim()
                if (text.isEmpty()) continue
                val left = cells[6].toDoubleOrNull() ?: continue
                val top = cells[7].toDoubleOrNull() ?: continue
                val width = cells[8].toDoubleOrNull() ?: continue
                val height = cells[9].toDoubleOrNull() ?: continue
                words += OcrWord(text, left, top, width, height, cells[10].toDoubleOrNull() ?: -1.0, "${cells[2]}.${cells[3]}.${cells[4]}")
            }
            return words
        }
    }
}

object PdfOcrTextLayer {
    private const val POINTS_PER_INCH = 72.0
    private const val FULL_TURN = 360

    fun add(document: PDDocument, page: PDPage, words: List<OcrWord>, dpi: Int) {
        if (words.isEmpty()) return
        val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
        val box = page.cropBox
        val rotation = ((page.rotation % FULL_TURN) + FULL_TURN) % FULL_TURN
        val scale = POINTS_PER_INCH / dpi
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, false, true).use { cs ->
            for (word in words) {
                val text = encodable(font, word.text)
                if (text.isEmpty()) continue
                val natural = font.getStringWidth(text) / WIDTH_UNITS
                val displayWidth = (word.width * scale).toFloat()
                val displayHeight = (word.height * scale).toFloat()
                if (displayWidth <= 0f || displayHeight <= 0f || natural <= 0f) continue
                val size = displayHeight.coerceAtLeast(1f)
                val dx = word.left * scale
                val dy = (word.top + word.height) * scale
                val w = box.width.toDouble()
                val h = box.height.toDouble()
                val (u, v, cos, sin) = when (rotation) {
                    QUARTER -> Quad(dy, dx, 0.0, 1.0)
                    HALF -> Quad(w - dx, dy, -1.0, 0.0)
                    THREE_QUARTERS -> Quad(w - dy, h - dx, 0.0, -1.0)
                    else -> Quad(dx, h - dy, 1.0, 0.0)
                }
                val x = box.lowerLeftX + u
                val y = box.lowerLeftY + v
                cs.beginText()
                cs.setRenderingMode(RenderingMode.NEITHER)
                cs.setFont(font, size)
                cs.setHorizontalScaling((displayWidth / (natural * size) * PERCENT).toFloat().coerceIn(MIN_SCALE, MAX_SCALE))
                cs.setTextMatrix(Matrix(cos.toFloat(), sin.toFloat(), (-sin).toFloat(), cos.toFloat(), x.toFloat(), y.toFloat()))
                cs.showText(text)
                cs.endText()
            }
        }
    }

    private data class Quad(val u: Double, val v: Double, val cos: Double, val sin: Double)

    fun encodable(font: PDType1Font, text: String): String {
        val result = StringBuilder()
        text.codePoints().forEach { cp ->
            val piece = String(Character.toChars(cp))
            val ok = try {
                font.encode(piece)
                true
            } catch (e: IllegalArgumentException) {
                false
            }
            result.append(if (ok) piece else "?")
        }
        return result.toString()
    }

    private const val WIDTH_UNITS = 1000f
    private const val PERCENT = 100.0
    private const val MIN_SCALE = 1f
    private const val MAX_SCALE = 1000f
    private const val QUARTER = 90
    private const val HALF = 180
    private const val THREE_QUARTERS = 270
}
