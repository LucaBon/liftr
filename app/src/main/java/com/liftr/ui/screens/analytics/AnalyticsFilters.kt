package com.liftr.ui.screens.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.liftr.R
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.TimeRange
import com.liftr.ui.common.label
import com.liftr.ui.common.labelRes
import com.liftr.ui.components.common.ChoiceField
import com.liftr.ui.theme.Spacing

/** What the numbers below are about, in two rows: chips for every choice filled the screen. */
@Composable
internal fun AnalyticsFilters(
    exercise: ExerciseType?,
    onExercise: (ExerciseType?) -> Unit,
    timeRange: TimeRange,
    onTimeRange: (TimeRange) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        ChoiceField(
            label = stringResource(R.string.analytics_filter_exercise),
            selected = exercise?.label() ?: stringResource(R.string.analytics_all_exercises),
            options = listOf<ExerciseType?>(null) + ExerciseType.entries,
            onSelected = onExercise
        ) { Text(it?.label() ?: stringResource(R.string.analytics_all_exercises)) }
        ChoiceField(
            label = stringResource(R.string.analytics_filter_period),
            selected = stringResource(timeRange.labelRes),
            options = TimeRange.entries,
            onSelected = onTimeRange
        ) { Text(stringResource(it.labelRes)) }
    }
}
