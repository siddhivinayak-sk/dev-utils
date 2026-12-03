package com.sk.devutils.util.pdf

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CancellationException

class QpdfFailure(message: String) : IOException(message)

sealed interface QpdfResolution {
    data class Found(val engine: QpdfEngine) : QpdfResolution
    data class Missing(val reason: String, val remediation: String) : QpdfResolution
}

fun interface QpdfEngineProvider {
    fun resolve(configuredPath: String?): QpdfResolution
}

class QpdfProvider(private val cacheMillis: Long = CACHE_MILLIS) : QpdfEngineProvider {
    private class Entry(val at: Long, val resolution: QpdfResolution)

    private val cache = HashMap<String, Entry>()

    @Synchronized
    override fun resolve(configuredPath: String?): QpdfResolution {
        val key = configuredPath.orEmpty().trim()
        val now = System.nanoTime() / NANOS_PER_MILLI
        cache[key]?.takeIf { now - it.at < cacheMillis }?.let { return it.resolution }
        val resolution = QpdfLocator.locate(key.ifEmpty { null })
        cache[key] = Entry(now, resolution)
        return resolution
    }

    private companion object {
        const val CACHE_MILLIS = 30_000L
        const val NANOS_PER_MILLI = 1_000_000L
    }
}

object QpdfLocator {
    const val PROBE_TIMEOUT_MILLIS: Long = 10_000L
    private const val VERSION_PREFIX = "qpdf version"

    sealed interface Probe {
        data class Ok(val engine: QpdfEngine) : Probe
        data class Bad(val cause: String) : Probe
    }

    fun remediation(): String {
        val install = when (OperatingSystem.current()) {
            OperatingSystem.WINDOWS -> "Install qpdf (for example 'winget install QPDF.QPDF' or the release zip from github.com/qpdf/qpdf)"
            OperatingSystem.MAC -> "Install qpdf with 'brew install qpdf'"
            OperatingSystem.OTHER -> "Install qpdf with your package manager (for example 'sudo apt install qpdf')"
        }
        return "$install, or enter the path of the qpdf executable in the qpdf path option"
    }

    fun locate(configured: String?): QpdfResolution {
        if (configured != null) {
            return when (val probe = probe(Paths.get(configured))) {
                is Probe.Ok -> QpdfResolution.Found(probe.engine)
                is Probe.Bad -> QpdfResolution.Missing("qpdf path '$configured' is not usable: ${probe.cause}", remediation())
            }
        }
        val failures = ArrayList<String>()
        for (candidate in candidates()) {
            when (val probe = probe(candidate)) {
                is Probe.Ok -> return QpdfResolution.Found(probe.engine)
                is Probe.Bad -> failures += "$candidate: ${probe.cause}"
            }
        }
        val detail = if (failures.isEmpty()) {
            "No qpdf executable was found on the PATH or in the standard installation folders"
        } else {
            "No working qpdf executable was found (${failures.joinToString("; ")})"
        }
        return QpdfResolution.Missing(detail, remediation())
    }

    fun candidates(): List<Path> {
        val windows = OperatingSystem.current() == OperatingSystem.WINDOWS
        val name = if (windows) "qpdf.exe" else "qpdf"
        val folders = LinkedHashSet<String>()
        System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }.forEach { folders += it.trim('"') }
        if (windows) {
            windowsRoots().forEach { root -> folders += installFolders(root) }
        } else {
            folders += listOf("/usr/bin", "/usr/local/bin", "/opt/homebrew/bin", "/opt/local/bin", "/snap/bin")
        }
        return folders.mapNotNull { folder -> runCatching { Paths.get(folder, name) }.getOrNull() }
            .filter { Files.isRegularFile(it) }.distinct()
    }

    fun probe(path: Path): Probe {
        if (!Files.exists(path)) return Probe.Bad("the file does not exist")
        if (!Files.isRegularFile(path)) return Probe.Bad("it is not a file")
        if (!Files.isExecutable(path)) return Probe.Bad("it is not executable")
        val answer = try {
            ProcessRunner.run(listOf(path.toString(), "--version"), PROBE_TIMEOUT_MILLIS) { false }
        } catch (e: OcrFailure) {
            return Probe.Bad(if (e.timedOut) "it did not answer within 10 seconds" else e.message.orEmpty())
        }
        val version = firstLine(answer.output)
        if (!version.startsWith(VERSION_PREFIX, ignoreCase = true)) return Probe.Bad("it does not answer as qpdf")
        return Probe.Ok(QpdfEngine(path.toString(), version))
    }

    private fun windowsRoots(): List<Path> =
        listOfNotNull(
            System.getenv("ProgramFiles")?.let { Paths.get(it) },
            System.getenv("ProgramFiles(x86)")?.let { Paths.get(it) },
            System.getenv("LOCALAPPDATA")?.let { Paths.get(it, "Programs") }
        )

    private fun installFolders(root: Path): List<String> =
        runCatching {
            Files.newDirectoryStream(root, "qpdf*").use { stream ->
                stream.filter { Files.isDirectory(it) }.map { it.resolve("bin").toString() }
            }
        }.getOrDefault(emptyList())
}

