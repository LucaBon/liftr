package com.liftr.domain.exercise.strategy

import com.liftr.domain.exercise.ExerciseCriteria
import com.liftr.domain.exercise.ExerciseMetrics
import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.exercise.ExerciseStrategy
import com.liftr.domain.exercise.ExerciseThresholds
import com.liftr.domain.model.FormIssue
import com.liftr.domain.exercise.FormValidationResult
import com.liftr.domain.exercise.PhaseTransitionResult
import com.liftr.domain.exercise.RepFrame
import com.liftr.domain.model.Severity
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.CatchType
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.VelocityData
import com.liftr.domain.value.Joules
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Watts
import com.liftr.domain.vision.IPositionCalculator
import com.liftr.domain.model.MovementPhase
import com.liftr.domain.model.PoseKeypoint
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlin.math.abs

/**
 * Strategy for Olympic Clean exercise.
 *
 * The clean is an Olympic lift starting from the floor with bar at hip crease.
 * Phase mapping (reusing MovementPhase enum):
 *   IDLE        → waiting for lift start
 *   ECCENTRIC   → FIRST_PULL  (wrists rising from floor to knees, controlled)
 *   BOTTOM      → SECOND_PULL (explosive hip extension, bar accelerates upward)
 *   CONCENTRIC  → CATCH/RECOVERY (wrists decelerate, lifter receives the bar in front rack, stands up)
 *   TOP         → LOCKOUT (standing tall with bar in front rack position)
 *
 * Rep is counted at CONCENTRIC → TOP transition (standing, SETTLE_MS after the catch started).
 *
 * Coordinate system: Y decreases going UP (smaller Y = higher on screen).
 * Upward displacement = startingY - currentY (positive = moved up).
 * Upward velocity     = (previousY - currentY) / deltaTimeSeconds (positive = moving up).
 */
