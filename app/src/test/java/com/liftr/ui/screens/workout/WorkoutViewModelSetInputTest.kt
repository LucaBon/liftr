package com.liftr.ui.screens.workout

import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.TempoPrescription
import com.liftr.domain.value.Kilograms
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream

/** What the athlete entered is what the set is analyzed and timed with. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelSetInputTest : WorkoutViewModelTestBase() {

    @Test
    fun `a target below 1 is refused and keeps the last one`() {
        viewModel.setTargetReps(8)
        for (reps in listOf(-5, 0)) viewModel.setTargetReps(reps)

        assertEquals(8, state.targetReps.value)
    }

    @Test
    fun `an import is the exercise it was picked for, not the one selected while it copies`() {
        every { videoStorageRepository.getRecordingFile(any(), any()) } returns temp.newFile("import.mp4")
        every { context.contentResolver.openInputStream(any()) } returns ByteArrayInputStream(ByteArray(8))
        viewModel.setExercise(ExerciseType.BACK_SQUAT)
        viewModel.setWeight(100f)

        viewModel.importVideo(mockk(relaxed = true))
        viewModel.setExercise(ExerciseType.BENCH_PRESS)
        viewModel.setWeight(60f)
        awaitIo { handedOverRequests.isNotEmpty() }

        assertEquals(ExerciseType.BACK_SQUAT, handedOverRequests.single().exercise)
        assertEquals(Kilograms(100f), handedOverRequests.single().weight)
    }

    @Test
    fun `a recording is the exercise selected at Stop, not while its file is written`() {
        val gate = CompletableDeferred<Unit>()
        viewModel.setExercise(ExerciseType.BACK_SQUAT)
        recordAndStop(gate)

        viewModel.setExercise(ExerciseType.BENCH_PRESS)
        gate.complete(Unit)
        idle()

        assertEquals(ExerciseType.BACK_SQUAT, handedOverRequests.single().exercise)
    }

    @Test
    fun `turning tempo on applies the tempo the picker shows, without touching it`() {
        viewModel.toggleTempoMode(true)
        tempoEnabled.value = true
        settle()

        recordAndStop()

        assertEquals(TempoPrescription.HYPERTROPHY, handedOverRequests.single().tempo)
    }

    @Test
    fun `the default rest applies to lifts without their own and to manual sets`() {
        restDurationSetting.value = 300f
        idle()

        assertEquals(300, viewModel.getRestDurationForExercise(ExerciseType.CLEAN))
        assertEquals(120, viewModel.getRestDurationForExercise(ExerciseType.BENCH_PRESS))

        viewModel.setExercise(ExerciseType.BENCH_PRESS)
        viewModel.logManualSet("Curl", 20f, 10)
        settle()
        assertEquals(300, state.restTimerState?.totalSeconds)
    }
}
