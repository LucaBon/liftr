package com.liftr.domain.exercise.strategy

import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.BodyPartPositions
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.exercise.ExerciseStrategyFactory
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.usecase.AnalyzeVideoUseCase
import com.liftr.domain.value.Kilograms
import com.liftr.domain.vision.BodyPositionCalculator
import com.liftr.domain.vision.IPositionCalculator
import com.liftr.domain.vision.VideoPoseSource
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import io.mockk.every
import io.mockk.mockk
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CleanStrategy on sequences at real scale: metres from a camera 2.0 m above the floor (y grows
 * downward: bar on the floor 1.78, standing hips 1.05, standing shoulders 0.55, a rack 5-15 cm
 * below the shoulder landmark), 33 ms frames.
 */
class CleanStrategyRealScaleTest {
    private val positions: IPositionCalculator = mockk()
    private val strategy = CleanStrategy(positions, mockk<Logger>(relaxed = true))
    private val calibration = CalibrationData(
        500f, 1.75f, 0.45f, AnthropometricData.getDefaultRatios(1.75f, 75f), 0L
    )

    /** One frame: wrists, shoulders, hips (and optionally elbows) in metres; [bent] is the near-side hip/knee angle. */
    private data class F(val t: Long, val w: Float, val s: Float, val h: Float, val bent: Boolean, val e: Float? = null)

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

    /** Times (ms) at which a rep was counted. */
    private fun run(frames: List<F>): List<Long> {
        var state = ExercisePhaseState.initial()
        val counted = mutableListOf<Long>()
        every { positions.pixelsToMeters(any(), any(), any()) } answers { firstArg<Float>() / 100f }
        for (f in frames) {
            every { positions.getBodyPartPositions(any()) } returns BodyPartPositions(
                headY = (f.s - 0.25f) * 100, shouldersY = f.s * 100, hipsY = f.h * 100, kneesY = 150f,
                wristsY = f.w * 100, anklesY = 195f, elbowsY = f.e?.times(100)
            )
            val r = strategy.detectPhase(pose(f.t, f.bent), calibration, state)
            if (r.repCompleted) counted += f.t
            state = r.newState
        }
        return counted
    }

    private fun ramp(t0: Long, t1: Long, a: Float, b: Float, dt: Long = 33): List<Pair<Long, Float>> {
        val out = mutableListOf<Pair<Long, Float>>()
        var t = t0
        while (t <= t1) {
            out += t to (a + (b - a) * (t - t0).toFloat() / (t1 - t0))
            t += dt
        }
        return out
    }

    /** Pull from the bar at [floor] ending with the catch (bar peak) at t0 + 633. */
    private fun pull(t0: Long, floor: Float = 1.78f): List<F> {
        val f = mutableListOf(F(t0, floor, 1.0f, 1.25f, true))
        ramp(t0 + 33, t0 + 400, floor, floor - 0.33f).forEach { (t, w) ->
            f += F(t, w, 0.95f, 1.25f - (t - t0) / 400f * 0.1f, true)
        }
        ramp(t0 + 433, t0 + 600, 1.40f, 0.70f).forEach { (t, w) -> f += F(t, w, 0.55f, 1.05f, false) }
        f += F(t0 + 633, 0.62f, 0.58f, 1.1f, false)
        return f
    }

    /**
     * Squat clean from [t0]: rides down to the hole (rack [rack] m below the shoulders), holds it
     * until [holdEnd], stands slowly until [standEnd] and stays up 600 ms.
     */
    private fun squatClean(
        t0: Long, holdEnd: Long, standEnd: Long, rack: Float = 0.08f, floor: Float = 1.78f
    ): List<F> {
        val a = pull(t0, floor).toMutableList()
        ramp(t0 + 666, t0 + 1000, 0.66f, 0.87f + rack).forEach { (t, w) ->
            a += F(t, w, w - rack, 1.45f, true)
        }
        ramp(t0 + 1033, holdEnd, 0.87f + rack, 0.87f + rack).forEach { (t, w) ->
            a += F(t, w, 0.87f, 1.45f, true)
        }
        ramp(holdEnd + 33, standEnd, 0.87f + rack, 0.55f + rack).forEach { (t, w) ->
            a += F(t, w, w - rack, 1.45f - (t - holdEnd) / (standEnd - holdEnd).toFloat() * 0.4f, true)
        }
        ramp(standEnd + 33, standEnd + 600, 0.55f + rack, 0.55f + rack).forEach { (t, w) ->
            a += F(t, w, 0.55f, 1.05f, false)
        }
        return a
    }

