package com.liftr.ui.screens.workout

import com.liftr.R
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.TempoPrescription
import com.liftr.domain.value.Kilograms
import com.liftr.service.VideoAnalysisService.AnalysisState
import io.mockk.every
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A failed analysis keeps its request, so the athlete can run it again. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelRetryTest : WorkoutViewModelTestBase() {

    private val missingText = "the recording is gone"

    /** Records a set as [exercise] at [kg] and has the service report that its analysis failed. */
    private fun failedSet(exercise: ExerciseType, kg: Float, message: String = "Analysis failed"): java.io.File {
        viewModel.setExercise(exercise)
        viewModel.setWeight(kg)
        handOverSet()
        val file = handedOverRequests.last().file
        publish(AnalysisState.Error(message, recordingPath = file.absolutePath))
        return file
    }

    @Test
    fun `retry re-enqueues the failed recording with the same parameters`() {
        val file = failedSet(ExerciseType.BACK_SQUAT, 100f)
        assertEquals(0, state.analysesInFlight)
        val failed = state.failedAnalyses.single()
        assertEquals(file.absolutePath, failed.recordingPath)
        assertEquals(ExerciseType.BACK_SQUAT, failed.exercise)
        assertEquals(Kilograms(100f), failed.weight)
        assertEquals("Analysis failed", failed.message)

        viewModel.setExercise(ExerciseType.BENCH_PRESS)
        viewModel.setWeight(60f)
        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()

        assertEquals(2, handedOverRequests.size)
        val retried = handedOverRequests.last()
        assertEquals(file, retried.file)
        assertEquals(ExerciseType.BACK_SQUAT, retried.exercise)
        assertEquals(Kilograms(100f), retried.weight)
        assertEquals("counted in flight again", 1, state.analysesInFlight)
        assertEquals(currentOwner, handedOverOwners.last())
    }

    @Test
    fun `two failed analyses are kept apart and each retries its own recording`() {
        val a = failedSet(ExerciseType.BACK_SQUAT, 100f)
        val b = failedSet(ExerciseType.DEADLIFT, 140f)
        assertEquals(2, state.failedAnalyses.size)

        viewModel.retryFailedAnalysis(a.absolutePath)
        idle()
        assertEquals(listOf(b.absolutePath), state.failedAnalyses.filterNot { it.retrying }.map { it.recordingPath })
        assertEquals(a, handedOverRequests.last().file)
        assertEquals(ExerciseType.BACK_SQUAT, handedOverRequests.last().exercise)

        viewModel.retryFailedAnalysis(b.absolutePath)
        idle()
        assertTrue(state.failedAnalyses.all { it.retrying })
        assertEquals(b, handedOverRequests.last().file)
        assertEquals(ExerciseType.DEADLIFT, handedOverRequests.last().exercise)
        assertEquals(Kilograms(140f), handedOverRequests.last().weight)
    }

    @Test
    fun `a retry whose recording is gone reports it and starts nothing`() {
        every { context.getString(R.string.analysis_retry_recording_gone) } returns missingText
        val file = failedSet(ExerciseType.BACK_SQUAT, 100f)
        assertTrue(file.delete())
        val handedBefore = handedOverRequests.size

        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()

        assertEquals(handedBefore, handedOverRequests.size)
        assertEquals(missingText, state.analysisError)
        assertEquals(0, state.analysesInFlight)
        assertTrue("a doomed entry is not offered again", state.failedAnalyses.isEmpty())
    }

    @Test
    fun `discarding analyzing sets keeps the failed entries and a late error of a discarded one does not come back`() {
        val kept = failedSet(ExerciseType.BACK_SQUAT, 100f)
        val owner = handOverSet()
        val discarded = handedOverRequests.last().file
        assertEquals(1, state.failedAnalyses.size)

        viewModel.abandonInFlightWork()
        idle()
        assertEquals(
            "the athlete did not discard it",
            listOf(kept.absolutePath),
            state.failedAnalyses.map { it.recordingPath }
        )

        publish(AnalysisState.Error("late", recordingPath = discarded.absolutePath), owner = owner)
        assertEquals(listOf(kept.absolutePath), state.failedAnalyses.map { it.recordingPath })
        viewModel.retryFailedAnalysis(discarded.absolutePath)
        idle()
        assertEquals("a discarded set cannot be retried", 2, handedOverRequests.size)

        viewModel.retryFailedAnalysis(kept.absolutePath)
        idle()
        assertEquals(3, handedOverRequests.size)
        assertEquals("under the new owner", currentOwner, handedOverOwners.last())
        assertTrue(currentOwner != owner)
    }

    @Test
    fun `a refused start keeps its recording retriable`() {
        every { context.startService(any()) } throws IllegalStateException("background start")
        every { context.getString(R.string.analysis_start_failed) } returns "start failed"
        viewModel.setExercise(ExerciseType.DEADLIFT)
        viewModel.setWeight(120f)

        recordAndStop()

        val file = handedOverRequests.single().file
        assertEquals(0, state.analysesInFlight)
        assertNull("no banner left behind", state.analysisProgress)
        val failed = state.failedAnalyses.single()
        assertEquals(file.absolutePath, failed.recordingPath)
        assertEquals(ExerciseType.DEADLIFT, failed.exercise)
        assertEquals("start failed", failed.message)

        every { context.startService(any()) } returns null
        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()
        assertEquals(2, handedOverRequests.size)
        assertEquals(1, state.analysesInFlight)
        assertTrue(state.failedAnalyses.single().retrying)
    }

    @Test
    fun `a retry whose start is refused puts its entry back`() {
        val file = failedSet(ExerciseType.BACK_SQUAT, 100f)
        every { context.startService(any()) } throws SecurityException("not allowed")

        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()

        assertEquals(0, state.analysesInFlight)
        assertNull(state.analysisProgress)
        assertEquals(listOf(file.absolutePath), state.failedAnalyses.map { it.recordingPath })

        every { context.startService(any()) } returns null
        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()
        assertEquals(1, state.analysesInFlight)
        assertTrue(state.failedAnalyses.single().retrying)
    }

    @Test
    fun `a retry replays every original parameter, not the current ones`() {
        tempoEnabled.value = true
        tempoNotation.value = "3-1-X-0"
        every { cameraManager.recordingFps } returns 120
        viewModel.setTargetReps(5)
        idle()
        val file = failedSet(ExerciseType.BACK_SQUAT, 100f)
        val first = handedOverRequests.single()
        assertEquals(TempoPrescription.fromString("3-1-X-0"), first.tempo)
        assertEquals(120, first.captureFps)

        tempoNotation.value = "5-0-1-0"
        tempoEnabled.value = false
        viewModel.setTargetReps(8)
        calibration.value = CalibrationData(pixelsPerMeter = 900f, userHeight = 1.6f, shoulderWidth = 0.4f)
        every { cameraManager.recordingFps } returns 30
        idle()
        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()

        assertEquals(2, handedOverRequests.size)
        assertEquals(first, handedOverRequests.last())
        assertEquals(5, handedOverRequests.last().targetReps)
    }

    @Test
    fun `a failed plate re-analysis is retried with its plate seed`() {
        val raw = temp.newFile("plate_raw.mp4").also { it.writeBytes(ByteArray(8)) }
        finishAnalysis(
            summary(weight = 100f, barTrackSource = com.liftr.domain.model.BarTrackSource.LANDMARKS),
            sourceVideoPath = raw.absolutePath
        )
        viewModel.reanalyzeWithPlateTap(0.25f to 0.75f)
        assertEquals(0.25f to 0.75f, handedOverRequests.single().plateSeed)
        publish(AnalysisState.Error("tracker failed", recordingPath = raw.absolutePath))
        assertEquals(1, state.failedAnalyses.size)

        viewModel.retryFailedAnalysis(raw.absolutePath)
        idle()

        assertEquals(2, handedOverRequests.size)
        assertEquals(0.25f to 0.75f, handedOverRequests.last().plateSeed)
        assertEquals(Kilograms(100f), handedOverRequests.last().weight)
        assertEquals(1, state.analysesInFlight)
    }

    @Test
    fun `a repeat failure keeps its place in the list`() {
        val a = failedSet(ExerciseType.BACK_SQUAT, 100f)
        val b = failedSet(ExerciseType.DEADLIFT, 140f)

        viewModel.retryFailedAnalysis(a.absolutePath)
        idle()
        publish(AnalysisState.Error("again", recordingPath = a.absolutePath))

        assertEquals(listOf(a.absolutePath, b.absolutePath), state.failedAnalyses.map { it.recordingPath })
        assertEquals("again", state.failedAnalyses.first().message)
    }

    @Test
    fun `a failed entry is removed when its retry succeeds and kept when it fails again`() {
        val file = failedSet(ExerciseType.BACK_SQUAT, 100f)

        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()
        publish(AnalysisState.Error("Failed again", recordingPath = file.absolutePath))
        assertEquals("offered again, once", 1, state.failedAnalyses.size)
        assertEquals("Failed again", state.failedAnalyses.single().message)
        assertEquals(0, state.analysesInFlight)

        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()
        finishAnalysis(summary(weight = 100f), sourceVideoPath = file.absolutePath)
        assertTrue(state.failedAnalyses.isEmpty())
        assertEquals(0, state.analysesInFlight)
        assertNotNull(state.lastSetSummary)
    }

    @Test
    fun `retrying twice enqueues once`() {
        val file = failedSet(ExerciseType.BACK_SQUAT, 100f)

        viewModel.retryFailedAnalysis(file.absolutePath)
        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()

        assertEquals(2, handedOverRequests.size)
        assertEquals(1, state.analysesInFlight)
    }

    @Test
    fun `dismissing a failed analysis drops it and a failure without a recording is not offered`() {
        val file = failedSet(ExerciseType.BACK_SQUAT, 100f)
        viewModel.dismissFailedAnalysis(file.absolutePath)
        assertTrue(state.failedAnalyses.isEmpty())

        handOverSet()
        publish(AnalysisState.Error("Recording file not found or empty."))
        assertNull(state.failedAnalyses.firstOrNull())
    }

    @Test
    fun `abandoning a retry protects its recording and offers it again once the old run is over`() {
        val file = failedSet(ExerciseType.BACK_SQUAT, 100f)
        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()
        recordingsInUse.value = mapOf(file.absolutePath to 1)

        viewModel.abandonInFlightWork()
        idle()

        assertEquals("both deletion paths are told", setOf(file.absolutePath), keptOnRelease.last())
        val entry = state.failedAnalyses.single()
        assertTrue("no longer this screen's retry", !entry.retrying)
        assertTrue("but the old run still reads the file", !entry.actionsOffered)
        viewModel.retryFailedAnalysis(file.absolutePath)
        viewModel.dismissFailedAnalysis(file.absolutePath)
        idle()
        assertEquals("no second analysis of the same file", 2, handedOverRequests.size)
        assertEquals(1, state.failedAnalyses.size)

        recordingsInUse.value = emptyMap()
        idle()
        assertTrue(state.failedAnalyses.single().actionsOffered)
        viewModel.retryFailedAnalysis(file.absolutePath)
        idle()
        assertEquals(3, handedOverRequests.size)
        assertEquals(file, handedOverRequests.last().file)
    }
}
