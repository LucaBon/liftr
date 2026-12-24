package com.liftr.domain.exercise.strategy

import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.exercise.ExerciseThresholds
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.JumpData
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.PoseResultTestFixtures
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

/** What happens around a jump on a phone the athlete starts and stops: walking into place, and stepping away. */
class JumpFalsePositiveTest {

    private val userHeight = 1.75f
    private val basePose = PoseResultTestFixtures.createIdealFrontalPose(1080, 1920, userHeight)

    // The fixture's nose-to-toe span is 0.85 of the frame.
    private val normPerMeter = 0.85f / (ExerciseThresholds.Jump.NOSE_HEIGHT_RATIO * userHeight)
    private val floorY = basePose.landmarks[PoseResult.LEFT_FOOT_INDEX].y

    /** The standing pose at frame [n], each landmark at the height [height] gives for its index and y. */
    private fun pose(n: Int, height: (Int, Float) -> Float): PoseResult {
        val timeUs = Math.round(1_000_000 + n * FRAME_US)
        return basePose.copy(
            landmarks = basePose.landmarks.mapIndexed { i, lm -> lm.copy(y = height(i, lm.y)) },
            timestamp = timeUs / 1000,
            timestampUs = timeUs
        )
    }

    /** Rise in meters, [frame] frames after takeoff, of a flight of [flightS]. */
    private fun rise(frame: Int, flightS: Double): Float {
        val t = (frame + 0.35) * FRAME_US / 1e6
        return if (t in 0.0..flightS) (G * t * (flightS - t) / 2).toFloat() else 0f
    }

    /** From frame [from]: 1 s standing with the landmarks shaking by 3 mm, a flight of [FLIGHT_S], 1 s standing. */
    private fun standAndJump(from: Int): List<PoseResult> {
        val random = Random(7)
        return List(150) { n ->
            val shake = (random.nextGaussian() * 0.003).toFloat()
            pose(from + n) { _, y -> y - (rise(n - 60, FLIGHT_S) + shake) * normPerMeter }
        }
    }

    /** A pose [share] times as tall as the athlete, with the toes at [toeY]. */
    private fun strayPose(n: Int, share: Float, toeY: Float) = pose(n) { _, y -> toeY + (y - floorY) * share }

    private fun jumpsIn(frames: List<PoseResult>): List<JumpData> {
        val strategy = JumpStrategy(ExerciseType.VERTICAL_JUMP, mockk<Logger>(relaxed = true))
        var state = ExercisePhaseState.initial()
        return frames.mapNotNull { frame ->
            val result = strategy.detectPhase(frame, CalibrationData.fromUserInput(userHeight * 100), state)
            state = result.newState
            result.jump.takeIf { result.repCompleted }
        }
    }

    private fun assertOnlyTheJump(frames: List<PoseResult>) {
        val jumps = jumpsIn(frames)
        assertEquals(1, jumps.size)
        assertEquals((G * FLIGHT_S * FLIGHT_S / 8).toFloat(), jumps.single().height.value, 0.02f)
    }

    @Test
    fun `a stray first pose does not size the body for the jump that follows`() {
        // Right after starting the recording the athlete fills the frame and the pose is a crumpled one.
        assertOnlyTheJump(listOf(strayPose(0, share = 0.2f, toeY = 0.72f)) + standAndJump(1))
    }

    @Test
    fun `stray poses while walking into frame are not a jump`() {
        // The crumpled pose goes up in the image for half a second, then the whole athlete is in view.
        val walkIn = List(32) { n ->
            strayPose(n, share = 0.2f, toeY = 0.72f - if (n < 3) 0f else rise(n - 3, FLIGHT_S) * normPerMeter)
        }
        assertOnlyTheJump(walkIn + standAndJump(32))
    }

    @Test
    fun `feet and head rising over still hips are not a jump`() {
        // Stepping back after the landing, straightening up as the foot lifts.
        val steps = List(80) { n ->
            pose(150 + n) { i, y ->
                val hips = i == PoseResult.LEFT_HIP || i == PoseResult.RIGHT_HIP
                if (hips) y else y - rise(n - 20, flightS = 0.28) * normPerMeter
            }
        }
        assertOnlyTheJump(standAndJump(0) + steps)
    }

    private companion object {
        const val G = 9.81
        const val FRAME_US = 1_000_000.0 / 60
        const val FLIGHT_S = 0.5
    }
}
