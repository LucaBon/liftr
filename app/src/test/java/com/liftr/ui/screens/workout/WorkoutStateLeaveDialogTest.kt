package com.liftr.ui.screens.workout

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkoutStateLeaveDialogTest {

    @Test
    fun `nothing to lose closes the dialog`() {
        assertEquals(LeaveDialog.NONE, WorkoutState().leaveDialog)
    }

    @Test
    fun `completed sets alone ask to save`() {
        assertEquals(LeaveDialog.SAVE, WorkoutState(completedSetCount = 3).leaveDialog)
    }

    @Test
    fun `analyses in flight ask to wait, ahead of saving`() {
        val state = WorkoutState(completedSetCount = 3, analysesInFlight = 2)
        assertEquals(LeaveDialog.WAIT_FOR_ANALYSIS, state.leaveDialog)
    }

    @Test
    fun `a recording asks to stop, ahead of everything else`() {
        val video = WorkoutState(isVideoRecording = true, completedSetCount = 3, analysesInFlight = 2)
        val live = WorkoutState(isRecording = true, completedSetCount = 3, analysesInFlight = 2)
        assertEquals(LeaveDialog.STOP_RECORDING, video.leaveDialog)
        assertEquals(LeaveDialog.STOP_RECORDING, live.leaveDialog)
    }
}
