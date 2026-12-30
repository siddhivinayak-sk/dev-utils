import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import com.sk.devutils.packaging.gradle.JlinkRuntimeTask

plugins {
    kotlin("jvm")
    jacoco
    id("com.gradleup.shadow")
    id("devutils.packaging")
}
val jdkToolchainVersion = providers.gradleProperty("jdkToolchainVersion").get()
val flatlafVersion = providers.gradleProperty("flatlafVersion").get()
val flatlafIntellijThemesVersion = providers.gradleProperty("flatlafIntellijThemesVersion").get()
val rsyntaxTextAreaVersion = providers.gradleProperty("rsyntaxTextAreaVersion").get()
val rstauiVersion = providers.gradleProperty("rstauiVersion").get()
val javaDiffUtilsVersion = providers.gradleProperty("javaDiffUtilsVersion").get()
val flexmarkVersion = providers.gradleProperty("flexmarkVersion").get()
val cronUtilsVersion = providers.gradleProperty("cronUtilsVersion").get()
val sqlFormatterVersion = providers.gradleProperty("sqlFormatterVersion").get()
val jsonSchemaValidatorVersion = providers.gradleProperty("jsonSchemaValidatorVersion").get()
val jsonPathVersion = providers.gradleProperty("jsonPathVersion").get()
val jacksonVersion = providers.gradleProperty("jacksonVersion").get()
val zxingVersion = providers.gradleProperty("zxingVersion").get()
val tikaVersion = providers.gradleProperty("tikaVersion").get()
val webpImageioVersion = providers.gradleProperty("webpImageioVersion").get()
val twelveMonkeysVersion = providers.gradleProperty("twelveMonkeysVersion").get()
val pdfboxVersion = providers.gradleProperty("pdfboxVersion").get()
val openhtmltopdfVersion = providers.gradleProperty("openhtmltopdfVersion").get()
val verapdfVersion = providers.gradleProperty("verapdfVersion").get()
val brotliDecVersion = providers.gradleProperty("brotliDecVersion").get()
val junitVersion = providers.gradleProperty("junitVersion").get()
val kotestVersion = providers.gradleProperty("kotestVersion").get()
val jacocoVersion = providers.gradleProperty("jacocoVersion").get()
val appVersion = providers.gradleProperty("appVersion").get()
val javafxVersion = providers.gradleProperty("javafxVersion").get()
val jsoupVersion = providers.gradleProperty("jsoupVersion").get()
val javafxOs = providers.systemProperty("os.name").get().lowercase().let {
    when {
        it.contains("win") -> "win"
        it.contains("mac") -> "mac"
        else -> "linux"
    }
}
val javafxArch = providers.systemProperty("os.arch").get().lowercase()
val javafxPlatform = javafxOs + if (javafxArch == "aarch64" || javafxArch == "arm64") "-aarch64" else ""
group = "com.sk.devutils"
version = appVersion
val mainClassName = "com.sk.devutils.app.MainKt"
tasks.named<JlinkRuntimeTask>("jlinkRuntime") {
    jlinkOptions.set(JlinkRuntimeTask.DEFAULT_JLINK_OPTIONS.filterNot { it == "--strip-native-commands" })
}
val browserPoc = sourceSets.create("browserPoc") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[browserPoc.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[browserPoc.runtimeOnlyConfigurationName].extendsFrom(configurations.runtimeOnly.get())
dependencies {
    add(browserPoc.implementationConfigurationName, "com.microsoft.playwright:playwright:${providers.gradleProperty("playwrightPocVersion").get()}")
}
tasks.register("prepareGatewayBrowserPoc") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Compiles the opt-in browser comparison and writes its IDE launch classpath."
    dependsOn(browserPoc.classesTaskName)
    val launchClasspath = browserPoc.runtimeClasspath
    val classpathFile = layout.buildDirectory.file("browser-poc/classpath.txt")
    val classpathJar = layout.buildDirectory.file("browser-poc/classpath.jar")
    inputs.files(launchClasspath)
    outputs.files(classpathFile, classpathJar)
    doLast {
        val file = classpathFile.get().asFile
        file.parentFile.mkdirs()
        file.writeText(launchClasspath.asPath)
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes[Attributes.Name.CLASS_PATH] =
                launchClasspath.files.joinToString(" ") { it.toURI().toASCIIString() }
        }
        JarOutputStream(classpathJar.get().asFile.outputStream(), manifest).use { }
    }
}
tasks.register<JavaExec>("gatewayBrowserPoc") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Interactive Edge/Playwright and JavaFX SSO cookie comparison; never part of build or test."
    classpath = browserPoc.runtimeClasspath
    mainClass.set("com.sk.devutils.poc.GatewayBrowserPoc")
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    val url = providers.gradleProperty("gatewayPocUrl")
    val report = providers.gradleProperty("gatewayPocReport").orElse(
        layout.buildDirectory.file("browser-poc/results.json").map { it.asFile.absolutePath })
    doFirst {
        args(url.orNull ?: throw GradleException("Supply -PgatewayPocUrl=<HTTPS discovery URL>"),
            report.get(), "compare")
    }
}
dependencies {
    implementation(project(":crypto-core"))
    implementation("com.formdev:flatlaf:$flatlafVersion")
    implementation("com.formdev:flatlaf-extras:$flatlafVersion")
    implementation("com.formdev:flatlaf-intellij-themes:$flatlafIntellijThemesVersion")
    implementation("com.fifesoft:rsyntaxtextarea:$rsyntaxTextAreaVersion")
    implementation("com.fifesoft:rstaui:$rstauiVersion")
    implementation("io.github.java-diff-utils:java-diff-utils:$javaDiffUtilsVersion")
    implementation("com.vladsch.flexmark:flexmark-all:$flexmarkVersion")
    implementation("com.cronutils:cron-utils:$cronUtilsVersion")
    implementation("com.github.vertical-blank:sql-formatter:$sqlFormatterVersion")
    implementation("com.networknt:json-schema-validator:$jsonSchemaValidatorVersion")
    implementation("com.jayway.jsonpath:json-path:$jsonPathVersion")
    implementation("tools.jackson.dataformat:jackson-dataformat-toml:$jacksonVersion")
    implementation("com.google.zxing:core:$zxingVersion")
    implementation("org.apache.tika:tika-core:$tikaVersion")
    implementation("com.github.usefulness:webp-imageio:$webpImageioVersion")
    implementation("com.twelvemonkeys.imageio:imageio-tiff:$twelveMonkeysVersion")
    implementation("com.twelvemonkeys.imageio:imageio-bmp:$twelveMonkeysVersion")
    implementation("com.twelvemonkeys.imageio:imageio-jpeg:$twelveMonkeysVersion")
    implementation("com.twelvemonkeys.imageio:imageio-webp:$twelveMonkeysVersion")
    implementation("org.apache.pdfbox:pdfbox:$pdfboxVersion")
    implementation("org.apache.pdfbox:fontbox:$pdfboxVersion")
    implementation("org.apache.pdfbox:xmpbox:$pdfboxVersion")
    implementation("io.github.openhtmltopdf:openhtmltopdf-pdfbox:$openhtmltopdfVersion")
    implementation("io.github.openhtmltopdf:openhtmltopdf-rtl-support:$openhtmltopdfVersion")
    implementation("org.verapdf:validation-model:$verapdfVersion")
    implementation("org.brotli:dec:$brotliDecVersion")
    implementation("org.jsoup:jsoup:$jsoupVersion")
    listOf("base", "graphics", "controls", "media", "web", "swing").forEach {
        implementation("org.openjfx:javafx-$it:$javafxVersion:$javafxPlatform") { isTransitive = false }
    }
    implementation("org.openjfx:jdk-jsobject:$javafxVersion") { isTransitive = false }
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:$junitVersion")
    testImplementation("io.kotest:kotest-property:$kotestVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
configurations.configureEach {
    exclude(group = "com.openhtmltopdf")
}
kotlin {
    jvmToolchain(jdkToolchainVersion.toInt())
}
jacoco {
    toolVersion = jacocoVersion
}
tasks.test {
    useJUnitPlatform()
    providers.gradleProperty("liveTests").orNull?.let { systemProperty("devutils.liveTests", it) }
    providers.gradleProperty("wiremockUrl").orNull?.let { systemProperty("devutils.wiremockUrl", it) }
    providers.gradleProperty("wiremockHttpsUrl").orNull?.let { systemProperty("devutils.wiremockHttpsUrl", it) }
    providers.gradleProperty("uiTests").orNull?.let { enabled ->
        systemProperty("devutils.uiTests", enabled)
        systemProperty("devutils.uiOutput", rootProject.layout.buildDirectory.dir("verification/ui").get().asFile.absolutePath)
        systemProperty("java.awt.headless", "false")
        providers.gradleProperty("uiOnly").orNull?.let { systemProperty("devutils.uiOnly", it) }
    }
    finalizedBy(tasks.jacocoTestReport)
}
tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}
tasks.register<Test>("performanceBaseline") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Measures synthetic catalog, session, notes, diff, PDF, duplicate-file, and example workloads."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter { includeTestsMatching("com.sk.devutils.performance.PerformanceBaselineTest") }
    extensions.configure<JacocoTaskExtension> { isEnabled = false }
    systemProperty("devutils.performanceBaseline", "true")
    systemProperty("java.awt.headless", "true")
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}
tasks.jar {
    archiveClassifier.set("plain")
    manifest {
        attributes(
            mapOf(
                "Implementation-Title" to project.name,
                "Implementation-Version" to appVersion
            )
        )
    }
}
tasks.shadowJar {
    archiveClassifier.set("")
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
    filesNotMatching("META-INF/services/**") {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }
    from(tasks.named("generateSplashImage")) {
        into("splash")
    }
    manifest {
        attributes(
            mapOf(
                "Main-Class" to mainClassName,
                "SplashScreen-Image" to "splash/splash.png",
                "Implementation-Title" to project.name,
                "Implementation-Version" to appVersion
            )
        )
    }
}
tasks.build {
    dependsOn(tasks.shadowJar)
}
// Opt-in launch check of the shaded JAR (`--version`, `--smoke-test`). Not wired into `check` or `build`,
// so their outputs stay unchanged; the regular `test` task skips ShadedJarLaunchTest by assumption.
tasks.register<Test>("shadedJarLaunchTest") {
    description = "Launches the shaded JAR with --version and --smoke-test in a child JVM."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter { includeTestsMatching("com.sk.devutils.app.ShadedJarLaunchTest") }
    extensions.configure<JacocoTaskExtension> { isEnabled = false }
    val shadedJar = tasks.shadowJar.flatMap { it.archiveFile }
    inputs.file(shadedJar).withPropertyName("shadedJar").withPathSensitivity(PathSensitivity.NONE)
    systemProperty("devutils.expectedVersion", appVersion)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Ddevutils.shadedJar=${shadedJar.get().asFile.absolutePath}")
    })
}

