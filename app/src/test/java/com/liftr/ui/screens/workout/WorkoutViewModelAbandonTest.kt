package com.liftr.ui.screens.workout

import android.content.Context
import android.content.Intent
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.camera.video.VideoRecordEvent
import androidx.lifecycle.SavedStateHandle
import com.liftr.R
import com.liftr.data.export.VideoShareManager
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.Workout
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.domain.repository.CustomExerciseRepository
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.repository.VideoStorageRepository
import com.liftr.domain.usecase.AnalyzeRepUseCase
import com.liftr.domain.usecase.CheckPersonalRecordsUseCase
import com.liftr.domain.usecase.LogManualSetUseCase
import com.liftr.domain.usecase.ProcessWorkoutFrameUseCase
import com.liftr.domain.usecase.SaveWorkoutUseCase
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import com.liftr.domain.vision.IPoseDetector
import com.liftr.feedback.FakeFeedbackEmitter
import com.liftr.service.VideoAnalysisService
import com.liftr.service.VideoAnalysisService.AnalysisState
import com.liftr.vision.camera.CameraManager
import com.liftr.vision.camera.PostExerciseRecorder
import com.liftr.vision.camera.VideoRecordingManager
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

/** What happens to work the athlete discards while leaving the screen: recordings and analyses. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelAbandonTest : WorkoutViewModelTestBase() {

    @Test
    fun `abandoning a recording keeps the completed sets and lets them be saved`() {
        finishAnalysis(summary(weight = 100f))
        viewModel.startRecording()
        settle()
        assertTrue(state.isVideoRecording)

        viewModel.abandonInFlightWork()
        settle()

        assertFalse("the recording is gone", state.isVideoRecording)
        verify { videoRecordingManager.abandonRecording() }
        assertEquals("the finished set is untouched", 1, state.completedSetCount)
        assertEquals(LeaveDialog.SAVE, state.leaveDialog)
        viewModel.saveWorkout()
        idle()
        assertEquals(listOf(100f), savedWorkouts.single().sets.map { it.weight.value })
    }

    @Test
    fun `abandoning analyses in flight keeps the completed sets and lets them be saved`() {
        finishAnalysis(summary(weight = 100f))
        recordAndStop()
        assertEquals(1, state.analysesInFlight)

        viewModel.abandonInFlightWork()
        idle()

        assertEquals(0, state.analysesInFlight)
        assertEquals("the finished set is untouched", 1, state.completedSetCount)
        viewModel.saveWorkout()
        idle()
        assertEquals(
            "save is not blocked by the abandoned analysis",
            listOf(100f),
            savedWorkouts.single().sets.map { it.weight.value }
        )
    }

    @Test
    fun `the late result of an abandoned analysis is dropped and the next one still counts`() {
        sessionWithOneSet()
        val abandoned = handOverSet()
        viewModel.abandonInFlightWork()
        idle()
        assertTrue("the old owner is released", abandoned in releasedOwners)
        assertTrue("the ViewModel listens to a new owner", currentOwner != abandoned)

        finishAnalysis(summary(weight = 140f), owner = abandoned)

        assertEquals("the late set is not added", 1, state.completedSetCount)
        assertNull("no summary for a set the athlete discarded", state.lastSetSummary)
        assertTrue(state.pendingResults.isEmpty())
        assertEquals("the count never goes below zero", 0, state.analysesInFlight)

        // A late failure is dropped the same way, and a later set is not swallowed by it.
        val second = handOverSet()
        viewModel.abandonInFlightWork()
        idle()
        publish(AnalysisState.Error("Analysis failed"), owner = second)
        assertNull(state.analysisError)
        handOverSet()
        assertEquals(1, state.analysesInFlight)
        finishAnalysis(summary(weight = 160f))
        assertEquals(0, state.analysesInFlight)
        assertEquals(2, state.completedSetCount)
    }

    @Test
    fun `an abandoned analysis is not matched to a later set whose file is missing`() {
        sessionWithOneSet()
        val a = handOverSet()
        viewModel.abandonInFlightWork()
        idle()

        coEvery { videoRecordingManager.stopRecording() } returns null
        viewModel.startRecording()
        settle()
        viewModel.stopRecording()
        idle()
        assertEquals("set B reports its own failure", 0, state.analysesInFlight)
        assertNotNull(state.analysisError)

        finishAnalysis(summary(weight = 140f), owner = a)

        assertEquals("the discarded set is not applied", 1, state.completedSetCount)
        assertNull("and no summary pops up", state.lastSetSummary)
        assertEquals(0, state.analysesInFlight)
    }

    @Test
    fun `an abandoned analysis does not hide the service rejecting the next set`() {
        sessionWithOneSet()
        val a = handOverSet()
        viewModel.abandonInFlightWork()
        idle()
        handOverSet()

        publish(AnalysisState.Error("Recording file not found or empty."))
        assertEquals("the athlete hears about set B", "Recording file not found or empty.", state.analysisError)
        assertEquals(0, state.analysesInFlight)

        finishAnalysis(summary(weight = 140f), owner = a)
        assertEquals("the discarded set is not applied", 1, state.completedSetCount)
        assertNull(state.lastSetSummary)
    }

    @Test
    fun `a set abandoned before it was handed over never reaches the service and does not hide a later import`() {
        sessionWithOneSet()
        val gate = CompletableDeferred<Unit>()
        recordAndStop(gate)
        assertEquals("counted while its file is written", 1, state.analysesInFlight)
        viewModel.abandonInFlightWork()
        idle()

        every { videoStorageRepository.getRecordingFile(any(), any()) } returns temp.newFile("import_c.mp4")
        every { context.contentResolver.openInputStream(any()) } returns ByteArrayInputStream(ByteArray(8))
        viewModel.importVideo(mockk(relaxed = true))
        awaitIo { state.analysisProgress != null }
        assertEquals(1, state.analysesInFlight)

        gate.complete(Unit)
        idle()
        finishAnalysis(summary(weight = 140f))

        assertEquals("the import is applied", 2, state.completedSetCount)
        assertEquals(0, state.analysesInFlight)
        assertEquals("only the import was handed to the service", 1, handedOverOwners.size)
        assertEquals(currentOwner, handedOverOwners.single())
    }

    @Test
    fun `abandoning in the gap between stop and hand-over leaves no stale progress banner`() {
        sessionWithOneSet()
        val gate = CompletableDeferred<Unit>()
        recordAndStop(gate)
        assertNotNull("the stop shows a placeholder while the file is written", state.analysisProgress)

        viewModel.abandonInFlightWork()
        idle()
        gate.complete(Unit)
        idle()

        assertNull("nothing is analyzing: no frozen banner", state.analysisProgress)
        assertFalse(state.analysisProgressDismissed)
        assertEquals(0, state.analysesInFlight)
        assertTrue(handedOverOwners.isEmpty())
    }

    @Test
    fun `a late failure of an abandoned recording does not stop the next recording`() {
        viewModel.startRecording()
        settle()
        val callbackOfFirst = recordingCallbacks.single()
        viewModel.abandonInFlightWork()
        viewModel.startRecording()
        settle()
        assertTrue("the next set is being recorded", state.isVideoRecording)

        callbackOfFirst(
            mockk<VideoRecordEvent.Finalize> {
                every { hasError() } returns true
                every { error } returns 1
            }
        )
        settle()

        assertTrue("the next recording is left alone", state.isVideoRecording)
    }

    @Test
    fun `an import abandoned while it is copied is not handed to the service`() {
        sessionWithOneSet()
        val copy = temp.newFile("import_d.mp4")
        var deleted = false
        every { videoStorageRepository.getRecordingFile(any(), any()) } returns copy
        every { videoStorageRepository.deleteRecording(any()) } answers { deleted = true; true }
        every { context.contentResolver.openInputStream(any()) } returns ByteArrayInputStream(ByteArray(8))

        viewModel.importVideo(mockk(relaxed = true))
        viewModel.abandonInFlightWork()
        awaitIo { deleted }

        assertTrue("the copy of a discarded import is removed", deleted)
        assertTrue("nothing was handed to the service", handedOverOwners.isEmpty())
        assertEquals(0, state.analysesInFlight)
        assertNull("no error for a set the athlete discarded", state.analysisError)
        assertEquals(1, state.completedSetCount)
    }

    @Test
    fun `an abandoned analysis that never reports back does not swallow the next set`() {
        sessionWithOneSet()
        handOverSet()
        viewModel.abandonInFlightWork()
        idle()

        handOverSet()
        finishAnalysis(summary(weight = 140f))

        assertEquals(2, state.completedSetCount)
        assertEquals(0, state.analysesInFlight)
        assertEquals(listOf(100f, 140f), appliedWeights())
    }

    @Test
    fun `two abandoned analyses and a fresh set, the fresh one arrives in between`() {
        sessionWithOneSet()
        val first = handOverSet()
        val second = handOverSet()
        assertEquals(first, second)
        viewModel.abandonInFlightWork()
        idle()
        val fresh = handOverSet()

        finishAnalysis(summary(weight = 120f), owner = first)
        finishAnalysis(summary(weight = 160f), owner = fresh)
        finishAnalysis(summary(weight = 130f), owner = second)

        assertEquals(2, state.completedSetCount)
        assertEquals(0, state.analysesInFlight)
        assertEquals(listOf(100f, 160f), appliedWeights())
    }

    @Test
    fun `two abandoned analyses and a fresh set, the fresh one arrives first`() {
        sessionWithOneSet()
        val first = handOverSet()
        val second = handOverSet()
        viewModel.abandonInFlightWork()
        idle()
        val fresh = handOverSet()

        finishAnalysis(summary(weight = 160f), owner = fresh)
        finishAnalysis(summary(weight = 120f), owner = first)
        publish(AnalysisState.Error("Analysis failed"), owner = second)

        assertEquals(2, state.completedSetCount)
        assertNull("the abandoned failure is not shown", state.analysisError)
        assertEquals(0, state.analysesInFlight)
        assertEquals(listOf(100f, 160f), appliedWeights())
    }
}
