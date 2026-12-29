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

/**
 * Characterization of [WorkoutViewModel]'s session paths: saving the workout and
 * handling analyses that finish while the athlete is doing something else.
 *
 * Analyses are fed in through the real [VideoAnalysisService.results] contract
 * (the flow is replaced by one the test controls); every assertion reads state
 * the ViewModel itself computed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelSessionTest : WorkoutViewModelTestBase() {

    @Test
    fun `saveWorkout twice before the write finishes persists the workout once`() {
        finishAnalysis(summary(weight = 100f))
        val gate = CompletableDeferred<Unit>()
        coEvery { saveWorkoutUseCase(any()) } coAnswers {
            savedWorkouts += firstArg<SaveWorkoutUseCase.Params>().workout
            gate.await()
            Result.success(1L)
        }

        viewModel.saveWorkout()
        idle()
        // A set arrives while the first write is still in flight, then Save is tapped again.
        finishAnalysis(summary(weight = 140f))
        viewModel.saveWorkout()
        idle()
        gate.complete(Unit)
        idle()

        assertEquals(1, savedWorkouts.size)
        assertEquals(listOf(100f), savedWorkouts.single().sets.map { it.weight.value })
        assertTrue(state.workoutSaved)
        // The set that arrived mid-write is still waiting for the next save.
        assertEquals(1, state.completedSetCount)
    }

    @Test
    fun `saveWorkout tapped twice persists the workout once`() {
        finishAnalysis(summary(weight = 100f))
        val gate = CompletableDeferred<Unit>()
        coEvery { saveWorkoutUseCase(any()) } coAnswers {
            savedWorkouts += firstArg<SaveWorkoutUseCase.Params>().workout
            gate.await()
            Result.success(1L)
        }

        viewModel.saveWorkout()
        viewModel.saveWorkout()
        idle()
        gate.complete(Unit)
        idle()

        assertEquals(1, savedWorkouts.size)
        assertEquals(listOf(100f), savedWorkouts.single().sets.map { it.weight.value })
    }

    @Test
    fun `failed save puts the sets back ahead of sets added during the write`() {
        finishAnalysis(summary(weight = 100f))
        val gate = CompletableDeferred<Unit>()
        coEvery { saveWorkoutUseCase(any()) } coAnswers {
            gate.await()
            Result.failure(IllegalStateException("disk full"))
        }

        viewModel.saveWorkout()
        idle()
        assertEquals("sets are taken out while the write runs", 0, state.completedSetCount)
        finishAnalysis(summary(weight = 140f))
        gate.complete(Unit)
        idle()

        assertEquals(2, state.completedSetCount)
        assertNotNull(state.analysisError)
        assertFalse(state.workoutSaved)
        // The next save persists both, the original first.
        coEvery { saveWorkoutUseCase(any()) } coAnswers {
            savedWorkouts += firstArg<SaveWorkoutUseCase.Params>().workout
            yield()
            Result.success(2L)
        }
        viewModel.saveWorkout()
        idle()
        assertEquals(listOf(100f, 140f), savedWorkouts.single().sets.map { it.weight.value })
        assertTrue(state.workoutSaved)
    }

    @Test
    fun `analyzed set with zero reps is not added to the session`() {
        finishAnalysis(summary(weight = 100f, reps = 0))

        assertEquals(0, state.completedSetCount)
        assertNull("no rest for a set that was not kept", state.restTimerState)
        viewModel.saveWorkout()
        idle()
        coVerify(exactly = 0) { saveWorkoutUseCase(any()) }
    }

    @Test
    fun `analysis finishing during the next video recording is queued, not shown`() {
        viewModel.startRecording()
        settle()
        assertTrue("the next set is being recorded", state.isVideoRecording)
        assertFalse(state.isRecording)

        finishAnalysis(summary(weight = 100f))

        assertNull("no summary over a recording", state.lastSetSummary)
        assertEquals(listOf(100f), state.pendingResults.map { it.summary.weight.value })
        assertTrue("the recording is left alone", state.isVideoRecording)
        assertNull("no notice while the recording runs", state.analysisCompleteMessage)
        assertNull("no rest scrim over a set in progress", state.restTimerState)
        assertEquals("the set still counts", 1, state.completedSetCount)
    }

    @Test
    fun `analysis finishing during the next live recording is queued, not shown`() {
        analysisMode.value = "real_time"
        idle()
        viewModel.startRecording()
        settle()
        assertTrue("the next set is being recorded", state.isRecording)

        finishAnalysis(summary(weight = 100f))

        assertNull("no summary over a recording", state.lastSetSummary)
        assertEquals(listOf(100f), state.pendingResults.map { it.summary.weight.value })
        assertTrue("the recording is left alone", state.isRecording)
        assertNull("no notice while the recording runs", state.analysisCompleteMessage)
        assertNull("no rest scrim over a set in progress", state.restTimerState)
        assertEquals("the set still counts", 1, state.completedSetCount)
    }

    @Test
    fun `analysis finishing while a summary is open is queued oldest first`() {
        finishAnalysis(summary(weight = 100f))
        assertEquals(100f, openSummaryWeight())

        finishAnalysis(summary(weight = 120f))
        finishAnalysis(summary(weight = 140f))

        assertEquals("the open summary is not replaced", 100f, openSummaryWeight())
        assertEquals(listOf(120f, 140f), state.pendingResults.map { it.summary.weight.value })
        assertEquals(3, state.completedSetCount)

        viewModel.dismissSummary()
        viewModel.showPendingAnalysisResults()
        assertEquals(120f, openSummaryWeight())
        assertEquals(listOf(140f), state.pendingResults.map { it.summary.weight.value })

        viewModel.dismissSummary()
        viewModel.showPendingAnalysisResults()
        assertEquals(140f, openSummaryWeight())
        assertTrue(state.pendingResults.isEmpty())
    }

    @Test
    fun `an analysis and its re-analysis replace the set and start no rest timer`() {
        val raw = temp.newFile("back_squat_1.mp4").also { it.writeBytes(ByteArray(8)) }
        finishAnalysis(
            summary(weight = 100f, reps = 5, barTrackSource = BarTrackSource.LANDMARKS),
            sourceVideoPath = raw.absolutePath
        )
        assertEquals(1, state.completedSetCount)
        assertNull("the first analysis does not start the rest timer", state.restTimerState)
        assertNotNull("the plate was not found: the tap is offered", state.plateReanalysis)

        viewModel.reanalyzeWithPlateTap(0.5f to 0.5f)
        finishAnalysis(
            summary(weight = 100f, reps = 4, barTrackSource = BarTrackSource.PLATE),
            sourceVideoPath = raw.absolutePath
        )

        assertEquals("replaced, not added", 1, state.completedSetCount)
        assertNull("a re-analysis is not a new set: no rest", state.restTimerState)
        viewModel.saveWorkout()
        idle()
        assertEquals(listOf(4), savedWorkouts.single().sets.map { it.completedReps.value })
    }

    @Test
    fun `hasUnsavedSets is true while an analysis is in flight`() {
        assertFalse("nothing to lose yet", viewModel.hasUnsavedSets())

        recordAndStop()

        assertTrue("a set is being analyzed", viewModel.hasUnsavedSets())
        assertEquals("nothing is saved yet", 0, state.completedSetCount)
        finishAnalysis(summary(weight = 100f))
        assertTrue(viewModel.hasUnsavedSets())
    }

    @Test
    fun `hasUnsavedSets is true in the gap between stop and the analysis being queued`() {
        val gate = CompletableDeferred<Unit>()
        recordAndStop(gate)

        assertFalse("the recording is closed", state.isVideoRecording)
        assertTrue("the file is still being written", viewModel.hasUnsavedSets())

        gate.complete(Unit)
        idle()
        assertTrue("the analysis is queued", viewModel.hasUnsavedSets())
    }

    @Test
    fun `an analysis that fails brings the in-flight count back to zero`() {
        recordAndStop()
        assertTrue(viewModel.hasUnsavedSets())

        publish(AnalysisState.Error("Analysis failed"))

        assertFalse("nothing is left to wait for", viewModel.hasUnsavedSets())
        assertEquals("Analysis failed", state.analysisError)
    }

    @Test
    fun `a recording whose file never appears brings the in-flight count back to zero`() {
        coEvery { videoRecordingManager.stopRecording() } returns null
        viewModel.startRecording()
        settle()
        viewModel.stopRecording()
        idle()

        assertFalse(viewModel.hasUnsavedSets())
        assertNotNull(state.analysisError)
    }

    @Test
    fun `a set with no reps brings the in-flight count back to zero`() {
        recordAndStop()
        finishAnalysis(summary(weight = 100f, reps = 0))

        assertFalse(viewModel.hasUnsavedSets())
    }

    @Test
    fun `save while a set is analyzing does not drop it`() {
        finishAnalysis(summary(weight = 100f))
        recordAndStop()

        viewModel.saveWorkout()
        idle()

        assertEquals("nothing is written while a set is still coming", 0, savedWorkouts.size)
        assertFalse(state.workoutSaved)
        assertEquals("the finished set stays in the session", 1, state.completedSetCount)

        finishAnalysis(summary(weight = 140f))
        viewModel.saveWorkout()
        idle()

        assertEquals(listOf(100f, 140f), savedWorkouts.single().sets.map { it.weight.value })
        assertTrue(state.workoutSaved)
    }

    @Test
    fun `an analysis whose service cannot start brings the in-flight count back to zero`() {
        every { context.startService(any()) } throws IllegalStateException("background start")
        every { context.getString(R.string.analysis_start_failed) } returns "start failed"

        recordAndStop()

        assertEquals(0, state.analysesInFlight)
        assertFalse(viewModel.hasUnsavedSets())
        assertEquals("start failed", state.analysisError)
    }

    @Test
    fun `an import that cannot be read leaves the in-flight count at zero`() {
        every { videoStorageRepository.getRecordingFile(any(), any()) } returns temp.newFile("import_bad.mp4")
        every { context.contentResolver.openInputStream(any()) } returns null
        every { context.getString(R.string.video_import_failed) } returns "import failed"

        viewModel.importVideo(mockk(relaxed = true))
        awaitIo { state.analysisError != null }

        assertEquals(0, state.analysesInFlight)
        assertEquals("import failed", state.analysisError)
    }

    @Test
    fun `an imported video counts until its analysis comes back`() {
        every { videoStorageRepository.getRecordingFile(any(), any()) } returns temp.newFile("import_ok.mp4")
        every { context.contentResolver.openInputStream(any()) } returns ByteArrayInputStream(ByteArray(8))

        viewModel.importVideo(mockk(relaxed = true))
        awaitIo { state.analysisProgress != null }

        assertEquals(1, state.analysesInFlight)
        finishAnalysis(summary(weight = 100f))
        assertEquals(0, state.analysesInFlight)
    }

    @Test
    fun `a plate re-analysis counts until its analysis comes back`() {
        val raw = temp.newFile("back_squat_plate.mp4").also { it.writeBytes(ByteArray(8)) }
        finishAnalysis(
            summary(weight = 100f, barTrackSource = BarTrackSource.LANDMARKS),
            sourceVideoPath = raw.absolutePath
        )
        assertEquals(0, state.analysesInFlight)

        viewModel.reanalyzeWithPlateTap(0.5f to 0.5f)
        assertEquals(1, state.analysesInFlight)

        finishAnalysis(
            summary(weight = 100f, barTrackSource = BarTrackSource.PLATE),
            sourceVideoPath = raw.absolutePath
        )
        assertEquals(0, state.analysesInFlight)
    }
}
