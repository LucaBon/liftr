package com.liftr.domain.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keeps the domain packages layered: `model` is a leaf, and `exercise` never
 * reaches up into `usecase`. Scans the main sources for imports and for fully
 * qualified references (comment and `package` lines are skipped).
 */
class PackageDependencyTest {

    private val root = File("src/main/kotlin/com/liftr/domain")

    private fun sourcesOf(pkg: String): List<File> {
        val dir = File(root, pkg)
        assertTrue("package directory not found at ${dir.absolutePath}", dir.isDirectory)
        val files = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("no sources found under ${dir.absolutePath}", files.isNotEmpty())
        return files
    }

    private fun isCode(line: String): Boolean {
        val t = line.trim()
        return t.isNotEmpty() && !t.startsWith("package ") &&
            !t.startsWith("//") && !t.startsWith("/*") && !t.startsWith("*")
    }

    /** Pairs of (file relative to the domain root, referenced fully qualified name). */
    private fun violations(
        pkg: String,
        forbidden: List<String>,
        allowed: Set<Pair<String, String>> = emptySet()
    ): List<String> {
        val reference = Regex("""com\.liftr\.domain\.(${forbidden.joinToString("|")})\.\w+""")
        return sourcesOf(pkg).flatMap { file ->
            val path = file.relativeTo(root).invariantSeparatorsPath
            file.readLines().filter(::isCode).flatMap { line ->
                reference.findAll(line).map { path to it.value }.toList()
            }
        }
            .filterNot { it in allowed }
            .distinct()
            .map { (file, name) -> "$file references $name" }
    }

    @Test
    fun `model does not import exercise, calculator or usecase`() {
        // Allowlisted: RepJumpData.fromPoints builds its path analysis with BarPathAnalyzer.
        val allowed = setOf(
            "model/RepJumpData.kt" to "com.liftr.domain.exercise.BarPathAnalyzer"
        )
        val found = violations("model", listOf("exercise", "calculator", "usecase"), allowed)
        assertTrue("model must stay a leaf:\n" + found.joinToString("\n"), found.isEmpty())
    }

    @Test
    fun `exercise does not import usecase`() {
        val found = violations("exercise", listOf("usecase"))
        assertTrue("exercise must not depend on usecase:\n" + found.joinToString("\n"), found.isEmpty())
    }
}
