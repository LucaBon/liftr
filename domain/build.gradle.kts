// Pure-Kotlin business logic: rep counting, VBT, scoring, form validation.
// Must not depend on Android — the build enforces that by being a JVM module.
plugins {
    id("org.jetbrains.kotlin.jvm")
    kotlin("plugin.serialization")
    id("com.google.devtools.ksp")
    id("jacoco")
    id("io.gitlab.arturbosch.detekt")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.2")

    // @Inject constructors; the compiler emits the factories Hilt in :app uses.
    implementation("com.google.dagger:dagger:2.50")
    ksp("com.google.dagger:dagger-compiler:2.50")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("io.mockk:mockk:1.13.8")
    testImplementation("app.cash.turbine:turbine:1.0.0")
}

jacoco {
    toolVersion = "0.8.11"
}

tasks.test {
    finalizedBy(tasks.jacocoTestReport)
}

// Dagger factories are generated code.
val coverageClassTree = sourceSets.main.get().output.classesDirs.asFileTree.matching {
    exclude("**/*_Factory*")
}

tasks.jacocoTestReport {
    classDirectories.setFrom(coverageClassTree)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// JaCoCo skips the verification (which counts as success) when no execution data
// exists, and a 0/0 count is not a violation. Fail loudly instead.
val coverageDataGuard = tasks.register("coverageDataGuard") {
    dependsOn(tasks.test)
    val execFiles = tasks.test.map { it.extensions.getByType<JacocoTaskExtension>().destinationFile!! }
    doLast {
        if (!execFiles.get().exists()) {
            throw GradleException("Coverage gate: no execution data at ${execFiles.get()}")
        }
        if (coverageClassTree.isEmpty) {
            throw GradleException("Coverage gate: the class tree to measure is empty")
        }
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(coverageDataGuard)
    executionData.setFrom(tasks.test.map { it.extensions.getByType<JacocoTaskExtension>().destinationFile!! })
    classDirectories.setFrom(coverageClassTree)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.80".toBigDecimal()
            }
        }
        rule {
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "0.70".toBigDecimal()
            }
        }
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestCoverageVerification)
}

// Default detekt rules; findings that predate the gate sit in detekt-baseline.xml.
// Regenerate with: ./gradlew detektBaseline
detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    baseline = file("detekt-baseline.xml")
}
