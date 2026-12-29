package com.liftr.ui.screens.workout

import com.liftr.domain.exercise.RepQualityScorer
import com.liftr.domain.model.CameraView
import com.liftr.domain.model.FormIssue
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.Severity
import com.liftr.ui.common.texts

/** The one thing to work on in the next set. */
sealed interface SetFix {
    val reps: List<Int>

    /** The depth, or a deadlift's lockout, was missed in [reps]. */
    data class Depth(override val reps: List<Int>) : SetFix
    data class Form(val issue: FormIssue, override val reps: List<Int>) : SetFix
}

/** What [RepQualityScorer] gives a rep whose depth could not be measured. */
private const val DEPTH_POINTS_WITHOUT_DATA = 15

/**
 * The first thing to correct: a mistake that can hurt, then a missed depth, then the most serious
 * of the others, and the most repeated of those. Null when there is nothing to correct, or when
 * the set was filmed from the front.
 */
fun SetSummary.mainFix(): SetFix? {
    if (cameraView == CameraView.FRONT) return null
    val worst = fixableIssues().maxWithOrNull(compareBy({ it.issue.severity }, { it.repNumbers.size }))
        ?.let { SetFix.Form(it.issue, it.repNumbers) }
    return if (worst?.issue?.severity == Severity.CRITICAL) worst else missedDepth() ?: worst
}

/** The issues with a tip: a plain reading, such as a chest pause, has nothing to correct. */
private fun SetSummary.fixableIssues() = aggregateFormIssues.filter { aggregate ->
    val texts = aggregate.issue.texts()
    if (texts != null) texts.tipRes != null else aggregate.issue.suggestion.isNotBlank()
}

/** How many other things there are to correct besides [mainFix]. */
fun SetSummary.otherFixes(): Int = when (mainFix()) {
    null -> 0
    is SetFix.Depth -> fixableIssues().size
    is SetFix.Form -> fixableIssues().size - 1 + (if (missedDepth() != null) 1 else 0)
}

private fun SetSummary.missedDepth(): SetFix.Depth? {
    if (!exerciseType.scoresDepth()) return null
    val measured = repScores.any { it.depthAchieved || it.depthScore != DEPTH_POINTS_WITHOUT_DATA }
    val missed = repScores.indices.filter { !repScores[it].depthAchieved }.map { it + 1 }
    return if (measured && missed.isNotEmpty()) SetFix.Depth(missed) else null
}
