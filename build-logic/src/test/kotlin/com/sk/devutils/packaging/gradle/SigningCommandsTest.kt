package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.EnvironmentReader
import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.SigningConfiguration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class SigningCommandsTest {

    private val dir = File("/work")

    private val macEnvironment = mapOf(
        SigningConfiguration.MAC_APP_IDENTITY to "Developer ID Application: SK (TEAM123)",
        SigningConfiguration.MAC_INSTALLER_IDENTITY to "Developer ID Installer: SK (TEAM123)",
        SigningConfiguration.MAC_KEYCHAIN to "build.keychain",
        SigningConfiguration.MAC_NOTARY_APPLE_ID to "dev@example.com",
        SigningConfiguration.MAC_NOTARY_TEAM_ID to "TEAM123",
        SigningConfiguration.MAC_NOTARY_PASSWORD to "notary-secret",
    )

    private fun configuration(values: Map<String, String>) = SigningConfiguration.fromEnvironment(EnvironmentReader.of(values))

    @Test
    fun `signtool signs with SHA256 digests and an RFC 3161 timestamp`() {
        val files = listOf(dir.resolve("Dev Utils.exe"), dir.resolve("dev-utils-console.exe"))
        assertEquals(
            listOf(
                "sign", "/fd", "SHA256", "/f", dir.resolve("cert.pfx").absolutePath, "/p", "pw",
                "/tr", "http://ts.example", "/td", "SHA256",
            ) + files.map { it.absolutePath },
            SigningCommands.signtoolArguments(dir.resolve("cert.pfx"), "pw", "http://ts.example", files),
        )
        assertFalse("/p" in SigningCommands.signtoolArguments(dir.resolve("cert.pfx"), "", "http://ts.example", files))
        assertEquals(
            listOf(dir.resolve("Dev Utils/Dev Utils.exe"), dir.resolve("Dev Utils/dev-utils-console.exe")),
            SigningCommands.windowsLaunchers(dir.resolve("Dev Utils"), "Dev Utils", "dev-utils-console"),
        )
    }

    @Test
    fun `codesign uses the hardened runtime for libraries and the keychain when given`() {
        val lib = dir.resolve("libwebp-imageio.dylib")
        assertEquals(
            listOf("--force", "--timestamp", "--options", "runtime", "--sign", "ID", "--keychain", "kc", lib.absolutePath),
            SigningCommands.codesignArguments("ID", "kc", listOf(lib), hardenedRuntime = true),
        )
        assertEquals(
            listOf("--force", "--timestamp", "--sign", "ID", lib.absolutePath),
            SigningCommands.codesignArguments("ID", null, listOf(lib), hardenedRuntime = false),
        )
    }

    @Test
    fun `notarization submits, waits, and staples`() {
        val dmg = dir.resolve("dev-utils-1.0.0-macos-arm64.dmg")
        val notarization = configuration(macEnvironment).mac!!.notarization!!
        assertEquals(
            listOf(
                "notarytool", "submit", dmg.absolutePath, "--apple-id", "dev@example.com", "--team-id", "TEAM123",
                "--password", "notary-secret", "--wait",
            ),
            SigningCommands.notarySubmitArguments(dmg, notarization),
        )
        assertEquals(listOf("stapler", "staple", dmg.absolutePath), SigningCommands.staplerArguments(dmg))
        assertTrue(SigningCommands.notarizationAccepted("Processing complete\n  id: 1234\n  status: Accepted\n"))
        assertFalse(SigningCommands.notarizationAccepted("Processing complete\n  id: 1234\n  status: Invalid\n"))
    }

    @Test
    fun `jpackage uses the application identity for the app image and dmg and the installer identity for the pkg`() {
        val mac = configuration(macEnvironment).mac
        val app = SigningCommands.macJpackageSigning(mac, null)!!
        assertEquals(
            listOf("--mac-sign", "--mac-app-image-sign-identity", "Developer ID Application: SK (TEAM123)", "--mac-signing-keychain", "build.keychain"),
            app.arguments(),
        )
        assertEquals(app, SigningCommands.macJpackageSigning(mac, InstallerFormat.DMG))
        assertEquals(
            listOf("--mac-sign", "--mac-installer-sign-identity", "Developer ID Installer: SK (TEAM123)", "--mac-signing-keychain", "build.keychain"),
            SigningCommands.macJpackageSigning(mac, InstallerFormat.PKG)!!.arguments(),
        )
        val appOnly = configuration(mapOf(SigningConfiguration.MAC_APP_IDENTITY to "Developer ID Application: SK (TEAM123)")).mac
        assertNull(SigningCommands.macJpackageSigning(appOnly, InstallerFormat.PKG))
        assertNull(SigningCommands.macJpackageSigning(null, null))
    }

    @Test
    fun `signing options are appended to the macos jpackage arguments only when present`() {
        val signing = SigningCommands.MacJpackageSigning("APP", null, null)
        val image = AppImageTask.AppImageSpec(
            os = OsFamily.MACOS, appName = "Dev Utils", appVersion = "1.2.3", inputDirectory = dir, mainJar = "a.jar",
            mainClass = AppImageTask.DEFAULT_MAIN_CLASS, runtimeImage = dir, javaOptions = emptyList(), icon = dir,
            vendor = "SK", copyright = "c", description = "d", macBundleId = "com.sk.devutils", appContent = emptyList(),
            consoleLauncherName = "dev-utils-console", consoleLauncherProperties = dir, destination = dir,
        )
        val unsigned = AppImageTask.jpackageArguments(image)
        assertEquals(unsigned + signing.arguments(), AppImageTask.jpackageArguments(image.copy(macSigning = signing)))
        listOf(OsFamily.LINUX, OsFamily.WINDOWS).forEach { os ->
            assertTrue(AppImageTask.jpackageArguments(image.copy(os = os, macSigning = signing)).none { it.startsWith("--mac") }, os.name)
        }

        val installer = NativeInstallerTask.InstallerSpec(
            format = InstallerFormat.PKG, appName = "Dev Utils", appVersion = "1.2.3", appImage = dir, icon = dir,
            vendor = "SK", copyright = "c", description = "d", homepage = "h", license = "l", macBundleId = "id",
            macInstallDirectory = "/Applications", winUpgradeUuid = "u", winMenuGroup = "g", linuxPackageName = "p",
            linuxMenuGroup = "m", linuxAppCategory = "c", destination = dir,
        )
        val pkgSigning = SigningCommands.MacJpackageSigning(null, "INSTALLER", null)
        assertEquals(
            NativeInstallerTask.jpackageArguments(installer) + pkgSigning.arguments(),
            NativeInstallerTask.jpackageArguments(installer.copy(macSigning = pkgSigning)),
        )
    }

    @Test
    fun `macos native libraries inside jars are recognised by name`() {
        listOf(
            "native/Mac/aarch64/libwebp-imageio.dylib", "libfoo.jnilib",
            "libduckdb_java.so_osx_universal", "libduckdb_java.so_macos_arm64",
        ).forEach { assertTrue(SigningCommands.isMacNativeLibraryEntry(it), it) }
        listOf(
            "libduckdb_java.so_linux_amd64", "libduckdb_java.so_windows_amd64", "native/Windows/x86_64/webp-imageio.dll",
            "native/Linux/x86_64/libwebp-imageio.so", "com/example/A.class", "native/Mac/",
        ).forEach { assertFalse(SigningCommands.isMacNativeLibraryEntry(it), it) }
        assertTrue(SigningCommands.isJarSignatureEntry("META-INF/SIGNER.SF"))
        assertTrue(SigningCommands.isJarSignatureEntry("META-INF/signer.rsa"))
        assertFalse(SigningCommands.isJarSignatureEntry("META-INF/MANIFEST.MF"))
        assertFalse(SigningCommands.isJarSignatureEntry("META-INF/versions/9/X.SF"))
    }

    @Test
    fun `signtool is taken from PATH first, then the highest Windows SDK version`() {
        val x86 = File("C:/Program Files (x86)")
        val bin = x86.resolve("Windows Kits/10/bin")
        val versions = listOf("10.0.19041.0", "10.0.26100.0", "10.0.22621.0", "arm64", "x64").map { bin.resolve(it) }
        val list = { directory: File -> if (directory == bin) versions else emptyList() }
        val environment = mapOf("ProgramFiles(x86)" to x86.path)

        assertEquals(
            listOf("10.0.26100.0", "10.0.22621.0", "10.0.19041.0").map { bin.resolve(it).resolve("x64/signtool.exe") },
            SigningCommands.signtoolCandidates(null, environment, list),
        )
        val onPath = File("C:/tools/signtool.exe")
        assertEquals(onPath, SigningCommands.signtoolCandidates(onPath, environment, list).first())
    }

    @Test
    fun `redaction removes every secret and masking never shows a value`() {
        val values = macEnvironment + mapOf(
            SigningConfiguration.WIN_CERT_BASE64 to "QUJDREVGRw==",
            SigningConfiguration.WIN_CERT_PASSWORD to "pfx-secret",
        )
        val configuration = configuration(values)
        val output = "SignTool Error: password pfx-secret rejected; cert QUJDREVGRw==; notary notary-secret for dev@example.com"
        val redacted = configuration.redact(output)
        listOf("pfx-secret", "QUJDREVGRw==", "notary-secret", "dev@example.com").forEach { assertFalse(it in redacted, redacted) }
        assertTrue(redacted.startsWith("SignTool Error: password ****"))
        assertEquals("a **** b", SigningConfiguration.redact("a secret b", listOf("", "secret")))

        val text = configuration.toString()
        values.values.forEach { assertFalse(it in text, text) }
    }

    @Test
    fun `repacking replaces the signed entries and keeps order and methods`(@TempDir root: File) {
        val jar = root.resolve("webp.jar")
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("META-INF/MANIFEST.MF")); zip.write("Manifest-Version: 1.0\n".toByteArray()); zip.closeEntry()
            val stored = "old-dylib".toByteArray()
            zip.putNextEntry(ZipEntry("native/Mac/aarch64/lib.dylib").apply {
                method = ZipEntry.STORED; size = stored.size.toLong(); compressedSize = size
                crc = CRC32().apply { update(stored) }.value
            })
            zip.write(stored); zip.closeEntry()
            zip.putNextEntry(ZipEntry("native/Mac/x86_64/lib.dylib")); zip.write("old-x64".toByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("A.class")); zip.write(byteArrayOf(1, 2, 3)); zip.closeEntry()
        }
        val arm = root.resolve("arm.dylib").apply { writeText("signed-arm64-dylib") }
        val x64 = root.resolve("x64.dylib").apply { writeText("signed-x64") }
        val output = root.resolve("out.jar")

        SigningCommands.repackJar(jar, mapOf("native/Mac/aarch64/lib.dylib" to arm, "native/Mac/x86_64/lib.dylib" to x64), output)

        ZipFile(output).use { zip ->
            val entries = zip.entries().toList()
            assertEquals(listOf("META-INF/MANIFEST.MF", "native/Mac/aarch64/lib.dylib", "native/Mac/x86_64/lib.dylib", "A.class"), entries.map { it.name })
            fun text(name: String) = zip.getInputStream(zip.getEntry(name)).readBytes().toString(Charsets.UTF_8)
            assertEquals("signed-arm64-dylib", text("native/Mac/aarch64/lib.dylib"))
            assertEquals("signed-x64", text("native/Mac/x86_64/lib.dylib"))
            assertEquals("Manifest-Version: 1.0\n", text("META-INF/MANIFEST.MF"))
            assertEquals(ZipEntry.STORED, zip.getEntry("native/Mac/aarch64/lib.dylib").method)
            assertEquals(ZipEntry.DEFLATED, zip.getEntry("A.class").method)
            assertEquals(listOf<Byte>(1, 2, 3), zip.getInputStream(zip.getEntry("A.class")).readBytes().toList())
        }
    }
}
