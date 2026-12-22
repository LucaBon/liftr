package com.liftr.domain.usecase

import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.exercise.ExerciseStrategy
import com.liftr.domain.exercise.ExerciseStrategyFactory
import com.liftr.domain.exercise.PhaseTransitionResult
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.BarPathData
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.FrameAnnotation
import com.liftr.domain.model.MovementPhase
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.value.Kilograms
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.SetSummary
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.vision.BodyPositionCalculator
import com.liftr.domain.vision.IPositionCalculator
import com.liftr.domain.vision.PlateObservation
import com.liftr.domain.vision.VideoPoseSource
import io.mockk.coEvery
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CancellationException

class AnalyzeVideoUseCaseTest {

    private val imageHeight = 1000
    private val pixelsPerMeter = 1000f

    /**
     * Shoulders (the tracked point) at normalized [y]; the head above and the
     * hips and legs below, so the squat's plausibility gate keeps the frame.
     */
    private fun poseAt(y: Float, timestampMs: Long): PoseResult {
        val landmarks = List(33) { i ->
            val dy = when {
                i <= PoseResult.RIGHT_EAR -> -0.05f
                i < PoseResult.LEFT_HIP -> 0f
                else -> 0.15f
            }
            PoseKeypoint(0.5f, y + dy, 0f, 1f)
        }
        return PoseResult(landmarks, timestampMs, imageWidth = 500, imageHeight = imageHeight)
    }

    /** Same contract as the real calculator: normalized y in, meters out. */
    private fun calculator(): IPositionCalculator {
        val calculator = mockk<IPositionCalculator> {
            justRun { resetScale() }
            justRun { lockScaleToStanding(any(), any()) }
            every { lockedScale() } returns pixelsPerMeter
            every { pixelsToMeters(any(), any(), any()) } answers {
                firstArg<Float>() * secondArg<PoseResult>().imageHeight / pixelsPerMeter
            }
        }
        every { calculator.newSession() } returns calculator
        return calculator
    }

    @Test
    fun `a tracked point moving 0_5 m in one second reads about 0_5 m per second`() = runBlocking {
        val calculator = calculator()
        val strategy = mockk<ExerciseStrategy> {
            every { detectPhase(any(), any(), any()) } returns
                PhaseTransitionResult(ExercisePhaseState.initial(), repCompleted = false)
        }
        val factory = mockk<ExerciseStrategyFactory> { every { getStrategy(any()) } returns strategy }
        val useCase = AnalyzeVideoUseCase(
            calculator, factory, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
        )

        // 21 frames over 1 s; the shoulders drop from y=0.2 to y=0.7 (0.5 m at 1000 px/m).
        val poses = (0..20).map { poseAt(0.2f + 0.5f * it / 20f, it * 50L) }
        val source = object : VideoPoseSource {
            override val totalFrames = poses.size
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> =
                flow { poses.forEach { emit(VideoPoseSource.Frame(it.timestamp, it)) } }
            override fun close() = Unit
        }

        val annotations = mutableListOf<FrameAnnotation>()
        val result = useCase.invoke(
            AnalyzeVideoUseCase.Params(
                videoFile = File("set.mp4"),
                exerciseType = ExerciseType.BACK_SQUAT,
                weight = Kilograms(100f),
                targetReps = 1,
                calibrationData = CalibrationData(pixelsPerMeter, 1.75f, 0.45f)
            ),
            source,
            onProgress = {},
            onFrameAnnotation = { annotations += it }
        )

        assertEquals(true, result.isSuccess)
        // Skip the filter's settling at both ends.
        val middle = annotations.subList(5, 16).map { it.velocity.value }
        assertEquals(0.5f, middle.average().toFloat(), 0.1f)
    }

