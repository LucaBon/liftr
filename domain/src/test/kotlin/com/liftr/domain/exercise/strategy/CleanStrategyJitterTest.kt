package com.liftr.domain.exercise.strategy

import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.BodyPartPositions
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.CalibrationQuality
import com.liftr.domain.model.MovementPhase
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.vision.IPositionCalculator
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CleanStrategy on keyframed lifts at real scale (metres from a camera 2.0 m above the floor, y grows
 * downward, 33 ms frames), clean and with landmark jitter: independent Gaussian noise on every tracked
 * height of every frame, from fixed seeds so each run is the same.
 */
class CleanStrategyJitterTest {
    private var current: BodyPartPositions? = null
    private val positions = object : IPositionCalculator {
        override fun getBodyPartPositions(poseResult: PoseResult) = current
        override fun pixelsToMeters(pixelValue: Float, poseResult: PoseResult, calibrationData: CalibrationData?) =
            pixelValue / 100f
        override fun lockedScale(): Float = 100f
        override fun getCalibrationQuality(poseResult: PoseResult, calibrationData: CalibrationData?) =
            CalibrationQuality.OPTIMAL
    }
    private val quiet = object : Logger {
        override fun d(tag: String, message: String) = Unit
        override fun i(tag: String, message: String) = Unit
        override fun w(tag: String, message: String) = Unit
        override fun e(tag: String, message: String, throwable: Throwable?) = Unit
    }
    private val strategy = CleanStrategy(positions, quiet)
    private val calibration = CalibrationData(500f, 1.75f, 0.45f, AnthropometricData.getDefaultRatios(1.75f, 75f), 0L)

    /** Wrists, shoulders, hips, elbows (m; null = not tracked) and whether the near hip and knee are bent. */
    private data class P(val w: Float?, val s: Float, val h: Float, val e: Float?, val bent: Boolean)

    private data class F(val t: Long, val w: Float?, val s: Float, val h: Float, val e: Float?, val bent: Boolean)

    private val stand = P(1.15f, .55f, 1.05f, .85f, false)
    private val setup = P(1.78f, 1.0f, 1.25f, 1.30f, true)
    private val knee = P(1.45f, .92f, 1.15f, 1.22f, true)
    private val ext = P(1.10f, .55f, 1.02f, .85f, false)
    private val peak = P(0.62f, .58f, 1.10f, .60f, false)
    private val powerCatch = P(0.70f, .62f, 1.25f, .67f, true)
    private val powerMid = P(0.66f, .58f, 1.15f, .63f, true)
    private val rack = P(0.63f, .55f, 1.05f, .60f, false)
    private val squatCatch = P(0.72f, .64f, 1.25f, .69f, true)
    private val hole = P(0.95f, .87f, 1.45f, .92f, true)
    private val squatMid = P(0.80f, .72f, 1.25f, .77f, true)
    private val hipsBar = P(1.12f, .57f, 1.07f, .87f, false)
    private val hangDip = P(1.40f, .68f, 1.12f, .98f, true)
    private val crouch = P(1.78f, .95f, 1.40f, 1.25f, true)

    /** Keyframes, linearly interpolated into 33 ms frames. */
    private inner class Lift(start: P) {
        private val keys = mutableListOf(0L to start)
        private var t = 0L

        fun go(dt: Long, p: P) = apply { t += dt; keys += t to p }
        fun hold(dt: Long) = go(dt, keys.last().second)

        /** Standing, then bending to the bar on the floor: the pull starts at 2500. */
        fun intro() = hold(1000).go(800, setup).hold(700)

        /** Floor (or hang) to the bar's peak, 700 ms. */
        fun pull() = go(400, knee).go(150, ext).go(150, peak)
        fun power(holdMs: Long = 1000) = pull().go(100, powerCatch).go(250, powerMid).go(250, rack).hold(holdMs)
        fun squat(holeMs: Long = 1000, standMs: Long = 1200) = pull().go(100, squatCatch).go(300, hole).hold(holeMs)
            .go(standMs / 2, squatMid).go(standMs / 2, rack).hold(600)
        fun lower() = go(300, hipsBar).go(500, setup).hold(700)
        fun hangRep() = go(400, hangDip).go(150, ext).go(150, peak).go(100, powerCatch).go(250, powerMid)
            .go(250, rack).hold(600).go(400, hipsBar).hold(400)

        fun frames(): List<F> {
            val out = mutableListOf<F>()
            var i = 0
            var time = 0L
            while (time <= t) {
                while (i + 1 < keys.size - 1 && keys[i + 1].first <= time) i++
                val (ta, a) = keys[i]
                val (tb, b) = keys[minOf(i + 1, keys.size - 1)]
                val k = if (tb == ta) 1f else ((time - ta).toFloat() / (tb - ta)).coerceIn(0f, 1f)
                fun lerp(x: Float?, y: Float?) = if (x == null || y == null) null else x + (y - x) * k
                out += F(time, lerp(a.w, b.w), a.s + (b.s - a.s) * k, a.h + (b.h - a.h) * k, lerp(a.e, b.e), b.bent)
                time += 33
            }
            return out
        }
    }

