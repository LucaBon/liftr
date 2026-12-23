package com.liftr.ui.screens.workout

import com.liftr.domain.model.ExerciseType
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * The rest timer counts from the moment a set ends (the Stop press, or a manual log),
 * never from the moment an analysis result arrives. Virtual time only: the countdown
 * is driven with the test scheduler, never [idle], which would run it to the end.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelRestTimerTest : WorkoutViewModelTestBase() {

    private fun advanceSeconds(seconds: Int) {
        testDispatcher.scheduler.advanceTimeBy(seconds * 1000L)
        settle()
    }

    /** Starts a recording and presses Stop; the file write ends when [gate] is completed. */
    private fun recordAndPressStop(gate: CompletableDeferred<Unit>? = null) {
        val file = temp.newFile("rest_${System.nanoTime()}.mp4").also { it.writeBytes(ByteArray(8)) }
        coEvery { videoRecordingManager.stopRecording() } coAnswers {
            gate?.await()
            file
        }
        viewModel.startRecording()
        settle()
        viewModel.stopRecording()
        settle()
    }

    @Test
    fun `stopping a recording that is handed over starts the rest timer`() {
        val gate = CompletableDeferred<Unit>()
        recordAndPressStop(gate)

        assertNotNull("the rest counts from the press, not from the hand-over", state.restTimerState)
        assertEquals(180, state.restTimerState?.remainingSeconds)

        advanceSeconds(2)
        gate.complete(Unit)
        settle()

        assertEquals("the hand-over leaves the timer running", 178, state.restTimerState?.remainingSeconds)
        assertEquals(1, handedOverRequests.size)
    }

    @Test
    fun `the rest lasts as long as the exercise just performed asks`() {
        viewModel.setExercise(ExerciseType.BENCH_PRESS)
        recordAndPressStop()

        assertEquals(120, state.restTimerState?.totalSeconds)
        assertEquals(ExerciseType.BENCH_PRESS, state.restTimerState?.exerciseType)
    }

    @Test
    fun `a recording whose file never appears starts no rest timer`() {
        coEvery { videoRecordingManager.stopRecording() } returns null
        viewModel.startRecording()
        settle()
        viewModel.stopRecording()
        settle()

        assertNull("no set, no rest", state.restTimerState)
    }

    @Test
    fun `a recording discarded while its file is written leaves no rest timer`() {
        val gate = CompletableDeferred<Unit>()
        recordAndPressStop(gate)
        assertNotNull(state.restTimerState)

        viewModel.abandonInFlightWork()
        gate.complete(Unit)
        settle()

        assertNull("the set was discarded: its rest goes with it", state.restTimerState)
        assertEquals(0, handedOverRequests.size)
    }

    @Test
    fun `stopping with no calibration starts no rest timer`() {
        calibration.value = null
        idle()
        viewModel.startRecording()
        settle()
        viewModel.stopRecording()
        settle()

        assertNull(state.restTimerState)
    }

    @Test
    fun `an analysis result does not start or restart the rest timer`() {
        recordAndPressStop()
        advanceSeconds(10)
        assertEquals(170, state.restTimerState?.remainingSeconds)

        finishAnalysis(summary(weight = 100f))

        assertEquals("the result leaves the countdown alone", 170, state.restTimerState?.remainingSeconds)
        assertEquals(180, state.restTimerState?.totalSeconds)

        viewModel.skipRest()
        finishAnalysis(summary(weight = 120f))

        assertNull("a result after Skip starts nothing", state.restTimerState)
    }

    @Test
    fun `an analysis result after the rest ended starts no new timer`() {
        recordAndPressStop()
        advanceSeconds(180)
        assertEquals(0, state.restTimerState?.remainingSeconds)
        viewModel.skipRest()

        finishAnalysis(summary(weight = 100f))

        assertNull(state.restTimerState)
    }

    @Test
    fun `an imported video's result starts no rest timer`() {
        every { videoStorageRepository.getRecordingFile(any(), any()) } returns temp.newFile("import_rest.mp4")
        every { context.contentResolver.openInputStream(any()) } returns ByteArrayInputStream(ByteArray(8))

        viewModel.importVideo(mockk(relaxed = true))
        awaitIo { state.analysisProgress != null }
        finishAnalysis(summary(weight = 100f))

        assertEquals(1, state.completedSetCount)
        assertNull("nobody just finished a set", state.restTimerState)
    }

    @Test
    fun `starting a recording clears the rest timer`() {
        recordAndPressStop()
        assertNotNull(state.restTimerState)

        viewModel.startRecording()
        settle()

        assertNull("never a timer over a set in progress", state.restTimerState)
        advanceSeconds(5)
        assertNull(state.restTimerState)
    }

    @Test
    fun `starting a live recording clears the rest timer`() {
        recordAndPressStop()
        assertNotNull(state.restTimerState)
        analysisMode.value = "real_time"
        idle()

        viewModel.startRecording()
        settle()

        assertNull(state.restTimerState)
    }

    @Test
    fun `a manual set still starts the rest timer`() {
        viewModel.logManualSet("Back Squat", 100f, 5)
        settle()

        assertNotNull(state.restTimerState)
        assertEquals(1, state.completedSetCount)
    }

    @Test
    fun `with the rest timer switched off, stop starts nothing`() {
        restTimerSetting.value = false
        idle()

        recordAndPressStop()

        assertNull(state.restTimerState)
    }

    @Test
    fun `a rest the phone slept through shows the time really left once the screen is back`() {
        recordAndPressStop()
        advanceSeconds(10)
        assertEquals(170, state.restTimerState?.remainingSeconds)

        slept = 60_000L
        viewModel.refreshRestTimer()

        assertEquals(110, state.restTimerState?.remainingSeconds)
    }
}
