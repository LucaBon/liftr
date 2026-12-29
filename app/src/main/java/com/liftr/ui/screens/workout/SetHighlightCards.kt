package com.liftr.ui.screens.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.Severity
import com.liftr.ui.common.displayMessage
import com.liftr.ui.common.displaySuggestion
import com.liftr.ui.theme.Spacing

/** The best thing of the set and the one to correct, each only when there is one. */
@Composable
fun SetHighlightCards(summary: SetSummary, modifier: Modifier = Modifier) {
    val best = summary.bestThing()
    val fix = summary.mainFix()
    if (best == null && fix == null) return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        best?.let {
            HighlightCard(
                icon = Icons.Default.ThumbUp,
                tint = MaterialTheme.colorScheme.primary,
                title = stringResource(R.string.set_best_title),
                text = it.text(summary)
            )
        }
        fix?.let {
            HighlightCard(
                icon = Icons.Default.ArrowUpward,
                tint = if (it.isCritical) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                title = stringResource(R.string.set_fix_title),
                text = pluralStringResource(
                    R.plurals.set_summary_issue_reps,
                    it.reps.size,
                    it.message(summary.exerciseType),
                    it.reps.joinToString(", ")
                ),
                tip = it.tip(summary.exerciseType),
                footer = summary.otherFixes().takeIf { others -> others > 0 }
                    ?.let { others -> pluralStringResource(R.plurals.set_fix_others, others, others) }
            )
        }
    }
}

private val SetFix.isCritical: Boolean get() = this is SetFix.Form && issue.severity == Severity.CRITICAL

@Composable
private fun SetBest.text(summary: SetSummary): String {
    val reps = summary.repScores.size
    return when (this) {
        SetBest.FullDepth -> pluralStringResource(
            if (summary.exerciseType == ExerciseType.DEADLIFT) R.plurals.set_best_lockout else R.plurals.set_best_depth,
            reps,
            reps
        )
        SetBest.StraightBarPath -> stringResource(R.string.set_best_bar_path)
        SetBest.SteadyTempo -> stringResource(R.string.set_best_tempo)
        SetBest.CleanForm -> stringResource(R.string.set_best_form)
        SetBest.SteadySpeed -> stringResource(R.string.set_best_speed)
        is SetBest.BestRep -> stringResource(R.string.set_best_rep, number, score)
    }
}

@Composable
private fun SetFix.message(exercise: ExerciseType): String = when (this) {
    is SetFix.Form -> issue.displayMessage()
    is SetFix.Depth -> stringResource(
        if (exercise == ExerciseType.DEADLIFT) R.string.set_fix_lockout else R.string.set_fix_depth
    )
}

@Composable
private fun SetFix.tip(exercise: ExerciseType): String = when (this) {
    is SetFix.Form -> issue.displaySuggestion()
    is SetFix.Depth -> stringResource(
        if (exercise == ExerciseType.DEADLIFT) R.string.set_fix_lockout_tip else R.string.set_fix_depth_tip
    )
}

@Composable
private fun HighlightCard(
    icon: ImageVector,
    tint: Color,
    title: String,
    text: String,
    tip: String? = null,
    footer: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(Spacing.sm + Spacing.xs)
            .semantics(mergeDescendants = true) { },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm + Spacing.xs)
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = tint
            )
            Text(text = text, style = MaterialTheme.typography.bodyMedium)
            if (tip != null) {
                Text(
                    text = stringResource(R.string.set_summary_issue_tip, tip),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (footer != null) {
                Text(
                    text = footer,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
