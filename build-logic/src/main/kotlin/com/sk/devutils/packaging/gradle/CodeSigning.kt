package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.EnvironmentReader
import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.SigningConfiguration
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.logging.Logger
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Packaging tasks that apply the optional Signing_Configuration (Requirement 13): `prepareAppClasspath`,
 * `appImage`, and the Native_Installer tasks.
 *
 * Secret handling and the configuration cache: the secret values are never task properties. The task action
 * reads them at execution time with [SigningConfiguration.fromEnvironment] over [EnvironmentReader.SYSTEM], so
 * they reach neither the configuration cache nor the execution history. The only input is [signingState], the
 * secret-free [SigningConfiguration.inputFingerprint] (on/off per OS, timestamp URL, optional parts present)
 * from [SigningStateValueSource]; it is evaluated when the task's inputs are fingerprinted, so toggling signing
 * reruns the tasks without invalidating the configuration cache entry.
 */
interface UsesSigning : Task {
    /** Secret-free signing summary; an input so turning signing on or off reruns the task. */
    @get:Input
    val signingState: Property<String>

    /** Prints the unsigned notice once per build. */
    @get:Internal
    val signingNotice: Property<SigningNoticeService>
}

/**
 * Reads the Signing_Configuration at execution time, fails on [SigningConfiguration.problems] for [os], and
 * prints the unsigned notice (once per build) when signing is off for [os] and [announceUnsigned] is set.
 */
fun UsesSigning.resolveSigning(os: OsFamily, announceUnsigned: Boolean = true): SigningConfiguration {
    val configuration = SigningConfiguration.fromEnvironment(EnvironmentReader.SYSTEM)
    val problems = configuration.problems(os)
    if (problems.isNotEmpty()) {
        throw GradleException("The Signing_Configuration is incomplete:\n" + problems.joinToString("\n") { "- $it" })
    }
    if (announceUnsigned && !configuration.isEnabledFor(os)) {
        signingNotice.get().printOnce(logger, configuration.unsignedNotice(os))
    }
    return configuration
}

/** Prints the unsigned notice at most once per build, whichever packaging task runs first. */
abstract class SigningNoticeService : BuildService<BuildServiceParameters.None> {
    private val printed = AtomicBoolean(false)

    fun printOnce(logger: Logger, message: String) {
        if (printed.compareAndSet(false, true)) logger.lifecycle(message)
    }

    companion object {
        const val NAME = "devutilsSigningNotice"

        fun register(project: Project): Provider<SigningNoticeService> =
            project.gradle.sharedServices.registerIfAbsent(NAME, SigningNoticeService::class.java) {}
    }
}

/** The secret-free [SigningConfiguration.inputFingerprint] of the process environment. */
abstract class SigningStateValueSource : ValueSource<String, ValueSourceParameters.None> {
    override fun obtain(): String = SigningConfiguration.fromEnvironment(EnvironmentReader.SYSTEM).inputFingerprint()

    companion object {
        fun provider(project: Project): Provider<String> = project.providers.of(SigningStateValueSource::class.java) {}
    }
}

/**
 * Pure argument building and file selection for the signing tools: `signtool` (Windows), `codesign`,
 * `xcrun notarytool`, and `xcrun stapler` (macOS), and the jpackage macOS signing options.
 */
object SigningCommands {

    /**
     * jpackage macOS signing options. JDK 25 jpackage takes the full identity through
     * `--mac-app-image-sign-identity` (passed to `codesign --sign`, which uses the hardened runtime) and
     * `--mac-installer-sign-identity` (passed to `productbuild --sign`); these cannot be combined with
     * `--mac-signing-key-user-name`, which only takes the team-name portion.
     */
    data class MacJpackageSigning(val appImageIdentity: String?, val installerIdentity: String?, val keychain: String?) {
        fun arguments(): List<String> = buildList {
            add("--mac-sign")
            appImageIdentity?.let { add("--mac-app-image-sign-identity"); add(it) }
            installerIdentity?.let { add("--mac-installer-sign-identity"); add(it) }
            keychain?.let { add("--mac-signing-keychain"); add(it) }
        }
    }

