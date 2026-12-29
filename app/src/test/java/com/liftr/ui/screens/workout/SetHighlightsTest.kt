package com.liftr.ui.screens.workout

import com.liftr.domain.model.BarPathData
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.CameraView
import com.liftr.domain.model.DriftDirection
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.FormIssue
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.Severity
import com.liftr.domain.model.aggregateFormIssues
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The best thing and the one to correct come from what was measured, or are not there. */
class SetHighlightsTest {

    private val heels = FormIssue(Severity.WARNING, "heels", "tip", FormIssue.FOOT_STABILITY)
    private val lean = FormIssue(Severity.WARNING, "lean", "tip", FormIssue.TORSO_ANGLE, value = 41f)
    private val badLean = lean.copy(severity = Severity.CRITICAL)
    private val pause = FormIssue(Severity.INFO, "pause", "", FormIssue.CHEST_PAUSE, scored = false, value = 900f)

    /** A rep with the points given for missing data: none of them may be praised. */
    private val rep = RepQualityScore(70, 15, 15, 10, 30, depthAchieved = false, formIssues = emptyList())
    private val deep = rep.copy(depthScore = 28, depthAchieved = true)

    private fun RepQualityScore.with(vararg issues: FormIssue) = copy(formIssues = issues.toList())

    private fun set(vararg reps: RepQualityScore) = SetSummary(
        exerciseType = ExerciseType.BACK_SQUAT,
        weight = Kilograms(100f),
        targetReps = RepCount(5),
        completedReps = RepCount(reps.size),
        repScores = reps.toList(),
        repVelocities = emptyList(),
        avgVelocity = MetersPerSecond(0.5f),
        peakVelocity = MetersPerSecond(0.9f),
        velocityLossPercent = 0f,
        overallScore = 70,
        bestRepIndex = reps.indices.maxByOrNull { reps[it].totalScore } ?: 0,
        worstRepIndex = reps.indices.minByOrNull { reps[it].totalScore } ?: 0,
        aggregateFormIssues = aggregateFormIssues(reps.toList())
    )

    private fun SetSummary.atSpeeds(vararg speeds: Float, loss: Float) =
        copy(repVelocities = speeds.map(::MetersPerSecond), velocityLossPercent = loss)

    @Test
    fun `nothing is praised or corrected on the points given for missing data`() {
        val summary = set(rep, rep, rep, rep)
        assertNull(summary.bestThing())
        assertNull(summary.mainFix())
        assertEquals(0, summary.otherFixes())
    }

    @Test
    fun `a depth reached in every rep is the best thing`() {
        assertEquals(SetBest.FullDepth, set(deep, deep, deep).bestThing())
    }

    @Test
    fun `a straight bar path counts only when the bar itself was followed`() {
        val straight = rep.copy(barPathScore = 19)
        val filmed = set(straight, straight)
            .copy(repBarPaths = listOf(BarPathData(1, emptyList(), 1f, 95, DriftDirection.NONE)))
        assertEquals(SetBest.StraightBarPath, filmed.copy(barTrackSource = BarTrackSource.PLATE).bestThing())
        assertNull(filmed.copy(barTrackSource = BarTrackSource.LANDMARKS).bestThing())
        assertNull(set(straight, straight).bestThing())
    }

    @Test
    fun `an even tempo takes a few reps and a lowering to judge`() {
        val even = rep.copy(tempoScore = 19)
        assertEquals(SetBest.SteadyTempo, set(even, even, even).bestThing())
        assertNull(set(even, even).bestThing())
        assertNull(set(even, even, even).copy(exerciseType = ExerciseType.CLEAN).bestThing())
    }

    @Test
    fun `form is clean only in a set known to be filmed from the side`() {
        assertEquals(SetBest.CleanForm, set(rep, rep).copy(cameraView = CameraView.SIDE).bestThing())
        assertNull(set(rep.with(heels), rep).copy(cameraView = CameraView.SIDE).bestThing())
    }

    @Test
    fun `speed is kept when every rep was measured and little was lost`() {
        val summary = set(rep, rep, rep)
        assertEquals(SetBest.SteadySpeed, summary.atSpeeds(.5f, .49f, .47f, loss = .06f).bestThing())
        assertNull(summary.atSpeeds(.5f, .4f, .3f, loss = .4f).bestThing())
        assertNull(summary.atSpeeds(0f, 0f, 0f, loss = 0f).bestThing())
    }

    @Test
    fun `otherwise the best rep is named, if it is good and better than the others`() {
        fun scored(vararg totals: Int) = set(*totals.map { rep.copy(totalScore = it) }.toTypedArray())
        assertEquals(SetBest.BestRep(2, 82), scored(60, 82).bestThing())
        assertNull(scored(50, 60).bestThing())
        assertNull(scored(82, 82).bestThing())
    }

    @Test
    fun `a front view is neither praised nor corrected`() {
        val summary = set(deep.with(lean), deep.with(lean)).copy(cameraView = CameraView.FRONT)
        assertNull(summary.bestThing())
        assertNull(summary.mainFix())
        assertEquals(0, summary.otherFixes())
    }

    @Test
    fun `a missed depth comes before a warning, and the warning is counted`() {
        val summary = set(deep, rep.copy(depthScore = 12).with(lean), rep.copy(depthScore = 9))
        assertEquals(SetFix.Depth(listOf(2, 3)), summary.mainFix())
        assertEquals(1, summary.otherFixes())
    }

    @Test
    fun `a mistake that can hurt comes before a missed depth`() {
        val summary = set(deep, rep.copy(depthScore = 12).with(badLean, heels))
        assertEquals(SetFix.Form(badLean, listOf(2)), summary.mainFix())
        assertEquals("heels and depth", 2, summary.otherFixes())
    }

    @Test
    fun `of two warnings the most repeated is corrected first`() {
        val summary = set(deep.with(lean), deep.with(heels), deep.with(heels))
        assertEquals(SetFix.Form(heels, listOf(2, 3)), summary.mainFix())
    }

    @Test
    fun `a plain reading is nothing to correct`() {
        val summary = set(rep.with(pause), rep.with(pause)).copy(exerciseType = ExerciseType.BENCH_PRESS)
        assertNull(summary.mainFix())
        assertEquals(0, summary.otherFixes())
    }
}
