package com.liftr.domain.model

import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutDraftTest {

    private fun setAt(timestamp: Long) = Set(
        workoutId = 0, exerciseType = ExerciseType.BACK_SQUAT, weight = Kilograms(100f),
        targetReps = RepCount(5), completedReps = RepCount(5),
        avgVelocity = MetersPerSecond(0.5f), peakVelocity = MetersPerSecond(0.7f), timestamp = timestamp
    )

    private val draft = WorkoutDraft(startedAtMs = 1_000, sets = listOf(setAt(5_000), setAt(9_000)))

    @Test
    fun `the last set says when the workout was still running`() = assertEquals(9_000, draft.lastSetAtMs)

    @Test
    fun `a draft can be resumed within the window after its last set only`() {
        assertTrue(draft.canResumeAt(9_000))
        assertTrue(draft.canResumeAt(9_000 + WorkoutDraft.RESUME_WINDOW_MS))
        assertFalse(draft.canResumeAt(9_001 + WorkoutDraft.RESUME_WINDOW_MS))
        // The phone's clock was set back: the times cannot be compared.
        assertFalse(draft.canResumeAt(8_000))
    }
}