    /** The same frames with the wrist value at each time replaced by [wrist] (time ms, wrist m). */
    private fun List<F>.withWrists(wrist: (Long, Float) -> Float): List<F> = map { it.copy(w = wrist(it.t, it.w)) }

    /**
     * Drop after the catch at t0 + 633: the bar falls to the floor (it lands at [landing]), the hands
     * follow it down, and the lifter stands up fast, arms hanging.
     */
    private fun drop(t0: Long, landing: Float = 1.78f): List<F> {
        val d = pull(t0).toMutableList()
        ramp(t0 + 666, t0 + 900, 0.7f, landing).forEach { (t, w) -> d += F(t, w, 0.9f, 1.4f, true) }
        ramp(t0 + 933, t0 + 1200, landing - 0.18f, landing - 0.18f).forEach { (t, w) -> d += F(t, w, 0.9f, 1.4f, true) }
        ramp(t0 + 1233, t0 + 1600, landing - 0.18f, 1.15f).forEach { (t, w) ->
            val k = (t - t0 - 1233) / 367f * 0.35f
            d += F(t, w, 0.9f - k, 1.4f - k, false)
        }
        return d
    }

    /** Standing with the arms hanging (swing [swing] m at 1 Hz), then bending to the bar at [floor] and setting up. */
    private fun walkBack(t0: Long, t1: Long, swing: Float, floor: Float = 1.78f): List<F> {
        val f = mutableListOf<F>()
        ramp(t0, t1, 0f, 0f).forEach { (t, _) ->
            f += F(t, 1.15f + swing * sin((t - t0) / 1000f * 6.2832f), 0.55f, 1.05f, false)
        }
        ramp(t1 + 33, t1 + 800, 1.15f, floor).forEach { (t, w) ->
            val k = (t - t1) / 800f
            f += F(t, w, 0.55f + k * 0.45f, 1.05f + k * 0.2f, true)
        }
        ramp(t1 + 833, t1 + 2000, floor, floor, 100).forEach { (t, w) -> f += F(t, w, 1.0f, 1.25f, true) }
        return f
    }

    /** Lowering the racked bar from standing to the floor at [floor], over [t0]..[t1]. */
    private fun lowerToFloor(t0: Long, t1: Long, floor: Float = 1.78f): List<F> =
        ramp(t0, t1, 0.63f, floor).map { (t, w) ->
            val k = (w - 0.63f) / (floor - 0.63f)
            F(t, w, 0.55f + k * 0.45f, 1.05f + k * 0.2f, true)
        }

    private fun standing(t0: Long, t1: Long, e: Float? = null): List<F> =
        ramp(t0, t1, 1.15f, 1.15f, 100).map { (t, w) -> F(t, w, 0.55f, 1.05f, false, e) }

    @Test fun `one wrist frame at the hip in the hole does not lose a squat clean`() {
        val frames = squatClean(0, 2000, 3000).withWrists { t, w -> if (t == 1495L) 1.45f else w }
        assertEquals(1, run(frames).size)
    }

    @Test fun `one wrist at the hip for five frames while the other is racked still counts once`() {
        // The wrist value is the average of both sides: a stray wrist at the hip drags it half way
        // down, in the hole (hips 1.45) and on the first standing frames (hips 1.05).
        val frames = squatClean(0, 2000, 3000).withWrists { t, w ->
            when (t) {
                in 1099L..1231L -> (w + 1.45f) / 2
                in 3033L..3165L -> (w + 1.05f) / 2
                else -> w
            }
        }
        assertEquals(1, run(frames).size)
    }

    @Test fun `a low-elbow catch with the wrists 22 cm below the shoulders counts once`() {
        assertEquals(1, run(squatClean(0, 2000, 3000, rack = 0.22f)).size)
    }

    @Test fun `a drop, a quick stand, a walk back and a racked clean count one rep`() {
        val counted = run(drop(0) + walkBack(1633, 4000, swing = 0f) + squatClean(6033, 7000, 7600))
        assertEquals(counted.toString(), 1, counted.size)
        assertTrue("the rep is the last clean", counted.single() > 6033)
    }

