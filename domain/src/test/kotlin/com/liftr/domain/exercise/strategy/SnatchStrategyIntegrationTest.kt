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
 * Integration tests for SnatchStrategy.
 *
 * Tests the complete workflow of phase detection, form validation,
 * and metrics calculation for the Olympic Snatch exercise.
 *
 * Note: SnatchStrategy uses System.currentTimeMillis() internally for velocity
 * calculations. Since deltaT between calls in tests is near-zero, hip velocity
 * will be very large (or zero if deltaT rounds to 0ms). Tests are designed so
 * that any non-zero hipsY change triggers the velocity threshold reliably.
 * The BOTTOM→CONCENTRIC transition uses a pure position check (wrists above head),
 * making it timing-independent.
 */
class SnatchStrategyIntegrationTest {

    private lateinit var positionCalculator: IPositionCalculator
    private lateinit var logger: Logger
    private lateinit var strategy: SnatchStrategy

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
        strategy = SnatchStrategy(positionCalculator, logger)
    }

    @Test
    fun `exercise type should be SNATCH`() {
        assertEquals(ExerciseType.SNATCH, strategy.exerciseType)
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
    fun `complete snatch rep should progress through all phases correctly`() {
        // Frame 1: floor position — sets starting positions (startingHipsY is null → init path)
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

        // Frame 2: wrists rise to 2.90 (rise of 0.10 > 0.05 threshold) → ECCENTRIC
        // Snatch checks: previousWristsY (3.00) - currentWristsY (2.90) = 0.10 > 0.05
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 500f, kneesY = 600f,
            wristsY = 690f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(690f, any(), any()) } returns 2.90f  // wrists risen

        result = strategy.detectPhase(createMockPoseResult(1066L), calibrationData, state)
        assertEquals(MovementPhase.ECCENTRIC, result.newState.currentPhase)
        assertFalse(result.repCompleted)
        state = result.newState

        // Frame 3: hips change position → velocity triggers BOTTOM
        // Since System.currentTimeMillis() deltaT is near-zero, (previousHipsY - hipsY) / ~0 → huge velocity
        // Any non-zero hipsY change reliably exceeds 0.5 m/s threshold
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 490f, kneesY = 600f,
            wristsY = 690f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(490f, any(), any()) } returns 1.95f  // hips slightly higher

        result = strategy.detectPhase(createMockPoseResult(1132L), calibrationData, state)
        assertEquals(MovementPhase.BOTTOM, result.newState.currentPhase)
        assertFalse(result.repCompleted)
        state = result.newState

        // Frame 4: wrists overhead — headY=0.50, wristsY=0.40 → (headY - wristsY) = 0.10 >= 0.05,
        // and hips dropped under the bar (2.10 vs highest 1.95) → CONCENTRIC
        // In snatch coordinates: wristsY < headY means wrists are above head (smaller Y = higher position)
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 520f, kneesY = 600f,
            wristsY = 640f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(640f, any(), any()) } returns 0.40f  // wrists above head
        every { positionCalculator.pixelsToMeters(520f, any(), any()) } returns 2.10f  // hips dropped under

        result = strategy.detectPhase(createMockPoseResult(1198L), calibrationData, state)
        assertEquals(MovementPhase.CONCENTRIC, result.newState.currentPhase)
        assertFalse(result.repCompleted)
        state = result.newState

        // Frame 5: wrists still overhead (wristsY 0.40 < headY 0.50, so wristsStillOverhead = true)
        // hipAngle and kneeAngle are null (low-visibility landmarks) → hipOk=true, kneeOk=true → TOP + rep
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 502f, kneesY = 600f,
            wristsY = 640f, anklesY = 650f
        )
        every { positionCalculator.pixelsToMeters(502f, any(), any()) } returns 2.05f  // hips near starting

        // Too soon after the catch (66 ms): still extended from the pull, not yet a lockout.
        result = strategy.detectPhase(createMockPoseResult(1264L), calibrationData, state)
        assertEquals(MovementPhase.CONCENTRIC, result.newState.currentPhase)
        assertFalse(result.repCompleted)

        // 300 ms after the catch the lockout counts.
        result = strategy.detectPhase(createMockPoseResult(1500L), calibrationData, state)
        assertEquals(MovementPhase.TOP, result.newState.currentPhase)
        assertTrue(result.repCompleted)
    }

    /** Drives the lift from the floor into the second pull; hips peak at 1.90 m. */
    private fun intoSecondPull(): ExercisePhaseState {
        every { positionCalculator.pixelsToMeters(any(), any(), any()) } answers { firstArg<Float>() / 100f }
        var state = ExercisePhaseState.initial()
        // Floor: head 0.50, hips 2.00, wrists 3.00 (meters, larger = lower).
        state = phase(1000L, wristsY = 300f, hipsY = 200f, state = state)
        state = phase(1100L, wristsY = 290f, hipsY = 200f, state = state)
        assertEquals(MovementPhase.ECCENTRIC, state.currentPhase)
        state = phase(1200L, wristsY = 250f, hipsY = 190f, state = state)
        assertEquals(MovementPhase.BOTTOM, state.currentPhase)
        return state
    }

    private fun phase(timestamp: Long, wristsY: Float, hipsY: Float, state: ExercisePhaseState): ExercisePhaseState {
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 50f, shouldersY = 100f, hipsY = hipsY, kneesY = 250f, wristsY = wristsY, anklesY = 290f
        )
        return strategy.detectPhase(createMockPoseResult(timestamp), calibrationData, state).newState
    }

    private fun step(
        timestamp: Long,
        wristsY: Float,
        hipsY: Float,
        state: ExercisePhaseState,
        headY: Float? = 50f
    ): PhaseTransitionResult {
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = headY, shouldersY = 100f, hipsY = hipsY, kneesY = 250f, wristsY = wristsY, anklesY = 290f
        )
        return strategy.detectPhase(createMockPoseResult(timestamp), calibrationData, state)
    }

    /** From the floor to a counted lockout starting at [t0]; returns the lockout frame's result. */
    private fun liftToLockout(t0: Long, from: ExercisePhaseState): PhaseTransitionResult {
        every { positionCalculator.pixelsToMeters(any(), any(), any()) } answers { firstArg<Float>() / 100f }
        var state = step(t0, wristsY = 300f, hipsY = 200f, state = from).newState
        state = step(t0 + 100, wristsY = 290f, hipsY = 200f, state = state).newState
        state = step(t0 + 200, wristsY = 250f, hipsY = 190f, state = state).newState
        assertEquals(MovementPhase.BOTTOM, state.currentPhase)
        state = step(t0 + 300, wristsY = 40f, hipsY = 190f, state = state).newState
        assertEquals(MovementPhase.CONCENTRIC, state.currentPhase)
        return step(t0 + 700, wristsY = 40f, hipsY = 200f, state = state)
    }

    @Test
    fun `two snatches in one set count two reps`() {
        var reps = 0

        val first = liftToLockout(1000L, ExercisePhaseState.initial())
        if (first.repCompleted) reps++
        assertEquals(MovementPhase.TOP, first.newState.currentPhase)

        // Wrists 1 cm above the head are still overhead: the lockout holds.
        val almost = step(1800L, wristsY = 49f, hipsY = 200f, state = first.newState)
        assertFalse(almost.repCompleted)
        assertEquals(MovementPhase.TOP, almost.newState.currentPhase)

        // Bar lowered from overhead (wrists 1 cm below the head): back to IDLE, lift state cleared.
        val lowered = step(2000L, wristsY = 51f, hipsY = 200f, state = almost.newState)
        assertFalse(lowered.repCompleted)
        assertEquals(MovementPhase.IDLE, lowered.newState.currentPhase)
        assertEquals(null, lowered.newState.catchTime)
        // Bar back on the floor, ready for the next pull.
        val floor = step(2100L, wristsY = 300f, hipsY = 200f, state = lowered.newState)
        assertEquals(MovementPhase.IDLE, floor.newState.currentPhase)

        val second = liftToLockout(3000L, floor.newState)
        if (second.repCompleted) reps++
        assertEquals(MovementPhase.TOP, second.newState.currentPhase)

        assertEquals(2, reps)
    }

    @Test
    fun `occluded wrists at lockout hold TOP without a phantom rep`() {
        val lockout = liftToLockout(1000L, ExercisePhaseState.initial())
        assertEquals(MovementPhase.TOP, lockout.newState.currentPhase)
        assertTrue(lockout.repCompleted)

        // Wrists lost for several frames: still holding the lockout, no second rep, no reset.
        var state = lockout.newState
        for (k in 1..5) {
            every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
                headY = 50f, shouldersY = 100f, hipsY = 200f, kneesY = 250f, wristsY = null, anklesY = 290f
            )
            val held = strategy.detectPhase(createMockPoseResult(1700L + k * 100L), calibrationData, state)
            assertEquals(MovementPhase.TOP, held.newState.currentPhase)
            assertFalse(held.repCompleted)
            state = held.newState
        }

        // Head lost instead: the same.
        val noHead = step(2400L, wristsY = 40f, hipsY = 200f, state = state, headY = null)
        assertEquals(MovementPhase.TOP, noHead.newState.currentPhase)
        assertFalse(noHead.repCompleted)

        // Wrists seen again overhead: still holding, still one rep.
        val back = step(2500L, wristsY = 40f, hipsY = 200f, state = noHead.newState)
        assertEquals(MovementPhase.TOP, back.newState.currentPhase)
        assertFalse(back.repCompleted)
    }

    @Test
    fun `wrists overhead is the catch whether or not the hips drop (muscle snatch)`() {
        val state = intoSecondPull()

        // Wrists 0.10 m above the head, hips still at their highest: a muscle snatch.
        assertEquals(MovementPhase.CONCENTRIC, phase(1300L, wristsY = 40f, hipsY = 190f, state = state).currentPhase)
    }

    @Test
    fun `hips dropping without the wrists overhead is not the catch`() {
        var state = intoSecondPull()

        state = phase(1300L, wristsY = 150f, hipsY = 215f, state = state)
        assertEquals(MovementPhase.BOTTOM, state.currentPhase)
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
            instantaneous = MetersPerSecond(1.5f),
            average = MetersPerSecond(1.1f),
            timestamp = System.currentTimeMillis(),
            position = Meters(1.80f)
        )
        val weight = Kilograms(60f)
        val metrics = strategy.calculateMetrics(poseResult, velocityData, weight)

        assertNotNull(metrics)
        assertEquals(1.80f, metrics.displacement.value, 0.01f)
        assertEquals(1.5f, metrics.peakVelocity.value, 0.01f)
        assertTrue(metrics.avgPower.value > 0f)
        assertTrue(metrics.peakPower.value > 0f)
        assertTrue(metrics.work.value > 0f)

        val expectedForce = weight.value * 9.81f
        assertEquals(expectedForce * 1.1f, metrics.avgPower.value, 0.1f)
        assertEquals(expectedForce * 1.5f, metrics.peakPower.value, 0.1f)
    }

    @Test
    fun `form validation should detect no issues for good form`() {
        // Low-visibility landmarks (0.3f < 0.5f) so all visibility-gated checks return null
        every { positionCalculator.getBodyPartPositions(any()) } returns BodyPartPositions(
            headY = 100f, shouldersY = 200f, hipsY = 500f, kneesY = 600f,
            wristsY = 700f, anklesY = 650f,
            wristsX = 300f, hipsX = 310f
        )
        every { positionCalculator.pixelsToMeters(any(), any(), any()) } returns 1.5f
        every { positionCalculator.pixelsToMeters(300f, any(), any()) } returns 1.40f  // wristsX
        every { positionCalculator.pixelsToMeters(310f, any(), any()) } returns 1.42f  // hipsX

        val poseResult = createMockPoseResult(1000L)
        val validation = strategy.validateForm(poseResult, calibrationData)

        assertNotNull(validation)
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