    private fun pose(t: Long, bent: Boolean): PoseResult {
        val l = MutableList(33) { PoseKeypoint(0f, 0f, 0f, 0.3f) }
        fun put(i: Int, x: Float, y: Float) { l[i] = PoseKeypoint(x, y, 0f, 0.9f) }
        if (bent) {
            put(PoseResult.LEFT_SHOULDER, .5f, .4f); put(PoseResult.LEFT_HIP, .5f, .6f)
            put(PoseResult.LEFT_KNEE, .7f, .6f); put(PoseResult.LEFT_ANKLE, .7f, .8f)
        } else {
            put(PoseResult.LEFT_SHOULDER, .5f, .3f); put(PoseResult.LEFT_HIP, .5f, .5f)
            put(PoseResult.LEFT_KNEE, .5f, .7f); put(PoseResult.LEFT_ANKLE, .5f, .9f)
        }
        return PoseResult(landmarks = l, timestamp = t, imageWidth = 1920, imageHeight = 1080, isPortrait = false)
    }

    /** Times (ms) at which a rep was counted, with [sigma] m of noise from [seed]. */
    private fun run(frames: List<F>, sigma: Float = 0f, seed: Long = 1): List<Long> = trace(frames, sigma, seed).first

    /**
     * The counted times and the time the first counted rep's pull began: the last entry into the
     * first pull before that count, where `AnalyzeVideoUseCase` starts the rep's frames.
     */
    private fun trace(frames: List<F>, sigma: Float = 0f, seed: Long = 1): Pair<List<Long>, Long?> {
        var pullStart: Long? = null
        var firstPullStart: Long? = null
        val rnd = Random(seed)
        fun j(v: Float) = v + (rnd.nextGaussian() * sigma).toFloat()
        var state = ExercisePhaseState.initial()
        val counted = mutableListOf<Long>()
        for (f in frames) {
            val s = j(f.s)
            current = BodyPartPositions(
                headY = (s - 0.25f) * 100, shouldersY = s * 100, hipsY = j(f.h) * 100, kneesY = 150f,
                wristsY = f.w?.let { j(it) * 100 }, anklesY = 195f, elbowsY = f.e?.let { j(it) * 100 }
            )
            val r = strategy.detectPhase(pose(f.t, f.bent), calibration, state)
            if (r.newState.currentPhase == MovementPhase.ECCENTRIC && state.currentPhase != MovementPhase.ECCENTRIC) {
                pullStart = f.t
            }
            if (r.repCompleted) {
                if (counted.isEmpty()) firstPullStart = pullStart
                counted += f.t
            }
            state = r.newState
        }
        return counted to firstPullStart
    }

    /**
     * In every seed the counted rep's pull began once the lifter was back at the bar ([atBar] ms), not
     * during the walk before: with noise it may start in the setup pause, a little before the real pull.
     */
    private fun assertPullStartsAtTheBar(frames: List<F>, atBar: Long) {
        val early = (1..SEEDS).map { it to trace(frames, SIGMA, it.toLong()).second }
            .filter { (_, start) -> start == null || start < atBar }
        assertTrue("seeds whose rep began before the lifter was at the bar (seed to start ms): $early", early.isEmpty())
    }

    /** Phase at every frame time, smooth input. */
    private fun phases(frames: List<F>): Map<Long, MovementPhase> {
        var state = ExercisePhaseState.initial()
        return frames.associate { f ->
            current = BodyPartPositions(
                headY = (f.s - 0.25f) * 100, shouldersY = f.s * 100, hipsY = f.h * 100, kneesY = 150f,
                wristsY = f.w?.times(100), anklesY = 195f, elbowsY = f.e?.times(100)
            )
            state = strategy.detectPhase(pose(f.t, f.bent), calibration, state).newState
            f.t to state.currentPhase
        }
    }

    /** Counts per seed 1..[SEEDS] at [SIGMA], with the seeds that broke [ok]. */
    private fun assertEverySeed(frames: List<F>, seeds: IntRange = 1..SEEDS, ok: (List<Long>) -> Boolean) {
        val bad = seeds.map { it to run(frames, SIGMA, it.toLong()) }.filterNot { ok(it.second) }
        assertTrue("seeds that failed (seed to counted times): $bad", bad.isEmpty())
    }

    private fun List<F>.wristsAt(range: LongRange, w: Float?) = map { if (it.t in range) it.copy(w = w) else it }

    private val power = Lift(stand).intro().power().lower().frames()
    private val squat = Lift(stand).intro().squat(holeMs = 2000, standMs = 1600).lower().frames()
    private val three = Lift(stand).intro().power(800).lower().power(800).lower().power(800).lower().frames()

