package com.liftr.ui.screens.workout

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the workout screen opens the camera again, and when it leaves it open. */
class CameraBindingGateTest {

    private val gate = CameraBindingGate()
    private val squat = CameraBinding(
        target = "view" to "owner",
        recordingMode = true,
        repCounterEnabled = false,
        preferHighSpeed = false,
        failedRecordings = 0
    )

    @Test
    fun `the first binding of the screen is made`() {
        assertFalse(gate.hasBound)
        assertTrue(gate.shouldBind(squat, isVideoRecording = false))
        assertTrue(gate.hasBound)
    }

    @Test
    fun `a set that ends leaves the camera open`() {
        gate.shouldBind(squat, isVideoRecording = false)

        assertFalse("recording", gate.shouldBind(squat, isVideoRecording = true))
        assertFalse("the set ended", gate.shouldBind(squat, isVideoRecording = false))
    }

    @Test
    fun `every change of the binding opens the camera again, once`() {
        gate.shouldBind(squat, isVideoRecording = false)

        listOf(
            squat.copy(preferHighSpeed = true),
            squat.copy(repCounterEnabled = true),
            squat.copy(recordingMode = false),
            squat.copy(target = "new view" to "owner"),
            squat.copy(failedRecordings = 1)
        ).forEach { changed ->
            assertTrue("$changed", gate.shouldBind(changed, isVideoRecording = false))
            assertFalse("again $changed", gate.shouldBind(changed, isVideoRecording = false))
        }
    }

    @Test
    fun `a change during a recording waits for its end`() {
        gate.shouldBind(squat, isVideoRecording = false)
        val withCounter = squat.copy(repCounterEnabled = true)

        assertFalse("never over a recording", gate.shouldBind(withCounter, isVideoRecording = true))
        assertTrue("applied at its end", gate.shouldBind(withCounter, isVideoRecording = false))
    }

    @Test
    fun `a change taken back during a recording changes nothing`() {
        gate.shouldBind(squat, isVideoRecording = false)
        gate.shouldBind(squat.copy(repCounterEnabled = true), isVideoRecording = true)

        assertFalse(gate.shouldBind(squat, isVideoRecording = false))
    }
}
