package com.liftr.ui.screens.workout

import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The notification prompt is raised once per session, never ahead of an analysis. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelNotificationPromptTest : WorkoutViewModelTestBase() {

    @Test
    fun `the prompt is raised after the hand-over, never before it`() {
        assertFalse(state.notificationPromptDue)

        handOverSet()

        assertEquals("handed over before any answer", 1, handedOverRequests.size)
        assertEquals("not raised at hand-over time", listOf(false), promptPendingAtHandOver)
        assertEquals(1, state.analysesInFlight)
        assertTrue(state.notificationPromptDue)
    }

    @Test
    fun `once handled it is not raised again in the session`() {
        handOverSet()
        viewModel.onNotificationPermissionHandled()
        idle()
        assertFalse(state.notificationPromptDue)

        handOverSet()
        assertEquals(2, handedOverRequests.size)
        assertEquals(listOf(false, false), promptPendingAtHandOver)
        assertFalse(state.notificationPromptDue)
    }

    @Test
    fun `it is due once even when a second set is handed over before the answer`() {
        handOverSet()
        handOverSet()
        assertTrue(state.notificationPromptDue)
        viewModel.onNotificationPermissionHandled()
        idle()
        assertFalse(state.notificationPromptDue)
    }

    @Test
    fun `it is not due while a set records or counts down`() {
        handOverSet()
        assertTrue(state.notificationPromptDue)

        viewModel.startRecording()
        settle()
        assertTrue(state.setRunningOrStarting)
        assertFalse("never over a recording", state.notificationPromptDue)
    }
}
