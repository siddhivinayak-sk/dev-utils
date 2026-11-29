plugins {
    `kotlin-dsl`
}
kotlin {
    jvmToolchain(libs.versions.jdkToolchain.get().toInt())
}

// Gradle TestKit functional tests (src/functionalTest/kotlin). They run fixture builds in separate Gradle
// daemons and need network access for the fixture dependencies, so they are not part of `test` or `check`;
// run them with `./gradlew -p build-logic functionalTest`.
val functionalTest: SourceSet = sourceSets.create("functionalTest") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[functionalTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[functionalTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

// Adds gradleTestKit() and the plugin-under-test metadata (for GradleRunner.withPluginClasspath()).
gradlePlugin {
    testSourceSets(sourceSets.test.get(), functionalTest)
}

dependencies {
    testImplementation(libs.kotest.property)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
tasks.test {
    useJUnitPlatform()
}

val cryptoUtilsDirectory = layout.projectDirectory.dir("..")
val parityInputDirectory = cryptoUtilsDirectory.dir("dev-utils/build/jpackage-input")
val parityShadedJar = cryptoUtilsDirectory.file("dev-utils/build/libs/dev-utils-${libs.versions.app.get()}.jar")

tasks.register<Test>("functionalTest") {
    description = "Runs the Gradle TestKit functional tests of the devutils.packaging plugin."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = functionalTest.output.classesDirs
    classpath = functionalTest.runtimeClasspath
    useJUnitPlatform()
    mustRunAfter(tasks.test)

    systemProperty("functionalTest.projectsDir", layout.buildDirectory.dir("functional-test-projects").get().asFile.absolutePath)
    systemProperty("functionalTest.shadowVersion", libs.versions.shadow.get())
    systemProperty("functionalTest.junitVersion", libs.versions.junit.get())
    systemProperty("functionalTest.duckdbVersion", libs.versions.duckdb.get())
    systemProperty("functionalTest.jdkToolchainVersion", libs.versions.jdkToolchain.get())

    // Real-project class-path parity: compares the outputs of `./gradlew :dev-utils:prepareAppClasspath
    // :dev-utils:shadowJar`; the test skips itself when they do not exist. Tracking them as inputs reruns the
    // test after they change.
    systemProperty("functionalTest.parity.inputDir", parityInputDirectory.asFile.absolutePath)
    systemProperty("functionalTest.parity.shadedJar", parityShadedJar.asFile.absolutePath)
    inputs.files(parityInputDirectory, parityShadedJar)
        .withPropertyName("classpathParityFiles")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