    @Test fun `with jitter a power clean counts once, after the bar's peak`() {
        assertEquals(listOf(3564L), run(power))
        assertEverySeed(power) { it.size == 1 && it.single() >= PEAK_MS }
    }

    @Test fun `with jitter a squat clean counts once, after the bar's peak`() {
        assertEquals(1, run(squat).size)
        assertEverySeed(squat) { it.size == 1 && it.single() >= PEAK_MS }
    }

    @Test fun `with jitter a drop, a walk back and a clean count once, for the clean`() {
        val frames = Lift(stand).intro().pull().go(100, powerCatch).go(250, crouch).hold(300).go(400, stand)
            .hold(3000).go(800, setup).hold(700).squat().lower().frames()
        // The second clean's bar peak is at 9450 ms.
        assertEquals(1, run(frames).size)
        assertEverySeed(frames) { it.size == 1 && it.single() >= 9450 }
    }

    @Test fun `with jitter three touch-and-go power cleans count three`() {
        val frames = Lift(stand).intro().power(300).go(300, hipsBar).go(400, setup).power(300).go(300, hipsBar)
            .go(400, setup).power(300).lower().frames()
        assertEquals(3, run(frames).size)
        assertEverySeed(frames) { it.size == 3 }
    }

    @Test fun `three hang cleans after deadlifting the bar from the floor count three`() {
        val frames = Lift(stand).intro().go(1000, hipsBar).hold(500).hangRep().hangRep().hangRep().lower().frames()
        assertEquals(3, run(frames).size)
        assertEverySeed(frames) { it.size == 3 }
    }

    @Test fun `one wrist frame below the bar at setup does not lose the next cleans`() {
        assertEquals(3, run(three).size)
        assertEquals("17 cm below", 3, run(three.wristsAt(1980L..2010L, 1.95f)).size)
        assertEquals("12 cm below", 3, run(three.wristsAt(1980L..2010L, 1.90f)).size)
        assertEquals("17 cm below between reps", 3, run(three.wristsAt(5990L..6030L, 1.95f)).size)
    }

    @Test fun `a wrist glitch at the hip while holding the rack does not count twice`() {
        val glitch = three.wristsAt(4290L..4300L, 1.15f)
        assertEquals(3, run(glitch).size)
        assertEverySeed(glitch) { it.size == 3 }
        val squatGlitch = squat.wristsAt(7000L..7070L, 1.15f)
        assertEquals(1, run(squatGlitch).size)
        assertEverySeed(squatGlitch) { it.size == 1 }
    }

    @Test fun `two wrist frames at the hip while holding the rack do not count twice`() {
        // Both wrists read at the hip on the two frames 7029 and 7062 ms, while the lifter stands with
        // the bar racked: noise on the second frame must not arm a pull that re-catches the racked bar.
        val glitch = squat.wristsAt(7000L..7070L, 1.15f)
        assertEverySeed(glitch, seeds = 1..GLITCH_SEEDS) { it.size == 1 }
    }

    @Test fun `with the elbows untracked one wrist at knee level for 400 ms in the hole is no drop`() {
        val holeT = 4100L
        val frames = squat.map { if (it.t in holeT..holeT + 400) it.copy(w = 1.65f, e = null) else it }
        assertEquals(1, run(frames).size)
    }

    @Test fun `standing up from the setup without lifting returns to waiting before the real pull`() {
        val frames = Lift(stand).hold(1000).go(800, setup).hold(700).go(600, stand).hold(1000).go(800, setup)
            .hold(700).power().lower().frames()
        assertEquals(1, run(frames).size)
        // Back at the bar (4900..5600 ms) the lift waits again: the rep starts at the real pull (5600).
        assertEquals(MovementPhase.IDLE, phases(frames).getValue(5577L))
        assertEverySeed(frames) { it.size == 1 }
        assertPullStartsAtTheBar(frames, atBar = 4900)
    }

    @Test fun `after a drop and a slow stand the lift waits again at the bar before the next clean`() {
        val frames = Lift(stand).intro().pull().go(100, powerCatch).go(250, crouch).hold(300).go(1500, stand)
            .hold(3000).go(800, setup).hold(700).squat().lower().frames()
        assertEquals(1, run(frames).size)
        // Bar on the floor again at 9150..9850 ms, the next pull starts at 9850.
        assertEquals(MovementPhase.IDLE, phases(frames).getValue(9834L))
        assertPullStartsAtTheBar(frames, atBar = 9150)
    }

    private companion object {
        const val SIGMA = 0.015f
        const val SEEDS = 40
        const val GLITCH_SEEDS = 300
        /** The bar's peak in a lift built with intro() then pull(). */
        const val PEAK_MS = 3200L
    }
}