    /**
     * The jpackage signing options for the App_Image ([format] `null`) or a macOS installer [format]: the
     * Application identity for the App_Image and the DMG, the Installer identity for the PKG. `null` when [mac]
     * is `null` or the PKG has no Installer identity.
     */
    fun macJpackageSigning(mac: SigningConfiguration.MacSigning?, format: InstallerFormat?): MacJpackageSigning? {
        mac ?: return null
        return when (format) {
            null, InstallerFormat.DMG -> MacJpackageSigning(mac.appIdentity, null, mac.keychain)
            InstallerFormat.PKG -> mac.installerIdentity?.let { MacJpackageSigning(null, it, mac.keychain) }
            else -> null
        }
    }

    /** `signtool sign /fd SHA256 /f <pfx> [/p <password>] /tr <timestamp> /td SHA256 <files>`. */
    fun signtoolArguments(certificate: File, password: String, timestampUrl: String, files: List<File>): List<String> = buildList {
        add("sign")
        add("/fd"); add("SHA256")
        add("/f"); add(certificate.absolutePath)
        if (password.isNotEmpty()) { add("/p"); add(password) }
        add("/tr"); add(timestampUrl)
        add("/td"); add("SHA256")
        files.forEach { add(it.absolutePath) }
    }

    /** `codesign --force --timestamp [--options runtime] --sign <identity> [--keychain <keychain>] <files>`. */
    fun codesignArguments(identity: String, keychain: String?, files: List<File>, hardenedRuntime: Boolean): List<String> = buildList {
        add("--force")
        add("--timestamp")
        if (hardenedRuntime) { add("--options"); add("runtime") }
        add("--sign"); add(identity)
        keychain?.let { add("--keychain"); add(it) }
        files.forEach { add(it.absolutePath) }
    }

    /** `xcrun notarytool submit <file> --apple-id <id> --team-id <team> --password <password> --wait`. */
    fun notarySubmitArguments(file: File, notarization: SigningConfiguration.Notarization): List<String> = listOf(
        "notarytool", "submit", file.absolutePath,
        "--apple-id", notarization.appleId,
        "--team-id", notarization.teamId,
        "--password", notarization.password,
        "--wait",
    )

    /** `xcrun stapler staple <file>`. */
    fun staplerArguments(file: File): List<String> = listOf("stapler", "staple", file.absolutePath)

    /** True when `notarytool submit --wait` output reports `status: Accepted` (it can exit 0 for `Invalid`). */
    fun notarizationAccepted(output: String): Boolean =
        output.lines().any { it.trim().matches(Regex("""(?i)status:\s*accepted""")) }

    /** The Windows Launchers of the App_Image: `<appName>.exe` and `<consoleLauncherName>.exe`. */
    fun windowsLaunchers(appImage: File, appName: String, consoleLauncherName: String): List<File> =
        listOf(appImage.resolve("$appName.exe"), appImage.resolve("$consoleLauncherName.exe"))

    /**
     * True when JAR entry [name] is a macOS Native_Library: `*.dylib`, `*.jnilib`, or a DuckDB
     * `libduckdb_java.so_osx_*` / `libduckdb_java.so_macos_*` library.
     */
    fun isMacNativeLibraryEntry(name: String): Boolean {
        if (name.endsWith("/")) return false
        val fileName = name.substringAfterLast('/')
        return fileName.endsWith(".dylib") || fileName.endsWith(".jnilib") ||
            fileName.startsWith("libduckdb_java.so_osx_") || fileName.startsWith("libduckdb_java.so_macos_")
    }

    /** True when JAR entry [name] belongs to a `jarsigner` signature: a `.SF`, `.RSA`, `.DSA`, or `.EC` file directly in `META-INF/`. */
    fun isJarSignatureEntry(name: String): Boolean {
        val upper = name.uppercase()
        return upper.startsWith("META-INF/") && upper.count { it == '/' } == 1 &&
            listOf(".SF", ".RSA", ".DSA", ".EC").any { upper.endsWith(it) }
    }

    /**
     * Candidate `signtool.exe` files in search order: [onPath] (from the `PATH`) first, then
     * `<Program Files>\Windows Kits\10\bin\<version>\x64\signtool.exe` for `%ProgramFiles(x86)%` and
     * `%ProgramFiles%`, highest SDK version first. [listDirectories] lists sub-directories.
     */
    fun signtoolCandidates(
        onPath: File?,
        environment: Map<String, String>,
        listDirectories: (File) -> List<File>,
    ): List<File> {
        fun env(name: String) = environment.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        val kits = listOfNotNull(env("ProgramFiles(x86)"), env("ProgramFiles")).distinct()
            .map { File(it).resolve("Windows Kits").resolve("10").resolve("bin") }
            .flatMap { bin -> listDirectories(bin).filter { parseVersion(it.name) != null } }
            .sortedWith(compareByDescending<File, List<Int>>(versionComparator) { parseVersion(it.name)!! })
            .map { it.resolve("x64").resolve("signtool.exe") }
        return listOfNotNull(onPath) + kits
    }

