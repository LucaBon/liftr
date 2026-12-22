package com.liftr.domain.model

/**
 * The finished sets of a workout that is not saved yet, kept on disk so a killed or crashed
 * app does not lose them.
 *
 * @property startedAtMs when the workout started, epoch ms
 * @property sets the sets finished so far, oldest first; never empty in a stored draft
 */
data class WorkoutDraft(val startedAtMs: Long, val sets: List<Set>) {

    /** When the last set was finished, epoch ms: the latest moment the workout is known to have run. */
    val lastSetAtMs: Long get() = sets.maxOfOrNull { it.timestamp } ?: startedAtMs

    /** Whether the athlete can still be in the same workout at [nowMs]. */
    fun canResumeAt(nowMs: Long): Boolean = nowMs - lastSetAtMs in 0..RESUME_WINDOW_MS

    companion object {
        /** A longer break than this between two sets means another workout. */
        const val RESUME_WINDOW_MS = 4 * 60 * 60 * 1000L
    }
}
