package com.liftr.ui.screens.workout

import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.model.CalibrationQuality
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.FeedbackEvent
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.VelocityData
import com.liftr.domain.usecase.FrameProcessingResult
import com.liftr.domain.usecase.PhaseResult
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The optional live rep counter: a count and nothing else, and it never changes what is saved. */
class WorkoutViewModelRepCounterTest : WorkoutViewModelTestBase() {

    private fun counterOn(exercise: ExerciseType = ExerciseType.BACK_SQUAT) {
        repCounterSetting.value = true
        viewModel.setExercise(exercise)
        idle()
    }

    private fun repFrame(repCount: Int, averageVelocity: Float) = FrameProcessingResult.Success(
        poseResult = mockk<PoseResult>(relaxed = true),
        velocityData = VelocityData(
            instantaneous = MetersPerSecond(averageVelocity),
            average = MetersPerSecond(averageVelocity),
            position = Meters(0.3f),
            timestamp = 0L
        ),
        phaseResult = PhaseResult(
            newState = ExercisePhaseState.initial(),
            repCounted = true,
            repCount = repCount,
            debugInfo = ""
        ),
        calibrationQuality = CalibrationQuality.OPTIMAL
    )

    /** Feeds one frame per result through the live pipeline, one after the other. */
    private fun feed(vararg results: FrameProcessingResult) {
        for (result in results) {
            coEvery { processFrameUseCase(any()) } returns result
            viewModel.processFrame(mockk(relaxed = true))
            settle()
        }
    }

    private fun startCountedSet(exercise: ExerciseType = ExerciseType.BACK_SQUAT) {
        counterOn(exercise)
        viewModel.startRecording()
        settle()
        assertTrue("the set is being filmed", state.isVideoRecording)
        assertTrue("and counted live", state.isRecording)
    }

    private fun stopCurrentRecording() {
        coEvery { videoRecordingManager.stopRecording() } returns temp.newFile().also { it.writeBytes(ByteArray(8)) }
        viewModel.stopRecording()
        idle()
    }

    @Test
    @Suppress("MaxLineLength")
    fun `analysis mode resolves to post-exercise in a release configuration even when the stored setting is real-time`() {
        realTimeAllowed = false
        analysisMode.value = "real_time"
        idle()

        assertEquals(AnalysisMode.POST_EXERCISE, state.analysisMode)
        viewModel.startRecording()
        settle()
        assertTrue("a release build records the video", state.isVideoRecording)
    }

    @Test
    fun `with the counter gate closed a stored rep counter setting does not enable the counter`() {
        repCounterAllowed = false
        repCounterSetting.value = true
        idle()

        for (exercise in REP_COUNTER_EXERCISES) {
            viewModel.setExercise(exercise)
            idle()
            assertFalse("counter off for $exercise", state.repCounterEnabled)

            feedbackEmitter.clear()
            viewModel.startRecording()
            settle()
            assertTrue("the set is filmed", state.isVideoRecording)
            assertFalse("and not counted live for $exercise", state.isRecording)
            coVerify(exactly = 0) { processFrameUseCase.startSet() }
            coVerify(exactly = 0) { processFrameUseCase(any()) }
            assertTrue("nothing is spoken", feedbackEmitter.emittedEvents.none { it is FeedbackEvent.RepCounted })
            stopCurrentRecording()
        }
    }

    @Test
    fun `live count reaching the target does not stop the recording`() {
        startCountedSet()

        feed(repFrame(repCount = 5, averageVelocity = 0.5f))

        assertEquals("the count is shown", 5, state.repCount.value)
        assertTrue("the recording goes on", state.isVideoRecording)
        coVerify(exactly = 0) { videoRecordingManager.stopRecording() }
    }

    // No jump case: the jumps are not eligible for the counter, so no live jump height can be spoken.
    @Test
    fun `rep counter mode emits a spoken count and no velocity, velocity-loss or jump-height event`() {
        startCountedSet()
        feedbackEmitter.clear()

        // The second rep is far slower: in real-time mode that speaks a velocity-loss alert.
        feed(repFrame(repCount = 1, averageVelocity = 0.75f), repFrame(repCount = 2, averageVelocity = 0.30f))

        assertEquals(
            listOf<FeedbackEvent>(FeedbackEvent.RepCounted(1), FeedbackEvent.RepCounted(2)),
            feedbackEmitter.emittedEvents
        )
    }

    @Test
    fun `rep counter mode does not score reps or update velocity loss`() {
        startCountedSet()

        feed(repFrame(repCount = 1, averageVelocity = 0.75f), repFrame(repCount = 2, averageVelocity = 0.30f))

        assertEquals(2, state.repCount.value)
        assertNull("no live score", state.currentRepScore)
        assertNull("no live zone", state.vbtZone)
        assertEquals("no velocity-loss bookkeeping", 0f, state.velocityLossState.currentLossPercent, 0f)
        assertFalse(state.velocityLossState.shouldStop)
    }

    @Test
    fun `counter is not bound for clean, snatch, deadlift, air squat and the jumps`() {
        repCounterSetting.value = true
        idle()
        val counted = setOf(ExerciseType.BACK_SQUAT, ExerciseType.FRONT_SQUAT, ExerciseType.BENCH_PRESS)
        assertEquals(counted, REP_COUNTER_EXERCISES)

        for (exercise in ExerciseType.entries) {
            viewModel.setExercise(exercise)
            idle()
            assertEquals("counter bound for $exercise", exercise in counted, state.repCounterEnabled)
        }
        for (exercise in listOf(
            ExerciseType.CLEAN, ExerciseType.SNATCH, ExerciseType.DEADLIFT, ExerciseType.AIR_SQUAT,
            ExerciseType.VERTICAL_JUMP, ExerciseType.LOADED_JUMP, ExerciseType.APPROACH_JUMP
        )) {
            viewModel.setExercise(exercise)
            idle()
            viewModel.startRecording()
            settle()
            assertTrue(state.isVideoRecording)
            assertFalse("no live frames for $exercise", state.isRecording)
            stopCurrentRecording()
        }
    }

    @Test
    fun `live per-set state is reset at the start of each recording`() {
        counterOn()

        viewModel.startRecording()
        settle()
        coVerify(exactly = 1) { processFrameUseCase.startSet() }
        feed(repFrame(repCount = 1, averageVelocity = 0.5f))
        assertEquals("a rep is counted in set 1", 1, state.repCount.value)
        stopCurrentRecording()

        viewModel.startRecording()
        settle()
        coVerify(exactly = 2) { processFrameUseCase.startSet() }
        assertEquals(0, state.repCount.value)
    }
}
