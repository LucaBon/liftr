package com.liftr.ui.screens.workout

import androidx.camera.video.VideoRecordEvent
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Which recordings count as lost by the camera, so that the screen opens it afresh. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelFailedRecordingTest : WorkoutViewModelTestBase() {

    @Test
    fun `a set stopped by the athlete is no failure`() {
        recordAndStop()
        assertEquals(0, state.failedRecordings)
    }

    @Test
    fun `a recording that dies on its own counts once`() {
        viewModel.startRecording()
        settle()

        recordingCallbacks.single()(
            mockk<VideoRecordEvent.Finalize> {
                every { hasError() } returns true
                every { error } returns VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE
            }
        )
        idle()

        assertFalse(state.isVideoRecording)
        assertEquals(1, state.failedRecordings)
    }

    @Test
    fun `a recording that leaves no file counts once`() {
        coEvery { videoRecordingManager.stopRecording() } returns null
        viewModel.startRecording()
        settle()
        viewModel.stopRecording()
        idle()

        assertEquals(1, state.failedRecordings)
    }
}
