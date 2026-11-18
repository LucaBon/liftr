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
import com.liftr.domain.vision.PlateObservation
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
 * `PoseDetector`: at tick k the pose is the detection of the frame at tick k-1 (within half a source
 * frame), re-stamped with tick k's time. The live loop is repeated at sampling offsets 0/50/100/150 ms.
 * Prints both counts, the time of each completed rep and which reference rep (video path) it falls
 * into; asserts only that the dump loaded.
 *
 * How to read it: a tick without a pose is a tick whose own detection found no body; production then
 * gets `NoPoseDetected`. Production samples every 200-233 ms (wall-clock throttle rounded up to a
 * camera frame, `CameraManager`), so an exact 200 ms is a slightly optimistic best case. The dump is
 * the HEAVY model at video resolution, not FULL at 240x320, and the live poses are unfiltered and
 * uncorrected (`PoseDetector` applies lens correction and a OneEuro filter, both in `:app`). The live
 * thresholds are in metres from the lifter height while the plate path is scaled by the plate
 * diameter, so a wrong LIFTR_REPLAY_HEIGHT_M shifts only the live count.
 *
 * The video path needs the plate track for squats, as the app tracks the plate: set LIFTR_REPLAY_PLATE
 * (same `{t, c}` format as [VideoReplayTest]). Without it the video path runs on landmarks only and its
 * count must not be read as the app's answer.
 *
 * Skipped unless LIFTR_LIVE_REPLAY is set (comma-separated dump files). Also reads LIFTR_REPLAY_TYPE
 * (FRONT_SQUAT or BACK_SQUAT, default FRONT_SQUAT), LIFTR_REPLAY_HEIGHT_M (default 1.75) and
 * LIFTR_REPLAY_PLATE.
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

    private class Live(val reps: List<Long>, val ticks: Int, val noPose: Int)

    private class Video(val count: Int, val source: Any?, val reps: List<LongRange>)

    private val quiet = object : Logger {
        override fun d(tag: String, message: String) = Unit
        override fun i(tag: String, message: String) = Unit
        override fun w(tag: String, message: String) = Unit
        override fun e(tag: String, message: String, throwable: Throwable?) = Unit
    }

    private val activePhases = setOf("DESCENT", "BOTTOM", "DRIVE")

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
        val plates = System.getenv("LIFTR_REPLAY_PLATE")?.takeIf { it.isNotBlank() }
            ?.let { parsePlates(File(it).readText()) }
        val calibration = CalibrationData(500f, height, 0.45f, AnthropometricData.getDefaultRatios(height, 75f))
        val fps = "%.1f".format(dump.captureFps)
        println("=== ${file.name} ($type, ${dump.frames} frames @ $fps fps, ${dump.poses.size} poses) ===")
        println("lifter height $height m; live poses are unfiltered and uncorrected (no OneEuro, it lives in :app); " +
            "production samples every 200-233 ms so 200 ms is a slightly optimistic best case; " +
            "dump is the HEAVY model at video resolution, not FULL at 240x320")

        val video = videoPath(dump, type, calibration, plates)
        val label = if (plates == null && type.tracksBarPlate()) {
            "VIDEO PATH (landmarks only, the app would track the plate)"
        } else {
            "VIDEO PATH"
        }
        val spans = video.reps.map { "%.2f-%.2f".format(it.first / 1000.0, it.last / 1000.0) }
        println("$label: reps=${video.count} barTrackSource=${video.source} reps at s=$spans")
        for (offsetMs in listOf(0L, 50L, 100L, 150L)) {
            val live = livePath(dump, type, calibration, offsetMs)
            println("LIVE PATH (200 ms, offset $offsetMs ms): reps=${live.reps.size} " +
                "ticks without a pose=${live.noPose}/${live.ticks}")
            for (t in live.reps) {
                val ref = video.reps.indexOfFirst { t in it }
                val refName = if (ref >= 0) "${ref + 1}" else "none"
                println("  live rep at %.2f s -> reference rep %s".format(t / 1000.0, refName))
            }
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
     * Returns the tick times of completed reps and the ticks without a pose.
     */
    private fun livePath(dump: Dump, type: ExerciseType, calibration: CalibrationData, offsetMs: Long): Live {
        val (strategy, calculator) = newStrategy(type)
        calculator.resetScale()
        val byTime = dump.poses.values.sortedBy { it.first }
        fun nearest(tUs: Long) = byTime.minByOrNull { kotlin.math.abs(it.first - tUs) }!!
        val endUs = byTime.last().first
        val halfFrameUs = (500_000 / dump.captureFps).toLong()
        val repTimes = mutableListOf<Long>()
        var ticks = 0
        var noPose = 0
        var state = ExercisePhaseState.initial()
        var tickMs = offsetMs + 200
        while (tickMs * 1000 <= endUs) {
            ticks++
            val (poseUs, landmarks) = nearest((tickMs - 200) * 1000)
            // No detection at tick k-1's own frame: the detector cache is empty, production gets NoPoseDetected.
            if (kotlin.math.abs(poseUs - (tickMs - 200) * 1000) > halfFrameUs) {
                noPose++
            } else {
                val pose = PoseResult(
                    landmarks, tickMs, dump.width, dump.height, dump.height > dump.width, tickMs * 1000
                )
                val result = strategy.detectPhase(pose, calibration, state)
                if (result.repCompleted) repTimes += tickMs
                state = result.newState
            }
            tickMs += 200
        }
        return Live(repTimes, ticks, noPose)
    }

    /** The video path, as [VideoReplayTest] drives it; a rep spans its first active phase to the count going up. */
    private fun videoPath(dump: Dump, type: ExerciseType, calibration: CalibrationData, plates: PlateTrack?): Video {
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
                    val analyzed = include(tUs)
                    val pose = if (analyzed && entry != null) {
                        PoseResult(entry.second, tUs / 1_000, dump.width, dump.height, dump.height > dump.width, tUs)
                    } else {
                        null
                    }
                    val plate = if (analyzed) plates?.nearest(tUs / 1_000) else null
                    emit(VideoPoseSource.Frame(tUs / 1_000, pose, plate))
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
        val reps = mutableListOf<LongRange>()
        var from = 0
        annotations.zipWithNext().forEachIndexed { idx, (a, b) ->
            if (b.repCount > a.repCount) {
                val start = annotations.subList(from, idx + 1).firstOrNull { it.phaseLabel in activePhases }
                reps += (start?.timestampMs ?: a.timestampMs)..b.timestampMs
                from = idx + 1
            }
        }
        return Video(summary.completedReps.value, summary.barTrackSource, reps)
    }

    /** Plate observations by frame time (ms), as in [VideoReplayTest]; matched within 8 ms. */
    private class PlateTrack(val byMs: java.util.TreeMap<Long, PlateObservation>) {
        fun nearest(ms: Long): PlateObservation? =
            listOfNotNull(byMs.floorEntry(ms), byMs.ceilingEntry(ms))
                .filter { kotlin.math.abs(it.key - ms) <= 8 }
                .minByOrNull { kotlin.math.abs(it.key - ms) }?.value
    }

    private fun parsePlates(json: String): PlateTrack {
        val byMs = java.util.TreeMap<Long, PlateObservation>()
        val entry = Regex("\\{\"t\"\\s*:\\s*([0-9.eE+-]+)\\s*,\\s*\"c\"\\s*:\\s*\\[([^\\]]*)\\]")
        for (m in entry.findAll(json)) {
            val (cx, cy, r) = m.groupValues[2].split(',').map { it.trim().toFloat() }
            byMs[Math.round(m.groupValues[1].toDouble() * 1000)] = PlateObservation(cx, cy, r, 1f)
        }
        return PlateTrack(byMs)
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
