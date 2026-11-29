package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

class AppImageVerifierTest {

    private val modules = listOf("java.desktop", "java.sql", "jdk.zipfs")
    private val jars = listOf("dev-utils-1.0.0-plain.jar", "crypto-core-1.0.0.jar", "duckdb_jdbc-2.0.1.0-windows_amd64.jar", "flatlaf-3.8.jar")

    private fun expectations(os: OsFamily, classifier: String = "windows_amd64") = AppImageVerifier.Expectations(
        os = os,
        appName = "Dev Utils",
        consoleLauncherName = "dev-utils-console",
        mainJarName = "dev-utils-1.0.0-plain.jar",
        mainClass = "com.sk.devutils.app.MainKt",
        requiredModules = modules,
        duckdbClassifier = classifier,
    )

    private fun cfg(jarNames: List<String>, separator: String) = buildString {
        appendLine("[Application]")
        appendLine("app.classpath=\$APPDIR$separator${jarNames.first()}")
        appendLine("app.mainclass=com.sk.devutils.app.MainKt")
        jarNames.drop(1).forEach { appendLine("app.classpath=\$APPDIR$separator$it") }
        appendLine("[JavaOptions]")
        appendLine("java-options=--enable-native-access=ALL-UNNAMED")
    }

    /** A complete App_Image of [os] as relative file paths and file texts. */
    private fun image(os: OsFamily, appJars: List<String> = jars, cfgJars: List<String> = appJars): MutableMap<String, String> {
        val app = AppImageLayout.appDirectory(os)
        val legal = AppImageLayout.legalDirectory(os)
        val separator = if (os == OsFamily.WINDOWS) "\\" else "/"
        val files = linkedMapOf(
            AppImageLayout.runtimeReleasePath(os) to "JAVA_VERSION=\"25.0.5\"\nMODULES=\"java.base java.desktop java.sql jdk.zipfs\"\n",
            "$legal/runtime/java.base/LICENSE" to "",
            "$legal/third-party/flatlaf-3.8/LICENSE" to "",
            "$legal/third-party-licenses.properties" to "",
        )
        AppImageLayout.launcherNames("Dev Utils", "dev-utils-console", os).forEach { launcher ->
            files[AppImageLayout.launcherPath(launcher, os)] = ""
            files[AppImageLayout.launcherConfigPath(launcher, os)] = cfg(cfgJars, separator)
        }
        AppImageLayout.iconPath("Dev Utils", os)?.let { files[it] = "" }
        appJars.forEach { files["$app/$it"] = "" }
        return files
    }

    private fun problems(os: OsFamily, files: Map<String, String>, classifier: String = "windows_amd64") =
        AppImageVerifier.contentProblems(expectations(os, classifier), files.keys, files::get)

    @Test
    fun `complete app images have no problems on every os`() {
        assertEquals(emptyList<String>(), problems(OsFamily.WINDOWS, image(OsFamily.WINDOWS)))
        val linuxJars = jars.map { it.replace("windows_amd64", "linux_arm64") }
        assertEquals(emptyList<String>(), problems(OsFamily.LINUX, image(OsFamily.LINUX, linuxJars), "linux_arm64"))
        val macJars = jars.map { it.replace("windows_amd64", "macos_amd64") }
        assertEquals(emptyList<String>(), problems(OsFamily.MACOS, image(OsFamily.MACOS, macJars), "macos_amd64"))
    }

    @Test
    fun `release modules are parsed and a missing required module is named`() {
        assertEquals(listOf("java.base", "java.sql"), AppImageVerifier.parseReleaseModules("A=1\nMODULES=\"java.base java.sql\"\n"))
        assertNull(AppImageVerifier.parseReleaseModules("JAVA_VERSION=\"25\"\n"))
        assertEquals(listOf("jdk.zipfs"), AppImageVerifier.missingModules(modules, listOf("java.desktop", "java.sql")))

        val files = image(OsFamily.WINDOWS).apply { put("runtime/release", "MODULES=\"java.base java.desktop\"") }
        val message = problems(OsFamily.WINDOWS, files).single()
        assertTrue("java.sql, jdk.zipfs" in message && "Required_Module_Set" in message, message)
    }

    @Test
    fun `missing launcher, icon, notices, and release file are each reported`() {
        val files = image(OsFamily.LINUX, jars.map { it.replace("windows_amd64", "linux_amd64") }).apply {
            remove("bin/Dev Utils")
            remove("lib/Dev Utils.png")
            remove("lib/legal/runtime/java.base/LICENSE")
            remove("lib/legal/third-party-licenses.properties")
            remove("lib/runtime/release")
        }
        val problems = problems(OsFamily.LINUX, files, "linux_amd64")
        listOf("'bin/Dev Utils'", "'lib/Dev Utils.png'", "'lib/legal/runtime/'", "'lib/legal/third-party-licenses.properties'", "'lib/runtime/release'")
            .forEach { expected -> assertTrue(problems.any { expected in it }, "$expected in $problems") }
        assertEquals(5, problems.size, problems.toString())
    }

    @Test
    fun `windows needs both launchers and has no icon file`() {
        assertNull(AppImageLayout.iconPath("Dev Utils", OsFamily.WINDOWS))
        val files = image(OsFamily.WINDOWS).apply { remove("dev-utils-console.exe") }
        assertEquals(listOf("Launcher 'dev-utils-console.exe' is missing."), problems(OsFamily.WINDOWS, files))
    }

