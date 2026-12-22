package com.liftr.ui.screens.workout

import androidx.lifecycle.viewModelScope
import com.liftr.domain.model.WorkoutDraft
import com.liftr.domain.usecase.SaveWorkoutUseCase
import io.mockk.coEvery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The finished sets survive the app being killed, exactly until they are saved or discarded. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelDraftTest : WorkoutViewModelTestBase() {

    private fun finishSet(weight: Float) {
        finishAnalysis(summary(weight = weight))
        viewModel.dismissSummary()
        idle()
    }

    private fun draftWeights() = draftRepository.stored?.sets?.map { it.weight.value }

    /** The process is gone: nothing the old screen had pending runs, and only the disk is left. */
    private fun killAndReopen() {
        viewModel.viewModelScope.cancel()
        openScreen()
    }

    /** Makes the stored draft look [ms] older than it is. */
    private fun ageDraft(ms: Long) {
        draftRepository.stored = draftRepository.stored!!.let { d ->
            WorkoutDraft(d.startedAtMs - ms, d.sets.map { it.copy(timestamp = it.timestamp - ms) })
        }
    }

    @Test
    fun `every finished set is on disk at once`() {
        finishSet(100f)
        assertEquals(listOf(100f), draftWeights())
        finishSet(110f)
        assertEquals(listOf(100f, 110f), draftWeights())
    }

    @Test
    fun `a killed workout goes on with its sets and its start time`() {
        finishSet(100f)
        finishSet(110f)
        val startedAt = draftRepository.stored!!.startedAtMs

        killAndReopen()

        assertEquals(2, state.completedSetCount)
        assertEquals(RecoveredSession(sets = 2, savedToHistory = false), state.recoveredSession)
        finishSet(120f)
        assertEquals(listOf(100f, 110f, 120f), savedWeightsAfterSave())
        assertEquals(startedAt, savedWorkouts.single().date.time)
    }

    @Test
    fun `an old interrupted workout is saved as its own, not mixed into the new one`() {
        finishSet(100f)
        ageDraft(WorkoutDraft.RESUME_WINDOW_MS + 60_000)
        val old = draftRepository.stored!!

        killAndReopen()

        val saved = savedWorkouts.single()
        assertEquals(listOf(100f), saved.sets.map { it.weight.value })
        assertEquals(old.startedAtMs, saved.date.time)
        assertEquals(old.lastSetAtMs - old.startedAtMs, saved.duration)
        assertEquals(0, state.completedSetCount)
        assertEquals(RecoveredSession(sets = 1, savedToHistory = true), state.recoveredSession)
        assertNull(draftRepository.stored)
    }

    @Test
    fun `an old workout that cannot be saved is kept in the session`() {
        finishSet(100f)
        ageDraft(WorkoutDraft.RESUME_WINDOW_MS + 60_000)
        coEvery { saveWorkoutUseCase(any()) } coAnswers {
            kotlinx.coroutines.yield()
            Result.failure(IllegalStateException("disk full"))
        }

        killAndReopen()

        assertEquals(1, state.completedSetCount)
        assertEquals(listOf(100f), draftWeights())
    }

    @Test
    fun `saving clears the draft even though the screen closes at once`() {
        finishSet(100f)
        val written = CompletableDeferred<Unit>()
        coEvery { saveWorkoutUseCase(any()) } coAnswers {
            written.await()
            savedWorkouts += firstArg<SaveWorkoutUseCase.Params>().workout
            Result.success(1L)
        }

        viewModel.saveWorkout()
        settle()
        assertEquals("still on disk until the write succeeds", listOf(100f), draftWeights())
        viewModel.viewModelScope.cancel()
        written.complete(Unit)
        idle()

        assertEquals(1, savedWorkouts.size)
        assertNull(draftRepository.stored)
    }

    @Test
    fun `a failed save keeps the draft`() {
        finishSet(100f)
        coEvery { saveWorkoutUseCase(any()) } coAnswers {
            kotlinx.coroutines.yield()
            Result.failure(IllegalStateException("disk full"))
        }

        viewModel.saveWorkout()
        idle()

        assertEquals(1, state.completedSetCount)
        assertEquals(listOf(100f), draftWeights())
    }

    @Test
    fun `discarded sets do not come back`() {
        finishSet(100f)

        viewModel.discardSession()
        idle()
        killAndReopen()

        assertEquals(0, state.completedSetCount)
        assertNull(state.recoveredSession)
    }
}
