package com.liftr.domain.usecase

import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.exercise.ExerciseStrategy
import com.liftr.domain.exercise.ExerciseStrategyFactory
import com.liftr.domain.exercise.FormValidationResult
import com.liftr.domain.exercise.PhaseTransitionResult
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.TempoPrescription
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.value.Kilograms
import com.liftr.domain.vision.BodyPositionCalculator
import com.liftr.domain.vision.IPositionCalculator
import com.liftr.domain.vision.PlateObservation
import com.liftr.domain.vision.VideoPoseSource
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What each rep of an analyzed video is scored on: its own frames, in meters, against its own setup. */
class AnalyzeVideoRepScoringTest {

    /** What the form check was given for each rep, in rep order. */
    private val checkedReps = mutableListOf<AnalyzeRepUseCase.Params>()
    private val analyzeRep = mockk<AnalyzeRepUseCase> {
        coEvery { this@mockk.invoke(any()) } coAnswers {
            checkedReps += firstArg<AnalyzeRepUseCase.Params>()
            AnalyzeRepUseCase.Result(FormValidationResult(isValid = true, issues = emptyList()), null)
        }
    }

    /**
     * A 1.75 m side-on lifter whose head to ankles fill 0.6 of a 1280x720 frame, shrunk about
     * its centre by [zoom] as a camera further away sees it. Shoulders and wrists are [drop] m
     * below standing and 10 cm forward per 0.6 m of drop.
     */
    private fun pose(drop: Float, timeMs: Long, zoom: Float = 1f): PoseResult {
        val d = drop * PX_PER_M / HEIGHT
        val x = 0.5f + (0.10f * drop / 0.6f * PX_PER_M / WIDTH) * zoom
        val landmarks = MutableList(33) { PoseKeypoint(0.5f, 0.5f, 0f, 0f) }
        fun set(y: Float, vararg ids: Int) = ids.forEach {
            landmarks[it] = PoseKeypoint(x, 0.5f + (y - 0.5f) * zoom, 0f, 1f)
        }
        set(
            0.20f + d,
            PoseResult.NOSE, PoseResult.LEFT_EYE, PoseResult.RIGHT_EYE, PoseResult.LEFT_EAR, PoseResult.RIGHT_EAR
        )
        set(
            0.26f + d,
            PoseResult.LEFT_SHOULDER, PoseResult.RIGHT_SHOULDER, PoseResult.LEFT_WRIST, PoseResult.RIGHT_WRIST
        )
        set(0.45f + 0.8f * d, PoseResult.LEFT_HIP, PoseResult.RIGHT_HIP)
        set(0.62f + 0.1f * d, PoseResult.LEFT_KNEE, PoseResult.RIGHT_KNEE)
        set(0.80f, PoseResult.LEFT_ANKLE, PoseResult.RIGHT_ANKLE)
        return PoseResult(landmarks, timeMs, WIDTH, HEIGHT, false)
    }

    private fun poses(drops: List<Float>, zoom: Float = 1f) = drops.mapIndexed { i, drop -> pose(drop, i * 33L, zoom) }

