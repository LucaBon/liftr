package com.liftr.ui.screens.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.domain.model.Rep
import com.liftr.domain.model.Set
import com.liftr.domain.value.MetersPerSecond
import com.liftr.ui.common.catchCountsText
import com.liftr.ui.common.formatKg
import com.liftr.ui.common.label
import com.liftr.ui.screens.workout.SummaryCell
import com.liftr.ui.screens.workout.SummaryTable
import com.liftr.ui.screens.workout.concentricMeanHeaderRes
import com.liftr.ui.screens.workout.concentricPeakHeaderRes
import com.liftr.ui.screens.workout.eccentricHeaderRes
import com.liftr.ui.screens.workout.pauseLabelRes
import com.liftr.ui.screens.workout.withSpeedUnit
import com.liftr.ui.theme.Spacing

/**
 * One set of a past workout on one line: exercise, load and reps. A tap opens what was measured;
 * a set with nothing more to say does not open.
 */
@Composable
fun HistorySetRow(set: Set) {
    val details = set.detailTexts()
    val measuredReps = set.reps.filter { it.meanEccentricVelocity != null }
    val canOpen = details.isNotEmpty() || measuredReps.isNotEmpty()
    var expanded by rememberSaveable(set.id) { mutableStateOf(false) }
    val state = stringResource(if (expanded) R.string.state_expanded else R.string.state_collapsed)
    val opening = Modifier
        .clickable(role = Role.Button) { expanded = !expanded }
        .semantics { stateDescription = state }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (canOpen) opening else Modifier)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = set.label(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = set.loadText(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            if (canOpen) {
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Spacer(modifier = Modifier.size(24.dp))
            }
        }
        if (expanded && canOpen) {
            Column(
                modifier = Modifier.padding(bottom = Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                details.forEach {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (measuredReps.isNotEmpty()) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                        MeasuredRepsTable(set, measuredReps)
                    }
                }
            }
        }
    }
}

/** "100 kg × 5"; without a load only the reps, and for jumps the best height. */
@Composable
private fun Set.loadText(): String {
    val count = completedReps.value
    val height = jumpHeight
    return when {
        weight.value > 0f -> "${formatKg(weight.value)} \u00D7 $count"
        exerciseType.isJumpExercise() && !isManual -> listOfNotNull(
            pluralStringResource(R.plurals.jumps_count, count, count),
            height?.let { stringResource(R.string.jump_height_cm, it.value * 100) }
        ).joinToString(" \u00B7 ")
        else -> pluralStringResource(R.plurals.reps_count, count, count)
    }
}

/** What was measured in the set as a whole, one thing per line. */
@Composable
private fun Set.detailTexts(): List<String> {
    val height = jumpHeight.takeIf { exerciseType.isJumpExercise() && weight.value > 0f }
    val catches = reps.mapNotNull { it.catchType }.groupingBy { it }.eachCount().toSortedMap(compareBy { it.ordinal })
    return listOfNotNull(
        height?.let { stringResource(R.string.set_line_best_jump, "%.0f".format(it.value * 100)) },
        stringResource(R.string.set_line_average_speed, "%.2f".format(avgVelocity.value))
            .takeIf { !isManual && !exerciseType.isJumpExercise() && avgVelocity.value > 0f },
        catches.takeIf { it.isNotEmpty() }?.catchCountsText(),
        notes.takeIf { it.isNotBlank() }
    ).map { text -> text.replaceFirstChar { it.uppercase() } }
}

@Composable
private fun MeasuredRepsTable(set: Set, reps: List<Rep>) {
    val exercise = set.exerciseType
    SummaryTable(
        headers = listOf(
            stringResource(R.string.set_summary_rep_header),
            withSpeedUnit(exercise.concentricMeanHeaderRes()),
            withSpeedUnit(exercise.concentricPeakHeaderRes()),
            withSpeedUnit(exercise.eccentricHeaderRes()),
            stringResource(exercise.pauseLabelRes())
        ),
        rows = reps.map { rep ->
            listOf(
                SummaryCell("${rep.repNumber}"),
                speedCell(rep.avgVelocity),
                speedCell(rep.peakVelocity),
                speedCell(MetersPerSecond(rep.meanEccentricVelocity ?: 0f)),
                SummaryCell(rep.bottomPauseMs?.let { "%.1f s".format(it / 1000f) } ?: "-")
            )
        }
    )
}

private fun speedCell(speed: MetersPerSecond) =
    SummaryCell(if (speed.value > 0f) "%.2f".format(speed.value) else "-")
