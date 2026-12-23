package com.liftr.ui.screens.workout

import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.usecase.CheckPersonalRecordsUseCase
import io.mockk.coEvery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Test

/** The session is saved only at its end, so each set is also compared with the ones before it. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelRecordsTest : WorkoutViewModelTestBase() {

    /** Every check, as the weight of its set and the weights it was compared with. */
    private val checks = mutableListOf<Pair<Float, List<Float>>>()

    private fun recordChecks() {
        coEvery { checkPersonalRecordsUseCase(any()) } coAnswers {
            val params = firstArg<CheckPersonalRecordsUseCase.Params>()
            checks += params.set.weight.value to params.otherSessionSets.map { it.weight.value }
            emptyList()
        }
    }

    @Test
    fun `a set is compared with the session's other sets and never with itself`() {
        recordChecks()

        finishAnalysis(summary(weight = 110f))
        finishAnalysis(summary(weight = 105f))
        idle()

        assertEquals(listOf(110f to emptyList(), 105f to listOf(110f)), checks)
    }

    @Test
    fun `a re-analyzed set is not compared with the version it replaces`() {
        recordChecks()
        val raw = temp.newFile("records_raw.mp4").also { it.writeBytes(ByteArray(8)) }
        finishAnalysis(
            summary(weight = 100f, barTrackSource = BarTrackSource.LANDMARKS), sourceVideoPath = raw.absolutePath
        )
        finishAnalysis(summary(weight = 90f))
        viewModel.reanalyzeWithPlateTap(0.25f to 0.75f)
        finishAnalysis(summary(weight = 100f), sourceVideoPath = raw.absolutePath)
        idle()

        assertEquals("the session still has two sets", 2, state.completedSetCount)
        assertEquals(100f to listOf(90f), checks.last())
    }
}
