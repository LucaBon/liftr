package com.liftr.domain.replay

import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.exercise.ExerciseStrategy
import com.liftr.domain.exercise.ExerciseStrategyFactory
import com.liftr.domain.exercise.strategy.BackSquatStrategy
import com.liftr.domain.exercise.strategy.FrontSquatStrategy
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.FrameAnnotation
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.SquatDepthType
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.usecase.AnalyzeRepUseCase
import com.liftr.domain.usecase.AnalyzeVideoUseCase
import com.liftr.domain.value.Kilograms
import com.liftr.domain.vision.BodyPositionCalculator
import com.liftr.domain.vision.VideoPoseSource
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * How well does the live counter count at about 5 fps? Takes a [VideoReplayTest]-format pose dump
 * and runs it twice: through [AnalyzeVideoUseCase] (the video path) and through the live path's
 * strategy call, `detectPhase(...).repCompleted`, fed one pose per 200 ms. The live feed mimics
 * `PoseDetector`: at tick k the pose is the detection nearest to tick k-1, re-stamped with tick k's
 * time. The live loop is repeated at sampling offsets 0/50/100/150 ms. Prints both counts and the
 * time of each completed rep; asserts only that the dump loaded.
 *
 * Skipped unless LIFTR_LIVE_REPLAY is set (comma-separated dump files). Uses LIFTR_REPLAY_TYPE
 * (FRONT_SQUAT or BACK_SQUAT, default FRONT_SQUAT) and LIFTR_REPLAY_HEIGHT_M (default 1.75).
 * `LIFTR_LIVE_REPLAY=/path/poses.json ./gradlew :domain:test --tests '*LiveCounterReplayTest' -i`
 */
class LiveCounterReplayTest {

    private class Dump(
        val captureFps: Double,
        val frames: Int,
        val width: Int,
        val height: Int,
        val poses: Map<Int, Pair<Long, List<PoseKeypoint>>>
    )

    private val quiet = object : Logger {
        override fun d(tag: String, message: String) = Unit
        override fun i(tag: String, message: String) = Unit
        override fun w(tag: String, message: String) = Unit
        override fun e(tag: String, message: String, throwable: Throwable?) = Unit
    }

    @Test
    fun replay() {
        val files = System.getenv("LIFTR_LIVE_REPLAY")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        assumeTrue("LIFTR_LIVE_REPLAY not set", !files.isNullOrEmpty())
        files!!.forEach { replayFile(File(it)) }
    }

    private fun replayFile(file: File) {
        val dump = parse(file.readText())
        assertTrue("dump has no poses: ${file.name}", dump.poses.isNotEmpty())
        val type = ExerciseType.valueOf(System.getenv("LIFTR_REPLAY_TYPE") ?: "FRONT_SQUAT")
        val height = System.getenv("LIFTR_REPLAY_HEIGHT_M")?.toFloat() ?: 1.75f
        val calibration = CalibrationData(500f, height, 0.45f, AnthropometricData.getDefaultRatios(height, 75f))
        val fps = "%.1f".format(dump.captureFps)
        println("=== ${file.name} ($type, ${dump.frames} frames @ $fps fps, ${dump.poses.size} poses) ===")

        val (videoCount, videoTimes) = videoPath(dump, type, calibration)
        println("VIDEO PATH: reps=$videoCount at s=${videoTimes.map { "%.2f".format(it / 1000.0) }}")
        for (offsetMs in listOf(0L, 50L, 100L, 150L)) {
            val times = livePath(dump, type, calibration, offsetMs)
            val at = times.map { "%.2f".format(it / 1000.0) }
            println("LIVE PATH (200 ms, offset $offsetMs ms): reps=${times.size} at s=$at")
        }
    }

    private fun newStrategy(type: ExerciseType): Pair<ExerciseStrategy, BodyPositionCalculator> {
        val calculator = BodyPositionCalculator(quiet)
        val strategy = when (type) {
            ExerciseType.FRONT_SQUAT -> FrontSquatStrategy(calculator, quiet)
            ExerciseType.BACK_SQUAT -> BackSquatStrategy(calculator, quiet)
            else -> error("Live replay supports FRONT_SQUAT and BACK_SQUAT, not $type")
        }
        return strategy to calculator
    }

