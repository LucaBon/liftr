package com.liftr.domain.exercise.strategy

import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.exercise.ExerciseThresholds
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.PoseResultTestFixtures
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An approach jump taken from a long stand on a floor that creeps up the image (camera sag, a slow
 * pan): the toes stay planted, but their heights leave the stance band, so the stance samples go
 * stale and must be dropped for the floor to follow.
 */
class ApproachStanceDriftTest {

    private val userHeight = 1.75f
    private val calibration = CalibrationData(
        500f, userHeight, 0.45f, AnthropometricData.getDefaultRatios(userHeight, 75f)
    )
    private val strategy = JumpStrategy(ExerciseType.APPROACH_JUMP, mockk<Logger>(relaxed = true))
    private val basePose = PoseResultTestFixtures.createIdealFrontalPose(1080, 1920, userHeight)

    // The fixture's nose-to-toe span is 0.85 of the frame; in meters it is the nose height of the athlete.
    private val normPerMeter = 0.85f / (ExerciseThresholds.Jump.NOSE_HEIGHT_RATIO * userHeight)
    private val g = 9.81f
    private val frameMs = 33L
    private val standS = 2f
    private val flightS = 0.6f
    private val expectedHeight = g * flightS * flightS / 8f

    private fun pose(timestamp: Long, riseM: Float): PoseResult = basePose.copy(
        landmarks = basePose.landmarks.map { it.copy(y = it.y - riseM * normPerMeter) },
        timestamp = timestamp,
        timestampUs = timestamp * 1000
    )

    /** Stands for [standS] while the floor creeps up at [creepMps], jumps, lands and stands 0.5 s. */
    private fun frames(creepMps: Float): List<PoseResult> {
        val jumpMs = (standS * 1000).toLong()
        val floorAtJump = creepMps * standS
        val v0 = g * flightS / 2f
        return (0L..jumpMs + (flightS * 1000).toLong() + 500L step frameMs).map { t ->
            val s = (t - jumpMs) / 1000f
            val aloft = if (s in 0f..flightS) v0 * s - g * s * s / 2f else 0f
            pose(1000 + t, if (t < jumpMs) creepMps * t / 1000f else floorAtJump + aloft)
        }
    }

    private fun jumpHeights(creepMps: Float): List<Float> {
        var state = ExercisePhaseState.initial()
        val heights = mutableListOf<Float>()
        for (frame in frames(creepMps)) {
            val result = strategy.detectPhase(frame, calibration, state)
            state = result.newState
            if (result.repCompleted) heights += result.jump!!.height.value
        }
        return heights
    }

    @Test
    fun `a floor creeping under a long stand drops the stale stance samples`() {
        // A stance sample joins the toe's stance only within TIMING_LEVEL x body span of its median:
        // about 1.5 % of the 0.85-high span, some 2.5 cm. A floor creeping at 0.1 m/s leaves that band
        // in about 0.25 s, before APPROACH_STANCE_WINDOW_MS (0.5 s) is up, so the stance samples from
        // the start of the stand are never joined by new ones and go stale (a creep below about 5 cm/s
        // stays inside the band and keeps its samples fresh). The creep is far below APPROACH_STANCE_SPEED,
        // so the toes stay planted. Dropped, the stance is rebuilt at the current floor. Kept (checked by
        // disabling the drop in JumpStrategy.followToes), the floor stays where the stand began and the
        // jump measures 0.376 m against 0.4415 m, 6.6 cm short for a 2 cm tolerance.
        assertTrue(
            "the stand must outlast the stance window",
            standS * 1000 > ExerciseThresholds.Jump.APPROACH_STANCE_WINDOW_MS
        )
        val heights = jumpHeights(creepMps = 0.1f)

        assertEquals(1, heights.size)
        assertEquals(expectedHeight, heights.single(), 0.02f)
    }

    @Test
    fun `a slowly creeping floor is measured right with or without the drop`() {
        // Guard for the test above: at a creep inside the stance band the drop is not what gives the
        // right height. If retuning TIMING_LEVEL or APPROACH_STANCE_WINDOW_MS stops the test above from
        // reaching the drop, that one can pass without the drop and the difference shows against this.
        val heights = jumpHeights(creepMps = 0.03f)

        assertEquals(1, heights.size)
        assertEquals(expectedHeight, heights.single(), 0.02f)
    }
}
