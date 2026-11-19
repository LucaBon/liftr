package com.liftr.ui.screens.workout

import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "height not set" banner of the workout screen's top stack. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelDefaultHeightBannerTest : WorkoutViewModelTestBase() {

    @Test
    fun `the banner shows while the stored calibration is the skip default`() {
        assertFalse(state.showDefaultHeightBanner)
        calibrationIsDefault.value = true
        idle()
        assertTrue(state.showDefaultHeightBanner)
        calibrationIsDefault.value = false
        idle()
        assertFalse(state.showDefaultHeightBanner)
    }

    @Test
    fun `the banner is hidden while a set runs or counts down`() {
        calibrationIsDefault.value = true
        idle()
        viewModel.startRecording()
        settle()
        assertTrue(state.setRunningOrStarting)
        assertFalse(state.showDefaultHeightBanner)
    }

    @Test
    fun `the banner is hidden during the countdown`() {
        calibrationIsDefault.value = true
        countdownSetting.value = 5f
        idle()
        viewModel.startRecording()
        settle()
        assertEquals(5, state.countdownSecondsLeft)
        assertFalse(state.showDefaultHeightBanner)
        viewModel.cancelCountdown()
        settle()
        assertTrue(state.showDefaultHeightBanner)
    }

    @Test
    fun `dismissing hides it for this visit and a new ViewModel shows it again`() {
        calibrationIsDefault.value = true
        idle()
        viewModel.dismissDefaultHeightBanner()
        assertFalse(state.showDefaultHeightBanner)

        // a new visit to the screen is a new ViewModel
        setup()
        calibrationIsDefault.value = true
        idle()
        assertTrue(state.showDefaultHeightBanner)
    }

    @Test
    fun `the Set height action is offered only when leaving asks nothing`() {
        calibrationIsDefault.value = true
        idle()
        assertEquals(LeaveDialog.NONE, state.leaveDialog)
        assertTrue(state.canSetHeightFromBanner)

        sessionWithOneSet()
        assertEquals(LeaveDialog.SAVE, state.leaveDialog)
        assertTrue(state.showDefaultHeightBanner)
        assertFalse(state.canSetHeightFromBanner)
    }
}
