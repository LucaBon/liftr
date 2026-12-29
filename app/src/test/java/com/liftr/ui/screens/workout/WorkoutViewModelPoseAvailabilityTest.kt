package com.liftr.ui.screens.workout

import com.liftr.R
import com.liftr.domain.error.LiftrError
import com.liftr.domain.usecase.FrameProcessingResult
import com.liftr.ui.common.UiError
import io.mockk.coEvery
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lazily created landmarker only learns it is unusable on a frame: the screen must follow. */
class WorkoutViewModelPoseAvailabilityTest : WorkoutViewModelTestBase() {

    @Test
    fun `pose detection starts available with no message`() {
        assertTrue(state.poseDetectionAvailable)
        assertNull(state.error)
    }

    @Test
    fun `losing availability shows the message and disables detection`() {
        poseAvailability.value = false
        idle()

        assertFalse(state.poseDetectionAvailable)
        assertEquals(UiError.Message(R.string.pose_detection_unavailable), state.error)
    }

    @Test
    fun `availability coming back restores detection and clears its own message`() {
        poseAvailability.value = false
        idle()
        poseAvailability.value = true
        idle()

        assertTrue(state.poseDetectionAvailable)
        assertNull(state.error)
    }

    @Test
    fun `availability coming back does not clear another error`() {
        poseAvailability.value = false
        idle()
        val failure = LiftrError.ValidationError("field", "bad value")
        coEvery { processFrameUseCase(any()) } returns FrameProcessingResult.Error("failed", failure)
        viewModel.processFrame(mockk(relaxed = true))
        settle()
        assertEquals(UiError.Message(R.string.error_invalid_data), state.error)
        poseAvailability.value = true
        idle()

        assertTrue(state.poseDetectionAvailable)
        assertEquals(UiError.Message(R.string.error_invalid_data), state.error)
    }

    @Test
    fun `a recording cannot start while detection is unavailable`() {
        poseAvailability.value = false
        idle()
        viewModel.clearError()
        viewModel.startRecording()

        assertFalse(state.isRecording)
        assertEquals(UiError.Message(R.string.pose_detection_unavailable), state.error)
    }
}
