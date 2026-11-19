package com.liftr.ui.screens.workout

import com.liftr.domain.model.SetSummary
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkoutStateAnalysisNoticeTest {

    private val progress = AnalysisProgress(10, 100, 0.1f, 0)
    private val result = PendingSetResult(mockk<SetSummary>(), null, false)

    @Test
    fun `nothing running and nothing unseen shows nothing`() {
        assertEquals(AnalysisNotice.NONE, WorkoutState().analysisNotice)
    }

    @Test
    fun `a running analysis with the banner not dismissed shows the banner`() {
        val state = WorkoutState(analysisProgress = progress, analysisRunIndex = 1, analysesInFlight = 1)
        assertEquals(AnalysisNotice.BANNER, state.analysisNotice)
    }

    @Test
    fun `dismissed, one still in flight, no unseen result shows the small indicator`() {
        val state = WorkoutState(
            analysisProgress = progress,
            analysisRunIndex = 1,
            analysisProgressDismissed = true,
            dismissedRunIndex = 1,
            analysesInFlight = 1
        )
        assertEquals(AnalysisNotice.INDICATOR, state.analysisNotice)
    }

    @Test
    fun `dismissed during analysis A, the service now on analysis B shows the banner`() {
        val state = WorkoutState(
            analysisProgress = progress,
            analysisRunIndex = 2,
            analysisProgressDismissed = true,
            dismissedRunIndex = 1,
            analysesInFlight = 1
        )
        assertEquals(AnalysisNotice.BANNER, state.analysisNotice)
    }

    @Test
    fun `an unseen result keeps priority over the small indicator`() {
        val state = WorkoutState(
            analysisProgress = progress,
            analysisRunIndex = 1,
            analysisProgressDismissed = true,
            dismissedRunIndex = 1,
            analysesInFlight = 1,
            pendingResults = listOf(result)
        )
        assertEquals(AnalysisNotice.RESULTS_CHIP, state.analysisNotice)
    }

    @Test
    fun `an unseen result with nothing running shows the results chip`() {
        assertEquals(AnalysisNotice.RESULTS_CHIP, WorkoutState(pendingResults = listOf(result)).analysisNotice)
    }

    @Test
    fun `work handed over but not yet reported by the service shows the indicator`() {
        assertEquals(AnalysisNotice.INDICATOR, WorkoutState(analysesInFlight = 1).analysisNotice)
    }

    @Test
    fun `a dismissal does not hide the banner once the service is on another analysis`() {
        val dismissed = WorkoutState(
            analysisProgress = progress,
            analysisRunIndex = 1,
            analysisProgressDismissed = true,
            dismissedRunIndex = 1
        )
        assertEquals(true, dismissed.analysisBannerHidden)
        assertEquals(false, dismissed.copy(analysisRunIndex = 2).analysisBannerHidden)
    }

    @Test
    fun `the indicator counts the sets in flight, or the running one plus the queue`() {
        assertEquals(3, WorkoutState(analysesInFlight = 3).analysisIndicatorCount)
        val other = WorkoutState(analysisProgress = progress.copy(queued = 2))
        assertEquals(3, other.analysisIndicatorCount)
        assertEquals(1, WorkoutState(analysisProgress = progress).analysisIndicatorCount)
    }
}
