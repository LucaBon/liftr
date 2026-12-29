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
 *   The app shows its own localized text per kind: [message] and [suggestion]
 *   are the English fallback.
 */
data class FormIssue(
    val severity: Severity,
    val message: String,
    val suggestion: String,
    val kind: String = message,
    /** False for informational readings (e.g. bench chest pause) that must not cost form points. */
    val scored: Boolean = true,
    /** The number inside [message], not rounded (degrees, cm, ms or m/s by kind); null when it has none. */
    val value: Float? = null
) {
    companion object {
        /** A deadlift's torso leaning further forward than at setup. */
        const val TORSO_LEAN = "torso_lean"
        const val BAR_DRIFT = "bar_drift"
        const val TOUCH_AND_GO = "touch_and_go"
        const val CHEST_PAUSE = "chest_pause"
        const val EARLY_ARM_BEND = "early_arm_bend"
        const val BAR_CRASH = "bar_crash"
        const val FORWARD_JUMP = "forward_jump"
        const val ELBOW_DROP = "elbow_drop"
        const val HITCH = "hitch"
        /** A back or air squat's torso leaning forward. */
        const val TORSO_ANGLE = "torso_angle"
        /** A front squat's torso leaning forward. */
        const val TORSO_UPRIGHTNESS = "torso_uprightness"
        const val FOOT_STABILITY = "foot_stability"
        const val ELBOW_POSITION = "elbow_position"
        const val STIFF_LANDING = "stiff_landing"
        const val CATCH_DEPTH = "catch_depth"
        const val BAR_BEHIND_HEAD = "bar_behind_head"
        const val PRESS_OUT = "press_out"
        /** The bar drifting off the middle of the foot in a deadlift: another fault than the bench [BAR_DRIFT]. */
        const val BAR_FROM_MID_FOOT = "bar_from_mid_foot"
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