class QpdfCheck(val linearized: Boolean, val warning: String?)

class QpdfEngine(val path: String, val version: String) {

    fun linearizeCommand(input: Path, output: Path, passwordFile: Path?): List<String> =
        listOf(path) + passwordArguments(passwordFile) + listOf("--linearize", input.toString(), output.toString())

    fun checkCommand(file: Path, passwordFile: Path?): List<String> =
        listOf(path) + passwordArguments(passwordFile) + listOf("--check", file.toString())

    fun linearize(input: Path, output: Path, passwordFile: Path?, timeoutMillis: Long, cancelled: () -> Boolean): String? {
        val result = run(linearizeCommand(input, output, passwordFile), timeoutMillis, cancelled)
        if (result.exitCode !in SUCCESS_CODES || !Files.isRegularFile(output)) {
            throw QpdfFailure("qpdf could not linearize the PDF: ${describe(result)}")
        }
        return if (result.exitCode == WARNING_CODE) "qpdf reported warnings: ${describe(result)}" else null
    }

    fun check(file: Path, passwordFile: Path?, timeoutMillis: Long, cancelled: () -> Boolean): QpdfCheck {
        val result = run(checkCommand(file, passwordFile), timeoutMillis, cancelled)
        if (result.exitCode !in SUCCESS_CODES) throw QpdfFailure("The linearized PDF failed qpdf --check: ${describe(result)}")
        val linearized = result.output.lineSequence().any { it.trim().equals(LINEARIZED_LINE, ignoreCase = true) }
        val warning = if (result.exitCode == WARNING_CODE) "qpdf --check reported warnings: ${describe(result)}" else null
        return QpdfCheck(linearized, warning)
    }

    private fun passwordArguments(passwordFile: Path?): List<String> =
        if (passwordFile == null) emptyList() else listOf("--password-file=$passwordFile")

    private fun run(command: List<String>, timeoutMillis: Long, cancelled: () -> Boolean): ProcessResult =
        try {
            ProcessRunner.run(command, timeoutMillis, cancelled)
        } catch (e: OcrFailure) {
            throw QpdfFailure("qpdf ${e.message.orEmpty()}")
        }

    private fun describe(result: ProcessResult): String =
        firstLine(result.output).ifEmpty { "exit code ${result.exitCode}" }

    private companion object {
        const val WARNING_CODE = 3
        const val LINEARIZED_LINE = "File is linearized"
        val SUCCESS_CODES = listOf(0, WARNING_CODE)
    }
}

class LinearizedPdf(val bytes: ByteArray, val engineVersion: String, val linearized: Boolean, val warnings: List<String>)

object PdfLinearizer {
    private const val INPUT_NAME = "input.pdf"
    private const val OUTPUT_NAME = "output.pdf"
    private const val PASSWORD_NAME = "password.txt"

    fun linearize(
        engine: QpdfEngine,
        input: ByteArray,
        password: String,
        timeoutMillis: Long,
        cancelled: () -> Boolean
    ): LinearizedPdf {
        val folder = PrivateTempFolder.create("devutils-qpdf-")
        try {
            val source = folder.resolve(INPUT_NAME)
            val target = folder.resolve(OUTPUT_NAME)
            Files.write(source, input)
            val passwordFile = password.takeIf { it.isNotEmpty() }?.let { writePassword(folder, it) }
            return process(engine, source, target, passwordFile, timeoutMillis, cancelled)
        } catch (e: OcrCancelled) {
            throw CancellationException(PdfOrganizerTool.ID)
        } finally {
            PrivateTempFolder.delete(folder)
        }
    }

    private fun process(
        engine: QpdfEngine,
        source: Path,
        target: Path,
        passwordFile: Path?,
        timeoutMillis: Long,
        cancelled: () -> Boolean
    ): LinearizedPdf {
        val warnings = ArrayList<String>()
        engine.linearize(source, target, passwordFile, timeoutMillis, cancelled)?.let { warnings += it }
        val check = engine.check(target, passwordFile, timeoutMillis, cancelled)
        check.warning?.let { warnings += it }
        if (!check.linearized) warnings += "qpdf did not report the result as linearized"
        return LinearizedPdf(Files.readAllBytes(target), engine.version, check.linearized, warnings)
    }

    private fun writePassword(folder: Path, password: String): Path =
        Files.write(folder.resolve(PASSWORD_NAME), password.toByteArray(Charsets.UTF_8))
}

object PrivateTempFolder {
    fun create(prefix: String): Path =
        try {
            Files.createTempDirectory(prefix, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
        } catch (e: UnsupportedOperationException) {
            Files.createTempDirectory(prefix)
        }

    fun delete(folder: Path) {
        try {
            Files.walk(folder).use { stream -> stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        } catch (e: IOException) {
            return
        }
    }
}

private enum class OperatingSystem {
    WINDOWS, MAC, OTHER;

    companion object {
        fun current(): OperatingSystem {
            val name = System.getProperty("os.name").orEmpty().lowercase()
            return when {
                name.contains("win") -> WINDOWS
                name.contains("mac") -> MAC
                else -> OTHER
            }
        }
    }
}

private fun firstLine(text: String): String =
    text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
