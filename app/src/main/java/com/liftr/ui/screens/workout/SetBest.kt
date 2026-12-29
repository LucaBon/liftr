package com.liftr.ui.screens.workout

import com.liftr.domain.exercise.RepQualityScorer
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.CameraView
import com.liftr.domain.model.MovementPhase
import com.liftr.domain.model.SetSummary

/** What went best in a set. */
sealed interface SetBest {
    /** Every rep reached its depth, or a deadlift its lockout. */
    data object FullDepth : SetBest
    data object StraightBarPath : SetBest
    data object SteadyTempo : SetBest
    data object CleanForm : SetBest
    data object SteadySpeed : SetBest
    data class BestRep(val number: Int, val score: Int) : SetBest
}

/** Reps it takes to say that something was kept up through a set. */
private const val MIN_REPS_FOR_A_TREND = 3

/** Part of a component's points from which it was done well: above what missing data is given. */
private const val DONE_WELL = 0.85f

private const val STEADY_SPEED_MAX_LOSS = 0.10f

/** A rep worth pointing out: graded good or better. */
private const val GOOD_REP_SCORE = 75

/**
 * The best thing of a set, from what was measured in it; null when nothing stands out. The points
 * a component gets for missing data never count, and a front view measures too little to praise.
 */
fun SetSummary.bestThing(): SetBest? {
    if (exerciseType.isJumpExercise() || cameraView == CameraView.FRONT || repScores.isEmpty()) return null
    return when {
        exerciseType.scoresDepth() && repScores.all { it.depthAchieved } -> SetBest.FullDepth
        barPathDoneWell() -> SetBest.StraightBarPath
        tempoDoneWell() -> SetBest.SteadyTempo
        formDoneWell() -> SetBest.CleanForm
        speedKept() -> SetBest.SteadySpeed
        else -> bestRep()
    }
}

private fun List<Int>.reach(maximum: Int): Boolean = average() >= maximum * DONE_WELL

/** Not when the plate was not found: the path is then a guess from the body. */
private fun SetSummary.barPathDoneWell(): Boolean =
    exerciseType.scoresBarPath() && repBarPaths.isNotEmpty() && barTrackSource != BarTrackSource.LANDMARKS &&
        repScores.map { it.barPathScore }.reach(RepQualityScorer.MAX_BAR_PATH)

/** Only where the lowering is judged, and over enough reps to compare them. */
private fun SetSummary.tempoDoneWell(): Boolean =
    MovementPhase.ECCENTRIC in exerciseType.tempoPhases() && repScores.size >= MIN_REPS_FOR_A_TREND &&
        repScores.map { it.tempoScore }.reach(RepQualityScorer.MAX_TEMPO)

/** Mistakes can only be ruled out when the set is known to be filmed from the side. */
private fun SetSummary.formDoneWell(): Boolean =
    cameraView == CameraView.SIDE && aggregateFormIssues.none { it.issue.scored }

private fun SetSummary.speedKept(): Boolean =
    repVelocities.size >= MIN_REPS_FOR_A_TREND && repVelocities.all { it.value > 0f } &&
        velocityLossPercent <= STEADY_SPEED_MAX_LOSS

private fun SetSummary.bestRep(): SetBest? {
    val best = repScores.getOrNull(bestRepIndex) ?: return null
    val standsOut = repScores.any { it.totalScore < best.totalScore }
    return SetBest.BestRep(bestRepIndex + 1, best.totalScore)
        .takeIf { standsOut && best.totalScore >= GOOD_REP_SCORE }
}
