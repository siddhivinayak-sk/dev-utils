plugins {
    base
    jacoco
    kotlin("jvm") apply false
    id("com.gradleup.shadow") apply false
}

val jacocoVersion = providers.gradleProperty("jacocoVersion").get()

jacoco {
    toolVersion = jacocoVersion
}

val coveredModules = listOf(":crypto-core", ":dev-utils")

coveredModules.forEach { evaluationDependsOn(it) }

val coveredProjects = coveredModules.map { project(it) }

val coveredPackages = listOf(
    "com/sk/cryptoutils/crypto/**",
    "com/sk/cryptoutils/model/**",
    "com/sk/cryptoutils/persist/**",
    "com/sk/cryptoutils/mcp/**",
    "com/sk/cryptoutils/app/**",
    "com/sk/devutils/util/**",
    "com/sk/devutils/persist/**"
)

val excludedPackages = listOf("**/ui/**")

val coverageClassDirectories = files(
    coveredProjects.map { it.the<SourceSetContainer>()["main"].output.classesDirs }
).asFileTree.matching {
    include(coveredPackages)
    exclude(excludedPackages)
}

val coverageSourceDirectories = files(
    coveredProjects.map { it.the<SourceSetContainer>()["main"].allSource.srcDirs }
)

val coverageExecutionData = files(
    coveredProjects.map { module ->
        module.tasks.named<Test>("test").map { it.the<JacocoTaskExtension>().destinationFile!! }
    }
).filter { it.exists() }

val coverageTestTasks = coveredModules.map { "$it:test" }

val jacocoAggregatedReport = tasks.register<JacocoReport>("jacocoAggregatedReport") {
    group = "verification"
    description = "Generates the aggregated coverage report for the non-UI packages of all modules."
    dependsOn(coverageTestTasks)
    classDirectories.setFrom(coverageClassDirectories)
    sourceDirectories.setFrom(coverageSourceDirectories)
    executionData.setFrom(coverageExecutionData)
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(true)
    }
}

val jacocoAggregatedCoverageVerification = tasks.register<JacocoCoverageVerification>("jacocoAggregatedCoverageVerification") {
    group = "verification"
    description = "Verifies at least 80 percent line coverage for the non-UI packages of all modules."
    dependsOn(coverageTestTasks)
    mustRunAfter(jacocoAggregatedReport)
    classDirectories.setFrom(coverageClassDirectories)
    sourceDirectories.setFrom(coverageSourceDirectories)
    executionData.setFrom(coverageExecutionData)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.80".toBigDecimal()
            }
        }
    }
}

tasks.check {
    dependsOn(jacocoAggregatedReport, jacocoAggregatedCoverageVerification)
}