    private fun parseVersion(name: String): List<Int>? =
        name.split('.').takeIf { parts -> parts.size >= 2 && parts.all { part -> part.isNotEmpty() && part.all(Char::isDigit) } }
            ?.map { it.toInt() }

    private val versionComparator = Comparator<List<Int>> { a, b ->
        (0 until maxOf(a.size, b.size)).asSequence()
            .map { a.getOrElse(it) { 0 }.compareTo(b.getOrElse(it) { 0 }) }
            .firstOrNull { it != 0 } ?: 0
    }

    /**
     * Rewrites [jar] into [output] with the entries named in [replacements] replaced by the given files' bytes.
     * Entry order, timestamps, and compression methods are kept; every other entry is copied unchanged.
     */
    fun repackJar(jar: File, replacements: Map<String, File>, output: File) {
        ZipFile(jar).use { zip ->
            ZipOutputStream(output.outputStream().buffered()).use { out ->
                zip.entries().asSequence().forEach { entry ->
                    val replacement = replacements[entry.name]
                    if (replacement == null) {
                        val copy = ZipEntry(entry).apply { if (method == ZipEntry.DEFLATED) compressedSize = -1 }
                        out.putNextEntry(copy)
                        zip.getInputStream(entry).use { it.copyTo(out) }
                    } else {
                        val bytes = replacement.readBytes()
                        val updated = ZipEntry(entry.name).apply {
                            time = entry.time
                            method = entry.method
                            if (method == ZipEntry.STORED) {
                                size = bytes.size.toLong()
                                compressedSize = bytes.size.toLong()
                                crc = CRC32().apply { update(bytes) }.value
                            }
                        }
                        out.putNextEntry(updated)
                        out.write(bytes)
                    }
                    out.closeEntry()
                }
            }
        }
    }
}

/**
 * Runs a signing tool with [ProcessBuilder] instead of Gradle's exec, because Gradle logs the full command line
 * at `--info` and the `signtool` and `notarytool` command lines carry secrets. The command line is never logged;
 * on failure the tool's combined output is reported with [redact] applied (Requirements 13.7, 13.9).
 */
class SigningToolRunner(private val redact: (String) -> String) {

    /** Runs [executable] with [arguments]; returns the redacted output or fails with it. */
    fun run(tool: String, executable: String, arguments: List<String>, workingDirectory: File? = null): String {
        val process = try {
            ProcessBuilder(listOf(executable) + arguments).redirectErrorStream(true).apply {
                workingDirectory?.let { directory(it) }
            }.start()
        } catch (e: IOException) {
            throw GradleException("Cannot start $tool: ${redact(e.message.orEmpty())}")
        }
        process.outputStream.close()
        val output = redact(process.inputStream.readBytes().toString(Charsets.UTF_8)).trim()
        val exitCode = process.waitFor()
        if (exitCode != 0) throw GradleException("$tool failed with exit code $exitCode:\n$output")
        return output
    }
}