    @Test fun `a drop followed by a walk back with an arm swing counts only the last clean`() {
        val counted = run(drop(0) + walkBack(1633, 4000, swing = 0.12f) + squatClean(6033, 7000, 7600))
        assertEquals(counted.toString(), 1, counted.size)
        assertTrue("the rep is the last clean", counted.single() > 6033)
    }

    @Test fun `a drop and standing up without the bar counts nothing however long it runs`() {
        assertEquals(0, run(drop(0) + standing(1633, 30000)).size)
    }

    @Test fun `a bar let go in front with the hands left hanging at the sides is no rep`() {
        // The hands never go below the hips, so this is no "bar dropped": only the rack check refuses it.
        val f = pull(0).toMutableList()
        ramp(666, 900, 0.66f, 1.15f).forEach { (t, w) -> f += F(t, w, 0.9f, 1.4f, true) }
        ramp(933, 1300, 1.15f, 1.15f).forEach { (t, w) ->
            val k = (t - 933) / 367f * 0.35f
            f += F(t, w, 0.9f - k, 1.4f - k, true)
        }
        assertEquals(0, run(f + standing(1333, 5000)).size)
    }

    @Test fun `a fast recovery standing 250 ms after the catch counts once`() {
        val c = pull(0).toMutableList()
        ramp(666, 883, 0.66f, 0.64f).forEach { (t, w) -> c += F(t, w, 0.57f, 1.15f, true) }
        ramp(900, 1033, 0.64f, 0.64f).forEach { (t, w) -> c += F(t, w, 0.56f, 1.05f, false) }
        ramp(1066, 1500, 0.64f, 1.2f).forEach { (t, w) -> c += F(t, w, 0.56f, 1.05f, false) }
        assertEquals(1, run(c).size)
    }

    @Test fun `three touch-and-go hang power cleans count three reps`() {
        val f = mutableListOf<F>()
        for (k in 0 until 3) {
            val t0 = k * 1300L
            f += F(t0, 1.2f, 0.6f, 1.08f, false)
            ramp(t0 + 33, t0 + 200, 1.18f, 1.10f).forEach { (t, w) -> f += F(t, w, 0.65f, 1.15f, true) }
            ramp(t0 + 233, t0 + 400, 1.0f, 0.6f).forEach { (t, w) -> f += F(t, w, 0.55f, 1.05f, false) }
            f += F(t0 + 433, 0.64f, 0.62f, 1.2f, true)
            ramp(t0 + 466, t0 + 600, 0.64f, 0.64f).forEach { (t, w) -> f += F(t, w, 0.58f, 1.15f, true) }
            ramp(t0 + 633, t0 + 900, 0.64f, 0.64f).forEach { (t, w) -> f += F(t, w, 0.55f, 1.05f, false) }
            ramp(t0 + 933, t0 + 1250, 0.64f, 1.2f).forEach { (t, w) -> f += F(t, w, 0.55f, 1.05f, false) }
        }
        assertEquals(3, run(f).size)
    }

    @Test fun `a wrist below the hips for one frame within the settle time is no drop`() {
        val frames = squatClean(0, 2000, 3000).withWrists { t, w -> if (t == 732L) 1.78f else w }
        assertEquals(1, run(frames).size)
    }

    @Test fun `after a drop the floor is where the bar now lies, so two later cleans count two reps`() {
        // The dropped bar rolls away from the camera and lies 16 cm higher in the image: lowering
        // the next clean to it must end that rep, or the clean after it is never seen.
        val floor = 1.62f
        val counted = run(
            drop(0, landing = floor) + walkBack(1633, 4000, swing = 0f, floor = floor) +
                squatClean(6033, 7000, 7600, floor = floor) + lowerToFloor(8233, 8800, floor) +
                ramp(8833, 10000, floor, floor, 100).map { (t, w) -> F(t, w, 1.0f, 1.25f, true) } +
                squatClean(10033, 11000, 11600, floor = floor)
        )
        assertEquals(counted.toString(), 2, counted.size)
    }

