package com.liftr.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.domain.exercise.RepQualityScorer
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.ScoreBreakdown
import com.liftr.ui.common.depthPartLabelRes
import com.liftr.ui.theme.Spacing
import kotlin.math.roundToInt

/** Average points in each scoring component, out of that component's maximum. */
@Composable
fun ScoreBreakdownRow(
    breakdown: ScoreBreakdown,
    exerciseType: ExerciseType,
    modifier: Modifier = Modifier
) {
    // A part the exercise isn't scored on is left out, also for sets saved when it was.
    val parts = listOfNotNull(
        breakdown.depth?.takeIf { exerciseType.scoresDepth() }
            ?.let { Triple(exerciseType.depthPartLabelRes, it, RepQualityScorer.MAX_DEPTH) },
        breakdown.barPath?.takeIf { exerciseType.scoresBarPath() }
            ?.let { Triple(R.string.set_summary_bar_path_header, it, RepQualityScorer.MAX_BAR_PATH) },
        Triple(R.string.set_summary_tempo_header, breakdown.tempo, RepQualityScorer.MAX_TEMPO),
        Triple(R.string.set_summary_form_header, breakdown.form, RepQualityScorer.MAX_FORM)
    )
    // Side by side, large text would break the names inside a word.
    val perRow = if (LocalDensity.current.fontScale > LARGE_TEXT) 2 else parts.size
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        parts.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                row.forEach { (labelRes, avg, max) -> ScorePart(labelRes, avg, max, Modifier.weight(1f)) }
                repeat(perRow - row.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

private const val LARGE_TEXT = 1.1f

@Composable
private fun ScorePart(@StringRes labelRes: Int, avg: Float, max: Int, modifier: Modifier) {
    Column(modifier = modifier) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "${avg.roundToInt()}/$max",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        LinearProgressIndicator(
            progress = { avg / max },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}
