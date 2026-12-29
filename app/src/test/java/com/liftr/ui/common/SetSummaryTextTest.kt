package com.liftr.ui.common

import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.Set
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class SetSummaryTextTest {

    private val resources get() = RuntimeEnvironment.getApplication().resources

    private fun set(type: ExerciseType, kg: Float, jump: Float? = null) = Set(
        workoutId = 1, exerciseType = type, weight = Kilograms(kg), targetReps = RepCount(5),
        completedReps = RepCount(5), avgVelocity = MetersPerSecond(0.5f), peakVelocity = MetersPerSecond(0.8f),
        jumpHeight = jump?.let { Meters(it) }, timestamp = 1L
    )

    @Test fun `a whole weight reads like a manual set`() {
        val line = set(ExerciseType.BACK_SQUAT, 100f).summaryText(resources, 1, "Back squat", null)
        assertEquals("Set 1: Back squat - 100 kg x 5 reps \u00B7 average speed 0.50 m/s", line)
    }

    @Test fun `a half kilo is not truncated`() {
        val line = set(ExerciseType.BACK_SQUAT, 102.5f).summaryText(resources, 2, "Back squat", null)
        assertEquals("Set 2: Back squat - 102.5 kg x 5 reps \u00B7 average speed 0.50 m/s", line)
    }

    @Test fun `a loaded jump shows the load with the same format`() {
        val line = set(ExerciseType.LOADED_JUMP, 22.5f, jump = 0.4f).summaryText(resources, 1, "Loaded jump", null)
        assertEquals("Set 1: Loaded jump - 5 jumps \u00B7 22.5 kg \u00B7 best 40 cm", line)
    }

    @Test fun `numbers in the line do not follow the device locale`() {
        val saved = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.ITALY)
        try {
            val squat = set(ExerciseType.BACK_SQUAT, 102.5f).summaryText(resources, 1, "Back squat", null)
            assertEquals("Set 1: Back squat - 102.5 kg x 5 reps \u00B7 average speed 0.50 m/s", squat)
            val jump = set(ExerciseType.VERTICAL_JUMP, 0f, jump = 0.4f).summaryText(resources, 1, "Jump", null)
            assertEquals("Set 1: Jump - 5 jumps \u00B7 best 40 cm", jump)
        } finally {
            java.util.Locale.setDefault(saved)
        }
    }

    @Test fun `a manual set shows its notes and no velocity`() {
        val manual = set(ExerciseType.BACK_SQUAT, 20f).copy(isManual = true, exerciseName = "Curl")
        assertEquals("Set 1: Curl - 20 kg x 5 reps", manual.summaryText(resources, 1, "Curl", null))
        val noted = manual.copy(notes = "slow")
        assertEquals("Set 1: Curl - 20 kg x 5 reps \u00B7 slow", noted.summaryText(resources, 1, "Curl", null))
    }

    @Test fun `an unmeasured velocity is a dash`() {
        assertEquals("-", formatVelocity(MetersPerSecond(0f)))
    }

    @Test
    @Config(qualifiers = "it")
    fun `the line is in Italian, one repetition included`() {
        val one = set(ExerciseType.BACK_SQUAT, 100f).copy(completedReps = RepCount(1))
        assertEquals(
            "Serie 1: Back squat - 100 kg x 1 ripetizione \u00B7 velocità media 0.50 m/s",
            one.summaryText(resources, 1, "Back squat", null)
        )
    }

    @Test fun `a measured velocity shows its unit`() {
        assertEquals("%.2f m/s".format(0.52f), formatVelocity(MetersPerSecond(0.52f)))
    }
}