    @Test fun `the rack tolerance accepts 37 cm below the shoulders and refuses 39 cm`() {
        assertEquals(1, run(squatClean(0, 2000, 3000, rack = 0.37f)).size)
        assertEquals(0, run(squatClean(0, 2000, 3000, rack = 0.39f)).size)
    }

    @Test fun `a bar dropped with the elbows low ends the attempt`() {
        val frames = drop(0).map { it.copy(e = it.s + 0.3f) } + standing(1633, 5000, e = 0.85f)
        assertEquals(0, run(frames).size)
    }

    /** A full-body pose for [f]: metres from a camera 2 m above the floor, in a square frame. */
    private fun bodyPose(f: F): PoseResult {
        val lm = MutableList(33) { PoseKeypoint(0.5f, 0.5f, 0f, 1f) }
        fun set(yM: Float, x: Float, vararg ids: Int) = ids.forEach { lm[it] = PoseKeypoint(x, yM / 2f, 0f, 1f) }
        val kneeY = if (f.bent) f.h else f.h + 0.45f
        val kneeX = if (f.bent) 0.6f else 0.5f
        val ankleY = 1.95f
        set(
            f.s - 0.25f, 0.5f,
            PoseResult.NOSE, PoseResult.LEFT_EYE, PoseResult.RIGHT_EYE, PoseResult.LEFT_EAR, PoseResult.RIGHT_EAR
        )
        set(f.s, 0.5f, PoseResult.LEFT_SHOULDER, PoseResult.RIGHT_SHOULDER)
        set(f.e ?: (f.s + f.w) / 2, 0.5f, PoseResult.LEFT_ELBOW, PoseResult.RIGHT_ELBOW)
        set(f.w, 0.5f, PoseResult.LEFT_WRIST, PoseResult.RIGHT_WRIST)
        set(f.h, 0.5f, PoseResult.LEFT_HIP, PoseResult.RIGHT_HIP)
        set(kneeY, kneeX, PoseResult.LEFT_KNEE, PoseResult.RIGHT_KNEE)
        set(ankleY, kneeX, PoseResult.LEFT_ANKLE, PoseResult.RIGHT_ANKLE)
        return PoseResult(lm, f.t, 1000, 1000, false)
    }

    @Test fun `the video analysis counts two reps for good clean, a dropped clean and a good clean`() = runBlocking {
        val frames = squatClean(0, 1500, 2300) + lowerToFloor(3033, 3600) + drop(4000) +
            walkBack(5700, 8000, swing = 0.12f) + squatClean(10100, 11100, 11900)
        val poses = frames.map(::bodyPose)
        // Landmarks read by the real calculator, converted at a fixed 500 px/m (the frame is 2 m tall):
        // its own per-frame scale would shift with every bend of this synthetic figure.
        val real = BodyPositionCalculator(mockk(relaxed = true))
        val calculator = mockk<IPositionCalculator>(relaxed = true) {
            every { getBodyPartPositions(any()) } answers { real.getBodyPartPositions(firstArg()) }
            every { pixelsToMeters(any(), any(), any()) } answers {
                firstArg<Float>() * secondArg<PoseResult>().imageHeight / 500f
            }
            every { lockedScale() } returns 500f
        }
        every { calculator.newSession() } returns calculator
        val factory = mockk<ExerciseStrategyFactory> {
            every { getStrategy(any()) } returns CleanStrategy(calculator, mockk(relaxed = true))
        }
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { getFloatSetting(any(), any()) } returns flowOf(0.45f)
        }
        val useCase = AnalyzeVideoUseCase(calculator, factory, mockk(relaxed = true), settings, mockk(relaxed = true))
        val source = object : VideoPoseSource {
            override val totalFrames = poses.size
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> =
                flow { poses.forEach { emit(VideoPoseSource.Frame(it.timestamp, it)) } }
            override fun close() = Unit
        }
        val summary = useCase.invoke(
            AnalyzeVideoUseCase.Params(
                videoFile = File("set.mp4"),
                exerciseType = ExerciseType.CLEAN,
                weight = Kilograms(60f),
                targetReps = 3,
                calibrationData = CalibrationData(
                    1000f, 1.75f, 0.45f, AnthropometricData.getDefaultRatios(1.75f, 60f), 0L
                )
            ),
            source,
            onProgress = {}
        ).getOrThrow()
        assertEquals(2, summary.completedReps.value)
    }
}