    @Test
    fun `duckdb needs exactly one host platform jar and no default or foreign jar`() {
        assertEquals(emptyList<String>(), AppImageVerifier.duckdbProblems(listOf("duckdb_jdbc-2.0.1.0-linux_amd64.jar", "a.jar"), "linux_amd64"))
        assertTrue("found 0" in AppImageVerifier.duckdbProblems(listOf("a.jar"), "linux_amd64").single())

        val problems = AppImageVerifier.duckdbProblems(
            listOf("duckdb_jdbc-2.0.1.0.jar", "duckdb_jdbc-2.0.1.0-linux_amd64.jar", "duckdb_jdbc-2.0.1.0-macos_arm64.jar"),
            "linux_amd64",
        )
        assertEquals(2, problems.size, problems.toString())
        assertTrue("default DuckDB JAR 'duckdb_jdbc-2.0.1.0.jar'" in problems[0], problems[0])
        assertTrue("'duckdb_jdbc-2.0.1.0-macos_arm64.jar' of another platform" in problems[1], problems[1])
    }

    @Test
    fun `cfg class path entries are parsed with either separator`() {
        val config = AppImageVerifier.parseLauncherConfig(cfg(listOf("main.jar", "b.jar"), "\\").replace("\n", "\r\n"))
        assertEquals(listOf("\$APPDIR\\main.jar", "\$APPDIR\\b.jar"), config.classpath)
        assertEquals("com.sk.devutils.app.MainKt", config.mainClass)
        assertEquals("b.jar", AppImageVerifier.classpathRelativePath("\$APPDIR\\b.jar"))
        assertEquals("lib/c.jar", AppImageVerifier.classpathRelativePath("\$APPDIR/lib/c.jar"))
        assertNull(AppImageVerifier.classpathRelativePath("/opt/c.jar"))
        assertNull(AppImageVerifier.classpathRelativePath("\$APPDIRx.jar"))
    }

    @Test
    fun `class path must list existing jars, the main jar, and every jar in app`() {
        val listedButMissing = problems(OsFamily.WINDOWS, image(OsFamily.WINDOWS, appJars = jars - "crypto-core-1.0.0.jar", cfgJars = jars))
        assertEquals(2, listedButMissing.size, listedButMissing.toString())
        assertTrue(listedButMissing.all { "app/crypto-core-1.0.0.jar is missing" in it }, listedButMissing.toString())

        val unlisted = image(OsFamily.WINDOWS, appJars = jars + "extra-1.0.jar", cfgJars = jars)
        val unlistedProblems = problems(OsFamily.WINDOWS, unlisted)
        assertEquals(2, unlistedProblems.size, unlistedProblems.toString())
        assertTrue(unlistedProblems.all { "does not list app/extra-1.0.jar" in it })

        val withoutMain = image(OsFamily.WINDOWS, cfgJars = listOf("flatlaf-3.8.jar") + jars.filterNot { it.startsWith("dev-utils") || it.startsWith("flatlaf") })
        assertTrue(problems(OsFamily.WINDOWS, withoutMain).any { "main JAR 'dev-utils-1.0.0-plain.jar'" in it })

        val missingCfg = image(OsFamily.WINDOWS).apply { remove("app/dev-utils-console.cfg") }
        assertEquals(listOf("Launcher configuration 'app/dev-utils-console.cfg' is missing."), problems(OsFamily.WINDOWS, missingCfg))
    }

    @Test
    fun `failure message lists every problem`() {
        val message = AppImageVerifier.failureMessage("/x/Dev Utils", listOf("one", "two"))
        assertEquals("Packaging verification failed for the App_Image at /x/Dev Utils:\n- one\n- two", message)
    }

    @Test
    fun `ico images are found inside an executable`() {
        val first = byteArrayOf(0x28, 1, 2, 3, 4)
        val second = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 9, 9)
        val images = AppImageVerifier.icoImages(ico(first, second))
        assertEquals(listOf(first.toList(), second.toList()), images.map { it.toList() })

        val executable = byteArrayOf(0x4D, 0x5A, 0x28, 1, 2) + first + byteArrayOf(0) + second
        assertEquals(emptyList<Int>(), AppImageVerifier.missingIconImages(executable, images))
        assertEquals(listOf(1), AppImageVerifier.missingIconImages(byteArrayOf(0x4D, 0x5A) + first, images))
        assertThrows(IllegalArgumentException::class.java) { AppImageVerifier.icoImages(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 0, 0, 0, 0)) }
    }

    /** An ICO file holding [images] (directory entries with size and offset, then the data). */
    private fun ico(vararg images: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(value: Int) { out.write(value and 0xFF); out.write((value shr 8) and 0xFF) }
        fun u32(value: Int) { u16(value and 0xFFFF); u16(value ushr 16) }
        u16(0); u16(1); u16(images.size)
        var offset = 6 + 16 * images.size
        images.forEach { data ->
            out.write(16); out.write(16); out.write(0); out.write(0); u16(1); u16(32); u32(data.size); u32(offset)
            offset += data.size
        }
        images.forEach { out.write(it) }
        return out.toByteArray()
    }
}
