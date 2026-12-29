package com.liftr.ui.screens.workout

import com.liftr.R
import com.liftr.ui.common.UiError
import io.mockk.coEvery
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The get-ready countdown and the volume key, on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelCountdownTest : WorkoutViewModelTestBase() {

    private fun withCountdown(seconds: Int) {
        countdownSetting.value = seconds.toFloat()
        settle()
    }

    private fun advanceMs(ms: Long) {
        testDispatcher.scheduler.advanceTimeBy(ms)
        settle()
    }

    private fun recordingsStarted() = recordingCallbacks.size

    @Test
    fun `start with a countdown shows 5 to 1 then starts the recording`() {
        withCountdown(5)
        viewModel.startRecording()
        settle()

        val shown = mutableListOf<Int?>()
        shown += state.countdownSecondsLeft
        repeat(4) {
            advanceMs(1000)
            shown += state.countdownSecondsLeft
        }
        assertEquals(listOf<Int?>(5, 4, 3, 2, 1), shown)
        assertFalse("nothing is recorded during the countdown", state.isVideoRecording)
        assertEquals(0, recordingsStarted())

        advanceMs(1000)
        assertNull(state.countdownSecondsLeft)
        assertTrue(state.isVideoRecording)
        assertEquals("the recording starts once, at the end", 1, recordingsStarted())
        advanceMs(10_000)
        assertEquals(1, recordingsStarted())
    }

    @Test
    fun `countdown 0 starts at once`() {
        withCountdown(0)
        viewModel.startRecording()
        settle()

        assertNull(state.countdownSecondsLeft)
        assertTrue(state.isVideoRecording)
        assertEquals(0, feedbackEmitter.countdownBeeps)
    }

    @Test
    fun `cancelling the countdown starts nothing`() {
        withCountdown(5)
        viewModel.startRecording()
        advanceMs(2000)

        viewModel.cancelCountdown()
        settle()
        advanceMs(10_000)

        assertNull(state.countdownSecondsLeft)
        assertFalse(state.isVideoRecording)
        assertEquals(0, recordingsStarted())
        assertNull(state.error)
        assertNull(state.analysisError)
    }

    @Test
    fun `a second Start tap during the countdown cancels, it does not start twice`() {
        withCountdown(5)
        viewModel.startRecording()
        advanceMs(1000)

        viewModel.startRecording()
        advanceMs(10_000)

        assertNull(state.countdownSecondsLeft)
        assertFalse(state.isVideoRecording)
        assertEquals(0, recordingsStarted())
    }

    @Test
    fun `a refused start shows its error and no countdown`() {
        withCountdown(5)
        poseAvailability.value = false
        settle()

        viewModel.startRecording()
        advanceMs(10_000)

        assertNull(state.countdownSecondsLeft)
        assertEquals(UiError.Message(R.string.pose_detection_unavailable), state.error)
        assertEquals(0, feedbackEmitter.countdownBeeps)
        assertEquals(0, recordingsStarted())
    }

    @Test
    fun `a cancelled countdown leaves the rest timer, a started recording clears it`() {
        withCountdown(0)
        coEvery { videoRecordingManager.stopRecording() } returns
            temp.newFile("rest.mp4").also { it.writeBytes(ByteArray(8)) }
        viewModel.startRecording()
        settle()
        viewModel.stopRecording()
        settle()
        assertNotNull(state.restTimerState)

        withCountdown(3)
        viewModel.startRecording()
        advanceMs(1000)
        assertNotNull("the countdown does not clear the rest", state.restTimerState)
        viewModel.cancelCountdown()
        advanceMs(1000)
        assertNotNull("a cancelled countdown leaves the rest", state.restTimerState)

        viewModel.startRecording()
        advanceMs(3000)
        assertTrue(state.isVideoRecording)
        assertNull("the recording clears it", state.restTimerState)
    }

    @Test
    fun `one beep per counted second and none after a cancel`() {
        withCountdown(5)
        viewModel.startRecording()
        settle()
        assertEquals(1, feedbackEmitter.countdownBeeps)
        advanceMs(2000)
        assertEquals(3, feedbackEmitter.countdownBeeps)

        viewModel.cancelCountdown()
        advanceMs(10_000)
        assertEquals(3, feedbackEmitter.countdownBeeps)

        viewModel.startRecording()
        advanceMs(5000)
        assertEquals("5 more for the second countdown", 8, feedbackEmitter.countdownBeeps)
    }

    @Test
    fun `volume key does nothing when the setting is off`() {
        withCountdown(0)
        assertFalse(viewModel.onVolumeKey())
        settle()
        assertFalse(state.isVideoRecording)
    }

    @Test
    fun `volume key starts, cancels and stops when on`() {
        volumeKeySetting.value = true
        withCountdown(3)
        coEvery { videoRecordingManager.stopRecording() } returns null

        assertTrue(viewModel.onVolumeKey())
        settle()
        assertEquals(3, state.countdownSecondsLeft)

        assertTrue(viewModel.onVolumeKey())
        advanceMs(5000)
        assertNull(state.countdownSecondsLeft)
        assertFalse(state.isVideoRecording)

        assertTrue(viewModel.onVolumeKey())
        advanceMs(3000)
        assertTrue(state.isVideoRecording)

        assertTrue(viewModel.onVolumeKey())
        settle()
        assertFalse("the key stopped the set", state.isVideoRecording)
    }

    @Test
    fun `volume key leaves the volume alone in manual entry`() {
        volumeKeySetting.value = true
        withCountdown(0)
        viewModel.toggleManualEntryMode()
        settle()
        assertFalse(viewModel.onVolumeKey())
    }

    @Test
    fun `the screen being stopped cancels the countdown`() {
        withCountdown(5)
        viewModel.startRecording()
        advanceMs(1000)

        viewModel.cancelCountdown()
        advanceMs(10_000)

        assertNull(state.countdownSecondsLeft)
        assertFalse(state.isVideoRecording)
        verify(exactly = 0) { postExerciseRecorder.acquire() }
    }

    @Test
    fun `switching to manual entry during the countdown cancels it and records nothing`() {
        withCountdown(5)
        viewModel.startRecording()
        advanceMs(1000)

        viewModel.toggleManualEntryMode()
        advanceMs(10_000)

        assertNull(state.countdownSecondsLeft)
        assertFalse(state.isVideoRecording)
        assertEquals(0, recordingsStarted())
    }

    @Test
    fun `a summary opened during the countdown stops the start at the end`() {
        withCountdown(5)
        viewModel.startRecording()
        advanceMs(1000)
        finishAnalysis(summary(weight = 100f))
        viewModel.showPendingAnalysisResults()
        assertTrue(state.isSummaryOpen)

        advanceMs(10_000)

        assertNull(state.countdownSecondsLeft)
        assertFalse(state.isVideoRecording)
        assertEquals(0, recordingsStarted())
    }

    @Test
    fun `a result arriving during the countdown waits behind the chip`() {
        withCountdown(5)
        viewModel.startRecording()
        advanceMs(1000)

        finishAnalysis(summary(weight = 100f))

        assertFalse(state.isSummaryOpen)
        assertEquals(1, state.unseenAnalysisCount)
        assertNull(state.analysisCompleteMessage)

        advanceMs(10_000)
        assertTrue(state.isVideoRecording)
        coEvery { videoRecordingManager.stopRecording() } returns null
        viewModel.stopRecording()
        settle()
        viewModel.showPendingAnalysisResults()
        assertEquals(100f, openSummaryWeight())
    }
}
