package com.liftr.domain.exercise.strategy

import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.exercise.PhaseTransitionResult
import com.liftr.domain.model.Severity
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PoseKeypoint
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.VelocityData
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.vision.IPositionCalculator
import com.liftr.domain.model.BodyPartPositions
import com.liftr.domain.model.MovementPhase
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Integration tests for CleanStrategy.
 *
 * Tests the complete workflow of phase detection, form validation,
 * and metrics calculation for the Olympic Clean exercise.
 */
class CleanStrategyIntegrationTest {

    private lateinit var positionCalculator: IPositionCalculator
    private lateinit var logger: Logger
    private lateinit var strategy: CleanStrategy

    private val calibrationData = CalibrationData(
        pixelsPerMeter = 500f,
        userHeight = 1.75f,
        shoulderWidth = 0.45f,
        anthropometricData = AnthropometricData.getDefaultRatios(1.75f, 75f),
        timestamp = System.currentTimeMillis()
    )

    @Before
    fun setup() {
        positionCalculator = mockk()
        logger = mockk(relaxed = true)
        strategy = CleanStrategy(positionCalculator, logger)
    }

    @Test
    fun `exercise type should be CLEAN`() {
        assertEquals(ExerciseType.CLEAN, strategy.exerciseType)
    }

    @Test
    fun `required landmarks should include wrists hips and knees`() {
        val landmarks = strategy.getRequiredLandmarks()

        assertTrue(landmarks.contains(PoseResult.LEFT_WRIST))
        assertTrue(landmarks.contains(PoseResult.RIGHT_WRIST))
        assertTrue(landmarks.contains(PoseResult.LEFT_HIP))
        assertTrue(landmarks.contains(PoseResult.RIGHT_HIP))
        assertTrue(landmarks.contains(PoseResult.LEFT_KNEE))
        assertTrue(landmarks.contains(PoseResult.RIGHT_KNEE))
    }

    @Test
    fun `criteria should have correct thresholds`() {
        val criteria = strategy.getCriteria()

        assertEquals(0.05f, criteria.minDescentDepth.value, 0.001f)
        assertEquals(0.10f, criteria.returnTolerance.value, 0.001f)
        assertEquals(0.05f, criteria.minVelocity.value, 0.001f)
        assertFalse(criteria.targetBodyParts.isEmpty())
    }

    @Test
    fun `complete clean rep should progress through all phases correctly`() {
        // Frame 1 (t=1000): floor position — sets starting positions
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 500f, kneesY = 600f,
            wristsY = 700f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(any(), any(), any()) } returns 1.5f
        every { positionCalculator.pixelsToMeters(100f, any(), any()) } returns 0.50f  // head
        every { positionCalculator.pixelsToMeters(200f, any(), any()) } returns 1.00f  // shoulders
        every { positionCalculator.pixelsToMeters(500f, any(), any()) } returns 2.00f  // hips
        every { positionCalculator.pixelsToMeters(600f, any(), any()) } returns 2.50f  // knees
        every { positionCalculator.pixelsToMeters(700f, any(), any()) } returns 3.00f  // wrists at floor
        every { positionCalculator.pixelsToMeters(650f, any(), any()) } returns 2.75f  // ankles

        var state = ExercisePhaseState.initial()
        var result = strategy.detectPhase(createMockPoseResult(1000L), calibrationData, state)

        // Frame 1 → IDLE, starting position set
        assertEquals(MovementPhase.IDLE, result.newState.currentPhase)
        assertFalse(result.repCompleted)
        state = result.newState