    @Test
    fun `a CancellationException thrown from poses is rethrown, not turned into a failure`() = runBlocking {
        val useCase = AnalyzeVideoUseCase(
            calculator(), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
        )
        val source = object : VideoPoseSource {
            override val totalFrames = 1
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> =
                flow { throw CancellationException("analysis cancelled") }
            override fun close() = Unit
        }

        val outcome = runCatching {
            useCase.invoke(
                AnalyzeVideoUseCase.Params(
                    videoFile = File("set.mp4"),
                    exerciseType = ExerciseType.BACK_SQUAT,
                    weight = Kilograms(100f),
                    targetReps = 1,
                    calibrationData = CalibrationData(pixelsPerMeter, 1.75f, 0.45f)
                ),
                source,
                onProgress = {}
            )
        }

        val thrown = outcome.exceptionOrNull()
        assertTrue("expected a thrown CancellationException, got $outcome", thrown is CancellationException)
    }

    @Test
    fun `cancellation propagates`() = runBlocking {
        val logger = mockk<com.liftr.domain.logging.Logger>(relaxed = true)
        val useCase = AnalyzeVideoUseCase(
            calculator(), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), logger
        )
        val reached = CompletableDeferred<Unit>()
        val source = object : VideoPoseSource {
            override val totalFrames = 1
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> =
                flow { reached.complete(Unit); awaitCancellation() }
            override fun close() = Unit
        }

        var returned = false
        val job = launch {
            useCase.invoke(
                AnalyzeVideoUseCase.Params(
                    videoFile = File("set.mp4"),
                    exerciseType = ExerciseType.BACK_SQUAT,
                    weight = Kilograms(100f),
                    targetReps = 1,
                    calibrationData = CalibrationData(pixelsPerMeter, 1.75f, 0.45f)
                ),
                source,
                onProgress = {}
            )
            returned = true
        }
        reached.await() // cancel only once the analysis is inside poses()
        job.cancelAndJoin()

