package com.liftr.ui.screens.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.liftr.R
import com.liftr.domain.model.JumpQuality
import com.liftr.domain.model.ScoreBreakdown
import com.liftr.domain.model.SetSummary
import com.liftr.ui.common.catchCountsText
import com.liftr.ui.common.label
import com.liftr.ui.components.BarPathReplayCard
import com.liftr.ui.components.ScoreBreakdownRow
import com.liftr.ui.components.common.ExpandableHeader
import com.liftr.ui.components.common.StatItem
import com.liftr.ui.components.common.StatRow
import com.liftr.ui.theme.Spacing

/** Every number behind the summary, closed until asked for. */
@Composable
fun SetSummaryDetails(summary: SetSummary, plateNotice: (@Composable () -> Unit)? = null) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        ExpandableHeader(
            title = stringResource(R.string.set_summary_details),
            detail = stringResource(
                if (plateNotice != null) R.string.set_summary_bar_estimated_hint else R.string.set_summary_details_hint
            ).takeIf { !expanded },
            expanded = expanded,
            onToggle = { expanded = !expanded }
        )
        if (!expanded) return@Column
        Column(
            modifier = Modifier.padding(top = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            plateNotice?.invoke()
            if (summary.exerciseType.isJumpExercise()) JumpDetails(summary) else LiftDetails(summary)
            if (summary.repBarPaths.isNotEmpty() && summary.exerciseType.hasBarPath()) {
                BarPathReplayCard(
                    repBarPaths = summary.repBarPaths,
                    title = stringResource(
                        if (summary.exerciseType.isJumpExercise()) R.string.center_of_mass_path_title
                        else R.string.bar_path_title
                    )
                )
            }
        }
    }
}

@Composable
private fun LiftDetails(summary: SetSummary) {
    ScoreBreakdown.of(summary.repScores.map { it.parts })?.let { ScoreBreakdownRow(it, summary.exerciseType) }
    FormIssuesSection(summary.aggregateFormIssues)
    StatRow {
        StatItem(
            label = stringResource(R.string.set_summary_avg_velocity),
            value = "%.2f m/s".format(summary.avgVelocity.value)
        )
        SlowdownItem(summary)
    }
    if (summary.repScores.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            RepScoreTable(
                scores = summary.repScores,
                exerciseType = summary.exerciseType,
                velocities = summary.repVelocities,
                bestIndex = summary.bestRepIndex,
                worstIndex = summary.worstRepIndex,
                catchTypes = summary.repCatchTypes
            )
            summary.catchCounts.takeIf { it.isNotEmpty() }?.let {
                SummaryNote("${stringResource(R.string.set_summary_catch_header)}: ${it.catchCountsText()}")
            }
        }
    }
    if (summary.hasPlateRepMetrics) PlateRepMetricsTable(summary)
}

@Composable
private fun JumpDetails(summary: SetSummary) {
    FormIssuesSection(summary.aggregateFormIssues)
    JumpHeightList(
        heights = summary.repJumpHeights,
        apexHeights = summary.repApexHeights,
        velocities = summary.repVelocities,
        powers = summary.repPeakPowers,
        suspect = { summary.jumpQuality(it) == JumpQuality.SUSPECT },
        excludedCount = summary.excludedJumpCount,
        mechanics = summary.repMechanics,
        contactTimesMs = summary.repContactTimesMs,
        rsis = summary.repReactiveStrengthIndices
    )
    StatRow {
        // The first view has the flight-time heights alone: here they come with the second measure.
        val best = summary.bestJumpHeight
        val average = summary.avgJumpHeight
        if (summary.bestApexHeight != null && best != null && average != null) {
            StatItem(stringResource(R.string.set_summary_best_jump), jumpHeights(best, summary.bestApexHeight))
            StatItem(stringResource(R.string.set_summary_avg_jump), jumpHeights(average, summary.avgApexHeight))
        }
        summary.setRsi?.let { rsi ->
            StatItem(
                label = stringResource(
                    if (summary.bestFiveMeanRsi != null) R.string.set_summary_rsi_best_five
                    else R.string.set_summary_best_rsi
                ),
                value = "%.2f".format(rsi)
            )
        }
        SlowdownItem(summary)
    }
}

@Composable
private fun SlowdownItem(summary: SetSummary) {
    StatItem(
        label = stringResource(R.string.set_summary_velocity_loss),
        value = "${(summary.velocityLossPercent * 100).toInt()}%"
    )
}

@Composable
internal fun SummaryNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
