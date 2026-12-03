plugins {
    kotlin("jvm")
    jacoco
}

val jdkToolchainVersion = providers.gradleProperty("jdkToolchainVersion").get()
val bouncyCastleVersion = providers.gradleProperty("bouncyCastleVersion").get()
val nimbusJoseVersion = providers.gradleProperty("nimbusJoseVersion").get()
val tinkVersion = providers.gradleProperty("tinkVersion").get()
val duckdbVersion = providers.gradleProperty("duckdbVersion").get()
val jacksonVersion = providers.gradleProperty("jacksonVersion").get()
val junitVersion = providers.gradleProperty("junitVersion").get()
val jacocoVersion = providers.gradleProperty("jacocoVersion").get()
val appVersion = providers.gradleProperty("appVersion").get()

group = "com.sk.cryptoutils"
version = appVersion

val hostOsName = providers.systemProperty("os.name").get().lowercase()
val hostOsArch = providers.systemProperty("os.arch").get().lowercase()
val duckdbHostClassifier: String? = when {
    hostOsName.startsWith("mac") && hostOsArch in setOf("x86_64", "amd64") -> "macos_amd64"
    else -> null
}

dependencies {
    api("org.bouncycastle:bcprov-jdk18on:$bouncyCastleVersion")
    api("org.bouncycastle:bcpkix-jdk18on:$bouncyCastleVersion")
    api("com.nimbusds:nimbus-jose-jwt:$nimbusJoseVersion")
    api("com.google.crypto.tink:tink:$tinkVersion")
    api("org.duckdb:duckdb_jdbc:$duckdbVersion")
    duckdbHostClassifier?.let { runtimeOnly("org.duckdb:duckdb_jdbc:$duckdbVersion:$it") }
    api("tools.jackson.dataformat:jackson-dataformat-yaml:$jacksonVersion")

    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:$junitVersion")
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

val versionResourceTokens: Map<String, String> = linkedMapOf(
    "appVersion" to appVersion,
    "appAuthor" to providers.gradleProperty("appAuthor").get(),
    "appRepositoryUrl" to providers.gradleProperty("appRepositoryUrl").get(),
    "appIssuesUrl" to providers.gradleProperty("appIssuesUrl").get(),
    "kotlinVersion" to providers.gradleProperty("kotlinVersion").get(),
    "bouncyCastleVersion" to bouncyCastleVersion,
    "nimbusJoseVersion" to nimbusJoseVersion,
    "duckdbVersion" to duckdbVersion,
    "flatlafVersion" to providers.gradleProperty("flatlafVersion").get(),
    "jacksonVersion" to jacksonVersion
)
tasks.processResources {
    val resourceTokens = HashMap(versionResourceTokens)
    inputs.properties(resourceTokens)
    filesMatching("version.properties") {
        filter<org.apache.tools.ant.filters.ReplaceTokens>(
            "tokens" to resourceTokens,
            "beginToken" to "\${",
            "endToken" to "}"
        )
    }
}
tasks.jar {
    manifest {
        attributes(
            mapOf(
                "Implementation-Title" to project.name,
                "Implementation-Version" to appVersion
            )
        )
    }
}
