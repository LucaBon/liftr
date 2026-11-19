package com.liftr.ui.screens.workout

import com.liftr.domain.model.ExerciseType
import com.liftr.service.VideoAnalysisService.AnalysisState
import io.mockk.every
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A failed analysis stays on screen, with Retry and Discard, until the athlete deals with it. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelFailedRowTest : WorkoutViewModelTestBase() {

    private fun failedSet(): java.io.File {
        viewModel.setExercise(ExerciseType.BACK_SQUAT)
        viewModel.setWeight(100f)
        handOverSet()
        val file = handedOverRequests.last().file
        publish(AnalysisState.Error("Analysis failed", recordingPath = file.absolutePath))
        return file
    }

    @Test
    fun `the retry action is offered only while a failed analysis is retained`() {
        assertTrue("nothing failed, nothing offered", state.failedAnalyses.isEmpty())

        val file = failedSet()
        val entry = state.failedAnalyses.single()
        assertTrue(entry.actionsOffered)

        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()
        assertTrue(state.failedAnalyses.single().retrying)
        assertFalse("a retrying row offers no action", state.failedAnalyses.single().actionsOffered)

        publish(AnalysisState.Error("again", recordingPath = file.absolutePath))
        assertTrue(state.failedAnalyses.single().actionsOffered)

        viewModel.dismissFailedAnalysis(file.absolutePath)
        assertTrue("discarded: nothing left to offer", state.failedAnalyses.isEmpty())
    }

    @Test
    fun `a failure stays after the banner is dismissed and after the message is cleared`() {
        failedSet()

        viewModel.dismissAnalysisProgress()
        viewModel.clearAnalysisError()
        viewModel.clearVideoMessage()
        idle()

        assertEquals(1, state.failedAnalyses.size)
        assertTrue(state.failedAnalyses.single().actionsOffered)
    }

    @Test
    fun `discard removes the entry and deletes its recording through the storage repository`() {
        val file = failedSet()
        var deleted: java.io.File? = null
        every { videoStorageRepository.deleteRecording(any()) } answers { deleted = firstArg(); true }

        viewModel.dismissFailedAnalysis(file.absolutePath)
        awaitIo { deleted != null }

        assertTrue(state.failedAnalyses.isEmpty())
        assertEquals(file, deleted)
        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()
        assertEquals("a discarded recording is not retried", 1, handedOverRequests.size)
    }

    @Test
    fun `discard of a row that is retrying does nothing`() {
        val file = failedSet()
        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()

        viewModel.dismissFailedAnalysis(file.absolutePath)
        awaitIo { false }

        assertEquals(1, state.failedAnalyses.size)
        verify(exactly = 0) { videoStorageRepository.deleteRecording(any()) }
    }
}