/** Applies the [configuration] signing steps; every tool runs through [SigningToolRunner]. */
class CodeSigner(
    private val configuration: SigningConfiguration,
    private val logger: Logger,
    private val environment: Map<String, String> = System.getenv(),
) {
    private val runner = SigningToolRunner(configuration::redact)

    /** Signs [files] with `signtool` and the Windows certificate (Requirement 13.4). */
    fun signWindows(files: List<File>) {
        val windows = configuration.windows ?: error("Windows signing is off")
        files.filterNot { it.isFile }.takeIf { it.isNotEmpty() }?.let { missing ->
            throw GradleException("Cannot sign missing files: ${missing.joinToString { it.name }}")
        }
        val signtool = findSigntool()
        val bytes = try {
            Base64.getDecoder().decode(windows.certificateBase64.filterNot(Char::isWhitespace))
        } catch (e: IllegalArgumentException) {
            throw GradleException("${SigningConfiguration.WIN_CERT_BASE64} is not valid Base64.")
        }
        val pfx = Files.createTempFile("devutils-signing", ".pfx").toFile()
        try {
            pfx.writeBytes(bytes)
            runner.run(
                "signtool",
                signtool.absolutePath,
                SigningCommands.signtoolArguments(pfx, windows.certificatePassword, windows.timestampUrl, files),
            )
        } finally {
            if (!pfx.delete()) pfx.deleteOnExit()
        }
        logger.lifecycle("Signed {} with signtool: {}", if (files.size == 1) "1 file" else "${files.size} files", files.joinToString { it.name })
    }

    private fun findSigntool(): File {
        val onPath = ToolProbe.hostSearchPath(OsFamily.WINDOWS, environment, null).find("signtool")
        val listDirectories = { dir: File -> dir.listFiles { file -> file.isDirectory }?.toList().orEmpty() }
        return SigningCommands.signtoolCandidates(onPath, environment, listDirectories).firstOrNull { it.isFile }
            ?: throw GradleException(
                "Windows signing is on but signtool.exe was not found on PATH or under " +
                    "'Windows Kits\\10\\bin\\<version>\\x64'. Install the Windows SDK signing tools.",
            )
    }

    /** Signs [files] with `codesign` and the Developer ID Application identity. */
    fun signMac(files: List<File>, hardenedRuntime: Boolean) {
        val mac = configuration.mac ?: error("macOS signing is off")
        runner.run("codesign", "codesign", SigningCommands.codesignArguments(mac.appIdentity, mac.keychain, files, hardenedRuntime))
        logger.lifecycle("Signed {} with codesign", files.joinToString { it.name })
    }

    /** Submits [file] for notarization, waits, checks the status, and staples the ticket (Requirement 13.6). */
    fun notarizeAndStaple(file: File) {
        val notarization = configuration.mac?.notarization ?: error("Notarization is off")
        val output = runner.run("xcrun notarytool", "xcrun", SigningCommands.notarySubmitArguments(file, notarization))
        if (!SigningCommands.notarizationAccepted(output)) {
            throw GradleException(
                "Notarization of ${file.name} was not accepted. Run 'xcrun notarytool log <submission id>' for details:\n$output",
            )
        }
        runner.run("xcrun stapler", "xcrun", SigningCommands.staplerArguments(file))
        logger.lifecycle("Notarized and stapled {}", file.name)
    }

    /**
     * Signs every macOS Native_Library inside [jars] with the hardened runtime: extracts the entries into
     * [workDirectory], runs `codesign`, and repacks each JAR in place (Requirement 8.7). Returns the number of
     * signed libraries. Fails for a `jarsigner`-signed JAR, whose signature the repack would break.
     */
    fun signNativeLibrariesInJars(jars: List<File>, workDirectory: File): Int = jars.sumOf { jar ->
        val entries = ZipFile(jar).use { zip -> zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toList() }
        val natives = entries.filter(SigningCommands::isMacNativeLibraryEntry)
        if (natives.isEmpty()) return@sumOf 0
        if (entries.any(SigningCommands::isJarSignatureEntry)) {
            throw GradleException("${jar.name} is signed with jarsigner; signing its Native_Libraries would break that signature.")
        }
        val extractDirectory = workDirectory.resolve("jar-natives").resolve(jar.nameWithoutExtension)
        extractDirectory.deleteRecursively()
        val extracted = ZipFile(jar).use { zip ->
            natives.associateWith { name ->
                val target = extractDirectory.resolve(name).normalize()
                if (!target.toPath().startsWith(extractDirectory.toPath().normalize())) {
                    throw GradleException("${jar.name} has an entry outside the JAR root: $name")
                }
                target.parentFile.mkdirs()
                zip.getInputStream(zip.getEntry(name)).use { input -> target.outputStream().use { input.copyTo(it) } }
                target
            }
        }
        signMac(extracted.values.toList(), hardenedRuntime = true)
        val repacked = workDirectory.resolve("${jar.name}.signed")
        SigningCommands.repackJar(jar, extracted, repacked)
        Files.move(repacked.toPath(), jar.toPath(), StandardCopyOption.REPLACE_EXISTING)
        extractDirectory.deleteRecursively()
        natives.size
    }
}