class CleanStrategy @Inject constructor(
    private val positionCalculator: IPositionCalculator,
    private val logger: Logger
) : ExerciseStrategy {

    override val exerciseType = ExerciseType.CLEAN

    private val criteriaRef = AtomicReference(ExerciseCriteria(
        minDescentDepth = ExerciseThresholds.Clean.MIN_PULL_HEIGHT,
        returnTolerance = ExerciseThresholds.Clean.RETURN_TOLERANCE,
        minVelocity = ExerciseThresholds.Clean.MIN_VELOCITY,
        targetBodyParts = listOf(
            PoseResult.LEFT_WRIST,
            PoseResult.RIGHT_WRIST,
            PoseResult.LEFT_ELBOW,
            PoseResult.RIGHT_ELBOW,
            PoseResult.LEFT_SHOULDER,
            PoseResult.RIGHT_SHOULDER,
            PoseResult.LEFT_HIP,
            PoseResult.RIGHT_HIP,
            PoseResult.LEFT_KNEE,
            PoseResult.RIGHT_KNEE,
            PoseResult.LEFT_ANKLE,
            PoseResult.RIGHT_ANKLE
        )
    ))

    companion object {
        private const val TAG = "CleanStrategy"

        /**
         * A rep counts only with the wrists less than this far below the shoulder landmark (m): the
         * bar is in the rack. A real rack is 5-15 cm below, a low-elbow (fingertip) catch 15-25 cm;
         * arms hanging without the bar are 55-65 cm. 0.38 leaves about 13 cm on the rack side and
         * 17 cm on the hanging side. Relative, in one frame, so the camera height cancels; the metres
         * still come from the measured body scale, so a wrong scale moves the line. A ratio of the
         * torso length would be the scale-free form (follow-up).
         */
        private const val RACK_MAX_BELOW_SHOULDERS = 0.38f

        /** At lockout, wrists this much further below the shoulders than the rack (m) mean the bar left it. */
        private const val RACK_LEFT_MARGIN = 0.10f

        /**
         * Bar dropped: the wrists are at least this far below the hips (m). A rack is never there,
         * a bar on the floor or hanging at the knees always is. Wrists are the average of both sides,
         * so a single stray wrist at the hip or the knee cannot get there from a rack.
         */
        private const val BAR_DROPPED_BELOW_HIPS = 0.15f

        /**
         * Bar dropped: the elbows, when tracked, are at least this far below the shoulders (m); a rack
         * keeps them within about 20 cm.
         */
        private const val BAR_DROPPED_ELBOWS_BELOW_SHOULDERS = 0.20f
    }

    override fun detectPhase(
        poseResult: PoseResult,
        calibrationData: CalibrationData,
        currentState: ExercisePhaseState
    ): PhaseTransitionResult {
        val bodyPositions = positionCalculator.getBodyPartPositions(poseResult)
        if (bodyPositions == null) {
            return PhaseTransitionResult(
                newState = currentState,
                repCompleted = false,
                debugInfo = "No body positions detected"
            )
        }

        // Convert tracked positions to meters
        val currentWristsY = bodyPositions.wristsY?.let {
            positionCalculator.pixelsToMeters(it, poseResult, calibrationData)
        }
        val currentWristsX = bodyPositions.wristsX?.let {
            positionCalculator.pixelsToMeters(it, poseResult, calibrationData)
        }
        val currentHipsY = bodyPositions.hipsY?.let {
            positionCalculator.pixelsToMeters(it, poseResult, calibrationData)
        }
        val currentShouldersY = bodyPositions.shouldersY?.let {
            positionCalculator.pixelsToMeters(it, poseResult, calibrationData)
        }
        val currentKneesY = bodyPositions.kneesY?.let {
            positionCalculator.pixelsToMeters(it, poseResult, calibrationData)
        }
        val currentHipsX = bodyPositions.hipsX?.let {
            positionCalculator.pixelsToMeters(it, poseResult, calibrationData)
        }
        val currentAnklesY = bodyPositions.anklesY?.let {
            positionCalculator.pixelsToMeters(it, poseResult, calibrationData)
        }
        val currentAnklesX = bodyPositions.anklesX?.let {
            positionCalculator.pixelsToMeters(it, poseResult, calibrationData)
        }
        val currentElbowsY = bodyPositions.elbowsY?.let {
            positionCalculator.pixelsToMeters(it, poseResult, calibrationData)
        }

        // Update state with all current positions
        val updatedState = currentState
            .withCurrentPositions(
                headY = bodyPositions.headY?.let { positionCalculator.pixelsToMeters(it, poseResult, calibrationData) },
                shouldersY = currentShouldersY,
                hipsY = currentHipsY,
                kneesY = currentKneesY,
                hipsX = currentHipsX,
                kneesX = bodyPositions.kneesX?.let { positionCalculator.pixelsToMeters(it, poseResult, calibrationData) }
            )
            .withWristPositions(currentWristsY, currentWristsX)
            .withElbowData(currentElbowsY)
            .withAnklePositions(currentAnklesY, currentAnklesX)
            .withShouldersX(bodyPositions.shouldersX?.let { positionCalculator.pixelsToMeters(it, poseResult, calibrationData) })

        // Clean phase order: IDLE -> ECCENTRIC(FIRST_PULL) -> BOTTOM(SECOND_PULL)
        //                    -> CONCENTRIC(CATCH/RECOVERY) -> TOP(LOCKOUT) -> IDLE
        return when (updatedState.currentPhase) {
            MovementPhase.IDLE ->
                detectIdleToFirstPull(updatedState, currentWristsY, currentHipsY, poseResult.timestampUs)
            MovementPhase.ECCENTRIC ->
                detectFirstPullToSecondPull(updatedState, currentWristsY, currentHipsY, poseResult.timestampUs)
            MovementPhase.BOTTOM ->
                detectSecondPullToCatch(updatedState, currentWristsY, poseResult.timestampUs)
            MovementPhase.CONCENTRIC ->
                detectBarDropped(updatedState, poseResult.timestampUs) ?: detectCatchToLockout(updatedState, poseResult)
            MovementPhase.TOP ->
                detectLockoutToIdle(updatedState, currentWristsY)
        }
    }

    /**
     * IDLE → ECCENTRIC (FIRST_PULL):
     * Set starting positions on first frame, then detect wrist rise above threshold.
     */
    private fun detectIdleToFirstPull(
        state: ExercisePhaseState,
        wristsY: Float?,
        hipsY: Float?,
        timestampUs: Long
    ): PhaseTransitionResult {
        if (wristsY == null) {
            return PhaseTransitionResult(
                newState = state,
                repCompleted = false,
                debugInfo = "No wrist position"
            )
        }

        // Initialize starting positions
        if (state.startingWristsY == null) {
            val newState = state
                .withStartingWristsY(wristsY)
                .withStartingPosition(state.currentHeadY, state.currentShouldersY, hipsY)
                .withPreviousPositions(wristsY = wristsY, hipsY = hipsY, timestamp = timestampUs)

            logger.d(TAG, "Starting positions set: wristsY=%.2f m, hipsY=${hipsY?.let { "%.2f m".format(it) } ?: "N/A"}".format(wristsY))
            return PhaseTransitionResult(
                newState = newState,
                repCompleted = false,
                debugInfo = "Starting position set"
            )
        }

        // While waiting, the floor reference follows the wrists down (larger Y) to wherever the bar
        // rests, so bending to it is no rise. With the bar in the rack it is the rack itself: a pull
        // starts below the rack, and a stray frame that ended the lockout cannot arm one.
        val shouldersY = state.currentShouldersY
        val racked = shouldersY != null && wristsY - shouldersY < RACK_MAX_BELOW_SHOULDERS
        val startingWristsY = if (racked) wristsY else maxOf(state.startingWristsY, wristsY)

        // Y decreases going up: upward displacement = startingY - currentY
        val upwardDisplacement = startingWristsY - wristsY

        if (upwardDisplacement > ExerciseThresholds.Clean.IDLE_TO_FIRST_PULL_THRESHOLD) {
            logger.d(TAG, "Phase: IDLE -> ECCENTRIC/FIRST_PULL (wrist rise: %.2f m)".format(upwardDisplacement))
            return PhaseTransitionResult(
                newState = state
                    .withCurrentPhase(MovementPhase.ECCENTRIC)
                    .withOlympicLiftData(firstPullStartTime = timestampUs / 1000)
                    .withPreviousPositions(wristsY = wristsY, hipsY = hipsY, timestamp = timestampUs),
                repCompleted = false,
                debugInfo = "First pull started: %.2f m wrist rise".format(upwardDisplacement)
            )
        }

        // Update previous positions for next-frame velocity calculation
        return PhaseTransitionResult(
            newState = state
                .withStartingWristsY(startingWristsY)
                .withPreviousPositions(wristsY = wristsY, hipsY = hipsY, timestamp = timestampUs),
            repCompleted = false,
            debugInfo = "Waiting for pull (wrist rise: %.2f m)".format(upwardDisplacement)
        )
    }

    /**
     * ECCENTRIC (FIRST_PULL) → BOTTOM (SECOND_PULL):
     * Detect explosive hip extension via hip upward velocity exceeding threshold.
     */
    private fun detectFirstPullToSecondPull(
        state: ExercisePhaseState,
        wristsY: Float?,
        hipsY: Float?,
        timestampUs: Long
    ): PhaseTransitionResult {
        if (hipsY == null) {
            return PhaseTransitionResult(
                newState = state,
                repCompleted = false,
                debugInfo = "No hip position"
            )
        }

        val previousHipsY = state.previousHipsY
        val previousTimestamp = state.previousTimestamp

        // Calculate hip upward velocity if we have previous frame data
        val hipVelocity = if (previousHipsY != null && previousTimestamp != null) {
            val deltaTimeSeconds = (timestampUs - previousTimestamp) / 1_000_000f
            if (deltaTimeSeconds > 0f) {
                // Upward velocity: positive when hips move up (Y decreases)
                (previousHipsY - hipsY) / deltaTimeSeconds
            } else null
        } else null

        logger.d(TAG, "FIRST_PULL: hipVelocity=${hipVelocity?.let { "%.2f m/s".format(it) } ?: "N/A"}")

        // Update previous positions for velocity tracking. The wrist position
        // must be refreshed here too: withPreviousPositions keeps the stored
        // value for any argument left out, so omitting it would carry the
        // floor-level wrist Y from IDLE through the whole first pull. The first
        // SECOND_PULL frame would then divide the entire pull displacement by a
        // single frame interval and report a catch reversal of several m/s.
        val updatedState = state.withPreviousPositions(
            wristsY = wristsY ?: state.previousWristsY,
            hipsY = hipsY,
            timestamp = timestampUs
        )

        if (hipVelocity == null || hipVelocity <= ExerciseThresholds.Clean.FIRST_TO_SECOND_PULL_HIP_VELOCITY) {
            backAtStart(updatedState, wristsY)?.let { return it }
        }

        if (hipVelocity != null && hipVelocity > ExerciseThresholds.Clean.FIRST_TO_SECOND_PULL_HIP_VELOCITY) {
            logger.d(TAG, "Phase: ECCENTRIC/FIRST_PULL -> BOTTOM/SECOND_PULL (hipVelocity: %.2f m/s)".format(hipVelocity))
            return PhaseTransitionResult(
                newState = updatedState
                    .withCurrentPhase(MovementPhase.BOTTOM)
                    .withOlympicLiftData(
                        firstPullStartTime = state.firstPullStartTime,
                        secondPullStartTime = timestampUs / 1000
                    ),
                repCompleted = false,
                debugInfo = "Second pull started: hipVelocity=%.2f m/s".format(hipVelocity)
            )
        }

        return PhaseTransitionResult(
            newState = updatedState,
            repCompleted = false,
            debugInfo = "First pull in progress"
        )
    }

    /**
     * ECCENTRIC or BOTTOM (the pull) → IDLE when the wrists are back down at the start (within half
     * the rise that armed the pull), else null: the lifter stood up without lifting, or after a drop,
     * or noise armed the pull, and the hands are back at the bar. Half the arming rise keeps a real
     * pull from bouncing back to waiting.
     */
    private fun backAtStart(state: ExercisePhaseState, wristsY: Float?): PhaseTransitionResult? {
        val startingWristsY = state.startingWristsY
        val back = wristsY != null && startingWristsY != null &&
            startingWristsY - wristsY < ExerciseThresholds.Clean.IDLE_TO_FIRST_PULL_THRESHOLD / 2
        if (!back) return null
        logger.d(TAG, "Phase: pull -> IDLE (wrists back at the start)")
        return PhaseTransitionResult(
            newState = state.withCurrentPhase(MovementPhase.IDLE).withOlympicLiftData(firstPullStartTime = null),
            repCompleted = false,
            debugInfo = "Back at the start, waiting for the pull"
        )
    }

    /**
     * BOTTOM (SECOND_PULL) → CONCENTRIC (CATCH/RECOVERY):
     * Detect wrist velocity reversal (bar decelerates as lifter drops under it).
     * Also track peak pull velocity during the second pull phase.
     */
    private fun detectSecondPullToCatch(
        state: ExercisePhaseState,
        wristsY: Float?,
        timestampUs: Long
    ): PhaseTransitionResult {
        if (wristsY == null) {
            return PhaseTransitionResult(
                newState = state,
                repCompleted = false,
                debugInfo = "No wrist position"
            )
        }

        val previousWristsY = state.previousWristsY
        val previousTimestamp = state.previousTimestamp

        // Wrist velocity, upward-positive — the same convention hip velocity uses
        // above. Image Y grows downward, so a rising wrist means wristsY decreased.
        val wristVelocity = if (previousWristsY != null && previousTimestamp != null) {
            val deltaTimeSeconds = (timestampUs - previousTimestamp) / 1_000_000f
            if (deltaTimeSeconds > 0f) {
                (previousWristsY - wristsY) / deltaTimeSeconds
            } else null
        } else null

        // Peak pull velocity = fastest upward move = largest positive value.
        val currentPeakPullVelocity = state.peakPullVelocity
        val updatedPeakPullVelocity = if (wristVelocity != null) {
            if (currentPeakPullVelocity == null || wristVelocity > currentPeakPullVelocity) {
                wristVelocity
            } else currentPeakPullVelocity
        } else currentPeakPullVelocity

        val updatedState = state
            .withPreviousPositions(wristsY = wristsY, timestamp = timestampUs)
            .withOlympicLiftData(
                peakPullVelocity = updatedPeakPullVelocity,
                firstPullStartTime = state.firstPullStartTime,
                secondPullStartTime = state.secondPullStartTime
            )

        logger.d(TAG, "SECOND_PULL: wristVelocity=${wristVelocity?.let { "%.2f m/s".format(it) } ?: "N/A"}, peakPull=${updatedPeakPullVelocity?.let { "%.2f m/s".format(it) } ?: "N/A"}")

        // Catch detected when the bar stops rising and reverses downward: with the
        // upward-positive convention that is the velocity dropping below
        // CATCH_WRIST_VELOCITY (-0.2 m/s, i.e. descending at 0.2 m/s).
        if (isCatch(wristVelocity, state)) {
            logger.d(TAG, "Phase: BOTTOM/SECOND_PULL -> CONCENTRIC/CATCH (wristVelocity: %.2f m/s)".format(wristVelocity))
            return PhaseTransitionResult(
                newState = updatedState
                    .withCurrentPhase(MovementPhase.CONCENTRIC)
                    .withOlympicLiftData(
                        peakPullVelocity = updatedPeakPullVelocity,
                        catchPosition = wristsY,
                        firstPullStartTime = state.firstPullStartTime,
                        secondPullStartTime = state.secondPullStartTime,
                        catchTime = timestampUs / 1000
                    ),
                repCompleted = false,
                debugInfo = "Catch initiated: wristVelocity=%.2f m/s".format(wristVelocity)
            )
        }

        backAtStart(updatedState, wristsY)?.let { return it }

        return PhaseTransitionResult(
            newState = updatedState,
            repCompleted = false,
            debugInfo = "Second pull in progress"
        )
    }

    /**
     * The bar reverses downward (below CATCH_WRIST_VELOCITY, upward-positive) with the bar in the
     * rack: a reversal lower down is noise in the pull, not the catch.
     */
    private fun isCatch(wristVelocity: Float?, state: ExercisePhaseState): Boolean =
        wristVelocity != null && wristVelocity < ExerciseThresholds.Clean.CATCH_WRIST_VELOCITY && isRacked(state)

    /** True once SETTLE_MS have passed since the catch began (no catch time counts as settled). */
    private fun catchSettled(state: ExercisePhaseState, timestampUs: Long): Boolean =
        state.catchTime?.let { timestampUs / 1000 - it >= ExerciseThresholds.Catch.SETTLE_MS } ?: true

    /**
     * CONCENTRIC (CATCH/RECOVERY) → IDLE when the bar was dropped, else null.
     * After the settle time the wrists (and the elbows, when tracked) are well below the hips
     * and shoulders, which a rack never is. The attempt ends without a rep. The start is seeded
     * again from the next IDLE frames, so the floor is where the bar now lies; standing up from
     * the bar can still read as a pull, but no rep counts without the rack (see isRacked).
     */
    private fun detectBarDropped(state: ExercisePhaseState, timestampUs: Long): PhaseTransitionResult? {
        if (!isBarDropped(state, timestampUs)) return null
        logger.d(TAG, "Phase: CONCENTRIC -> IDLE (bar dropped)")
        return PhaseTransitionResult(
            newState = state
                .withCurrentPhase(MovementPhase.IDLE)
                .withOlympicLiftData(
                    peakPullVelocity = null,
                    catchPosition = null,
                    firstPullStartTime = null,
                    secondPullStartTime = null,
                    catchTime = null
                )
                .withStartingWristsY(null)
                .withStartingPosition(null, null, null)
                .withPreviousPositions(wristsY = null, hipsY = null, timestamp = null),
            repCompleted = false,
            debugInfo = "Bar dropped at the catch"
        )
    }

    private fun isBarDropped(state: ExercisePhaseState, timestampUs: Long): Boolean {
        val wristsY = state.currentWristsY
        val shouldersY = state.currentShouldersY
        val hipsY = state.currentHipsY
        if (wristsY == null || shouldersY == null || hipsY == null) return false
        val elbowsLow = state.currentElbowsY?.let { it - shouldersY >= BAR_DROPPED_ELBOWS_BELOW_SHOULDERS } ?: false
        return catchSettled(state, timestampUs) && elbowsLow && wristsY - hipsY >= BAR_DROPPED_BELOW_HIPS
    }

    /**
     * At lockout, the bar has left the rack: lowered to the hang, the blocks or the floor. Waiting
     * then follows the wrists down to wherever the bar rests, so the next pull starts from there.
     */
    private fun leftRack(state: ExercisePhaseState, wristsY: Float): Boolean {
        val shouldersY = state.currentShouldersY ?: return false
        // Tracked elbows must have left the rack too, so a stray pair of wrist frames does not end it.
        val elbowsOut = state.currentElbowsY?.let { it - shouldersY >= BAR_DROPPED_ELBOWS_BELOW_SHOULDERS } ?: true
        return elbowsOut && wristsY - shouldersY > RACK_MAX_BELOW_SHOULDERS + RACK_LEFT_MARGIN
    }

    /** Bar in the rack: the wrists are near the shoulders (a missing value passes). */
    private fun isRacked(state: ExercisePhaseState): Boolean {
        val wristsY = state.currentWristsY
        val shouldersY = state.currentShouldersY
        return wristsY == null || shouldersY == null || wristsY - shouldersY < RACK_MAX_BELOW_SHOULDERS
    }

    /**
     * CONCENTRIC (CATCH/RECOVERY) → TOP (LOCKOUT):
     * Detect full recovery to standing: hip angle >= 170° (lifter standing tall with bar in front rack).
     * Rep is counted here.
     */
    private fun detectCatchToLockout(
        state: ExercisePhaseState,
        poseResult: PoseResult
    ): PhaseTransitionResult {
        val hipAngle = calculateHipAngle(poseResult)
        val kneeAngle = calculateKneeAngle(poseResult)

        logger.d(TAG, "CATCH/RECOVERY: hipAngle=${hipAngle?.let { "%.1f°".format(it) } ?: "N/A"}, kneeAngle=${kneeAngle?.let { "%.1f°".format(it) } ?: "N/A"}")

        // If we can't compute angles, allow recovery based on hips returning near starting height
        val recoveryAchieved = if (hipAngle == null && kneeAngle == null) {
            val startingHipsY = state.startingHipsY
            val currentHipsY = state.currentHipsY
            if (startingHipsY != null && currentHipsY != null) {
                // Standing hips should be significantly higher (lower Y) than clean starting position
                // Use hips returning to within RECOVERY_HIP_THRESHOLD of starting Y
                abs(currentHipsY - startingHipsY) <= ExerciseThresholds.Clean.RECOVERY_HIP_THRESHOLD
            } else {
                // Cannot determine — allow by default
                true
            }
        } else {
            val hipOk = hipAngle == null || hipAngle >= ExerciseThresholds.Deadlift.LOCKOUT_HIP_ANGLE
            val kneeOk = kneeAngle == null || kneeAngle >= ExerciseThresholds.Deadlift.LOCKOUT_KNEE_ANGLE
            hipOk && kneeOk
        }

        // Still extended from the pull is not yet a recovery: wait for any re-bend to show.
        val settled = catchSettled(state, poseResult.timestampUs)

        if (recoveryAchieved && settled && isRacked(state)) {
            logger.d(TAG, "Phase: CONCENTRIC/CATCH -> TOP/LOCKOUT (rep completed)")
            return PhaseTransitionResult(
                newState = state.withCurrentPhase(MovementPhase.TOP),
                repCompleted = true,
                debugInfo = "Rep completed (recovery): hip=%.1f°".format(hipAngle ?: 0f)
            )
        }

        return PhaseTransitionResult(
            newState = state,
            repCompleted = false,
            debugInfo = "Recovery in progress"
        )
    }

    /**
     * TOP (LOCKOUT) → IDLE:
     * Detect bar being lowered back to floor (wrists dropping significantly from catch position).
     * Reset Olympic lift state fields for next rep.
     */
    private fun detectLockoutToIdle(
        state: ExercisePhaseState,
        wristsY: Float?
    ): PhaseTransitionResult {
        if (wristsY == null) {
            return PhaseTransitionResult(
                newState = state,
                repCompleted = false,
                debugInfo = "No wrist position at lockout"
            )
        }

        // Wrists returning to near starting (floor) position, or the bar lowered out of the rack
        val startingWristsY = state.startingWristsY
        val backOnFloor = startingWristsY != null &&
            abs(wristsY - startingWristsY) <= criteriaRef.get().returnTolerance.value
        if (backOnFloor || leftRack(state, wristsY)) {
            logger.d(TAG, "Phase: TOP/LOCKOUT -> IDLE (bar lowered)")
            return PhaseTransitionResult(
                newState = state
                    .withCurrentPhase(MovementPhase.IDLE)
                    .withOlympicLiftData(
                        peakPullVelocity = null,
                        catchPosition = null,
                        firstPullStartTime = null,
                        secondPullStartTime = null,
                        catchTime = null
                    )
                    // The start is where the bar is now; waiting follows it down to where it rests.
                    .withStartingWristsY(wristsY)
                    .withPreviousPositions(wristsY = null, hipsY = null, timestamp = null),
                repCompleted = false,
                debugInfo = "Bar lowered, ready for next rep"
            )
        }

        return PhaseTransitionResult(
            newState = state,
            repCompleted = false,
            debugInfo = "At lockout (front rack)"
        )
    }

    private fun nearSide(poseResult: PoseResult, left: List<Int>, right: List<Int>): List<PoseKeypoint>? =
        nearSideLandmarks(poseResult, left, right, ExerciseThresholds.SquatForm.MIN_JOINT_VISIBILITY)

    /** Near-side wrist, or null if neither wrist is visible. */
    private fun nearWrist(poseResult: PoseResult): PoseKeypoint? =
        nearSide(poseResult, left = listOf(PoseResult.LEFT_WRIST), right = listOf(PoseResult.RIGHT_WRIST))?.first()

    /**
     * Calculate hip angle: shoulder-hip-knee.
     * 180° = fully extended (standing tall), smaller = more bent.
     */
    private fun calculateHipAngle(poseResult: PoseResult): Float? = nearSideAngle(
        poseResult,
        left = listOf(PoseResult.LEFT_SHOULDER, PoseResult.LEFT_HIP, PoseResult.LEFT_KNEE),
        right = listOf(PoseResult.RIGHT_SHOULDER, PoseResult.RIGHT_HIP, PoseResult.RIGHT_KNEE)
    )

    /**
     * Calculate knee angle: hip-knee-ankle.
     * 180° = fully extended, smaller = more bent.
     */
    private fun calculateKneeAngle(poseResult: PoseResult): Float? = nearSideAngle(
        poseResult,
        left = listOf(PoseResult.LEFT_HIP, PoseResult.LEFT_KNEE, PoseResult.LEFT_ANKLE),
        right = listOf(PoseResult.RIGHT_HIP, PoseResult.RIGHT_KNEE, PoseResult.RIGHT_ANKLE)
    )

    /**
     * Calculate elbow angle: shoulder-elbow-wrist.
     * 180° = fully straight, smaller = bent.
     */
    private fun calculateElbowAngle(poseResult: PoseResult): Float? = nearSideAngle(
        poseResult,
        left = listOf(PoseResult.LEFT_SHOULDER, PoseResult.LEFT_ELBOW, PoseResult.LEFT_WRIST),
        right = listOf(PoseResult.RIGHT_SHOULDER, PoseResult.RIGHT_ELBOW, PoseResult.RIGHT_WRIST)
    )

    override fun calculateMetrics(
        poseResult: PoseResult,
        velocityData: VelocityData,
        weight: Kilograms
    ): ExerciseMetrics {
        val peakVelocity = velocityData.instantaneous.abs()
        val force = weight.value * 9.81f
        val avgPower = Watts(force * velocityData.average.abs().value)
        val peakPower = Watts(force * peakVelocity.value)
        val displacement = velocityData.position
        val work = Joules(force * displacement.value)

        return ExerciseMetrics(
            displacement = displacement,
            peakVelocity = peakVelocity,
            avgPower = avgPower,
            peakPower = peakPower,
            work = work
        )
    }

    override fun validateForm(
        poseResult: PoseResult,
        calibrationData: CalibrationData,
        currentState: ExercisePhaseState?,
        phase: MovementPhase?
    ): FormValidationResult {
        val issues = mutableListOf<FormIssue>()

        // ECCENTRIC = first pull: arms must stay straight until the bar passes the
        // knees. In the second pull (BOTTOM) they bend by design to pull under.
        if (phase == MovementPhase.ECCENTRIC) checkEarlyArmBend(poseResult)?.let { issues.add(it) }
        // CONCENTRIC = catch/recovery, the bar is in the front rack.
        if (phase == MovementPhase.CONCENTRIC) checkElbowDrop(poseResult)?.let { issues.add(it) }

        return FormValidationResult(
            isValid = issues.none { it.severity == Severity.CRITICAL },
            issues = issues
        )
    }

    override fun validateRep(
        frames: List<RepFrame>,
        calibrationData: CalibrationData,
        currentState: ExercisePhaseState?
    ): List<FormIssue> = listOfNotNull(
        checkBarCrash(frames, calibrationData),
        checkForwardJump(frames, calibrationData)
    )

    override fun classifyCatch(frames: List<RepFrame>, calibrationData: CalibrationData): CatchType? =
        classifyCatch(frames, positionCalculator, calibrationData)

    /**
     * Check for early arm bend during the first pull.
     * Arms should remain straight until the bar passes the knees.
     * Elbow angle < EARLY_ARM_BEND_ANGLE = premature bending → WARNING.
     */
    private fun checkEarlyArmBend(poseResult: PoseResult): FormIssue? {
        val elbowAngle = calculateElbowAngle(poseResult) ?: return null

        return if (elbowAngle < ExerciseThresholds.Clean.EARLY_ARM_BEND_ANGLE) {
            FormIssue(
                kind = FormIssue.EARLY_ARM_BEND,
                severity = Severity.WARNING,
                message = "Early arm bend detected (elbow: %.0f°)".format(elbowAngle),
                suggestion = "Keep arms straight during the first pull until the bar passes your knees",
                value = elbowAngle
            )
        } else null
    }

    /**
     * Check for bar crash at catch: the bar falling onto the lifter instead of
     * being met in the rack. Fastest downward wrist speed, in m/s, over any span
     * of at least BAR_CRASH_WINDOW_MS ending in a catch (CONCENTRIC) frame, on
     * the median-filtered wrist height. Time-based, so it holds at any fps.
     */
    private fun checkBarCrash(
        frames: List<RepFrame>,
        calibrationData: CalibrationData
    ): FormIssue? {
        // Median-filtered over time so a one-frame landmark jump is not a fall.
        val smoothed = rollingMedianOrNull(
            frames.map { it.pose.timestampUs },
            frames.map { nearWrist(it.pose)?.y },
            ExerciseThresholds.Clean.BAR_CRASH_SMOOTH_MS
        )
        val samples = frames.indices.mapNotNull { i ->
            smoothed[i]?.let { Triple(frames[i].pose, frames[i].phase, it) }
        }
        var anchor = -1
        var fastest = 0f
        for (i in samples.indices) {
            val (pose, phase, y) = samples[i]
            // The newest sample at least BAR_CRASH_WINDOW_MS back anchors the span.
            while (anchor + 1 < i && pose.timestamp - samples[anchor + 1].first.timestamp >= ExerciseThresholds.Clean.BAR_CRASH_WINDOW_MS) anchor++
            if (anchor < 0 || phase != MovementPhase.CONCENTRIC) continue
            val (anchorPose, _, anchorY) = samples[anchor]
            val spanMs = pose.timestamp - anchorPose.timestamp
            // Y grows downward: a falling bar has y increasing.
            val drop = positionCalculator.pixelsToMeters(y - anchorY, pose, calibrationData)
            fastest = maxOf(fastest, drop / (spanMs / 1000f))
        }

        return if (fastest > ExerciseThresholds.Clean.BAR_CRASH_VELOCITY) {
            FormIssue(
                kind = FormIssue.BAR_CRASH,
                severity = Severity.WARNING,
                message = "Bar crash detected at catch (%.1f m/s)".format(fastest),
                suggestion = "Meet the bar actively — pull yourself under it and receive it in a solid front rack",
                value = fastest
            )
        } else null
    }

    /**
     * Check for forward jump — feet should land where they started. Largest
     * horizontal near-side ankle displacement from its position at the start
     * of the rep → INFO.
     */
    private fun checkForwardJump(
        frames: List<RepFrame>,
        calibrationData: CalibrationData
    ): FormIssue? {
        fun ankleX(pose: PoseResult): Float? =
            nearSide(pose, left = listOf(PoseResult.LEFT_ANKLE), right = listOf(PoseResult.RIGHT_ANKLE))
                ?.first()?.x?.let { it * pose.aspectScaleX }

        val start = frames.firstNotNullOfOrNull { (pose, _) -> ankleX(pose) } ?: return null
        val displacement = frames.maxOfOrNull { (pose, _) ->
            ankleX(pose)?.let { positionCalculator.pixelsToMeters(abs(it - start), pose, calibrationData) } ?: 0f
        } ?: return null

        return if (displacement > ExerciseThresholds.Clean.FORWARD_JUMP_MAX) {
            FormIssue(
                kind = FormIssue.FORWARD_JUMP,
                severity = Severity.INFO,
                message = "Forward jump detected (%.0f cm)".format(displacement * 100),
                suggestion = "Keep feet planted; drive straight up rather than forward",
                value = displacement * 100
            )
        } else null
    }

    /**
     * Check for elbow drop in the front rack.
     * In a correct front rack, elbows should be at or above wrist level.
     * Near-side elbow lower than the wrist (larger Y, since Y grows downward) → WARNING.
     */
    private fun checkElbowDrop(poseResult: PoseResult): FormIssue? {
        val (elbow, wrist) = nearSide(
            poseResult,
            left = listOf(PoseResult.LEFT_ELBOW, PoseResult.LEFT_WRIST),
            right = listOf(PoseResult.RIGHT_ELBOW, PoseResult.RIGHT_WRIST)
        ) ?: return null

        return if (elbow.y > wrist.y) {
            FormIssue(
                kind = FormIssue.ELBOW_DROP,
                severity = Severity.WARNING,
                message = "Elbows dropping below wrists in front rack",
                suggestion = "Drive elbows up and forward to secure the bar in a high front rack position"
            )
        } else null
    }

    override fun getRequiredLandmarks(): List<Int> = criteriaRef.get().targetBodyParts

    override fun getCriteria(): ExerciseCriteria = criteriaRef.get()
}
