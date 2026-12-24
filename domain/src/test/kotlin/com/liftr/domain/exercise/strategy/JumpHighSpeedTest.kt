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

/** A 240 fps jump with what a real recording adds: landmarks that shake and toes lost from view. */
class JumpHighSpeedTest {

    private val userHeight = 1.75f
    private val basePose = PoseResultTestFixtures.createIdealFrontalPose(1080, 1920, userHeight)

    // The fixture's nose-to-toe span is 0.85 of the frame.
    private val normPerMeter = 0.85f / (ExerciseThresholds.Jump.NOSE_HEIGHT_RATIO * userHeight)

    private fun pose(frame: Int, dip: Double, rise: Double): PoseResult {
        val timeUs = Math.round(1_000_000 + frame * FRAME_US)
        val landmarks = basePose.landmarks.mapIndexed { i, lm ->
            val sunk = if (i <= PoseResult.RIGHT_HIP) dip else 0.0
            lm.copy(y = lm.y + ((sunk - rise) * normPerMeter).toFloat())
        }
        return basePose.copy(landmarks = landmarks, timestamp = timeUs / 1000, timestampUs = timeUs)
    }

    /** Stand 0.5 s, dip 20 cm in 0.3 s, push off in 0.2 s, fly for [FLIGHT_S], stand 0.5 s. */
    private fun jump(): List<PoseResult> = List(LANDING_FRAME + 120) { n ->
        val dip = when (n) {
            in 121..192 -> 0.20 * (n - 120) / 72
            in 193 until TAKEOFF_FRAME -> 0.20 * (TAKEOFF_FRAME - n) / 48
            else -> 0.0
        }
        val t = (n - TAKEOFF_FRAME + 0.35) * FRAME_US / 1e6
        val rise = if (t in 0.0..FLIGHT_S) G * t * (FLIGHT_S - t) / 2 else 0.0
        pose(n, dip, rise)
    }

    private fun jumpsIn(frames: List<PoseResult>): List<JumpData> {
        val strategy = JumpStrategy(ExerciseType.VERTICAL_JUMP, mockk<Logger>(relaxed = true))
        var state = ExercisePhaseState.initial()
        return frames.mapNotNull { frame ->
            val result = strategy.detectPhase(frame, CalibrationData.fromUserInput(userHeight * 100), state)
            state = result.newState
            result.jump.takeIf { result.repCompleted }
        }
    }

    private fun assertOneJump(message: String, frames: List<PoseResult>, tolerance: Float) {
        val jumps = jumpsIn(frames)
        assertEquals(message, 1, jumps.size)
        assertEquals(message, (G * FLIGHT_S * FLIGHT_S / 8).toFloat(), jumps.single().height.value, tolerance)
    }

    @Test
    fun `landmark jitter does not end the flight early`() {
        // Between two frames falling feet move about as much as the landmarks shake.
        for (seed in 1L..20L) {
            val random = Random(seed)
            val shaken = jump().map { frame ->
                val shake = (random.nextGaussian() * 0.005 * normPerMeter).toFloat()
                frame.copy(landmarks = frame.landmarks.map { it.copy(y = it.y + shake) })
            }
            assertOneJump("seed $seed", shaken, tolerance = 0.02f)
        }
    }

    @Test
    fun `toes lost for a few frames are read from the ankles at the height of the toes`() {
        // The ankles sit 15 cm above the toes: read as they are, they raise the floor.
        val toes = setOf(PoseResult.LEFT_FOOT_INDEX, PoseResult.RIGHT_FOOT_INDEX)
        val ankles = setOf(PoseResult.LEFT_ANKLE, PoseResult.RIGHT_ANKLE)
        for (firstLost in LANDING_FRAME - 12..LANDING_FRAME + 2) {
            val frames = jump().mapIndexed { n, frame ->
                val toeY = frame.landmarks[PoseResult.LEFT_FOOT_INDEX].y
                frame.copy(landmarks = frame.landmarks.mapIndexed { i, lm ->
                    when {
                        i in toes && n in firstLost until firstLost + 3 -> lm.copy(visibility = 0.1f)
                        i in ankles -> lm.copy(y = toeY - 0.15f * normPerMeter)
                        else -> lm
                    }
                })
            }
            assertOneJump("lost from $firstLost", frames, tolerance = 0.01f)
        }
    }

    private companion object {
        const val G = 9.81
        const val FRAME_US = 1_000_000.0 / 240
        const val FLIGHT_S = 0.5
        const val TAKEOFF_FRAME = 240
        const val LANDING_FRAME = TAKEOFF_FRAME + 120
    }
}
