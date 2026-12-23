package com.liftr.ui.screens.workout

import android.os.SystemClock
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.RestTimerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Time since boot, sleep included. Open so tests can run it on virtual time. */
open class ElapsedClock @Inject constructor() {
    open fun nowMs(): Long = SystemClock.elapsedRealtime()
}

/**
 * The rest countdown between sets. It holds the moment the rest ends rather than a number
 * of ticks, so a phone that slept through part of it shows the right time once awake.
 *
 * Main thread only, like the ViewModel that owns it.
 *
 * @param publish receives every change of the countdown; null when there is none
 * @param onFinished called once when a countdown reaches zero, not when it is cancelled
 */
class RestTimerController(
    private val scope: CoroutineScope,
    private val clock: ElapsedClock,
    private val publish: (RestTimerState?) -> Unit,
    private val onFinished: () -> Unit
) {
    /** Identifies one started rest, to cancel that one and never a newer one. */
    class Rest internal constructor()

    private var current: Rest? = null
    private var state: RestTimerState? = null
    private var endsAtMs = 0L
    private var ticker: Job? = null

    /** Starts a rest of [seconds], replacing the running one. */
    fun start(seconds: Int, exerciseType: ExerciseType?): Rest {
        ticker?.cancel()
        endsAtMs = clock.nowMs() + seconds * MS_PER_SECOND
        show(RestTimerState(totalSeconds = seconds, remainingSeconds = seconds, exerciseType = exerciseType))
        tick()
        return Rest().also { current = it }
    }

    /** Adds [seconds] to the rest on screen, if there is one. */
    fun extend(seconds: Int) {
        val timer = state ?: return
        endsAtMs = maxOf(endsAtMs, clock.nowMs()) + seconds * MS_PER_SECOND
        show(timer.copy(totalSeconds = timer.totalSeconds + seconds, remainingSeconds = remainingSeconds()))
        tick()
    }

    /** Ends the rest without announcing it. */
    fun cancel() {
        ticker?.cancel()
        current = null
        show(null)
    }

    /** [cancel], only if [rest] is still the one on screen. */
    fun cancel(rest: Rest?) {
        if (rest != null && rest === current) cancel()
    }

    /** Brings the shown time up to date now instead of at the next tick. */
    fun refresh() {
        val timer = state?.takeUnless { it.isComplete } ?: return
        val remaining = remainingSeconds()
        if (remaining == timer.remainingSeconds) return
        show(timer.copy(remainingSeconds = remaining))
        if (remaining == 0) onFinished()
    }

    private fun tick() {
        ticker?.cancel()
        ticker = scope.launch {
            while (state?.isComplete == false) {
                // To the instant the shown second changes, so ticks never drift.
                val leftMs = endsAtMs - clock.nowMs()
                delay((leftMs - 1).mod(MS_PER_SECOND) + 1)
                refresh()
            }
        }
    }

    private fun show(timer: RestTimerState?) {
        state = timer
        publish(timer)
    }

    /** Rounded up: a rest shows 0 only once it is over. */
    private fun remainingSeconds(): Int =
        ((endsAtMs - clock.nowMs()).coerceAtLeast(0L) + MS_PER_SECOND - 1).div(MS_PER_SECOND).toInt()

    private companion object {
        const val MS_PER_SECOND = 1000L
    }
}
