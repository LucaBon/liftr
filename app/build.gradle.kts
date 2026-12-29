import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
    kotlin("plugin.serialization")
    id("jacoco")
    id("io.gitlab.arturbosch.detekt")
}

// Release signing (Play upload key). Read from keystore.properties at the repo
// root (gitignored) or, when absent, from LIFTR_* environment variables for CI.
// With neither present the release build is produced unsigned.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(key: String, env: String): String? =
    keystoreProperties.getProperty(key) ?: System.getenv(env)

android {
    namespace = "com.liftr"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.liftr"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            // MediaPipe's vision native lib (libmediapipe_tasks_vision_jni.so)
            // ships arm64-v8a, armeabi-v7a, and 32-bit x86 — but NOT x86_64.
            // Bundling x86 (and omitting x86_64) lets x86_64 emulators run the
            // 32-bit process, which has all required libs. Real devices keep
            // using the arm builds. Without this the app crashes with an
            // UnsatisfiedLinkError on x86_64 emulators.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86")
        }
    }

    signingConfigs {
        val storeFilePath = signingValue("storeFile", "LIFTR_KEYSTORE_FILE")
        if (storeFilePath != null) {
            create("release") {
                storeFile = rootProject.file(storeFilePath)
                storePassword = signingValue("storePassword", "LIFTR_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "LIFTR_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "LIFTR_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.8"
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // Enable returning default values for unmocked Android classes in unit tests
    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
            all {
                // Robolectric loads app classes in its own sandbox classloader (no code source);
                // without this JaCoCo records nothing for code run by Robolectric tests.
                it.extensions.configure<JacocoTaskExtension> {
                    isIncludeNoLocationClasses = true
                    excludes = listOf("jdk.internal.*")
                }
            }
        }
    }

    // Regenerate with: ./gradlew :app:updateLintBaseline
    lint {
        // English first; restore to error with the Italian translation work (I18N-IT)
        warning += "MissingTranslation"
        baseline = file("lint-baseline.xml")
        abortOnError = true
        warningsAsErrors = false
    }

    buildTypes.configureEach {
        // Must stay false: with both modes on, AGP offline-instruments the classes that
        // the unit-test JaCoCo agent then loads, every class throws
        // IllegalClassFormatException, zero probes are recorded and every coverage
        // number reads 0. The project has no androidTest sources, so nothing is lost.
        enableAndroidTestCoverage = false
        enableUnitTestCoverage = true
    }
}

// MigrationTestHelper reads the exported Room schemas from assets. AGP does not merge src/test
// assets into the local-test resource APK Robolectric loads (apk-for-local-test.ap_), and putting
// the schemas in the debug assets would ship them in the debug APK. So they are appended to that
// .ap_ after it is built, for every unit-test variant. If AGP renames the task this fails the
// build instead of leaving MigrationSqlTest with a FileNotFoundException.
// Alternative for a future maintainer: build the old database in the test from the schema JSON's
// "createSql" and let Room validate on open; that needs no build wiring.
val unitTestPackageTask = Regex("package\\w+UnitTestForUnitTest")
tasks.matching { it.name.matches(unitTestPackageTask) }.configureEach {
    val schemaDir = layout.projectDirectory.dir("schemas")
    inputs.dir(schemaDir).withPropertyName("roomSchemas")
    val unitTestApk = outputs.files.asFileTree.matching { include("**/*.ap_") }
    doLast {
        val apks = unitTestApk.files
        check(apks.isNotEmpty()) { "Room schemas not injected: no unit-test .ap_ found among the outputs of $path" }
        apks.forEach { apk ->
            FileSystems.newFileSystem(apk.toPath(), null as ClassLoader?).use { zip ->
                schemaDir.asFile.walkTopDown().filter { it.isFile }.forEach { file ->
                    val target = zip.getPath("assets/${file.relativeTo(schemaDir.asFile).invariantSeparatorsPath}")
                    Files.createDirectories(target.parent)
                    Files.copy(file.toPath(), target, StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }
}
gradle.projectsEvaluated {
    // Checked by name only, so no task is realized. None matching means AGP renamed them.
    check(tasks.names.any { it.matches(unitTestPackageTask) }) {
        "Room schemas not injected: no task matching package*UnitTestForUnitTest, so MigrationSqlTest " +
            "will not find the schema JSONs. AGP probably renamed the task; update the hook in app/build.gradle.kts."
    }
}

// LiftDatabase sets exportSchema = true, but without this argument Room has
// nowhere to write the schema JSON and silently skips it (build warning only).
// The exported schemas are what MigrationTestHelper validates migrations
// against; without them a broken migration is only discovered as a crash on a
// user's device at first launch after upgrading.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":domain"))

    // Core Android
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-service:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")

    // Compose
    val composeBom = platform("androidx.compose:compose-bom:2024.02.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")

    // CameraX
    val cameraxVersion = "1.5.1"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("androidx.camera:camera-video:$cameraxVersion")

    // MediaPipe
    implementation("com.google.mediapipe:tasks-vision:0.10.14")

    // Room
    val roomVersion = "2.6.1"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // Hilt
    implementation("com.google.dagger:hilt-android:2.50")
    ksp("com.google.dagger:hilt-compiler:2.50")
    implementation("androidx.hilt:hilt-navigation-compose:1.1.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")

    // DataStore
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // Serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.2")

    // Charts
    implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")

    // Timber (Logging)
    implementation("com.jakewharton.timber:timber:5.0.1")

    // Permissions
    implementation("com.google.accompanist:accompanist-permissions:0.34.0")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("androidx.arch.core:core-testing:2.2.0") // InstantTaskExecutorRule
    testImplementation("io.mockk:mockk:1.13.8") // Mocking library
    testImplementation("androidx.room:room-testing:$roomVersion") // Room testing
    testImplementation("app.cash.turbine:turbine:1.0.0") // Flow testing
    // Real SQLite on the JVM for migration and DAO tests. 4.14.1 has no SDK 36 (the project
    // compiles against 36), so the SDK is pinned to 34 in src/test/resources/robolectric.properties.
    // The first run downloads the android-all SDK 34 jar from Maven Central outside Gradle's
    // dependency resolution, so a clean offline machine fails on first run.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.5.0")
    // Compose layout tests on Robolectric; the version comes from the BOM.
    testImplementation(platform("androidx.compose:compose-bom:2024.02.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// JaCoCo Configuration
jacoco {
    toolVersion = "0.8.11"
}

// Classes left out of coverage: generated code, DI wiring and Compose UI.
val coverageFileFilter = listOf(
    "**/R.class",
    "**/R$*.class",
    "**/BuildConfig.*",
    "**/Manifest*.*",
    "**/*Test*.*",
    "android/**/*.*",
    "**/*\$ViewInjector*.*",
    "**/*\$ViewBinder*.*",
    "**/Lambda$*.class",
    "**/Lambda.class",
    "**/*Lambda.class",
    "**/*Lambda*.class",
    "**/*_MembersInjector.class",
    "**/Dagger*Component*.class",
    "**/*Module_*Factory.class",
    "**/di/**",
    "**/*_Factory*.*",
    "**/*Module*.*",
    "**/*Dagger*.*",
    "**/*Hilt*.*",
    "**/hilt_aggregated_deps/**",
    "**/*_HiltModules*.*",
    "**/*_Impl*.*",
    "**/*Screen*.*",
    "**/*Activity*.*",
    "**/*Fragment*.*",
    "**/*Application*.*",
    "**/ui/**",
    "**/navigation/**"
)

// The unit-test agent records probes against the ASM-transformed classes, so that is
// what the report must read. `dirs/` holds only first-party classes; third-party ones
// sit in `jars/` and would pad the denominator (a fileTree exclude cannot filter
// inside a jar).
val coverageClassTree = fileTree(
    "${layout.buildDirectory.get().asFile}/intermediates/classes/debug/transformDebugClassesWithAsm/dirs"
) {
    exclude(coverageFileFilter)
}
// The exec file the unit-test task itself writes (AGP sets the destination).
// Looked up lazily: AGP registers the task after this script is evaluated.
val coverageExecutionData = provider {
    (tasks.getByName("testDebugUnitTest") as Test).extensions.getByType<JacocoTaskExtension>().destinationFile!!
}

tasks.register<JacocoReport>("jacocoTestReport") {
    dependsOn("testDebugUnitTest")
    group = "Reporting"
    description = "Generate Jacoco coverage reports for Debug build"

    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(false)
        xml.outputLocation.set(file("${layout.buildDirectory.get().asFile}/reports/jacoco/test/jacocoTestReport.xml"))
        html.outputLocation.set(file("${layout.buildDirectory.get().asFile}/reports/jacoco/test/html"))
    }

    sourceDirectories.setFrom(files("${project.projectDir}/src/main/java"))
    classDirectories.setFrom(files(coverageClassTree))
    executionData.setFrom(coverageExecutionData)
}

// JaCoCo skips the verification (which counts as success) when no execution data
// exists, and a 0/0 count is not a violation. Fail loudly instead.
val coverageDataGuard = tasks.register("coverageDataGuard") {
    dependsOn("jacocoTestReport")
    doLast {
        val exec = coverageExecutionData.get()
        if (!exec.exists()) {
            throw GradleException("Coverage gate: no execution data at $exec")
        }
        if (coverageClassTree.isEmpty) {
            throw GradleException("Coverage gate: the class tree to measure is empty")
        }
    }
}

tasks.register<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
    dependsOn(coverageDataGuard)
    group = "Verification"
    description = "Verify Jacoco coverage thresholds"

    // Ratchet, not a target: bundle-level, because Android-bound code sits near zero
    // on the JVM.
    // Measured 2026-11-18 on develop cf32e54: LINE 495/3222 = 15.36 %, BRANCH 102/1413 = 7.22 %.
    // Re-measured when Robolectric tests were counted (block 0.9): LINE 589/3231 = 18.23 %,
    // BRANCH 137/1415 = 9.68 %. Re-measured after block 2.22 (plain Application in Robolectric tests):
    // LINE 919/3436 = 26.75 %, BRANCH 274/1505 = 18.21 %. Minimums are about 2 points below
    // (24 %, 16 %). Raise them as tests are added, never lower them to make a build pass.
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.24".toBigDecimal()
            }
        }
        rule {
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "0.16".toBigDecimal()
            }
        }
    }

    sourceDirectories.setFrom(files("${project.projectDir}/src/main/java"))
    classDirectories.setFrom(files(coverageClassTree))
    executionData.setFrom(coverageExecutionData)
}

// Default detekt rules; findings that predate the gate sit in detekt-baseline.xml.
// Regenerate with: ./gradlew detektBaseline
detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    baseline = file("detekt-baseline.xml")
}
