package com.liftr.ui.screens.workout

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.liftr.R
import com.liftr.domain.model.CatchType
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.model.SetSummary
import com.liftr.domain.value.MetersPerSecond
import com.liftr.ui.common.depthPartLabelRes
import com.liftr.ui.common.label
import com.liftr.ui.common.labelRes
import com.liftr.ui.theme.Spacing

private const val BEST_MARK = "\u2605"
private const val WORST_MARK = "\u25BC"
private const val DEPTH_MARK = "\u2713"

@Composable
fun RepScoreTable(
    scores: List<RepQualityScore>,
    exerciseType: ExerciseType,
    velocities: List<MetersPerSecond>,
    bestIndex: Int,
    worstIndex: Int,
    catchTypes: List<CatchType?> = emptyList()
) {
    val showCatch = catchTypes.any { it != null }
    // The score comes first: with long words or large text the last columns are reached by scrolling.
    val headers = listOfNotNull(
        stringResource(R.string.set_summary_rep_header),
        stringResource(R.string.set_summary_score_header),
        withSpeedUnit(R.string.set_summary_vel_header),
        stringResource(exerciseType.depthPartLabelRes).takeIf { exerciseType.scoresDepth() },
        stringResource(R.string.set_summary_bar_path_header).takeIf { exerciseType.scoresBarPath() },
        stringResource(R.string.set_summary_tempo_header),
        stringResource(R.string.set_summary_form_header),
        stringResource(R.string.set_summary_catch_header).takeIf { showCatch }
    )
    val rows = scores.mapIndexed { index, score ->
        val marker = when (index) {
            bestIndex -> " $BEST_MARK"
            worstIndex -> " $WORST_MARK"
            else -> ""
        }
        listOfNotNull(
            SummaryCell("${index + 1}"),
            // The word says what the colour does, for those who cannot tell the colours apart.
            SummaryCell(
                "${score.totalScore}$marker\n${stringResource(score.grade.labelRes)}",
                Color(score.grade.colorHex)
            ),
            SummaryCell(velocities.getOrNull(index)?.let { "%.2f".format(it.value) } ?: "-"),
            SummaryCell("${score.depthScore}" + if (score.depthAchieved) " $DEPTH_MARK" else "")
                .takeIf { exerciseType.scoresDepth() },
            SummaryCell("${score.barPathScore}").takeIf { exerciseType.scoresBarPath() },
            SummaryCell("${score.tempoScore}"),
            SummaryCell("${score.formScore}"),
            SummaryCell(catchTypes.getOrNull(index)?.label() ?: "-").takeIf { showCatch }
        )
    }
    SummaryTable(headers, rows)
    RepScoreLegend(scores, exerciseType, hasWorst = worstIndex != bestIndex)
}

/** What the marks in the table mean, for the ones that are in it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RepScoreLegend(scores: List<RepQualityScore>, exerciseType: ExerciseType, hasWorst: Boolean) {
    val depthRes = if (exerciseType == ExerciseType.DEADLIFT) R.string.set_legend_lockout else R.string.set_legend_depth
    val marks = listOfNotNull(
        "$BEST_MARK ${stringResource(R.string.set_legend_best)}",
        "$WORST_MARK ${stringResource(R.string.set_legend_worst)}".takeIf { hasWorst },
        "$DEPTH_MARK ${stringResource(depthRes)}"
            .takeIf { exerciseType.scoresDepth() && scores.any { score -> score.depthAchieved } }
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) { marks.forEach { SummaryNote(it) } }
}

/** "Average up (m/s)": the header of a column of speeds, whose cells are bare numbers. */
@Composable
internal fun withSpeedUnit(@StringRes label: Int): String =
    stringResource(R.string.speed_column_header, stringResource(label))

/** Plate-tracked video analyses fill the phase lists; other lifts leave them empty. */
internal val SetSummary.hasPlateRepMetrics: Boolean
    get() = repEccentricVelocities.isNotEmpty() || repPauseMs.isNotEmpty()

@Composable
fun PlateRepMetricsTable(summary: SetSummary) {
    val showRom = summary.repRangeOfMotion.isNotEmpty()
    val headers = listOfNotNull(
        stringResource(R.string.set_summary_rep_header),
        withSpeedUnit(summary.exerciseType.concentricMeanHeaderRes()),
        withSpeedUnit(summary.exerciseType.concentricPeakHeaderRes()),
        withSpeedUnit(summary.exerciseType.eccentricHeaderRes()),
        stringResource(summary.exerciseType.pauseLabelRes()),
        stringResource(R.string.set_summary_rom_header).takeIf { showRom }
    )
    fun speed(value: MetersPerSecond?) = SummaryCell(value?.let { "%.2f".format(it.value) } ?: "-")
    val reps = maxOf(summary.repEccentricVelocities.size, summary.repPauseMs.size, summary.repVelocities.size)
    val rows = (0 until reps).map { index ->
        listOfNotNull(
            SummaryCell("${index + 1}"),
            speed(summary.repVelocities.getOrNull(index)),
            speed(summary.repPeakVelocities.getOrNull(index)),
            speed(summary.repEccentricVelocities.getOrNull(index)),
            SummaryCell(summary.repPauseMs.getOrNull(index)?.let { "%.1f s".format(it / 1000f) } ?: "-"),
            SummaryCell(summary.repRangeOfMotion.getOrNull(index)?.let { "%.0f cm".format(it.value * 100) } ?: "-")
                .takeIf { showRom }
        )
    }
    SummaryTable(headers, rows)
}