        // Frame 2 (t=1066): wrists rise to 2.90 (rise of 0.10 > 0.05 threshold) → ECCENTRIC
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 500f, kneesY = 600f,
            wristsY = 690f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(690f, any(), any()) } returns 2.90f  // wrists risen

        result = strategy.detectPhase(createMockPoseResult(1066L), calibrationData, state)
        assertEquals(MovementPhase.ECCENTRIC, result.newState.currentPhase)
        assertFalse(result.repCompleted)
        state = result.newState

        // Frame 3 (t=1132): hips rise explosively (hipsY 2.00 → 1.50, delta=0.50 in 66ms = 7.6 m/s > 0.5) → BOTTOM
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 480f, kneesY = 600f,
            wristsY = 690f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(480f, any(), any()) } returns 1.50f  // hips risen sharply

        result = strategy.detectPhase(createMockPoseResult(1132L), calibrationData, state)
        assertEquals(MovementPhase.BOTTOM, result.newState.currentPhase)
        assertFalse(result.repCompleted)
        state = result.newState

        // Frame 4 (t=1198): bar still travelling UP fast, up at the shoulders (1.00 m) — this must
        // NOT be read as the catch. previousWristsY = 2.90 (frame 3), current = 1.00, so the
        // upward velocity is (2.90 - 1.00) / 0.066 = +28.8 m/s, nowhere near the
        // -0.2 m/s downward reversal threshold. Stays in SECOND_PULL.
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 480f, kneesY = 600f,
            wristsY = 675f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(675f, any(), any()) } returns 1.00f  // wrists continuing up fast

        result = strategy.detectPhase(createMockPoseResult(1198L), calibrationData, state)
        assertEquals(MovementPhase.BOTTOM, result.newState.currentPhase)
        assertFalse(result.repCompleted)
        state = result.newState

        // Frame 5 (t=1264): the bar peaks and reverses downward as the lifter
        // drops under it and racks it — 1.00 → 1.06 (Y grows downward) is
        // (1.00 - 1.06) / 0.066 = -0.91 m/s < -0.2 → CONCENTRIC (catch). The catch needs the
        // bar in the rack: the wrists are 6 cm below the shoulders (1.00 m).
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 480f, kneesY = 600f,
            wristsY = 681f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(681f, any(), any()) } returns 1.06f  // bar reverses downward

        result = strategy.detectPhase(createMockPoseResult(1264L), calibrationData, state)
        assertEquals(MovementPhase.CONCENTRIC, result.newState.currentPhase)
        assertFalse(result.repCompleted)
        state = result.newState

        // Frame 6 (t=1600, 300 ms after the catch): recovery — hips return near starting position (fallback path, low-visibility landmarks)
        // startingHipsY = 2.00, currentHipsY = 2.05 → abs(2.05 - 2.00) = 0.05 <= 0.10 threshold
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 502f, kneesY = 600f,
            wristsY = 210f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(502f, any(), any()) } returns 2.05f  // hips near starting
        // The bar is racked at the shoulders (1.00 m): a rep needs the wrists near the shoulders.
        every { positionCalculator.pixelsToMeters(210f, any(), any()) } returns 1.10f

        result = strategy.detectPhase(createMockPoseResult(1600L), calibrationData, state)
        assertEquals(MovementPhase.TOP, result.newState.currentPhase)
        assertTrue(result.repCompleted)
    }

    /** Side-on pose with the near (left) hip and knee at 90 degrees when [bent], straight when standing. */
    private fun sidePose(timestamp: Long, bent: Boolean): PoseResult {
        val landmarks = MutableList(33) { PoseKeypoint(0f, 0f, 0f, 0.3f) }
        fun put(index: Int, x: Float, y: Float) { landmarks[index] = PoseKeypoint(x, y, 0f, 0.9f) }
        if (bent) {
            put(PoseResult.LEFT_SHOULDER, 0.5f, 0.4f)
            put(PoseResult.LEFT_HIP, 0.5f, 0.6f)
            put(PoseResult.LEFT_KNEE, 0.7f, 0.6f)
            put(PoseResult.LEFT_ANKLE, 0.7f, 0.8f)
        } else {
            put(PoseResult.LEFT_SHOULDER, 0.5f, 0.3f)
            put(PoseResult.LEFT_HIP, 0.5f, 0.5f)
            put(PoseResult.LEFT_KNEE, 0.5f, 0.7f)
            put(PoseResult.LEFT_ANKLE, 0.5f, 0.9f)
        }
        return PoseResult(
            landmarks = landmarks, timestamp = timestamp, imageWidth = 1920, imageHeight = 1080, isPortrait = false
        )
    }

    /**
     * One frame; heights in meters (larger = lower): head 0.5, shoulders 1.0, knees 2.5, elbows half
     * way from the shoulders to the wrists.
     */
    private fun step(
        timestamp: Long,
        wristsM: Float,
        hipsM: Float,
        bent: Boolean,
        state: ExercisePhaseState
    ): PhaseTransitionResult {
        every { positionCalculator.pixelsToMeters(any(), any(), any()) } answers { firstArg<Float>() / 100f }
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 50f, shouldersY = 100f, hipsY = hipsM * 100f, kneesY = 250f,
            wristsY = wristsM * 100f, anklesY = 290f, elbowsY = (100f + wristsM * 100f) / 2
        )
        return strategy.detectPhase(sidePose(timestamp, bent), calibrationData, state)
    }

    /**
     * Pull from the floor (wrists 3.0 m, hips 2.0 m) up to the shoulders at [t0] + 300 and the catch
     * at [t0] + 400, bar racked at shoulder height with the hips bent under it. Returns the state.
     */
    private fun pullToCatch(t0: Long, from: ExercisePhaseState): ExercisePhaseState {
        var state = step(t0, wristsM = 3.0f, hipsM = 2.0f, bent = false, state = from).newState
        state = step(t0 + 100, wristsM = 2.9f, hipsM = 2.0f, bent = false, state = state).newState
        assertEquals(MovementPhase.ECCENTRIC, state.currentPhase)
        state = step(t0 + 200, wristsM = 2.5f, hipsM = 1.5f, bent = false, state = state).newState
        assertEquals(MovementPhase.BOTTOM, state.currentPhase)
        state = step(t0 + 300, wristsM = 1.0f, hipsM = 1.4f, bent = false, state = state).newState
        assertEquals(MovementPhase.BOTTOM, state.currentPhase)
        state = step(t0 + 400, wristsM = 1.03f, hipsM = 1.8f, bent = true, state = state).newState
        assertEquals(MovementPhase.CONCENTRIC, state.currentPhase)
        return state
    }

    /** The lifter stands up with the bar racked at the shoulders: the first frame that counts, at [t0] + 900. */
    private fun standWithBar(t0: Long, state: ExercisePhaseState): PhaseTransitionResult {
        val stillBent = step(t0 + 500, wristsM = 1.0f, hipsM = 1.8f, bent = true, state = state)
        assertFalse(stillBent.repCompleted)
        return step(t0 + 900, wristsM = 1.0f, hipsM = 1.5f, bent = false, state = stillBent.newState)
    }

    @Test
    fun `a racked clean counts exactly one rep`() {
        val lockout = standWithBar(1000L, pullToCatch(1000L, ExercisePhaseState.initial()))

        assertTrue(lockout.repCompleted)
        assertEquals(MovementPhase.TOP, lockout.newState.currentPhase)
    }

    @Test
    fun `dropped clean returns to IDLE and the next rep counts`() {
        // Same pull and catch, but the bar is not racked: it falls to the knees, then the floor, and the
        // lifter stands up without it.
        var state = pullToCatch(1000L, ExercisePhaseState.initial())
        state = step(1500L, wristsM = 2.5f, hipsM = 1.8f, bent = true, state = state).newState
        state = step(1600L, wristsM = 3.0f, hipsM = 1.8f, bent = true, state = state).newState
        val standing = step(1900L, wristsM = 3.0f, hipsM = 1.5f, bent = false, state = state)
        assertFalse("standing up without the bar is no rep", standing.repCompleted)
        assertEquals(MovementPhase.IDLE, standing.newState.currentPhase)

        // The next attempt is racked and counts.
        val next = standWithBar(3000L, pullToCatch(3000L, standing.newState))
        assertTrue(next.repCompleted)
    }

    /** A clean that falls from the rack to the floor: the bar is dropped, then the lifter stands up without it. */
    private fun dropAfterCatch(t0: Long, from: ExercisePhaseState): PhaseTransitionResult {
        var state = step(t0 + 500, wristsM = 2.5f, hipsM = 1.8f, bent = true, state = from).newState
        state = step(t0 + 600, wristsM = 3.0f, hipsM = 1.8f, bent = true, state = state).newState
        return step(t0 + 900, wristsM = 3.0f, hipsM = 1.5f, bent = false, state = state)
    }

    /** Bar to the floor after a counted rep, so the next attempt starts from IDLE. */
    private fun lowerToFloor(t: Long, state: ExercisePhaseState): ExercisePhaseState {
        // The bar at mid-thigh (0.5 m below the hips, 1.0 m below the shoulders) has left the rack: the rep is over.
        val still = step(t, wristsM = 2.0f, hipsM = 1.5f, bent = false, state = state)
        assertEquals(MovementPhase.IDLE, still.newState.currentPhase)
        val floor = step(t + 500, wristsM = 3.0f, hipsM = 2.0f, bent = false, state = still.newState)
        assertEquals(MovementPhase.IDLE, floor.newState.currentPhase)
        return floor.newState
    }

    @Test
    fun `clean lowered to the floor after lockout returns to IDLE`() {
        val lockout = standWithBar(1000L, pullToCatch(1000L, ExercisePhaseState.initial()))
        assertTrue(lockout.repCompleted)

        // On the way down the bar is at mid-thigh, 1.0 m below the shoulders: it has left the rack, the
        // rep is over and the lift waits for the next pull from wherever the bar comes to rest.
        val held = step(2200L, wristsM = 2.0f, hipsM = 1.5f, bent = false, state = lockout.newState)
        assertEquals("bar out of the rack", MovementPhase.IDLE, held.newState.currentPhase)
        assertFalse(held.repCompleted)

        val floor = step(2800L, wristsM = 3.0f, hipsM = 2.0f, bent = false, state = held.newState)
        assertEquals(MovementPhase.IDLE, floor.newState.currentPhase)
        assertFalse(floor.repCompleted)
    }

    @Test
    fun `two good cleans in a row count two reps`() {
        val first = standWithBar(1000L, pullToCatch(1000L, ExercisePhaseState.initial()))
        val reset = lowerToFloor(2500L, first.newState)
        val second = standWithBar(4000L, pullToCatch(4000L, reset))

        assertTrue(first.repCompleted)
        assertTrue(second.repCompleted)
    }

    @Test
    fun `a squat clean with a slow recovery counts once`() {
        // Deep catch, hips held low for 1.5 s with the bar racked, then a slow stand.
        var state = pullToCatch(1000L, ExercisePhaseState.initial())
        var counted = 0
        for (t in listOf(1500L, 1900L, 2300L, 2700L)) {
            val r = step(t, wristsM = 1.1f, hipsM = 2.1f, bent = true, state = state)
            if (r.repCompleted) counted++
            state = r.newState
        }
        assertEquals("still in the hole", MovementPhase.CONCENTRIC, state.currentPhase)
        val up = step(3400L, wristsM = 1.0f, hipsM = 1.5f, bent = false, state = state)
        if (up.repCompleted) counted++
        assertEquals(1, counted)
        assertEquals(MovementPhase.TOP, up.newState.currentPhase)
    }

    @Test
    fun `a power clean caught high counts once`() {
        val floor = step(1000L, wristsM = 3.0f, hipsM = 2.0f, bent = false, state = ExercisePhaseState.initial())
        var state = floor.newState
        state = step(1100L, wristsM = 2.9f, hipsM = 2.0f, bent = false, state = state).newState
        state = step(1200L, wristsM = 2.5f, hipsM = 1.5f, bent = false, state = state).newState
        state = step(1300L, wristsM = 0.9f, hipsM = 1.4f, bent = false, state = state).newState
        // Caught with the legs nearly straight, bar a little above the shoulders.
        state = step(1400L, wristsM = 0.95f, hipsM = 1.5f, bent = false, state = state).newState
        assertEquals(MovementPhase.CONCENTRIC, state.currentPhase)
        var counted = 0
        for (t in listOf(1500L, 1600L, 1800L)) {
            val r = step(t, wristsM = 1.0f, hipsM = 1.5f, bent = false, state = state)
            if (r.repCompleted) counted++
            state = r.newState
        }
        assertEquals(1, counted)
        assertEquals(MovementPhase.TOP, state.currentPhase)
    }

    @Test
    fun `two dropped cleans in a row count nothing`() {
        val first = dropAfterCatch(1000L, pullToCatch(1000L, ExercisePhaseState.initial()))
        assertFalse(first.repCompleted)
        assertEquals(MovementPhase.IDLE, first.newState.currentPhase)

        val second = dropAfterCatch(3000L, pullToCatch(3000L, first.newState))
        assertFalse(second.repCompleted)
        assertEquals(MovementPhase.IDLE, second.newState.currentPhase)
    }

    @Test
    fun `walking back to the bar with the arms hanging after a drop is no rep`() {
        var state = pullToCatch(1000L, ExercisePhaseState.initial())
        state = step(1500L, wristsM = 2.5f, hipsM = 1.8f, bent = true, state = state).newState
        state = step(1600L, wristsM = 3.0f, hipsM = 1.8f, bent = true, state = state).newState
        // Standing, arms hanging at the sides, then bending toward the bar again.
        val walk = listOf(1900L to 1.5f, 2300L to 1.6f, 2700L to 1.8f, 3100L to 2.0f, 3500L to 1.5f, 4500L to 1.5f)
        for ((t, hips) in walk) {
            val r = step(t, wristsM = 2.2f, hipsM = hips, bent = hips > 1.7f, state = state)
            assertFalse("no rep at t=$t", r.repCompleted)
            state = r.newState
        }
    }

    @Test
    fun `peak pull velocity is recorded as a positive upward value`() {
        // Regression guard for the inverted wrist-velocity convention: peak pull
        // velocity is the fastest UPWARD travel, so it must come out positive.
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 500f, kneesY = 600f,
            wristsY = 700f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(any(), any(), any()) } returns 1.5f
        every { positionCalculator.pixelsToMeters(100f, any(), any()) } returns 0.50f
        every { positionCalculator.pixelsToMeters(200f, any(), any()) } returns 1.00f
        every { positionCalculator.pixelsToMeters(500f, any(), any()) } returns 2.00f
        every { positionCalculator.pixelsToMeters(600f, any(), any()) } returns 2.50f
        every { positionCalculator.pixelsToMeters(700f, any(), any()) } returns 3.00f
        every { positionCalculator.pixelsToMeters(650f, any(), any()) } returns 2.75f

        var state = ExercisePhaseState.initial()
        state = strategy.detectPhase(createMockPoseResult(1000L), calibrationData, state).newState

        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 500f, kneesY = 600f,
            wristsY = 690f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(690f, any(), any()) } returns 2.90f
        state = strategy.detectPhase(createMockPoseResult(1066L), calibrationData, state).newState

        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 480f, kneesY = 600f,
            wristsY = 690f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(480f, any(), any()) } returns 1.50f
        state = strategy.detectPhase(createMockPoseResult(1132L), calibrationData, state).newState
        assertEquals(MovementPhase.BOTTOM, state.currentPhase)

        // Second pull: wrists rise 2.90 → 2.50 over 66 ms.
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 480f, kneesY = 600f,
            wristsY = 675f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(675f, any(), any()) } returns 2.50f
        state = strategy.detectPhase(createMockPoseResult(1198L), calibrationData, state).newState

        val peak = state.peakPullVelocity
        assertNotNull(peak)
        assertTrue("Peak pull velocity should be positive (upward), was $peak", peak!! > 0f)
        assertEquals(6.06f, peak, 0.2f)
    }

    @Test
    fun `calculateMetrics should return correct values`() {
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 500f, kneesY = 600f,
            wristsY = 700f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(any(), any(), any()) } returns 1.5f
        every { positionCalculator.pixelsToMeters(700f, any(), any()) } returns 3.00f

        val poseResult = createMockPoseResult(1000L)
        val velocityData = VelocityData(
            instantaneous = MetersPerSecond(1.2f),
            average = MetersPerSecond(0.9f),
            timestamp = System.currentTimeMillis(),
            position = Meters(1.50f)
        )
        val weight = Kilograms(80f)
        val metrics = strategy.calculateMetrics(poseResult, velocityData, weight)

        assertNotNull(metrics)
        assertEquals(1.50f, metrics.displacement.value, 0.01f)
        assertEquals(1.2f, metrics.peakVelocity.value, 0.01f)
        assertTrue(metrics.avgPower.value > 0f)
        assertTrue(metrics.peakPower.value > 0f)
        assertTrue(metrics.work.value > 0f)

        val expectedForce = weight.value * 9.81f
        assertEquals(expectedForce * 0.9f, metrics.avgPower.value, 0.1f)
        assertEquals(expectedForce * 1.2f, metrics.peakPower.value, 0.1f)
    }

    @Test
    fun `form validation should detect no issues for good form`() {
        // Landmarks with low visibility (< 0.5) so form checks requiring high-vis landmarks return null
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 500f, kneesY = 600f,
            wristsY = 700f, anklesY = 650f,
            hipsX = 300f, anklesX = 310f
        )
        every { positionCalculator.pixelsToMeters(any(), any(), any()) } returns 1.5f
        every { positionCalculator.pixelsToMeters(300f, any(), any()) } returns 1.4f  // hipsX
        every { positionCalculator.pixelsToMeters(310f, any(), any()) } returns 1.42f // anklesX (close to hipsX)

        val poseResult = createMockPoseResult(1000L)
        val validation = strategy.validateForm(poseResult, calibrationData)

        assertNotNull(validation)
        // With low-visibility landmarks (0.3f < 0.5f threshold), angle-based checks return null
        // and the vertical-drop heuristic also requires visibility; result should be valid
        assertTrue(validation.isValid)
        assertTrue(validation.issues.none { it.severity == Severity.CRITICAL })
    }

    private fun createMockPoseResult(timestamp: Long): PoseResult {
        // All landmarks with visibility 0.3f (below 0.5f threshold) to force fallback paths
        val landmarks = List(33) { PoseKeypoint(0f, 0f, 0f, 0.3f) }
        return PoseResult(
            landmarks = landmarks,
            timestamp = timestamp,
            imageWidth = 1920,
            imageHeight = 1080,
            isPortrait = false
        )
    }
}
