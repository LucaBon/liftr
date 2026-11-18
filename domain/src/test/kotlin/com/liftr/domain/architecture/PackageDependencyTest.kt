package com.liftr.domain.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keeps the domain packages layered: `model` is a leaf, and `exercise` never
 * reaches up into `usecase`. Scans the imports of the main sources.
 */
class PackageDependencyTest {

    private val root = File("src/main/kotlin/com/liftr/domain")

    private fun importsOf(pkg: String): List<Pair<String, String>> =
        File(root, pkg).walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                file.readLines()
                    .filter { it.startsWith("import com.liftr.domain.") }
                    .map { file.relativeTo(root).path to it.removePrefix("import ").trim() }
            }
            .toList()

    private fun violations(
        pkg: String,
        forbidden: List<String>,
        allowed: Set<Pair<String, String>> = emptySet()
    ): List<String> =
        importsOf(pkg)
            .filter { (_, import) -> forbidden.any { import.startsWith("com.liftr.domain.$it.") } }
            .filterNot { it in allowed }
            .map { (file, import) -> "$file imports $import" }

    @Test
    fun `model does not import exercise, calculator or usecase`() {
        assertTrue("sources not found at ${root.absolutePath}", root.isDirectory)
        val allowed = setOf(
            // Allowlisted: RepJumpData.fromPoints builds its path analysis with BarPathAnalyzer.
            "model/RepJumpData.kt" to "com.liftr.domain.exercise.BarPathAnalyzer",
            // Allowlisted: JumpMechanics.of range-checks the push-off against the jump thresholds.
            "model/JumpMechanics.kt" to "com.liftr.domain.exercise.ExerciseThresholds"
        )
        val found = violations("model", listOf("exercise", "calculator", "usecase"), allowed)
        assertTrue("model must stay a leaf:\n" + found.joinToString("\n"), found.isEmpty())
    }

    @Test
    fun `exercise does not import usecase`() {
        assertTrue("sources not found at ${root.absolutePath}", root.isDirectory)
        val found = violations("exercise", listOf("usecase"))
        assertTrue("exercise must not depend on usecase:\n" + found.joinToString("\n"), found.isEmpty())
    }
}