    private fun analyze(
        poses: List<PoseResult>,
        exerciseType: ExerciseType,
        tempo: TempoPrescription? = null,
        strategy: ExerciseStrategy = mockk(relaxed = true),
        unscaled: IPositionCalculator? = null
    ): SetSummary = runBlocking {
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { getFloatSetting(any(), any()) } returns flowOf(0.45f)
        }
        val factory = mockk<ExerciseStrategyFactory> { every { getStrategy(any()) } returns strategy }
        val useCase = AnalyzeVideoUseCase(
            unscaled ?: BodyPositionCalculator(mockk(relaxed = true)),
            factory, analyzeRep, settings, mockk(relaxed = true)
        )
        val source = object : VideoPoseSource {
            override val totalFrames = poses.size
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> =
                flow { poses.forEach { emit(VideoPoseSource.Frame(it.timestamp, it, plateAt(it, exerciseType))) } }
            override fun close() = Unit
        }
        useCase.invoke(
            AnalyzeVideoUseCase.Params(
                videoFile = File("set.mp4"),
                exerciseType = exerciseType,
                weight = Kilograms(100f),
                targetReps = 3,
                calibrationData = CalibrationData(if (unscaled == null) 1000f else 0f, 1.75f, 0.45f),
                tempoPrescription = tempo
            ),
            source,
            onProgress = {}
        ).getOrThrow()
    }

    /** A deadlift's plate, 0.225 m in radius, at the wrists. */
    private fun plateAt(pose: PoseResult, exerciseType: ExerciseType): PlateObservation? {
        if (exerciseType != ExerciseType.DEADLIFT) return null
        val radius = 0.225f * PX_PER_M / WIDTH
        return PlateObservation(0.5f, pose.landmarks[PoseResult.LEFT_WRIST].y, radius, 1f)
    }

    private fun ramp(from: Float, to: Float, frames: Int) = List(frames) { from + (to - from) * (it + 1) / frames }
    private fun hold(at: Float, frames: Int = 30) = List(frames) { at }

    /** Three pulls of 0.5 m in 1 s from the floor, held for 1 s and lowered in 1 s. */
    private val threeDeadlifts = hold(0.5f) +
        (0 until 3).flatMap { ramp(0.5f, 0f, 30) + hold(0f) + ramp(0f, 0.5f, 30) } + hold(0.5f)

    @Test
    fun `touch-and-go reps keep their own bar path and frames`() {
        // Each rep turns around 2.5 cm below the height the set started from, without a stop.
        val short = 0.025f
        val drops = hold(0f) + ramp(0f, 0.3f, 30) +
            (0 until 2).flatMap { ramp(0.3f, short, 24) + ramp(short, 0.3f, 30) } +
            ramp(0.3f, short, 24) + hold(short)

        val summary = analyze(poses(drops), ExerciseType.BENCH_PRESS)

        assertEquals(3, summary.completedReps.value)
        val points = summary.repBarPaths.map { it.points.size }
        val frames = checkedReps.map { it.bufferedFrames.size }
        assertTrue("points $points", points.all { it > 40 })
        assertTrue("frames $frames", frames.size == 3 && frames.all { it > 40 })
    }

    @Test
    fun `the same movement scores the same bar path at any distance from the camera`() {
        val squats = (0 until 2).flatMap { hold(0f) + ramp(0f, 0.6f, 36) + ramp(0.6f, 0f, 30) } + hold(0f)

        val near = analyze(poses(squats), ExerciseType.BACK_SQUAT).repScores.map { it.barPathScore }
        val far = analyze(poses(squats, zoom = 0.5f), ExerciseType.BACK_SQUAT).repScores.map { it.barPathScore }

        assertEquals(2, near.size)
        assertEquals(near, far)
        // 10 cm of travel spreads a few cm around its mean: clearly less than a straight bar's 20.
        assertTrue("$near", near.all { it in 8..15 })
    }

    @Test
    fun `a path without any scale is scored as insufficient data`() {
        val squats = hold(0f) + ramp(0f, 0.6f, 36) + ramp(0.6f, 0f, 30) + hold(0f)
        val unscaled = mockk<IPositionCalculator>(relaxed = true) {
            every { pixelsToMeters(any(), any(), any()) } answers { firstArg<Float>() * HEIGHT / PX_PER_M }
            every { lockedScale() } returns null
        }
        every { unscaled.newSession() } returns unscaled

        val summary = analyze(poses(squats), ExerciseType.BACK_SQUAT, unscaled = unscaled)

        assertEquals(listOf(15), summary.repScores.map { it.barPathScore })
    }

    @Test
    fun `a deadlift pulled at the prescribed tempo gets its tempo points from the first rep`() {
        // The pulls last 1 s; nothing before the first one could have been lowered or paused.
        val summary = analyze(poses(threeDeadlifts), ExerciseType.DEADLIFT, tempo = TempoPrescription(3f, 1f, 1f, 0f))

        val tempo = summary.repScores.map { it.tempoScore }
        assertEquals(3, tempo.size)
        assertTrue("$tempo", tempo.all { it >= 17 })
    }

    @Test
    fun `a deadlift's form is checked against the setup the strategy saw for that rep`() {
        // The strategy completes a rep during each hold at lockout, with that rep's setup angle.
        val lockouts = mapOf(75 to 41f, 165 to 42f, 255 to 43f)
        var frame = 0
        val strategy = mockk<ExerciseStrategy>(relaxed = true) {
            every { detectPhase(any(), any(), any()) } answers {
                val angle = lockouts[frame++]
                PhaseTransitionResult(ExercisePhaseState(startingTorsoAngle = angle), repCompleted = angle != null)
            }
        }

        analyze(poses(threeDeadlifts), ExerciseType.DEADLIFT, strategy = strategy)

        assertEquals(listOf<Float?>(41f, 42f, 43f), checkedReps.map { it.phaseState?.startingTorsoAngle })
    }

    private companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720

        /** Of the lifter at zoom 1: 89.5% of 1.75 m, head to ankles, over 0.6 of the frame. */
        const val PX_PER_M = 0.6f * HEIGHT / (0.895f * 1.75f)
    }
}
