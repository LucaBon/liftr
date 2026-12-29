package com.liftr.ui.screens.workout

import com.liftr.domain.model.BarTrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The confirmation each logged set gets, whichever way it was logged. */
class WorkoutViewModelLoggedSetTest : WorkoutViewModelTestBase() {

    @Test
    fun `an analyzed set and a manual one are both confirmed with their number`() {
        assertNull(state.loggedSet)
        finishAnalysis(summary(weight = 100f))
        assertEquals(LoggedSet(1), state.loggedSet)

        viewModel.logManualSet("Curl", 20f, 10)
        settle()
        assertEquals(LoggedSet(2), state.loggedSet)
        assertEquals(2, state.completedSetCount)
    }

    @Test
    fun `a confirmation that was read goes away, a newer one stays`() {
        finishAnalysis(summary(weight = 100f))
        finishAnalysis(summary(weight = 110f))

        viewModel.dismissLoggedSet(LoggedSet(1))
        assertEquals(LoggedSet(2), state.loggedSet)
        viewModel.dismissLoggedSet(LoggedSet(2))
        assertNull(state.loggedSet)
    }

    @Test
    fun `an analysis without reps confirms nothing`() {
        finishAnalysis(summary(weight = 100f, reps = 0))
        assertNull(state.loggedSet)
    }

    @Test
    fun `a re-analysis is not a new set`() {
        val raw = temp.newFile("back_squat_1.mp4").also { it.writeBytes(ByteArray(8)) }
        finishAnalysis(
            summary(weight = 100f, barTrackSource = BarTrackSource.LANDMARKS),
            sourceVideoPath = raw.absolutePath
        )
        viewModel.dismissLoggedSet(LoggedSet(1))

        viewModel.reanalyzeWithPlateTap(0.5f to 0.5f)
        finishAnalysis(
            summary(weight = 100f, reps = 4, barTrackSource = BarTrackSource.PLATE),
            sourceVideoPath = raw.absolutePath
        )

        assertEquals(1, state.completedSetCount)
        assertNull(state.loggedSet)
    }

    @Test
    fun `saving the workout clears the confirmation`() {
        finishAnalysis(summary(weight = 100f))
        viewModel.saveWorkout()
        idle()
        assertNull(state.loggedSet)
    }
}
