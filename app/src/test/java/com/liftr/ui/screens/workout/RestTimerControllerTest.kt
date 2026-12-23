package com.liftr.ui.screens.workout

import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.RestTimerState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rest ends at a moment in time, however many ticks the phone managed to run before it. */
@OptIn(ExperimentalCoroutinesApi::class)
class RestTimerControllerTest {

    private val shown = mutableListOf<RestTimerState?>()
    private var finished = 0

    /** Time the phone spent asleep: the clock counts it, the coroutines never ran. */
    private var slept = 0L

    private fun TestScope.controller() = RestTimerController(
        scope = backgroundScope,
        clock = object : ElapsedClock() {
            override fun nowMs() = currentTime + slept
        },
        publish = { shown += it },
        onFinished = { finished++ }
    )

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private val left get() = shown.last()?.remainingSeconds

    @Test
    fun `it counts every second down and finishes once`() = runTest {
        controller().start(3, ExerciseType.BENCH_PRESS)
        pass(10_000)

        assertEquals(listOf(3, 2, 1, 0), shown.map { it?.remainingSeconds })
        assertEquals(ExerciseType.BENCH_PRESS, shown.last()?.exerciseType)
        assertEquals(1, finished)
    }

    @Test
    fun `sleep counts toward the rest`() = runTest {
        controller().start(90, null)
        pass(1_000)
        slept = 40_500
        // The pending tick runs when the phone wakes, and the next ones fall on whole seconds again.
        pass(1_000)
        assertEquals(48, left)
        pass(500)
        assertEquals(47, left)
        assertEquals(0, finished)
    }

    @Test
    fun `a rest that ended during sleep finishes once on refresh`() = runTest {
        val timer = controller()
        timer.start(90, null)
        slept = 200_000

        timer.refresh()
        assertEquals(0, left)
        pass(5_000)
        timer.refresh()

        assertEquals(1, finished)
    }

    @Test
    fun `extending adds to a running rest and restarts a finished one from now`() = runTest {
        val timer = controller()
        timer.start(10, null)
        pass(4_000)
        timer.extend(30)
        assertEquals(36, left)
        assertEquals(40, shown.last()?.totalSeconds)

        pass(36_000)
        assertEquals(0, left)
        pass(20_000)
        timer.extend(30)
        assertEquals(30, left)
        pass(30_000)
        assertEquals(0, left)
        assertEquals(2, finished)
    }

    @Test
    fun `cancelling an earlier rest leaves the newer one`() = runTest {
        val timer = controller()
        val first = timer.start(10, null)
        val second = timer.start(20, null)

        timer.cancel(first)
        timer.cancel(null)
        assertEquals(20, left)
        timer.cancel(second)
        assertNull(shown.last())
        pass(30_000)

        assertNull(shown.last())
        assertEquals(0, finished)
    }

    @Test
    fun `without a rest there is nothing to extend or refresh`() = runTest {
        val timer = controller()
        timer.extend(30)
        timer.refresh()

        assertEquals(emptyList<RestTimerState?>(), shown)
    }
}
