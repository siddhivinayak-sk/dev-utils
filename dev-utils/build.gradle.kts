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
val webpImageioVersion = providers.gradleProperty("webpImageioVersion").get()
val twelveMonkeysVersion = providers.gradleProperty("twelveMonkeysVersion").get()
val junitVersion = providers.gradleProperty("junitVersion").get()
val kotestVersion = providers.gradleProperty("kotestVersion").get()
val jacocoVersion = providers.gradleProperty("jacocoVersion").get()
val appVersion = providers.gradleProperty("appVersion").get()
group = "com.sk.devutils"
version = appVersion
val mainClassName = "com.sk.devutils.app.MainKt"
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
    implementation("com.github.usefulness:webp-imageio:$webpImageioVersion")
    implementation("com.twelvemonkeys.imageio:imageio-tiff:$twelveMonkeysVersion")
    implementation("com.twelvemonkeys.imageio:imageio-bmp:$twelveMonkeysVersion")
    implementation("com.twelvemonkeys.imageio:imageio-jpeg:$twelveMonkeysVersion")
    implementation("com.twelvemonkeys.imageio:imageio-webp:$twelveMonkeysVersion")
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:$junitVersion")
    testImplementation("io.kotest:kotest-property:$kotestVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
kotlin {
    jvmToolchain(jdkToolchainVersion.toInt())
}
jacoco {
    toolVersion = jacocoVersion
}
tasks.test {
    useJUnitPlatform()
    finalizedBy(tasks.jacocoTestReport)
}
tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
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
    manifest {
        attributes(
            mapOf(
                "Main-Class" to mainClassName,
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