        // A swallowed cancellation would come back as Result.failure and set the flag.
        assertTrue(job.isCancelled && !returned)
        verify(exactly = 0) { logger.e(any(), any(), any()) }
    }

    @Test
    fun `a CancellationException from a rep's analysis ends the run`() = runBlocking {
        val ys = (0..61).map { if (it <= 40) 0.6f + 0.1f * it / 40f else 0.7f - 0.5f * (it - 40) / 20f }
        var frame = 0
        val strategy = mockk<ExerciseStrategy> {
            every { detectPhase(any(), any(), any()) } answers {
                val i = frame++
                val phase = if (i in 41..60) MovementPhase.ECCENTRIC else MovementPhase.TOP
                PhaseTransitionResult(ExercisePhaseState(currentPhase = phase), repCompleted = i == 61)
            }
        }
        val factory = mockk<ExerciseStrategyFactory> { every { getStrategy(any()) } returns strategy }
        val repAnalysis = mockk<AnalyzeRepUseCase>()
        coEvery { repAnalysis(any()) } throws CancellationException("stray")
        val useCase = AnalyzeVideoUseCase(
            calculator(), factory, repAnalysis, mockk(relaxed = true), mockk(relaxed = true)
        )
        val poses = ys.mapIndexed { i, y -> poseAt(y, i * 50L) }
        val source = object : VideoPoseSource {
            override val totalFrames = poses.size
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> =
                flow { poses.forEach { emit(VideoPoseSource.Frame(it.timestamp, it)) } }
            override fun close() = Unit
        }

        val outcome = runCatching {
            useCase.invoke(
                AnalyzeVideoUseCase.Params(
                    videoFile = File("set.mp4"),
                    exerciseType = ExerciseType.CLEAN,
                    weight = Kilograms(100f),
                    targetReps = 1,
                    calibrationData = CalibrationData(pixelsPerMeter, 1.75f, 0.45f)
                ),
                source,
                onProgress = {}
            )
        }

        val thrown = outcome.exceptionOrNull()
        assertTrue("expected the rep's CancellationException, got $outcome", thrown is CancellationException)
    }

    // A lift whose phases come from the strategy; squats take theirs from the bar track.
    @Test
    fun `rep mean velocity covers only the concentric part`() = runBlocking {
        val calculator = calculator()
        // Frame 0 idle, 1..40 slow drift (not counted), 41..60 fast ascent (a clean counts ECCENTRIC), 61 lockout.
        val ys = (0..61).map {
            when {
                it <= 40 -> 0.6f + 0.1f * it / 40f
                else -> 0.7f - 0.5f * (it - 40) / 20f
            }
        }
        var frame = 0
        val strategy = mockk<ExerciseStrategy> {
            every { detectPhase(any(), any(), any()) } answers {
                val i = frame++
                val phase = when {
                    i == 0 -> MovementPhase.IDLE
                    i <= 40 -> MovementPhase.TOP
                    i <= 60 -> MovementPhase.ECCENTRIC
                    else -> MovementPhase.TOP
                }
                PhaseTransitionResult(
                    ExercisePhaseState(currentPhase = phase), repCompleted = i == 61
                )
            }
        }
        val factory = mockk<ExerciseStrategyFactory> { every { getStrategy(any()) } returns strategy }
        val useCase = AnalyzeVideoUseCase(
            calculator, factory, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
        )
        val poses = ys.mapIndexed { i, y -> poseAt(y, i * 50L) }
        val source = object : VideoPoseSource {
            override val totalFrames = poses.size
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> =
                flow { poses.forEach { emit(VideoPoseSource.Frame(it.timestamp, it)) } }
            override fun close() = Unit
        }

        val annotations = mutableListOf<FrameAnnotation>()
        val result = useCase.invoke(
            AnalyzeVideoUseCase.Params(
                videoFile = File("set.mp4"),
                exerciseType = ExerciseType.CLEAN,
                weight = Kilograms(100f),
                targetReps = 1,
                calibrationData = CalibrationData(pixelsPerMeter, 1.75f, 0.45f)
            ),
            source,
            onProgress = {},
            onFrameAnnotation = { annotations += it }
        )

        assertEquals(true, result.isSuccess)
        val repVelocities = result.getOrThrow().repVelocities
        assertEquals(1, repVelocities.size)
        // The mean of the per-frame velocities over the ascent frames only (41..60).
        val ascent = annotations.filter { it.timestampMs in 41 * 50L..60 * 50L }.map { it.velocity.value }
        val all = annotations.map { it.velocity.value }
        assertEquals(20, ascent.size)
        assertEquals(ascent.average().toFloat(), repVelocities[0].value, 0.01f)
        // Averaging the slow descent in as well would read clearly lower.
        assertEquals(true, repVelocities[0].value > all.average().toFloat() + 0.05f)
        // The rep peak is the fastest ascent frame, not the fastest of the whole rep.
        val summary = result.getOrThrow()
        assertEquals(1, summary.repPeakVelocities.size)
        assertEquals(ascent.max(), summary.repPeakVelocities[0].value, 0.01f)
        assertEquals(summary.repPeakVelocities[0].value, summary.peakVelocity.value, 0.0001f)
    }

    @Test
    fun `concentric phases per exercise`() {
        val c = MovementPhase.CONCENTRIC
        assertEquals(true, ExerciseType.BACK_SQUAT.isConcentricPhase(c))
        assertEquals(false, ExerciseType.BACK_SQUAT.isConcentricPhase(MovementPhase.ECCENTRIC))
        assertEquals(true, ExerciseType.DEADLIFT.isConcentricPhase(c))
        assertEquals(false, ExerciseType.DEADLIFT.isConcentricPhase(MovementPhase.ECCENTRIC))
        for (t in listOf(ExerciseType.CLEAN, ExerciseType.SNATCH)) {
            assertEquals(true, t.isConcentricPhase(MovementPhase.ECCENTRIC))
            assertEquals(true, t.isConcentricPhase(MovementPhase.BOTTOM))
            assertEquals(false, t.isConcentricPhase(c))
        }
    }

    /**
     * Two squats at 30 fps, as the drop below standing (m) per frame: 1 s
     * standing, 0.6 m down at 0.5 m/s, 0.3 s paused, up at 0.6 m/s, 1.5 s
     * standing; then the same again.
     */
    private fun twoSquats(): List<Float> {
        val drops = mutableListOf<Float>()
        repeat(2) {
            repeat(30) { drops += 0f }
            repeat(36) { drops += 0.6f * (it + 1) / 36 }
            repeat(9) { drops += 0.6f }
            repeat(30) { drops += 0.6f - 0.6f * (it + 1) / 30 }
            repeat(15) { drops += 0f }
        }
        repeat(15) { drops += 0f }
        return drops
    }

    private suspend fun analyzeSquat(
        poses: List<PoseResult>,
        plates: List<PlateObservation?>?,
        exerciseType: ExerciseType = ExerciseType.FRONT_SQUAT,
        noPoseAt: (Int) -> Boolean = { false }
    ): SetSummary {
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { getFloatSetting(any(), any()) } returns flowOf(0.45f)
        }
        val strategy = mockk<ExerciseStrategy>(relaxed = true)
        val factory = mockk<ExerciseStrategyFactory> { every { getStrategy(any()) } returns strategy }
        val useCase = AnalyzeVideoUseCase(calculator(), factory, mockk(relaxed = true), settings, mockk(relaxed = true))
        val source = object : VideoPoseSource {
            override val totalFrames = poses.size
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> = flow {
                poses.forEachIndexed { i, pose ->
                    include(pose.timestampUs)
                    emit(VideoPoseSource.Frame(pose.timestamp, pose.takeUnless { noPoseAt(i) }, plates?.get(i)))
                }
            }
            override fun close() = Unit
        }
        return useCase.invoke(
            AnalyzeVideoUseCase.Params(
                videoFile = File("set.mp4"),
                exerciseType = exerciseType,
                weight = Kilograms(100f),
                targetReps = 2,
                calibrationData = CalibrationData(pixelsPerMeter, 1.75f, 0.45f)
            ),
            source,
            onProgress = {}
        ).getOrThrow()
    }

    private fun assertTwoSquats(summary: SetSummary) {
        assertEquals(2, summary.completedReps.value)
        for (n in 0..1) {
            assertEquals(0.6f, summary.repRangeOfMotion[n].value, 0.02f)
            assertEquals(0.5f, summary.repEccentricVelocities[n].value, 0.06f)
            assertEquals(1.2f, summary.repEccentricDurations[n], 0.1f)
            assertEquals(300f, summary.repPauseMs[n].toFloat(), 70f)
            // Mean concentric velocity: the ascent's travel over its time.
            assertEquals(0.6f, summary.repVelocities[n].value, 0.08f)
            assertEquals(1.0f, summary.repConcentricDurations[n], 0.15f)
            assertTrue(summary.repPeakVelocities[n].value in 0.55f..0.9f)
        }
    }

    /** px/m of the lifter below, who fills 0.6 of the frame height head to ankles (89.5% of 1.75 m). */
    private fun scaleFor(h: Int) = 0.6f * h / (0.895f * 1.75f)

    /**
     * A 1.75 m side-on lifter filling 0.6 of the frame height (head to ankles),
     * shoulders and wrists [drop] m below standing and 10 cm of forward travel
     * per 0.6 m of drop, in a [w] x [h] frame; [zoom] grows the whole picture
     * about its centre, as walking toward the camera does.
     */
    private fun driftPose(w: Int, h: Int, drop: Float, timeMs: Long, zoom: Float = 1f): PoseResult {
        val pxPerM = scaleFor(h)
        val lm = MutableList(33) { PoseKeypoint(0.5f, 0.5f, 0f, 0f) }
        val d = drop * pxPerM / h
        val x = 0.5f + 0.10f * drop / 0.6f * pxPerM / w
        fun set(y: Float, vararg ids: Int) = ids.forEach {
            lm[it] = PoseKeypoint(0.5f + (x - 0.5f) * zoom, 0.5f + (y - 0.5f) * zoom, 0f, 1f)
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
        return PoseResult(lm, timeMs, w, h, h > w)
    }

    /** Two reps, then [walkUpFrames] frames of the lifter walking to the camera until twice the size. */
    private fun driftPoses(w: Int, h: Int, walkUpFrames: Int = 0): List<PoseResult> {
        val drops = twoSquats() + List(walkUpFrames) { 0f }
        val firstWalk = drops.size - walkUpFrames
        return drops.mapIndexed { i, drop ->
            val zoom = if (i < firstWalk) 1f else 1f + (i - firstWalk + 1f) / walkUpFrames
            driftPose(w, h, drop, i * 33L, zoom)
        }
    }

    private suspend fun analyzeDrift(
        poses: List<PoseResult>,
        calculator: IPositionCalculator,
        exerciseType: ExerciseType = ExerciseType.BACK_SQUAT,
        logger: Logger = mockk(relaxed = true)
    ): SetSummary {
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { getFloatSetting(any(), any()) } returns flowOf(0.45f)
        }
        val strategy = mockk<ExerciseStrategy>(relaxed = true)
        val factory = mockk<ExerciseStrategyFactory> { every { getStrategy(any()) } returns strategy }
        val useCase = AnalyzeVideoUseCase(calculator, factory, mockk(relaxed = true), settings, logger)
        val source = object : VideoPoseSource {
            override val totalFrames = poses.size
            override fun poses(include: (Long) -> Boolean): Flow<VideoPoseSource.Frame> =
                flow { poses.forEach { emit(VideoPoseSource.Frame(it.timestamp, it)) } }
            override fun close() = Unit
        }
        return useCase.invoke(
            AnalyzeVideoUseCase.Params(
                videoFile = File("set.mp4"),
                exerciseType = exerciseType,
                weight = Kilograms(100f),
                targetReps = 2,
                // The stored value is the 1000 px/m placeholder CalibrationData.fromUserInput makes.
                calibrationData = CalibrationData(1000f, 1.75f, 0.45f)
            ),
            source,
            onProgress = {}
        ).getOrThrow()
    }

    /** The first rep's bar path, the two-rep set analyzed with the real calculator. */
    private suspend fun firstRepPath(
        w: Int,
        h: Int,
        exerciseType: ExerciseType = ExerciseType.BACK_SQUAT,
        walkUpFrames: Int = 0
    ): BarPathData {
        val summary = analyzeDrift(
            driftPoses(w, h, walkUpFrames), BodyPositionCalculator(mockk(relaxed = true)), exerciseType
        )
        assertEquals(2, summary.completedReps.value)
        return summary.repBarPaths[0]
    }

    private fun BarPathData.heightRangeCm() = points.maxOf { it.realWorldYCm } - points.minOf { it.realWorldYCm }

    @Test
    fun `bar drift in cm does not depend on frame resolution`() = runBlocking {
        val paths = listOf(firstRepPath(1280, 720), firstRepPath(1920, 1080), firstRepPath(720, 1280))
        println("drift cm: " + paths.joinToString { "%.3f (range %.2f)".format(it.maxDriftCm, it.heightRangeCm()) })
        paths.forEach {
            assertEquals(10f, it.maxDriftCm, 0.4f)
            // The same scale on y: the 0.6 m drop, over the rep's points.
            assertEquals(60f, it.heightRangeCm(), 3f)
        }
    }

    @Test
    fun `a bench set's drift is not scaled by the lifter walking up to the phone at the end`() = runBlocking {
        val path = firstRepPath(1280, 720, ExerciseType.BENCH_PRESS, walkUpFrames = 90)
        println("drift cm after a walk-up: %.3f (height range %.2f)".format(path.maxDriftCm, path.heightRangeCm()))
        assertEquals(10f, path.maxDriftCm, 0.4f)
        assertEquals(60f, path.heightRangeCm(), 3f)
    }

    /** A calculator that reads [scale] per frame, in the order the analysis asks, with velocities at 276 px/m. */
    private fun scaleScript(scale: (Int) -> Float?): IPositionCalculator {
        var reads = 0
        val calculator = mockk<IPositionCalculator>(relaxed = true) {
            every { pixelsToMeters(any(), any(), any()) } answers {
                firstArg<Float>() * secondArg<PoseResult>().imageHeight / 276f
            }
            every { lockedScale() } answers { scale(reads++) }
        }
        every { calculator.newSession() } returns calculator
        return calculator
    }

    @Test
    fun `one scale is used across a rep even when the recorded scale steps mid-rep`() = runBlocking {
        // The first rep spans frames 30..105; the scale steps from 300 to 600 px/m at frame 80.
        val summary = analyzeDrift(driftPoses(1280, 720), scaleScript { if (it < 80) 300f else 600f })

        val points = summary.repBarPaths[0].points
        assertTrue(points.size > 20)
        // The median over the rep's frames is 300: every point, on both axes, converts with it.
        points.forEach {
            assertEquals(1280f * 100f / 300f, it.realWorldXCm / it.normalizedX, 0.5f)
            assertEquals(720f * 100f / 300f, it.realWorldYCm / it.normalizedY, 0.5f)
        }
    }

    @Test
    fun `without a measured scale the path keeps its points and scores like a measured one at the stored scale`() =
        runBlocking {
            val warnings = mutableListOf<String>()
            val logger = mockk<Logger>(relaxed = true) { every { w(any(), capture(warnings)) } returns Unit }
            val poses = driftPoses(1280, 720)

            val unmeasured = analyzeDrift(poses, scaleScript { null }, logger = logger)
            val measured = analyzeDrift(poses, scaleScript { 1000f })

            assertEquals(2, unmeasured.repBarPaths.size)
            unmeasured.repBarPaths.forEach { path ->
                assertTrue(path.points.size > 20)
                // The stored scale, the one the velocities of such a set used.
                path.points.forEach { assertEquals(1280f * 100f / 1000f, it.realWorldXCm / it.normalizedX, 0.5f) }
            }
            assertEquals(measured.repBarPaths.map { it.maxDriftCm }, unmeasured.repBarPaths.map { it.maxDriftCm })
            assertEquals(measured.repScores.map { it.barPathScore }, unmeasured.repScores.map { it.barPathScore })
            assertEquals(measured.repScores.map { it.totalScore }, unmeasured.repScores.map { it.totalScore })
            assertEquals(1, warnings.count { it.contains("stored") })
        }

    @Test
    fun `a squat's reps and phases come from the plate when it is tracked`() = runBlocking {
        // The landmarks stand still; only the plate moves. Plate radius 0.15 of
        // the 500 px width = 75 px for 0.225 m: 333 px/m, and 1000 px of height.
        val drops = twoSquats()
        val poses = drops.indices.map { poseAt(0.3f, it * 33L) }
        val plates = drops.map { PlateObservation(0.5f, 0.3f + it * 333.33f / imageHeight, 0.15f, 1f) }

        val summary = analyzeSquat(poses, plates)

        assertEquals(BarTrackSource.PLATE, summary.barTrackSource)
        assertTwoSquats(summary)
    }

    @Test
    fun `without a plate a squat is measured on the landmarks`() = runBlocking {
        val drops = twoSquats()
        // Shoulders drop with the bar, at 1000 px/m.
        val poses = drops.mapIndexed { i, drop -> poseAt(0.2f + drop, i * 33L) }

        val summary = analyzeSquat(poses, plates = null)

        assertEquals(BarTrackSource.LANDMARKS, summary.barTrackSource)
        assertTwoSquats(summary)
    }

    /**
     * Three bench presses at 30 fps, as the drop below the top (m): 1 s at the
     * top, 0.3 m down in 1 s, [pauses] s on the chest, up in 0.8 s, 1 s at the top.
     */
    private fun threeBenches(): List<Float> {
        val drops = mutableListOf<Float>()
        repeat(30) { drops += 0f }
        for (pause in listOf(0f, 0.5f, 0f)) {
            repeat(30) { drops += 0.3f * (it + 1) / 30 }
            repeat((pause * 30).toInt()) { drops += 0.3f }
            repeat(24) { drops += 0.3f - 0.3f * (it + 1) / 24 }
            repeat(30) { drops += 0f }
        }
        return drops
    }

    private fun assertThreeBenches(summary: SetSummary) {
        assertEquals(3, summary.completedReps.value)
        for (n in 0..2) {
            assertEquals(0.3f, summary.repRangeOfMotion[n].value, 0.02f)
            assertEquals(0.3f, summary.repEccentricVelocities[n].value, 0.05f)
            assertEquals(0.375f, summary.repVelocities[n].value, 0.07f)
        }
        assertEquals(0f, summary.repPauseMs[0].toFloat(), 100f)
        assertEquals(500f, summary.repPauseMs[1].toFloat(), 80f)
        assertEquals(0f, summary.repPauseMs[2].toFloat(), 100f)
    }

    @Test
    fun `a bench press's reps and chest pause come from the plate`() = runBlocking {
        val drops = threeBenches()
        val poses = drops.indices.map { poseAt(0.3f, it * 33L) }
        val plates = drops.map { PlateObservation(0.5f, 0.3f + it * 333.33f / imageHeight, 0.15f, 1f) }

        val summary = analyzeSquat(poses, plates, ExerciseType.BENCH_PRESS)

        assertEquals(BarTrackSource.PLATE, summary.barTrackSource)
        assertThreeBenches(summary)
    }

    @Test
    fun `without a plate a bench press is measured on the wrists`() = runBlocking {
        val drops = threeBenches()
        val poses = drops.mapIndexed { i, drop -> poseAt(0.2f + drop, i * 33L) }

        val summary = analyzeSquat(poses, plates = null, exerciseType = ExerciseType.BENCH_PRESS)

        assertEquals(BarTrackSource.LANDMARKS, summary.barTrackSource)
        assertThreeBenches(summary)
    }

    /** Three deadlifts at 30 fps as the bar's height above the floor (m): 1 s on it, pulls of 0.5 m, rep 2 a dead stop. */
    private fun threeDeadlifts(): List<Float> {
        val heights = mutableListOf<Float>()
        repeat(30) { heights += 0f }
        for (rest in listOf(0, 30, 0)) {
            repeat(rest) { heights += 0f }
            repeat(30) { heights += 0.5f * (it + 1) / 30 }
            repeat(30) { heights += 0.5f }
            repeat(30) { heights += 0.5f - 0.5f * (it + 1) / 30 }
        }
        repeat(30) { heights += 0f }
        return heights
    }

    @Test
    fun `a deadlift's pulls and floor rests come from the plate`() = runBlocking {
        val heights = threeDeadlifts()
        val poses = heights.indices.map { poseAt(0.5f, it * 33L) }
        // The plate rises 0.5 m = 167 px of 1000 from cy 0.5.
        val plates = heights.map { PlateObservation(0.5f, 0.5f - it * 333.33f / imageHeight, 0.15f, 1f) }

        val summary = analyzeSquat(poses, plates, ExerciseType.DEADLIFT)

        assertEquals(BarTrackSource.PLATE, summary.barTrackSource)
        assertEquals(3, summary.completedReps.value)
        for (n in 0..2) {
            assertEquals(0.5f, summary.repRangeOfMotion[n].value, 0.03f)
            // The pull is the concentric, the lowering the eccentric.
            assertEquals(0.5f, summary.repVelocities[n].value, 0.08f)
            assertEquals(0.5f, summary.repEccentricVelocities[n].value, 0.08f)
            assertEquals(1.0f, summary.repConcentricDurations[n], 0.15f)
        }
        assertEquals(0f, summary.repPauseMs[0].toFloat(), 1f)
        assertEquals(1000f, summary.repPauseMs[1].toFloat(), 150f)
        assertEquals(0f, summary.repPauseMs[2].toFloat(), 150f)
    }

    @Test
    fun `a plate seen on too few of the rep frames falls back to the landmarks`() = runBlocking {
        val drops = twoSquats()
        val poses = drops.mapIndexed { i, drop -> poseAt(0.2f + drop, i * 33L) }
        // Seen on every third frame only: its gaps are short and get bridged, but it is mostly guessed.
        val plates = drops.mapIndexed { i, drop ->
            if (i % 3 == 0) PlateObservation(0.5f, 0.3f + drop * 333.33f / imageHeight, 0.15f, 1f) else null
        }

        val summary = analyzeSquat(poses, plates)

        assertEquals(BarTrackSource.LANDMARKS, summary.barTrackSource)
        assertEquals(2, summary.completedReps.value)
    }

    @Test
    fun `an air squat is counted from the landmarks without any plate`() = runBlocking {
        val drops = twoSquats()
        val poses = drops.mapIndexed { i, drop -> poseAt(0.2f + drop, i * 33L) }

        val summary = analyzeSquat(poses, plates = null, exerciseType = ExerciseType.AIR_SQUAT)

        assertEquals(BarTrackSource.LANDMARKS, summary.barTrackSource)
        assertTwoSquats(summary)
    }

    @Test
    fun `a plate that does not move is not the bar and the landmarks are used`() = runBlocking {
        val drops = twoSquats()
        val poses = drops.mapIndexed { i, drop -> poseAt(0.2f + drop, i * 33L) }
        // A round object behind the lifter: always at the same place.
        val plates = drops.map { PlateObservation(0.5f, 0.3f, 0.15f, 1f) }

        val summary = analyzeSquat(poses, plates)

        assertEquals(BarTrackSource.LANDMARKS, summary.barTrackSource)
        assertEquals(2, summary.completedReps.value)
    }

    // Frames 150..180 hold the second squat's descent (it leaves the top at frame 150).
    private val lostInSecondDescent = 155..180

    @Test
    fun `the plate still measures a rep where no pose is found`() = runBlocking {
        val drops = twoSquats()
        val poses = drops.indices.map { poseAt(0.3f, it * 33L) }
        val plates = drops.map { PlateObservation(0.5f, 0.3f + it * 333.33f / imageHeight, 0.15f, 1f) }

        val summary = analyzeSquat(poses, plates, noPoseAt = { it in lostInSecondDescent })

        assertEquals(BarTrackSource.PLATE, summary.barTrackSource)
        assertTwoSquats(summary)
    }

    @Test
    fun `without a plate a rep through a long stretch of no poses is dropped, not invented`() = runBlocking {
        val poses = twoSquats().mapIndexed { i, drop -> poseAt(0.2f + drop, i * 33L) }

        val summary = analyzeSquat(poses, plates = null, noPoseAt = { it in lostInSecondDescent })

        assertEquals(1, summary.completedReps.value)
        assertEquals(0.6f, summary.repRangeOfMotion[0].value, 0.02f)
    }

    @Test
    fun `a clean's pull reads its real speed`() = runBlocking {
        // 60 fps: 1 s on the floor, 1.1 m up in 1 s along a half cosine (mean 1.1, peak 1.73 m/s), 1 s held.
        val pull = 60..120
        val rise = (0..180).map { i ->
            val t = ((i - 60) / 60.0).coerceIn(0.0, 1.0)
            (1.1 * (1 - Math.cos(Math.PI * t)) / 2).toFloat()
        }
        var frame = 0
        val strategy = mockk<ExerciseStrategy> {
            every { detectPhase(any(), any(), any()) } answers {
                val i = frame++
                val phase = if (i in pull) MovementPhase.ECCENTRIC else MovementPhase.TOP
                PhaseTransitionResult(ExercisePhaseState(currentPhase = phase), repCompleted = i == 121)
            }
        }
        val factory = mockk<ExerciseStrategyFactory> { every { getStrategy(any()) } returns strategy }
        val useCase = AnalyzeVideoUseCase(
            calculator(), factory, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
        )
        val poses = rise.mapIndexed { i, up -> poseAt(1.5f - up, i * 1000L / 60) }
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
                targetReps = 1,
                calibrationData = CalibrationData(pixelsPerMeter, 1.75f, 0.45f)
            ),
            source,
            onProgress = {}
        ).getOrThrow()

        assertEquals(1.1f, summary.repVelocities.single().value, 0.08f)
        assertEquals(1.73f, summary.repPeakVelocities.single().value, 0.12f)
    }
}
