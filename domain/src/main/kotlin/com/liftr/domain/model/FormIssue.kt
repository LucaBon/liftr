package com.liftr.domain.model

/**
 * A specific form issue detected during validation.
 *
 * @property severity The severity level of the issue
 * @property message Description of what's wrong
 * @property suggestion How to correct the issue
 * @property kind Which check raised the issue. Messages can carry the
 *   measured value ("forward lean (36°)"), so a fault seen across a rep's
 *   frames yields many messages; issues of one kind are one fault.
 */
data class FormIssue(
    val severity: Severity,
    val message: String,
    val suggestion: String,
    val kind: String = message,
    /** False for informational readings (e.g. bench chest pause) that must not cost form points. */
    val scored: Boolean = true
) {
    companion object {
        /** A deadlift's torso leaning further forward than at setup. */
        const val TORSO_LEAN = "torso_lean"
    }
}

/**
 * One issue per [FormIssue.kind]: the most severe instance (the first one
 * seen on a tie), kept at the position where that kind first appeared.
 */
fun List<FormIssue>.worstPerKind(): List<FormIssue> {
    val worst = LinkedHashMap<String, FormIssue>()
    for (issue in this) {
        val current = worst[issue.kind]
        if (current == null || issue.severity > current.severity) worst[issue.kind] = issue
    }
    return worst.values.toList()
}

/**
 * Severity levels for form issues.
 */
enum class Severity {
    /** Informational feedback, not a problem */
    INFO,
    /** Form issue that should be corrected but not dangerous */
    WARNING,
    /** Critical form issue that could lead to injury */
    CRITICAL
}
