// Top-level build file
plugins {
    id("com.android.application") version "8.9.1" apply false
    id("org.jetbrains.kotlin.android") version "1.9.22" apply false
    id("org.jetbrains.kotlin.jvm") version "1.9.22" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "1.9.22" apply false
    id("com.google.dagger.hilt.android") version "2.50" apply false
    id("com.google.devtools.ksp") version "1.9.22-1.0.17" apply false
    // 1.23.5 is the detekt release built against Kotlin 1.9.22 (https://detekt.dev/docs/introduction/compatibility).
    id("io.gitlab.arturbosch.detekt") version "1.23.5" apply false
}

tasks.register("clean", Delete::class) {
    delete(rootProject.buildDir)
}