    /**
     * The live feed: a tick every 200 ms, pose of tick k-1 re-stamped with tick k's time.
     * Returns the tick times of completed reps.
     */
    private fun livePath(dump: Dump, type: ExerciseType, calibration: CalibrationData, offsetMs: Long): List<Long> {
        val (strategy, calculator) = newStrategy(type)
        calculator.resetScale()
        val byTime = dump.poses.values.sortedBy { it.first }
        fun nearest(tUs: Long) = byTime.minByOrNull { kotlin.math.abs(it.first - tUs) }!!
        val endUs = byTime.last().first
        val repTimes = mutableListOf<Long>()
        var state = ExercisePhaseState.initial()
        var tickMs = offsetMs + 200
        while (tickMs * 1000 <= endUs) {
            val (poseUs, landmarks) = nearest((tickMs - 200) * 1000)
            // No detection near tick k-1 (the detector found nothing there): the live path gets no pose.
            if (kotlin.math.abs(poseUs - (tickMs - 200) * 1000) <= 100_000) {
                val pose = PoseResult(
                    landmarks, tickMs, dump.width, dump.height, dump.height > dump.width, tickMs * 1000
                )
                val result = strategy.detectPhase(pose, calibration, state)
                if (result.repCompleted) repTimes += tickMs
                state = result.newState
            }
            tickMs += 200
        }
        return repTimes
    }

    /** The video path, as [VideoReplayTest] drives it; returns the rep count and the time each count was first seen. */
    private fun videoPath(dump: Dump, type: ExerciseType, calibration: CalibrationData): Pair<Int, List<Long>> {
        val (strategy, calculator) = newStrategy(type)
        val factory = mockk<ExerciseStrategyFactory> { every { getStrategy(any()) } returns strategy }
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { getStringSetting(any(), any()) } returns flowOf(SquatDepthType.DEFAULT.name)
            every { getFloatSetting(any(), any()) } answers { flowOf(secondArg()) }
        }
        val useCase = AnalyzeVideoUseCase(calculator, factory, AnalyzeRepUseCase(factory, quiet), settings, quiet)
        val annotations = mutableListOf<FrameAnnotation>()
        val source = object : VideoPoseSource {
            override val totalFrames = dump.frames
            override val timeScale = 1f
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> = flow {
                for (i in 0 until dump.frames) {
                    val entry = dump.poses[i]
                    val tUs = entry?.first ?: Math.round(i * 1_000_000.0 / dump.captureFps)
                    val pose = if (include(tUs) && entry != null) {
                        PoseResult(entry.second, tUs / 1_000, dump.width, dump.height, dump.height > dump.width, tUs)
                    } else null
                    emit(VideoPoseSource.Frame(tUs / 1_000, pose, null))
                }
            }
            override fun close() = Unit
        }
        val summary = runBlocking {
            useCase.invoke(
                AnalyzeVideoUseCase.Params(File("dump"), type, Kilograms(0f), 1, calibration),
                source, onProgress = {}, onFrameAnnotation = { annotations += it }
            ).getOrThrow()
        }
        val times = annotations.zipWithNext().filter { (a, b) -> b.repCount > a.repCount }.map { it.second.timestampMs }
        return summary.completedReps.value to times
    }

    private fun parse(json: String): Dump {
        val root = Json.parseToJsonElement(json).jsonObject
        val poses = HashMap<Int, Pair<Long, List<PoseKeypoint>>>()
        for (p in root["poses"]!!.jsonArray) {
            val o = p.jsonObject
            val landmarks = o["lm"]!!.jsonArray.map { l ->
                val a = l.jsonArray
                PoseKeypoint(
                    a[0].jsonPrimitive.float, a[1].jsonPrimitive.float,
                    a[2].jsonPrimitive.float, a[3].jsonPrimitive.float
                )
            }
            poses[o["i"]!!.jsonPrimitive.int] = o["tUs"]!!.jsonPrimitive.long to landmarks
        }
        return Dump(
            root["captureFps"]!!.jsonPrimitive.double, root["frames"]!!.jsonPrimitive.int,
            root["width"]!!.jsonPrimitive.int, root["height"]!!.jsonPrimitive.int, poses
        )
    }
}