// ---- 1.1.0 size accounting (Requirements 20.11, 20.13, 20.14, 20.18) ----------------------------------------
// `dependencySizeReport` measures each third-party library added in 1.1.0 (jar size on the runtime class path)
// and fails when the sum exceeds `dependencySizeBudgetMb`. `installerSizeReport` reports the size of the
// Distribution_Artifacts and their increase over the 1.0.0 baseline (`installerSizeBaselineBytes`), and fails
// when the increase exceeds `installerSizeIncreaseBudgetMb`. Neither task is wired into `build` or `check`;
// `installerSizeReport` finalizes `packageAll`.
val newLibraryPrefixes = listOf(
    "org.apache.pdfbox:", "io.github.openhtmltopdf:", "org.verapdf:", "net.sf.saxon:", "org.mozilla:rhino",
    "com.sun.xml.bind:", "javax.xml.bind:", "javax.activation:", "org.xmlresolver:", "com.github.jai-imageio:",
    "com.github.jbig2dec:", "org.jbig2", "org.apache.commons:commons-logging", "org.brotli:", "com.google.zxing:"
)
val runtimeArtifactEntries: Provider<List<String>> = configurations.named("runtimeClasspath").flatMap { configuration ->
    configuration.incoming.artifacts.resolvedArtifacts.map { artifacts ->
        artifacts.mapNotNull { artifact ->
            val id = artifact.id.componentIdentifier
            if (id is org.gradle.api.artifacts.component.ModuleComponentIdentifier) {
                "${id.group}:${id.module}:${id.version}|${artifact.file.length()}"
            } else {
                null
            }
        }
    }
}
val dependencySizeBudgetBytes = providers.gradleProperty("dependencySizeBudgetMb").map { it.toLong() * 1024 * 1024 }
val dependencySizeReportFile = layout.buildDirectory.file("reports/dependency-sizes.txt")
tasks.register("dependencySizeReport") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Records the jar size of each library added in 1.1.0 and fails when the total exceeds the budget."
    val entries = runtimeArtifactEntries
    val budget = dependencySizeBudgetBytes
    val prefixes = newLibraryPrefixes
    val reportFile = dependencySizeReportFile
    inputs.property("entries", entries)
    inputs.property("budget", budget)
    outputs.file(reportFile)
    doLast {
        val parsed = entries.get().map { it.substringBefore('|') to it.substringAfter('|').toLong() }
        val added = parsed.filter { (coordinates, _) -> prefixes.any { coordinates.startsWith(it) } }.sortedByDescending { it.second }
        val total = added.sumOf { it.second }
        fun mb(bytes: Long) = "%.2f MB".format(bytes / 1048576.0)
        val lines = buildList {
            add("Libraries added in 1.1.0 (jar size on the runtime class path):")
            added.forEach { add("  ${it.first.padEnd(70)} ${mb(it.second)}") }
            add("Total added: ${mb(total)} of ${mb(budget.get())} budget (${added.size} jars; whole class path ${mb(parsed.sumOf { it.second })})")
        }
        val file = reportFile.get().asFile
        file.parentFile.mkdirs()
        file.writeText(lines.joinToString("\n", postfix = "\n"))
        lines.forEach { logger.lifecycle(it) }
        if (total > budget.get()) {
            throw GradleException("Dependency_Size_Budget exceeded: ${mb(total)} added, budget ${mb(budget.get())}.")
        }
    }
}
val installerSizeBaselineBytes = providers.gradleProperty("installerSizeBaselineBytes").map { it.trim() }.map { it.toLongOrNull() ?: 0L }
val installerSizeIncreaseBudgetBytes = providers.gradleProperty("installerSizeIncreaseBudgetMb").map { it.toLong() * 1024 * 1024 }
val installerSizeReport = tasks.register("installerSizeReport") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Reports the Distribution_Artifact sizes and the increase over 1.0.0; fails when the increase exceeds the budget."
    val dist = layout.buildDirectory.dir("dist")
    val baseline = installerSizeBaselineBytes.orElse(0L)
    val budget = installerSizeIncreaseBudgetBytes
    val reportFile = layout.buildDirectory.file("reports/installer-size.txt")
    outputs.upToDateWhen { false }
    doLast {
        val artifacts = dist.get().asFile.listFiles { f -> f.isFile && f.name.startsWith("dev-utils-") && !f.name.endsWith(".sha256") && !f.name.endsWith(".txt") }
            .orEmpty().sortedBy { it.name }
        fun mb(bytes: Long) = "%.2f MB".format(bytes / 1048576.0)
        val lines = buildList {
            if (artifacts.isEmpty()) add("No dev-utils-* artifacts in ${dist.get().asFile}; run packageAll first.")
            artifacts.forEach { add("  ${it.name.padEnd(48)} ${mb(it.length())}") }
            val largest = artifacts.maxOfOrNull { it.length() }
            if (largest != null && baseline.get() > 0) {
                val increase = largest - baseline.get()
                add("Largest artifact ${mb(largest)}; 1.0.0 baseline ${mb(baseline.get())}; increase ${mb(increase)} of ${mb(budget.get())} budget.")
                if (increase > budget.get()) {
                    throw GradleException("Installer size increase ${mb(increase)} exceeds the budget ${mb(budget.get())}.")
                }
            } else if (largest != null) {
                add("No 1.0.0 baseline configured (installerSizeBaselineBytes); size difference not computed.")
            }
        }
        val file = reportFile.get().asFile
        file.parentFile.mkdirs()
        file.writeText(lines.joinToString("\n", postfix = "\n"))
        lines.forEach { logger.lifecycle(it) }
    }
}
tasks.matching { it.name == "packageAll" }.configureEach { finalizedBy(installerSizeReport) }
